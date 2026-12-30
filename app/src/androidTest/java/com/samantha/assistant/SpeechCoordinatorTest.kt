package com.samantha.assistant

import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.samantha.core.AudioKind
import com.samantha.core.OwnerAllocation
import com.samantha.core.SpeechError
import com.samantha.core.SpeechMessage
import com.samantha.core.SpeechPhase
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Every native dependency is fake. No Android TextToSpeech instance or audio is created. */
@RunWith(AndroidJUnit4::class)
class SpeechCoordinatorTest {
    @Before
    fun freshOrchestratorProcessHasNoLease() {
        assertFalse(AudioRuntime.isBusy())
    }

    @Test
    fun captureAndDiagnosticBusyRejectSpeechWithoutFactoryOrForeignRelease() {
        for (kind in listOf(AudioKind.DIAGNOSTIC, AudioKind.DICTATION)) {
            val foreign = (AudioRuntime.nextOwner() as? OwnerAllocation.Granted)?.owner ?: error("Unexpected Denied in audio owner test fixture")
            assertTrue(AudioRuntime.ownership.acquire(foreign, kind))
            val factories = AtomicInteger()
            val coordinator = SpeechCoordinator({ factories.incrementAndGet(); FakeDriver() })
            try {
                assertNull(coordinator.start(SpeechMessage.Saved, DEVICE) { true })
                coordinator.cancel(foreign)
                drainWorker()
                assertEquals(0, factories.get())
                assertTrue(AudioRuntime.ownership.owns(foreign))
                assertEquals(kind, AudioRuntime.ownership.snapshot.kind)
                assertNull(coordinator.currentToken)
            } finally {
                assertTrue(AudioRuntime.ownership.release(foreign))
            }
        }
    }

    @Test
    fun captureFailedCleanupKeepsSpeechRejected() {
        val capture = (AudioRuntime.nextOwner() as? OwnerAllocation.Granted)?.owner ?: error("Unexpected Denied in audio owner test fixture")
        assertTrue(AudioRuntime.ownership.acquire(capture, AudioKind.DICTATION))
        assertFalse(AudioRuntime.ownership.completeCleanup(capture, false))
        assertTrue(AudioRuntime.ownership.snapshot.quarantined)
        val retained = AudioRuntime.ownership.snapshot
        val factories = AtomicInteger()
        val coordinator = SpeechCoordinator({ factories.incrementAndGet(); FakeDriver() })
        assertNull(coordinator.start(SpeechMessage.Saved, DEVICE) { true })
        assertFalse(AudioRuntime.ownership.completeCleanup(capture, true))
        assertFalse(AudioRuntime.ownership.release(capture))
        assertFalse(AudioRuntime.ownership.completeCleanup(capture + 1, true))
        coordinator.cancel(capture)
        drainWorker()
        assertEquals(retained, AudioRuntime.ownership.snapshot)
        assertTrue(AudioRuntime.isBusy())
        assertEquals(0, factories.get())
        assertNull(coordinator.currentToken)
        // Quarantine deliberately survives this method; Orchestrator ends this process.
    }

    @Test
    fun savedAndCountSendTypedMessageOnceAndCompleteOnlyAfterCleanup() {
        for (message in listOf(SpeechMessage.Saved, SpeechMessage.SearchCount(42))) {
            val driver = FakeDriver()
            val coordinator = SpeechCoordinator({ driver })
            val session = checkNotNull(coordinator.start(message, DEVICE) { true })
            await(driver.spoken, "Typed request must reach the fake driver")
            driver.listener.onStarted(session.utteranceId)
            driver.listener.onInitialized(null)
            driver.listener.onRouteChanged()
            driver.listener.onDone("foreign-utterance")
            drainWorker()
            assertEquals(listOf(message to session.utteranceId), driver.requests.toList())
            assertEquals(SpeechPhase.SPEAKING, session.snapshot.phase)
            assertTrue(AudioRuntime.ownership.owns(session.token))
            driver.listener.onDone(session.utteranceId)
            awaitCleanup(driver)
            assertEquals(SpeechPhase.COMPLETED, session.snapshot.phase)
            assertEquals(listOf("stop", "shutdown", "release"), driver.cleanup.toList())
            assertFalse(AudioRuntime.isBusy())
            driver.listener.onDone(session.utteranceId)
            coordinator.cancel(session.token)
            drainWorker()
            assertEquals(1, driver.requests.size)
            assertEquals(3, driver.cleanup.size)
        }
    }

