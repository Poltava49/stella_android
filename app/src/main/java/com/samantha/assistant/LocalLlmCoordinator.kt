package com.samantha.assistant

import android.content.Context
import android.app.Application
import android.annotation.SuppressLint
import android.net.Uri
import android.os.Handler
import android.os.SystemClock
import android.os.Looper
import android.provider.OpenableColumns
import com.samantha.core.LocalAnswerPolicy
import com.samantha.core.WebSummaryPrompt
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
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
    private val summaryFinalDeliveryReceiver: ((Runnable) -> Unit)? = null,
    private val summaryPromptBuilder: (WebSummaryPrompt) -> ByteArray = WebSummaryPrompt::renderModelPrompt,
    private val downloadFactory: () -> DeviceModelDownload = {
        HttpsDeviceModelDownload(diagnosticSink = activeDownloadDiagnostics(application))
    },
    private val networkState: () -> DeviceModelNetwork = { deviceModelNetwork(application) },
    private val downloadClock: () -> Long = SystemClock::elapsedRealtime,
    private val diagnosticSink: DeviceDiagnosticSink? = null,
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
    internal enum class DownloadPhase { CONNECTING, RECEIVING, VERIFYING }
    internal enum class DownloadError { NETWORK, METERED, STORAGE, TRANSFER, DEADLINE }
    internal data class DownloadProgress(val phase: DownloadPhase, val bytes: Long, val total: Long)
    internal data class State(val busy: Boolean, val installed: Boolean, val status: Status,
        val download: DownloadProgress? = null, val downloadError: DownloadError? = null)
    private class Job(val owner: Long, val lease: InferenceLease, val publication: PublicationReceipt,
        val observation: VoiceAdmissionTraceContext?, val traceHost: Int?) {
        val cancelled = AtomicBoolean(false)
        var downloading = false
        var downloadEpoch: Epoch? = null
        var allowMetered = false
        var downloadStarted: Long? = null
        var downloadLastClock: Long? = null
        var downloadError: DownloadError? = null
        var progress: DownloadProgress? = null
        var visibleProgress: DownloadProgress? = null
        var progressPending = false
        var progressLastPublished: Long? = null
        var downloadPoll: Runnable? = null
        var engine: Engine? = null
        var handle = 0L
        var stream: Closeable? = null
        var committed = false
        var closeRequested = false
        var pendingCloses = 0
        var workerDone = false
        var result = Status.ERROR
        var cleanupSucceeded = true
        var summary: SummaryRequest? = null
        var summaryBytes: ByteArray? = null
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
    private enum class SummaryPhase { ACTIVE, CLEANUP_PENDING, SETTLED_UNDELIVERED, DELIVERED, WITHDRAWN }
    private class SummaryRequest(
        val owner: Long, val ticket: SummaryTicket, val epoch: Epoch, val access: SummaryAccess,
        val listener: (SummaryTicket, SummaryEvent) -> Unit,
    ) {
        var current: Job? = null
        var phase = SummaryPhase.ACTIVE
        var cancelled = false
        var contentAllowed = true
        var sourceRevoked = false
        var outputLimit = false
        var progressQueued = false
        var settlement: SummarySettlement? = null
        var pendingBytes: ByteArray? = null
    }
    private class SummarySettlement(val result: Status, val cleanupSucceeded: Boolean)
    private val lastAcceptedJobByOwner = mutableMapOf<Long, Job>()
    private val summaries = mutableMapOf<Long, SummaryRequest>()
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
            summaries.remove(token)?.let(::withdrawSummaryLocked)
            lastAcceptedJobByOwner.remove(token)?.let {
                it.outputs.forEach { output -> output.text = null }
                inference.authority.revokePublication(it.publication)
                inference.authority.closePublication(it.publication)
            }
        }
        cancel(token, VoiceAdmissionReason.OWNER_UNSUBSCRIBE)
    }
    fun snapshot(owner: Long? = null): State = synchronized(lock) { stateLocked(owner) }
    private var lastDownloadError: DownloadError? = null
    private fun stateLocked(owner: Long?): State {
        val active = job
        val eligible = active != null && active.owner == owner && !active.cancelled.get() &&
            subscribers.containsKey(owner) && (!active.downloading || downloadOwnerCurrentLocked(active))
        return State(active != null, store.exists(), status,
            if (eligible) active?.visibleProgress else null, active?.downloadError ?: lastDownloadError)
    }
    fun downloadNetwork(): DeviceModelNetwork = try { networkState() } catch (_: Exception) { DeviceModelNetwork.OFFLINE }
    fun downloadAvailableSpace(): Long? = try { store.availableSpace().takeIf { it >= 0 } } catch (_: Exception) { null }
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
    fun summarize(owner: Long, prompt: WebSummaryPrompt, authority: SummaryAccess,
        listener: (SummaryTicket, SummaryEvent) -> Unit,
        observation: VoiceAdmissionTraceContext? = VoiceAdmissionTrace.capture(), traceHost: Int? = null): SummaryAdmission {
        check(Looper.myLooper() === Looper.getMainLooper())
        val epoch = epochFor(owner) ?: return SummaryAdmission.Rejected(SummaryRejection.NO_OWNER)
        val bytes = try { summaryPromptBuilder(prompt) } catch (_: Exception) {
            return SummaryAdmission.Rejected(SummaryRejection.INVALID_PROMPT)
        }
        val allowed = try { authority.allowed() } catch (failure: Throwable) {
            // No Job owns the prepared prompt yet; retain the exact guard failure.
            bytes.fill(0)
            throw failure
        }
        if (!allowed) {
            bytes.fill(0)
            return SummaryAdmission.Rejected(SummaryRejection.ACCESS_LOST)
        }
        val request = SummaryRequest(owner, SummaryTicket.issue(), epoch, authority, listener)
        val accepted = start(owner, epoch, observation, traceHost, request) { current ->
            generateSummary(current, bytes, request)
        }
        if (!accepted) {
            bytes.fill(0)
            return SummaryAdmission.Rejected(SummaryRejection.ADMISSION_DENIED)
        }
        return SummaryAdmission.Accepted(request.ticket)
    }

    /** Exact ticket cancellation never increments an owner or global epoch. */
    fun cancelSummary(owner: Long, ticket: SummaryTicket): Boolean {
        val target = synchronized(lock) {
            val request = summaries[owner] ?: return false
            if (request.ticket !== ticket || lastAcceptedJobByOwner[owner] !== request.current ||
                !requestSummaryCancellationLocked(request)) return false
            val current = request.current
            if (current != null && job === current && !current.committed) {
                current.cancelled.set(true)
                status = Status.STOPPING
                Triple(current, current.engine, current.handle)
            } else null
        }
        if (target != null) {
            try {
                if (target.third != 0L) target.second?.cancel(target.third)
            } catch (_: Exception) {
                // Advisory cancellation does not release the physical owner.
            } catch (_: LinkageError) {
                // Retain the established native-cancellation policy.
            }
            scheduleSourceClose(target.first)
            publish()
        }
        return true
    }

    private fun requestSummaryCancellationLocked(request: SummaryRequest): Boolean {
        if (request.cancelled || request.phase == SummaryPhase.DELIVERED || request.phase == SummaryPhase.WITHDRAWN) return false
        request.cancelled = true
        request.contentAllowed = false
        request.pendingBytes?.fill(0); request.pendingBytes = null
        request.current?.let { it.summaryBytes?.fill(0); it.summaryBytes = null }
        if (request.phase == SummaryPhase.ACTIVE) request.phase = SummaryPhase.CLEANUP_PENDING
        if (!request.progressQueued) {
            request.progressQueued = true
            val current = checkNotNull(request.current)
            postSummaryPublication(current, request) {
                val access = request.access
                val allowed = access.allowed() // External source/route/Binder reads, outside lock.
                val eligible = synchronized(lock) {
                    val bound = cacheSummaryAccessLocked(current, request, access, allowed)
                    if (!summaryEpochMatchesLocked(request)) request.contentAllowed = false
                    bound && request.phase != SummaryPhase.DELIVERED && request.phase != SummaryPhase.WITHDRAWN
                }
                if (eligible) try { request.listener(request.ticket, SummaryEvent.WithdrawalRequested) }
                catch (_: RuntimeException) { /* Progress never consumes the settled-final latch. */ }
            }
        }
        return true
    }

    private fun withdrawSummaryLocked(request: SummaryRequest) {
        request.phase = SummaryPhase.WITHDRAWN
        request.contentAllowed = false
        request.pendingBytes?.fill(0); request.pendingBytes = null
        request.current?.let { it.summaryBytes?.fill(0); it.summaryBytes = null }
    }
    private fun summaryCurrentLocked(request: SummaryRequest): Boolean =
        subscribers.containsKey(request.owner) && summaries[request.owner] === request &&
            lastAcceptedJobByOwner[request.owner] === request.current
    private fun summaryEpochMatchesLocked(request: SummaryRequest): Boolean =
        request.epoch.global == cancellationEpoch && request.epoch.owner == ownerEpochs[request.owner]
    /** Local identities and cached revocation only; no source predicate, clock or Binder call. */
    private fun summaryBindingLocked(current: Job, request: SummaryRequest, access: SummaryAccess): Boolean =
        current.owner == request.owner && request.current === current && current.summary === request &&
            request.access === access && summaryCurrentLocked(request)
    private fun cacheSummaryAccessLocked(current: Job, request: SummaryRequest,
        access: SummaryAccess, allowed: Boolean): Boolean {
        if (!summaryBindingLocked(current, request, access)) return false
        if (!allowed || !access.locallyActive) request.sourceRevoked = true
        return true
    }
    private fun summaryWorkAllowed(current: Job, request: SummaryRequest): Boolean {
        val access = request.access
        val allowed = access.allowed() // External facts first; never read under LocalLlm.lock.
        return synchronized(lock) {
            cacheSummaryAccessLocked(current, request, access, allowed) && job === current &&
                request.phase == SummaryPhase.ACTIVE && summaryEpochMatchesLocked(request) &&
                !request.sourceRevoked && access.locallyActive && request.contentAllowed &&
                !request.cancelled && !current.cancelled.get() && inference.canExecute(current.lease)
        }
    }
    private fun summaryFinalCurrentLocked(current: Job, request: SummaryRequest, access: SummaryAccess): Boolean =
        summaryBindingLocked(current, request, access) && request.phase == SummaryPhase.SETTLED_UNDELIVERED &&
            current.workerDone && current.pendingCloses == 0 && current.publicationSettled && request.settlement != null
    private fun summaryTerminalLocked(request: SummaryRequest): SummaryTerminal? {
        val settled = request.settlement ?: return SummaryTerminal.EngineFailure
        return when {
            !settled.cleanupSucceeded -> SummaryTerminal.CleanupUnknown
            request.outputLimit -> SummaryTerminal.OutputLimit
            !summaryEpochMatchesLocked(request) || request.sourceRevoked || !request.access.locallyActive -> SummaryTerminal.Withdrawn
            request.cancelled || !request.contentAllowed -> SummaryTerminal.Cancelled
            settled.result == Status.LIMIT -> SummaryTerminal.GenerationLimit
            settled.result == Status.OVERFLOW -> SummaryTerminal.ResourceLimit
            settled.result == Status.CANCELLED -> SummaryTerminal.Cancelled
            settled.result != Status.DONE -> SummaryTerminal.EngineFailure
            else -> null
        }
    }
    private fun deliverSummary(request: SummaryRequest) {
        // Called only inside RuntimePublicationLane's actual receipt attempt.
        val current = synchronized(lock) {
            request.current?.takeIf { summaryFinalCurrentLocked(it, request, request.access) }
        } ?: return
        val access = request.access
        var owned: ByteArray? = null
        try {
            val allowedBeforeDecode = access.allowed() // External reads outside the policy lock.
            val preliminary = synchronized(lock) {
                if (!summaryFinalCurrentLocked(current, request, access) ||
                    !cacheSummaryAccessLocked(current, request, access, allowedBeforeDecode)) return
                owned = request.pendingBytes
                request.pendingBytes = null
                summaryTerminalLocked(request)
            }
            var decoded: String? = null
            var decodingFailed = false
            if (preliminary == null) {
                decoded = try {
                    Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(owned ?: ByteArray(0))).toString()
                } catch (_: java.nio.charset.CharacterCodingException) { decodingFailed = true; null }
            }
            val allowedBeforeFinish = access.allowed() // Recheck after decode, still outside lock.
            val terminal = synchronized(lock) {
                if (!summaryFinalCurrentLocked(current, request, access) ||
                    !cacheSummaryAccessLocked(current, request, access, allowedBeforeFinish)) return
                val final = summaryTerminalLocked(request) ?: when {
                    decodingFailed -> SummaryTerminal.EngineFailure
                    else -> SummaryTerminal.Generated(decoded ?: "")
                }
                request.phase = SummaryPhase.DELIVERED
                final
            }
            try { request.listener(request.ticket, SummaryEvent.Finished(terminal)) } catch (_: RuntimeException) {
                // Non-text Withdrawn remains a guarded final; it does not assert cleanup/OFF.
            }
        } finally { owned?.fill(0) }
    }

    private fun checkSummaryAccess(current: Job, request: SummaryRequest) {
        checkCancellation(current)
        if (!summaryWorkAllowed(current, request)) {
            cancelSummary(request.owner, request.ticket)
            throw CancellationException()
        }
    }
    private fun generateSummary(current: Job, prompt: ByteArray, request: SummaryRequest): Status {
        var engine: Engine? = null
        var handle = 0L
        var loadObservation = 0L
        var primary: Throwable? = null
        try {
            checkSummaryAccess(current, request)
            use(current) { store.verify { !summaryWorkAllowed(current, request) } }
            checkSummaryAccess(current, request)
            engine = use(current) { engineFactory().also { engine = it; synchronized(lock) { current.engine = it } } }
            checkSummaryAccess(current, request)
            handle = use(current) { checkNotNull(engine).create().also { handle = it; synchronized(lock) { current.handle = it } } }
            if (current.cancelled.get() && handle != 0L) checkNotNull(engine).cancel(handle)
            checkSummaryAccess(current, request)
            if (handle == 0L) throw IllegalStateException()
            loadObservation = MemoryResourceProbe.qwenLoadBegin()
            val loaded = use(current) { checkNotNull(engine).load(handle, store.modelFile.absolutePath) }
            MemoryResourceProbe.qwenLoadEnd(loadObservation)
            if (!loaded) throw IllegalStateException()
            checkSummaryAccess(current, request)
            val generateObservation = MemoryResourceProbe.generateBegin()
            val result = use(current) { checkNotNull(engine).generate(handle, prompt) { borrowed ->
                try {
                    val access = request.access
                    val allowed = access.allowed() // External guard before accepting this borrowed prefix.
                    var cancel = false
                    synchronized(lock) {
                        if (cacheSummaryAccessLocked(current, request, access, allowed) && job === current &&
                            request.phase == SummaryPhase.ACTIVE && summaryEpochMatchesLocked(request) &&
                            !request.sourceRevoked && access.locallyActive && !request.cancelled &&
                            !current.cancelled.get() && inference.canExecute(current.lease) && request.contentAllowed) {
                            if (borrowed.size > 4096) {
                                request.outputLimit = true
                                request.contentAllowed = false
                                cancel = true
                            } else {
                                val replacement = borrowed.copyOf()
                                current.summaryBytes?.fill(0)
                                current.summaryBytes = replacement
                            }
                        } else if (!current.cancelled.get()) cancel = true
                    }
                    if (cancel) cancelSummary(request.owner, request.ticket)
                } finally { borrowed.fill(0) }
            } }
            MemoryResourceProbe.generateEnd(generateObservation)
            checkSummaryAccess(current, request)
            return when (result) { 0 -> Status.DONE; 1 -> Status.LIMIT; 2 -> Status.CANCELLED; 3 -> Status.OVERFLOW; else -> Status.ERROR }
        } catch (failure: Throwable) { primary = failure; throw failure }
        finally {
            synchronized(lock) {
                current.engine = null; current.handle = 0
                if (request.phase == SummaryPhase.ACTIVE) request.phase = SummaryPhase.CLEANUP_PENDING
            }
            try {
                if (handle != 0L) engine?.let { it.close(handle); MemoryResourceProbe.workerClosed(loadObservation) }
            } catch (failure: Throwable) {
                synchronized(lock) { current.cleanupSucceeded = false }
                val original = primary
                if (original == null) throw failure else if (original !== failure) original.addSuppressed(failure)
            } finally { prompt.fill(0) }
        }
    }

    /** Same publication receipt/ACK ledger for progress and the settled final. */
    private fun postSummaryPublication(current: Job, request: SummaryRequest, final: Boolean = false,
        reserved: Boolean = false, action: () -> Unit) {
        if (!reserved) synchronized(lock) { current.pendingPublications++ }
        val acked = AtomicBoolean(false)
        val ack = {
            acked.set(true)
            if (final) synchronized(lock) {
                request.pendingBytes?.fill(0); request.pendingBytes = null
                if (request.phase == SummaryPhase.SETTLED_UNDELIVERED) withdrawSummaryLocked(request)
            }
        }
        fun discard() {
            if (acked.compareAndSet(false, true)) {
                try { ack() } finally { acknowledge(current) }
            }
        }
        fun dispatch() {
            try { deliver(current, action, ack, reserved = true) }
            catch (failure: Throwable) {
                // The lane ACKs delivery/discard. Only a pre-handoff failure needs fallback.
                try { discard() } catch (cleanup: Throwable) {
                    if (cleanup !== failure) failure.addSuppressed(cleanup)
                }
                throw failure
            }
        }
        var accepted = false
        var primary: Throwable? = null
        try {
            // Allocation failure must discard the already reserved final through this finally.
            // A held final retains its reservation, never an open publication attempt.
            val dispatched = if (final) AtomicBoolean(false) else null
            val delivery = if (dispatched != null) Runnable {
                check(Looper.myLooper() === Looper.getMainLooper())
                if (dispatched.compareAndSet(false, true)) dispatch()
            } else null
            accepted = main.post {
                if (delivery == null) dispatch()
                else try {
                    val receiver = summaryFinalDeliveryReceiver
                    if (receiver == null) delivery.run() else receiver(delivery)
                } catch (failure: Throwable) {
                    // Once dispatched, the actual lane owns ACK even if delivery is deferred.
                    // A receiver failure before dispatch revokes a queued copy of this exact task.
                    if (dispatched?.compareAndSet(false, true) == true) try { discard() }
                    catch (cleanup: Throwable) {
                        if (cleanup !== failure) failure.addSuppressed(cleanup)
                    }
                    throw failure
                }
            }
        } catch (failure: Throwable) { primary = failure; throw failure }
        finally {
            if (!accepted) try { discard() } catch (cleanup: Throwable) {
                val original = primary
                if (original == null) throw cleanup else if (original !== cleanup) original.addSuppressed(cleanup)
            }
        }
    }

    private fun recordDownloadDiagnostic(action: (DeviceDiagnosticSink) -> Unit) {
        try {
            val sink = diagnosticSink ?: activeDownloadDiagnostics(application) ?: return
            action(sink)
        } catch (_: Throwable) { /* Diagnostics cannot affect admission, IO or cleanup. */ }
    }
    private fun emitDownloadState(current: Job) {
        if (!current.downloading) return
        recordDownloadDiagnostic { sink ->
            val events = synchronized(lock) {
                val busy = job === current
                val error = current.downloadError
                val stage = when {
                    !current.cleanupSucceeded -> DiagnosticStage.UNKNOWN
                    !busy && error != null -> DiagnosticStage.FAILED
                    !busy && current.cancelled.get() && !current.committed -> DiagnosticStage.CANCELLED
                    !busy && current.committed && current.result == Status.INSTALLED -> DiagnosticStage.SETTLED
                    !busy -> DiagnosticStage.FAILED
                    current.committed || current.workerDone || current.cancelled.get() -> DiagnosticStage.RELEASING
                    else -> DiagnosticStage.CONNECTING
                }
                val code = when {
                    !current.cleanupSucceeded -> DiagnosticCode.CLEANUP_UNKNOWN
                    error == DownloadError.DEADLINE -> DiagnosticCode.TIMEOUT
                    error == DownloadError.METERED -> DiagnosticCode.ACCESS_DENIED
                    error == DownloadError.NETWORK || error == DownloadError.STORAGE -> DiagnosticCode.IO_ERROR
                    error != null -> DiagnosticCode.UNKNOWN
                    stage == DiagnosticStage.SETTLED -> DiagnosticCode.READY
                    stage == DiagnosticStage.FAILED -> DiagnosticCode.UNKNOWN
                    else -> DiagnosticCode.NONE
                }
                val failure = when (error) {
                    DownloadError.DEADLINE -> DiagnosticFailure.TIMEOUT
                    DownloadError.NETWORK, DownloadError.STORAGE -> DiagnosticFailure.IO
                    null -> if (current.cleanupSucceeded) DiagnosticFailure.NONE else DiagnosticFailure.OTHER
                    else -> DiagnosticFailure.OTHER
                }
                DeviceDiagnosticEvent.Stage(DiagnosticArea.DOWNLOAD, stage, code,
                    if (busy) DiagnosticFlag.YES else DiagnosticFlag.NO) to
                    DeviceDiagnosticEvent.Download(stage, current.progress?.bytes ?: 0L,
                        store.expectedSize, null, failure)
            }
            sink.record(events.first)
            sink.record(events.second)
        }
    }
    fun download(owner: Long): Boolean = download(owner, allowMetered = false)
    fun download(owner: Long, allowMetered: Boolean): Boolean {
        check(Looper.myLooper() == Looper.getMainLooper())
        val epoch = epochFor(owner) ?: return false
        return start(owner, epoch, downloadRequest = true, allowMetered = allowMetered) { current ->
            try {
                downloadGuard(current)
                try { use(current) { store.preflight() } } catch (failure: Exception) {
                    if (failure !is CancellationException) synchronized(lock) { current.downloadError = DownloadError.STORAGE }
                    throw failure
                }
                downloadGuard(current)
                // Retain the actual Closeable even if a held factory returns after cancellation.
                use(current) {
                    val transport = downloadFactory()
                    synchronized(lock) { current.stream = transport }
                }
                downloadGuard(current)
                val transport = synchronized(lock) { current.stream as DeviceModelDownload }
                val input = use(current) { transport.open { bytes ->
                    downloadGuard(current)
                    downloadProgress(current, bytes)
                } }
                downloadGuard(current)
                use(current) { store.install(input, null, commitGate = { commit ->
                    downloadGuard(current)
                    synchronized(lock) {
                        checkCancellation(current)
                        commit()
                        current.committed = true
                    }
                }) { current.cancelled.get() || !inference.canExecute(current.lease) } }
                Status.INSTALLED
            } catch (failure: Exception) {
                synchronized(lock) {
                    if (!current.cancelled.get() && current.downloadError == null) current.downloadError = DownloadError.TRANSFER
                }
                throw failure
            } finally { scheduleSourceClose(current) }
        }
    }
    // Existing subscriber epoch, not a new publication capability. Called under lock.
    private fun downloadOwnerCurrentLocked(current: Job): Boolean {
        val epoch = current.downloadEpoch ?: return false
        return epoch.global == cancellationEpoch && epoch.owner == ownerEpochs[current.owner] &&
            subscribers.containsKey(current.owner)
    }
    private fun downloadGuard(current: Job): Long {
        checkCancellation(current)
        val network = downloadNetwork()
        val now = downloadClock()
        synchronized(lock) {
            checkCancellation(current)
            if (job !== current || !downloadOwnerCurrentLocked(current)) throw CancellationException()
            // Commit already won: a final VERIFYING observation cannot revoke the installed file.
            if (current.committed) return checkNotNull(current.downloadLastClock)
            val start = current.downloadStarted ?: throw java.io.IOException("Download clock")
            val last = current.downloadLastClock ?: start
            if (now < 0 || now < last || now < start) throw java.io.IOException("Download clock")
            current.downloadLastClock = now
            if (now - start >= DOWNLOAD_DEADLINE_MILLIS) {
                current.downloadError = DownloadError.DEADLINE
                throw java.io.IOException("Download deadline")
            }
            if (network == DeviceModelNetwork.OFFLINE) {
                current.downloadError = DownloadError.NETWORK
                throw java.io.IOException("Download network")
            }
            if (network == DeviceModelNetwork.METERED && !current.allowMetered) {
                current.downloadError = DownloadError.METERED
                throw java.io.IOException("Download metered")
            }
        }
        return now
    }
    private fun downloadProgress(current: Job, bytes: Long) {
        val now = downloadGuard(current)
        var schedule = false
        var delay = 0L
        synchronized(lock) {
            if (bytes !in 0..store.expectedSize || bytes < (current.progress?.bytes ?: 0L)) throw java.io.IOException("Download progress")
            val phase = when {
                bytes == store.expectedSize -> DownloadPhase.VERIFYING
                bytes > 0 -> DownloadPhase.RECEIVING
                else -> DownloadPhase.CONNECTING
            }
            current.progress = DownloadProgress(phase, bytes, store.expectedSize)
            if (!current.progressPending) {
                current.progressPending = true
                schedule = true
                current.pendingPublications++
                delay = current.progressLastPublished?.let { maxOf(0L, 250L - (now - it)) } ?: 0L
            }
        }
        if (schedule) {
            val posted = main.postDelayed({
                deliver(current, {
                    val committedTime = synchronized(lock) {
                        if (job !== current || current.cancelled.get() || !downloadOwnerCurrentLocked(current)) return@deliver
                        if (current.committed) current.downloadLastClock else null
                    }
                    val publishedAt = committedTime ?: try { downloadGuard(current) } catch (_: Exception) {
                        // Commit may win while the fresh network/clock observation is held.
                        synchronized(lock) {
                            if (job === current && current.committed && downloadOwnerCurrentLocked(current)) current.downloadLastClock
                            else null
                        } ?: run {
                            synchronized(lock) {
                                if (job === current && !current.committed && current.downloadError == null)
                                    current.downloadError = DownloadError.TRANSFER
                            }
                            cancelDownload(current)
                            return@deliver
                        }
                    }
                    val delivery = synchronized(lock) {
                        val listener = subscribers[current.owner]
                        if (job !== current || current.cancelled.get() || listener == null || !downloadOwnerCurrentLocked(current)) null
                        else {
                            current.visibleProgress = current.progress
                            current.progressLastPublished = publishedAt
                            listener to stateLocked(current.owner)
                        }
                    }
                    if (delivery != null) recordDownloadDiagnostic { sink ->
                        val progress = delivery.second.download
                        if (progress != null) sink.record(DeviceDiagnosticEvent.Download(
                            if (progress.phase == DownloadPhase.CONNECTING) DiagnosticStage.CONNECTING else DiagnosticStage.DOWNLOADING,
                            progress.bytes, progress.total, null, DiagnosticFailure.NONE))
                    }
                    delivery?.let { it.first(it.second, null) }
                }, ack = { synchronized(lock) { current.progressPending = false } }, reserved = true)
            }, delay)
            if (!posted) {
                synchronized(lock) { current.progressPending = false }
                acknowledge(current)
                throw java.io.IOException("Download progress dispatch")
            }
        }
    }
    private fun beginDownloadObservation(current: Job) {
        try {
            val now = downloadClock()
            if (now < 0) throw java.io.IOException("Download clock")
            synchronized(lock) {
                current.downloadStarted = now; current.downloadLastClock = now
                current.progress = DownloadProgress(DownloadPhase.CONNECTING, 0, store.expectedSize)
                current.visibleProgress = current.progress
                current.progressLastPublished = now
            }
        } catch (_: Exception) { synchronized(lock) { current.downloadError = DownloadError.TRANSFER } }
        val poll = object : Runnable {
            override fun run() {
                synchronized(lock) { if (job !== current || current.workerDone || current.committed) return }
                try { downloadGuard(current) } catch (_: CancellationException) { return }
                catch (_: Exception) {
                    synchronized(lock) { if (current.downloadError == null) current.downloadError = DownloadError.TRANSFER }
                    cancelDownload(current); return
                }
                if (!main.postDelayed(this, 250)) {
                    synchronized(lock) { current.downloadError = DownloadError.TRANSFER }
                    cancelDownload(current)
                }
            }
        }
        current.downloadPoll = poll
        if (!main.postDelayed(poll, 250)) {
            synchronized(lock) { current.downloadError = DownloadError.TRANSFER }
            cancelDownload(current)
        }
    }
    private fun cancelDownload(current: Job) {
        synchronized(lock) {
            if (job !== current || current.committed || current.cancelled.get()) return
            current.cancelled.set(true)
            ownerEpochs[current.owner]?.let { ownerEpochs[current.owner] = it + 1 }
            status = Status.STOPPING
        }
        scheduleSourceClose(current)
        emitDownloadState(current)
        publish()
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
            summaries.values.filter { owner == null || it.owner == owner }.forEach { requestSummaryCancellationLocked(it) }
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
        emitDownloadState(target.first)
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
                    if (current.downloading) synchronized(lock) { current.cleanupSucceeded = false }
                    // A completed provider close exception cannot undo the model's committed install.
                    // It is not a native engine cleanup failure; retain the established v0.4 contract.
                } catch (_: LinkageError) {
                    synchronized(lock) { current.cleanupSucceeded = false }
                } catch (_: OutOfMemoryError) {
                    synchronized(lock) { current.cleanupSucceeded = false }
                } catch (failure: Throwable) {
                    if (current.downloading) synchronized(lock) { current.cleanupSucceeded = false }
                    throw failure
                } finally {
                    synchronized(lock) {
                        current.stream = null
                        current.pendingCloses--
                        completeIfSettled(current)
                    }
                    emitDownloadState(current)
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
        lastDownloadError = current.downloadError
        status = when {
            current.downloadError != null && !current.committed -> Status.ERROR
            !current.cleanupSucceeded -> Status.ERROR
            current.cancelled.get() && !current.committed -> Status.CANCELLED
            else -> current.result
        }
        val summaryFinal = current.summary?.let { request ->
            request.settlement = SummarySettlement(current.result, current.cleanupSucceeded)
            if (request.phase == SummaryPhase.WITHDRAWN) {
                current.summaryBytes?.fill(0); current.summaryBytes = null
                null
            } else {
                request.pendingBytes = current.summaryBytes
                current.summaryBytes = null
                request.phase = SummaryPhase.SETTLED_UNDELIVERED
                // Reserve before completeIfSettled can close the original receipt.
                current.pendingPublications++
                request
            }
        }
        inference.complete(current.lease, current.cleanupSucceeded)
        current.publicationSettled = true
        if (current.outputs.isEmpty() && current.pendingPublications == 0) inference.authority.closePublication(current.publication)
        if (summaryFinal != null) postSummaryPublication(current, summaryFinal, final = true, reserved = true) {
            deliverSummary(summaryFinal)
        }
    }

    private fun start(owner: Long, epoch: Epoch,
        observation: VoiceAdmissionTraceContext? = VoiceAdmissionTrace.capture(), traceHost: Int? = null,
        summary: SummaryRequest? = null, downloadRequest: Boolean = false, allowMetered: Boolean = false,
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
                    it.summary = summary
                    it.downloading = downloadRequest; it.allowMetered = allowMetered
                    it.downloadEpoch = if (downloadRequest) epoch else null
                    lastDownloadError = null
                    summary?.current = it
                    observe(it, VoiceAdmissionEvent.ADMISSION, VoiceAdmissionStage.ACCEPT, result = VoiceAdmissionResult.ACCEPTED)
                }
            } catch (_: OutOfMemoryError) {
                inference.complete(lease, true)
                return false
            }
        }
        if (downloadRequest) { beginDownloadObservation(current); emitDownloadState(current) }
        publish()
        val timeout = Runnable {
            synchronized(lock) { if (job !== current) return@Runnable }
            if (current.downloading) {
                synchronized(lock) {
                    if (job !== current || current.committed) return@Runnable
                    current.downloadError = DownloadError.DEADLINE
                }
                cancelDownload(current)
                return@Runnable
            }
            val request = current.summary
            if (request == null) cancel(current.owner, VoiceAdmissionReason.DEADLINE, current.observation, current.traceHost)
            else cancelSummary(request.owner, request.ticket)
        }
        main.postDelayed(timeout, if (downloadRequest) DOWNLOAD_DEADLINE_MILLIS else deadlineMillis)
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
                current.downloadPoll?.let { main.removeCallbacks(it) }
                synchronized(lock) {
                    current.result = result
                    current.workerDone = true
                    completeIfSettled(current)
                }
                emitDownloadState(current)
                publish()
                } catch (cleanup: Throwable) {
                    val original = primary
                    if (original == null) throw cleanup else if (original !== cleanup) original.addSuppressed(cleanup)
                }
                }
            }
            // A rejected executor must leave the preceding owner's pending output untouched.
            if (subscribers.containsKey(owner)) {
                summaries.remove(owner)?.let(::withdrawSummaryLocked)
                lastAcceptedJobByOwner[owner]?.let { previous ->
                    previous.outputs.forEach { output -> output.text = null }
                    inference.authority.revokePublication(previous.publication)
                    inference.authority.closePublication(previous.publication)
                }
                lastAcceptedJobByOwner[owner] = current
                summary?.let { summaries[owner] = it }
            } else summary?.let(::withdrawSummaryLocked)
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            summary?.let { synchronized(lock) { withdrawSummaryLocked(it) } }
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
                subscribers.map { (id, listener) -> Triple(listener, stateLocked(id), if (current?.owner == id) output else null) }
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
            summaries.values.forEach(::withdrawSummaryLocked); summaries.clear()
            lastAcceptedJobByOwner.clear()
            subscribers.clear(); ownerEpochs.clear(); latestJob = null
        }
        main.removeCallbacksAndMessages(null)
    }
    companion object {
        const val DOWNLOAD_DEADLINE_MILLIS = 1_800_000L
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
