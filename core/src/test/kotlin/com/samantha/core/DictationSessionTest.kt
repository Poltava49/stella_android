package com.samantha.core

import org.junit.Assert.*
import org.junit.Test

class DictationSessionTest {
    private class Clock(var now: Long = 0) {
        fun read() = now
    }

    private val token = 7L

    private fun capture(clock: Clock = Clock()): DictationSession =
        DictationSession(token, clock::read).also { assertTrue(it.confirmRoute(token)) }

    private fun decoding(clock: Clock = Clock()): Pair<DictationSession, CapturedPcm> {
        val session = capture(clock)
        assertTrue(session.append(token, shortArrayOf(123), 1))
        assertTrue(session.finishCapture(token))
        return session to checkNotNull(session.captureReleased(token, true))
    }

    @Test
    fun manualCaptureHandsOffExactPcmOnceOnlyAfterRelease() {
        val clock = Clock(10)
        val session = DictationSession(token, clock::read)
        assertEquals(DictationSnapshot(DictationPhase.CONNECTING, null, null, 0), session.snapshot)
        assertFalse(session.append(token, shortArrayOf(1), 1))
        assertNull(session.captureReleased(token, true))
        assertNull(session.complete(token, "Запомни ключи"))
        assertFalse(session.finishCapture(token))
        assertTrue(session.confirmRoute(token))
        assertFalse(session.confirmRoute(token))
        val input = shortArrayOf(0, 0x1234, -1, Short.MIN_VALUE, Short.MAX_VALUE, 999)
        assertTrue(session.append(token, input, 5))
        input.fill(0)
        assertTrue(session.append(token, shortArrayOf(), 0))
        assertEquals(5, session.snapshot.sampleCount)
        assertTrue(session.finishCapture(token))
        assertEquals(DictationPhase.WAITING_FOR_RELEASE, session.snapshot.phase)
        assertEquals(StopCause.MANUAL, session.snapshot.stopCause)
        assertFalse(session.append(token, shortArrayOf(8), 1))
        assertFalse(session.finishCapture(token))
        assertNull(session.complete(token, "Запомни ключи"))
        val pcm = checkNotNull(session.captureReleased(token, true))
        assertEquals(10, pcm.byteCount)
        assertEquals(640000, pcm.bytes.size)
        assertArrayEquals(byteArrayOf(0, 0, 0x34, 0x12, -1, -1, 0, -128, -1, 0x7f), pcm.bytes.copyOf(pcm.byteCount))
        assertTrue(pcm.bytes.drop(pcm.byteCount).all { it == 0.toByte() })
        assertEquals(DictationPhase.DECODING, session.snapshot.phase)
        assertNull(session.captureReleased(token, true))
        val result = checkNotNull(session.complete(token, "Запомни ключи"))
        assertEquals(DictationProposal("Запомни ключи", CommandIntent.SaveNote("ключи"), StopCause.MANUAL), result)
        assertTrue(session.canPresent(token))
        assertFalse(session.canPresent(token + 1))
        assertNull(session.complete(token, "Запомни другое"))
    }

    @Test
    fun routeMustConfirmStrictlyBeforeFiveSecondDeadline() {
        val clock = Clock(100)
        val session = DictationSession(token, clock::read)
        clock.now = 5099
        session.tick()
        assertEquals(DictationPhase.CONNECTING, session.snapshot.phase)
        clock.now = 5100
        assertFalse(session.confirmRoute(token))
        assertEquals(DictationError.ROUTE_TIMEOUT, session.snapshot.error)
        assertEquals(DictationPhase.FAILED, session.snapshot.phase)
        assertNull(session.captureReleased(token, true))
        assertFalse(session.cancel(token))
    }

    @Test
    fun routeTimeoutAlsoRunsFromWatchdog() {
        val clock = Clock()
        val session = DictationSession(token, clock::read)
        clock.now = 5000
        session.tick()
        assertEquals(DictationError.ROUTE_TIMEOUT, session.snapshot.error)
    }

    @Test
    fun captureClockStartsAfterRouteAndLimitAutomaticallyEndsCapture() {
        val clock = Clock()
        val session = DictationSession(token, clock::read)
        clock.now = 4999
        assertTrue(session.confirmRoute(token))
        assertTrue(session.append(token, shortArrayOf(42), 1))
        clock.now += 19999
        session.tick()
        assertEquals(DictationPhase.CAPTURING, session.snapshot.phase)
        clock.now++
        session.tick()
        assertEquals(DictationPhase.WAITING_FOR_RELEASE, session.snapshot.phase)
        assertEquals(StopCause.LIMIT, session.snapshot.stopCause)
        assertFalse(session.finishCapture(token))
        val pcm = checkNotNull(session.captureReleased(token, true))
        assertEquals(2, pcm.byteCount)
        assertEquals(StopCause.LIMIT, checkNotNull(session.complete(token, "Стоп")).stopCause)
    }

