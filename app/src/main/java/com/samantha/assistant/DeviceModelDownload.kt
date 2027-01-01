package com.samantha.assistant

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.Authenticator
import java.net.CookieHandler
import java.util.concurrent.CountDownLatch
import java.net.URI
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal interface DeviceModelDownload : Closeable {
    /** The callback also checks current admission before/after each blocking boundary. */
    fun open(onBytes: (Long) -> Unit): InputStream
}

internal enum class DeviceModelNetwork { OFFLINE, UNMETERED, METERED }

/** No lazy logger/native construction and no platform reads when recording is off. */
internal fun activeDownloadDiagnostics(application: Application): DeviceDiagnosticSink? = try {
    (application as? SamanthaApplication)?.activeDeviceDiagnosticSink()
} catch (_: Throwable) { null }

internal fun deviceModelNetwork(context: Context): DeviceModelNetwork {
    val manager = context.getSystemService(ConnectivityManager::class.java) ?: return DeviceModelNetwork.OFFLINE
    val network = manager.activeNetwork ?: return DeviceModelNetwork.OFFLINE
    val facts = manager.getNetworkCapabilities(network) ?: return DeviceModelNetwork.OFFLINE
    if (!facts.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
        !facts.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return DeviceModelNetwork.OFFLINE
    return if (manager.isActiveNetworkMetered) DeviceModelNetwork.METERED else DeviceModelNetwork.UNMETERED
}

/** No network effect at construction. The job owns this object before open(). */
internal class HttpsDeviceModelDownload(
    private val connectionFactory: (URL) -> HttpsURLConnection = { it.openConnection() as HttpsURLConnection },
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val expectedBytes: Long = LocalModelStore.PRODUCTION.size,
    private val diagnosticSink: DeviceDiagnosticSink? = null,
) : DeviceModelDownload {
    private val lock = Any()
    private var closed = false
    private var opened = false
    private val connections = mutableListOf<HttpsURLConnection>()
    private var input: InputStream? = null
    private var lastClock: Long? = null
    private val openSettled = CountDownLatch(1)
    private var lateCleanupFailure: Throwable? = null

    private fun checkOpen() = synchronized(lock) { if (closed) throw IOException("Download closed") }
    private fun boundary(onBytes: (Long) -> Unit, count: Long) {
        checkOpen()
        val now = clock()
        synchronized(lock) {
            if (now < 0 || lastClock?.let { now < it } == true) throw IOException("Download clock")
            lastClock = now
        }
        onBytes(count)
        checkOpen()
    }
    override fun open(onBytes: (Long) -> Unit): InputStream {
        synchronized(lock) {
            if (opened || closed) throw IOException("Download closed")
            opened = true
        }
        try { return openBody(onBytes) } finally { openSettled.countDown() }
    }
    private fun lateClose(action: () -> Unit) {
        try { action() } catch (failure: Throwable) {
            synchronized(lock) { if (lateCleanupFailure == null) lateCleanupFailure = failure }
            throw failure
        }
    }
    private fun openBody(onBytes: (Long) -> Unit): InputStream {
        var target = URI(MODEL_URL)
        var headerBytes = 0L
        for (hop in 0..3) {
            validateTarget(target)
            boundary(onBytes, 0)
            if (CookieHandler.getDefault() != null || Authenticator.getDefault() != null) throw IOException("Download credentials")
            val connection = connectionFactory(target.toURL())
            val retained = synchronized(lock) {
                if (closed) false else { connections.add(connection); true }
            }
            if (!retained) { lateClose { connection.disconnect() }; throw IOException("Download closed") }
            connection.requestMethod = "GET"
            connection.allowUserInteraction = false
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.useCaches = false
            connection.setRequestProperty("Accept-Encoding", "identity")
            // No credentials, cookie store, Range or retry is installed by this transport.
            boundary(onBytes, 0)
            connection.connect()
            boundary(onBytes, 0)
            val code = connection.responseCode
            // Closed numeric facts only; signed destination/headers never enter diagnostics.
            try {
                diagnosticSink?.record(DeviceDiagnosticEvent.Download(DiagnosticStage.CONNECTING,
                    0, expectedBytes, code.takeIf { it in 100..599 },
                    if (code == 200 || code in REDIRECTS) DiagnosticFailure.NONE else DiagnosticFailure.HTTP))
            } catch (_: Throwable) { /* Observational failure cannot change this request. */ }
            boundary(onBytes, 0)
            for ((key, values) in connection.headerFields) {
                if (key != null) headerBytes += key.toByteArray(Charsets.UTF_8).size + 2L
                for (value in values.orEmpty()) headerBytes += value.toByteArray(Charsets.UTF_8).size + 2L
                if (headerBytes > 65_536) throw IOException("Download headers")
            }
            if (code in REDIRECTS) {
                if (hop == 3) throw IOException("Download redirects")
                val location = connection.getHeaderField("Location") ?: throw IOException("Download redirect")
                if (location.length > 8192) throw IOException("Download redirect")
                target = target.resolve(location)
                validateTarget(target)
                connection.disconnect()
                continue
            }
            if (code != 200) throw IOException("Download response")
            val encoding = connection.getHeaderField("Content-Encoding")
            if (encoding != null && !encoding.trim().equals("identity", ignoreCase = true)) throw IOException("Download encoding")
            val length = connection.getHeaderField("Content-Length")
            if (length != null && (length.toLongOrNull() != expectedBytes)) throw IOException("Download size")
            boundary(onBytes, 0)
            val body = connection.inputStream
            val accepted = synchronized(lock) { if (closed) false else { input = body; true } }
            if (!accepted) { lateClose { body.close() }; throw IOException("Download closed") }
            boundary(onBytes, 0)
            return object : InputStream() {
                private var count = 0L
                override fun read(): Int {
                    val single = ByteArray(1)
                    return if (read(single, 0, 1) < 0) -1 else single[0].toInt() and 255
                }
                override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                    if (offset < 0 || length < 0 || offset > bytes.size - length) throw IndexOutOfBoundsException()
                    if (length == 0) return 0
                    boundary(onBytes, count)
                    val limit = minOf(length.toLong(), 65_536L, expectedBytes - count + 1).toInt()
                    if (limit <= 0) throw IOException("Download size")
                    val read = body.read(bytes, offset, limit)
                    checkOpen()
                    if (read > 0) {
                        count += read
                        if (count > expectedBytes) throw IOException("Download size")
                    }
                    boundary(onBytes, count)
                    return read
                }
                override fun close() = this@HttpsDeviceModelDownload.close()
            }
        }
        throw IOException("Download redirects")
    }
    override fun close() {
        val owned = synchronized(lock) {
            if (closed) return
            closed = true
            Triple(input, connections.toList(), opened)
        }
        var primary: Throwable? = null
        try { owned.first?.close() } catch (failure: Throwable) { primary = failure }
        for (connection in owned.second) {
            try { connection.disconnect() } catch (failure: Throwable) {
                val original = primary
                if (original == null) primary = failure else if (original !== failure) original.addSuppressed(failure)
            }
        }
        if (owned.third) {
            try { openSettled.await() } catch (failure: Throwable) {
                val original = primary
                if (original == null) primary = failure else if (original !== failure) original.addSuppressed(failure)
            }
        }
        synchronized(lock) { lateCleanupFailure }?.let { failure ->
            val original = primary
            if (original == null) primary = failure else if (original !== failure) original.addSuppressed(failure)
        }
        primary?.let { throw it }
    }
    private fun validateTarget(uri: URI) {
        if (uri.scheme != "https" || uri.host !in HOSTS || uri.port !in setOf(-1, 443) ||
            uri.rawUserInfo != null || uri.rawFragment != null) throw IOException("Download destination")
    }
    companion object {
        const val MODEL_URL = "https://huggingface.co/ggml-org/Qwen3-1.7B-GGUF/resolve/daeb8e2d528a760970442092f6bf1e55c3b659eb/Qwen3-1.7B-Q4_K_M.gguf"
        private val HOSTS = setOf("huggingface.co", "us.aws.cdn.hf.co")
        private val REDIRECTS = setOf(301, 302, 303, 307, 308)
    }
}
