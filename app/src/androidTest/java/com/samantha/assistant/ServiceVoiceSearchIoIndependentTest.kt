package com.samantha.assistant

import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.samantha.core.WebSearchController as Core
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URL
import java.security.cert.Certificate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HttpsURLConnection
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual WebSearchCoordinator service IO receipts; no constructed cycle capability or network. */
@RunWith(AndroidJUnit4::class)
class ServiceVoiceSearchIoIndependentTest {
    private class Store : WebSearchCredentialStore {
        val reads = AtomicInteger()
        val supplied = AtomicReference<CharArray>()
        var beforeUse: () -> Unit = {}
        override fun status(): CredentialResult<CredentialStatus> =
            CredentialResult.Success(CredentialStatus(true, 0))
        override fun replace(value: CharArray): CredentialResult<CredentialStatus> =
            error("Unexpected credential write")
        override fun delete(): CredentialResult<CredentialStatus> = error("Unexpected credential delete")
        override fun readForRevision(expectedRevision: Long, use: (CharArray) -> Core.Outcome): Core.Outcome {
            check(Looper.myLooper() !== Looper.getMainLooper())
            check(expectedRevision == 0L)
            reads.incrementAndGet()
            val key = "synthetic-only".toCharArray()
            supplied.set(key)
            return try { beforeUse(); use(key) } finally { key.fill('\u0000') }
        }
    }
    private class Connection(url: URL) : HttpsURLConnection(url) {
        val connects = AtomicInteger()
        val disconnects = AtomicInteger()
        private val body = "{\"type\":\"search\"}".toByteArray(Charsets.UTF_8)
        private val output = ByteArrayOutputStream()
        override fun connect() {
            check(Looper.myLooper() !== Looper.getMainLooper())
            connects.incrementAndGet()
        }
        override fun disconnect() { disconnects.incrementAndGet() }
        override fun usingProxy() = false
        override fun getCipherSuite() = "synthetic"
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate> = emptyArray()
        override fun getOutputStream() = output
        override fun getResponseCode() = 200
        override fun getContentType() = "application/json"
        override fun getContentEncoding(): String? = null
        override fun getHeaderFieldLong(name: String?, default: Long): Long =
            if (name == "Content-Length") body.size.toLong() else default
        override fun getInputStream() = ByteArrayInputStream(body)
    }
    private fun ready(store: WebSearchCredentialStore, transport: SearchTransport, now: AtomicLong):
        Pair<WebSearchCoordinator, WebSearchCoordinator.Session> {
        val c = webMain { WebSearchCoordinator(store, transport, now::get) }
        val s = webMain { c.attach {} }
        webEventually { webMain { !c.state().busy } }
        return c to s
    }
    private fun start(c: WebSearchCoordinator, s: WebSearchCoordinator.Session, hook: SearchCommitHook) = webMain {
        c.edit(s, "Синтетический запрос")
        c.review(s)
        assertTrue(c.confirmService(s, hook))
    }
    private fun settled(c: WebSearchCoordinator, s: WebSearchCoordinator.Session): WebSearchServiceResult {
        webEventually { webMain { !c.state().busy } }
        return webMain { checkNotNull(c.takeServiceResult(s)) }
    }

    @Test fun actualBraveDispatchConsumesHookAfterKeyAndReturnsOnlyOwnResultOnce() {
        val now = AtomicLong(1000)
        val store = Store()
        val connections = AtomicInteger()
        val connection = AtomicReference<Connection>()
        val hookCalls = AtomicInteger()
        val request = AtomicReference<Core.Request>()
        val transport = BraveWebSearchAdapter(store, now::get) { url ->
            connections.incrementAndGet()
            Connection(url).also { connection.set(it) }
        }
        val (c, s) = ready(store, transport, now)
        try {
            start(c, s, SearchCommitHook { actual ->
                assertNotSame(Looper.getMainLooper(), Looper.myLooper())
                assertEquals(1, store.reads.get())
                assertEquals(0, connection.get().connects.get())
                request.set(actual)
                hookCalls.incrementAndGet()
                true
            })
            val result = settled(c, s)
            assertSame(s, result.session)
            assertSame(request.get(), result.request)
            assertEquals("Синтетический запрос", result.request.query.value)
            assertEquals(ServiceVoiceIoSettlement.SETTLED, result.io)
            assertEquals(1, hookCalls.get())
            assertEquals(1, connections.get())
            assertEquals(1, connection.get().connects.get())
            assertEquals(1, connection.get().disconnects.get())
            assertTrue(store.supplied.get().all { it == '\u0000' })
            assertNull(webMain { c.takeServiceResult(s) })
        } finally { webMain { c.detach(s) } }
    }

