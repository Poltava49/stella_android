package com.samantha.assistant

import android.os.Handler
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.ProcessQuarantinePhase
import com.samantha.core.SpeechMessage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** RP08 / AC03,04,07: real FullSpeechCoordinator, fake factory admitted before request.
 * Select this ONE method in a fresh process; default suite requires Orchestrator isolation.
 * The process latch remains sticky. No native driver, audio device, model, or reset is used.
 */
@RunWith(AndroidJUnit4::class)
class RuntimeAdmittedFullSpeechIndependentTest {
    private fun await(latch: CountDownLatch) = check(latch.await(5, TimeUnit.SECONDS))

    private fun drainAudio() {
        val done = CountDownLatch(1)
        check(AudioRuntime.handler.post { done.countDown() })
        await(done)
    }

    private class Driver : SpeechDriver {
        val initialized = AtomicInteger()
        val routeCalls = AtomicInteger()
        val sends = AtomicInteger()
        val stops = AtomicInteger()
        val shutdowns = AtomicInteger()
        val releases = AtomicInteger()
        override fun initialize(listener: SpeechDriver.Listener) { initialized.incrementAndGet() }
        override fun configureRoute(deviceId: Int): Boolean { routeCalls.incrementAndGet(); return true }
        override fun routeMatches(): Boolean { routeCalls.incrementAndGet(); return true }
        override fun speak(message: SpeechMessage, utteranceId: String): Boolean { sends.incrementAndGet(); return true }
        override fun speakText(chunk: String, utteranceId: String): Boolean { sends.incrementAndGet(); return true }
        override fun stop(): Boolean { stops.incrementAndGet(); return true }
        override fun shutdown(): Boolean { shutdowns.incrementAndGet(); return true }
        override fun releaseRoute(): Boolean { releases.incrementAndGet(); return true }
    }

    @Test fun admittedFullSpeechFactoryLateReturnCleansOwnDriverWithoutInitializingOrSpeaking() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val mainEntered = CountDownLatch(1)
        val mainRelease = CountDownLatch(1)
        val mainDone = CountDownLatch(1)
        val mainFailure = AtomicReference<Throwable?>()
        val factoryCalls = AtomicInteger()
        val driver = Driver()
        val full = FullSpeechCoordinator({
            factoryCalls.incrementAndGet()
            entered.countDown()
            await(release)
            driver
        }, nowMillis = { 0L })
        var mainPosted = false
        var token: Long? = null
        var primary: Throwable? = null
        try {
            assertEquals(ProcessQuarantinePhase.CLEAR, RuntimeAdmission.authority.snapshot.phase)
            assertFalse(AudioRuntime.isBusy())
            assertFalse(InferenceRuntime.isBusy())
            check(Handler(Looper.getMainLooper()).post {
                mainEntered.countDown()
                try { await(mainRelease) }
                catch (failure: Throwable) { mainFailure.set(failure) }
                finally { mainDone.countDown() }
            })
            mainPosted = true
            await(mainEntered)
            val session = checkNotNull(full.start("Синтетический текст.", 73) { true })
            token = session.token
            await(entered) // The actual production beginUse admitted the blocked factory call.
            assertEquals(1, factoryCalls.get())
            assertTrue(AudioRuntime.ownership.owns(session.token))
            RuntimeAdmission.authority.requestQuarantineUnknown()
            assertEquals(ProcessQuarantinePhase.REQUESTED, RuntimeAdmission.authority.snapshot.phase)
            assertFalse(AudioRuntime.ownership.canExecute(session.token))
            assertTrue(AudioRuntime.ownership.owns(session.token))
            assertEquals(0, driver.stops.get())
            assertEquals(0, driver.shutdowns.get())
            assertEquals(0, driver.releases.get())
            release.countDown()
            drainAudio()
            drainAudio() // Own cleanup queued behind the first barrier must physically complete.
            assertEquals(1, factoryCalls.get())
            assertEquals(0, driver.initialized.get())
            assertEquals(0, driver.routeCalls.get())
            assertEquals(0, driver.sends.get())
            assertEquals(1, driver.stops.get())
            assertEquals(1, driver.shutdowns.get())
            assertEquals(1, driver.releases.get())
            assertFalse(AudioRuntime.ownership.owns(session.token))
            assertNull(AudioRuntime.ownership.snapshot.owner)
            assertEquals(1L, mainDone.count)
            assertEquals(ProcessQuarantinePhase.REQUESTED, RuntimeAdmission.authority.snapshot.phase)
            mainRelease.countDown()
            await(mainDone)
            mainFailure.get()?.let { throw it }
            RuntimePublicationLane.requested(RuntimeAdmission.authority)
            instrumentation.runOnMainSync { }
            assertEquals(ProcessQuarantinePhase.COMMITTED, RuntimeAdmission.authority.snapshot.phase)
            assertNull(full.start("Следующая команда.", 73) { true })
            assertEquals(1, factoryCalls.get())
            assertEquals(1, driver.stops.get())
            assertEquals(1, driver.shutdowns.get())
            assertEquals(1, driver.releases.get())
        } catch (failure: Throwable) {
            primary = failure
            throw failure
        } finally {
            var cleanupFailure: Throwable? = null
            fun attempt(action: () -> Unit) {
                try { action() } catch (failure: Throwable) {
                    val original = primary ?: cleanupFailure
                    if (original == null) cleanupFailure = failure
                    else if (original !== failure) original.addSuppressed(failure)
                }
            }
            release.countDown()
            mainRelease.countDown()
            attempt { if (mainPosted) { await(mainDone); mainFailure.get()?.let { throw it } } }
            attempt { token?.let(full::cancel) }
            attempt { drainAudio() }
            attempt { drainAudio() }
            if (primary == null) cleanupFailure?.let { throw it }
            // No authority/gate reset: only process isolation may end this fixture.
        }
    }
}
