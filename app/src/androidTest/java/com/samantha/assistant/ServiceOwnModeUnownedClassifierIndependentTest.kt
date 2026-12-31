package com.samantha.assistant

import android.media.AudioManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Raw platform facts cannot supply a missing actual owner-issued context. */
@RunWith(AndroidJUnit4::class)
class ServiceOwnModeUnownedClassifierIndependentTest {
    @Test fun knownCallCannotBecomeOwnedEvenWithoutContextAndWithInvalidTime() {
        for (mode in listOf(AudioManager.MODE_IN_CALL, AudioManager.MODE_RINGTONE)) {
            for (now in listOf(-1L, 0L, Long.MAX_VALUE)) {
                assertEquals(
                    ServiceVoiceModeClassification.KNOWN_CALL,
                    ServiceVoiceCommunicationModeClassifier.classify(mode, null, null, now),
                )
            }
        }
    }

    @Test fun communicationModeNeverBootstrapsOwnershipFromRawModeOrEarlierClassification() {
        assertEquals(
            ServiceVoiceModeClassification.NORMAL,
            ServiceVoiceCommunicationModeClassifier.classify(AudioManager.MODE_NORMAL, null, null, 100L),
        )
        assertEquals(
            ServiceVoiceModeClassification.UNKNOWN,
            ServiceVoiceCommunicationModeClassifier.classify(AudioManager.MODE_IN_COMMUNICATION, null, null, 101L),
        )
        assertEquals(
            ServiceVoiceModeClassification.KNOWN_CALL,
            ServiceVoiceCommunicationModeClassifier.classify(AudioManager.MODE_IN_CALL, null, null, 102L),
        )
        assertEquals(
            ServiceVoiceModeClassification.UNKNOWN,
            ServiceVoiceCommunicationModeClassifier.classify(AudioManager.MODE_IN_COMMUNICATION, null, null, 103L),
        )
        for (mode in listOf(null, Int.MIN_VALUE, Int.MAX_VALUE)) {
            assertEquals(
                ServiceVoiceModeClassification.UNKNOWN,
                ServiceVoiceCommunicationModeClassifier.classify(mode, null, null, 104L),
            )
        }
    }
}