    @Test fun cancellationDuringActualCredentialReadDeniesLateCommitAndConnect() {
        val now = AtomicLong(1000)
        val store = Store()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val hookCalls = AtomicInteger()
        val factories = AtomicInteger()
        store.beforeUse = {
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS)) { "Credential fixture release missing" }
        }
        val transport = BraveWebSearchAdapter(store, now::get) { url ->
            factories.incrementAndGet(); Connection(url)
        }
        val (c, s) = ready(store, transport, now)
        try {
            start(c, s, SearchCommitHook { hookCalls.incrementAndGet(); true })
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertNull(webMain { c.takeServiceResult(s) })
            webMain { c.cancel(s) }
            release.countDown()
            val result = settled(c, s)
            assertSame(s, result.session)
            assertEquals(ServiceVoiceIoSettlement.SETTLED, result.io)
            assertSame(Core.State.Cancelled, result.state)
            assertEquals(0, hookCalls.get())
            assertEquals(0, factories.get())
            assertTrue(store.supplied.get().all { it == '\u0000' })
            assertNull(webMain { c.takeServiceResult(s) })
        } finally { release.countDown(); webMain { c.detach(s) } }
    }

    @Test fun resultWaitsForBothActualWorkerAndIndependentCloserExit() {
        val now = AtomicLong(1000)
        val entered = CountDownLatch(1)
        val workerRelease = CountDownLatch(1)
        val closeEntered = CountDownLatch(1)
        val closeRelease = CountDownLatch(1)
        val actualWorker = AtomicReference<Thread>()
        val (c, s) = ready(Store(), SearchTransport { request, _, cancellation, gate ->
            actualWorker.set(Thread.currentThread())
            check(gate.allowed(request))
            cancellation.registerClose {
                closeEntered.countDown()
                check(closeRelease.await(5, TimeUnit.SECONDS)) { "Closer fixture release missing" }
            }
            entered.countDown()
            check(workerRelease.await(5, TimeUnit.SECONDS)) { "Worker fixture release missing" }
            Core.Outcome.Empty
        }, now)
        try {
            start(c, s, SearchCommitHook { true })
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            webMain { c.cancel(s) }
            assertTrue(closeEntered.await(5, TimeUnit.SECONDS))
            assertNull(webMain { c.takeServiceResult(s) })
            workerRelease.countDown()
            webEventually { actualWorker.get().state === Thread.State.TERMINATED }
            webMain {
                assertTrue(c.state().busy)
                assertNull(c.takeServiceResult(s))
            }
            closeRelease.countDown()
            val result = settled(c, s)
            assertEquals(ServiceVoiceIoSettlement.SETTLED, result.io)
            assertSame(Core.State.Cancelled, result.state)
            assertNull(webMain { c.takeServiceResult(s) })
        } finally {
            workerRelease.countDown(); closeRelease.countDown(); webMain { c.detach(s) }
        }
    }

    @Test fun duplicateTransportRecheckCannotConsumeServiceHookTwice() {
        val now = AtomicLong(1000)
        val hookCalls = AtomicInteger()
        val captured = AtomicReference<Core.Request>()
        val (c, s) = ready(Store(), SearchTransport { request, _, _, gate ->
            assertTrue(gate.allowed(request))
            assertFalse(gate.allowed(request))
            captured.set(request)
            Core.Outcome.Empty
        }, now)
        try {
            start(c, s, SearchCommitHook { hookCalls.incrementAndGet(); true })
            val result = settled(c, s)
            assertEquals(1, hookCalls.get())
            assertSame(captured.get(), result.request)
            assertEquals(ServiceVoiceIoSettlement.SETTLED, result.io)
            assertNull(webMain { c.takeServiceResult(s) })
        } finally { webMain { c.detach(s) } }
    }

    @Test fun replacementSessionCannotTakeRetiredWorkersOwnReceipt() {
        val now = AtomicLong(1000)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val (c, old) = ready(Store(), SearchTransport { _, _, _, _ ->
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS)) { "Worker fixture release missing" }
            Core.Outcome.Empty
        }, now)
        var replacement: WebSearchCoordinator.Session? = null
        try {
            start(c, old, SearchCommitHook { true })
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val fresh = webMain { c.attach {} }.also { replacement = it }
            assertNull(webMain { c.takeServiceResult(fresh) })
            release.countDown()
            val result = settled(c, old)
            assertSame(old, result.session)
            assertNotSame(fresh, result.session)
            assertNull(webMain { c.takeServiceResult(fresh) })
            assertNull(webMain { c.takeServiceResult(old) })
        } finally {
            release.countDown()
            webMain { c.detach(old); replacement?.let { c.detach(it) } }
        }
    }

    @Test fun actualThrowingCloseRetainsUnknownReceiptAndCannotAdmitNewSearch() {
        val now = AtomicLong(1000)
        val closes = AtomicInteger()
        val originalFailure = IllegalStateException("synthetic close")
        val (c, s) = ready(Store(), SearchTransport { _, _, cancellation, _ ->
            cancellation.registerClose { closes.incrementAndGet(); throw originalFailure }
            Core.Outcome.Empty
        }, now)
        try {
            start(c, s, SearchCommitHook { true })
            val result = settled(c, s)
            assertEquals(1, closes.get())
            assertEquals(ServiceVoiceIoSettlement.UNKNOWN, result.io)
            assertSame(Core.State.RestartRequired, result.state)
            assertNull(webMain { c.takeServiceResult(s) })
            webMain {
                c.edit(s, "Второй запрос"); c.review(s)
                assertFalse(c.confirmService(s, SearchCommitHook { error("Late commit after UNKNOWN") }))
                assertSame(Core.State.RestartRequired, c.state().state)
            }
        } finally { webMain { c.detach(s) } }
    }

    @Test fun expiredCleanupRemainsUnknownWhenActualWorkerEventuallyReturns() {
        val now = AtomicLong(1000)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val (c, s) = ready(Store(), SearchTransport { _, _, _, _ ->
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS)) { "Worker fixture release missing" }
            Core.Outcome.Empty
        }, now)
        try {
            start(c, s, SearchCommitHook { true })
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            now.set(2000)
            webMain { c.cancel(s) }
            now.set(7000)
            webEventually { webMain { c.state().state === Core.State.RestartRequired } }
            assertNull(webMain { c.takeServiceResult(s) })
            release.countDown()
            val result = settled(c, s)
            assertEquals(ServiceVoiceIoSettlement.UNKNOWN, result.io)
            assertSame(Core.State.RestartRequired, result.state)
            assertNull(webMain { c.takeServiceResult(s) })
            assertSame(Core.State.RestartRequired, webMain { c.state().state })
        } finally { release.countDown(); webMain { c.detach(s) } }
    }
}
