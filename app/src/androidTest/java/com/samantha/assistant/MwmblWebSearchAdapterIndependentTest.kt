package com.samantha.assistant

import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.samantha.core.WebSearchController as C
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.CookieHandler
import java.net.CookieManager
import java.net.SocketTimeoutException
import java.net.URL
import java.security.cert.Certificate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual transport with external controlled HTTPS only. No real network or credentials. */
@RunWith(AndroidJUnit4::class)
class MwmblWebSearchAdapterIndependentTest {
    private fun request(text: String = "тест"): C.Request {
        val policy = C { 1000L }
        val owner = checkNotNull(policy.step(C.Event.Attach(true, 0)).snapshot.owner)
        policy.step(C.Event.Edit(owner, text))
        val review = policy.step(C.Event.Review(owner)).snapshot.state as C.State.Review
        return (policy.step(C.Event.Confirm(owner, review.reviewToken)).effects.single() as C.Effect.Start).request
    }

    private class Connection(url: URL, val bytes: ByteArray = "{\"results\":[]}".toByteArray(),
        val status: Int = 200, val media: String = "application/json", val encoding: String? = null,
        val declared: Long = -1L) : HttpsURLConnection(url) {
        var connects = 0; @Volatile var disconnects = 0; var inputOpens = 0; @Volatile var inputCloses = 0
        var inputBytes = 0; var outputOpens = 0; var errorOpens = 0
        var beforeConnect: () -> Unit = {}
        var connectFailure: IOException? = null
        var readFailure: IOException? = null
        var beforeRead: () -> Unit = {}
        var closeFailure: IOException? = null
        private fun offMain() = assertNotSame(Looper.getMainLooper(), Looper.myLooper())
        override fun connect() { offMain(); connects++; beforeConnect(); connectFailure?.let { throw it } }
        override fun disconnect() { offMain(); disconnects++ }
        override fun usingProxy() = false
        override fun getCipherSuite() = "controlled"
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate> = emptyArray()
        override fun getResponseCode(): Int { offMain(); return status }
        override fun getContentType(): String { offMain(); return media }
        override fun getContentEncoding(): String? { offMain(); return encoding }
        override fun getHeaderFieldLong(name: String?, default: Long): Long {
            offMain(); return if (name == "Content-Length") declared else default
        }
        override fun getOutputStream(): ByteArrayOutputStream { outputOpens++; error("GET cannot open output") }
        override fun getErrorStream(): ByteArrayInputStream { errorOpens++; error("Error body not needed") }
        override fun getInputStream(): ByteArrayInputStream {
            offMain(); inputOpens++
            return object : ByteArrayInputStream(bytes) {
                override fun read(target: ByteArray, offset: Int, length: Int): Int {
                    offMain(); beforeRead(); readFailure?.let { throw it }
                    val count = super.read(target, offset, length)
                    if (count > 0) inputBytes += count
                    return count
                }
                override fun close() {
                    offMain(); inputCloses++; super.close(); closeFailure?.let { throw it }
                }
            }
        }
    }

    private fun code(expected: C.Code, outcome: C.Outcome) = assertEquals(expected, (outcome as C.Outcome.Failure).code)
    private fun execute(connection: Connection, cancellation: SearchCancellation = SearchCancellation(),
        now: () -> Long = { 1000L }, gate: DispatchGate = DispatchGate { true }, deadline: Long = 21000L): C.Outcome =
        MwmblWebSearchAdapter(now, { connection }, MwmblDispatchRateGate()).execute(request(), deadline, cancellation, gate)

    @Test fun exactGetEncodesOriginalQueryOnceAndClosesActualResources() {
        val value = "а &+?#%"
        val req = request("  $value  "); lateinit var connection: Connection; var factories = 0; var gates = 0
        val adapter = MwmblWebSearchAdapter({ 1000L }, { url ->
            factories++; Connection(url).also { connection = it }
        }, MwmblDispatchRateGate())
        val result = adapter.execute(req, 21000L, SearchCancellation(), DispatchGate {
            gates++; assertSame(req, it); assertEquals(0, connection.connects); true
        })
        assertSame(C.Outcome.Empty, result)
        assertEquals(1, factories); assertEquals(1, gates); assertEquals(1, connection.connects)
        assertEquals("https://api.mwmbl.org:443/api/v2/search/?q=%D0%B0%20%26%2B%3F%23%25", connection.url.toExternalForm())
        assertNull(connection.url.ref); assertEquals("GET", connection.requestMethod); assertFalse(connection.doOutput)
        assertFalse(connection.instanceFollowRedirects); assertFalse(connection.useCaches)
        assertEquals("application/json", connection.getRequestProperty("Accept"))
        assertEquals("identity", connection.getRequestProperty("Accept-Encoding"))
        assertEquals("Samantha-Android", connection.getRequestProperty("User-Agent"))
        assertEquals(5000, connection.connectTimeout); assertEquals(5000, connection.readTimeout)
        for (header in listOf("Authorization", "X-API-Key", "X-Subscription-Token", "Cookie", "Referer"))
            assertNull(connection.getRequestProperty(header))
        assertEquals(0, connection.outputOpens); assertEquals(0, connection.errorOpens)
        assertEquals(1, connection.inputCloses); assertEquals(1, connection.disconnects)
    }

