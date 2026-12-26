package com.samantha.assistant

import com.samantha.core.VoiceDescriptor

/** Synchronous native boundary. Each engine lookup can block; recheck after each one. */
internal object FullSpeechVoiceBoundary {
    fun send(
        chosen: VoiceDescriptor,
        authorized: () -> Boolean,
        currentVoice: () -> VoiceDescriptor?,
        catalog: () -> List<VoiceDescriptor>,
        speak: () -> Boolean,
        routeMatches: () -> Boolean = { true },
    ): Boolean {
        if (!authorized()) return false
        val actual = currentVoice()
        if (!authorized()) return false
        val installed = catalog().any { it == chosen }
        if (!authorized() || actual != chosen || !installed || !chosen.installed ||
            chosen.requiresNetwork || !chosen.language.equals("ru", ignoreCase = true)) return false
        if (!routeMatches() || !authorized()) return false
        return speak()
    }
}
