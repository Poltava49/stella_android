package com.samantha.assistant

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.samantha.core.VoiceDescriptor
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual boundary invoked by AndroidSpeechDriver, synthetic metadata only; not native sound. */
@RunWith(AndroidJUnit4::class)
class FullSpeechIndependentBoundaryTest {
    private val selected = VoiceDescriptor("installed-ru", "ru", "RU", false, true)
    @Test fun revocationInsideCatalogOrRouteNeverReachesSpeak() {
        var valid = true; var sent = 0
        assertFalse(FullSpeechVoiceBoundary.send(selected, { valid }, { selected },
            { valid = false; listOf(selected) }, { sent++; true }, cachedAuthorized = { valid }))
        assertEquals(0, sent)
        valid = true
        assertFalse(FullSpeechVoiceBoundary.send(selected, { valid }, { selected },
            { listOf(selected) }, { sent++; true }, { valid = false; true }, { valid }))
        assertEquals(0, sent)
    }
    @Test fun voiceIdentityOrLocalInstallationChangeFailsClosedAndNoRouteFallback() {
        var sent = 0
        for (voice in listOf(selected.copy(name = "other"), selected.copy(language = "en"),
            selected.copy(requiresNetwork = true), selected.copy(installed = false))) {
            assertFalse(FullSpeechVoiceBoundary.send(selected, { true }, { voice }, { listOf(voice) }, { sent++; true }, cachedAuthorized = { true }))
        }
        assertFalse(FullSpeechVoiceBoundary.send(selected, { true }, { selected }, { emptyList() }, { sent++; true }, cachedAuthorized = { true }))
        assertFalse(FullSpeechVoiceBoundary.send(selected, { true }, { selected }, { listOf(selected) }, { sent++; true }, { false }, { true }))
        assertEquals(0, sent)
        assertTrue(FullSpeechVoiceBoundary.send(selected, { true }, { selected }, { listOf(selected) }, { sent++; true }, { true }, { true }))
        assertEquals(1, sent)
    }
}
