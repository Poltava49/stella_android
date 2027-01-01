package com.samantha.assistant

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.security.cert.Certificate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HttpsURLConnection
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Controlled HTTPS objects only. Never opens a socket or writes a model. */
@RunWith(AndroidJUnit4::class)
class DeviceModelHttpsIndependentTest {
    private class Connection(url: URL, val code: Int = 200,
        val headers: Map<String, List<String>> = emptyMap(),
        val body: InputStream = ByteArrayInputStream(byteArrayOf(7, 8, 9))) : HttpsURLConnection(url) {
        var responses = 0
        var inputOpens = 0
        var disconnects = 0
        var beforeResponse: () -> Unit = {}
        override fun connect() { }
        override fun disconnect() { disconnects++ }
        override fun usingProxy() = false
        override fun getCipherSuite() = "controlled-no-TLS-execution"
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate> = emptyArray()
        override fun getResponseCode(): Int { responses++; beforeResponse(); return code }
        override fun getHeaderFields(): Map<String, List<String>> = headers
        override fun getHeaderField(name: String?): String? = headers.entries.firstOrNull { it.key.equals(name, true) }?.value?.firstOrNull()
        override fun getInputStream(): InputStream { inputOpens++; return body }
    }
    private fun refused(action: () -> Unit) {
        try { action(); fail("Expected a bounded HTTPS refusal") } catch (_: IOException) { }
    }
    private fun transport(rows: List<Connection>, clock: () -> Long = { 10L }): Pair<HttpsDeviceModelDownload, MutableList<URL>> {
        val calls = mutableListOf<URL>()
        return HttpsDeviceModelDownload(connectionFactory = { url ->
            calls.add(url)
            check(calls.size <= rows.size) { "Unexpected extra exchange" }
            rows[calls.lastIndex]
        }, clock = clock) to calls
    }

    /** Close owns a different stack; never call a waiting close reentrantly from open. */
    private class ControlledCloser(private val download: HttpsDeviceModelDownload) {
        private val started = CountDownLatch(1)
        private val failure = AtomicReference<Throwable?>()
        private val thread = Thread({
            started.countDown()
            try { download.close() } catch (error: Throwable) { failure.set(error) }
        }, "controlled-download-closer").apply { isDaemon = true }
        fun startAndAwaitOpenSettlementWait() {
            thread.start()
            assertTrue("Controlled closer did not start", started.await(2, TimeUnit.SECONDS))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while (thread.isAlive && thread.state != Thread.State.WAITING && System.nanoTime() < deadline) Thread.yield()
            // Its only wait is the real transport's openSettled latch. This establishes
            // close linearization while the independent open stack is still held here.
            assertEquals("Closer must be awaiting the held open", Thread.State.WAITING, thread.state)
        }
        fun finish() {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            thread.join(1000)
            if (thread.isAlive) {
                thread.interrupt() // Only this test's own synthetic closer, never a foreign worker.
                val left = TimeUnit.NANOSECONDS.toMillis(maxOf(0L, deadline - System.nanoTime()))
                if (left > 0) thread.join(left)
            }
            assertFalse("Controlled closer leaked beyond its two-second cleanup", thread.isAlive)
            assertNull("Controlled closer failed", failure.get())
        }
    }

    @Test fun exactDefaultRequestAndMissingOrPinnedLengthUseOneBodyWithoutCredentials() {
        for (declared in listOf<String?>(null, "1282439264")) {
            val closes = AtomicInteger()
            val body = object : ByteArrayInputStream(byteArrayOf(7, 8, 9)) {
                override fun close() { closes.incrementAndGet(); super.close() }
            }
            val connection = Connection(URL(URL_TEXT), headers = if (declared == null) emptyMap() else mapOf("Content-Length" to listOf(declared)), body = body)
            val originalVerifier = connection.hostnameVerifier
            val originalTls = connection.sslSocketFactory
            val (download, calls) = transport(listOf(connection))
            assertTrue(calls.isEmpty())
            try {
                val counts = mutableListOf<Long>()
                val stream = download.open { counts.add(it) }
                assertEquals(listOf(URL_TEXT), calls.map { it.toExternalForm() })
                assertArrayEquals(byteArrayOf(7, 8, 9), stream.readBytes())
                assertEquals(3L, counts.last())
                assertTrue(counts.all { it in 0L..1282439264L })
                assertEquals(1, connection.inputOpens)
                assertFalse(connection.instanceFollowRedirects)
                assertEquals(15_000, connection.connectTimeout)
                assertEquals(15_000, connection.readTimeout)
                assertEquals("GET", connection.requestMethod)
                assertEquals("identity", connection.getRequestProperty("Accept-Encoding"))
                for (name in listOf("Range", "Authorization", "Cookie")) assertNull(connection.getRequestProperty(name))
                assertSame(originalVerifier, connection.hostnameVerifier)
                assertSame(originalTls, connection.sslSocketFactory)
            } finally { download.close(); download.close() }
            assertEquals(1, closes.get())
            assertEquals(1, connection.disconnects)
        }
        assertEquals(1282439264L, LocalModelStore.PRODUCTION.size)
        assertEquals("d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5", LocalModelStore.PRODUCTION.sha256)
    }

