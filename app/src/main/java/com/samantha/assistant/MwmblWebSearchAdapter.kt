package com.samantha.assistant

import android.os.SystemClock
import com.samantha.core.WebSearchController
import com.samantha.core.WebSearchController.Code
import com.samantha.core.WebSearchController.Outcome
import java.io.ByteArrayOutputStream
import java.net.CookieHandler
import java.net.SocketTimeoutException
import java.net.URL
import java.util.Locale
import java.util.concurrent.TimeoutException
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException

/** Fixed anonymous endpoint. Never reads credentials, opens result pages or retries. */
internal class MwmblWebSearchAdapter(
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val connectionFactory: (URL) -> HttpsURLConnection = { it.openConnection() as HttpsURLConnection },
    private val rateGate: MwmblDispatchRateGate = MwmblDispatchRateGate.shared,
    private val diagnosticSink: () -> DeviceDiagnosticSink? = { null },
) : SearchTransport {
    override fun execute(request: WebSearchController.Request, deadlineElapsedMs: Long,
        cancellation: SearchCancellation, gate: DispatchGate): Outcome {
        var last: Long? = null
        fun checkedNow(): Long {
            cancellation.throwIfCancelled()
            val now = clock()
            cancellation.throwIfCancelled()
            if (now < 0 || last?.let { now < it } == true || now >= deadlineElapsedMs) throw TimeoutException()
            last = now
            return now
        }
        fun remaining(): Int = minOf(5000L, deadlineElapsedMs - checkedNow()).toInt()
        try {
            remaining()
            if (CookieHandler.getDefault() != null) return Outcome.Failure(Code.NetworkError)
            val encoded = buildString {
                for (byte in request.query.value.toByteArray(Charsets.UTF_8)) {
                    val value = byte.toInt() and 255
                    if (value in 65..90 || value in 97..122 || value in 48..57 || value in listOf(45, 46, 95, 126)) append(value.toChar())
                    else { append('%'); append("0123456789ABCDEF"[value ushr 4]); append("0123456789ABCDEF"[value and 15]) }
                }
            }
            val connection = connectionFactory(URL("https://api.mwmbl.org:443/api/v2/search/?q=$encoded"))
            cancellation.registerClose { connection.disconnect() }
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.requestMethod = "GET"
            connection.doOutput = false
            connection.connectTimeout = remaining(); connection.readTimeout = remaining()
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Accept-Encoding", "identity")
            connection.setRequestProperty("User-Agent", "Samantha-Android")
            recordSearchDiagnostic(diagnosticSink) {
                DeviceDiagnosticEvent.Stage(DiagnosticArea.SEARCH, DiagnosticStage.CONNECTING,
                    DiagnosticCode.NONE, DiagnosticFlag.YES)
            }
            // Charge any held setup/authority callback to the original remaining budget.
            val dispatchStart = SystemClock.elapsedRealtime()
            val dispatchBudget = deadlineElapsedMs - checkedNow()
            when (rateGate.dispatch(SystemClock::elapsedRealtime, {
                cancellation.throwIfCancelled()
                if (!gate.allowed(request)) throw SearchCancelled()
                cancellation.throwIfCancelled()
            }) {
                cancellation.throwIfCancelled()
                val physicalNow = SystemClock.elapsedRealtime()
                if (physicalNow < dispatchStart || physicalNow - dispatchStart >= dispatchBudget) throw TimeoutException()
                connection.connect()
            }) {
                MwmblDispatchRateGate.Decision.RATE_LIMITED -> return Outcome.Failure(Code.RateLimited)
                MwmblDispatchRateGate.Decision.INVALID_CLOCK -> return Outcome.Failure(Code.Timeout)
                MwmblDispatchRateGate.Decision.DISPATCHED -> Unit
            }
            recordSearchDiagnostic(diagnosticSink) {
                DeviceDiagnosticEvent.Stage(DiagnosticArea.SEARCH, DiagnosticStage.SEARCHING,
                    DiagnosticCode.NONE, DiagnosticFlag.YES)
            }
            remaining()
            val status = connection.responseCode; remaining()
            val code = when (status) {
                200 -> null
                429 -> Code.RateLimited
                in 300..399 -> Code.RedirectRejected
                in 500..599 -> Code.ProviderUnavailable
                in 400..499 -> Code.RequestRejected
                else -> Code.InvalidResponse
            }
            if (code != null) {
                recordSearchDiagnostic(diagnosticSink) {
                    DeviceDiagnosticEvent.Stage(DiagnosticArea.SEARCH, DiagnosticStage.FAILED,
                        searchDiagnosticCode(code), DiagnosticFlag.YES)
                }
                return Outcome.Failure(code)
            }
            val media = connection.contentType?.split(';')?.map { it.trim() } ?: emptyList()
            remaining()
            val encoding = connection.contentEncoding
            remaining()
            if (media.firstOrNull()?.lowercase(Locale.ROOT) != "application/json" || media.size > 2 ||
                media.drop(1).any { !it.matches(Regex("(?i)charset\\s*=\\s*(utf-8|\"utf-8\")")) } ||
                encoding?.let { !it.equals("identity", true) } == true) return Outcome.Failure(Code.InvalidResponse)
            val length = connection.getHeaderFieldLong("Content-Length", -1); remaining()
            if (length > 1048576) return Outcome.Failure(Code.ResponseLimit)
            val input = connection.inputStream
            cancellation.registerClose { input.close() }
            remaining()
            val bytes = ByteArrayOutputStream(); val buffer = ByteArray(8192)
            while (true) {
                connection.readTimeout = remaining()
                val count = input.read(buffer, 0, minOf(buffer.size, 1048577 - bytes.size()))
                remaining()
                if (count < 0) break
                bytes.write(buffer, 0, count)
                if (bytes.size() > 1048576) return Outcome.Failure(Code.ResponseLimit)
            }
            return MwmblWebSearchResponseParser().parse(bytes.toByteArray()) { remaining() }
        } catch (_: SearchCancelled) { return Outcome.Cancelled }
        catch (_: TimeoutException) { return Outcome.Failure(Code.Timeout) }
        catch (_: SocketTimeoutException) { return Outcome.Failure(Code.Timeout) }
        catch (_: SSLException) { return Outcome.Failure(Code.TlsError) }
        catch (_: java.io.IOException) { return if (cancellation.isCancelled) Outcome.Cancelled else Outcome.Failure(Code.NetworkError) }
        catch (_: Exception) { return Outcome.Failure(Code.NetworkError) }
        finally { cancellation.closeResources() }
    }
}
