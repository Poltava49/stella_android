package com.samantha.assistant

import android.os.SystemClock
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Test-only observation of one fresh coordinator, never a request owner. */
internal class LlmTerminalObserver(
    private val now: () -> Long = SystemClock::elapsedRealtime,
    private val budgetMillis: Long = 120_000L,
    private val beforeTimeoutSnapshot: () -> Unit = {},
) {
    internal data class Outcome(val status: LocalLlmCoordinator.Status?, val timedOut: Boolean)
    private data class Gate(val deadline: Long? = null, val outcome: Outcome? = null, val closed: Boolean = false)
    private val gate = AtomicReference(Gate())
    private val settled = CountDownLatch(1)

    init { require(budgetMillis in 1..120_000L) }

    /** Called on main immediately before the explicit click; no intervening main turn. */
    fun arm(initial: LocalLlmCoordinator.State) {
        check(initial.status == LocalLlmCoordinator.Status.IDLE && !initial.busy)
        val current = gate.get()
        check(current == Gate())
        check(gate.compareAndSet(current, Gate(deadline = now() + budgetMillis)))
    }

    /** Called on main. Intentionally ignores answer text and never waits or asserts. */
    fun observe(state: LocalLlmCoordinator.State) {
        if (state.busy || state.status == LocalLlmCoordinator.Status.IDLE) return
        while (true) {
            val current = gate.get()
            val deadline = current.deadline ?: return
            if (current.closed || current.outcome != null) return
            val outcome = Outcome(state.status, now() >= deadline)
            if (gate.compareAndSet(current, current.copy(outcome = outcome))) {
                settled.countDown()
                return
            }
        }
    }

    fun remainingMillis(): Long = gate.get().deadline?.let { (it - now()).coerceAtLeast(0L) } ?: 0L

    /** Only the test thread may call this. Every non-success terminal is an explicit FAIL. */
    fun awaitSuccess(): Outcome {
        check(gate.get().deadline != null)
        settled.await(remainingMillis(), TimeUnit.MILLISECONDS)
        while (gate.get().outcome == null) {
            beforeTimeoutSnapshot()
            val current = gate.get()
            // The callback may have won since the loop condition; never replace its first result.
            if (current.outcome != null) break
            if (gate.compareAndSet(current, current.copy(outcome = Outcome(null, true)))) break
        }
        val result = checkNotNull(gate.get().outcome)
        if (result.timedOut || result.status !in setOf(LocalLlmCoordinator.Status.DONE, LocalLlmCoordinator.Status.LIMIT)) {
            throw AssertionError("LLM terminal status=${result.status} timeout=${result.timedOut}")
        }
        return result
    }

    /** Finalize diagnostics before removing our token; preserve the primary failure. */
    fun finish(primary: Throwable?, report: () -> Unit, unsubscribe: () -> Unit) {
        var failure = primary
        fun retain(next: Throwable) {
            if (failure == null) failure = next else if (failure !== next) failure!!.addSuppressed(next)
        }
        try { report() } catch (next: Throwable) { retain(next) }
        finally {
            while (true) {
                val current = gate.get()
                if (gate.compareAndSet(current, current.copy(closed = true))) break
            }
            try { unsubscribe() } catch (next: Throwable) { retain(next) }
        }
        if (failure != null && primary == null) throw failure!!
    }
}
