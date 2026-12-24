package com.samantha.assistant

import android.content.Context
import android.app.Application
import android.annotation.SuppressLint
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import com.samantha.core.LocalAnswerPolicy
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
    private class Job(val owner: Long) {
        val cancelled = AtomicBoolean(false)
        var engine: Engine? = null
        var handle = 0L
        var stream: Closeable? = null
        var committed = false
    }
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val closer = Executors.newSingleThreadExecutor()
    private val lock = Any()
    private var sequence = 0L
    private var job: Job? = null
    private var latestJob: Job? = null
    private var status = Status.IDLE
    private val subscribers = mutableMapOf<Long, (State, String?) -> Unit>()
    fun subscribe(listener: (State, String?) -> Unit): Long {
        val token = synchronized(lock) { (++sequence).also { subscribers[it] = listener } }
        publish()
        return token
    }
    fun unsubscribe(token: Long) { synchronized(lock) { subscribers.remove(token) }; cancel(token) }
    fun snapshot(): State = synchronized(lock) { State(job != null, store.exists(), status) }
    fun answer(owner: Long, question: String): Boolean {
        val prompt = try { LocalAnswerPolicy.prompt(question) } catch (_: Exception) {
            synchronized(lock) { if (job == null) status = Status.INVALID }; publish(); return false
        }
        val accepted = start(owner) { current ->
            var engine: Engine? = null
            var handle = 0L
            try {
                store.verify { current.cancelled.get() }
                checkCancellation(current)
                engine = engineFactory()
                handle = engine.create()
                synchronized(lock) { current.engine = engine; current.handle = handle }
                if (current.cancelled.get() && handle != 0L) engine.cancel(handle)
                checkCancellation(current)
                if (handle == 0L || !engine.load(handle, store.modelFile.absolutePath)) throw IllegalStateException()
                checkCancellation(current)
                val result = engine.generate(handle, prompt) { bytes ->
                    if (!current.cancelled.get()) publish(current, LocalAnswerPolicy.utf8Prefix(bytes))
                }
                if (current.cancelled.get() || result == 2) Status.CANCELLED else when (result) {
                    0 -> Status.DONE; 1 -> Status.LIMIT; 3 -> Status.OVERFLOW; else -> Status.ERROR
                }
            } finally {
                // Unpublish under the lookup lock before worker-owned free.
                synchronized(lock) {
                    current.handle = 0
                    current.engine = null
                }
                if (handle != 0L) engine?.close(handle)
                prompt.fill(0)
            }
        }
        if (!accepted) prompt.fill(0)
        return accepted
    }
    fun install(owner: Long, uri: Uri): Boolean = start(owner) { current ->
        checkCancellation(current)
        val (input, size) = source(uri)
        synchronized(lock) { current.stream = input }
        try { input.use {
            store.install(it, size, commitGate = { commit ->
                synchronized(lock) {
                    checkCancellation(current)
                    commit()
                    current.committed = true
                }
            }) { current.cancelled.get() }
        } } catch (failure: Exception) {
            // Commit is the linearization point. A provider close failure cannot undo it.
            if (!current.committed) throw failure
        } finally { synchronized(lock) { current.stream = null } }
        Status.INSTALLED
    }
    fun delete(owner: Long): Boolean = start(owner) { current -> checkCancellation(current); store.delete(); Status.DELETED }
    fun cancel(owner: Long? = null) {
        val stream = synchronized(lock) {
            val current = job ?: return
            if (owner != null && current.owner != owner) return
            if (current.committed) return
            current.cancelled.set(true)
            status = Status.STOPPING
            if (current.handle != 0L) current.engine?.cancel(current.handle)
            current.stream
        }
        if (stream != null) closer.execute { try { stream.close() } catch (_: Exception) { } }
        publish()
    }
    private fun start(owner: Long, operation: (Job) -> Status): Boolean {
        val current = synchronized(lock) {
            if (job != null || !subscribers.containsKey(owner)) return false
            Job(owner).also { job = it; latestJob = it; status = Status.BUSY }
        }
        publish()
        val timeout = Runnable { synchronized(lock) { if (job !== current) return@Runnable }; cancel(current.owner) }
        main.postDelayed(timeout, deadlineMillis)
        worker.execute {
            val result = try { operation(current) } catch (_: CancellationException) { Status.CANCELLED }
                catch (_: Exception) { if (current.cancelled.get()) Status.CANCELLED else Status.ERROR }
                catch (_: LinkageError) { Status.ERROR }
                catch (_: OutOfMemoryError) { Status.ERROR }
            main.removeCallbacks(timeout)
            synchronized(lock) { if (job === current) { job = null; status = if (current.cancelled.get() && !current.committed) Status.CANCELLED else result } }
            publish()
        }
        return true
    }
    private fun checkCancellation(current: Job) { if (current.cancelled.get()) throw CancellationException() }
    private fun publish(current: Job? = null, text: String? = null) {
        main.post {
            val delivery = synchronized(lock) {
                if (current != null && (latestJob !== current || current.cancelled.get())) return@post
                val state = State(job != null, store.exists(), status)
                subscribers.map { (id, listener) -> Triple(listener, state, if (current?.owner == id) text else null) }
            }
            delivery.forEach { (listener, state, answer) -> listener(state, answer) }
        }
    }
    internal fun shutdownForTests() {
        cancel()
        worker.shutdown()
        check(worker.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS))
        closer.shutdown()
        check(closer.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS))
        synchronized(lock) { subscribers.clear(); latestJob = null }
        main.removeCallbacksAndMessages(null)
    }
    companion object {
        /** Ownership transfers to install(), whose input.use closes it on every outcome. */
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