    @Test fun allStatusFailuresStopBeforeBodyWithoutRedirectOrRetry() {
        val statuses = mapOf(301 to C.Code.RedirectRejected, 302 to C.Code.RedirectRejected,
            307 to C.Code.RedirectRejected, 308 to C.Code.RedirectRejected,
            400 to C.Code.RequestRejected, 401 to C.Code.RequestRejected, 403 to C.Code.RequestRejected,
            404 to C.Code.RequestRejected, 429 to C.Code.RateLimited,
            500 to C.Code.ProviderUnavailable, 503 to C.Code.ProviderUnavailable, 204 to C.Code.InvalidResponse)
        for ((status, expected) in statuses) {
            val connection = Connection(URL("https://api.mwmbl.org:443/api/v2/search/?q=test"), status = status)
            code(expected, execute(connection))
            assertEquals(1, connection.connects); assertEquals(1, connection.disconnects)
            assertEquals(0, connection.inputOpens); assertEquals(0, connection.errorOpens)
            assertEquals(0, connection.outputOpens); assertFalse(connection.instanceFollowRedirects)
        }
    }

    @Test fun utf8MediaAndIdentityAreRequiredChallengeNeverBecomesEmpty() {
        for (media in listOf("application/json", "application/json; charset=utf-8", "application/json; charset=\"UTF-8\"")) {
            val connection = Connection(URL("https://api.mwmbl.org"), media = media)
            assertSame(C.Outcome.Empty, execute(connection)); assertEquals(1, connection.inputCloses)
        }
        for ((media, encoding) in listOf("text/html" to null, "application/json; charset=windows-1251" to null,
            "application/json; extra=x" to null, "application/json" to "gzip")) {
            val connection = Connection(URL("https://api.mwmbl.org"), media = media, encoding = encoding)
            code(C.Code.InvalidResponse, execute(connection))
            assertEquals(0, connection.inputOpens); assertEquals(1, connection.disconnects)
        }
        val challenge = Connection(URL("https://api.mwmbl.org"), "<html>CAPTCHA</html>".toByteArray())
        code(C.Code.InvalidResponse, execute(challenge))
    }

    @Test fun declaredAndStreamingByteCapsAreInclusiveWithoutPartialResults() {
        for (length in listOf(1048576, 1048577)) {
            val suffix = "{\"results\":[]}".toByteArray()
            val bytes = ByteArray(length) { 0x20.toByte() }; suffix.copyInto(bytes, length - suffix.size)
            val stream = Connection(URL("https://api.mwmbl.org"), bytes)
            val result = execute(stream)
            if (length == 1048576) assertSame(C.Outcome.Empty, result) else code(C.Code.ResponseLimit, result)
            assertTrue(stream.inputBytes <= 1048577); assertEquals(1, stream.inputCloses)
        }
        val declared = Connection(URL("https://api.mwmbl.org"), declared = 1048577L)
        code(C.Code.ResponseLimit, execute(declared)); assertEquals(0, declared.inputOpens)
        assertEquals(1, declared.disconnects)
    }

    @Test fun cancelAndDeniedGatePreventConnectWithoutNewCredentialCalls() {
        val cancelled = SearchCancellation().apply { cancel() }; var factories = 0
        val adapter = MwmblWebSearchAdapter({ 1000L }, { factories++; error("Cancelled before factory") }, MwmblDispatchRateGate())
        assertSame(C.Outcome.Cancelled, adapter.execute(request(), 21000L, cancelled, DispatchGate { error("No authority check after initial cancellation") }))
        assertEquals(0, factories)
        val denied = Connection(URL("https://api.mwmbl.org"))
        assertSame(C.Outcome.Cancelled, execute(denied, gate = DispatchGate { false }))
        assertEquals(0, denied.connects); assertEquals(1, denied.disconnects); assertEquals(0, denied.inputOpens)
    }

