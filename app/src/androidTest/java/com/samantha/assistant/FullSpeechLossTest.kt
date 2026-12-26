package com.samantha.assistant

import android.media.AudioManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.FullSpeechError
import com.samantha.core.SpeechMessage
import com.samantha.core.SpeechPhase
import com.samantha.core.VoiceDescriptor
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic loss delivery while the actual shared worker is blocked; no Android TTS or real focus. */
@RunWith(AndroidJUnit4::class)
class FullSpeechLossTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val voice = VoiceDescriptor("synthetic-ru", "ru", "RU", false, true)
    @Test fun allFocusLossKindsAreStickyAndGainCannotRestoreAuthority() {
        listOf(AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK).forEach { change ->
            val authority = FullSpeechRevocation()
            assertTrue(authority.allows); assertTrue(authority.focusChanged(change)); assertFalse(authority.allows)
            assertFalse(authority.focusChanged(AudioManager.AUDIOFOCUS_GAIN)); assertFalse(authority.allows)
        }
    }
    @Test fun independentlyRevokedAuthorityBlocksTextAfterBlockedCatalogReturns() {
        blockedBoundary(false)
    }
    @Test fun stickyRevocationIsCheckedAfterBlockedFinalRouteWithoutAnotherPlatformCall() {
        blockedBoundary(true)
    }
    private fun blockedBoundary(inRoute: Boolean) {
        val authority = FullSpeechRevocation()
        val entered = CountDownLatch(1); val release = CountDownLatch(1); val finished = CountDownLatch(1)
        val result = AtomicBoolean(true); val sends = AtomicInteger()
        AudioRuntime.handler.post {
            try {
                result.set(FullSpeechVoiceBoundary.send(voice, { true }, { voice }, {
                    if (!inRoute) { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
                    listOf(voice)
                }, { sends.incrementAndGet(); true }, {
                    if (inRoute) { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
                    true // The communication route itself remains valid throughout the loss event.
                }, { authority.allows }))
            } finally { finished.countDown() }
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        instrumentation.runOnMainSync { authority.revoke() }
        assertFalse(authority.allows)
        release.countDown()
        assertTrue(finished.await(5, TimeUnit.SECONDS)); assertFalse(result.get()); assertEquals(0, sends.get())
        assertFalse("Authority never automatically resumes", authority.allows)
    }
    private class Driver : SpeechDriver {
        lateinit var listener: SpeechDriver.Listener
        val entered = CountDownLatch(1); val release = CountDownLatch(1); val cleaned = CountDownLatch(1)
        val sends = AtomicInteger(); val stops = AtomicInteger()
        override fun initialize(listener: SpeechDriver.Listener) { this.listener = listener; listener.onInitialized(null) }
        override fun configureRoute(deviceId: Int) = true
        override fun maxTextLength() = 512
        override fun routeMatches(): Boolean { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); return true }
        override fun speak(message: SpeechMessage, utteranceId: String) = false
        override fun speakText(chunk: String, utteranceId: String): Boolean { sends.incrementAndGet(); return true }
        override fun stop(): Boolean { stops.incrementAndGet(); return true }
        override fun shutdown() = true
        override fun releaseRoute(): Boolean { cleaned.countDown(); return true }
    }
    @Test fun focusLossDoesNotWaitBehindBlockedRouteAndRetainsLeaseUntilRealCleanup() {
        logicalLoss(FullSpeechError.FOCUS_LOST) { it.onFocusLost() }
    }
    @Test fun deviceRemovalDoesNotWaitBehindBlockedRouteAndCannotResumeReading() {
        logicalLoss(FullSpeechError.ROUTE_LOST) { it.onDeviceRemoved() }
    }
    private fun logicalLoss(error: FullSpeechError, deliver: (SpeechDriver.Listener) -> Unit) {
        val driver = Driver(); val coordinator = FullSpeechCoordinator({ driver })
        val session = checkNotNull(coordinator.start("Синтетический текст", 49) { true })
        assertTrue(driver.entered.await(5, TimeUnit.SECONDS))
        try {
            instrumentation.runOnMainSync { deliver(driver.listener) }
            assertEquals(SpeechPhase.STOPPING, session.snapshot.phase)
            assertEquals(error, session.snapshot.error)
            assertTrue("Logical cancellation cannot release the still blocked native owner", AudioRuntime.isBusy())
            assertEquals(0, driver.stops.get()); assertEquals(0, driver.sends.get())
        } finally { driver.release.countDown() }
        assertTrue(driver.cleaned.await(5, TimeUnit.SECONDS))
        repeat(3) {
            val barrier = CountDownLatch(1); AudioRuntime.handler.post { barrier.countDown() }
            assertTrue(barrier.await(5, TimeUnit.SECONDS))
        }
        assertFalse(AudioRuntime.isBusy()); assertEquals(error, session.snapshot.error)
        assertEquals(1, driver.stops.get()); assertEquals(0, driver.sends.get())
        instrumentation.runOnMainSync { deliver(driver.listener) }
        assertFalse(AudioRuntime.isBusy()); assertEquals(0, driver.sends.get())
    }
}
