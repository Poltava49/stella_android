package com.samantha.core

import org.junit.Assert.*
import org.junit.Test

/** CR-01/02 actual public session lifecycle; CR-03/04 coordinator proof is separate. */
class DictationCaptureReleaseReceiptIndependentTest {
    private class Clock(var value: Long = 0L) {
        var reads = 0
        var rejectRead = false
        fun read(): Long {
            reads++
            check(!rejectRead) { "Unexpected clock read" }
            return value
        }
    }

    private val token = 108L
    private val handedOff = ArrayList<CapturedPcm>()

    private fun waiting(clock: Clock, withSamples: Boolean = true): DictationSession {
        val session = DictationSession(token, clock::read)
        assertTrue(session.confirmRoute(token))
        if (withSamples) {
            val samples = shortArrayOf(0x1234, -123)
            try { assertTrue(session.append(token, samples, samples.size)) }
            finally { samples.fill(0) }
            assertTrue(session.finishCapture(token))
        } else {
            clock.value = 20000L
            session.tick()
        }
        assertEquals(DictationPhase.WAITING_FOR_RELEASE, session.snapshot.phase)
        return session
    }

    private fun release(session: DictationSession): CapturedPcm =
        checkNotNull(session.captureReleased(token, true)).also { handedOff += it }

    private fun withOwnedPcm(body: () -> Unit) {
        try { body() }
        finally { handedOff.forEach { it.bytes.fill(0) }; handedOff.clear() }
    }

    private fun unchangedBytes(pcm: CapturedPcm, body: () -> Unit) {
        val expected = pcm.bytes.copyOf()
        try { body(); assertArrayEquals(expected, pcm.bytes) }
        finally { expected.fill(0) }
    }

    @Test
    fun manualTransferIssuesReceiptForOnlyTheActualReturnedObject() = withOwnedPcm {
        val clock = Clock()
        val session = DictationSession(token, clock::read)
        val probe = CapturedPcm(byteArrayOf(0x34, 0x12), 2)
        try {
            assertFalse(session.matchesCaptureRelease(probe))
            assertTrue(session.confirmRoute(token))
            assertFalse(session.matchesCaptureRelease(probe))
            val samples = shortArrayOf(0x1234)
            try { assertTrue(session.append(token, samples, 1)) }
            finally { samples.fill(0) }
            assertTrue(session.finishCapture(token))
            assertFalse(session.matchesCaptureRelease(probe))
            val pcm = release(session)
            assertTrue(session.matchesCaptureRelease(pcm))
            assertFalse(session.matchesCaptureRelease(probe))
            assertEquals(2, pcm.byteCount)
            assertEquals(0x34.toByte(), pcm.bytes[0])
            assertEquals(0x12.toByte(), pcm.bytes[1])
            assertEquals(DictationPhase.DECODING, session.snapshot.phase)
        } finally { probe.bytes.fill(0) }
    }

    @Test
    fun sameValueSameBackingAndOtherSessionCannotReplaceExactReceipt() = withOwnedPcm {
        val first = waiting(Clock())
        val actual = release(first)
        val sameBacking = CapturedPcm(actual.bytes, actual.byteCount)
        val equalCopy = CapturedPcm(actual.bytes.copyOf(), actual.byteCount)
        val other = waiting(Clock())
        val otherActual = release(other)
        try {
            assertEquals(actual, sameBacking) // data-class equality is deliberately insufficient.
            assertFalse(first.matchesCaptureRelease(sameBacking))
            assertFalse(first.matchesCaptureRelease(equalCopy))
            assertFalse(first.matchesCaptureRelease(otherActual))
            assertFalse(other.matchesCaptureRelease(actual))
            assertTrue(first.matchesCaptureRelease(actual))
            assertTrue(other.matchesCaptureRelease(otherActual))
        } finally { equalCopy.bytes.fill(0) }
    }

    @Test
    fun wrongTokenAndRepeatedReleaseCannotCreateOrReplaceReceipt() = withOwnedPcm {
        val clock = Clock()
        val session = waiting(clock)
        val probe = CapturedPcm(ByteArray(2), 2)
        try {
            assertNull(session.captureReleased(token + 1, true))
            assertFalse(session.matchesCaptureRelease(probe))
            assertEquals(DictationPhase.WAITING_FOR_RELEASE, session.snapshot.phase)
            val pcm = release(session)
            clock.value = 29999L
            assertNull(session.captureReleased(token, true))
            assertNull(session.captureReleased(token + 1, false))
            assertTrue(session.matchesCaptureRelease(pcm))
            assertEquals(30000L, session.decodeDeadlineMillis)
        } finally { probe.bytes.fill(0) }
    }

    @Test
    fun failedCleanupEmptyCaptureAndTerminalRouteTimeoutNeverIssueReceipt() {
        val probe = CapturedPcm(ByteArray(2), 2)
        try {
            val cleanup = waiting(Clock())
            assertNull(cleanup.captureReleased(token, false))
            assertEquals(DictationError.CLEANUP_ERROR, cleanup.snapshot.error)
            assertFalse(cleanup.matchesCaptureRelease(probe))
            assertFalse(cleanup.dropCaptureReleaseReceipt(probe))
            assertNull(cleanup.captureReleased(token, true))

            val empty = waiting(Clock(), withSamples = false)
            assertNull(empty.captureReleased(token, true))
            assertEquals(DictationError.EMPTY_AUDIO, empty.snapshot.error)
            assertFalse(empty.matchesCaptureRelease(probe))
            assertFalse(empty.dropCaptureReleaseReceipt(probe))

            val clock = Clock()
            val timedOut = DictationSession(token, clock::read)
            clock.value = 5000L
            timedOut.tick()
            assertEquals(DictationError.ROUTE_TIMEOUT, timedOut.snapshot.error)
            assertNull(timedOut.captureReleased(token, true))
            assertFalse(timedOut.matchesCaptureRelease(probe))
            assertFalse(timedOut.dropCaptureReleaseReceipt(probe))
        } finally { probe.bytes.fill(0) }
    }

