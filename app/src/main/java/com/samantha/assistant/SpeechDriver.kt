package com.samantha.assistant

import com.samantha.core.SpeechError
import com.samantha.core.SpeechMessage

/** Typed protocol only; tests replace this adapter without constructing Android TTS. */
internal interface SpeechDriver {
    interface Listener {
        fun onInitialized(error: SpeechError?)
        fun onStarted(utteranceId: String)
        fun onStopped(utteranceId: String) {}
        fun onDone(utteranceId: String)
        fun onError(utteranceId: String)
        fun onRouteChanged()
        fun onFocusLost()
        fun onDeviceRemoved()
    }

    fun initialize(listener: Listener)
    fun configureRoute(deviceId: Int): Boolean
    fun routeMatches(): Boolean
    fun speak(message: SpeechMessage, utteranceId: String): Boolean
    fun speakText(chunk: String, utteranceId: String): Boolean = false
    fun maxTextLength(): Int = 0
    fun stop(): Boolean
    fun shutdown(): Boolean
    fun releaseRoute(): Boolean
}
