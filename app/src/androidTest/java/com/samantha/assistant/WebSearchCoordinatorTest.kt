package com.samantha.assistant

import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.WebSearchController as Core
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

internal class WebSearchTestStore(initiallyConfigured: Boolean = true) : WebSearchCredentialStore {
    @Volatile var configured = initiallyConfigured
    @Volatile var revision = 0L
    val writes = AtomicInteger()
    var statusEntered: CountDownLatch? = null
    var statusRelease: CountDownLatch? = null
    private fun worker() { check(Looper.myLooper() !== Looper.getMainLooper()) }
    override fun status(): CredentialResult<CredentialStatus> {
        worker(); statusEntered?.countDown(); statusRelease?.await(5, TimeUnit.SECONDS)
        return CredentialResult.Success(CredentialStatus(configured, revision))
    }
    override fun replace(value: CharArray): CredentialResult<CredentialStatus> {
        worker(); writes.incrementAndGet(); configured = true; revision++
        value.fill('\u0000'); return CredentialResult.Success(CredentialStatus(configured, revision))
    }
    override fun delete(): CredentialResult<CredentialStatus> {
        worker(); writes.incrementAndGet(); configured = false; revision++
        return CredentialResult.Success(CredentialStatus(configured, revision))
    }
    override fun readForRevision(expectedRevision: Long, use: (CharArray) -> Core.Outcome): Core.Outcome {
        worker()
        if (!configured || revision != expectedRevision) return Core.Outcome.Cancelled
        val key = charArrayOf('t')
        return try { use(key) } finally { key.fill('\u0000') }
    }
}
internal fun <T> webMain(action: () -> T): T {
    val result = AtomicReference<T>()
    InstrumentationRegistry.getInstrumentation().runOnMainSync { result.set(action()) }
    return result.get()
}
internal fun webEventually(condition: () -> Boolean) {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
    while (!condition()) {
        if (System.nanoTime() >= deadline) fail("Expected search state was not reached")
        Thread.sleep(20)
    }
}