    @Test fun allowedRedirectsAreManualRelativeAndBoundedToFourExchanges() {
        for (status in listOf(301, 302, 303, 307, 308)) {
            val first = Connection(URL(URL_TEXT), status, mapOf("Location" to listOf("/relative?proof=controlled")))
            val second = Connection(URL("https://huggingface.co/relative"), body = ByteArrayInputStream(byteArrayOf(1)))
            val (download, calls) = transport(listOf(first, second))
            try {
                assertEquals(1, download.open { }.read())
                assertEquals("https://huggingface.co/relative?proof=controlled", calls.last().toExternalForm())
                assertEquals(0, first.inputOpens)
                assertEquals(2, calls.size)
            } finally { download.close() }
        }
        val rows = (0..3).map { index -> Connection(URL(URL_TEXT), if (index < 3) 302 else 200,
            if (index < 3) mapOf("Location" to listOf("https://us.aws.cdn.hf.co/controlled-$index?signature=never-log")) else emptyMap()) }
        val (valid, calls) = transport(rows)
        try { valid.open { }; assertEquals(4, calls.size); assertEquals(1, rows.sumOf { it.inputOpens }) } finally { valid.close() }
        val overflow = (0..3).map { Connection(URL(URL_TEXT), 302, mapOf("Location" to listOf("/next"))) }
        val (invalid, refusedCalls) = transport(overflow)
        try { refused { invalid.open { } }; assertEquals(4, refusedCalls.size); assertEquals(0, overflow.sumOf { it.inputOpens }) } finally { invalid.close() }
    }

    @Test fun foreignDestinationsStatusEncodingAndKnownWrongLengthRefuseBeforeBody() {
        val locations = listOf("http://huggingface.co/model", "https://evil.example/model", "https://huggingface.co.evil.example/model", "https://u@huggingface.co/model", "https://huggingface.co:444/model", "https://huggingface.co/model#fragment")
        val rows = locations.map { Connection(URL(URL_TEXT), 302, mapOf("Location" to listOf(it))) } +
            listOf(Connection(URL(URL_TEXT), 404), Connection(URL(URL_TEXT), 206),
                Connection(URL(URL_TEXT), headers = mapOf("Content-Encoding" to listOf("gzip"))),
                Connection(URL(URL_TEXT), headers = mapOf("Content-Length" to listOf("3"))))
        for (row in rows) {
            val (download, calls) = transport(listOf(row))
            try { refused { download.open { } }; assertEquals(1, calls.size); assertEquals(0, row.inputOpens) } finally { download.close() }
        }
    }