    @Test
    fun capacityClampsToRemainingSamplesAndEndsCaptureWithoutOverflow() {
        val session = capture()
        assertTrue(session.append(token, ShortArray(DictationSession.MAX_SAMPLES - 1) { 1 }, DictationSession.MAX_SAMPLES - 1))
        assertTrue(session.append(token, shortArrayOf(0x1234, 0x5678), 2))
        assertEquals(DictationPhase.WAITING_FOR_RELEASE, session.snapshot.phase)
        assertEquals(320000, session.snapshot.sampleCount)
        assertEquals(StopCause.LIMIT, session.snapshot.stopCause)
        val pcm = checkNotNull(session.captureReleased(token, true))
        assertEquals(640000, pcm.byteCount)
        assertEquals(0x34.toByte(), pcm.bytes[639998])
        assertEquals(0x12.toByte(), pcm.bytes[639999])
    }

    @Test
    fun exactCapacityAndOversizedSingleInputBothRespectLimit() {
        listOf(DictationSession.MAX_SAMPLES, DictationSession.MAX_SAMPLES + 1).forEach { size ->
            val session = capture()
            assertTrue(session.append(token, ShortArray(size) { 1 }, size))
            assertEquals(320000, session.snapshot.sampleCount)
            assertEquals(StopCause.LIMIT, session.snapshot.stopCause)
            assertEquals(640000, checkNotNull(session.captureReleased(token, true)).byteCount)
        }
    }

    @Test
    fun countMustFitInputAndInvalidPcmCannotBeReleased() {
        listOf(-1, 2).forEach { invalid ->
            val session = capture()
            assertFalse(session.append(token, shortArrayOf(123), invalid))
            assertEquals(DictationError.INVALID_PCM, session.snapshot.error)
            assertEquals(DictationPhase.FAILED, session.snapshot.phase)
            assertNull(session.captureReleased(token, true))
        }
    }

    @Test
    fun noCapturedSamplesFailForManualAndAutomaticCompletion() {
        val manual = capture()
        assertFalse(manual.finishCapture(token))
        assertEquals(DictationError.EMPTY_AUDIO, manual.snapshot.error)
        assertNull(manual.captureReleased(token, true))
        val clock = Clock()
        val limited = capture(clock)
        clock.now = 20000
        limited.tick()
        assertEquals(StopCause.LIMIT, limited.snapshot.stopCause)
        assertNull(limited.captureReleased(token, true))
        assertEquals(DictationError.EMPTY_AUDIO, limited.snapshot.error)
    }

    @Test
    fun releaseBarrierFailureNeverHandsPcmToDecoder() {
        val session = capture()
        session.append(token, shortArrayOf(123), 1)
        session.finishCapture(token)
        assertNull(session.captureReleased(token, false))
        assertEquals(DictationError.CLEANUP_ERROR, session.snapshot.error)
        assertNull(session.captureReleased(token, true))
        assertNull(session.complete(token, "Запомни ключи"))
        assertFalse(session.canPresent(token))
    }

    @Test
    fun staleTokensCannotChangeStateEvenWithInvalidArguments() {
        val session = DictationSession(token, Clock()::read)
        val initial = session.snapshot
        assertFalse(session.confirmRoute(token + 1))
        assertFalse(session.append(token + 1, shortArrayOf(), -1))
        assertFalse(session.finishCapture(token + 1))
        assertNull(session.captureReleased(token + 1, false))
        assertNull(session.complete(token + 1, "x".repeat(4097)))
        assertFalse(session.fail(token + 1, DictationError.ENGINE_ERROR))
        assertFalse(session.cancel(token + 1))
        assertFalse(session.canPresent(token + 1))
        assertEquals(initial, session.snapshot)
        session.confirmRoute(token)
        session.append(token, shortArrayOf(1), 1)
        session.finishCapture(token)
        assertNull(session.captureReleased(token + 1, true))
        assertEquals(DictationPhase.WAITING_FOR_RELEASE, session.snapshot.phase)
        assertNotNull(session.captureReleased(token, true))
        assertNull(session.complete(token + 1, "Стоп"))
        assertEquals(DictationPhase.DECODING, session.snapshot.phase)
        assertEquals(CommandIntent.Stop, checkNotNull(session.complete(token, "Стоп")).intent)
    }