    @Test
    fun initializationRouteRejectionAndRouteOrInitTimeoutNeverSendSpeech() {
        val initError = FakeDriver(initializationError = SpeechError.VOICE_UNAVAILABLE)
        assertSetupFailure(initError, SpeechError.VOICE_UNAVAILABLE)
        val rejected = FakeDriver(configured = false)
        assertSetupFailure(rejected, SpeechError.ROUTE_REJECTED)
        for (waitingForInitialization in listOf(false, true)) {
            val now = AtomicLong()
            val driver = FakeDriver(automaticallyInitialize = !waitingForInitialization, matchingRoute = false)
            val coordinator = SpeechCoordinator({ driver }, now::get)
            val session = checkNotNull(coordinator.start(SpeechMessage.Saved, DEVICE) { true })
            await(if (waitingForInitialization) driver.initialized else driver.configuring,
                "Setup must reach its expected waiting stage")
            drainWorker()
            now.set(5000L)
            coordinator.tick()
            awaitCleanup(driver)
            assertEquals(if (waitingForInitialization) SpeechError.INIT_TIMEOUT else SpeechError.ROUTE_TIMEOUT,
                session.snapshot.error)
            assertEquals(SpeechPhase.FAILED, session.snapshot.phase)
            assertTrue(driver.requests.isEmpty())
            assertFalse(AudioRuntime.isBusy())
        }
    }

    @Test
    fun setupStopFalseDoesNotQuarantineBeforeFirstSpeak() {
        // Core records the RED regression first; this verifies production integration of its rule.
        assertSetupFailure(FakeDriver(initializationError = SpeechError.INIT_ERROR, stopSucceeded = false),
            SpeechError.INIT_ERROR)
        assertSetupFailure(FakeDriver(configured = false, stopSucceeded = false), SpeechError.ROUTE_REJECTED)
    }

    @Test
    fun cancelWhileConfigureIsBlockedInvalidatesImmediatelyAndLateInitCannotSpeak() {
        val release = CountDownLatch(1)
        val driver = FakeDriver(configureGate = release)
        val coordinator = SpeechCoordinator({ driver })
        val session = checkNotNull(coordinator.start(SpeechMessage.Saved, DEVICE) { true })
        await(driver.configuring, "Fake configure must block on the shared worker")
        try {
            coordinator.cancel(session.token)
            assertEquals("Cancellation cannot wait for the worker", SpeechPhase.STOPPING, session.snapshot.phase)
            assertTrue(AudioRuntime.ownership.owns(session.token))
            assertNull(coordinator.start(SpeechMessage.SearchCount(1), DEVICE) { true })
            driver.listener.onInitialized(null)
            assertTrue(driver.requests.isEmpty())
        } finally {
            release.countDown()
        }
        awaitCleanup(driver)
        assertEquals(SpeechPhase.CANCELLED, session.snapshot.phase)
        assertTrue(driver.requests.isEmpty())
        assertEquals(listOf("stop", "shutdown", "release"), driver.cleanup.toList())
        assertFalse(AudioRuntime.isBusy())
    }

    @Test
    fun logicalWatchdogTimesOutBlockedConfigureWithoutWaitingForWorker() {
        val release = CountDownLatch(1)
        val now = AtomicLong()
        val driver = FakeDriver(configureGate = release)
        val coordinator = SpeechCoordinator({ driver }, now::get)
        val session = checkNotNull(coordinator.start(SpeechMessage.Saved, DEVICE) { true })
        await(driver.configuring, "Fake configure must enter before advancing time")
        try {
            now.set(5000L)
            coordinator.tick()
            assertEquals(SpeechPhase.STOPPING, session.snapshot.phase)
            assertEquals(SpeechError.ROUTE_TIMEOUT, session.snapshot.error)
            assertTrue(AudioRuntime.ownership.owns(session.token))
            assertTrue(driver.cleanup.isEmpty())
            assertTrue(driver.requests.isEmpty())
            driver.listener.onInitialized(null)
        } finally {
            release.countDown()
        }
        awaitCleanup(driver)
        assertEquals(SpeechPhase.FAILED, session.snapshot.phase)
        assertEquals(SpeechError.ROUTE_TIMEOUT, session.snapshot.error)
        assertTrue(driver.requests.isEmpty())
        assertFalse(AudioRuntime.isBusy())
    }

