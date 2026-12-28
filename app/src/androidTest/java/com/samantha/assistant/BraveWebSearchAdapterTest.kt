package com.samantha.assistant

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.samantha.core.WebSearchController as C
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URL
import java.security.cert.Certificate
import javax.net.ssl.HttpsURLConnection
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BraveWebSearchAdapterTest {
    private fun request(revision: Long = 1): C.Request {
        val c = C { 1000 }; val owner = c.step(C.Event.Attach(true, revision)).snapshot.owner!!
        c.step(C.Event.Edit(owner, "тест")); val r = c.step(C.Event.Review(owner)).snapshot.state as C.State.Review
        return (c.step(C.Event.Confirm(owner, r.reviewToken)).effects.single() as C.Effect.Start).request
    }
    private class Store : WebSearchCredentialStore {
        var reads = 0; var supplied: CharArray? = null
        var beforeUse: () -> Unit = {}
        override fun status() = CredentialResult.Success(CredentialStatus(true, 1))
        override fun replace(value: CharArray) = status()
        override fun delete() = status()
        override fun readForRevision(expectedRevision: Long, use: (CharArray) -> C.Outcome): C.Outcome {
            reads++; val key = "synthetic-only".toCharArray(); supplied = key; beforeUse(); return use(key)
        }
    }
    private class Connection(url: URL, val body: ByteArray, val status: Int = 200, val media: String = "application/json", val encoding: String? = null, val declared: Long = -1) : HttpsURLConnection(url) {
        var connectFailure: java.io.IOException? = null
        var writeFailure: java.io.IOException? = null
        var partialWriteFailure: java.io.IOException? = null
        var readFailure: java.io.IOException? = null
        var readChunk = Int.MAX_VALUE
        var failClose = false
        var beforeRead: () -> Unit = {}
        var dispatches = 0; var disconnects = 0; var inputReads = 0; var inputCloses = 0; var outputCloses = 0
        var outputWrites = 0; var outputOpens = 0; var inputOpens = 0; var responses = 0
        var requestedWriteBytes = 0
        private fun offMain() = assertNotSame("Controlled network IO must stay off main", android.os.Looper.getMainLooper(), android.os.Looper.myLooper())
        val sent = object : ByteArrayOutputStream() {
            override fun write(b: ByteArray, off: Int, len: Int) {
                offMain(); outputWrites++; requestedWriteBytes += len; writeFailure?.let { throw it }
                partialWriteFailure?.let { failure ->
                    check(len > 1); super.write(b, off, len / 2); throw failure
                }
                super.write(b, off, len)
            }
            override fun flush() { offMain(); super.flush() }
            override fun close() { offMain(); outputCloses++; super.close(); if (failClose) throw java.io.IOException("fixture") }
        }
        override fun connect() { offMain(); dispatches++; connectFailure?.let { throw it } }
        override fun disconnect() { offMain(); disconnects++ }
        override fun usingProxy() = false
        override fun getCipherSuite() = "fixture"
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate> = emptyArray()
        override fun getOutputStream(): ByteArrayOutputStream { offMain(); outputOpens++; return sent }
        override fun getResponseCode(): Int { offMain(); responses++; return status }
        override fun getContentType(): String { offMain(); return media }
        override fun getContentEncoding(): String? { offMain(); return encoding }
        override fun getHeaderFieldLong(name: String?, default: Long): Long {
            offMain(); return if (name == "Content-Length") declared else default
        }
        override fun getInputStream(): ByteArrayInputStream {
            offMain(); inputOpens++
            return object : ByteArrayInputStream(body) {
                override fun read(b: ByteArray, off: Int, len: Int): Int { offMain(); beforeRead(); readFailure?.let { throw it }; val n = super.read(b, off, minOf(len, readChunk)); if (n > 0) inputReads += n; return n }
                override fun close() { offMain(); inputCloses++; super.close() }
            }
        }
    }
    private fun parse(text: String) = WebSearchResponseParser().parse(text.toByteArray())
    private fun error(code: C.Code, outcome: C.Outcome) = assertEquals(code, (outcome as C.Outcome.Failure).code)
    @Test fun actualAdapterDispatchesExactPostAfterKeyAndGateAndClosesOnce() {
        val store = Store(); lateinit var connection: Connection; var gates = 0
        val adapter = BraveWebSearchAdapter(store, { 1000 }) { url -> Connection(url, "{\"type\":\"search\"}".toByteArray()).also { connection = it } }
        assertSame(C.Outcome.Empty, adapter.execute(request(), 21000, SearchCancellation(), DispatchGate {
            gates++; assertEquals(1, store.reads); assertEquals(0, connection.dispatches); true
        }))
        assertEquals(1, gates); assertEquals(1, connection.dispatches); assertEquals("POST", connection.requestMethod)
        assertEquals("https://api.search.brave.com:443/res/v1/web/search", connection.url.toString())
        assertFalse(connection.instanceFollowRedirects); assertFalse(connection.useCaches)
        assertEquals("identity", connection.getRequestProperty("Accept-Encoding"))
        assertEquals("Samantha-Android", connection.getRequestProperty("User-Agent"))
        assertEquals(setOf("X-Subscription-Token", "Accept", "Content-Type", "Accept-Encoding", "User-Agent"), connection.requestProperties.keys)
        assertEquals("synthetic-only", connection.getRequestProperty("X-Subscription-Token"))
        assertEquals("application/json", connection.getRequestProperty("Accept"))
        assertEquals("application/json; charset=utf-8", connection.getRequestProperty("Content-Type"))
        assertEquals(5000, connection.connectTimeout); assertEquals(5000, connection.readTimeout)
        val body = org.json.JSONObject(connection.sent.toString("UTF-8")); assertEquals(12, body.length())
        assertEquals("тест", body.getString("q")); assertEquals(5, body.getInt("count")); assertEquals("web", body.getJSONArray("result_filter").getString(0))
        assertEquals(setOf("q", "count", "offset", "country", "search_lang", "safesearch", "spellcheck", "text_decorations", "result_filter", "extra_snippets", "enable_rich_callback", "operators"), body.keys().asSequence().toSet())
        assertEquals(0, body.getInt("offset")); assertEquals("ALL", body.getString("country")); assertEquals("ru", body.getString("search_lang"))
        assertFalse(body.getBoolean("text_decorations")); assertFalse(body.getBoolean("extra_snippets")); assertFalse(body.getBoolean("enable_rich_callback"))
        assertEquals(1, body.getJSONArray("result_filter").length())
        assertFalse(body.getBoolean("operators")); assertFalse(body.getBoolean("spellcheck")); assertEquals("strict", body.getString("safesearch"))
        assertEquals(1, connection.inputCloses); assertEquals(1, connection.outputCloses); assertEquals(1, connection.disconnects)
        assertTrue(store.supplied!!.all { it == '\u0000' })
    }
    @Test fun denialCancellationAndDeadlineNeverDispatch() {
        for (case in 0..2) {
            val store = Store(); var dispatches = 0; val cancel = SearchCancellation(); if (case == 0) cancel.cancel()
            val adapter = BraveWebSearchAdapter(store, { if (case == 1) 21000 else 1000 }) { url -> dispatches++; Connection(url, byteArrayOf()) }
            val result = adapter.execute(request(), 21000, cancel, DispatchGate { false })
            if (case == 1) error(C.Code.Timeout, result) else assertSame(C.Outcome.Cancelled, result)
            assertEquals(if (case == 2) 1 else 0, store.reads); assertEquals(if (case == 2) 1 else 0, dispatches)
        }
    }
    @Test fun httpErrorsAndDeclaredBodyLimitsAreTyped() {
        for ((status, code) in listOf(401 to C.Code.AuthenticationFailed, 403 to C.Code.AuthenticationFailed, 429 to C.Code.RateLimited, 302 to C.Code.RedirectRejected, 503 to C.Code.ProviderUnavailable, 422 to C.Code.RequestRejected)) {
            val c = Connection(URL("https://example.com"), byteArrayOf(), status)
            error(code, BraveWebSearchAdapter(Store(), { 1000 }) { c }.execute(request(), 21000, SearchCancellation(), DispatchGate { true }))
            assertEquals(0, c.inputReads); assertEquals(1, c.disconnects)
        }
        for (declared in listOf(-1L, 1048577L)) {
            val c = Connection(URL("https://example.com"), ByteArray(1048578) { 32 }, declared = declared)
            error(C.Code.ResponseLimit, BraveWebSearchAdapter(Store(), { 1000 }) { c }.execute(request(), 21000, SearchCancellation(), DispatchGate { true }))
            assertEquals(if (declared > 0) 0 else 1048577, c.inputReads)
        }
        for ((media, encoding) in listOf("text/html" to null, "application/json; charset=latin1" to null, "application/json" to "gzip")) {
            val c = Connection(URL("https://example.com"), byteArrayOf(), media = media, encoding = encoding)
            error(C.Code.InvalidResponse, BraveWebSearchAdapter(Store(), { 1000 }) { c }.execute(request(), 21000, SearchCancellation(), DispatchGate { true }))
        }
    }
    @Test fun actualTransportMediaBodyBoundsAndSplitUtf8() {
        fun execute(c: Connection): C.Outcome {
            val result = BraveWebSearchAdapter(Store(), { 1000 }) { c }.execute(request(), 21000, SearchCancellation(), DispatchGate { true })
            assertEquals(1, c.dispatches); assertEquals(1, c.disconnects)
            assertEquals(1, c.outputCloses); assertEquals(1, c.inputCloses)
            return result
        }
        val base = """{"type":"search"}"""
        // S51 JSON media types, UTF-8 default/explicit, absent/identity encoding.
        for (media in listOf("application/json", "application/json; charset=utf-8", "application/json; charset=\"UTF-8\"", "application/problem+json")) {
            for (encoding in listOf(null, "identity")) {
                val c = Connection(URL("https://example.com"), base.toByteArray(), media = media, encoding = encoding)
                assertSame(C.Outcome.Empty, execute(c)); assertEquals(base.length, c.inputReads)
            }
        }
        // Actual transport counts bytes regardless of absent or underreported Content-Length.
        for (size in listOf(1048575, 1048576, 1048577)) for (declared in listOf(-1L, 1L)) {
            val c = Connection(URL("https://example.com"), (base + " ".repeat(size - base.length)).toByteArray(), declared = declared)
            val out = execute(c)
            if (size <= 1048576) assertSame(C.Outcome.Empty, out) else error(C.Code.ResponseLimit, out)
            assertEquals(size, c.inputReads)
        }
        val prefix = """{"type":"search","web":{"results":[{"title":"""".toByteArray()
        val suffix = """","url":"https://example.com/a"}]}}""".toByteArray()
        // One byte per InputStream read forces both bytes of Cyrillic and all four emoji bytes across reads.
        val valid = Connection(URL("https://example.com"), prefix + "я😀".toByteArray() + suffix).apply { readChunk = 1 }
        val out = execute(valid) as C.Outcome.Success
        assertEquals("я😀", out.items.single().title); assertEquals(valid.body.size, valid.inputReads)
        for (bad in listOf(byteArrayOf(0xc3.toByte(), 0x28), byteArrayOf(0xf0.toByte(), 0x9f.toByte()))) {
            val c = Connection(URL("https://example.com"), prefix + bad + suffix).apply { readChunk = 1 }
            error(C.Code.InvalidResponse, execute(c)); assertEquals(c.body.size, c.inputReads)
        }
    }

    @Test fun literalItemCapsSafeUrisAndFatalAfterValidItem() {
        fun item(title: String = "Title", url: String = "https://example.com/a", description: Any? = org.json.JSONObject.NULL) = org.json.JSONObject()
            .put("title", title).put("url", url).put("description", description).toString()
        fun envelope(items: List<String>) = "{\"type\":\"search\",\"web\":{\"results\":[${items.joinToString(",")}]}}"
        for (size in listOf(300, 301)) {
            val out = parse(envelope(listOf(item(title = "a".repeat(size)))))
            if (size == 300) assertTrue(out is C.Outcome.Success) else assertSame(C.Outcome.NoSafe, out)
        }
        for (size in listOf(1000, 1001)) {
            val out = parse(envelope(listOf(item(description = "a".repeat(size)))))
            if (size == 1000) assertTrue(out is C.Outcome.Success) else assertSame(C.Outcome.NoSafe, out)
        }
        for (size in listOf(2048, 2049)) {
            val prefix = "https://example.com/"
            val out = parse(envelope(listOf(item(url = prefix + "a".repeat(size - prefix.length)))))
            if (size == 2048) assertTrue(out is C.Outcome.Success) else assertSame(C.Outcome.NoSafe, out)
        }
        for (url in listOf("http://example.com", "https://u@example.com", "https://127.0.0.1", "https://foo.local", "https://localhost", "https://foo.internal", "https://example.com/a\u0001", "https://example.com:444", "https://пример.рф"))
            assertSame(C.Outcome.NoSafe, parse(envelope(listOf(item(url = url)))))
        val punycode = parse(envelope(listOf(item(url = "https://xn--e1afmkfd.xn--p1ai/a")))) as C.Outcome.Success
        assertEquals("https://xn--e1afmkfd.xn--p1ai/a", punycode.items.single().url)
        val nullDescription = parse(envelope(listOf(item()))) as C.Outcome.Success
        assertNull(nullDescription.items.single().description)
        assertSame(C.Outcome.NoSafe, parse(envelope(listOf(item(description = "")))))
        val absent = parse(envelope(listOf("""{"title":"Title","url":"https://example.com/a"}"""))) as C.Outcome.Success
        assertNull(absent.items.single().description)
        val mixed = parse(envelope(listOf(item(), item(), item(url = "http://example.com")))) as C.Outcome.Success
        assertEquals(1, mixed.items.size); assertEquals(2, mixed.skipped)
        val six = (0..5).map { item(url = "https://example.com/$it") }
        val ordered = parse(envelope(listOf(item(url = "http://example.com"), six[0], six[0]) + six.drop(1))) as C.Outcome.Success
        assertEquals((0..4).map { "https://example.com/$it" }, ordered.items.map { it.url })
        assertEquals(2, ordered.skipped)
        error(C.Code.InvalidResponse, parse(envelope(listOf(item(), "{\"title\":1,\"title\":2}"))))
        for (size in listOf(16383, 16384, 16385)) {
            val out = parse("{\"type\":\"search\",\"${"x".repeat(size)}\":null}")
            if (size <= 16384) assertSame(C.Outcome.Empty, out) else error(C.Code.ResponseLimit, out)
        }
    }
    @Test fun independentLiteralParserLimitsAndSchemaVectors() {
        assertSame(C.Outcome.Empty, parse("{\"type\":\"search\",\"web\":null}"))
        for (text in listOf("{}", "[]", "{\"type\":1}", "{\"type\":\"search\",\"type\":\"search\"}", "{\"type\":\"search\",\"web\":[]}")) error(C.Code.InvalidResponse, parse(text))
        assertSame(C.Outcome.Empty, parse("{\"type\":\"search\",\"x\":{\"type\":1,\"type\":2}}"))
        for (size in listOf(16383, 16384, 16385)) {
            val out = parse("{\"type\":\"search\",\"x\":\"${"a".repeat(size)}\"}")
            if (size <= 16384) assertSame(C.Outcome.Empty, out) else error(C.Code.ResponseLimit, out)
        }
        // root begin/name/string/name/array begin/array end/root end = 7 tokens, plus N nulls.
        for (n in listOf(4088, 4089, 4090)) {
            val out = parse("{\"type\":\"search\",\"x\":[${List(n) { "null" }.joinToString(",")}]}")
            if (n <= 4089) assertSame(C.Outcome.Empty, out) else error(C.Code.ResponseLimit, out)
        }
        for (depth in listOf(31, 32, 33)) {
            val out = parse("{\"type\":\"search\",\"x\":" + "[".repeat(depth - 1) + "null" + "]".repeat(depth - 1) + "}")
            if (depth <= 32) assertSame(C.Outcome.Empty, out) else error(C.Code.ResponseLimit, out)
        }
        val base = "{\"type\":\"search\"}"
        for (size in listOf(1048575, 1048576, 1048577)) {
            val out = parse(base + " ".repeat(size - base.length))
            if (size <= 1048576) assertSame(C.Outcome.Empty, out) else error(C.Code.ResponseLimit, out)
        }
        error(C.Code.InvalidResponse, WebSearchResponseParser().parse(byteArrayOf(0xc3.toByte(), 0x28)))
        error(C.Code.InvalidResponse, parse("{\"type\":\"search\",\"x\":\"\\ud800\"}"))
        for (count in listOf(20, 21)) {
            val text = "{\"type\":\"search\",\"web\":{\"results\":[${List(count) { "null" }.joinToString(",")}]}}"
            if (count == 20) assertSame(C.Outcome.NoSafe, parse(text)) else error(C.Code.ResponseLimit, parse(text))
        }
        error(C.Code.InvalidResponse, parse("{\"type\":\"search\",\"web\":{\"results\":[{\"title\":1,\"title\":2}]}}"))
        val results = (0..5).map { "{\"title\":\"Item$it\",\"url\":\"https://example.com/$it\"}" }
        val success = parse("{\"type\":\"search\",\"web\":{\"results\":[${results.joinToString(",")}]}}") as C.Outcome.Success
        assertEquals(5, success.items.size); assertEquals("https://example.com/0", success.items.first().url)
    }
    private fun awaitClosed(cancellation: SearchCancellation) {
        val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(3)
        while (!cancellation.cleanupTerminated && System.nanoTime() < deadline) Thread.yield()
        assertTrue("Cleanup thread must terminate", cancellation.cleanupTerminated)
    }
    @Test fun blockedActualKeyReadThenControllerRevocationPreventsDispatch() {
        assertNotSame(android.os.Looper.getMainLooper(), android.os.Looper.myLooper())
        for (revocation in listOf("cancel", "credentials", "detach")) {
            val controller = C { 1000 }; val lock = Any()
            val owner = controller.step(C.Event.Attach(true, 1)).snapshot.owner!!
            controller.step(C.Event.Edit(owner, "request")); val review = controller.step(C.Event.Review(owner)).snapshot.state as C.State.Review
            val req = (controller.step(C.Event.Confirm(owner, review.reviewToken)).effects.single() as C.Effect.Start).request
            val entered = java.util.concurrent.CountDownLatch(1); val release = java.util.concurrent.CountDownLatch(1)
            val store = Store().apply { beforeUse = { entered.countDown(); check(release.await(3, java.util.concurrent.TimeUnit.SECONDS)) } }
            val c = Connection(URL("https://example.com"), byteArrayOf())
            var outcome: C.Outcome? = null; var gates = 0
            val worker = Thread {
                outcome = BraveWebSearchAdapter(store, { 1000 }) { c }.execute(req, 21000, SearchCancellation(), DispatchGate {
                    gates++; assertTrue(entered.count == 0L); assertEquals(1, store.reads)
                    synchronized(lock) { controller.step(C.Event.Recheck(it)).dispatchAllowed }
                })
            }
            worker.start()
            try {
                assertTrue(entered.await(3, java.util.concurrent.TimeUnit.SECONDS))
                synchronized(lock) { controller.step(when (revocation) { "credentials" -> C.Event.Credentials(true, 2); "detach" -> C.Event.Detach(owner); else -> C.Event.Cancel(owner) }) }
            } finally { release.countDown(); worker.join(3000) }
            assertFalse(worker.isAlive); assertEquals(1, gates); assertSame(C.Outcome.Cancelled, outcome)
            assertEquals(0, c.dispatches); assertEquals(1, c.disconnects)
            assertTrue(store.supplied!!.all { it == '\u0000' })
        }
    }
    @Test fun adapterIoTlsTimeoutCancellationAndCleanupFailures() {
        for (phase in listOf("connect", "write", "read")) for ((failure, code) in listOf(
            javax.net.ssl.SSLException("fixture") to C.Code.TlsError,
            java.net.SocketTimeoutException("fixture") to C.Code.Timeout,
            java.io.IOException("fixture") to C.Code.NetworkError)) {
            val c = Connection(URL("https://example.com"), "{\"type\":\"search\"}".toByteArray())
            when (phase) { "connect" -> c.connectFailure = failure; "write" -> c.writeFailure = failure; else -> c.readFailure = failure }
            val cancellation = SearchCancellation()
            error(code, BraveWebSearchAdapter(Store(), { 1000 }) { c }.execute(request(), 21000, cancellation, DispatchGate { true }))
            assertEquals(1, c.dispatches); assertEquals(1, c.disconnects)
            assertEquals(if (phase == "connect") 0 else 1, c.outputCloses)
            assertEquals(if (phase == "read") 1 else 0, c.inputCloses)
            assertFalse(cancellation.cleanupFailed)
        }
        val cancel = SearchCancellation(); val c = Connection(URL("https://example.com"), "{\"type\":\"search\"}".toByteArray())
        c.beforeRead = { cancel.cancel(); cancel.cancel() }
        assertSame(C.Outcome.Cancelled, BraveWebSearchAdapter(Store(), { 1000 }) { c }.execute(request(), 21000, cancel, DispatchGate { true }))
        awaitClosed(cancel); cancel.closeResources()
        assertEquals(1, c.disconnects); assertEquals(1, c.outputCloses); assertEquals(1, c.inputCloses)
        var late = 0; cancel.registerClose { late++ }; cancel.cancel(); cancel.closeResources(); assertEquals(1, late)
        val failed = SearchCancellation(); val bad = Connection(URL("https://example.com"), "{\"type\":\"search\"}".toByteArray()).apply { failClose = true }
        assertSame(C.Outcome.Empty, BraveWebSearchAdapter(Store(), { 1000 }) { bad }.execute(request(), 21000, failed, DispatchGate { true }))
        assertTrue(failed.cleanupFailed); assertTrue(failed.cleanupTerminated)
        assertEquals(1, bad.outputCloses); assertEquals(1, bad.inputCloses); assertEquals(1, bad.disconnects)
        val timeout = Connection(URL("https://example.com"), "{\"type\":\"search\"}".toByteArray())
        BraveWebSearchAdapter(Store(), { 20500 }) { timeout }.execute(request(), 21000, SearchCancellation(), DispatchGate { true })
        assertEquals(500, timeout.connectTimeout); assertEquals(500, timeout.readTimeout)
        for (status in listOf(500, 301, 307, 400, 404)) {
            val expected = when (status) { 500 -> C.Code.ProviderUnavailable; 301, 307 -> C.Code.RedirectRejected; else -> C.Code.RequestRejected }
            error(expected, BraveWebSearchAdapter(Store(), { 1000 }) { Connection(it, byteArrayOf(), status) }.execute(request(), 21000, SearchCancellation(), DispatchGate { true }))
        }
    }
    @Test fun actualAndroidStoreAbsentAndStaleRevisionNeverEnterAdapterKeyCallbackOrDispatch() {
        assertNotSame(android.os.Looper.getMainLooper(), android.os.Looper.myLooper())
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val suffix = java.util.UUID.randomUUID().toString()
        val alias = "samantha.websearch.test.transport.$suffix"
        val file = java.io.File(context.noBackupFilesDir, "web-transport-test-$suffix")
        val actual = AndroidWebSearchCredentialStore(context, file, alias)
        var primary: Throwable? = null
        try {
            fun denied(revision: Long, expected: C.Code?) {
                var reads = 0; var callbacks = 0; var factories = 0; var gates = 0
                val observed = object : WebSearchCredentialStore by actual {
                    override fun readForRevision(expectedRevision: Long, use: (CharArray) -> C.Outcome): C.Outcome {
                        assertNotSame(android.os.Looper.getMainLooper(), android.os.Looper.myLooper())
                        reads++
                        return actual.readForRevision(expectedRevision) { key -> callbacks++; use(key) }
                    }
                }
                val cancellation = SearchCancellation()
                val outcome = BraveWebSearchAdapter(observed, { 1000 }) {
                    factories++; Connection(it, byteArrayOf())
                }.execute(request(revision), 21000, cancellation, DispatchGate { gates++; true })
                if (expected == null) assertSame(C.Outcome.Cancelled, outcome) else error(expected, outcome)
                assertEquals(1, reads); assertEquals(0, callbacks)
                assertEquals(0, factories); assertEquals(0, gates)
                assertFalse(cancellation.cleanupFailed); assertTrue(cancellation.cleanupTerminated)
            }
            // A missing file is revision0. Matching it gives SetupRequired; stale rev1 is Cancelled.
            assertFalse(file.exists())
            denied(0, C.Code.SetupRequired); denied(1, null)
            assertFalse(file.exists())
            assertFalse(java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(alias))
            val first = actual.replace("TransportSyntheticOnly".toCharArray()) as CredentialResult.Success<CredentialStatus>
            assertEquals(1L, first.value.revision)
            val second = actual.replace("TransportSyntheticOnly".toCharArray()) as CredentialResult.Success<CredentialStatus>
            assertEquals(2L, second.value.revision)
            val durable = file.readBytes()
            denied(1, null)
            assertArrayEquals(durable, file.readBytes())
            val status = actual.status() as CredentialResult.Success<CredentialStatus>
            assertTrue(status.value.configured); assertEquals(2L, status.value.revision)
        } catch (failure: Throwable) { primary = failure; throw failure }
        finally {
            var cleanupFailure = primary
            val actions = listOf<() -> Unit>(
                { assertTrue(!file.exists() || file.delete()) },
                { val path = java.io.File(file.path + ".new"); assertTrue(!path.exists() || path.delete()) },
                { val path = java.io.File(file.path + ".bak"); assertTrue(!path.exists() || path.delete()) },
                {
                    val keys = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                    if (keys.containsAlias(alias)) keys.deleteEntry(alias)
                    assertFalse(keys.containsAlias(alias))
                },
            )
            for (action in actions) try { action() } catch (failure: Throwable) {
                if (cleanupFailure == null) cleanupFailure = failure
                else if (cleanupFailure !== failure) cleanupFailure.addSuppressed(failure)
            }
            if (primary == null) cleanupFailure?.let { throw it }
        }
    }

    @Test fun partialActualOutputWriteFailsOnceAfterNonemptyPrefixAndClosesWithoutRetry() {
        val store = Store(); var factories = 0; var gates = 0
        val controlled = java.io.IOException("Controlled partial output failure")
        val c = Connection(URL("https://example.com"), byteArrayOf()).apply { partialWriteFailure = controlled }
        val cancellation = SearchCancellation()
        error(C.Code.NetworkError, BraveWebSearchAdapter(store, { 1000 }) { factories++; c }
            .execute(request(), 21000, cancellation, DispatchGate { gates++; true }))
        assertEquals(1, store.reads); assertEquals(1, factories); assertEquals(1, gates)
        assertEquals(1, c.dispatches); assertEquals(1, c.outputOpens); assertEquals(1, c.outputWrites)
        assertTrue("Actual output contains a nonempty strict request prefix", c.sent.size() > 0)
        assertEquals(c.requestedWriteBytes / 2, c.sent.size())
        assertTrue(c.sent.size() < c.requestedWriteBytes)
        assertEquals(0, c.responses); assertEquals(0, c.inputOpens); assertEquals(0, c.inputReads)
        assertEquals(1, c.outputCloses); assertEquals(1, c.disconnects)
        assertFalse(cancellation.cleanupFailed); assertTrue(cancellation.cleanupTerminated)
        assertTrue(store.supplied!!.all { it == '\u0000' })
    }

    @Test fun concurrentRegisterAndDoubleCancelCloseEachResourceOnce() {
        val cancellation = SearchCancellation()
        val start = java.util.concurrent.CyclicBarrier(3)
        val registered = java.util.concurrent.atomic.AtomicInteger()
        val early = java.util.concurrent.atomic.AtomicInteger()
        val late = java.util.concurrent.atomic.AtomicInteger()
        val failure = java.util.concurrent.atomic.AtomicReference<Throwable>()
        cancellation.registerClose { early.incrementAndGet() }
        val tasks = listOf<() -> Unit>(
            { cancellation.registerClose { registered.incrementAndGet() } },
            { cancellation.cancel() }, { cancellation.cancel() })
        val workers = tasks.map { task -> Thread {
            try { start.await(3, java.util.concurrent.TimeUnit.SECONDS); task() }
            catch (t: Throwable) { failure.compareAndSet(null, t) }
        } }
        workers.forEach { it.start() }
        try { workers.forEach { it.join(4000) }; workers.forEach { assertFalse(it.isAlive) }; assertNull(failure.get()) }
        finally { workers.forEach { if (it.isAlive) it.interrupt() } }
        awaitClosed(cancellation)
        cancellation.registerClose { late.incrementAndGet() }
        cancellation.cancel(); cancellation.closeResources(); cancellation.closeResources()
        assertTrue(cancellation.isCancelled); assertFalse(cancellation.cleanupFailed)
        assertEquals(1, early.get()); assertEquals(1, registered.get()); assertEquals(1, late.get())
    }

    @Test fun adapterDeadlineExpiresDuringBlockedKeyReadReadAndActualParser() {
        val now = java.util.concurrent.atomic.AtomicLong(1000)
        val entered = java.util.concurrent.CountDownLatch(1); val release = java.util.concurrent.CountDownLatch(1)
        val store = Store().apply { beforeUse = { entered.countDown(); check(release.await(3, java.util.concurrent.TimeUnit.SECONDS)) } }
        var factories = 0; var gates = 0
        val result = java.util.concurrent.atomic.AtomicReference<C.Outcome>()
        val failure = java.util.concurrent.atomic.AtomicReference<Throwable>()
        val worker = Thread {
            try { result.set(BraveWebSearchAdapter(store, { now.get() }) { factories++; Connection(it, byteArrayOf()) }
                .execute(request(), 21000, SearchCancellation(), DispatchGate { gates++; true })) }
            catch (t: Throwable) { failure.set(t) }
        }
        worker.start()
        try { assertTrue(entered.await(3, java.util.concurrent.TimeUnit.SECONDS)); now.set(21000) }
        finally { release.countDown(); worker.join(4000) }
        assertFalse(worker.isAlive); assertNull(failure.get()); error(C.Code.Timeout, result.get())
        assertEquals(1, store.reads); assertEquals(0, factories); assertEquals(0, gates)
        assertTrue(store.supplied!!.all { it == '\u0000' })
        for (stage in listOf("read", "parse")) {
            now.set(1000)
            var parserClockReads = 0
            val c = Connection(URL("https://example.com"), """{"type":"search"}""".toByteArray())
            if (stage == "read") c.beforeRead = { now.set(21000) }
            val clock = {
                // Observe actual parser callback provenance rather than hardcoding adapter call counts.
                if (stage == "parse" && Thread.currentThread().stackTrace.any { it.className == "com.samantha.assistant.WebSearchResponseParser" }) {
                    parserClockReads++; now.set(21000)
                }
                now.get()
            }
            error(C.Code.Timeout, BraveWebSearchAdapter(Store(), clock) { c }
                .execute(request(), 21000, SearchCancellation(), DispatchGate { true }))
            assertEquals(if (stage == "parse") 1 else 0, parserClockReads)
            assertEquals(c.body.size, c.inputReads); assertEquals(1, c.dispatches)
            assertEquals(1, c.inputCloses); assertEquals(1, c.outputCloses); assertEquals(1, c.disconnects)
        }
    }

    @Test fun safeFirstItemNeverEscapesLaterGlobalDepthTokenOrStringFailure() {
        val safe = """{"title":"ok","url":"https://example.com/a"}"""
        val prefix = """{"type":"search","web":{"results":[$safe,{"title":1,"x":"""
        // Item is depth4, so30 nested arrays place the deepest container at34 (>32).
        val depth = prefix + "[".repeat(30) + "null" + "]".repeat(30) + "}]}}"
        // More than4096 primitive tokens alone; exact boundary vectors are tested separately.
        val tokens = prefix + "[" + List(4097) { "null" }.joinToString(",") + "]}]}}"
        val string = prefix + "\"" + "a".repeat(16385) + "\"}]}}"
        for (text in listOf(depth, tokens, string)) error(C.Code.ResponseLimit, parse(text))
    }

    @Test fun malformedJsonAndNestedUnknownTraversalHaveLiteralOracles() {
        // JSON escape grammar is checked even in ignored values and property names.
        for (text in listOf(
            """{"type":"search","x":"\"\\\/\b\f\n\r\t\u0041\uD83D\uDE00"}""",
            """{"t\u0079pe":"search","x":{"a\u0062":["\u0061"]}}""")) assertSame(C.Outcome.Empty, parse(text))
        val paired = parse("""{"type":"search","web":{"results":[{"title":"\u0041\uD83D\uDE00","url":"https://example.com"}]}}""") as C.Outcome.Success
        assertEquals("A😀", paired.items.single().title)
        for (text in listOf(
            """{"type":"search","x":"\v"}""",
            """{"type":"search","x":"\x41"}""",
            """{"type":"search","x":"\u12xz"}""",
            """{"type":"search","x":"\u１２３４"}""",
            """{"type":"search","bad\q":null}""",
            """{"type":"search","x":{"bad\u12":null}}""",
            """{"type":"search","x":[{"ignored":"\q"}]}""",
            "{\"type\":\"search\",\"x\":\"" + "\\",
            "{\"type\":\"search\",\"x\":\"\\u",
            "{\"type\":\"search\",\"x\":\"\\u123")) error(C.Code.InvalidResponse, parse(text))
        for (suffix in listOf("\"\\q\"", "01", "1.", "+1", "NaN", "[", "{", "\"unterminated"))
            error(C.Code.InvalidResponse, parse("{\"type\":\"search\",\"x\":$suffix}"))
        for (text in listOf(
            "{\"type\":\"search\",\"web\":{\"results\":null}}",
            "{\"type\":\"search\",\"web\":{}}")) assertSame(C.Outcome.Empty, parse(text))
        for (text in listOf(
            "{\"type\":\"search\",\"web\":{},\"web\":{}}",
            "{\"type\":\"search\",\"web\":{\"results\":[],\"results\":[]}}",
            "{\"type\":\"search\",\"web\":{\"results\":{}}}",
            "{\"type\":\"search\",\"web\":{\"results\":[{\"title\":{},\"description\":1,\"description\":2}]}}")) error(C.Code.InvalidResponse, parse(text))
        val safe = "{\"title\":\"ok\",\"url\":\"https://example.com\"}"
        error(C.Code.InvalidResponse, parse("{\"type\":\"search\",\"web\":{\"results\":[$safe,{\"url\":1,\"url\":2}]}}"))
        // Root+web+results+invalid item = depth4; unknown adds29 arrays -> depth33.
        val nested = "[".repeat(29) + "null" + "]".repeat(29)
        error(C.Code.ResponseLimit, parse("{\"type\":\"search\",\"web\":{\"results\":[{\"title\":1,\"x\":$nested}]}}"))
        val giant = "a".repeat(16385)
        error(C.Code.ResponseLimit, parse("{\"type\":\"search\",\"web\":{\"results\":[{\"title\":1,\"x\":\"$giant\"}]}}"))
        assertSame(C.Outcome.NoSafe, parse("{\"type\":\"search\",\"web\":{\"results\":[{\"title\":1,\"x\":{\"url\":1,\"url\":2}}]}}"))
    }

}
