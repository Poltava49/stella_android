package com.samantha.core

/** The terminal result remains owned by the UI; snapshots never retain its text. */
enum class DictationPhase { CONNECTING, CAPTURING, WAITING_FOR_RELEASE, DECODING, COMPLETED, CANCELLED, FAILED }

enum class DictationError {
    ROUTE_TIMEOUT, INVALID_PCM, EMPTY_AUDIO, NO_SPEECH, TRANSCRIPT_LIMIT, DECODE_TIMEOUT,
    ROUTE_LOST, CAPTURE_ERROR, CLEANUP_ERROR, ENGINE_ERROR, BUSY,
}

enum class StopCause { MANUAL, LIMIT }

data class CapturedPcm(val bytes: ByteArray, val byteCount: Int)
data class DictationProposal(val text: String, val intent: CommandIntent, val stopCause: StopCause)
data class DictationSnapshot(
    val phase: DictationPhase,
    val error: DictationError?,
    val stopCause: StopCause?,
    val sampleCount: Int,
)

/** A single token owns one bounded capture and one optional result. Time must be monotonic. */
class DictationSession(val token: Long, private val nowMillis: () -> Long) {
    private var phase = DictationPhase.CONNECTING
    private var error: DictationError? = null
    private var stopCause: StopCause? = null
    private var phaseStartedAt = nowMillis()
    private var sampleCount = 0
    private var buffer: ByteArray? = ByteArray(MAX_PCM_BYTES)
    private var captureReleaseReceipt: CapturedPcm? = null

    val snapshot: DictationSnapshot
        @Synchronized get() = DictationSnapshot(phase, error, stopCause, sampleCount)

    /** Actual route-confirmation anchor; observing it never reads the clock. */
    val captureStartedAtMs: Long?
        @Synchronized get() = if (phase == DictationPhase.CAPTURING) phaseStartedAt else null

    /** Original decode deadline; observing it never reads or advances the clock. */
    val decodeDeadlineMillis: Long?
        @Synchronized get() = if (phase != DictationPhase.DECODING) null else {
            try { Math.addExact(phaseStartedAt, DECODE_TIMEOUT_MILLIS) }
            catch (_: ArithmeticException) { null }
        }

    /** Identity of the actual successful transfer; observing it never reads the clock. */
    @Synchronized
    fun matchesCaptureRelease(pcm: CapturedPcm): Boolean = captureReleaseReceipt === pcm

    /** Release the receipt reference only; the transferred bytes remain decoder-owned. */
    @Synchronized
    fun dropCaptureReleaseReceipt(pcm: CapturedPcm): Boolean {
        if (captureReleaseReceipt !== pcm) return false
        captureReleaseReceipt = null
        return true
    }

    @Synchronized
    fun confirmRoute(requestToken: Long): Boolean {
        if (requestToken != token) return false
        val now = nowMillis()
        tickAt(now)
        if (phase != DictationPhase.CONNECTING) return false
        phase = DictationPhase.CAPTURING
        phaseStartedAt = now
        return true
    }

    @Synchronized
    fun append(requestToken: Long, samples: ShortArray, count: Int): Boolean {
        if (requestToken != token) return false
        tickAt(nowMillis())
        if (phase != DictationPhase.CAPTURING) return false
        if (count !in 0..samples.size) {
            failAt(DictationError.INVALID_PCM)
            return false
        }
        val accepted = minOf(count, MAX_SAMPLES - sampleCount)
        val target = checkNotNull(buffer)
        repeat(accepted) { index ->
            val value = samples[index].toInt()
            val offset = (sampleCount + index) * 2
            target[offset] = value.toByte()
            target[offset + 1] = (value ushr 8).toByte()
        }
        sampleCount += accepted
        if (sampleCount == MAX_SAMPLES) waitForRelease(StopCause.LIMIT)
        return true
    }

    @Synchronized
    fun finishCapture(requestToken: Long): Boolean {
        if (requestToken != token) return false
        tickAt(nowMillis())
        if (phase != DictationPhase.CAPTURING) return false
        if (sampleCount == 0) {
            failAt(DictationError.EMPTY_AUDIO)
            return false
        }
        waitForRelease(StopCause.MANUAL)
        return true
    }

