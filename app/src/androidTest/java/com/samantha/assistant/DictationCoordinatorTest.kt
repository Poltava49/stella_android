package com.samantha.assistant

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.samantha.core.DictationPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DictationCoordinatorTest {
    @Test
    fun scopedNotificationCancelsItsHandoffWithoutChangingAnotherOwner() {
        assertFalse(DictationCoordinator.isBusy())
        val session = checkNotNull(DictationCoordinator.reserve { _, _ -> error("Cancelled capture cannot publish") })
        DictationCoordinator.associateOwner(session, 77L)
        assertTrue(session.confirmRoute(session.token))
        assertTrue(session.append(session.token, shortArrayOf(123, -456), 2))
        assertTrue(session.finishCapture(session.token))
        val pcm = checkNotNull(session.captureReleased(session.token, true))
        try {
            DictationCoordinator.cancelOwner(78L, session.token)
            DictationCoordinator.cancelOwner(77L, session.token + 1)
            assertEquals(DictationPhase.DECODING, session.snapshot.phase)
            assertTrue(DictationCoordinator.isBusy())
            assertNull(DictationCoordinator.reserve { _, _ -> error("Busy cannot reserve") })
            DictationCoordinator.cancelOwner(77L, session.token)
            assertEquals(DictationPhase.CANCELLED, session.snapshot.phase)
            assertFalse(session.canPresent(session.token))
            assertNull(session.complete(session.token, "Запомни контрольный текст"))
            assertFalse(DictationCoordinator.isBusy())
            val replacement = DictationCoordinator.reserve { _, _ -> error("No capture was started") }
            assertNotNull(replacement)
            DictationCoordinator.cancel(checkNotNull(replacement))
        } finally {
            pcm.bytes.fill(0)
            DictationCoordinator.cancel(session)
        }
    }
}
