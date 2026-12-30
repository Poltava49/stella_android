package com.samantha.assistant

import android.os.Handler
import com.samantha.core.InferenceLease
import com.samantha.core.InferenceOwnership
import com.samantha.core.UseAttempt
import com.samantha.core.UseCompletion
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

internal class StreamIdentity private constructor() {
    internal companion object { fun issue(): StreamIdentity = StreamIdentity() }
}

internal class StreamFence private constructor(val identity: StreamIdentity) {
    private val flag = AtomicBoolean(false)
    val revoked: Boolean get() = flag.get()
    fun revoke() { flag.set(true) }
    internal companion object {
        fun issue(identity: StreamIdentity): StreamFence = StreamFence(identity)
    }
}

internal enum class StreamRelease { CONFIRMED, UNKNOWN }
internal enum class StreamStage {
    RESERVED, MODEL_CONSTRUCTING, MODEL_CREATED, RECOGNIZER_CONSTRUCTING,
    READY, RELEASING, RELEASED, UNKNOWN,
}
internal enum class StreamFailureCode {
    CAPTURE_INVALID, QUEUE_OVERFLOW, DISPATCH_FAILED, ENGINE_FAILED,
    RESULT_REJECTED, STALL, CLEANUP_UNKNOWN,
}
internal enum class StreamCall { CREATE_MODEL, CREATE_RECOGNIZER, ACCEPT, RESULT }
internal enum class StreamBoundary { ENQUEUE, DEQUEUE, NATIVE, READY, RESULT, PUBLICATION }
internal enum class StreamCaptureAdmission { PROBE, CURRENT, DENIED }
internal data class StreamCleanupReport(
    val release: StreamRelease,
    val firstFailure: Throwable?,
    val secondFailure: Throwable?,
)
internal interface WakeStreamGuard {
    fun begin(call: StreamCall): UseAttempt?
    fun finish(attempt: UseAttempt): UseCompletion
}
internal interface WakeStreamChecks {
    fun captureAdmission(identity: StreamIdentity): StreamCaptureAdmission
    fun permits(identity: StreamIdentity, boundary: StreamBoundary): Boolean
}
internal interface WakeNativeDriver {
    interface ModelHandle
    interface RecognizerHandle
    fun createModel(modelDirectory: File): ModelHandle
    fun createRecognizer(model: ModelHandle, sampleRate: Float): RecognizerHandle
    fun accept(recognizer: RecognizerHandle, pcm: ByteArray, byteCount: Int): Boolean
    fun result(recognizer: RecognizerHandle): String
    fun closeRecognizer(recognizer: RecognizerHandle)
    fun closeModel(model: ModelHandle)
}
internal interface WakeStreamEngine {
    val stage: StreamStage
    val release: StreamRelease?
    fun construct(modelDirectory: File)
    fun accept(pcm: ByteArray, byteCount: Int): Boolean
    fun result(): String
    fun close(): StreamCleanupReport
}
internal interface WakeStreamFactory { fun reserve(worker: Handler): WakeStreamEngine }
internal enum class StreamOffer { QUEUED, PROBE_WIPED, REJECTED_WIPED }
internal data class StreamBlock(val identity: StreamIdentity, val bytes: ByteArray, val byteCount: Int)
internal interface WakeStreamQueue {
    fun acquireCapture(identity: StreamIdentity): ByteArray?
    fun releaseCapture(identity: StreamIdentity, bytes: ByteArray)
    fun releaseDecoding(block: StreamBlock)
    fun offer(identity: StreamIdentity, bytes: ByteArray, byteCount: Int): StreamOffer
    fun take(identity: StreamIdentity): StreamBlock?
    fun revoke(identity: StreamIdentity)
}
internal interface StreamFailureSink {
    fun post(identity: StreamIdentity, code: StreamFailureCode): Boolean
}
internal class OwnedWakeStreamGuard(
    private val identity: StreamIdentity,
    private val fence: StreamFence,
    private val inference: InferenceOwnership,
    private val lease: InferenceLease,
    private val checks: WakeStreamChecks,
) : WakeStreamGuard {
    init { require(fence.identity === identity) }
    override fun begin(call: StreamCall): UseAttempt? {
        if (fence.revoked || !checks.permits(identity, StreamBoundary.NATIVE)) return null
        if (call == StreamCall.RESULT && !checks.permits(identity, StreamBoundary.RESULT)) return null
        if (fence.revoked) return null
        return inference.beginUse(lease)
    }
    override fun finish(attempt: UseAttempt): UseCompletion = inference.finishUse(attempt)
}