    @Test fun headerAndLocationLimitsHaveExactFiniteBoundaries() {
        for (bytes in listOf(65_536, 65_537)) {
            // Transport counts "X: " plus the value and CRLF: value length + 5.
            val row = Connection(URL(URL_TEXT), headers = mapOf("X" to listOf("a".repeat(bytes - 5))))
            val (download, _) = transport(listOf(row))
            try { if (bytes == 65_536) download.open { } else refused { download.open { } } } finally { download.close() }
            assertEquals(if (bytes == 65_536) 1 else 0, row.inputOpens)
        }
        for (length in listOf(8192, 8193)) {
            val prefix = "https://huggingface.co/model?signature="
            val row = Connection(URL(URL_TEXT), 302, mapOf("Location" to listOf(prefix + "a".repeat(length - prefix.length))))
            val final = Connection(URL(URL_TEXT))
            val (download, calls) = transport(listOf(row, final))
            try { if (length == 8192) { download.open { }; assertEquals(2, calls.size) } else { refused { download.open { } }; assertEquals(1, calls.size) } } finally { download.close() }
        }
        for (total in listOf(65_536, 65_537)) {
            // The first response contributes32768 incl Location17; second contributes the rest.
            val redirect = Connection(URL(URL_TEXT), 302, mapOf("Location" to listOf("/next"), "X" to listOf("a".repeat(32_768 - 17 - 5))))
            val final = Connection(URL(URL_TEXT), headers = mapOf("X" to listOf("b".repeat(total - 32_768 - 5))))
            val (download, calls) = transport(listOf(redirect, final))
            try {
                if (total == 65_536) download.open { } else refused { download.open { } }
                assertEquals(2, calls.size)
                assertEquals(if (total == 65_536) 1 else 0, final.inputOpens)
            } finally { download.close() }
        }
    }

    @Test fun closeBeforeOpenAndLateConnectionCannotDispatchOrRead() {
        var creates = 0
        val before = HttpsDeviceModelDownload(connectionFactory = { creates++; error("Closed download must not acquire HTTPS") })
        before.close(); refused { before.open { } }; assertEquals(0, creates)
        val row = Connection(URL(URL_TEXT))
        lateinit var closer: ControlledCloser
        val late = HttpsDeviceModelDownload(connectionFactory = { closer.startAndAwaitOpenSettlementWait(); row })
        closer = ControlledCloser(late)
        try { refused { late.open { } } } finally { closer.finish() }
        assertEquals(0, row.responses)
        assertEquals(0, row.inputOpens)
        assertEquals(1, row.disconnects)
        late.close()
        assertEquals(1, row.disconnects)
    }

    @Test fun cancellationAfterHeldReadRejectsLateBytesAndPreventsNextHop() {
        lateinit var download: HttpsDeviceModelDownload
        val closes = AtomicInteger()
        val body = object : InputStream() {
            override fun read(): Int = error("Bulk read required")
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int { bytes[offset] = 9; download.close(); return 1 }
            override fun close() { closes.incrementAndGet() }
        }
        val row = Connection(URL(URL_TEXT), body = body)
        download = transport(listOf(row)).first
        val accepted = mutableListOf<Long>()
        val stream = download.open { accepted.add(it) }
        refused { stream.read(ByteArray(2)) }
        assertTrue(accepted.all { it == 0L })
        assertEquals(1, closes.get())
        val redirect = Connection(URL(URL_TEXT), 302, mapOf("Location" to listOf("/next")))
        val (next, calls) = transport(listOf(redirect))
        val closer = ControlledCloser(next)
        redirect.beforeResponse = { closer.startAndAwaitOpenSettlementWait() }
        try { refused { next.open { } } } finally { closer.finish() }
        assertEquals(1, calls.size)
        assertEquals(0, redirect.inputOpens)
    }

    @Test fun productionSizePlusOneIsBoundedWithoutAllocatingOrSavingWholeBody() {
        var remaining = 1282439265L
        var largestRead = 0
        var reads = 0
        val body = object : InputStream() {
            override fun read(): Int = error("Bulk bounded path required")
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                largestRead = maxOf(largestRead, length); reads++
                if (remaining == 0L) return -1
                val count = minOf(length.toLong(), remaining).toInt()
                bytes.fill(0, offset, offset + count)
                remaining -= count
                return count
            }
        }
        val (download, _) = transport(listOf(Connection(URL(URL_TEXT), body = body)))
        try {
            val stream = download.open { count -> assertTrue(count in 0L..1282439264L) }
            val buffer = ByteArray(65_536)
            refused { while (stream.read(buffer) >= 0) { assertTrue(reads <= 19_569) } }
            assertEquals(0L, remaining)
            assertTrue(largestRead <= 65_536)
            assertTrue(reads <= 19_569)
        } finally { download.close() }
    }

    private companion object {
        const val URL_TEXT = "https://huggingface.co/ggml-org/Qwen3-1.7B-GGUF/resolve/daeb8e2d528a760970442092f6bf1e55c3b659eb/Qwen3-1.7B-Q4_K_M.gguf"
    }
}
