package com.samantha.assistant

import android.content.Context
import android.app.Application
import android.annotation.SuppressLint
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import com.samantha.core.LocalAnswerPolicy
import com.samantha.core.PublicationReceipt
import com.samantha.core.UseCompletion
import com.samantha.core.InferenceKind
import com.samantha.core.InferenceLease
import com.samantha.core.InferenceOwnership
import java.io.Closeable
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Application-owned serial worker; screens only subscribe and request cancellation. */
internal class LocalLlmCoordinator internal constructor(
    private val application: Application,
    private val store: LocalModelStore = LocalModelStore(File(application.noBackupFilesDir, "llm")),
    private val engineFactory: () -> Engine = { NativeEngine() },
    private val deadlineMillis: Long = LocalAnswerPolicy.DEADLINE_MILLIS,
    private val source: (Uri) -> Pair<java.io.InputStream, Long?> = { uri -> openModelSource(application, uri) },
    private val inference: InferenceOwnership = InferenceRuntime.ownership,
    private val promptBuilder: (String) -> ByteArray = LocalAnswerPolicy::prompt,
) {
    internal interface Engine {
        fun create(): Long
        fun load(handle: Long, path: String): Boolean
        fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int
        fun cancel(handle: Long)
        fun close(handle: Long)
    }
    private class NativeEngine : Engine {
        private val native = NativeLlm()
        override fun create() = native.create()
        override fun load(handle: Long, path: String) = native.load(handle, path)
        override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit) =
            native.generate(handle, prompt, LocalAnswerPolicy.MAX_TOKENS, object : NativeLlm.Callback {
                override fun onBytes(bytes: ByteArray) = callback(bytes)
            })
        override fun cancel(handle: Long) = native.cancel(handle)
        override fun close(handle: Long) = native.close(handle)
    }
    internal enum class Status { IDLE, BUSY, STOPPING, DONE, LIMIT, CANCELLED, OVERFLOW, ERROR, INSTALLED, DELETED, INVALID }
    internal data class State(val busy: Boolean, val installed: Boolean, val status: Status)
    private class Job(val owner: Long, val lease: InferenceLease, val publication: PublicationReceipt,
        val observation: VoiceAdmissionTraceContext?, val traceHost: Int?) {
        val cancelled = AtomicBoolean(false)
        var engine: Engine? = null
        var handle = 0L
        var stream: Closeable? = null
        var committed = false
        var closeRequested = false
        var pendingCloses = 0
        var workerDone = false
        var result = Status.ERROR
        var cleanupSucceeded = true
        val outputs = mutableListOf<Output>()
        var pendingPublications = 0
        var publicationSettled = false
    }
    private class Output(@Volatile var text: String?)
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val closer = Executors.newSingleThreadExecutor()
    private val lock = Any()
    private var sequence = 0L
    private data class Epoch(val global: Long, val owner: Long)
    private val lastAcceptedJobByOwner = mutableMapOf<Long, Job>()
    private var cancellationEpoch = 0L
    private val ownerEpochs = mutableMapOf<Long, Long>()
    private var job: Job? = null
    private var latestJob: Job? = null
    private var status = Status.IDLE
    private val subscribers = mutableMapOf<Long, (State, String?) -> Unit>()
    fun subscribe(listener: (State, String?) -> Unit): Long {
        val token = synchronized(lock) { (++sequence).also { subscribers[it] = listener; ownerEpochs[it] = 0L } }
        publish()
        return token
    }
    fun unsubscribe(token: Long) {
        synchronized(lock) {
            subscribers.remove(token); ownerEpochs.remove(token)
            lastAcceptedJobByOwner.remove(token)?.let {
                it.outputs.forEach { output -> output.text = null }
                inference.authority.revokePublication(it.publication)
                inference.authority.closePublication(it.publication)
            }
        }
        cancel(token, VoiceAdmissionReason.OWNER_UNSUBSCRIBE)
    }
    fun snapshot(): State = synchronized(lock) { State(job != null, store.exists(), status) }
    private fun epochFor(owner: Long): Epoch? = synchronized(lock) {
        ownerEpochs[owner]?.let { Epoch(cancellationEpoch, it) }
    }
    private fun observe(context: VoiceAdmissionTraceContext?, host: Int?, event: VoiceAdmissionEvent,
        stage: VoiceAdmissionStage? = null, reason: VoiceAdmissionReason? = null,
        result: VoiceAdmissionResult? = null, current: Boolean? = null, cancelled: Boolean? = null) {
        VoiceAdmissionTrace.mark(context, event, VoiceAdmissionOrigin.LLM, stage = stage,
            reason = reason, host = host, result = result, current = current, cancelled = cancelled)
    }
    private fun observe(current: Job, event: VoiceAdmissionEvent, stage: VoiceAdmissionStage,
        reason: VoiceAdmissionReason? = null, result: VoiceAdmissionResult? = null,
        cancelled: Boolean? = null) {
        observe(current.observation, current.traceHost, event, stage, reason, result, true, cancelled)
    }
    fun answer(owner: Long, question: String,
        observation: VoiceAdmissionTraceContext? = VoiceAdmissionTrace.capture(), traceHost: Int? = null): Boolean {
        observe(observation, traceHost, VoiceAdmissionEvent.ADMISSION, VoiceAdmissionStage.ENTER)
        val epoch = epochFor(owner) ?: run {
            observe(observation, traceHost, VoiceAdmissionEvent.ADMISSION, VoiceAdmissionStage.REJECT,
                VoiceAdmissionReason.NO_SUBSCRIBER, VoiceAdmissionResult.REJECTED)
            return false
        }
        val prompt = try { promptBuilder(question) } catch (_: Exception) {
            observe(observation, traceHost, VoiceAdmissionEvent.ADMISSION, VoiceAdmissionStage.REJECT,
                VoiceAdmissionReason.INVALID_PROMPT, VoiceAdmissionResult.REJECTED)
            synchronized(lock) { if (job == null) status = Status.INVALID }; publish(); return false
        }
        val accepted = start(owner, epoch, observation, traceHost) { current ->
            var engine: Engine? = null
            var handle = 0L
            var memoryLoadObservation = 0L
            var primary: Throwable? = null
            try {
                observe(current, VoiceAdmissionEvent.VERIFY, VoiceAdmissionStage.BEGIN)
                try {
                    use(current) { store.verify { current.cancelled.get() || !inference.canExecute(current.lease) } }
                } catch (failure: Throwable) {
                    observe(current, VoiceAdmissionEvent.VERIFY, VoiceAdmissionStage.EXIT,
                        if (failure is CancellationException) VoiceAdmissionReason.CANCELLED_CHECK else VoiceAdmissionReason.VERIFY_FAILURE,
                        if (failure is CancellationException) VoiceAdmissionResult.CANCELLED else VoiceAdmissionResult.FAILED)
                    throw failure
                }
                observe(current, VoiceAdmissionEvent.VERIFY, VoiceAdmissionStage.END, result = VoiceAdmissionResult.SUCCESS)
                checkCancellation(current)
                observe(current, VoiceAdmissionEvent.FACTORY, VoiceAdmissionStage.ENTER)
                engine = try { use(current) { engineFactory().also { engine = it; synchronized(lock) { current.engine = it } } } } catch (failure: Throwable) {
                    observe(current, VoiceAdmissionEvent.FACTORY, VoiceAdmissionStage.EXIT,
                        VoiceAdmissionReason.FACTORY_FAILURE, VoiceAdmissionResult.FAILED)
                    throw failure
                }
                observe(current, VoiceAdmissionEvent.FACTORY, VoiceAdmissionStage.EXIT, result = VoiceAdmissionResult.SUCCESS)
                observe(current, VoiceAdmissionEvent.CREATE, VoiceAdmissionStage.ENTER)
                handle = use(current) { checkNotNull(engine).create().also { handle = it; synchronized(lock) { current.handle = it } } }
                observe(current, VoiceAdmissionEvent.CREATE, VoiceAdmissionStage.EXIT,
                    result = if (handle != 0L) VoiceAdmissionResult.SUCCESS else VoiceAdmissionResult.FAILED)
                synchronized(lock) { current.engine = engine; current.handle = handle }
                observe(current, VoiceAdmissionEvent.CREATE, VoiceAdmissionStage.HANDLE_PUBLISHED)
                if (current.cancelled.get() && handle != 0L) checkNotNull(engine).cancel(handle)
                checkCancellation(current)
                if (handle == 0L || !run {
                    observe(current, VoiceAdmissionEvent.LOAD, VoiceAdmissionStage.BEGIN)
                    memoryLoadObservation = MemoryResourceProbe.qwenLoadBegin()
                    val loaded = use(current) { checkNotNull(engine).load(handle, store.modelFile.absolutePath) }
                    MemoryResourceProbe.qwenLoadEnd(memoryLoadObservation)
                    observe(current, VoiceAdmissionEvent.LOAD, VoiceAdmissionStage.END,
                        result = if (loaded) VoiceAdmissionResult.SUCCESS else VoiceAdmissionResult.FAILED)
                    loaded
                }) throw IllegalStateException()
                checkCancellation(current)
                observe(current, VoiceAdmissionEvent.GENERATE, VoiceAdmissionStage.BEGIN)
                val memoryGenerateObservation = MemoryResourceProbe.generateBegin()
                val result = use(current) { checkNotNull(engine).generate(handle, prompt) { bytes ->
                    if (!current.cancelled.get() && inference.canExecute(current.lease)) publish(current, LocalAnswerPolicy.utf8Prefix(bytes))
                } }
                MemoryResourceProbe.generateEnd(memoryGenerateObservation)
                observe(current, VoiceAdmissionEvent.GENERATE, VoiceAdmissionStage.END,
                    result = when (result) { 0, 1 -> VoiceAdmissionResult.SUCCESS; 2 -> VoiceAdmissionResult.CANCELLED; else -> VoiceAdmissionResult.FAILED })
                if (current.cancelled.get() || result == 2) Status.CANCELLED else when (result) {
                    0 -> Status.DONE; 1 -> Status.LIMIT; 3 -> Status.OVERFLOW; else -> Status.ERROR
                }
            } catch (failure: Throwable) { primary = failure; throw failure }
            finally {
                // Unpublish under the lookup lock before worker-owned free.
                synchronized(lock) {
                    current.handle = 0
                    current.engine = null
                }
                try {
                    if (handle != 0L) {
                        val closingEngine = engine
                        if (closingEngine != null) {
                            closingEngine.close(handle)
                            MemoryResourceProbe.workerClosed(memoryLoadObservation)
                        }
                    }
                } catch (failure: Throwable) {
                    synchronized(lock) { current.cleanupSucceeded = false }
                    val original = primary
                    if (original == null) throw failure else if (original !== failure) original.addSuppressed(failure)
                } finally { prompt.fill(0) }
            }
        }
        if (!accepted) prompt.fill(0)
        return accepted
    }
    fun install(owner: Long, uri: Uri): Boolean {
        val epoch = epochFor(owner) ?: return false
        return start(owner, epoch) { current ->
        checkCancellation(current)
        var opened: Pair<java.io.InputStream, Long?>? = null
        try {
            use(current) { source(uri).also { opened = it; synchronized(lock) { current.stream = it.first } } }
            val (input, size) = checkNotNull(opened)
            use(current) { store.install(input, size, commitGate = { commit ->
                synchronized(lock) {
                    checkCancellation(current)
                    commit()
                    current.committed = true
                }
            }) { current.cancelled.get() || !inference.canExecute(current.lease) } }
        } finally {
            // Exactly one closer owns close(), including normal post-commit cleanup.
            // Worker completion alone cannot release admission while the provider still closes.
            scheduleSourceClose(current)
        }
        Status.INSTALLED
        }
    }
    fun delete(owner: Long): Boolean {
        val epoch = epochFor(owner) ?: return false
        return start(owner, epoch) { current -> checkCancellation(current); use(current) { store.delete() }; Status.DELETED }
    }
    fun cancel(owner: Long? = null, traceReason: VoiceAdmissionReason = VoiceAdmissionReason.EXTERNAL_CANCEL,
        observation: VoiceAdmissionTraceContext? = VoiceAdmissionTrace.capture(), traceHost: Int? = null) {
        val target = synchronized(lock) {
            // Cancel also invalidates requests still preparing their prompt, before job publication.
            if (owner == null) cancellationEpoch++
            else ownerEpochs[owner]?.let { ownerEpochs[owner] = it + 1 }
            lastAcceptedJobByOwner.values.filter { owner == null || it.owner == owner }.forEach {
                it.outputs.forEach { output -> output.text = null }
            }
            val current = job ?: run {
                observe(observation, traceHost, VoiceAdmissionEvent.CANCEL, VoiceAdmissionStage.REJECT,
                    traceReason, VoiceAdmissionResult.REJECTED, current = false)
                return
            }
            if (owner != null && current.owner != owner) {
                observe(observation, traceHost, VoiceAdmissionEvent.CANCEL, VoiceAdmissionStage.REJECT,
                    traceReason, VoiceAdmissionResult.REJECTED, current = false)
                return
            }
            if (current.committed) {
                observe(current.observation, current.traceHost, VoiceAdmissionEvent.CANCEL,
                    VoiceAdmissionStage.REJECT, traceReason, VoiceAdmissionResult.REJECTED, current = false)
                return
            }
            current.cancelled.set(true)
            current.outputs.forEach { it.text = null }
            observe(current, VoiceAdmissionEvent.CANCEL, VoiceAdmissionStage.ACCEPT, traceReason,
                VoiceAdmissionResult.CANCELLED, cancelled = true)
            status = Status.STOPPING
            Triple(current, current.engine, current.handle)
        }
        // Native handle lookup is race-safe; it is harmless if worker-owned close already won.
        try {
            if (target.third != 0L) target.second?.cancel(target.third)
        } catch (_: Exception) {
            // Cancellation is advisory; the worker still owns mandatory close and admission.
        } catch (_: LinkageError) {
            // A missing cancel symbol does not authorize concurrent free or a replacement job.
        }
        scheduleSourceClose(target.first)
        publish()
    }
    private fun scheduleSourceClose(current: Job) {
        val stream = synchronized(lock) {
            if (current.closeRequested) return
            val source = current.stream ?: return
            current.closeRequested = true
            current.pendingCloses++
            source
        }
        try {
            closer.execute {
                try {
                    stream.close()
                } catch (_: Exception) {
                    // A completed provider close exception cannot undo the model's committed install.
                    // It is not a native engine cleanup failure; retain the established v0.4 contract.
                } catch (_: LinkageError) {
                    synchronized(lock) { current.cleanupSucceeded = false }
                } catch (_: OutOfMemoryError) {
                    synchronized(lock) { current.cleanupSucceeded = false }
                } finally {
                    synchronized(lock) {
                        current.stream = null
                        current.pendingCloses--
                        completeIfSettled(current)
                    }
                    publish()
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            synchronized(lock) {
                current.pendingCloses--
                current.cleanupSucceeded = false
                completeIfSettled(current)
            }
            publish()
        }
    }
    // Called only under lock. Core admission is a leaf monitor with no callbacks.
    private fun completeIfSettled(current: Job) {
        if (job !== current || !current.workerDone || current.pendingCloses != 0) return
        job = null
        status = when {
            !current.cleanupSucceeded -> Status.ERROR
            current.cancelled.get() && !current.committed -> Status.CANCELLED
            else -> current.result
        }
        inference.complete(current.lease, current.cleanupSucceeded)
        current.publicationSettled = true
        if (current.outputs.isEmpty() && current.pendingPublications == 0) inference.authority.closePublication(current.publication)
    }

    private fun start(owner: Long, epoch: Epoch,
        observation: VoiceAdmissionTraceContext? = VoiceAdmissionTrace.capture(), traceHost: Int? = null,
        operation: (Job) -> Status): Boolean {
        val current = synchronized(lock) {
            if (epoch.global != cancellationEpoch || epoch.owner != ownerEpochs[owner]) {
                observe(observation, traceHost, VoiceAdmissionEvent.ADMISSION, VoiceAdmissionStage.REJECT,
                    VoiceAdmissionReason.EPOCH_STALE, VoiceAdmissionResult.REJECTED)
                return false
            }
            if (job != null) {
                observe(observation, traceHost, VoiceAdmissionEvent.ADMISSION, VoiceAdmissionStage.REJECT,
                    VoiceAdmissionReason.BUSY, VoiceAdmissionResult.REJECTED)
                return false
            }
            if (!subscribers.containsKey(owner)) {
                observe(observation, traceHost, VoiceAdmissionEvent.ADMISSION, VoiceAdmissionStage.REJECT,
                    VoiceAdmissionReason.NO_SUBSCRIBER, VoiceAdmissionResult.REJECTED)
                return false
            }
            if (AudioRuntime.isBusy()) {
                observe(observation, traceHost, VoiceAdmissionEvent.ADMISSION, VoiceAdmissionStage.REJECT,
                    VoiceAdmissionReason.AUDIO_BUSY, VoiceAdmissionResult.REJECTED)
                return false
            }
            val lease = inference.acquire(InferenceKind.LLM) ?: run {
                observe(observation, traceHost, VoiceAdmissionEvent.ADMISSION, VoiceAdmissionStage.REJECT,
                    VoiceAdmissionReason.INFERENCE_BUSY, VoiceAdmissionResult.REJECTED)
                return false
            }
            try {
                val publication = inference.publication(lease) ?: run {
                    // REQUESTED may linearize between acquire and receipt issuance.
                    inference.complete(lease, true)
                    observe(observation, traceHost, VoiceAdmissionEvent.ADMISSION, VoiceAdmissionStage.REJECT,
                        VoiceAdmissionReason.INFERENCE_BUSY, VoiceAdmissionResult.REJECTED)
                    return false
                }
                Job(owner, lease, publication, observation, traceHost).also { job = it; latestJob = it; status = Status.BUSY
                    observe(it, VoiceAdmissionEvent.ADMISSION, VoiceAdmissionStage.ACCEPT, result = VoiceAdmissionResult.ACCEPTED)
                }
            } catch (_: OutOfMemoryError) {
                inference.complete(lease, true)
                return false
            }
        }
        publish()
        val timeout = Runnable {
            synchronized(lock) { if (job !== current) return@Runnable }
            cancel(current.owner, VoiceAdmissionReason.DEADLINE, current.observation, current.traceHost)
        }
        main.postDelayed(timeout, deadlineMillis)
        try {
            synchronized(lock) {
            worker.execute {
                // execute() accepted the task before metadata is committed. Wait for that lock handoff.
                synchronized(lock) { }
                observe(current, VoiceAdmissionEvent.WORKER, VoiceAdmissionStage.ENTER)
                var result = Status.ERROR
                var primary: Throwable? = null
                try {
                    result = try { operation(current) } catch (_: CancellationException) { Status.CANCELLED }
                    catch (_: Exception) { if (current.cancelled.get()) Status.CANCELLED else Status.ERROR }
                    catch (_: LinkageError) { Status.ERROR }
                    catch (_: OutOfMemoryError) { Status.ERROR }
                } catch (failure: Throwable) { primary = failure; throw failure }
                finally {
                try {
                observe(current, VoiceAdmissionEvent.WORKER, VoiceAdmissionStage.FINALLY,
                    result = when (result) {
                        Status.DONE, Status.LIMIT, Status.INSTALLED, Status.DELETED -> VoiceAdmissionResult.SUCCESS
                        Status.CANCELLED -> VoiceAdmissionResult.CANCELLED
                        else -> VoiceAdmissionResult.FAILED
                    })
                main.removeCallbacks(timeout)
                synchronized(lock) {
                    current.result = result
                    current.workerDone = true
                    completeIfSettled(current)
                }
                publish()
                } catch (cleanup: Throwable) {
                    val original = primary
                    if (original == null) throw cleanup else if (original !== cleanup) original.addSuppressed(cleanup)
                }
                }
            }
            // A rejected executor must leave the preceding owner's pending output untouched.
            if (subscribers.containsKey(owner)) {
                lastAcceptedJobByOwner[owner]?.let { previous ->
                    previous.outputs.forEach { output -> output.text = null }
                    inference.authority.revokePublication(previous.publication)
                    inference.authority.closePublication(previous.publication)
                }
                lastAcceptedJobByOwner[owner] = current
            }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            observe(current, VoiceAdmissionEvent.ADMISSION, VoiceAdmissionStage.REJECT,
                VoiceAdmissionReason.REJECTED_EXECUTOR, VoiceAdmissionResult.REJECTED)
            main.removeCallbacks(timeout)
            synchronized(lock) {
                current.result = Status.ERROR
                current.workerDone = true
                completeIfSettled(current)
            }
            publish()
            return false
        }
        return true
    }
    private fun <T> use(current: Job, action: () -> T): T {
        val attempt = inference.beginUse(current.lease) ?: throw CancellationException()
        var primary: Throwable? = null
        try { return action() }
        catch (failure: Throwable) { primary = failure; throw failure }
        finally {
            val completion = inference.finishUse(attempt)
            if (primary == null && completion != UseCompletion.CURRENT) throw CancellationException()
        }
    }
    private fun acknowledge(current: Job) {
        val close = synchronized(lock) {
            current.pendingPublications--
            current.publicationSettled && current.pendingPublications == 0 && current.outputs.isEmpty()
        }
        if (close) inference.authority.closePublication(current.publication)
    }
    private fun deliver(current: Job, action: () -> Unit, ack: () -> Unit = {}, reserved: Boolean = false) {
        if (!reserved) synchronized(lock) { current.pendingPublications++ }
        RuntimePublicationLane.deliver(inference.authority, current.publication, action, {
            try { ack() } finally { acknowledge(current) }
        })
    }

    private fun checkCancellation(current: Job) {
        val cancelled = current.cancelled.get() || !inference.canExecute(current.lease)
        observe(current, VoiceAdmissionEvent.WORKER, VoiceAdmissionStage.CHECK_CANCEL,
            if (cancelled) VoiceAdmissionReason.CANCELLED_CHECK else null, cancelled = cancelled)
        if (cancelled) throw CancellationException()
    }
    private fun publish(current: Job? = null, text: String? = null) {
        val output = Output(text)
        if (current != null) synchronized(lock) { current.outputs.add(output) }
        val posted = main.post {
            val delivery = synchronized(lock) {
                if (current != null && (latestJob !== current || current.cancelled.get())) {
                    output.text = null
                    current.outputs.remove(output)
                    if (current.publicationSettled && current.pendingPublications == 0 && current.outputs.isEmpty()) inference.authority.closePublication(current.publication)
                    return@post
                }
                val state = State(job != null, store.exists(), status)
                subscribers.map { (id, listener) -> Triple(listener, state, if (current?.owner == id) output else null) }
            }
            // Reserve the entire original subscriber batch before any inline listener/ack.
            if (current != null) synchronized(lock) { current.pendingPublications += delivery.size }
            var submitted = 0
            try {
                delivery.forEach { (listener, state, answer) ->
                    submitted++
                    if (current == null) RuntimePublicationLane.deliver(inference.authority, null, { listener(state, null) })
                    else deliver(current, {
                        val eligible = synchronized(lock) {
                            latestJob === current && !current.cancelled.get() && subscribers.values.any { it === listener }
                        }
                        if (eligible) listener(state, answer?.text)
                    }, {
                        if (answer != null) {
                            output.text = null
                            synchronized(lock) { current.outputs.remove(output) }
                        }
                    }, reserved = true)
                }
            } catch (failure: Throwable) {
                output.text = null
                if (current != null) {
                    synchronized(lock) { current.outputs.remove(output) }
                    repeat(delivery.size - submitted) {
                        try { acknowledge(current) } catch (cleanup: Throwable) {
                            if (cleanup !== failure) failure.addSuppressed(cleanup)
                        }
                    }
                }
                throw failure
            }
            if (delivery.isEmpty() && current != null) {
                output.text = null
                synchronized(lock) { current.outputs.remove(output) }
                if (current.publicationSettled && current.pendingPublications == 0) inference.authority.closePublication(current.publication)
            }
        }
        if (!posted) {
            output.text = null
            if (current != null) {
                synchronized(lock) { current.outputs.remove(output) }
                inference.authority.closePublication(current.publication)
            }
        }
    }
    internal fun workerBarrierForTests() { worker.submit {}.get(5, java.util.concurrent.TimeUnit.SECONDS) }
    internal fun shutdownForTests() {
        cancel(traceReason = VoiceAdmissionReason.TEST_SHUTDOWN)
        worker.shutdown()
        check(worker.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS))
        closer.shutdown()
        check(closer.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS))
        synchronized(lock) {
            lastAcceptedJobByOwner.clear()
            subscribers.clear(); ownerEpochs.clear(); latestJob = null
        }
        main.removeCallbacksAndMessages(null)
    }
    companion object {
        /** Ownership transfers to install(), whose once-only closer handles every outcome. */
        @SuppressLint("Recycle")
        private fun openModelSource(application: Application, uri: Uri): Pair<java.io.InputStream, Long?> {
            val resolver = application.contentResolver
            val size = resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                val column = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (cursor.moveToFirst() && column >= 0 && !cursor.isNull(column)) cursor.getLong(column) else null
            }
            return (resolver.openInputStream(uri) ?: throw IllegalStateException()) to size
        }
        @Volatile private var instance: LocalLlmCoordinator? = null
        fun get(context: Context): LocalLlmCoordinator = instance ?: synchronized(this) {
            instance ?: LocalLlmCoordinator(context.applicationContext as Application).also { instance = it }
        }
        internal fun setForTests(coordinator: LocalLlmCoordinator?) { instance?.cancel(); instance = coordinator }
    }
}
