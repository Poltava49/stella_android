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

}