@RunWith(AndroidJUnit4::class)
class WebSearchCoordinatorTest {
    private val now = AtomicLong(1000)
    private fun ready(store: WebSearchTestStore, transport: SearchTransport): Pair<WebSearchCoordinator, WebSearchCoordinator.Session> {
        val coordinator = webMain { WebSearchCoordinator(store, transport, now::get) }
        val session = webMain { coordinator.attach {} }
        webEventually { webMain { !coordinator.state().busy } }
        return coordinator to session
    }
    private fun start(c: WebSearchCoordinator, s: WebSearchCoordinator.Session) = webMain {
        c.edit(s, "Синтетический запрос"); c.review(s); c.confirm(s)
    }
    @Test fun noKeyOrConfirmationNeverDispatchesAndDoubleConfirmStartsOnce() {
        val calls = AtomicInteger()
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val transport = SearchTransport { request, _, _, gate ->
            assertNotSame(Looper.getMainLooper(), Looper.myLooper())
            if (gate.allowed(request)) calls.incrementAndGet()
            entered.countDown(); release.await(5, TimeUnit.SECONDS); Core.Outcome.Empty
        }
        val store = WebSearchTestStore(false)
        val (c, s) = ready(store, transport)
        webMain { c.edit(s, "тест"); c.review(s); c.confirm(s) }
        assertEquals(0, calls.get())
        assertEquals(Core.Code.SetupRequired, (webMain { c.state().state } as Core.State.Error).code)
        val secret = charArrayOf('t')
        webMain { assertTrue(c.replaceKey(secret)) }
        webEventually { webMain { !c.state().busy } }
        assertTrue(secret.all { it == '\u0000' })
        try {
            webMain { c.edit(s, "тест"); c.review(s) }
            assertEquals(0, calls.get())
            webMain { c.confirm(s); c.confirm(s) }
            assertTrue(entered.await(5, TimeUnit.SECONDS)); assertEquals(1, calls.get())
        } finally { release.countDown(); webMain { c.detach(s) } }
    }
    @Test fun cancelBeforeDelayedGateDeniesDispatchAndDropsPrivateReview() {
        val beforeGate = CountDownLatch(1); val release = CountDownLatch(1); val requests = AtomicInteger()
        val (c, s) = ready(WebSearchTestStore(), SearchTransport { request, _, _, gate ->
            beforeGate.countDown(); release.await(5, TimeUnit.SECONDS)
            if (gate.allowed(request)) requests.incrementAndGet()
            Core.Outcome.Empty
        })
        try {
            start(c, s); assertTrue(beforeGate.await(5, TimeUnit.SECONDS))
            webMain { c.cancel(s) }
            assertTrue(webMain { c.state().state is Core.State.Stopping })
            release.countDown()
            webEventually { webMain { !c.state().busy } }
            assertEquals(0, requests.get()); assertTrue(webMain { c.state().state === Core.State.Cancelled })
        } finally { release.countDown(); webMain { c.detach(s) } }
    }
    @Test fun mutationWaitsForActualFinallyExitAndNeverOverlapsSearchWorker() {
        val closing = CountDownLatch(1); val release = CountDownLatch(1)
        val store = WebSearchTestStore()
        val (c, s) = ready(store, SearchTransport { _, _, cancellation, _ ->
            cancellation.registerClose { closing.countDown(); release.await(5, TimeUnit.SECONDS) }
            Core.Outcome.Empty
        })
        val secret = charArrayOf('x')
        try {
            start(c, s); assertTrue(closing.await(5, TimeUnit.SECONDS))
            webMain { assertTrue(c.replaceKey(secret)) }
            assertEquals(0, store.writes.get())
            assertTrue(webMain { c.state().busy && c.state().state is Core.State.Stopping })
            webMain { c.edit(s, "другой"); c.review(s); c.confirm(s) }
            assertEquals(0, store.writes.get())
            release.countDown()
            webEventually { store.writes.get() == 1 && webMain { !c.state().busy } }
            assertTrue(secret.all { it == '\u0000' }); assertEquals(1L, store.revision)
        } finally { release.countDown(); webMain { c.detach(s) } }
    }
    @Test fun cleanupDeadlineIsStickyDespiteLateExitNewOwnerAndMutation() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val store = WebSearchTestStore()
        val (c, s) = ready(store, SearchTransport { _, _, _, _ ->
            entered.countDown(); release.await(5, TimeUnit.SECONDS); Core.Outcome.Empty
        })
        try {
            start(c, s); assertTrue(entered.await(5, TimeUnit.SECONDS))
            now.set(2000); webMain { c.cancel(s) }; now.set(7000)
            webEventually { webMain { c.state().state === Core.State.RestartRequired } }
            val secret = charArrayOf('x')
            webMain { assertFalse(c.replaceKey(secret)); c.attach {} }
            assertTrue(secret.all { it == '\u0000' }); assertEquals(0, store.writes.get())
            release.countDown(); webEventually { webMain { !c.state().busy } }
            assertTrue(webMain { c.state().state === Core.State.RestartRequired })
        } finally { release.countDown(); webMain { c.detach(s) } }
    }
    @Test fun totalDeadlineIncludesBlockedTransportAndReturnsTimeoutAfterKnownExit() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val (c, s) = ready(WebSearchTestStore(), SearchTransport { _, _, _, _ ->
            entered.countDown(); release.await(5, TimeUnit.SECONDS); Core.Outcome.Empty
        })
        try {
            start(c, s); assertTrue(entered.await(5, TimeUnit.SECONDS)); now.set(21000)
            webEventually { webMain { c.state().state is Core.State.Stopping } }
            release.countDown(); webEventually { webMain { !c.state().busy } }
            assertEquals(Core.Code.Timeout, (webMain { c.state().state } as Core.State.Error).code)
        } finally { release.countDown(); webMain { c.detach(s) } }
    }
    @Test fun throwingResourceCloseNeverPublishesSuccessOrAllowsNewWork() {
        val (c, s) = ready(WebSearchTestStore(), SearchTransport { _, _, cancellation, _ ->
            cancellation.registerClose { throw IllegalStateException("redacted fixture") }
            Core.Outcome.Empty
        })
        start(c, s)
        webEventually { webMain { c.state().state === Core.State.RestartRequired } }
        assertFalse(webMain { c.deleteKey() })
        webMain { c.detach(s) }
    }
    @Test fun fatalWorkerErrorClosesAuthorityWithoutPublishingRawDiagnostics() {
        val (c, s) = ready(WebSearchTestStore(), SearchTransport { _, _, _, _ -> throw AssertionError("redacted fixture") })
        start(c, s)
        webEventually { webMain { c.state().state === Core.State.RestartRequired } }
        assertEquals("WebSearchViewState", webMain { c.state().toString() })
        webMain { c.detach(s) }
    }
    @Test fun detachAndReplacementOwnerCannotReceiveLateOutcome() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val oldNotifications = AtomicInteger()
        val (c, s) = ready(WebSearchTestStore(), SearchTransport { _, _, _, _ ->
            entered.countDown(); release.await(5, TimeUnit.SECONDS); Core.Outcome.Empty
        })
        try {
            start(c, s); assertTrue(entered.await(5, TimeUnit.SECONDS))
            val next = webMain { c.detach(s); c.attach { oldNotifications.incrementAndGet() } }
            webMain { c.confirm(s); c.edit(s, "stale") }
            release.countDown(); webEventually { webMain { !c.state().busy } }
            assertTrue(webMain { c.state().state is Core.State.Draft })
            assertTrue(oldNotifications.get() > 0)
            webMain { c.detach(next) }
        } finally { release.countDown(); webMain { c.detach(s) } }
    }
    @Test fun blockedInitialStatusCannotCreateSecondWorkerOrRetainRejectedSecret() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val store = WebSearchTestStore().apply { statusEntered = entered; statusRelease = release }
        val c = webMain { WebSearchCoordinator(store, SearchTransport { _, _, _, _ -> Core.Outcome.Empty }) }
        val session = webMain { c.attach {} }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val chars = charArrayOf('x')
            webMain { assertFalse(c.replaceKey(chars)); c.deleteKey(); c.cancel(session); c.review(session) }
            assertTrue(chars.all { it == '\u0000' }); assertEquals(0, store.writes.get())
            assertTrue(webMain { c.state().busy })
        } finally { release.countDown(); webMain { c.detach(session) } }
    }
    @Test fun terminatedTransportStillCannotReleaseBarrierWhileCancellationCloserIsAlive() {
        val registered = CountDownLatch(1); val allowReturn = CountDownLatch(1)
        val closeEntered = CountDownLatch(1); val closeRelease = CountDownLatch(1)
        val worker = AtomicReference<Thread>()
        val store = WebSearchTestStore()
        val (c, session) = ready(store, SearchTransport { _, _, cancellation, _ ->
            worker.set(Thread.currentThread())
            cancellation.registerClose { closeEntered.countDown(); closeRelease.await(5, TimeUnit.SECONDS) }
            registered.countDown(); allowReturn.await(5, TimeUnit.SECONDS); Core.Outcome.Empty
        })
        try {
            start(c, session); assertTrue(registered.await(5, TimeUnit.SECONDS))
            webMain { c.cancel(session) }; assertTrue(closeEntered.await(5, TimeUnit.SECONDS))
            allowReturn.countDown()
            webEventually { worker.get().state === Thread.State.TERMINATED }
            assertTrue(webMain { c.state().busy && c.state().state is Core.State.Stopping })
            webMain { assertTrue(c.deleteKey()) }
            assertEquals(0, store.writes.get())
            closeRelease.countDown()
            webEventually { store.writes.get() == 1 && webMain { !c.state().busy } }
            assertFalse(store.configured)
        } finally { allowReturn.countDown(); closeRelease.countDown(); webMain { c.detach(session) } }
    }

    private fun ownField(target: Any, name: String): Any? = target.javaClass.getDeclaredField(name).apply {
        isAccessible = true
    }.get(target)
    private fun freezePoll(c: WebSearchCoordinator) {
        check(Looper.myLooper() === Looper.getMainLooper())
        (ownField(c, "handler") as android.os.Handler).removeCallbacks(ownField(c, "pump") as Runnable)
        c.javaClass.getDeclaredField("pumpPosted").apply { isAccessible = true }.setBoolean(c, true)
    }
    private fun pollOnce(c: WebSearchCoordinator) = webMain {
        try { (ownField(c, "pump") as Runnable).run() } finally { freezePoll(c) }
    }
    private fun terminated(thread: Thread) {
        assertNotSame(Looper.getMainLooper(), Looper.myLooper())
        thread.join(5000); assertEquals(Thread.State.TERMINATED, thread.state)
    }
    private fun storeExited(c: WebSearchCoordinator) {
        val thread = webMain { ownField(c, "storeWork")?.let { ownField(it, "thread") as Thread } }
        thread?.let(::terminated); pollOnce(c)
    }
    private fun manual(store: WebSearchCredentialStore, transport: SearchTransport): Pair<WebSearchCoordinator, WebSearchCoordinator.Session> {
        val pair = webMain {
            val c = WebSearchCoordinator(store, transport, now::get)
            val s = c.attach {}; freezePoll(c); c to s
        }
        storeExited(pair.first)
        return pair
    }
    private class HeldTransport : SearchTransport {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val thread = AtomicReference<Thread>()
        val cancellation = AtomicReference<SearchCancellation>()
        val closed = AtomicInteger()
        val lateGate = AtomicReference<() -> Boolean>()
        override fun execute(request: Core.Request, deadlineElapsedMs: Long, cancellation: SearchCancellation, gate: DispatchGate): Core.Outcome {
            thread.set(Thread.currentThread()); this.cancellation.set(cancellation)
            lateGate.set { gate.allowed(request) }
            cancellation.registerClose { closed.incrementAndGet() }
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            return Core.Outcome.Empty
        }
    }
    private fun finishHeld(transport: HeldTransport) {
        transport.release.countDown(); terminated(checkNotNull(transport.thread.get()))
        (ownField(checkNotNull(transport.cancellation.get()), "cleanupThread") as? Thread)?.let(::terminated)
        assertEquals(1, transport.closed.get())
    }
    @Test fun exactSearchDeadlineAndroidFinishedBeforeTickAndTickBeforeFinished() {
        for (time in listOf(20999L, 21000L, 21001L)) for (tickFirst in listOf(false, true)) {
            now.set(1000)
            val transport = HeldTransport()
            val (c, session) = manual(WebSearchTestStore(), transport)
            try {
                start(c, session); assertTrue(transport.entered.await(5, TimeUnit.SECONDS))
                assertEquals(21000L, (webMain { c.state().state } as Core.State.Searching).deadlineElapsedMs)
                now.set(time)
                if (tickFirst) {
                    pollOnce(c)
                    val state = webMain { c.state().state }
                    if (time < 21000) assertTrue(state is Core.State.Searching)
                    else assertEquals(time + 5000, (state as Core.State.Stopping).cleanupDeadlineElapsedMs)
                }
                finishHeld(transport); pollOnce(c)
                val state = webMain { c.state().state }
                if (time < 21000) assertTrue(state is Core.State.EmptyResults)
                else assertEquals(Core.Code.Timeout, (state as Core.State.Error).code)
                assertFalse(webMain { c.state().busy })
            } finally {
                finishHeld(transport); webMain { c.detach(session); freezePoll(c) }
            }
        }
    }
    @Test fun exactCleanupDeadlineAndroidFinishedAndTickOrderRemainStickyAtBoundary() {
        for (time in listOf(6999L, 7000L, 7001L)) for (tickFirst in listOf(false, true)) {
            now.set(1000)
            val transport = HeldTransport()
            val (c, session) = manual(WebSearchTestStore(), transport)
            try {
                start(c, session); assertTrue(transport.entered.await(5, TimeUnit.SECONDS))
                now.set(2000); webMain { c.cancel(session) }
                assertEquals(7000L, (webMain { c.state().state } as Core.State.Stopping).cleanupDeadlineElapsedMs)
                now.set(time)
                if (tickFirst) pollOnce(c)
                finishHeld(transport); pollOnce(c)
                if (time < 7000) assertSame(Core.State.Cancelled, webMain { c.state().state })
                else {
                    assertSame(Core.State.RestartRequired, webMain { c.state().state })
                    webMain { c.attach {}; assertFalse(c.deleteKey()) }
                    pollOnce(c)
                    assertSame(Core.State.RestartRequired, webMain { c.state().state })
                }
                assertFalse(webMain { c.state().busy })
            } finally { finishHeld(transport); webMain { c.detach(session); freezePoll(c) } }
        }
    }
    @Test fun detachedOldListenerAndSessionCannotChangeNewSuccessfulResult() {
        now.set(1000)
        val calls = AtomicInteger(); val oldCalls = AtomicInteger(); val newCalls = AtomicInteger()
        val held = HeldTransport()
        val item = checkNotNull(com.samantha.core.WebSearchResult.validate("Источник", "https://example.com/b", null))
        val (c, unused) = manual(WebSearchTestStore(), SearchTransport { request, deadline, cancellation, gate ->
            if (calls.incrementAndGet() == 1) held.execute(request, deadline, cancellation, gate)
            else Core.Outcome.Success(listOf(item), 0)
        })
        val old = webMain { c.detach(unused); c.attach { oldCalls.incrementAndGet() } }
        var next: WebSearchCoordinator.Session? = null
        try {
            start(c, old); assertTrue(held.entered.await(5, TimeUnit.SECONDS))
            webMain { c.detach(old) }
            val stoppedCount = oldCalls.get()
            next = webMain { c.attach { newCalls.incrementAndGet() } }
            finishHeld(held); pollOnce(c)
            start(c, checkNotNull(next))
            val newThread = webMain { ownField(checkNotNull(ownField(c, "search")), "thread") as Thread }
            terminated(newThread); pollOnce(c)
            val results = webMain { c.state().state }
            assertTrue(results is Core.State.Results)
            val staleAllowed = AtomicReference<Boolean>()
            val lateCallback = Thread { staleAllowed.set(checkNotNull(held.lateGate.get()).invoke()) }
            lateCallback.start(); terminated(lateCallback)
            assertEquals(false, staleAllowed.get())
            webMain { c.edit(old, "stale"); c.review(old); c.confirm(old); c.cancel(old); c.detach(old) }
            pollOnce(c)
            assertSame(results, webMain { c.state().state })
            assertSame(item, (results as Core.State.Results).items.single())
            assertEquals(stoppedCount, oldCalls.get()); assertTrue(newCalls.get() > 0)
            assertEquals(2, calls.get())
        } finally { finishHeld(held); webMain { next?.let { c.detach(it) }; freezePoll(c) } }
    }
    @Test fun failedMutationReconcilesOldNewAndUnknownOnlyAfterActualSearchExit() {
        for (mode in listOf("old", "new", "error")) for (delete in listOf(false, true)) {
            now.set(1000)
            val writes = AtomicInteger(); val reads = AtomicInteger()
            val revision = AtomicLong(0); val available = java.util.concurrent.atomic.AtomicBoolean(true)
            val store = object : WebSearchCredentialStore {
                override fun status(): CredentialResult<CredentialStatus> {
                    assertNotSame(Looper.getMainLooper(), Looper.myLooper())
                    if (reads.incrementAndGet() > 1 && mode == "error") return CredentialResult.Failure
                    return CredentialResult.Success(CredentialStatus(available.get(), revision.get()))
                }
                private fun fail(): CredentialResult<CredentialStatus> {
                    assertNotSame(Looper.getMainLooper(), Looper.myLooper()); writes.incrementAndGet()
                    if (mode == "new") { revision.set(1); available.set(!delete) }
                    return CredentialResult.Failure
                }
                override fun replace(value: CharArray) = fail()
                override fun delete() = fail()
                override fun readForRevision(expectedRevision: Long, use: (CharArray) -> Core.Outcome): Core.Outcome = error("Unused test port")
            }
            val held = HeldTransport(); val (c, session) = manual(store, held)
            val secret = charArrayOf('t')
            try {
                start(c, session); assertTrue(held.entered.await(5, TimeUnit.SECONDS))
                webMain { assertTrue(if (delete) c.deleteKey() else c.replaceKey(secret)) }
                assertTrue(held.cancellation.get().isCancelled)
                assertEquals(0, writes.get()); assertTrue(webMain { c.state().state is Core.State.Stopping })
                finishHeld(held); pollOnce(c); storeExited(c)
                assertEquals(1, writes.get()); assertEquals(2, reads.get())
                if (!delete) assertTrue(secret.all { it == '\u0000' })
                val status = webMain { c.settingsStatus() }
                assertEquals(Core.Code.CredentialStorageError, status.error)
                assertEquals(if (mode == "new") 1L else 0L, status.revision)
                assertEquals(mode != "error" && (mode != "new" || !delete), status.configured)
                webMain { c.edit(session, "stale"); c.review(session); c.confirm(session) }
                assertEquals(1, writes.get()); assertFalse(webMain { c.state().busy })
            } finally { finishHeld(held); webMain { c.detach(session); freezePoll(c) } }
        }
    }

}