    @Test
    fun decodeDeadlineStartsAtHandoffAndRejectsLateCallback() {
        val clock = Clock()
        val session = capture(clock)
        session.append(token, shortArrayOf(1), 1)
        session.finishCapture(token)
        clock.now = 100000
        assertNotNull(session.captureReleased(token, true))
        clock.now += 29999
        session.tick()
        assertEquals(DictationPhase.DECODING, session.snapshot.phase)
        clock.now++
        assertNull(session.complete(token, "Запомни ключи"))
        assertEquals(DictationError.DECODE_TIMEOUT, session.snapshot.error)
        assertFalse(session.canPresent(token))
    }

    @Test
    fun decodeWatchdogFailsWithoutNativeCallback() {
        val clock = Clock()
        val (session, _) = decoding(clock)
        clock.now = 30000
        session.tick()
        assertEquals(DictationError.DECODE_TIMEOUT, session.snapshot.error)
    }

    @Test
    fun blankAndExcessiveFinalTextsCannotProduceProposal() {
        listOf("", " \t\n").forEach { text ->
            val (session, _) = decoding()
            assertNull(session.complete(token, text))
            assertEquals(DictationError.NO_SPEECH, session.snapshot.error)
        }
        val (session, _) = decoding()
        assertNull(session.complete(token, "x".repeat(4097)))
        assertEquals(DictationError.TRANSCRIPT_LIMIT, session.snapshot.error)
    }

    @Test
    fun exactTranscriptLimitAndUnknownOrInvalidIntentAreDisplayOnlyProposals() {
        val cases = listOf(
            "x".repeat(4096) to CommandIntent.Unknown,
            "Нераспознанная команда" to CommandIntent.Unknown,
            "Запомни" to CommandIntent.Invalid(CommandError.MISSING_ARGUMENT),
            "Моя память найди в интернете ключи" to CommandIntent.SearchMemory("найди в интернете ключи"),
        )
        cases.forEach { (text, intent) ->
            val (session, _) = decoding()
            val result = checkNotNull(session.complete(token, text))
            assertEquals(text, result.text)
            assertEquals(intent, result.intent)
            assertTrue(session.canPresent(token))
        }
    }

    @Test
    fun cancellationAtEachPhaseIsIdempotentAndRejectsLaterWork() {
        val connecting = DictationSession(token, Clock()::read)
        val capturing = capture()
        val waiting = capture().also { it.append(token, shortArrayOf(123), 1); it.finishCapture(token) }
        val decoding = decoding().first
        val completed = decoding().first.also { it.complete(token, "Стоп") }
        listOf(connecting, capturing, waiting, decoding, completed).forEach { session ->
            assertTrue(session.cancel(token))
            assertFalse(session.cancel(token))
            session.tick()
            assertEquals(DictationPhase.CANCELLED, session.snapshot.phase)
            assertFalse(session.confirmRoute(token))
            assertFalse(session.append(token, shortArrayOf(123), 1))
            assertFalse(session.finishCapture(token))
            assertNull(session.captureReleased(token, true))
            assertNull(session.complete(token, "Запомни ключи"))
            assertFalse(session.canPresent(token))
            assertFalse(session.fail(token, DictationError.ENGINE_ERROR))
        }
    }

    @Test
    fun cancellationAndFailureNeverMutateHandedOffDecoderBuffer() {
        listOf(true, false).forEach { cancel ->
            val (session, pcm) = decoding()
            val expected = pcm.bytes.copyOf()
            if (cancel) session.cancel(token) else session.fail(token, DictationError.ENGINE_ERROR)
            assertArrayEquals(expected, pcm.bytes)
            pcm.bytes.fill(0)
            assertTrue(pcm.bytes.all { it == 0.toByte() })
            assertNull(session.captureReleased(token, true))
        }
    }

    @Test
    fun externalFailuresPreserveFirstErrorAndCompletedResultsCannotBeOverwritten() {
        val failed = capture()
        assertTrue(failed.fail(token, DictationError.ROUTE_LOST))
        assertFalse(failed.fail(token, DictationError.CAPTURE_ERROR))
        assertEquals(DictationError.ROUTE_LOST, failed.snapshot.error)
        failed.tick()
        assertEquals(DictationPhase.FAILED, failed.snapshot.phase)
        val completed = decoding().first
        completed.complete(token, "Стоп")
        assertFalse(completed.fail(token, DictationError.ENGINE_ERROR))
        assertTrue(completed.canPresent(token))
        assertTrue(completed.cancel(token))
        assertFalse(completed.canPresent(token))
    }

    @Test
    fun appendChecksDeadlineBeforeAcceptingMoreSamples() {
        val clock = Clock()
        val session = capture(clock)
        session.append(token, shortArrayOf(1), 1)
        clock.now = 20000
        assertFalse(session.append(token, shortArrayOf(2), 1))
        assertEquals(1, session.snapshot.sampleCount)
        assertEquals(StopCause.LIMIT, session.snapshot.stopCause)
    }
}
