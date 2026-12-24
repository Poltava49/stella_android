package com.samantha.core

import org.junit.Assert.*
import org.junit.Test

class SpeechSessionTest {
    private class Clock(var now: Long = 0) {
        fun read() = now
    }

    /** Protocol-only consumer: it has no Android/native speech engine or audio output. */
    private class FakeTtsDriver {
        val requests = mutableListOf<SpeechRequest>()
        fun send(session: SpeechSession, request: SpeechRequest): Boolean {
            if (!session.begin(session.token, request.utteranceId)) return false
            requests.add(request)
            return true
        }
    }

    private val token = 7L

    private fun connecting(clock: Clock = Clock(), message: SpeechMessage = SpeechMessage.Saved) =
        SpeechSession(token, message, clock::read).also { assertTrue(it.initialized(token, true)) }

    private fun speaking(clock: Clock = Clock()): Pair<SpeechSession, SpeechRequest> {
        val session = connecting(clock)
        return session to checkNotNull(session.confirmRoute(token))
    }

    @Test
    fun onlyTypedMessagesAreAcceptedAndSearchCountBoundariesAreInclusive() {
        listOf(SpeechMessage.Saved, SpeechMessage.SearchCount(0), SpeechMessage.SearchCount(100)).forEach { message ->
            val clock = Clock()
            val session = SpeechSession(token, message, clock::read)
            assertEquals(SpeechSnapshot(SpeechPhase.INITIALIZING, null), session.snapshot)
            assertNull(session.confirmRoute(token))
            assertFalse(session.begin(token, session.utteranceId))
            assertTrue(session.initialized(token, true))
            val request = checkNotNull(session.confirmRoute(token))
            assertEquals(message, request.message)
            assertEquals(session.utteranceId, request.utteranceId)
        }
    }

    @Test
    fun invalidSearchCountFailsBeforeAnyDriverRequestOrCleanup() {
        listOf(-1, 101, Int.MIN_VALUE, Int.MAX_VALUE).forEach { count ->
            val session = SpeechSession(token, SpeechMessage.SearchCount(count), Clock()::read)
            assertEquals(SpeechSnapshot(SpeechPhase.FAILED, SpeechError.INVALID_MESSAGE), session.snapshot)
            assertFalse(session.initialized(token, true))
            assertNull(session.confirmRoute(token))
            assertFalse(session.begin(token, session.utteranceId))
            assertFalse(session.started(token, session.utteranceId))
            assertFalse(session.done(token, session.utteranceId))
            assertFalse(session.cancel(token))
            assertFalse(session.fail(token, SpeechError.ENGINE_ERROR))
            assertFalse(session.cleanupComplete(token, true))
            session.tick()
            assertEquals(SpeechError.INVALID_MESSAGE, session.snapshot.error)
        }
    }

    @Test
    fun oneHandoffAndOneBeginAreRequiredBeforeAnyUtteranceCallback() {
        val (session, request) = speaking()
        val fake = FakeTtsDriver()
        assertFalse(session.started(token, request.utteranceId))
        assertFalse(session.done(token, request.utteranceId))
        assertFalse(session.fail(token, request.utteranceId, SpeechError.ENGINE_ERROR))
        assertNull(session.confirmRoute(token))
        assertTrue(fake.send(session, request))
        assertFalse(fake.send(session, request))
        assertEquals(listOf(request), fake.requests)
        assertTrue(session.started(token, request.utteranceId))
        assertFalse(session.started(token, request.utteranceId))
        assertTrue(session.done(token, request.utteranceId))
        assertFalse(session.done(token, request.utteranceId))
        assertEquals(SpeechSnapshot(SpeechPhase.STOPPING, null), session.snapshot)
        assertTrue(session.cleanupComplete(token, true))
        assertEquals(SpeechSnapshot(SpeechPhase.COMPLETED, null), session.snapshot)
        assertFalse(session.cleanupComplete(token, true))
        assertFalse(session.cancel(token))
        assertFalse(session.fail(token, SpeechError.ENGINE_ERROR))
        assertFalse(session.begin(token, request.utteranceId))
    }

    @Test
    fun doneDoesNotRequireAnOnStartCallbackOnceNativeAttemptHasBegun() {
        val (session, request) = speaking()
        assertTrue(session.begin(token, request.utteranceId))
        assertTrue(session.done(token, request.utteranceId))
        assertTrue(session.cleanupComplete(token, true))
        assertEquals(SpeechPhase.COMPLETED, session.snapshot.phase)
    }