    @Test
    fun focusRouteDeviceAndEngineLossStopOnceAndRunEveryCleanupStep() {
        for (error in listOf(SpeechError.FOCUS_LOST, SpeechError.ROUTE_LOST, SpeechError.ENGINE_ERROR)) {
            val driver = FakeDriver()
            val coordinator = SpeechCoordinator({ driver })
            val session = checkNotNull(coordinator.start(SpeechMessage.Saved, DEVICE) { true })
            await(driver.spoken, "Speech must begin before simulated loss")
            when (error) {
                SpeechError.FOCUS_LOST -> driver.listener.onFocusLost()
                SpeechError.ROUTE_LOST -> { driver.matchingRoute = false; driver.listener.onRouteChanged() }
                else -> driver.listener.onError(session.utteranceId)
            }
            awaitCleanup(driver)
            assertEquals(SpeechPhase.FAILED, session.snapshot.phase)
            assertEquals(error, session.snapshot.error)
            assertEquals(listOf("stop", "shutdown", "release"), driver.cleanup.toList())
            assertFalse(AudioRuntime.isBusy())
        }
        val removed = FakeDriver()
        val coordinator = SpeechCoordinator({ removed })
        val session = checkNotNull(coordinator.start(SpeechMessage.Saved, DEVICE) { true })
        await(removed.spoken, "Speech must begin before device removal")
        removed.listener.onDeviceRemoved()
        awaitCleanup(removed)
        assertEquals(SpeechError.ROUTE_LOST, session.snapshot.error)
        assertEquals(listOf("stop", "shutdown", "release"), removed.cleanup.toList())
        assertFalse(AudioRuntime.isBusy())
    }

    @Test
    fun oldTokenAndCallbacksCannotStopOrReleaseTheNextOwner() {
        val old = FakeDriver()
        val next = FakeDriver()
        val drivers = listOf(old, next)
        val factories = AtomicInteger()
        val coordinator = SpeechCoordinator({ drivers[factories.getAndIncrement()] })
        val first = checkNotNull(coordinator.start(SpeechMessage.Saved, DEVICE) { true })
        await(old.spoken, "First typed request must start")
        old.listener.onDone(first.utteranceId)
        awaitCleanup(old)
        val second = checkNotNull(coordinator.start(SpeechMessage.SearchCount(2), DEVICE) { true })
        await(next.spoken, "Next owner must start after prior cleanup")
        coordinator.cancel(first.token)
        old.listener.onDone(first.utteranceId)
        old.listener.onFocusLost()
        old.listener.onDeviceRemoved()
        next.listener.onDone(first.utteranceId)
        drainWorker()
        assertEquals(second.token, coordinator.currentToken)
        assertEquals(SpeechPhase.SPEAKING, second.snapshot.phase)
        assertTrue(AudioRuntime.ownership.owns(second.token))
        assertTrue(next.cleanup.isEmpty())
        assertEquals(2, factories.get())
        next.listener.onDone(second.utteranceId)
        awaitCleanup(next)
        assertEquals(SpeechPhase.COMPLETED, second.snapshot.phase)
        assertFalse(AudioRuntime.isBusy())
    }

