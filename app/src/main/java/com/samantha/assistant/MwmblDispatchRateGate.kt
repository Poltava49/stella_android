package com.samantha.assistant

import java.util.concurrent.locks.ReentrantLock

/** Only rate admission. Existing request/owner/revision commit remains the dispatch authority. */
internal class MwmblDispatchRateGate {
    enum class Decision { DISPATCHED, RATE_LIMITED, INVALID_CLOCK }
    private val lock = ReentrantLock()
    private var lastClock: Long? = null
    private var lastDispatch: Long? = null

    /** No waiting/queue: even an in-progress connect cannot queue another network operation. */
    fun dispatch(clock: () -> Long, operation: () -> Unit): Decision = dispatch(clock, {}, operation)

    fun dispatch(clock: () -> Long, beforeDispatch: () -> Unit, operation: () -> Unit): Decision {
        if (!lock.tryLock()) return Decision.RATE_LIMITED
        try {
            beforeDispatch()
            val now = clock()
            if (now < 0 || lastClock?.let { now < it } == true) return Decision.INVALID_CLOCK
            lastClock = now
            if (lastDispatch?.let { now - it < 1000 } == true) return Decision.RATE_LIMITED
            // The one actual connect invocation immediately follows this monotonic anchor.
            // Failed/unknown connect still consumes it; no automatic retry is authorized.
            lastDispatch = now
            operation()
            return Decision.DISPATCHED
        } finally { lock.unlock() }
    }

    companion object {
        val shared = MwmblDispatchRateGate()
    }
}