    @Test
    fun captureLimitWithSamplesRemainsSuccessfulTransferDomain() = withOwnedPcm {
        val clock = Clock()
        val session = DictationSession(token, clock::read)
        assertTrue(session.confirmRoute(token))
        val samples = shortArrayOf(55)
        try { assertTrue(session.append(token, samples, 1)) }
        finally { samples.fill(0) }
        clock.value = 20000L
        session.tick()
        assertEquals(DictationPhase.WAITING_FOR_RELEASE, session.snapshot.phase)
        assertEquals(StopCause.LIMIT, session.snapshot.stopCause)
        val pcm = release(session)
        assertTrue(session.matchesCaptureRelease(pcm))
        assertEquals(50000L, session.decodeDeadlineMillis)
        assertEquals(2, pcm.byteCount)
    }

    @Test
    fun foreignDropPreservesReceiptAndExactDropIsOneShotWithoutPcmOrStateMutation() = withOwnedPcm {
        val session = waiting(Clock())
        val pcm = release(session)
        val foreign = CapturedPcm(pcm.bytes, pcm.byteCount)
        val before = session.snapshot
        val deadline = session.decodeDeadlineMillis
        unchangedBytes(pcm) {
            assertFalse(session.dropCaptureReleaseReceipt(foreign))
            assertTrue(session.matchesCaptureRelease(pcm))
            assertTrue(session.dropCaptureReleaseReceipt(pcm))
            assertFalse(session.matchesCaptureRelease(pcm))
            assertFalse(session.dropCaptureReleaseReceipt(pcm))
            assertFalse(session.dropCaptureReleaseReceipt(foreign))
            assertEquals(before, session.snapshot)
            assertEquals(deadline, session.decodeDeadlineMillis)
        }
    }

    @Test
    fun terminalCompleteCancelAndFailDropReceiptWithoutWipingTransferredBytes() = withOwnedPcm {
        for (terminal in listOf(DictationPhase.COMPLETED, DictationPhase.CANCELLED, DictationPhase.FAILED)) {
            val session = waiting(Clock())
            val pcm = release(session)
            unchangedBytes(pcm) {
                when (terminal) {
                    DictationPhase.COMPLETED -> assertNotNull(session.complete(token, "Стоп"))
                    DictationPhase.CANCELLED -> assertTrue(session.cancel(token))
                    DictationPhase.FAILED -> assertTrue(session.fail(token, DictationError.ENGINE_ERROR))
                    else -> throw AssertionError("Unexpected finite terminal fixture")
                }
                assertEquals(terminal, session.snapshot.phase)
                assertFalse(session.matchesCaptureRelease(pcm))
                assertFalse(session.dropCaptureReleaseReceipt(pcm))
                assertNull(session.captureReleased(token, true))
            }
        }
    }

    @Test
    fun actualDecodeTimeoutDropsReceiptWithoutClaimingDecoderPcmCleanup() = withOwnedPcm {
        val clock = Clock()
        val session = waiting(clock)
        val pcm = release(session)
        unchangedBytes(pcm) {
            clock.value = 30000L
            session.tick()
            assertEquals(DictationError.DECODE_TIMEOUT, session.snapshot.error)
            assertFalse(session.matchesCaptureRelease(pcm))
            assertFalse(session.dropCaptureReleaseReceipt(pcm))
            assertNull(session.captureReleased(token, true))
        }
    }

    @Test
    fun queryAndDropDoNotReadClockTickOrRenewAtDeadlineEvenWhenClockThrows() = withOwnedPcm {
        val clock = Clock()
        val session = waiting(clock)
        val pcm = release(session)
        val foreign = CapturedPcm(pcm.bytes, pcm.byteCount)
        val before = session.snapshot
        val deadline = session.decodeDeadlineMillis
        val reads = clock.reads
        for (time in listOf(29999L, 30000L, 30001L)) {
            clock.value = time
            clock.rejectRead = true
            assertTrue(session.matchesCaptureRelease(pcm))
            assertFalse(session.matchesCaptureRelease(foreign))
            assertFalse(session.dropCaptureReleaseReceipt(foreign))
            assertEquals(before, session.snapshot)
            assertEquals(deadline, session.decodeDeadlineMillis)
            assertEquals(reads, clock.reads)
        }
        unchangedBytes(pcm) {
            assertTrue(session.dropCaptureReleaseReceipt(pcm))
            assertFalse(session.matchesCaptureRelease(pcm))
            assertFalse(session.dropCaptureReleaseReceipt(pcm))
            assertEquals(before, session.snapshot)
            assertEquals(deadline, session.decodeDeadlineMillis)
            assertEquals(reads, clock.reads)
        }
    }
}
