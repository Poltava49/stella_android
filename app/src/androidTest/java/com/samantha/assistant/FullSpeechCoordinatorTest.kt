package com.samantha.assistant

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.FullSpeechError
import com.samantha.core.SpeechMessage
import com.samantha.core.SpeechPhase
import com.samantha.core.VoiceDescriptor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FullSpeechCoordinatorTest {
    private class Driver(private val limit: Int = 512, private val route: () -> Boolean = { true }) : SpeechDriver {
        lateinit var listener: SpeechDriver.Listener
        val requests = CopyOnWriteArrayList<Pair<String, String>>()
        val initialized = CountDownLatch(1)
        val cleaned = CountDownLatch(1)
        override fun initialize(listener: SpeechDriver.Listener) {
            this.listener = listener; listener.onInitialized(null); initialized.countDown()
        }
        override fun configureRoute(deviceId: Int) = true
        override fun routeMatches() = route()
        override fun maxTextLength() = limit
        override fun speak(message: SpeechMessage, utteranceId: String) = false
        override fun speakText(chunk: String, utteranceId: String): Boolean { requests.add(chunk to utteranceId); return true }
        override fun stop() = true
        override fun shutdown() = true
        override fun releaseRoute(): Boolean { cleaned.countDown(); return true }
    }
    private fun drain() {
        repeat(5) {
            val barrier = CountDownLatch(1); AudioRuntime.handler.post { barrier.countDown() }
            assertTrue(barrier.await(5, TimeUnit.SECONDS))
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        }
    }
    @Test fun invalidTextAndDeniedAccessNeverCreateDriverOrLease() {
        val factories = AtomicInteger()
        val coordinator = FullSpeechCoordinator({ factories.incrementAndGet(); Driver() })
        assertNull(coordinator.start("\uD800", 49) { true })
        assertNull(coordinator.start("Синтетический текст", 49) { false })
        drain()
        assertEquals(0, factories.get()); assertFalse(AudioRuntime.isBusy())
    }
    @Test fun freshWorkerDenialBeforeFactoryDoesNotInitializeOrSend() {
        val factories = AtomicInteger()
        val coordinator = FullSpeechCoordinator({ factories.incrementAndGet(); Driver() }, nativeAccess = { false })
        val session = checkNotNull(coordinator.start("Синтетический текст", 49) { true })
        drain()
        assertEquals(0, factories.get())
        assertEquals(FullSpeechError.ACCESS_LOST, session.snapshot.error)
        assertFalse(AudioRuntime.isBusy())
    }
    @Test fun allChunksArePreflightedAgainstRuntimeCapBeforeAnyText() {
        val driver = Driver(511)
        val coordinator = FullSpeechCoordinator({ driver })
        val session = checkNotNull(coordinator.start("a".repeat(513), 49) { true })
        assertTrue(driver.cleaned.await(5, TimeUnit.SECONDS)); drain()
        assertTrue(driver.requests.isEmpty())
        assertEquals(FullSpeechError.ENGINE_LIMIT, session.snapshot.error)
        assertFalse(AudioRuntime.isBusy())
    }
    @Test fun doneWithoutStartAndDuplicateDoneCannotAdvanceChunks() {
        val driver = Driver(); val coordinator = FullSpeechCoordinator({ driver })
        val text = "a".repeat(513)
        val session = checkNotNull(coordinator.start(text, 49) { true })
        assertTrue(driver.initialized.await(5, TimeUnit.SECONDS)); drain()
        val first = driver.requests.single()
        driver.listener.onDone(first.second); drain()
        assertEquals(1, driver.requests.size)
        driver.listener.onStarted(first.second); driver.listener.onDone(first.second); drain()
        assertEquals(2, driver.requests.size)
        driver.listener.onDone(first.second); drain()
        assertEquals(2, driver.requests.size)
        val second = driver.requests.last()
        driver.listener.onStarted(second.second); driver.listener.onDone(second.second)
        assertTrue(driver.cleaned.await(5, TimeUnit.SECONDS)); drain()
        assertEquals(text, driver.requests.joinToString("") { it.first })
        assertEquals(SpeechPhase.COMPLETED, session.snapshot.phase)
        assertFalse(AudioRuntime.isBusy())
    }
    @Test fun currentUnexpectedStopFailsAndDoesNotAdvance() {
        val driver = Driver(); val coordinator = FullSpeechCoordinator({ driver })
        val session = checkNotNull(coordinator.start("a".repeat(513), 49) { true })
        assertTrue(driver.initialized.await(5, TimeUnit.SECONDS)); drain()
        driver.listener.onStopped(driver.requests.single().second)
        assertTrue(driver.cleaned.await(5, TimeUnit.SECONDS)); drain()
        assertEquals(FullSpeechError.ENGINE_ERROR, session.snapshot.error)
        assertEquals(1, driver.requests.size)
    }
    @Test fun revocationDuringBlockedVoiceCatalogNeverReachesNativeSpeak() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1); val finished = CountDownLatch(1)
        val allowed = AtomicBoolean(true); val sends = AtomicInteger()
        val chosen = VoiceDescriptor("synthetic-ru", "ru", "RU", false, true)
        AudioRuntime.handler.post {
            try {
                assertFalse(FullSpeechVoiceBoundary.send(chosen, allowed::get, { chosen }, {
                    entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); listOf(chosen)
                }, { sends.incrementAndGet(); true }, cachedAuthorized = allowed::get))
            } finally { finished.countDown() }
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        allowed.set(false); release.countDown()
        assertTrue(finished.await(5, TimeUnit.SECONDS)); assertEquals(0, sends.get())
    }
    @Test fun routeChangedDuringBlockedCatalogNeverReachesNativeSpeak() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1); val finished = CountDownLatch(1)
        val route = AtomicBoolean(true); val sends = AtomicInteger()
        val chosen = VoiceDescriptor("synthetic-ru", "ru", "RU", false, true)
        AudioRuntime.handler.post {
            try {
                assertFalse(FullSpeechVoiceBoundary.send(chosen, { true }, { chosen }, {
                    entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); listOf(chosen)
                }, { sends.incrementAndGet(); true }, route::get, { true }))
            } finally { finished.countDown() }
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        route.set(false); release.countDown()
        assertTrue(finished.await(5, TimeUnit.SECONDS)); assertEquals(0, sends.get())
    }
    @Test fun finalActualRouteIsFollowedOnlyByCachedAuthorization() {
        val routeQueried = AtomicBoolean(); val refreshAfterRoute = AtomicInteger(); val sends = AtomicInteger()
        val chosen = VoiceDescriptor("synthetic-ru", "ru", "RU", false, true)
        assertTrue(FullSpeechVoiceBoundary.send(chosen, {
            if (routeQueried.get()) refreshAfterRoute.incrementAndGet()
            true
        }, { chosen }, { listOf(chosen) }, { sends.incrementAndGet(); true }, {
            routeQueried.set(true); true
        }, { true }))
        assertEquals("Blocking access refresh cannot follow the final route query", 0, refreshAfterRoute.get())
        assertEquals(1, sends.get())
    }
    @Test fun sourceRevokedDuringFinalRouteIsRejectedByCachedGuardWithoutAnotherRefresh() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1); val finished = CountDownLatch(1)
        val source = AtomicBoolean(true); val sends = AtomicInteger(); val result = AtomicBoolean(true)
        val chosen = VoiceDescriptor("synthetic-ru", "ru", "RU", false, true)
        AudioRuntime.handler.post {
            try {
                result.set(FullSpeechVoiceBoundary.send(chosen, { true }, { chosen }, { listOf(chosen) }, {
                    sends.incrementAndGet(); true
                }, {
                    entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); true
                }, source::get))
            } finally { finished.countDown() }
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        source.set(false); release.countDown()
        assertTrue(finished.await(5, TimeUnit.SECONDS)); assertFalse(result.get()); assertEquals(0, sends.get())
    }
    @Test fun routeSwitchedDuringFreshAccessIsQueriedAfterThatRefresh() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1); val finished = CountDownLatch(1)
        val catalogReturned = AtomicBoolean(); val route = AtomicBoolean(true); val sends = AtomicInteger()
        val result = AtomicBoolean(true)
        val chosen = VoiceDescriptor("synthetic-ru", "ru", "RU", false, true)
        AudioRuntime.handler.post {
            try {
                result.set(FullSpeechVoiceBoundary.send(chosen, {
                    if (catalogReturned.get()) { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
                    true
                }, { chosen }, { catalogReturned.set(true); listOf(chosen) }, {
                    sends.incrementAndGet(); true
                }, route::get, { true }))
            } finally { finished.countDown() }
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        route.set(false); release.countDown()
        assertTrue(finished.await(5, TimeUnit.SECONDS)); assertFalse(result.get()); assertEquals(0, sends.get())
    }
    @Test fun coordinatorRechecksRouteAfterBlockingFreshAccessBeforeSendingAnyChunk() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val routeQueried = AtomicBoolean(); val route = AtomicBoolean(true); val blocked = AtomicBoolean()
        val driver = Driver(route = { routeQueried.set(true); route.get() })
        val coordinator = FullSpeechCoordinator({ driver }, nativeAccess = {
            if (routeQueried.get() && blocked.compareAndSet(false, true)) {
                entered.countDown(); check(release.await(5, TimeUnit.SECONDS))
            }
            true
        })
        val session = checkNotNull(coordinator.start("Синтетический текст", 49) { true })
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        route.set(false); release.countDown()
        assertTrue(driver.cleaned.await(5, TimeUnit.SECONDS)); drain()
        assertTrue(driver.requests.isEmpty()); assertEquals(FullSpeechError.ROUTE_LOST, session.snapshot.error)
        assertFalse(AudioRuntime.isBusy())
    }
    @Test fun blockedFactoryIsLogicallyQuarantinedAndStillCleansUpAfterReturning() {
        val clock = AtomicLong(); val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val driver = Driver()
        val coordinator = FullSpeechCoordinator({
            entered.countDown(); check(release.await(10, TimeUnit.SECONDS)); driver
        }, clock::get)
        val session = checkNotNull(coordinator.start("Синтетический текст", 49) { true })
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        try {
            clock.set(5000); coordinator.tick()
            assertEquals(SpeechPhase.STOPPING, session.snapshot.phase)
            clock.set(10000); coordinator.tick()
            assertEquals(FullSpeechError.CLEANUP_ERROR, session.snapshot.error)
            assertTrue(AudioRuntime.ownership.snapshot.quarantined)
        } finally { release.countDown() }
        assertTrue(driver.cleaned.await(5, TimeUnit.SECONDS)); drain()
        assertTrue(driver.requests.isEmpty())
        assertTrue(AudioRuntime.ownership.snapshot.quarantined)
        assertEquals(FullSpeechError.CLEANUP_ERROR, session.snapshot.error)
    }
}
