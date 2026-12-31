package com.samantha.assistant

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.AudioKind
import com.samantha.core.FullSpeechError
import com.samantha.core.FullSpeechSession
import com.samantha.core.OwnerAllocation
import com.samantha.core.SpeechMessage
import com.samantha.core.SpeechPhase
import com.samantha.core.VoiceDescriptor
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual FullSpeech Work/owner/cleanup and the shared Android final-send boundary.
 * Functional controlled engine/voice/route only: no Android TTS/native/audio proof.
 * Sticky UNKNOWN methods require a fresh process, never an authority reset.
 */
@RunWith(AndroidJUnit4::class)
class ServiceVoiceOutputBoundaryIndependentTest {
    private class Driver : FullSpeechCommitDriver {
        val chosen = VoiceDescriptor("controlled-installed-ru", "ru", "RU", false, true)
        val events = CopyOnWriteArrayList<String>()
        val sent = CopyOnWriteArrayList<Pair<String, String>>()
        val probes = CopyOnWriteArrayList<Pair<String, Boolean>>()
        val allowed = AtomicBoolean(true)
        val route = AtomicBoolean(true)
        val catalogEntered = CountDownLatch(1)
        val secondCatalogEntered = CountDownLatch(1)
        val catalogCalls = AtomicInteger()
        val releaseEntered = CountDownLatch(1)
        @Volatile var catalogHold: CountDownLatch? = null
        @Volatile var releaseHold: CountDownLatch? = null
        @Volatile var actualVoice: VoiceDescriptor? = chosen
        @Volatile var foreign: FullSpeechSession? = null
        @Volatile var inspectOrdering = false
        @Volatile var failure: String? = null
        @Volatile var throwOnStop = false
        lateinit var listener: SpeechDriver.Listener
        lateinit var session: FullSpeechSession
        lateinit var hook: FullSpeechCommitHook
        var installed = 0
        override fun installFullSpeechCommit(session: FullSpeechSession, commit: FullSpeechCommitHook) {
            installed++
            this.session = session
            hook = commit
            events += "install"
        }
        override fun initialize(listener: SpeechDriver.Listener) {
            events += "initialize"
            this.listener = listener
            listener.onInitialized(null)
        }
        override fun configureRoute(deviceId: Int): Boolean { events += "configure:$deviceId"; return true }
        override fun routeMatches() = route.get()
        override fun maxTextLength() = 512
        override fun speak(message: SpeechMessage, utteranceId: String): Boolean = error("Generic path forbidden")
        override fun speakText(chunk: String, utteranceId: String): Boolean = FullSpeechVoiceBoundary.send(
            chosen, allowed::get, { actualVoice }, {
                events += "catalog"
                catalogEntered.countDown()
                if (catalogCalls.incrementAndGet() == 2) secondCatalogEntered.countDown()
                catalogHold?.let { check(it.await(5, TimeUnit.SECONDS)) { "Controlled catalog timeout" } }
                listOf(chosen)
            }, {
                events += "final-send"
                if (installed > 0) {
                    if (inspectOrdering) {
                        foreign?.let { probes += "foreign" to hook.beforeSpeak(it, chunk, utteranceId) }
                        probes += "chunk" to hook.beforeSpeak(session, chunk + "x", utteranceId)
                        probes += "id" to hook.beforeSpeak(session, chunk, "foreign-id")
                    }
                    if (!hook.beforeSpeak(session, chunk, utteranceId)) return@send false
                    if (inspectOrdering) probes += "duplicate" to hook.beforeSpeak(session, chunk, utteranceId)
                }
                events += "engine-speak"
                sent += chunk to utteranceId
                true
            }, route::get, allowed::get,
        )
        override fun stop(): Boolean {
            events += "stop"
            if (throwOnStop) throw IllegalStateException("Controlled stop failure")
            return failure != "stop"
        }
        override fun shutdown(): Boolean { events += "shutdown"; return failure != "shutdown" }
        override fun releaseRoute(): Boolean {
            events += "release"
            releaseEntered.countDown()
            releaseHold?.let { check(it.await(5, TimeUnit.SECONDS)) { "Controlled release timeout" } }
            return failure != "release"
        }
    }
    private class Plain(driver: SpeechDriver) : SpeechDriver by driver
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private fun drain() {
        repeat(5) {
            instrumentation.waitForIdleSync()
            val done = CountDownLatch(1)
            assertTrue(AudioRuntime.handler.post { done.countDown() })
            assertTrue("Actual audio worker barrier", done.await(5, TimeUnit.SECONDS))
        }
    }
    private fun service(c: FullSpeechCoordinator, text: String, hook: FullSpeechCommitHook,
        observed: MutableList<FullSpeechSession>): FullSpeechSession {
        var result: FullSpeechSession? = null
        instrumentation.runOnMainSync {
            result = c.start(text, 49, { true }, hook, FullSpeechCleanupObserver { observed += it })
        }
        return checkNotNull(result)
    }
    private fun commits(calls: MutableList<FullSpeechSession>) = object : FullSpeechCommitHook {
        override fun beforeSpeak(session: FullSpeechSession, chunk: String, utteranceId: String): Boolean {
            calls += session
            return true
        }
    }
    private fun cleanupOrder(d: Driver) = d.events.filter { it in setOf("stop", "shutdown", "release") }

