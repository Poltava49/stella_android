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
    private fun request(): C.Request {
        val c = C { 1000 }; val owner = c.step(C.Event.Attach(true, 1)).snapshot.owner!!
        c.step(C.Event.Edit(owner, "тест")); val r = c.step(C.Event.Review(owner)).snapshot.state as C.State.Review
        return (c.step(C.Event.Confirm(owner, r.reviewToken)).effects.single() as C.Effect.Start).request
    }
    private class Store : WebSearchCredentialStore {
        var reads = 0; var supplied: CharArray? = null
        override fun status() = CredentialResult.Success(CredentialStatus(true, 1))
        override fun replace(value: CharArray) = status()
        override fun delete() = status()
        override fun readForRevision(expectedRevision: Long, use: (CharArray) -> C.Outcome): C.Outcome {
            reads++; val key = "synthetic-only".toCharArray(); supplied = key; return use(key)
        }
    }
    private class Connection(url: URL, val body: ByteArray, val status: Int = 200, val media: String = "application/json", val encoding: String? = null, val declared: Long = -1) : HttpsURLConnection(url) {
        var dispatches = 0; var disconnects = 0; var inputReads = 0; var inputCloses = 0; var outputCloses = 0
        val sent = object : ByteArrayOutputStream() { override fun close() { outputCloses++; super.close() } }
        override fun connect() { dispatches++ }
        override fun disconnect() { disconnects++ }
        override fun usingProxy() = false
        override fun getCipherSuite() = "fixture"
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate> = emptyArray()
        override fun getOutputStream() = sent
        override fun getResponseCode() = status
        override fun getContentType() = media
        override fun getContentEncoding() = encoding
        override fun getHeaderFieldLong(name: String?, default: Long) = if (name == "Content-Length") declared else default
        override fun getInputStream() = object : ByteArrayInputStream(body) {
            override fun read(b: ByteArray, off: Int, len: Int): Int { val n = super.read(b, off, len); if (n > 0) inputReads += n; return n }
            override fun close() { inputCloses++; super.close() }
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
        val body = org.json.JSONObject(connection.sent.toString("UTF-8")); assertEquals(12, body.length())
        assertEquals("тест", body.getString("q")); assertEquals(5, body.getInt("count")); assertEquals("web", body.getJSONArray("result_filter").getString(0))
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
        for (url in listOf("http://example.com", "https://u@example.com", "https://127.0.0.1", "https://foo.local", "https://example.com:444", "https://пример.рф"))
            assertSame(C.Outcome.NoSafe, parse(envelope(listOf(item(url = url)))))
        val mixed = parse(envelope(listOf(item(), item(), item(url = "http://example.com")))) as C.Outcome.Success
        assertEquals(1, mixed.items.size); assertEquals(2, mixed.skipped)
        error(C.Code.InvalidResponse, parse(envelope(listOf(item(), "{\"title\":1,\"title\":2}"))))
        for (size in listOf(16384, 16385)) {
            val out = parse("{\"type\":\"search\",\"${"x".repeat(size)}\":null}")
            if (size == 16384) assertSame(C.Outcome.Empty, out) else error(C.Code.ResponseLimit, out)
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
}
