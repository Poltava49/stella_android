package com.samantha.assistant

/** Closed, ephemeral test observations. No private source, device identity or native payload. */
internal enum class FullSpeechConsentEvent { OPEN, OPEN_REJECT, HEADSET_UNAVAILABLE, POSITIVE, DISMISS, QUEUED, CANCELLED, FRAME, REJECTED, START_RETURN, FOCUS, CLEAR, PAUSE, SELECT }
internal data class FullSpeechConsentTrace(
    val event: FullSpeechConsentEvent,
    val resumed: Boolean,
    val cachedFocused: Boolean,
    val ownDialog: Boolean,
    val sourcePresent: Boolean,
    val sourceMatches: Boolean?,
    val deviceMatches: Boolean?,
    val cachedAccessGranted: Boolean,
    val positive: Boolean? = null,
    val startAccepted: Boolean? = null,
)
