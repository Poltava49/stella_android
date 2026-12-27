package com.samantha.core

sealed interface SpeechMessage {
    data object Saved : SpeechMessage
    data class SearchCount(val count: Int) : SpeechMessage
}

enum class SpeechPhase { INITIALIZING, CONNECTING, SPEAKING, STOPPING, COMPLETED, CANCELLED, FAILED }

enum class SpeechError {
    INVALID_MESSAGE, INIT_ERROR, VOICE_UNAVAILABLE, INIT_TIMEOUT, ROUTE_REJECTED, ROUTE_TIMEOUT,
    ROUTE_LOST, FOCUS_LOST, ACCESS_LOST, ENGINE_ERROR, PLAYBACK_TIMEOUT, CLEANUP_ERROR,
}

data class SpeechRequest(val message: SpeechMessage, val utteranceId: String)
data class SpeechSnapshot(val phase: SpeechPhase, val error: SpeechError?)

/** A single explicit request. This controller contains no raw text or native speech operations. */
class SpeechSession(val token: Long, private val message: SpeechMessage, private val nowMillis: () -> Long) {
    val utteranceId = "samantha-speech-$token"
    private val valid = when (message) {
        SpeechMessage.Saved -> true
        is SpeechMessage.SearchCount -> message.count in 0..100
    }
    private var phase = if (valid) SpeechPhase.INITIALIZING else SpeechPhase.FAILED
    private var error: SpeechError? = if (valid) null else SpeechError.INVALID_MESSAGE
    private var phaseStartedAt = nowMillis()
    private var terminal: SpeechPhase? = null
    private var began = false
    private var observedStart = false

    val snapshot: SpeechSnapshot
        @Synchronized get() = SpeechSnapshot(phase, error)

    @Synchronized
    fun initialized(requestToken: Long, offlineVoiceReady: Boolean): Boolean {
        if (requestToken != token) return false
        val now = nowMillis()
        tickAt(now)
        if (phase != SpeechPhase.INITIALIZING) return false
        if (!offlineVoiceReady) {
            stopping(SpeechPhase.FAILED, SpeechError.VOICE_UNAVAILABLE)
            return false
        }
        phase = SpeechPhase.CONNECTING
        phaseStartedAt = now
        return true
    }

    @Synchronized
    fun confirmRoute(requestToken: Long): SpeechRequest? {
        if (requestToken != token) return null
        val now = nowMillis()
        tickAt(now)
        if (phase != SpeechPhase.CONNECTING) return null
        phase = SpeechPhase.SPEAKING
        phaseStartedAt = now
        return SpeechRequest(message, utteranceId)
    }

    /** The caller must repeat source/access/route guards immediately before this boundary. */
    @Synchronized
    fun begin(requestToken: Long, requestId: String): Boolean {
        if (!matches(requestToken, requestId)) return false
        tickAt(nowMillis())
        if (phase != SpeechPhase.SPEAKING || began) return false
        began = true
        return true
    }

    @Synchronized
    fun started(requestToken: Long, requestId: String): Boolean {
        if (!matches(requestToken, requestId)) return false
        tickAt(nowMillis())
        if (phase != SpeechPhase.SPEAKING || !began || observedStart) return false
        observedStart = true
        return true
    }

    @Synchronized
    fun done(requestToken: Long, requestId: String): Boolean {
        if (!matches(requestToken, requestId)) return false
        tickAt(nowMillis())
        if (phase != SpeechPhase.SPEAKING || !began) return false
        stopping(SpeechPhase.COMPLETED, null)
        return true
    }

    /** Control-plane failure: initialization, routing, focus or access. */
    @Synchronized
    fun fail(requestToken: Long, reason: SpeechError): Boolean {
        if (requestToken != token) return false
        tickAt(nowMillis())
        if (phase == SpeechPhase.STOPPING) {
            if (terminal != SpeechPhase.COMPLETED) return false
            terminal = SpeechPhase.FAILED
            error = reason
            return true
        }
        if (!active()) return false
        stopping(SpeechPhase.FAILED, reason)
        return true
    }

    /** An utterance callback cannot fail another token or a request not yet sent. */
    @Synchronized
    fun fail(requestToken: Long, requestId: String, reason: SpeechError): Boolean {
        if (!matches(requestToken, requestId) || !began) return false
        return fail(requestToken, reason)
    }

    @Synchronized
    fun cancel(requestToken: Long): Boolean {
        if (requestToken != token) return false
        tickAt(nowMillis())
        if (phase == SpeechPhase.STOPPING) {
            if (terminal != SpeechPhase.COMPLETED) return false
            terminal = SpeechPhase.CANCELLED
            error = null
            return true
        }
        if (!active()) return false
        stopping(SpeechPhase.CANCELLED, null)
        return true
    }

    /** A failed cleanup is terminal, but the platform must keep its lease quarantined. */
    @Synchronized
    fun cleanupComplete(requestToken: Long, success: Boolean): Boolean {
        if (requestToken != token || phase != SpeechPhase.STOPPING) return false
        if (success) phase = checkNotNull(terminal)
        else {
            phase = SpeechPhase.FAILED
            error = SpeechError.CLEANUP_ERROR
        }
        return true
    }

    @Synchronized
    fun cleanupComplete(requestToken: Long, stopSucceeded: Boolean, resourcesReleased: Boolean): Boolean =
        cleanupComplete(requestToken, (!began || stopSucceeded) && resourcesReleased)

    @Synchronized
    fun tick() {
        tickAt(nowMillis())
    }

    private fun matches(requestToken: Long, requestId: String) = requestToken == token && requestId == utteranceId

    private fun active(): Boolean = phase == SpeechPhase.INITIALIZING ||
        phase == SpeechPhase.CONNECTING || phase == SpeechPhase.SPEAKING

    private fun stopping(target: SpeechPhase, reason: SpeechError?) {
        terminal = target
        error = reason
        phase = SpeechPhase.STOPPING
    }

    private fun tickAt(now: Long) {
        val elapsed = now - phaseStartedAt
        when (phase) {
            SpeechPhase.INITIALIZING -> if (elapsed >= INIT_TIMEOUT_MILLIS) stopping(SpeechPhase.FAILED, SpeechError.INIT_TIMEOUT)
            SpeechPhase.CONNECTING -> if (elapsed >= ROUTE_TIMEOUT_MILLIS) stopping(SpeechPhase.FAILED, SpeechError.ROUTE_TIMEOUT)
            SpeechPhase.SPEAKING -> if (elapsed >= PLAYBACK_TIMEOUT_MILLIS) stopping(SpeechPhase.FAILED, SpeechError.PLAYBACK_TIMEOUT)
            else -> Unit
        }
    }

    companion object {
        const val INIT_TIMEOUT_MILLIS = 5000L
        const val ROUTE_TIMEOUT_MILLIS = 5000L
        const val PLAYBACK_TIMEOUT_MILLIS = 60000L
    }
}