    @Test fun blockingCatalogStopCannotConsumeCommitOrSendBytes() {
        val hold = CountDownLatch(1)
        val d = Driver().apply { catalogHold = hold }
        val c = FullSpeechCoordinator({ d })
        val hookCalls = CopyOnWriteArrayList<FullSpeechSession>()
        val observed = CopyOnWriteArrayList<FullSpeechSession>()
        val s = service(c, "Контрольный текст", commits(hookCalls), observed)
        try {
            assertTrue(d.catalogEntered.await(5, TimeUnit.SECONDS))
            assertTrue(hookCalls.isEmpty())
            assertTrue(d.sent.isEmpty())
            c.cancel(s.token)
            assertNull(c.takeCleanupResult(s))
            assertTrue(observed.isEmpty())
        } finally { hold.countDown() }
        drain()
        assertTrue(hookCalls.isEmpty())
        assertTrue(d.sent.isEmpty())
        assertEquals(listOf("stop", "shutdown", "release"), cleanupOrder(d))
        assertSame(s, observed.single())
        assertTrue(checkNotNull(c.takeCleanupResult(s)).known)
        assertNull(c.takeCleanupResult(s))
        assertFalse(AudioRuntime.isBusy())
    }

    @Test fun voiceMismatchAfterCatalogCannotReachActualWorkCommit() {
        val d = Driver().apply { actualVoice = chosen.copy(name = "different") }
        val c = FullSpeechCoordinator({ d })
        val calls = CopyOnWriteArrayList<FullSpeechSession>()
        val observed = CopyOnWriteArrayList<FullSpeechSession>()
        val s = service(c, "Не произносить", commits(calls), observed)
        drain()
        assertTrue(calls.isEmpty())
        assertTrue(d.sent.isEmpty())
        assertSame(s, observed.single())
        assertTrue(checkNotNull(c.takeCleanupResult(s)).known)
        assertEquals(listOf("stop", "shutdown", "release"), cleanupOrder(d))
    }

    @Test fun finalRouteRecheckAfterHeldCatalogDeniesCommit() {
        val hold = CountDownLatch(1)
        val d = Driver().apply { catalogHold = hold }
        val c = FullSpeechCoordinator({ d })
        val calls = CopyOnWriteArrayList<FullSpeechSession>()
        val observed = CopyOnWriteArrayList<FullSpeechSession>()
        val s = service(c, "Не произносить", commits(calls), observed)
        try {
            assertTrue(d.catalogEntered.await(5, TimeUnit.SECONDS))
            d.route.set(false)
        } finally { hold.countDown() }
        drain()
        assertTrue(calls.isEmpty())
        assertTrue(d.sent.isEmpty())
        assertSame(s, observed.single())
        assertTrue(checkNotNull(c.takeCleanupResult(s)).known)
    }