    /** The caller must acknowledge successful platform cleanup before taking this buffer. */
    @Synchronized
    fun captureReleased(requestToken: Long, cleanupSucceeded: Boolean): CapturedPcm? {
        if (requestToken != token) return null
        val now = nowMillis()
        tickAt(now)
        if (phase != DictationPhase.WAITING_FOR_RELEASE) return null
        if (!cleanupSucceeded) {
            failAt(DictationError.CLEANUP_ERROR)
            return null
        }
        if (sampleCount == 0) {
            failAt(DictationError.EMPTY_AUDIO)
            return null
        }
        val captured = CapturedPcm(checkNotNull(buffer), sampleCount * 2)
        // Ownership transfers once. Only the decoder may clear the returned array from now on.
        buffer = null
        phase = DictationPhase.DECODING
        phaseStartedAt = now
        captureReleaseReceipt = captured
        return captured
    }

    @Synchronized
    fun complete(requestToken: Long, text: String): DictationProposal? {
        if (requestToken != token) return null
        tickAt(nowMillis())
        if (phase != DictationPhase.DECODING) return null
        if (text.length > MAX_TRANSCRIPT_LENGTH) {
            failAt(DictationError.TRANSCRIPT_LIMIT)
            return null
        }
        if (text.isBlank()) {
            failAt(DictationError.NO_SPEECH)
            return null
        }
        phase = DictationPhase.COMPLETED
        captureReleaseReceipt = null
        return DictationProposal(text, CommandParser.parse(text), checkNotNull(stopCause))
    }

    @Synchronized
    fun fail(requestToken: Long, reason: DictationError): Boolean {
        if (requestToken != token || isTerminal()) return false
        failAt(reason)
        return true
    }

    @Synchronized
    fun cancel(requestToken: Long): Boolean {
        if (requestToken != token || phase == DictationPhase.CANCELLED || phase == DictationPhase.FAILED) return false
        clearOwnedBuffer()
        phase = DictationPhase.CANCELLED
        return true
    }

    @Synchronized
    fun tick() {
        tickAt(nowMillis())
    }

    @Synchronized
    fun canPresent(requestToken: Long): Boolean = requestToken == token && phase == DictationPhase.COMPLETED

    private fun tickAt(now: Long) {
        val elapsed = now - phaseStartedAt
        when (phase) {
            DictationPhase.CONNECTING -> if (elapsed >= ROUTE_TIMEOUT_MILLIS) failAt(DictationError.ROUTE_TIMEOUT)
            DictationPhase.CAPTURING -> if (elapsed >= CAPTURE_TIMEOUT_MILLIS) waitForRelease(StopCause.LIMIT)
            DictationPhase.DECODING -> if (elapsed >= DECODE_TIMEOUT_MILLIS) failAt(DictationError.DECODE_TIMEOUT)
            else -> Unit
        }
    }

    private fun waitForRelease(cause: StopCause) {
        stopCause = cause
        phase = DictationPhase.WAITING_FOR_RELEASE
    }

    private fun failAt(reason: DictationError) {
        clearOwnedBuffer()
        error = reason
        phase = DictationPhase.FAILED
    }

    private fun clearOwnedBuffer() {
        captureReleaseReceipt = null
        buffer?.fill(0)
        buffer = null
    }

    private fun isTerminal(): Boolean = phase == DictationPhase.COMPLETED ||
        phase == DictationPhase.CANCELLED || phase == DictationPhase.FAILED

    companion object {
        const val SAMPLE_RATE = 16000
        const val MAX_SAMPLES = 320000
        const val MAX_PCM_BYTES = MAX_SAMPLES * 2
        const val MAX_TRANSCRIPT_LENGTH = 4096
        const val ROUTE_TIMEOUT_MILLIS = 5000L
        const val CAPTURE_TIMEOUT_MILLIS = 20000L
        const val DECODE_TIMEOUT_MILLIS = 30000L
    }
}
