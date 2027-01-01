package com.samantha.core

import org.junit.Assert.*
import org.junit.Test

/** DN-02/P04: public lifecycle only; no reflection, replacement session or clock renewal. */
class DictationDecodeDeadlineIndependentTest {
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

    private fun waiting(clock: Clock): DictationSession {
        val session = DictationSession(token, clock::read)
        assertTrue(session.confirmRoute(token))
        val samples = shortArrayOf(123, -456)
        try { assertTrue(session.append(token, samples, samples.size)) }
        finally { samples.fill(0) }
        assertTrue(session.finishCapture(token))
        assertEquals(DictationPhase.WAITING_FOR_RELEASE, session.snapshot.phase)
        return session
    }

    private fun withDecoding(anchor: Long = 100000L, body: (Clock, DictationSession, CapturedPcm) -> Unit) {
        val clock = Clock()
        val session = waiting(clock)
        clock.value = anchor
        val pcm = checkNotNull(session.captureReleased(token, true))
        try {
            assertEquals(DictationPhase.DECODING, session.snapshot.phase)
            body(clock, session, pcm)
        } finally {
            // captureReleased transferred the real backing array to this test decoder owner.
            pcm.bytes.fill(0)
        }
    }

    @Test
    fun nonDecodingPhasesExposeNoDeadlineIncludingTerminalStates() {
        val clock = Clock()
        val session = DictationSession(token, clock::read)
        assertNull(session.decodeDeadlineMillis)
        assertTrue(session.confirmRoute(token))
        assertNull(session.decodeDeadlineMillis)
        val samples = shortArrayOf(19)
        try { assertTrue(session.append(token, samples, 1)) }
        finally { samples.fill(0) }
        assertTrue(session.finishCapture(token))
        assertNull(session.decodeDeadlineMillis)
        val pcm = checkNotNull(session.captureReleased(token, true))
        try {
            assertEquals(30000L, session.decodeDeadlineMillis)
            assertNotNull(session.complete(token, "Стоп"))
            assertEquals(DictationPhase.COMPLETED, session.snapshot.phase)
            assertNull(session.decodeDeadlineMillis)
        } finally { pcm.bytes.fill(0) }

        withDecoding { _, cancelled, _ ->
            assertTrue(cancelled.cancel(token))
            assertEquals(DictationPhase.CANCELLED, cancelled.snapshot.phase)
            assertNull(cancelled.decodeDeadlineMillis)
        }
        withDecoding { _, failed, _ ->
            assertTrue(failed.fail(token, DictationError.ENGINE_ERROR))
            assertEquals(DictationPhase.FAILED, failed.snapshot.phase)
            assertNull(failed.decodeDeadlineMillis)
        }
    }

    @Test
    fun deadlineAnchorsAtActualSuccessfulCaptureReleaseNotCaptureOrRead() {
        val clock = Clock(100L)
        val session = waiting(clock)
        clock.value = 123456L
        assertNull(session.decodeDeadlineMillis)
        assertNull(session.captureReleased(token + 1, true))
        assertNull(session.decodeDeadlineMillis)
        val pcm = checkNotNull(session.captureReleased(token, true))
        try {
            assertEquals(153456L, session.decodeDeadlineMillis)
            assertEquals(4, pcm.byteCount)
        } finally { pcm.bytes.fill(0) }
    }

    @Test
    fun repeatedReadsAfterSimulatedQueuedDelayRetainOriginalStoredDeadline() {
        withDecoding { clock, session, _ ->
            val readsBefore = clock.reads
            repeat(3) { assertEquals(130000L, session.decodeDeadlineMillis) }
            clock.value = 120000L // elapsed time before a hypothetical worker registration.
            repeat(3) { assertEquals(130000L, session.decodeDeadlineMillis) }
            clock.value = 129999L
            assertEquals(130000L, session.decodeDeadlineMillis)
            assertEquals(readsBefore, clock.reads)
            assertEquals(DictationPhase.DECODING, session.snapshot.phase)
        }
    }

    @Test
    fun exactDeadlineMinusOneAndAtAndPlusOneDoNotTickOrRenewOnRead() {
        for (elapsed in listOf(29999L, 30000L, 30001L)) {
            withDecoding { clock, session, _ ->
                clock.value = 100000L + elapsed
                val readsBefore = clock.reads
                repeat(2) { assertEquals(130000L, session.decodeDeadlineMillis) }
                assertEquals(readsBefore, clock.reads)
                assertEquals(DictationPhase.DECODING, session.snapshot.phase)
                session.tick()
                if (elapsed < 30000L) {
                    assertEquals(DictationPhase.DECODING, session.snapshot.phase)
                    assertEquals(130000L, session.decodeDeadlineMillis)
                } else {
                    assertEquals(DictationPhase.FAILED, session.snapshot.phase)
                    assertEquals(DictationError.DECODE_TIMEOUT, session.snapshot.error)
                    assertNull(session.decodeDeadlineMillis)
                }
            }
        }
    }

    @Test
    fun duplicateAndForeignCaptureReleaseNeverMoveDecodeAnchor() {
        withDecoding { clock, session, _ ->
            clock.value = 110000L
            assertNull(session.captureReleased(token, true))
            assertEquals(130000L, session.decodeDeadlineMillis)
            clock.value = 129999L
            assertNull(session.captureReleased(token + 1, false))
            assertNull(session.captureReleased(token, true))
            assertEquals(130000L, session.decodeDeadlineMillis)
            assertEquals(DictationPhase.DECODING, session.snapshot.phase)
        }
    }

    @Test
    fun getterNeverCallsThrowingClockInDecodingOrAbsentPhase() {
        withDecoding { clock, session, _ ->
            val readsBefore = clock.reads
            clock.rejectRead = true
            repeat(3) { assertEquals(130000L, session.decodeDeadlineMillis) }
            assertEquals(readsBefore, clock.reads)
            assertEquals(DictationPhase.DECODING, session.snapshot.phase)
        }
        val clock = Clock()
        val connecting = DictationSession(token, clock::read)
        val readsBefore = clock.reads
        clock.rejectRead = true
        assertNull(connecting.decodeDeadlineMillis)
        assertEquals(readsBefore, clock.reads)
        assertEquals(DictationPhase.CONNECTING, connecting.snapshot.phase)
    }

    @Test
    fun largestRepresentableDeadlineIsRetainedAndAdditionOverflowReturnsNull() {
        withDecoding(Long.MAX_VALUE - 30000L) { clock, session, _ ->
            val readsBefore = clock.reads
            assertEquals(Long.MAX_VALUE, session.decodeDeadlineMillis)
            assertEquals(readsBefore, clock.reads)
            assertEquals(DictationPhase.DECODING, session.snapshot.phase)
        }
        for (anchor in listOf(Long.MAX_VALUE - 29999L, Long.MAX_VALUE)) {
            withDecoding(anchor) { clock, session, _ ->
                val readsBefore = clock.reads
                assertNull(session.decodeDeadlineMillis)
                assertEquals(readsBefore, clock.reads)
                assertEquals(DictationPhase.DECODING, session.snapshot.phase)
            }
        }
    }
}
