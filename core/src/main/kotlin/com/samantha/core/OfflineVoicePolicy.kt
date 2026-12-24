package com.samantha.core

/** Metadata supplied by an installed engine, not a guarantee of its network behavior. */
data class VoiceDescriptor(
    val name: String,
    val language: String,
    val country: String,
    val requiresNetwork: Boolean,
    val installed: Boolean,
)

object OfflineVoicePolicy {
    fun select(voices: List<VoiceDescriptor>): VoiceDescriptor? {
        // Name-based engine selection is ambiguous if its catalog repeats an identifier.
        if (voices.any { it.name.isBlank() } || voices.map { it.name }.toSet().size != voices.size) return null
        return voices.filter { it.language.equals("ru", ignoreCase = true) && !it.requiresNetwork && it.installed }
            .sortedWith(compareByDescending<VoiceDescriptor> { it.country.equals("RU", ignoreCase = true) }.thenBy { it.name })
            .firstOrNull()
    }
}