    @Test
    fun initializationHasAnExactFiveSecondDeadline() {
        val clock = Clock(100)
        val session = SpeechSession(token, SpeechMessage.Saved, clock::read)
        clock.now = 5099
        session.tick()
        assertEquals(SpeechPhase.INITIALIZING, session.snapshot.phase)
        clock.now++
        assertFalse(session.initialized(token, true))
        assertEquals(SpeechSnapshot(SpeechPhase.STOPPING, SpeechError.INIT_TIMEOUT), session.snapshot)
        assertTrue(session.cleanupComplete(token, true))
        assertEquals(SpeechSnapshot(SpeechPhase.FAILED, SpeechError.INIT_TIMEOUT), session.snapshot)
    }

    @Test
    fun routeGetsItsOwnFiveSecondsAfterSuccessfulInitialization() {
        val clock = Clock()
        val session = SpeechSession(token, SpeechMessage.Saved, clock::read)
        clock.now = 4999
        assertTrue(session.initialized(token, true))
        clock.now = 9998
        session.tick()
        assertEquals(SpeechPhase.CONNECTING, session.snapshot.phase)
        clock.now++
        assertNull(session.confirmRoute(token))
        assertEquals(SpeechSnapshot(SpeechPhase.STOPPING, SpeechError.ROUTE_TIMEOUT), session.snapshot)
        assertTrue(session.cleanupComplete(token, true))
        assertEquals(SpeechError.ROUTE_TIMEOUT, session.snapshot.error)
    }

    @Test
    fun initializationAndRouteWatchdogsDoNotNeedNativeCallbacks() {
        val initClock = Clock()
        val init = SpeechSession(token, SpeechMessage.Saved, initClock::read)
        initClock.now = 5000
        init.tick()
        assertEquals(SpeechError.INIT_TIMEOUT, init.snapshot.error)
        val routeClock = Clock()
        val route = connecting(routeClock)
        routeClock.now = 5000
        route.tick()
        assertEquals(SpeechError.ROUTE_TIMEOUT, route.snapshot.error)
    }

    @Test
    fun missingOfflineVoiceStopsWithoutARequestAndRequiresCleanup() {
        val session = SpeechSession(token, SpeechMessage.Saved, Clock()::read)
        assertFalse(session.initialized(token, false))
        assertEquals(SpeechSnapshot(SpeechPhase.STOPPING, SpeechError.VOICE_UNAVAILABLE), session.snapshot)
        assertFalse(session.initialized(token, true))
        assertNull(session.confirmRoute(token))
        assertTrue(session.cleanupComplete(token, true))
        assertEquals(SpeechSnapshot(SpeechPhase.FAILED, SpeechError.VOICE_UNAVAILABLE), session.snapshot)
    }

    @Test
    fun setupAndRuntimeFailuresAllRequireCleanupAndNeverResume() {
        val reasons = listOf(SpeechError.INIT_ERROR, SpeechError.ROUTE_REJECTED, SpeechError.ROUTE_LOST,
            SpeechError.FOCUS_LOST, SpeechError.ACCESS_LOST, SpeechError.ENGINE_ERROR)
        reasons.forEach { reason ->
            val session = connecting()
            assertTrue(session.fail(token, reason))
            assertEquals(SpeechSnapshot(SpeechPhase.STOPPING, reason), session.snapshot)
            assertFalse(session.fail(token, SpeechError.ENGINE_ERROR))
            assertFalse(session.cancel(token))
            assertNull(session.confirmRoute(token))
            assertTrue(session.cleanupComplete(token, true))
            assertEquals(SpeechSnapshot(SpeechPhase.FAILED, reason), session.snapshot)
        }
    }

    @Test
    fun sixtySecondDeadlineStartsWhenRequestIsIssuedAndOnStartCannotResetIt() {
        val clock = Clock()
        val (session, request) = speaking(clock)
        clock.now = 59999
        assertTrue(session.begin(token, request.utteranceId))
        assertTrue(session.started(token, request.utteranceId))
        clock.now = 60000
        assertFalse(session.done(token, request.utteranceId))
        assertEquals(SpeechSnapshot(SpeechPhase.STOPPING, SpeechError.PLAYBACK_TIMEOUT), session.snapshot)
        assertTrue(session.cleanupComplete(token, true))
        assertEquals(SpeechSnapshot(SpeechPhase.FAILED, SpeechError.PLAYBACK_TIMEOUT), session.snapshot)
    }

