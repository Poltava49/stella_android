package com.samantha.assistant

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.FullSpeechError
import com.samantha.core.OwnerAllocation
import com.samantha.core.SpeechMessage
import com.samantha.core.SpeechPhase
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual production coordinator; fake external engine, not audible/native TTS acceptance. */
@RunWith(AndroidJUnit4::class)
class FullSpeechIndependentCoordinatorTest {
    private class Driver : SpeechDriver {
        var failureStep: String? = null
        var throwFailure = false
        var cap = 512
        private fun clean(step: String): Boolean {
            cleanup.add(step)
            if (failureStep == step && throwFailure) throw IllegalStateException("synthetic")
            return failureStep != step
        }
        lateinit var events: SpeechDriver.Listener
        val requests = CopyOnWriteArrayList<Pair<String, String>>()
        val cleanup = CopyOnWriteArrayList<String>()
        var routeGate: CountDownLatch? = null
        val entered = CountDownLatch(1)
        override fun initialize(listener: SpeechDriver.Listener) { events = listener; listener.onInitialized(null) }
        override fun configureRoute(deviceId: Int): Boolean {
            entered.countDown()
            routeGate?.let { check(it.await(10, TimeUnit.SECONDS)) }
            return true
        }
        override fun routeMatches() = true
        override fun maxTextLength() = cap
        override fun speak(message: SpeechMessage, utteranceId: String): Boolean = error("Generic path forbidden")
        override fun speakText(chunk: String, utteranceId: String): Boolean { requests.add(chunk to utteranceId); return true }
        override fun stop(): Boolean = clean("stop")
        override fun shutdown(): Boolean = clean("shutdown")
        override fun releaseRoute(): Boolean = clean("release")
    }
    private fun drain() {
        repeat(5) {
            val latch = CountDownLatch(1)
            AudioRuntime.handler.post { latch.countDown() }
            assertTrue("worker barrier", latch.await(5, TimeUnit.SECONDS))
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        }
    }
    @Test fun exact4000UnitJoinRequiresCurrentStartAndDoneForEveryChunk() {
        val d = Driver(); val c = FullSpeechCoordinator({ d })
        val text = "я".repeat(3998) + "\uD83D\uDE00"
        val s = checkNotNull(c.start(text, 49) { true })
        try {
            drain()
            for (index in 0 until 8) {
                assertEquals(index + 1, d.requests.size)
                val id = d.requests[index].second
                d.events.onDone(id); drain() // done without onStart must remain inert
                assertEquals(index + 1, d.requests.size)
                d.events.onStarted(id); d.events.onDone(id); drain()
                d.events.onDone(id); d.events.onStarted(id); drain()
            }
            assertEquals(text, d.requests.joinToString("") { it.first })
            assertEquals(8, d.requests.map { it.second }.toSet().size)
            assertEquals(listOf("stop", "shutdown", "release"), d.cleanup.toList())
            assertEquals(SpeechPhase.COMPLETED, s.snapshot.phase)
            assertFalse(AudioRuntime.isBusy())
        } finally { c.cancel(s.token); drain() }
    }
    @Test fun sourceRevokedInsideBlockedConfigureCannotSendPrefix() {
        val gate = CountDownLatch(1); val d = Driver().apply { routeGate = gate }
        val valid = AtomicBoolean(true); val c = FullSpeechCoordinator({ d })
        val s = checkNotNull(c.start("Синтетический личный текст", 49) { valid.get() })
        try {
            assertTrue(d.entered.await(5, TimeUnit.SECONDS))
            valid.set(false)
        } finally { gate.countDown() }
        drain()
        assertTrue(d.requests.isEmpty())
        assertEquals(FullSpeechError.ACCESS_LOST, s.snapshot.error)
        assertEquals(listOf("stop", "shutdown", "release"), d.cleanup.toList())
        assertFalse(AudioRuntime.isBusy())
    }
    @Test fun currentStoppedIsFailureButForeignStoppedAndOldDoneCannotReleaseNewOwner() {
        val d = Driver(); val c = FullSpeechCoordinator({ d })
        val s = checkNotNull(c.start("first", 49) { true }); drain()
        val id = d.requests.single().second
        d.events.onStopped("foreign"); drain()
        assertEquals(SpeechPhase.SPEAKING, s.snapshot.phase)
        d.events.onStopped(id); drain()
        assertEquals(FullSpeechError.ENGINE_ERROR, s.snapshot.error)
        val e = Driver(); val n = FullSpeechCoordinator({ e })
        val t = checkNotNull(n.start("second", 49) { true }); drain()
        try {
            d.events.onDone(id); d.events.onFocusLost(); drain()
            assertEquals(SpeechPhase.SPEAKING, t.snapshot.phase)
            assertTrue(e.cleanup.isEmpty())
        } finally { n.cancel(t.token); drain() }
    }
    @Test fun blockedWorkerCleanupDeadlineQuarantinesAndLateSuccessCannotFreeLease() {
        val clock = AtomicLong(); val gate = CountDownLatch(1)
        val d = Driver().apply { routeGate = gate }; val c = FullSpeechCoordinator({ d }, clock::get)
        val s = checkNotNull(c.start("bounded synthetic", 49) { true })
        try {
            assertTrue(d.entered.await(5, TimeUnit.SECONDS))
            c.cancel(s.token)
            clock.set(4999); c.tick()
            assertEquals(SpeechPhase.STOPPING, s.snapshot.phase)
            clock.set(5000); c.tick()
            assertEquals(FullSpeechError.CLEANUP_ERROR, s.snapshot.error)
            assertTrue(AudioRuntime.ownership.snapshot.quarantined)
        } finally { gate.countDown() }
        drain()
        assertEquals(listOf("stop", "shutdown", "release"), d.cleanup.toList())
        assertTrue(AudioRuntime.isBusy())
        assertTrue(AudioRuntime.ownership.snapshot.quarantined)
        assertNull(FullSpeechCoordinator({ Driver() }).start("new", 49) { true })
    }
    @Test fun mainWatchdogNeverWaitsForPotentiallyBlockingAuthorization() {
        val route = CountDownLatch(1); val authorization = CountDownLatch(1)
        val armed = AtomicBoolean(false); val d = Driver().apply { routeGate = route }
        val c = FullSpeechCoordinator({ d })
        val s = checkNotNull(c.start("safe synthetic", 49) {
            if (armed.get() && android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                check(authorization.await(5, TimeUnit.SECONDS))
            }
            true
        })
        var mainReturned = false
        try {
            assertTrue(d.entered.await(5, TimeUnit.SECONDS))
            armed.set(true)
            val enteredMain = CountDownLatch(1)
            val returned = CountDownLatch(1)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                enteredMain.countDown()
                c.tick()
                returned.countDown()
            }
            assertTrue("main runnable scheduled", enteredMain.await(5, TimeUnit.SECONDS))
            mainReturned = returned.await(1, TimeUnit.SECONDS)
        } finally {
            armed.set(false); authorization.countDown(); route.countDown()
            c.cancel(s.token); drain()
        }
        assertTrue("Main deadline must not cross potentially blocking authorization", mainReturned)
    }

    private fun cleanupFailure(step: String, throws: Boolean) {
        val d = Driver().apply { failureStep = step; throwFailure = throws }
        val c = FullSpeechCoordinator({ d })
        val s = checkNotNull(c.start("synthetic sent", 49) { true }); drain()
        assertEquals(1, d.requests.size)
        c.cancel(s.token); drain()
        assertEquals(listOf("stop", "shutdown", "release"), d.cleanup.toList())
        assertEquals(FullSpeechError.CLEANUP_ERROR, s.snapshot.error)
        assertTrue(AudioRuntime.ownership.snapshot.quarantined)
        assertNull(FullSpeechCoordinator({ Driver() }).start("another", 49) { true })
    }
    @Test fun stopFalseStillShutsDownReleasesAndQuarantines() = cleanupFailure("stop", false)
    @Test fun stopThrowsStillShutsDownReleasesAndQuarantines() = cleanupFailure("stop", true)
    @Test fun shutdownFalseStillReleasesAndQuarantines() = cleanupFailure("shutdown", false)
    @Test fun shutdownThrowsStillReleasesAndQuarantines() = cleanupFailure("shutdown", true)
    @Test fun releaseFalseQuarantinesAfterEveryOtherStep() = cleanupFailure("release", false)
    @Test fun releaseThrowsQuarantinesAfterEveryOtherStep() = cleanupFailure("release", true)

    @Test fun everyAudioKindAndInferenceBusyRefuseWithoutFactoryOrForeignRelease() {
        val factories = java.util.concurrent.atomic.AtomicInteger()
        val c = FullSpeechCoordinator({ factories.incrementAndGet(); Driver() })
        for (kind in com.samantha.core.AudioKind.values()) {
            val token = (AudioRuntime.nextOwner() as? OwnerAllocation.Granted)?.owner ?: error("Unexpected Denied in audio owner test fixture")
            assertTrue(AudioRuntime.ownership.acquire(token, kind))
            try {
                assertNull(c.start("private", 49) { true })
                assertTrue(AudioRuntime.ownership.owns(token))
            } finally { assertTrue(AudioRuntime.ownership.completeCleanup(token, true)) }
        }
        val lease = checkNotNull(InferenceRuntime.ownership.acquire(com.samantha.core.InferenceKind.LLM))
        try { assertNull(c.start("private", 49) { true }) }
        finally { assertTrue(InferenceRuntime.ownership.complete(lease, true)) }
        assertEquals(0, factories.get())
    }

    @Test fun focusAndDeviceLossBetweenChunksNeverResumeOnLateCallbacks() {
        val d = Driver(); val c = FullSpeechCoordinator({ d })
        val s = checkNotNull(c.start("a".repeat(513), 49) { true }); drain()
        val id = d.requests.single().second
        d.events.onStarted(id); d.events.onFocusLost(); d.events.onDone(id); drain()
        d.events.onRouteChanged(); d.events.onDeviceRemoved(); d.events.onDone(id); drain()
        assertEquals(1, d.requests.size)
        assertEquals(FullSpeechError.FOCUS_LOST, s.snapshot.error)
        assertFalse(AudioRuntime.isBusy())
    }

    @Test fun runtimeCapRefusesWholePlanAndDefaultLegacyDriverDoesNotAcceptText() {
        val defaultDriver = object : SpeechDriver {
            override fun initialize(listener: SpeechDriver.Listener) {}
            override fun configureRoute(deviceId: Int) = true
            override fun routeMatches() = true
            override fun speak(message: SpeechMessage, utteranceId: String) = true
            override fun stop() = true
            override fun shutdown() = true
            override fun releaseRoute() = true
        }
        assertEquals(0, defaultDriver.maxTextLength())
        assertFalse(defaultDriver.speakText("private", "id"))
        val d = Driver().apply { cap = 511 }; val c = FullSpeechCoordinator({ d })
        val s = checkNotNull(c.start("a".repeat(513), 49) { true }); drain()
        assertTrue(d.requests.isEmpty()); assertEquals(FullSpeechError.ENGINE_LIMIT, s.snapshot.error)
        assertFalse(AudioRuntime.isBusy())
    }

    @Test fun inferenceQuarantineRefusesWithoutFactoryEvenAfterLeaseCompletion() {
        val lease = checkNotNull(InferenceRuntime.ownership.acquire(com.samantha.core.InferenceKind.LLM))
        assertFalse(InferenceRuntime.ownership.complete(lease, false))
        val factories = java.util.concurrent.atomic.AtomicInteger()
        assertNull(FullSpeechCoordinator({ factories.incrementAndGet(); Driver() }).start("synthetic", 49) { true })
        assertEquals(0, factories.get()); assertTrue(InferenceRuntime.isQuarantined())
    }
    @Test fun nativeAccessDenialBeforePrepareCreatesNoExternalDriver() {
        val factories = java.util.concurrent.atomic.AtomicInteger()
        val c = FullSpeechCoordinator({ factories.incrementAndGet(); Driver() }, nativeAccess = { false })
        val s = c.start("synthetic", 49) { true }
        drain()
        assertEquals(0, factories.get())
        if (s != null) assertEquals(FullSpeechError.ACCESS_LOST, s.snapshot.error)
        assertFalse(AudioRuntime.isBusy())
    }
    @Test fun deviceRemovalAloneFailsCurrentRequestWithoutRestoration() {
        val d = Driver(); val c = FullSpeechCoordinator({ d })
        val s = checkNotNull(c.start("synthetic", 49) { true }); drain()
        d.events.onDeviceRemoved(); drain()
        assertEquals(FullSpeechError.ROUTE_LOST, s.snapshot.error)
        val id = d.requests.single().second
        d.events.onRouteChanged(); d.events.onStarted(id); d.events.onDone(id); drain()
        assertEquals(1, d.requests.size); assertFalse(AudioRuntime.isBusy())
    }

}
