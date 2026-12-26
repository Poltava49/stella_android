package com.samantha.core

import org.junit.Assert.*
import org.junit.Test

/** Independent fixed oracles for CASE-001..010; no Android/native speech or mirrored splitter. */
class FullSpeechIndependentTest {
    private class Clock(var now: Long = 0) { fun read() = now }
    private fun plan(text: String): FullSpeechPlan =
        (FullSpeechPolicy.prepare(text) as FullSpeechPreparation.Ready).plan
    private fun session(clock: Clock, text: String = "x", token: Long = 71) =
        FullSpeechSession(token, plan(text), clock::read)
    private fun issue(s: FullSpeechSession, token: Long = 71): FullSpeechRequest {
        assertTrue(s.initialized(token, true))
        return checkNotNull(s.confirmRoute(token))
    }
    private fun play(s: FullSpeechSession, r: FullSpeechRequest, token: Long = 71) {
        assertTrue(s.begin(token, r.utteranceId))
        assertTrue(s.started(token, r.utteranceId))
        assertTrue(s.done(token, r.utteranceId))
    }
    private fun rejected(text: String, error: FullSpeechError) {
        assertEquals(error, (FullSpeechPolicy.prepare(text) as FullSpeechPreparation.Rejected).error)
    }

    @Test fun exactFixedChunksAndWhitespaceArePreserved() {
        val first = " a\n" + "я".repeat(509)
        val text = first + "\tконец "
        assertEquals(listOf(first, "\tконец "), plan(text).chunks)
        assertEquals(listOf("a".repeat(512), "a"), plan("a".repeat(513)).chunks)
        assertEquals(listOf("н".repeat(512)), plan("н".repeat(512)).chunks)
    }

    @Test fun surrogatePairCrossingEdgeRemainsWhole() {
        val text = "a".repeat(511) + "\uD83D\uDE00" + "z"
        assertEquals(listOf("a".repeat(511), "\uD83D\uDE00z"), plan(text).chunks)
        assertEquals(text, plan(text).chunks.joinToString(""))
    }

    @Test fun exactByteAndUnitMaximumAndBothOverflows() {
        val maximum = "a".repeat(65536)
        assertEquals(128, plan(maximum).chunks.size)
        assertEquals(maximum, plan(maximum).chunks.joinToString(""))
        val cyrillic = "я".repeat(32768)
        assertEquals(65536, cyrillic.toByteArray(Charsets.UTF_8).size)
        assertEquals(cyrillic, plan(cyrillic).chunks.joinToString(""))
        rejected("a".repeat(65537), FullSpeechError.TEXT_LIMIT)
        rejected(cyrillic + "x", FullSpeechError.TEXT_LIMIT)
        assertEquals("н".repeat(4000), plan("н".repeat(4000)).chunks.joinToString(""))
    }

    @Test fun blankAndMalformedUtf16NeverBecomeReady() {
        for (text in listOf("", " \t\r\n", "\uD800", "\uDC00", "ok\uD800x", "x\uDC00ok")) {
            rejected(text, FullSpeechError.INVALID_TEXT)
        }
    }

    @Test fun planCannotBeMutatedThroughExposedListAndDoesNotPrintText() {
        val text = "PRIVATE_SYNTHETIC_49_not_for_metadata"
        val p = plan(text)
        try { (p.chunks as MutableList<String>)[0] = "replacement" } catch (_: UnsupportedOperationException) {
            // Either immutable exposure or a defensive mutable copy is acceptable.
        } catch (_: ClassCastException) { }
        assertEquals(text, p.chunks.joinToString(""))
        assertFalse(p.toString().contains(text))
        assertFalse(FullSpeechRequest(text, "safe-id").toString().contains(text))
    }

    @Test fun doneRequiresBeginAndStartAndCannotDuplicateAdvance() {
        val s = session(Clock(), "x".repeat(513))
        val r = issue(s)
        assertNull(s.confirmRoute(71))
        assertFalse(s.done(71, r.utteranceId))
        assertTrue(s.begin(71, r.utteranceId))
        assertFalse(s.begin(71, r.utteranceId))
        assertFalse(s.done(71, r.utteranceId))
        assertTrue(s.started(71, r.utteranceId))
        assertFalse(s.started(71, r.utteranceId))
        assertTrue(s.done(71, r.utteranceId))
        assertEquals(SpeechPhase.SPEAKING, s.snapshot.phase)
        assertEquals(1, s.snapshot.chunkIndex)
        assertFalse(s.done(71, r.utteranceId))
        val next = checkNotNull(s.confirmRoute(71))
        assertNotEquals(r.utteranceId, next.utteranceId)
        assertEquals("x", next.text)
        assertNull(s.confirmRoute(71))
        play(s, next)
        assertEquals(SpeechPhase.STOPPING, s.snapshot.phase)
        assertTrue(s.cleanupComplete(71, true, true))
        assertEquals(SpeechPhase.COMPLETED, s.snapshot.phase)
    }

    @Test fun wrongIdentityNeverAdvancesCurrentSession() {
        val s = session(Clock())
        assertFalse(s.initialized(72, true))
        val r = issue(s)
        val before = s.snapshot
        assertFalse(s.begin(72, r.utteranceId))
        assertFalse(s.started(71, "other"))
        assertFalse(s.done(72, r.utteranceId))
        assertFalse(s.fail(71, "other", FullSpeechError.ENGINE_ERROR))
        assertFalse(s.cancel(72))
        assertFalse(s.cleanupComplete(72, true, true))
        assertEquals(before, s.snapshot)
    }

