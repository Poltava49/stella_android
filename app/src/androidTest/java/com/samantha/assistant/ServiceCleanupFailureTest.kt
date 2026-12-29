package com.samantha.assistant

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.samantha.core.AudioKind
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Deterministic state at acquire→flag publication; no microphone or real audio resources. */
@RunWith(AndroidJUnit4::class)
class ServiceCleanupFailureTest {
    @Test fun rejectedDestroyCleanupCannotAcknowledgeAnUnobservedAudioAcquisition() {
        val service = AudioDiagnosticService()
        val captureOwnerField = AudioDiagnosticService::class.java.getDeclaredField("captureOwner").apply { isAccessible = true }
        val voiceField = AudioDiagnosticService::class.java.getDeclaredField("voice").apply { isAccessible = true }
        val queuedField = AudioDiagnosticService::class.java.getDeclaredField("captureQueued").apply { isAccessible = true }
        val acquiredField = AudioDiagnosticService::class.java.getDeclaredField("captureResourcesAcquired").apply { isAccessible = true }
        val captureOwner = checkNotNull(captureOwnerField.get(service))
        val ownerField = captureOwner.javaClass.getDeclaredField("owner").apply { isAccessible = true }
        val owner = ownerField.getLong(captureOwner)
        val session = checkNotNull(DictationCoordinator.reserve { _, _ -> error("Cancelled service cannot publish") })
        try {
            assertTrue(DictationCoordinator.captureEnqueued(session, owner))
            voiceField.set(service, session)
            queuedField.setBoolean(service, true)
            assertTrue(AudioRuntime.ownership.acquire(owner, AudioKind.DICTATION))
            // This legal interleaving is forced directly, not probabilistically raced:
            // the audio worker acquired ownership but has not published its next field write.
            assertFalse(acquiredField.getBoolean(service))
            AudioRuntime.handler.looper.quit()
            assertFalse("The cleanup queue must actually reject work", AudioRuntime.handler.post { error("Quit looper") })
            service.onDestroy()
            assertTrue("Rejected cleanup must fail closed even before the acquisition flag is visible",
                InferenceRuntime.isQuarantined())
            assertTrue(InferenceRuntime.isBusy())
            assertTrue("No cleanup actually ran; audio ownership must remain unchanged", AudioRuntime.ownership.owns(owner))
            assertNull(DictationCoordinator.reserve { _, _ -> error("Unconfirmed cleanup cannot admit another pipeline") })
        } finally {
            // There are no hardware resources in this test. Only the synthetic ownership is released.
            AudioRuntime.ownership.completeCleanup(owner, true)
            DictationCoordinator.cancelActive()
            DictationCoordinator.captureCleanupComplete(session.token, owner, false)
            InferenceRuntime.resetForTests()
        }
    }
}
