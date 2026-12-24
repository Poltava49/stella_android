package com.samantha.core

enum class CaptureDispatch { ACCEPTED, REPLAY, BUSY }

/** Keeps one immutable request identity for the entire service instance, including decoding. */
class CaptureRequestDispatcher(val ownerToken: Long) {
    private var accepted = false
    private var voiceToken: Long? = null

    val hasAccepted: Boolean
        @Synchronized get() = accepted

    val acceptedVoiceToken: Long?
        @Synchronized get() = voiceToken

    /** Foreground promotion must occur on the caller before any capture is enqueued. */
    @Synchronized
    fun request(
        voiceToken: Long?,
        promoteForeground: () -> Unit,
        enqueueCapture: () -> Unit,
    ): CaptureDispatch {
        if (accepted) return if (this.voiceToken == voiceToken) CaptureDispatch.REPLAY else CaptureDispatch.BUSY
        // Identity is fixed before callbacks, including reentrant callbacks or promotion failures.
        accepted = true
        this.voiceToken = voiceToken
        promoteForeground()
        enqueueCapture()
        return CaptureDispatch.ACCEPTED
    }

    @Synchronized
    fun matchesStop(ownerToken: Long, voiceToken: Long?): Boolean =
        accepted && this.ownerToken == ownerToken && this.voiceToken == voiceToken
}
