package com.samantha.assistant

import android.os.Handler
import android.os.Looper

internal data class StreamObservation(
    val identity: StreamIdentity,
    val stage: StreamStage,
    val release: StreamRelease?,
    val failureCode: StreamFailureCode?,
    val dispatchFailed: Boolean,
    val cleanupPending: Boolean,
    val operationFailure: Throwable?,
    val finishFailure: Throwable?,
    val recognizerCloseFailure: Throwable?,
    val modelCloseFailure: Throwable?,
)
internal interface StreamObservationSink { fun post(observation: StreamObservation): Boolean }

/** One retained observation; a successful enqueue never acknowledges resource release. */
internal class OwnedStreamObservations(
    private val identity: StreamIdentity,
    private val fence: StreamFence,
    private val worker: Handler,
) {
    private val monitor = Any()
    private var current = StreamObservation(
        identity, StreamStage.RESERVED, StreamRelease.CONFIRMED,
        null, false, false, null, null, null, null,
    )
    private var revision = 0L
    private var attemptedRevision = -1L
    private var deliveryResult = false

    init { require(fence.identity === identity) }

    internal fun boundTo(value: StreamIdentity, expectedFence: StreamFence, handler: Handler): Boolean =
        identity === value && fence === expectedFence && worker.looper === handler.looper

    internal fun boundIdentity(value: StreamIdentity, expectedFence: StreamFence): Boolean =
        identity === value && fence === expectedFence

    internal fun boundWorker(handler: Handler): Boolean = worker === handler

    fun snapshot(): StreamObservation = synchronized(monitor) { current }

    fun recordWorker(
        stage: StreamStage,
        release: StreamRelease?,
        cleanupPending: Boolean,
        operationFailure: Throwable?,
        finishFailure: Throwable?,
        recognizerCloseFailure: Throwable?,
        modelCloseFailure: Throwable?,
    ) {
        check(Looper.myLooper() === worker.looper)
        synchronized(monitor) {
            val old = current
            val unknown = old.release == StreamRelease.UNKNOWN || release == StreamRelease.UNKNOWN
            current = old.copy(
                stage = if (unknown) StreamStage.UNKNOWN else stage,
                release = if (unknown) StreamRelease.UNKNOWN else release,
                cleanupPending = old.dispatchFailed || cleanupPending ||
                    (old.cleanupPending && (unknown || release != StreamRelease.CONFIRMED)),
                operationFailure = old.operationFailure ?: operationFailure,
                finishFailure = old.finishFailure ?: finishFailure,
                recognizerCloseFailure = old.recognizerCloseFailure ?: recognizerCloseFailure,
                modelCloseFailure = old.modelCloseFailure ?: modelCloseFailure,
            )
            if (revision == Long.MAX_VALUE) dispatchFailureLocked() else revision++
        }
    }

    fun recordFailure(code: StreamFailureCode) {
        synchronized(monitor) {
            fence.revoke()
            current = current.copy(failureCode = current.failureCode ?: code, cleanupPending = true)
        }
    }

    fun recordDispatchFailure() { synchronized(monitor) { dispatchFailureLocked() } }

    private fun dispatchFailureLocked() {
        fence.revoke()
        current = current.copy(
            failureCode = current.failureCode ?: StreamFailureCode.DISPATCH_FAILED,
            dispatchFailed = true,
            cleanupPending = true,
        )
    }

    fun notifyControl(sink: StreamObservationSink): Boolean {
        val pending: StreamObservation
        val targetRevision: Long
        synchronized(monitor) {
            if (current.dispatchFailed) return false
            if (attemptedRevision == revision) return deliveryResult
            attemptedRevision = revision
            deliveryResult = false
            targetRevision = revision
            pending = current
        }
        val delivered = try { sink.post(pending) } catch (_: Throwable) { false }
        synchronized(monitor) {
            if (!delivered) dispatchFailureLocked()
            if (attemptedRevision == targetRevision) deliveryResult = delivered
        }
        return delivered
    }
}
