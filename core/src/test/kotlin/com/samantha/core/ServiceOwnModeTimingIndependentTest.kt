package com.samantha.core

import org.junit.Assert.*
import org.junit.Test

/** Actual core owners and frozen timing APIs; no platform or capability substitutes. */
class ServiceOwnModeTimingIndependentTest {
    private class Clock(var now: Long) {
        var reads = 0
        var denyReads = false
        fun read(): Long {
            check(!denyReads) { "Timing getter must not sample a new clock" }
            reads++
            return now
        }
    }
    private fun speech(clock: Clock, text: String = "hello") = FullSpeechSession(
        73L, (FullSpeechPolicy.prepare(text) as FullSpeechPreparation.Ready).plan, clock::read,
    )

    @Test fun audioTimingIsImmutableAndPureWhenClockCannotReturn() {
        val clock = Clock(125L)
        val session = AudioSession(clock::read)
        session.start(true, 7, setOf(7))
        val connecting = session.timing()
        clock.now = 925L
        session.confirmRoute(7, true)
        val capturing = session.timing()
        val reads = clock.reads
        clock.denyReads = true
        repeat(3) {
            assertEquals(AudioSession.State.Capturing, session.timing().state)
            assertEquals(925L, session.timing().startedAtMs)
        }
        assertEquals(reads, clock.reads)
        assertEquals(AudioSession.State.Connecting, connecting.state)
        assertEquals(125L, connecting.startedAtMs)
        session.stop()
        assertEquals(AudioSession.State.Idle, session.timing().state)
        assertEquals(AudioSession.State.Capturing, capturing.state)
    }

    @Test fun observedAudioSetupDoesNotRenewOriginalRouteAnchor() {
        val clock = Clock(300L)
        val session = AudioSession(clock::read)
        session.start(true, 7, setOf(7))
        clock.now = 5_299L
        repeat(3) { assertEquals(300L, session.timing().startedAtMs) }
        session.start(true, 8, setOf(8))
        session.tick()
        assertEquals(AudioSession.State.Connecting, session.timing().state)
        clock.now = 5_300L
        session.confirmRoute(7, true)
        assertEquals(AudioSession.State.Error, session.timing().state)
        assertEquals("Route timeout", session.error)
        assertEquals(300L, session.timing().startedAtMs)
    }

    @Test fun confirmedAudioKeepsCaptureAnchorBeyondOldSetupDeadline() {
        val clock = Clock(100L)
        val session = AudioSession(clock::read)
        session.start(true, 7, setOf(7))
        clock.now = 4_100L
        session.confirmRoute(7, true)
        clock.now = 604_099L
        session.confirmRoute(7, true)
        assertEquals(AudioSession.State.Capturing, session.timing().state)
        assertEquals(4_100L, session.timing().startedAtMs)
        clock.now = 604_100L
        session.tick()
        assertEquals("Session timeout", session.error)
        assertEquals(4_100L, session.timing().startedAtMs)
    }

    @Test fun speechTimingRetainsCreationAndExactPhaseWithoutClockOrMutableView() {
        val clock = Clock(200L)
        val session = speech(clock)
        val initializing = session.timing()
        clock.now = 700L
        assertTrue(session.initialized(73L, true))
        val connecting = session.timing()
        clock.now = 900L
        assertNotNull(session.confirmRoute(73L))
        val reads = clock.reads
        clock.denyReads = true
        repeat(3) {
            val observed = session.timing()
            assertEquals(200L, observed.createdAtMs)
            assertEquals(900L, observed.phaseStartedAtMs)
            assertEquals(SpeechPhase.SPEAKING, observed.phase)
        }
        assertEquals(reads, clock.reads)
        assertEquals(SpeechPhase.INITIALIZING, initializing.phase)
        assertEquals(200L, initializing.phaseStartedAtMs)
        assertEquals(SpeechPhase.CONNECTING, connecting.phase)
        assertEquals(700L, connecting.phaseStartedAtMs)
    }

    @Test fun speechObservationAndForeignCallbacksCannotExtendRouteOrCleanup() {
        val clock = Clock(100L)
        val session = speech(clock)
        clock.now = 600L
        assertTrue(session.initialized(73L, true))
        clock.now = 5_599L
        repeat(3) { assertEquals(600L, session.timing().phaseStartedAtMs) }
        assertNull(session.confirmRoute(74L))
        assertFalse(session.initialized(73L, true))
        assertEquals(600L, session.timing().phaseStartedAtMs)
        clock.now = 5_600L
        assertNull(session.confirmRoute(73L))
        val stopping = session.timing()
        assertEquals(SpeechPhase.STOPPING, stopping.phase)
        assertEquals(5_600L, stopping.phaseStartedAtMs)
        clock.now = 10_599L
        session.cancel(73L)
        assertEquals(5_600L, session.timing().phaseStartedAtMs)
        clock.now = 10_600L
        assertFalse(session.cleanupComplete(73L, true, true))
        assertEquals(SpeechPhase.FAILED, session.timing().phase)
        assertEquals(FullSpeechError.CLEANUP_ERROR, session.snapshot.error)
        assertEquals(SpeechPhase.STOPPING, stopping.phase)
    }

    @Test fun speechNextChunkUsesActualDoneAnchorWhileCreationNeverRenews() {
        val clock = Clock(50L)
        val session = speech(clock, "x".repeat(513))
        clock.now = 100L
        assertTrue(session.initialized(73L, true))
        clock.now = 200L
        val first = checkNotNull(session.confirmRoute(73L))
        assertTrue(session.begin(73L, first.utteranceId))
        assertTrue(session.started(73L, first.utteranceId))
        clock.now = 300L
        assertTrue(session.done(73L, first.utteranceId))
        val pending = session.timing()
        assertEquals(50L, pending.createdAtMs)
        assertEquals(300L, pending.phaseStartedAtMs)
        clock.now = 60_299L
        val next = checkNotNull(session.confirmRoute(73L))
        assertEquals(300L, session.timing().phaseStartedAtMs)
        clock.now = 60_300L
        assertFalse(session.begin(73L, next.utteranceId))
        assertEquals(FullSpeechError.CHUNK_TIMEOUT, session.snapshot.error)
        assertEquals(50L, session.timing().createdAtMs)
        assertEquals(SpeechPhase.SPEAKING, pending.phase)
        assertEquals(300L, pending.phaseStartedAtMs)
    }
}
