package com.samantha.assistant

import com.samantha.core.WebSearchController
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

internal class CredentialStatus(val configured: Boolean, val revision: Long) {
    override fun toString() = "CredentialStatus"
}
internal sealed class CredentialResult<out T> {
    class Success<T>(val value: T) : CredentialResult<T>()
    data object Failure : CredentialResult<Nothing>()
    final override fun toString() = "CredentialResult"
}
internal interface WebSearchCredentialStore {
    fun status(): CredentialResult<CredentialStatus>
    fun replace(value: CharArray): CredentialResult<CredentialStatus>
    fun delete(): CredentialResult<CredentialStatus>
    fun readForRevision(expectedRevision: Long, use: (CharArray) -> WebSearchController.Outcome): WebSearchController.Outcome
}
internal fun interface DispatchGate {
    fun allowed(request: WebSearchController.Request): Boolean
}
internal fun interface SearchTransport {
    fun execute(request: WebSearchController.Request, deadlineElapsedMs: Long,
        cancellation: SearchCancellation, gate: DispatchGate): WebSearchController.Outcome
}
internal class SearchCancelled : IOException("Search cancelled")

/** A bounded cleanup owner. IO registration and normal close belong to the transport worker. */
internal class SearchCancellation {
    private val lock = Any()
    private val resources = ArrayList<() -> Unit>()
    @Volatile var isCancelled = false
        private set
    @Volatile var cleanupFailed = false
        private set
    @Volatile private var cleanupThread: Thread? = null

    // State TERMINATED, rather than a callback from finally, proves the closer has exited.
    val cleanupTerminated: Boolean get() = synchronized(lock) {
        cleanupThread?.state?.let { it == Thread.State.TERMINATED } ?: true
    }

    fun registerClose(close: () -> Unit) {
        val once = AtomicBoolean()
        val guarded = { if (once.compareAndSet(false, true)) safelyClose(close) }
        val late = synchronized(lock) {
            if (isCancelled) true else { resources.add(guarded); false }
        }
        if (late) guarded()
    }

    fun throwIfCancelled() { if (isCancelled) throw SearchCancelled() }

    /** Called on main: invalidation is immediate; potentially blocking close never runs there. */
    fun cancel() {
        synchronized(lock) {
            if (isCancelled) return
            isCancelled = true
            val pending = resources.asReversed().toList()
            resources.clear()
            if (pending.isEmpty()) return
            try {
                val closer = Thread({ pending.forEach { it() } }, "samantha-search-close").apply { isDaemon = true }
                cleanupThread = closer
                closer.start()
            } catch (_: Throwable) { cleanupFailed = true }
        }
    }

    /** Finally on the actual transport worker; the coordinator still waits for both thread exits. */
    fun closeResources() {
        val pending = synchronized(lock) { resources.asReversed().toList().also { resources.clear() } }
        pending.forEach { it() }
    }

    private fun safelyClose(close: () -> Unit) {
        try { close() } catch (_: Throwable) { cleanupFailed = true }
    }
    override fun toString() = "SearchCancellation"
}
