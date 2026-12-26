package com.samantha.core

import org.junit.Assert.*
import org.junit.Test

class FullSpeechSessionTest {
    private class Clock(var now: Long = 0) { fun read() = now }
    private fun session(clock: Clock, text: String = "hello", token: Long = 7) =
        FullSpeechSession(token, (FullSpeechPolicy.prepare(text) as FullSpeechPreparation.Ready).plan, clock::read)
    private fun ready(s: FullSpeechSession): FullSpeechRequest {
        assertTrue(s.initialized(s.token, true))
        return checkNotNull(s.confirmRoute(s.token))
    }
    private fun speak(s: FullSpeechSession, request: FullSpeechRequest) {
        assertTrue(s.begin(s.token, request.utteranceId))
        assertTrue(s.started(s.token, request.utteranceId))
        assertTrue(s.done(s.token, request.utteranceId))
    }
    private fun error(s: FullSpeechSession, error: FullSpeechError) {
        assertEquals(SpeechPhase.STOPPING, s.snapshot.phase)
        assertEquals(error, s.snapshot.error)
    }

    @Test fun sequentialRequestsAreIssuedOnceAndNeedBeginAndStart() {
        val c = Clock(); val s = session(c, "x".repeat(1025))
        var r = ready(s)
        val ids = mutableSetOf<String>(); val output = StringBuilder()
        for (index in 0..2) {
            assertEquals(index, s.snapshot.chunkIndex)
            assertEquals(3, s.snapshot.chunkCount)
            assertTrue(ids.add(r.utteranceId)); output.append(r.text)
            assertNull(s.confirmRoute(7))
            assertFalse(s.done(7, r.utteranceId))
            assertTrue(s.begin(7, r.utteranceId)); assertFalse(s.begin(7, r.utteranceId))
            assertFalse(s.done(7, r.utteranceId))
            assertTrue(s.started(7, r.utteranceId)); assertFalse(s.started(7, r.utteranceId))
            assertTrue(s.done(7, r.utteranceId)); assertFalse(s.done(7, r.utteranceId))
            if (index < 2) r = checkNotNull(s.confirmRoute(7))
        }
        assertEquals("x".repeat(1025), output.toString())
        assertEquals(SpeechPhase.STOPPING, s.snapshot.phase)
        assertTrue(s.cleanupComplete(7, true, true))
        assertEquals(SpeechPhase.COMPLETED, s.snapshot.phase)
        assertFalse(s.cleanupComplete(7, true, true))
    }

    @Test fun staleTokensIdsAndUnissuedCallbacksDoNotAdvanceClock() {
        val c = Clock(); val s = session(c, "x".repeat(513)); val r = ready(s)
        c.now = 60000
        assertFalse(s.begin(8, r.utteranceId)); assertFalse(s.started(7, "foreign"))
        assertFalse(s.done(7, "foreign")); assertFalse(s.fail(7, "foreign", FullSpeechError.ENGINE_ERROR))
        assertNull(s.confirmRoute(8)); assertFalse(s.cancel(8)); assertFalse(s.initialized(8, false))
        assertFalse(s.fail(8, FullSpeechError.ACCESS_LOST)); assertFalse(s.cleanupComplete(8, true, true))
        assertEquals(SpeechPhase.SPEAKING, s.snapshot.phase)
        s.tick(); error(s, FullSpeechError.CHUNK_TIMEOUT)
    }

    @Test fun initializationAndRouteExpireAtEquality() {
        for (routing in listOf(false, true)) {
            val c = Clock(); val s = session(c)
            if (routing) assertTrue(s.initialized(7, true))
            c.now = 4999; s.tick()
            assertEquals(if (routing) SpeechPhase.CONNECTING else SpeechPhase.INITIALIZING, s.snapshot.phase)
            c.now = 5000; s.tick()
            error(s, if (routing) FullSpeechError.ROUTE_TIMEOUT else FullSpeechError.INIT_TIMEOUT)
        }
    }

    @Test fun unavailableVoiceAndControlFailuresRemainTyped() {
        val s = session(Clock()); assertFalse(s.initialized(7, false))
        error(s, FullSpeechError.VOICE_UNAVAILABLE)
        assertFalse(s.fail(7, FullSpeechError.INIT_ERROR))
        assertTrue(s.cleanupComplete(7, false, true))
        assertEquals(FullSpeechError.VOICE_UNAVAILABLE, s.snapshot.error)
        for (reason in FullSpeechError.entries) {
            val failing = session(Clock()); assertTrue(failing.fail(7, reason))
            error(failing, reason)
        }
    }

    @Test fun missingStartTimesOutAndCallbacksCannotExtendBudget() {
        val c = Clock(); val s = session(c); val r = ready(s)
        c.now = 59999; assertTrue(s.begin(7, r.utteranceId))
        assertFalse(s.done(7, r.utteranceId))
        c.now = 60000; assertFalse(s.started(7, r.utteranceId))
        error(s, FullSpeechError.CHUNK_TIMEOUT)
    }

