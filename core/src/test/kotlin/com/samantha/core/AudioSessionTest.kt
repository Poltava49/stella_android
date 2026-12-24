package com.samantha.core

import org.junit.Assert.*
import org.junit.Test

class AudioSessionTest {
    private var now = 100L
    private val session = AudioSession { now }
    private fun start() = session.start(true, 7, setOf(7))
    private fun capture() { start(); session.confirmRoute(7, true) }

    @Test fun permissionAndDeviceChecks() {
        session.start(false, 7, setOf(7))
        assertEquals(AudioSession.State.Error, session.state)
        assertEquals("Permission denied", session.error)
        assertNull(session.selectedDeviceId)
        session.start(true, null, setOf(7))
        assertEquals("Headset unavailable", session.error)
        session.start(true, 8, setOf(7))
        assertEquals("Headset unavailable", session.error)
        start()
        assertEquals(AudioSession.State.Connecting, session.state)
        assertNull(session.error)
    }

    @Test fun confirmsOnlyBothRoutesAndRejectsFallback() {
        session.confirmRoute(null, false)
        assertEquals(AudioSession.State.Idle, session.state)
        start()
        session.confirmRoute(8, true)
        assertEquals(AudioSession.State.Error, session.state)
        assertNull(session.selectedDeviceId)
        start()
        session.confirmRoute(7, false)
        assertEquals(AudioSession.State.Error, session.state)
        capture()
        assertEquals(AudioSession.State.Capturing, session.state)
        session.confirmRoute(7, true)
        assertEquals(AudioSession.State.Capturing, session.state)
        session.confirmRoute(null, true)
        assertEquals(AudioSession.State.Error, session.state)
    }

    @Test fun duplicateStartDoesNotResetDeadline() {
        start()
        now += 4_999
        session.start(true, 8, setOf(8))
        assertEquals(7, session.selectedDeviceId)
        session.tick()
        assertEquals(AudioSession.State.Connecting, session.state)
        now++
        session.tick()
        assertEquals("Route timeout", session.error)
        session.confirmRoute(7, true)
        assertEquals(AudioSession.State.Error, session.state)
    }

    @Test fun lateConfirmationCannotBypassTimeout() {
        start()
        now += 5_000
        session.confirmRoute(7, true)
        assertEquals("Route timeout", session.error)
    }

    @Test fun captureHasIndependentTenMinuteLimit() {
        start()
        now += 4_000
        session.confirmRoute(7, true)
        now += 599_999
        session.start(false, null, emptySet())
        session.tick()
        assertEquals(AudioSession.State.Capturing, session.state)
        now++
        session.tick()
        assertEquals("Session timeout", session.error)
    }

    @Test fun stopAndFailureAreIdempotentAndAllowRestart() {
        session.tick()
        session.fail("Ignored")
        assertEquals(AudioSession.State.Idle, session.state)
        capture()
        session.fail("Disconnected")
        session.fail("Secondary failure")
        assertEquals("Disconnected", session.error)
        session.stop()
        session.stop()
        assertEquals(AudioSession.State.Idle, session.state)
        assertNull(session.error)
        assertNull(session.selectedDeviceId)
        session.confirmRoute(7, true)
        assertEquals(AudioSession.State.Idle, session.state)
        repeat(10) { capture(); session.stop() }
    }

    @Test fun pcmBoundsAndPartialBuffer() {
        assertEquals(0.0, pcmLevel(shortArrayOf()), 0.0)
        assertEquals(0.0, pcmLevel(shortArrayOf(0, 0)), 0.0)
        assertEquals(1.0, pcmLevel(shortArrayOf(Short.MIN_VALUE)), 0.0)
        assertEquals(32767.0 / 32768, pcmLevel(shortArrayOf(Short.MAX_VALUE)), 1e-12)
        assertEquals(0.5, pcmLevel(shortArrayOf(16384, -16384)), 1e-12)
        assertEquals(0.0, pcmLevel(shortArrayOf(0, 32767), 1), 0.0)
        assertEquals(0.0, pcmLevel(shortArrayOf(32767), 0), 0.0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun negativeSampleCountRejected() { pcmLevel(shortArrayOf(0), -1) }

    @Test(expected = IllegalArgumentException::class)
    fun excessiveSampleCountRejected() { pcmLevel(shortArrayOf(0), 2) }
}
