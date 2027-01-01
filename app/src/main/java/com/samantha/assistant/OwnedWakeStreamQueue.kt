package com.samantha.assistant

import android.os.Handler
import android.os.Looper

/** Fixed PCM pool. Only the owning audio/decoder lane can settle an active array. */
internal class OwnedWakeStreamQueue(
    private val identity: StreamIdentity,
    private val fence: StreamFence,
    private val checks: WakeStreamChecks,
    private val audioHandler: Handler,
    private val decoderHandler: Handler,
    private val controlHandler: Handler,
    private val failureSink: StreamFailureSink,
    private val observations: OwnedStreamObservations,
) : WakeStreamQueue {
    private enum class Owner { FREE, CAPTURE, PENDING, DECODING }
    private class Slot {
        val bytes = ByteArray(3200)
        var owner = Owner.FREE
        var block: StreamBlock? = null
    }
    private val lock = Any()
    private val pool = Array(4) { Slot() }
    private val pending = arrayOfNulls<Slot>(2)
    private var pendingCount = 0
    private var failureNotified = false

    init {
        require(fence.identity === identity)
        require(observations.boundTo(identity, fence, decoderHandler))
    }
    private fun on(handler: Handler) { check(Looper.myLooper() === handler.looper) }
    private fun wipe(slot: Slot) { slot.bytes.fill(0) }
    private fun clearPending() {
        for (index in 0 until pendingCount) {
            val slot = checkNotNull(pending[index])
            wipe(slot)
            slot.block = null
            slot.owner = Owner.FREE
            pending[index] = null
        }
        pendingCount = 0
    }
    private fun fail(code: StreamFailureCode) {
        val notify = synchronized(lock) {
            fence.revoke()
            clearPending()
            if (failureNotified) false else { failureNotified = true; true }
        }
        if (!notify) return
        observations.recordFailure(code)
        val posted = try { failureSink.post(identity, code) } catch (_: Throwable) { false }
        if (!posted) observations.recordDispatchFailure()
    }
    override fun acquireCapture(identity: StreamIdentity): ByteArray? {
        on(audioHandler)
        var overflow = false
        val result = synchronized(lock) {
            if (identity !== this.identity || fence.revoked) return@synchronized null
            check(pool.none { it.owner == Owner.CAPTURE })
            val slot = pool.firstOrNull { it.owner == Owner.FREE }
            if (slot == null) { overflow = true; null }
            else { wipe(slot); slot.owner = Owner.CAPTURE; slot.bytes }
        }
        if (overflow) fail(StreamFailureCode.QUEUE_OVERFLOW)
        return result
    }
    override fun releaseCapture(identity: StreamIdentity, bytes: ByteArray) {
        on(audioHandler)
        synchronized(lock) {
            check(identity === this.identity)
            val slot = checkNotNull(pool.firstOrNull { it.bytes === bytes })
            check(slot.owner == Owner.CAPTURE)
            wipe(slot)
            slot.owner = Owner.FREE
        }
    }
    override fun releaseDecoding(block: StreamBlock) {
        on(decoderHandler)
        synchronized(lock) {
            check(block.identity === identity)
            val slot = checkNotNull(pool.firstOrNull { it.bytes === block.bytes })
            check(slot.owner == Owner.DECODING && slot.block === block)
            wipe(slot)
            slot.block = null
            slot.owner = Owner.FREE
        }
    }
    override fun offer(identity: StreamIdentity, bytes: ByteArray, byteCount: Int): StreamOffer {
        on(audioHandler)
        // Admission observers are external; never call them while holding pool ownership lock.
        synchronized(lock) {
            val slot = checkNotNull(pool.firstOrNull { it.bytes === bytes })
            check(slot.owner == Owner.CAPTURE)
        }
        val own = identity === this.identity
        val validCount = byteCount >= 0 && byteCount <= 3200 && byteCount <= bytes.size && byteCount % 2 == 0
        val admission = if (own && !fence.revoked && validCount && byteCount > 0) {
            checks.captureAdmission(identity)
        } else StreamCaptureAdmission.DENIED
        var failure: StreamFailureCode? = null
        val result = synchronized(lock) {
            val slot = checkNotNull(pool.firstOrNull { it.bytes === bytes })
            check(slot.owner == Owner.CAPTURE)
            when {
                !own -> { wipe(slot); StreamOffer.REJECTED_WIPED }
                !validCount -> {
                    wipe(slot); failure = StreamFailureCode.CAPTURE_INVALID
                    StreamOffer.REJECTED_WIPED
                }
                fence.revoked -> { wipe(slot); StreamOffer.REJECTED_WIPED }
                byteCount == 0 -> { wipe(slot); StreamOffer.PROBE_WIPED }
                pendingCount == 2 -> {
                    wipe(slot); failure = StreamFailureCode.QUEUE_OVERFLOW
                    StreamOffer.REJECTED_WIPED
                }
                admission == StreamCaptureAdmission.DENIED -> {
                    wipe(slot); failure = StreamFailureCode.CAPTURE_INVALID
                    StreamOffer.REJECTED_WIPED
                }
                admission == StreamCaptureAdmission.PROBE -> { wipe(slot); StreamOffer.PROBE_WIPED }
                else -> {
                    // Ensure the unused tail cannot contain an earlier read.
                    bytes.fill(0, byteCount, bytes.size)
                    slot.block = StreamBlock(identity, bytes, byteCount)
                    slot.owner = Owner.PENDING
                    pending[pendingCount++] = slot
                    StreamOffer.QUEUED
                }
            }
        }
        failure?.let { fail(it) }
        return result
    }
    override fun take(identity: StreamIdentity): StreamBlock? {
        on(decoderHandler)
        if (identity !== this.identity) return null
        if (fence.revoked) { synchronized(lock) { clearPending() }; return null }
        if (!checks.permits(identity, StreamBoundary.DEQUEUE)) {
            fail(StreamFailureCode.CAPTURE_INVALID)
            return null
        }
        return synchronized(lock) {
            if (fence.revoked) { clearPending(); return@synchronized null }
            check(pool.none { it.owner == Owner.DECODING })
            if (pendingCount == 0) return@synchronized null
            val slot = checkNotNull(pending[0])
            pending[0] = pending[1]
            pending[1] = null
            pendingCount--
            slot.owner = Owner.DECODING
            checkNotNull(slot.block)
        }
    }
    override fun revoke(identity: StreamIdentity) {
        on(controlHandler)
        if (identity !== this.identity) return
        synchronized(lock) { fence.revoke(); clearPending() }
    }
}