    @Test fun pendingNextChunkStartsBudgetAtPriorDoneAndRouteDoesNotResetIt() {
        val c = Clock(); val s = session(c, "x".repeat(513)); val first = ready(s)
        c.now = 100; speak(s, first)
        assertFalse(s.begin(7, first.utteranceId))
        c.now = 60099; val second = checkNotNull(s.confirmRoute(7))
        assertFalse(s.fail(7, second.utteranceId, FullSpeechError.ENGINE_ERROR))
        c.now = 60100; assertFalse(s.begin(7, second.utteranceId))
        error(s, FullSpeechError.CHUNK_TIMEOUT)
    }

    @Test fun wholeDeadlineHasPriorityOverPhaseDeadline() {
        val c = Clock(); val s = session(c)
        c.now = 1200000; assertFalse(s.initialized(7, true))
        error(s, FullSpeechError.TOTAL_TIMEOUT)
    }

    @Test fun wholeBudgetIncludesAllChunksAndCompletionGetsOwnCleanupBudget() {
        val c = Clock(); val s = session(c, "x".repeat(512 * 21)); var r = ready(s)
        for (index in 0 until 20) {
            c.now += 59900; speak(s, r); r = checkNotNull(s.confirmRoute(7))
        }
        c.now = 1199999; speak(s, r)
        c.now = 1204000; s.tick()
        assertEquals(SpeechPhase.STOPPING, s.snapshot.phase)
        assertTrue(s.cleanupComplete(7, true, true))
        assertEquals(SpeechPhase.COMPLETED, s.snapshot.phase)
    }

    @Test fun cleanupAtDeadlineIsStickyAndLateSuccessCannotRecover() {
        val c = Clock(); val s = session(c); val r = ready(s); speak(s, r)
        c.now = 5000
        assertFalse(s.cleanupComplete(7, true, true))
        assertEquals(SpeechPhase.FAILED, s.snapshot.phase)
        assertEquals(FullSpeechError.CLEANUP_ERROR, s.snapshot.error)
        assertFalse(s.cleanupComplete(7, true, true)); c.now = 9000000; s.tick()
        assertEquals(FullSpeechError.CLEANUP_ERROR, s.snapshot.error)
    }

    @Test fun cleanupRequiresReleaseAndStopAfterAnyNativeAttempt() {
        val before = session(Clock()); assertTrue(before.cancel(7))
        assertTrue(before.cleanupComplete(7, false, true)); assertEquals(SpeechPhase.CANCELLED, before.snapshot.phase)
        val release = session(Clock()); assertTrue(release.cancel(7))
        assertTrue(release.cleanupComplete(7, true, false)); assertEquals(FullSpeechError.CLEANUP_ERROR, release.snapshot.error)
        val after = session(Clock(), "x".repeat(513)); speak(after, ready(after))
        assertTrue(after.cancel(7)); assertTrue(after.cleanupComplete(7, false, true))
        assertEquals(FullSpeechError.CLEANUP_ERROR, after.snapshot.error)
    }

    @Test fun cancelAndFailureVetoPendingSuccessWithoutExtendingCleanupDeadline() {
        for (cancel in listOf(false, true)) {
            val c = Clock(); val s = session(c); val r = ready(s); speak(s, r)
            c.now = 4999
            if (cancel) assertTrue(s.cancel(7)) else assertTrue(s.fail(7, r.utteranceId, FullSpeechError.FOCUS_LOST))
            assertNull(s.confirmRoute(7)); assertFalse(s.done(7, r.utteranceId))
            c.now = 5000; s.tick()
            assertEquals(FullSpeechError.CLEANUP_ERROR, s.snapshot.error)
        }
    }

    @Test fun cancelAtEveryActiveBoundaryBlocksRemainingTextAndLateCallbacks() {
        for (stage in 0..4) {
            val c = Clock(); val s = session(c, "x".repeat(513)); var r: FullSpeechRequest? = null
            if (stage >= 1) assertTrue(s.initialized(7, true))
            if (stage >= 2) r = checkNotNull(s.confirmRoute(7))
            if (stage >= 3) assertTrue(s.begin(7, checkNotNull(r).utteranceId))
            if (stage >= 4) {
                assertTrue(s.started(7, checkNotNull(r).utteranceId)); assertTrue(s.done(7, r.utteranceId))
            }
            assertTrue(s.cancel(7)); assertFalse(s.cancel(7)); assertNull(s.confirmRoute(7))
            if (r != null) {
                assertFalse(s.started(7, r.utteranceId)); assertFalse(s.done(7, r.utteranceId))
                assertFalse(s.fail(7, r.utteranceId, FullSpeechError.ENGINE_ERROR))
            }
            assertTrue(s.cleanupComplete(7, true, true)); assertEquals(SpeechPhase.CANCELLED, s.snapshot.phase)
        }
    }
}
