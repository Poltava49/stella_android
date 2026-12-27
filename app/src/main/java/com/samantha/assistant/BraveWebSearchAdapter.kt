package com.samantha.assistant

import android.os.SystemClock
import com.samantha.core.WebSearchController
import com.samantha.core.WebSearchController.Code
import com.samantha.core.WebSearchController.Outcome
import java.io.ByteArrayOutputStream
import java.net.CookieHandler
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.TimeoutException
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException
import org.json.JSONArray
import org.json.JSONObject

internal class BraveWebSearchAdapter(
    private val store: WebSearchCredentialStore,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
    private val connectionFactory: (URL) -> HttpsURLConnection = { it.openConnection() as HttpsURLConnection },
) : SearchTransport {
    override fun execute(request: WebSearchController.Request, deadlineElapsedMs: Long,
        cancellation: SearchCancellation, gate: DispatchGate): Outcome {
        var last: Long? = null
        fun remaining(): Int {
            cancellation.throwIfCancelled()
            val now = clock()
            if (now < 0 || last?.let { now < it } == true || now >= deadlineElapsedMs) throw TimeoutException()
            last = now
            return minOf(5000L, deadlineElapsedMs - now).toInt()
        }
        try {
            remaining()
            return store.readForRevision(request.credentialRevision) { key ->
                try {
                    remaining()
                    if (key.isEmpty() || key.size > 512 || key.any { it.code !in 0x21..0x7e }) return@readForRevision Outcome.Failure(Code.CredentialStorageError)
                    // An ambient global cookie handler could add unapproved request cookies.
                    if (CookieHandler.getDefault() != null) return@readForRevision Outcome.Failure(Code.NetworkError)
                    val body = JSONObject().put("q", request.query.value).put("count", 5).put("offset", 0)
                        .put("country", "ALL").put("search_lang", "ru").put("safesearch", "strict")
                        .put("spellcheck", false).put("text_decorations", false).put("result_filter", JSONArray(listOf("web")))
                        .put("extra_snippets", false).put("enable_rich_callback", false).put("operators", false)
                        .toString().toByteArray(Charsets.UTF_8)
                    val url = URL("https://api.search.brave.com:443/res/v1/web/search")
                    val connection = connectionFactory(url)
                    cancellation.registerClose { connection.disconnect() }
                    connection.instanceFollowRedirects = false; connection.useCaches = false
                    connection.requestMethod = "POST"; connection.doOutput = true
                    connection.connectTimeout = remaining(); connection.readTimeout = remaining()
                    connection.setFixedLengthStreamingMode(body.size)
                    connection.setRequestProperty("X-Subscription-Token", String(key))
                    connection.setRequestProperty("Accept", "application/json")
                    connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    connection.setRequestProperty("Accept-Encoding", "identity")
                    connection.setRequestProperty("User-Agent", "Samantha-Android")
                    remaining()
                    if (!gate.allowed(request)) return@readForRevision Outcome.Cancelled
                    // This is the first dispatch; gate is checked after actual key read with no queued hop.
                    cancellation.throwIfCancelled()
                    connection.connect()
                    remaining()
                    val output = connection.outputStream; cancellation.registerClose { output.close() }
                    output.write(body); output.flush(); remaining()
                    val status = connection.responseCode; remaining()
                    val code = when (status) {
                        200 -> null
                        401, 403 -> Code.AuthenticationFailed
                        429 -> Code.RateLimited
                        in 300..399 -> Code.RedirectRejected
                        in 500..599 -> Code.ProviderUnavailable
                        in 400..499 -> Code.RequestRejected
                        else -> Code.InvalidResponse
                    }
                    if (code != null) return@readForRevision Outcome.Failure(code)
                    val media = connection.contentType?.split(';')?.map { it.trim() } ?: emptyList()
                    if (media.firstOrNull()?.lowercase()?.matches(Regex("application/(json|[a-z0-9!#$&^_.+-]+\\+json)")) != true ||
                        media.drop(1).any { !it.matches(Regex("(?i)charset\\s*=\\s*(utf-8|\"utf-8\")")) } || media.size > 2 ||
                        connection.contentEncoding?.let { !it.equals("identity", true) } == true) return@readForRevision Outcome.Failure(Code.InvalidResponse)
                    val length = connection.getHeaderFieldLong("Content-Length", -1)
                    if (length > 1048576) return@readForRevision Outcome.Failure(Code.ResponseLimit)
                    val input = connection.inputStream; cancellation.registerClose { input.close() }
                    val bytes = ByteArrayOutputStream(); val buffer = ByteArray(8192)
                    while (true) {
                        connection.readTimeout = remaining()
                        val count = input.read(buffer, 0, minOf(buffer.size, 1048577 - bytes.size()))
                        remaining(); if (count < 0) break
                        bytes.write(buffer, 0, count)
                        if (bytes.size() > 1048576) return@readForRevision Outcome.Failure(Code.ResponseLimit)
                    }
                    WebSearchResponseParser().parse(bytes.toByteArray()) { remaining() }
                } finally { key.fill('\u0000') }
            }
        } catch (_: SearchCancelled) { return Outcome.Cancelled }
        catch (_: TimeoutException) { return Outcome.Failure(Code.Timeout) }
        catch (_: SocketTimeoutException) { return Outcome.Failure(Code.Timeout) }
        catch (_: SSLException) { return Outcome.Failure(Code.TlsError) }
        catch (_: java.io.IOException) { return if (cancellation.isCancelled) Outcome.Cancelled else Outcome.Failure(Code.NetworkError) }
        catch (_: Exception) { return Outcome.Failure(Code.NetworkError) }
        finally { cancellation.closeResources() }
    }
}
