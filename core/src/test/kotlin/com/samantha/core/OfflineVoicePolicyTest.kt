package com.samantha.core

import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class OfflineVoicePolicyTest {
    private fun voice(name: String, language: String = "ru", country: String = "RU", network: Boolean = false,
        installed: Boolean = true) = VoiceDescriptor(name, language, country, network, installed)

    @Test
    fun selectsOnlyInstalledOfflineRussianAndPrefersRussiaBeforeName() {
        val generic = voice("aaa", country = "")
        val belarus = voice("bbb", country = "BY")
        val preferred = voice("ru-first")
        val later = voice("ru-last")
        val voices = listOf(voice("network", network = true), voice("missing", installed = false),
            voice("english", language = "en"), voice("blank-language", language = ""),
            generic, belarus, later, preferred)
        assertEquals(preferred, OfflineVoicePolicy.select(voices))
        assertEquals(preferred, OfflineVoicePolicy.select(voices.reversed()))
    }

    @Test
    fun genericRussianVoiceIsAllowedWhenNoInstalledOfflineRuRuVoiceExists() {
        val first = voice("a", language = "RU", country = "")
        val second = voice("b", country = "BY")
        assertEquals(first, OfflineVoicePolicy.select(listOf(second, voice("ru-network", network = true), first)))
        assertNull(OfflineVoicePolicy.select(emptyList()))
        assertNull(OfflineVoicePolicy.select(listOf(voice("network", network = true), voice("missing", installed = false),
            voice("english", language = "en"))))
    }

    @Test
    fun malformedOrDuplicateNamesFailClosedRatherThanSelectAnAmbiguousEngineVoice() {
        val valid = voice("valid")
        assertNull(OfflineVoicePolicy.select(listOf(valid, voice(""))))
        assertNull(OfflineVoicePolicy.select(listOf(valid, voice(" \t"))))
        assertNull(OfflineVoicePolicy.select(listOf(valid, valid)))
        assertNull(OfflineVoicePolicy.select(listOf(valid, voice("valid", network = true))))
        assertNull(OfflineVoicePolicy.select(listOf(valid, voice("valid", language = "en"))))
    }

    @Test
    fun selectionIsLocaleIndependentAndCountryComparisonAcceptsCase() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            val preferred = voice("I", language = "RU", country = "ru")
            val second = voice("İ")
            assertEquals(preferred, OfflineVoicePolicy.select(listOf(second, preferred)))
        } finally {
            Locale.setDefault(previous)
        }
    }
}