    @Test
    fun queueDelayAndMissingOnStartStillCannotExceedPlaybackDeadline() {
        val clock = Clock()
        val (session, request) = speaking(clock)
        clock.now = 60000
        val fake = FakeTtsDriver()
        assertFalse(fake.send(session, request))
        assertTrue(fake.requests.isEmpty())
        assertEquals(SpeechError.PLAYBACK_TIMEOUT, session.snapshot.error)
        val otherClock = Clock()
        val (other, second) = speaking(otherClock)
        other.begin(token, second.utteranceId)
        otherClock.now = 60000
        other.tick()
        assertFalse(other.started(token, second.utteranceId))
        assertEquals(SpeechError.PLAYBACK_TIMEOUT, other.snapshot.error)
    }

    @Test
    fun cancellationBeforeSendDiscardsHandoffAndAllLateCallbacks() {
        val (session, request) = speaking()
        val fake = FakeTtsDriver()
        assertTrue(session.cancel(token))
        assertFalse(fake.send(session, request))
        assertTrue(fake.requests.isEmpty())
        assertFalse(session.initialized(token, true))
        assertNull(session.confirmRoute(token))
        assertFalse(session.started(token, request.utteranceId))
        assertFalse(session.done(token, request.utteranceId))
        assertFalse(session.fail(token, SpeechError.ENGINE_ERROR))
        assertFalse(session.cancel(token))
        assertTrue(session.cleanupComplete(token, true))
        assertEquals(SpeechSnapshot(SpeechPhase.CANCELLED, null), session.snapshot)
        assertFalse(session.cancel(token))
        assertFalse(session.cleanupComplete(token, true))
    }

    @Test
    fun cancellationDuringInitRouteAndActivePlaybackHasNoLateSuccess() {
        val init = SpeechSession(token, SpeechMessage.Saved, Clock()::read)
        val route = connecting()
        val (playing, request) = speaking()
        playing.begin(token, request.utteranceId)
        listOf(init, route, playing).forEach { session ->
            assertTrue(session.cancel(token))
            assertEquals(SpeechPhase.STOPPING, session.snapshot.phase)
            assertFalse(session.done(token, session.utteranceId))
            assertTrue(session.cleanupComplete(token, true))
            assertEquals(SpeechPhase.CANCELLED, session.snapshot.phase)
        }
    }

    @Test
    fun cancellationCanVetoDoneBeforeCleanupAcknowledgement() {
        val (session, request) = speaking()
        session.begin(token, request.utteranceId)
        session.done(token, request.utteranceId)
        assertTrue(session.cancel(token))
        assertFalse(session.cancel(token))
        assertFalse(session.fail(token, request.utteranceId, SpeechError.ENGINE_ERROR))
        assertTrue(session.cleanupComplete(token, true))
        assertEquals(SpeechSnapshot(SpeechPhase.CANCELLED, null), session.snapshot)
    }

    @Test
    fun errorBeforeCleanupCanInvalidateDoneAndPreservesTheFirstFailure() {
        val (session, request) = speaking()
        session.begin(token, request.utteranceId)
        session.done(token, request.utteranceId)
        assertTrue(session.fail(token, request.utteranceId, SpeechError.ENGINE_ERROR))
        assertFalse(session.fail(token, SpeechError.ROUTE_LOST))
        assertFalse(session.cancel(token))
        assertTrue(session.cleanupComplete(token, true))
        assertEquals(SpeechSnapshot(SpeechPhase.FAILED, SpeechError.ENGINE_ERROR), session.snapshot)
    }

    @Test
    fun cleanupBarrierRejectsEarlyAckAndFailureIsNeverACompletedOrCancelledResult() {
        val session = connecting()
        assertFalse(session.cleanupComplete(token, true))
        assertEquals(SpeechPhase.CONNECTING, session.snapshot.phase)
        session.cancel(token)
        assertFalse(session.cleanupComplete(token + 1, true))
        assertEquals(SpeechPhase.STOPPING, session.snapshot.phase)
        assertTrue(session.cleanupComplete(token, false))
        assertEquals(SpeechSnapshot(SpeechPhase.FAILED, SpeechError.CLEANUP_ERROR), session.snapshot)
        session.tick()
        assertFalse(session.cleanupComplete(token, true))
        assertFalse(session.fail(token, SpeechError.ENGINE_ERROR))
        assertFalse(session.cancel(token))
        assertEquals(SpeechError.CLEANUP_ERROR, session.snapshot.error)
    }

