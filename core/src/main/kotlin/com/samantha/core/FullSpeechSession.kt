package com.samantha.core

/** Original anchors only; this view cannot renew a deadline or issue an operation. */
sealed interface FullSpeechTiming {
    val phase: SpeechPhase
    val createdAtMs: Long
    val phaseStartedAtMs: Long
}

/** Sequential full speech protocol. Native operations and source/access guards belong to the caller. */
class FullSpeechSession(val token: Long, plan: FullSpeechPlan, private val nowMillis: () -> Long) {
    private var chunks: List<String>? = plan.chunks
    private val chunkCount = plan.chunks.size
    private var chunkIndex = 0
    private var phase = SpeechPhase.INITIALIZING
    private var error: FullSpeechError? = null
    private val createdAt = nowMillis()
    private var phaseStartedAt = createdAt
    private var terminal: SpeechPhase? = null
    private var issued = false
    private var began = false
    private var observedStart = false
    private var anyBegan = false

    private class Timing(
        override val phase: SpeechPhase,
        override val createdAtMs: Long,
        override val phaseStartedAtMs: Long,
    ) : FullSpeechTiming

    @Synchronized
    fun timing(): FullSpeechTiming = Timing(phase, createdAt, phaseStartedAt)

    val snapshot: FullSpeechSnapshot
        @Synchronized get() = FullSpeechSnapshot(phase, error, chunkIndex, chunkCount)

    @Synchronized
    fun initialized(requestToken: Long, voiceReady: Boolean): Boolean {
        if (requestToken != token) return false
        val now = nowMillis()
        tickAt(now)
        if (phase != SpeechPhase.INITIALIZING) return false
        if (!voiceReady) {
            stopping(SpeechPhase.FAILED, FullSpeechError.VOICE_UNAVAILABLE, now)
            return false
        }
        phase = SpeechPhase.CONNECTING
        phaseStartedAt = now
        return true
    }

    /** Each request follows fresh caller-side route/access guards, including between chunks. */
    @Synchronized
    fun confirmRoute(requestToken: Long): FullSpeechRequest? {
        if (requestToken != token) return null
        val now = nowMillis()
        tickAt(now)
        if (phase == SpeechPhase.CONNECTING) {
            phase = SpeechPhase.SPEAKING
            phaseStartedAt = now
        }
        if (phase != SpeechPhase.SPEAKING || issued) return null
        issued = true
        return FullSpeechRequest(checkNotNull(chunks)[chunkIndex], currentId())
    }

    @Synchronized
    fun begin(requestToken: Long, id: String): Boolean {
        if (!matches(requestToken, id)) return false
        tickAt(nowMillis())
        if (phase != SpeechPhase.SPEAKING || began) return false
        began = true
        anyBegan = true
        return true
    }

    @Synchronized
    fun started(requestToken: Long, id: String): Boolean {
        if (!matches(requestToken, id)) return false
        tickAt(nowMillis())
        if (phase != SpeechPhase.SPEAKING || !began || observedStart) return false
        observedStart = true
        return true
    }

    @Synchronized
    fun done(requestToken: Long, id: String): Boolean {
        if (!matches(requestToken, id)) return false
        val now = nowMillis()
        tickAt(now)
        if (phase != SpeechPhase.SPEAKING || !began || !observedStart) return false
        if (chunkIndex == chunkCount - 1) {
            stopping(SpeechPhase.COMPLETED, null, now)
        } else {
            chunkIndex++
            issued = false
            began = false
            observedStart = false
            phaseStartedAt = now
        }
        return true
    }

    @Synchronized
    fun fail(requestToken: Long, reason: FullSpeechError): Boolean {
        if (requestToken != token) return false
        val now = nowMillis()
        tickAt(now)
        if (phase == SpeechPhase.STOPPING) {
            if (terminal != SpeechPhase.COMPLETED) return false
            terminal = SpeechPhase.FAILED
            error = reason
            return true
        }
        if (!active()) return false
        stopping(SpeechPhase.FAILED, reason, now)
        return true
    }

    @Synchronized
    fun fail(requestToken: Long, id: String, reason: FullSpeechError): Boolean {
        if (!matches(requestToken, id) || !began) return false
        return fail(requestToken, reason)
    }

    @Synchronized
    fun cancel(requestToken: Long): Boolean {
        if (requestToken != token) return false
        val now = nowMillis()
        tickAt(now)
        if (phase == SpeechPhase.STOPPING) {
            if (terminal != SpeechPhase.COMPLETED) return false
            terminal = SpeechPhase.CANCELLED
            error = null
            return true
        }
        if (!active()) return false
        stopping(SpeechPhase.CANCELLED, null, now)
        return true
    }

    @Synchronized
    fun cleanupComplete(requestToken: Long, stopSucceeded: Boolean, resourcesReleased: Boolean): Boolean {
        if (requestToken != token || phase != SpeechPhase.STOPPING) return false
        tickAt(nowMillis())
        if (phase != SpeechPhase.STOPPING) return false
        if ((!anyBegan || stopSucceeded) && resourcesReleased) phase = checkNotNull(terminal)
        else {
            phase = SpeechPhase.FAILED
            error = FullSpeechError.CLEANUP_ERROR
        }
        return true
    }

    @Synchronized
    fun tick() = tickAt(nowMillis())

    private fun currentId() = "samantha-full-speech-$token-$chunkIndex"

    private fun matches(requestToken: Long, id: String) =
        requestToken == token && issued && id == currentId()

    private fun active() = phase == SpeechPhase.INITIALIZING ||
        phase == SpeechPhase.CONNECTING || phase == SpeechPhase.SPEAKING

    private fun stopping(target: SpeechPhase, reason: FullSpeechError?, now: Long) {
        terminal = target
        error = reason
        phase = SpeechPhase.STOPPING
        phaseStartedAt = now
        // Drop this session's references; immutable strings already given to a driver cannot be erased here.
        chunks = null
    }

    private fun tickAt(now: Long) {
        if (phase == SpeechPhase.STOPPING) {
            if (now - phaseStartedAt >= CLEANUP_TIMEOUT_MILLIS) {
                phase = SpeechPhase.FAILED
                error = FullSpeechError.CLEANUP_ERROR
            }
            return
        }
        if (!active()) return
        if (now - createdAt >= TOTAL_TIMEOUT_MILLIS) {
            stopping(SpeechPhase.FAILED, FullSpeechError.TOTAL_TIMEOUT, now)
            return
        }
        val elapsed = now - phaseStartedAt
        val timeout = when (phase) {
            SpeechPhase.INITIALIZING -> if (elapsed >= INIT_TIMEOUT_MILLIS) FullSpeechError.INIT_TIMEOUT else null
            SpeechPhase.CONNECTING -> if (elapsed >= ROUTE_TIMEOUT_MILLIS) FullSpeechError.ROUTE_TIMEOUT else null
            SpeechPhase.SPEAKING -> if (elapsed >= CHUNK_TIMEOUT_MILLIS) FullSpeechError.CHUNK_TIMEOUT else null
            else -> null
        }
        if (timeout != null) stopping(SpeechPhase.FAILED, timeout, now)
    }

    companion object {
        const val INIT_TIMEOUT_MILLIS = 5000L
        const val ROUTE_TIMEOUT_MILLIS = 5000L
        const val CHUNK_TIMEOUT_MILLIS = 60000L
        const val TOTAL_TIMEOUT_MILLIS = 1200000L
        const val CLEANUP_TIMEOUT_MILLIS = 5000L
    }
}