    @Test fun ambientCookieHandlerRefusesBeforeFactoryAndRestoresGlobalHandler() {
        val previous = CookieHandler.getDefault(); var factories = 0
        try {
            CookieHandler.setDefault(CookieManager())
            val adapter = MwmblWebSearchAdapter({ 1000L }, { factories++; error("Ambient cookies") }, MwmblDispatchRateGate())
            code(C.Code.NetworkError, adapter.execute(request(), 21000L, SearchCancellation(), DispatchGate { true }))
            assertEquals(0, factories)
        } finally { CookieHandler.setDefault(previous) }
    }

    @Test fun tlsTimeoutIoAndCurrentDeadlineHaveLiteralOutcomes() {
        for ((failure, expected) in listOf(SSLException("Synthetic TLS") to C.Code.TlsError,
            SocketTimeoutException("Synthetic timeout") to C.Code.Timeout, IOException("Synthetic IO") to C.Code.NetworkError)) {
            val connection = Connection(URL("https://api.mwmbl.org")); connection.connectFailure = failure
            code(expected, execute(connection)); assertEquals(1, connection.connects); assertEquals(1, connection.disconnects)
        }
        for (now in listOf(20999L, 21000L, 21001L)) {
            val connection = Connection(URL("https://api.mwmbl.org"))
            val outcome = execute(connection, now = { now })
            if (now < 21000L) {
                assertSame(C.Outcome.Empty, outcome)
                assertTrue(connection.connectTimeout in 1..1); assertTrue(connection.readTimeout in 1..1)
            } else { code(C.Code.Timeout, outcome); assertEquals(0, connection.connects) }
        }
    }

    @Test(timeout = 10000) fun heldActualReadCancelledLateBytesCannotBecomeResults() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1); val cancellation = SearchCancellation()
        val connection = Connection(URL("https://api.mwmbl.org"), "{\"results\":[{\"title\":\"A\",\"url\":\"https://example.com/a\",\"content\":\"B\"}]}".toByteArray())
        connection.beforeRead = { entered.countDown(); assertTrue(release.await(3, TimeUnit.SECONDS)) }
        val outcome = AtomicReference<C.Outcome>(); val executor = Executors.newSingleThreadExecutor()
        try {
            val work = executor.submit { outcome.set(execute(connection, cancellation)) }
            assertTrue(entered.await(2, TimeUnit.SECONDS)); cancellation.cancel(); release.countDown()
            work.get(2, TimeUnit.SECONDS)
            assertSame(C.Outcome.Cancelled, outcome.get()); assertEquals(1, connection.connects)
            val cleanupEnd = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while (!cancellation.cleanupTerminated && System.nanoTime() < cleanupEnd) Thread.yield()
            assertTrue(cancellation.cleanupTerminated)
            assertEquals(1, connection.inputCloses); assertEquals(1, connection.disconnects)
        } finally {
            release.countDown(); executor.shutdownNow(); assertTrue(executor.awaitTermination(2, TimeUnit.SECONDS))
        }
    }

    @Test(timeout = 10000) fun heldActualConnectSharesOneGateAcrossTwoAdaptersWithoutQueue() {
        val gate = MwmblDispatchRateGate(); val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val first = Connection(URL("https://api.mwmbl.org")); val second = Connection(URL("https://api.mwmbl.org"))
        first.beforeConnect = { entered.countDown(); assertTrue(release.await(3, TimeUnit.SECONDS)) }
        val a = MwmblWebSearchAdapter({ 1000L }, { first }, gate)
        val b = MwmblWebSearchAdapter({ 1000L }, { second }, gate)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val work = executor.submit<C.Outcome> {
                a.execute(request(), 21000L, SearchCancellation(), DispatchGate { true })
            }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            code(C.Code.RateLimited, b.execute(request(), 21000L, SearchCancellation(), DispatchGate { true }))
            assertEquals(0, second.connects); assertEquals(1, second.disconnects)
            release.countDown(); assertSame(C.Outcome.Empty, work.get(2, TimeUnit.SECONDS))
            assertEquals(1, first.connects); assertEquals(1, first.inputCloses)
        } finally {
            release.countDown(); executor.shutdownNow(); assertTrue(executor.awaitTermination(2, TimeUnit.SECONDS))
        }
    }

    @Test fun actualCloseFailureRetainsUnknownCleanupSignal() {
        val cancellation = SearchCancellation(); val connection = Connection(URL("https://api.mwmbl.org"))
        connection.closeFailure = IOException("Synthetic close")
        execute(connection, cancellation)
        assertTrue(cancellation.cleanupFailed); assertEquals(1, connection.inputCloses); assertEquals(1, connection.disconnects)
        // Transport outcome alone is not the coordinator's cleanup-known receipt.
    }
}