    @Test
    fun staleTokenAndUtteranceIdCannotMutateCurrentStateOrAdvanceItsClock() {
        val clock = Clock()
        val session = SpeechSession(token, SpeechMessage.Saved, clock::read)
        val initial = session.snapshot
        clock.now = 100000
        assertFalse(session.initialized(token + 1, true))
        assertNull(session.confirmRoute(token + 1))
        assertFalse(session.begin(token + 1, session.utteranceId))
        assertFalse(session.started(token + 1, session.utteranceId))
        assertFalse(session.done(token + 1, session.utteranceId))
        assertFalse(session.fail(token + 1, SpeechError.ENGINE_ERROR))
        assertFalse(session.fail(token + 1, session.utteranceId, SpeechError.ENGINE_ERROR))
        assertFalse(session.cancel(token + 1))
        assertFalse(session.cleanupComplete(token + 1, true))
        assertEquals(initial, session.snapshot)
        clock.now = 0
        session.initialized(token, true)
        val request = checkNotNull(session.confirmRoute(token))
        val before = session.snapshot
        clock.now = 100000
        assertFalse(session.begin(token, "other"))
        assertFalse(session.started(token, "other"))
        assertFalse(session.done(token, "other"))
        assertFalse(session.fail(token, "other", SpeechError.ENGINE_ERROR))
        assertEquals(before, session.snapshot)
        clock.now = 0
        assertTrue(session.begin(token, request.utteranceId))
        assertFalse(session.fail(token, "other", SpeechError.ENGINE_ERROR))
        assertEquals(before, session.snapshot)
    }

    @Test
    fun tokenCreatesADistinctUtteranceIdentityAndTerminalWatchdogIsInert() {
        val one = SpeechSession(1, SpeechMessage.Saved) { 0 }
        val two = SpeechSession(2, SpeechMessage.Saved) { 0 }
        assertNotEquals(one.utteranceId, two.utteranceId)
        val clock = Clock()
        val (completed, request) = speaking(clock)
        completed.begin(token, request.utteranceId)
        completed.done(token, request.utteranceId)
        completed.cleanupComplete(token, true)
        clock.now = 1000000
        completed.tick()
        assertEquals(SpeechSnapshot(SpeechPhase.COMPLETED, null), completed.snapshot)
    }
    @Test
    fun failedStopBeforeNativeBeginDoesNotReplaceTheInitializationFailure() {
        val session = SpeechSession(token, SpeechMessage.Saved) { 0 }
        assertFalse(session.initialized(token, false))
        assertTrue(session.cleanupComplete(token, stopSucceeded = false, resourcesReleased = true))
        assertEquals(SpeechSnapshot(SpeechPhase.FAILED, SpeechError.VOICE_UNAVAILABLE), session.snapshot)
    }

    @Test
    fun failedStopAfterNativeBeginRequiresQuarantine() {
        val (session, request) = speaking()
        assertTrue(session.begin(token, request.utteranceId))
        assertTrue(session.cancel(token))
        assertTrue(session.cleanupComplete(token, stopSucceeded = false, resourcesReleased = true))
        assertEquals(SpeechSnapshot(SpeechPhase.FAILED, SpeechError.CLEANUP_ERROR), session.snapshot)
    }

    @Test
    fun failedResourceReleaseRequiresQuarantineBeforeAndAfterNativeBegin() {
        listOf(false, true).forEach { begin ->
            listOf(false, true).forEach { stopSucceeded ->
                val (session, request) = speaking()
                assertFalse(session.cleanupComplete(token, stopSucceeded, resourcesReleased = false))
                if (begin) assertTrue(session.begin(token, request.utteranceId))
                assertTrue(session.cancel(token))
                assertFalse(session.cleanupComplete(token + 1, stopSucceeded, resourcesReleased = false))
                assertEquals(SpeechPhase.STOPPING, session.snapshot.phase)
                assertTrue(session.cleanupComplete(token, stopSucceeded, resourcesReleased = false))
                assertEquals(SpeechSnapshot(SpeechPhase.FAILED, SpeechError.CLEANUP_ERROR), session.snapshot)
            }
        }
    }

}