    @Test fun initializationAndRouteExpireExactlyAtFiveSeconds() {
        val c = Clock(); val s = session(c)
        c.now = 4999; s.tick(); assertEquals(SpeechPhase.INITIALIZING, s.snapshot.phase)
        c.now = 5000; s.tick(); assertEquals(FullSpeechError.INIT_TIMEOUT, s.snapshot.error)
        val d = Clock(); val t = session(d)
        d.now = 4999; assertTrue(t.initialized(71, true))
        d.now = 9998; t.tick(); assertEquals(SpeechPhase.CONNECTING, t.snapshot.phase)
        d.now = 9999; assertNull(t.confirmRoute(71))
        assertEquals(FullSpeechError.ROUTE_TIMEOUT, t.snapshot.error)
    }

    @Test fun startDoesNotExtendFirstChunkDeadline() {
        val c = Clock(); val s = session(c); val r = issue(s)
        assertTrue(s.begin(71, r.utteranceId))
        c.now = 59999; assertTrue(s.started(71, r.utteranceId))
        c.now = 60000; assertFalse(s.done(71, r.utteranceId))
        assertEquals(FullSpeechError.CHUNK_TIMEOUT, s.snapshot.error)
    }

    @Test fun pendingChunkClockStartsAtPrecedingDoneNotRoute() {
        val c = Clock(); val s = session(c, "x".repeat(513)); val r = issue(s)
        c.now = 100; play(s, r)
        c.now = 60099; s.tick(); assertEquals(SpeechPhase.SPEAKING, s.snapshot.phase)
        c.now = 60100; assertNull(s.confirmRoute(71))
        assertEquals(FullSpeechError.CHUNK_TIMEOUT, s.snapshot.error)
    }

    @Test fun wholeDeadlineWinsTieAndIncludesAllProgress() {
        val c = Clock(); val s = session(c, "a".repeat(65536)); var r = issue(s)
        for (i in 0 until 19) {
            c.now = (i + 1) * 59000L
            play(s, r)
            r = checkNotNull(s.confirmRoute(71))
        }
        // Next chunk starts at1121000; keep its deadline alive until1180000.
        c.now = 1180000; play(s, r)
        r = checkNotNull(s.confirmRoute(71))
        assertTrue(s.begin(71, r.utteranceId)); assertTrue(s.started(71, r.utteranceId))
        c.now = 1199999; s.tick(); assertEquals(SpeechPhase.SPEAKING, s.snapshot.phase)
        c.now = 1200000; assertFalse(s.done(71, r.utteranceId))
        assertEquals(FullSpeechError.TOTAL_TIMEOUT, s.snapshot.error)
    }

    @Test fun wholeDeadlineHasPriorityEvenWhenPhaseHasAlreadyExpired() {
        val c = Clock(); val s = session(c)
        c.now = 1200000; assertFalse(s.initialized(71, true))
        assertEquals(FullSpeechError.TOTAL_TIMEOUT, s.snapshot.error)
    }

    @Test fun cleanupExactBoundaryCannotBeClearedByLateSuccess() {
        val c = Clock(); val s = session(c); play(s, issue(s))
        c.now = 4999; s.tick(); assertEquals(SpeechPhase.STOPPING, s.snapshot.phase)
        c.now = 5000; s.cleanupComplete(71, true, true)
        assertEquals(SpeechPhase.FAILED, s.snapshot.phase)
        assertEquals(FullSpeechError.CLEANUP_ERROR, s.snapshot.error)
        s.cleanupComplete(71, true, true)
        assertEquals(SpeechPhase.FAILED, s.snapshot.phase)
    }

    @Test fun cancellationDiscardsPendingChunksAndLateCompletion() {
        val s = session(Clock(), "a".repeat(513)); val r = issue(s)
        assertTrue(s.begin(71, r.utteranceId)); assertTrue(s.started(71, r.utteranceId))
        assertTrue(s.cancel(71)); assertFalse(s.done(71, r.utteranceId))
        assertNull(s.confirmRoute(71)); assertTrue(s.cleanupComplete(71, true, true))
        assertEquals(SpeechPhase.CANCELLED, s.snapshot.phase)
    }

    @Test fun cleanupStopFailureDistinguishesUnsentFromAttemptedText() {
        val unsent = session(Clock()); unsent.cancel(71)
        unsent.cleanupComplete(71, false, true)
        assertEquals(SpeechPhase.CANCELLED, unsent.snapshot.phase)
        val sent = session(Clock()); val r = issue(sent)
        assertTrue(sent.begin(71, r.utteranceId)); sent.cancel(71)
        sent.cleanupComplete(71, false, true)
        assertEquals(FullSpeechError.CLEANUP_ERROR, sent.snapshot.error)
    }
    @Test fun finalDoneBeforeWholeBoundaryCanCleanUpAfterWholeBoundary() {
        val clock = Clock(); val s = session(clock, "a".repeat(21 * 512)); var r = issue(s)
        repeat(20) { index ->
            clock.now = (index + 1) * 59999L
            play(s, r); r = checkNotNull(s.confirmRoute(71))
        }
        clock.now = 1199999; play(s, r)
        assertEquals(SpeechPhase.STOPPING, s.snapshot.phase)
        clock.now = 1204998
        assertTrue(s.cleanupComplete(71, true, true))
        assertEquals(SpeechPhase.COMPLETED, s.snapshot.phase)
        assertNull(s.snapshot.error)
    }

    @Test fun stopAfterFinalDoneVetoesPendingSuccessBeforeCleanup() {
        val s = session(Clock()); play(s, issue(s))
        assertEquals(SpeechPhase.STOPPING, s.snapshot.phase)
        assertTrue(s.cancel(71))
        assertTrue(s.cleanupComplete(71, true, true))
        assertEquals(SpeechPhase.CANCELLED, s.snapshot.phase)
    }

}