    @Test
    fun stopExceptionStillShutsDownAndReleasesRouteButQuarantinesLease() {
        val driver = FakeDriver(throwOnStop = true)
        val factories = AtomicInteger()
        val coordinator = SpeechCoordinator({ factories.incrementAndGet(); driver })
        val session = checkNotNull(coordinator.start(SpeechMessage.Saved, DEVICE) { true })
        await(driver.spoken, "A real send attempt must precede cleanup failure")
        driver.listener.onDone(session.utteranceId)
        awaitCleanup(driver)
        assertEquals(listOf("stop", "shutdown", "release"), driver.cleanup.toList())
        assertEquals(SpeechPhase.FAILED, session.snapshot.phase)
        assertEquals(SpeechError.CLEANUP_ERROR, session.snapshot.error)
        assertTrue(AudioRuntime.ownership.owns(session.token))
        assertNull(coordinator.start(SpeechMessage.SearchCount(1), DEVICE) { true })
        coordinator.cancel(session.token)
        driver.listener.onDone(session.utteranceId)
        drainWorker()
        assertEquals(1, factories.get())
        assertEquals(3, driver.cleanup.size)
        assertTrue("Only process death resets quarantine", AudioRuntime.isBusy())
    }

    private fun assertSetupFailure(driver: FakeDriver, expected: SpeechError) {
        val coordinator = SpeechCoordinator({ driver })
        val session = checkNotNull(coordinator.start(SpeechMessage.Saved, DEVICE) { true })
        awaitCleanup(driver)
        assertEquals(SpeechPhase.FAILED, session.snapshot.phase)
        assertEquals(expected, session.snapshot.error)
        assertTrue(driver.requests.isEmpty())
        assertEquals(listOf("stop", "shutdown", "release"), driver.cleanup.toList())
        assertFalse(AudioRuntime.isBusy())
    }

    private fun awaitCleanup(driver: FakeDriver) {
        await(driver.released, "Every request must attempt route release")
        drainWorker()
    }

    private fun drainWorker() {
        // A callback may enqueue another callback/cleanup. Each barrier is FIFO, with no sleeps.
        repeat(4) {
            val barrier = CountDownLatch(1)
            AudioRuntime.handler.post { barrier.countDown() }
            await(barrier, "Shared audio worker must reach its barrier")
        }
    }

    private fun await(latch: CountDownLatch, message: String) {
        assertTrue(message, latch.await(WAIT_SECONDS, TimeUnit.SECONDS))
    }

    private class FakeDriver(
        private val automaticallyInitialize: Boolean = true,
        private val initializationError: SpeechError? = null,
        private val configured: Boolean = true,
        @Volatile var matchingRoute: Boolean = true,
        private val configureGate: CountDownLatch? = null,
        private val throwOnStop: Boolean = false,
        private val stopSucceeded: Boolean = true,
    ) : SpeechDriver {
        @Volatile lateinit var listener: SpeechDriver.Listener
        val initialized = CountDownLatch(1)
        val configuring = CountDownLatch(1)
        val spoken = CountDownLatch(1)
        val released = CountDownLatch(1)
        val requests = CopyOnWriteArrayList<Pair<SpeechMessage, String>>()
        val cleanup = CopyOnWriteArrayList<String>()

        override fun initialize(listener: SpeechDriver.Listener) {
            checkWorker()
            this.listener = listener
            initialized.countDown()
            if (automaticallyInitialize) listener.onInitialized(initializationError)
        }

        override fun configureRoute(deviceId: Int): Boolean {
            checkWorker()
            assertEquals(DEVICE, deviceId)
            configuring.countDown()
            configureGate?.let { check(it.await(WAIT_SECONDS, TimeUnit.SECONDS)) { "Test configure gate timed out" } }
            return configured
        }

        override fun routeMatches(): Boolean { checkWorker(); return matchingRoute }

        override fun speak(message: SpeechMessage, utteranceId: String): Boolean {
            checkWorker()
            requests.add(message to utteranceId)
            spoken.countDown()
            return true
        }

        override fun stop(): Boolean {
            checkWorker()
            cleanup.add("stop")
            if (throwOnStop) throw IllegalStateException("Synthetic cleanup failure")
            return stopSucceeded
        }

        override fun shutdown(): Boolean { checkWorker(); cleanup.add("shutdown"); return true }
        override fun releaseRoute(): Boolean {
            checkWorker()
            cleanup.add("release")
            released.countDown()
            return true
        }

        private fun checkWorker() = assertEquals(AudioRuntime.handler.looper, Looper.myLooper())
    }

    companion object {
        private const val DEVICE = 17
        private const val WAIT_SECONDS = 10L
    }
}