    @Test fun actualOrderedChunksRejectForeignChangedAndDuplicateCommit() {
        val oldDriver = Driver()
        val old = FullSpeechCoordinator({ oldDriver })
        val oldObserved = CopyOnWriteArrayList<FullSpeechSession>()
        val previous = service(old, "Прежний текст", commits(CopyOnWriteArrayList()), oldObserved)
        drain()
        old.cancel(previous.token)
        drain()
        assertTrue(checkNotNull(old.takeCleanupResult(previous)).known)
        val d = Driver().apply { inspectOrdering = true; foreign = previous }
        val c = FullSpeechCoordinator({ d })
        val calls = CopyOnWriteArrayList<FullSpeechSession>()
        val observed = CopyOnWriteArrayList<FullSpeechSession>()
        val text = "я".repeat(1025)
        val s = service(c, text, commits(calls), observed)
        try {
            drain()
            assertEquals(listOf("install", "initialize"), d.events.take(2))
            for (index in 0 until 3) {
                assertEquals(index + 1, d.sent.size)
                val id = d.sent[index].second
                d.listener.onDone(id) // onDone alone is not completion or cleanup.
                drain()
                assertEquals(index + 1, d.sent.size)
                assertTrue(observed.isEmpty())
                d.listener.onStarted(id)
                d.listener.onDone(id)
                drain()
                d.listener.onStarted(id)
                d.listener.onDone(id)
                drain()
            }
            assertEquals(text, d.sent.joinToString("") { it.first })
            assertEquals(3, d.sent.map { it.second }.toSet().size)
            assertEquals(3, calls.size)
            assertTrue(calls.all { it === s })
            assertEquals(12, d.probes.size)
            assertTrue(d.probes.all { !it.second })
            assertSame(s, observed.single())
            assertTrue(checkNotNull(c.takeCleanupResult(s)).known)
            assertNull(c.takeCleanupResult(previous))
            assertNull(c.takeCleanupResult(s))
            assertEquals(SpeechPhase.COMPLETED, s.snapshot.phase)
        } finally { c.cancel(s.token); drain() }
    }

    @Test fun heldActualRouteReleaseCannotPublishReceiptOrFreeAudioOwner() {
        val hold = CountDownLatch(1)
        val d = Driver().apply { releaseHold = hold }
        val c = FullSpeechCoordinator({ d })
        val observed = CopyOnWriteArrayList<FullSpeechSession>()
        val s = service(c, "Проверка очистки", commits(CopyOnWriteArrayList()), observed)
        try {
            drain()
            val id = d.sent.single().second
            d.listener.onStarted(id)
            d.listener.onDone(id)
            assertTrue(d.releaseEntered.await(5, TimeUnit.SECONDS))
            assertNull(c.takeCleanupResult(s))
            assertTrue(observed.isEmpty())
            assertTrue(AudioRuntime.ownership.owns(s.token))
            val denied = FullSpeechCoordinator({ error("Factory while own cleanup held") })
            assertNull(denied.start("Нельзя", 49) { true })
        } finally { hold.countDown() }
        drain()
        assertSame(s, observed.single())
        assertTrue(checkNotNull(c.takeCleanupResult(s)).known)
        assertFalse(AudioRuntime.isBusy())
        val capture = (AudioRuntime.nextOwner() as OwnerAllocation.Granted).owner
        assertTrue(AudioRuntime.ownership.acquire(capture, AudioKind.DICTATION))
        assertTrue(AudioRuntime.ownership.completeCleanup(capture, true))
        assertEquals(listOf("stop", "shutdown", "release"), cleanupOrder(d))
    }

    @Test fun failedShutdownIssuesActualUnknownReceiptAfterAllCleanupAttempts() {
        val d = Driver().apply { failure = "shutdown" }
        val c = FullSpeechCoordinator({ d })
        val observed = CopyOnWriteArrayList<FullSpeechSession>()
        val s = service(c, "Ошибка очистки", commits(CopyOnWriteArrayList()), observed)
        drain()
        c.cancel(s.token)
        drain()
        assertEquals(listOf("stop", "shutdown", "release"), cleanupOrder(d))
        assertSame(s, observed.single())
        assertFalse(checkNotNull(c.takeCleanupResult(s)).known)
        assertNull(c.takeCleanupResult(s))
        assertTrue(AudioRuntime.ownership.snapshot.quarantined)
        assertNull(FullSpeechCoordinator({ error("No factory after unknown") }).start("Нельзя", 49) { true })
    }

    @Test fun throwingStopStillAttemptsShutdownRouteAndIssuesUnknownOnce() {
        val d = Driver().apply { throwOnStop = true }
        val c = FullSpeechCoordinator({ d })
        val observed = CopyOnWriteArrayList<FullSpeechSession>()
        val s = service(c, "Ошибка stop", commits(CopyOnWriteArrayList()), observed)
        drain()
        c.cancel(s.token)
        drain()
        assertEquals(listOf("stop", "shutdown", "release"), cleanupOrder(d))
        assertSame(s, observed.single())
        assertFalse(checkNotNull(c.takeCleanupResult(s)).known)
        assertNull(c.takeCleanupResult(s))
        assertTrue(AudioRuntime.ownership.snapshot.quarantined)
    }

    @Test fun unsupportedPlainServiceDriverCleansActualWorkBeforeReceipt() {
        val d = Driver()
        val c = FullSpeechCoordinator({ Plain(d) })
        val calls = CopyOnWriteArrayList<FullSpeechSession>()
        val observed = CopyOnWriteArrayList<FullSpeechSession>()
        val s = service(c, "Не произносить", commits(calls), observed)
        drain()
        assertEquals(0, d.installed)
        assertFalse(d.events.contains("initialize"))
        assertTrue(calls.isEmpty())
        assertTrue(d.sent.isEmpty())
        assertEquals(FullSpeechError.INIT_ERROR, s.snapshot.error)
        assertEquals(listOf("stop", "shutdown", "release"), cleanupOrder(d))
        assertSame(s, observed.single())
        assertTrue(checkNotNull(c.takeCleanupResult(s)).known)
        assertNull(c.takeCleanupResult(s))
    }

    @Test fun legacyPlainStartDoesNotInstallOrRequireServiceCommit() {
        val d = Driver()
        val c = FullSpeechCoordinator({ Plain(d) })
        val s = checkNotNull(c.start("Прежний ручной текст", 49) { true })
        try {
            drain()
            assertEquals(0, d.installed)
            assertEquals("Прежний ручной текст", d.sent.single().first)
            assertNull(c.takeCleanupResult(s))
            val id = d.sent.single().second
            d.listener.onStarted(id)
            d.listener.onDone(id)
            drain()
            assertEquals(SpeechPhase.COMPLETED, s.snapshot.phase)
            assertEquals(listOf("stop", "shutdown", "release"), cleanupOrder(d))
            assertFalse(AudioRuntime.isBusy())
        } finally { c.cancel(s.token); drain() }
    }

    @Test fun serviceDeadlineAtSixtySecondsDeniesNextChunkAfterEarlierCommit() {
        val clock = AtomicLong()
        val d = Driver()
        val c = FullSpeechCoordinator({ d }, clock::get)
        val calls = CopyOnWriteArrayList<FullSpeechSession>()
        val observed = CopyOnWriteArrayList<FullSpeechSession>()
        val s = service(c, "я".repeat(513), commits(calls), observed)
        drain()
        val first = d.sent.single().second
        d.listener.onStarted(first)
        drain()
        val hold = CountDownLatch(1)
        d.catalogHold = hold
        clock.set(20000)
        d.listener.onDone(first)
        try {
            assertTrue(d.secondCatalogEntered.await(5, TimeUnit.SECONDS))
            clock.set(60000)
        } finally { hold.countDown() }
        drain()
        assertEquals(1, d.sent.size)
        assertEquals(1, calls.size)
        assertEquals(FullSpeechError.TOTAL_TIMEOUT, s.snapshot.error)
        assertSame(s, observed.single())
        assertTrue(checkNotNull(c.takeCleanupResult(s)).known)
    }
}
