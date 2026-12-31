package com.samantha.core

import kotlin.math.sqrt

/** Immutable data from the actual owner; reading never samples time or advances state. */
sealed interface AudioSessionTiming {
    val state: AudioSession.State
    val startedAtMs: Long
}

/** Transitions use monotonic milliseconds supplied by the platform. */
class AudioSession(private val clock: () -> Long) {
    enum class State { Idle, Connecting, Capturing, Error }

    var state = State.Idle
        private set
    var selectedDeviceId: Int? = null
        private set
    var error: String? = null
        private set
    private var startedAt = 0L

    private class Timing(
        override val state: State,
        override val startedAtMs: Long,
    ) : AudioSessionTiming

    /** Read on the same serialized owner lane as this session's existing operations. */
    fun timing(): AudioSessionTiming = Timing(state, startedAt)

    fun start(permissionsGranted: Boolean, deviceId: Int?, availableIds: Set<Int>) {
        if (state == State.Connecting || state == State.Capturing) return
        error = null
        selectedDeviceId = null
        if (!permissionsGranted) {
            state = State.Error
            error = "Permission denied"
            return
        }
        if (deviceId == null || deviceId !in availableIds) {
            state = State.Error
            error = "Headset unavailable"
            return
        }
        selectedDeviceId = deviceId
        startedAt = clock()
        state = State.Connecting
    }

    /** Call only when both platform routes can be observed. */
    fun confirmRoute(communicationId: Int?, recordingMatchesHeadset: Boolean) {
        if (state != State.Connecting && state != State.Capturing) return
        tick()
        if (state == State.Error) return
        if (communicationId != selectedDeviceId || !recordingMatchesHeadset) {
            fail("Headset route lost")
            return
        }
        if (state == State.Connecting) {
            startedAt = clock()
            state = State.Capturing
        }
    }

    fun tick() {
        val elapsed = clock() - startedAt
        if (state == State.Connecting && elapsed >= 5_000L) fail("Route timeout")
        if (state == State.Capturing && elapsed >= 600_000L) fail("Session timeout")
    }

    fun fail(reason: String) {
        if (state != State.Connecting && state != State.Capturing) return
        selectedDeviceId = null
        error = reason
        state = State.Error
    }

    fun stop() {
        selectedDeviceId = null
        error = null
        state = State.Idle
    }
}

/** RMS normalized to the full signed PCM16 range, without retaining samples. */
fun pcmLevel(samples: ShortArray, count: Int = samples.size): Double {
    require(count in 0..samples.size) { "Sample count outside buffer" }
    if (count == 0) return 0.0
    var sum = 0.0
    for (index in 0 until count) {
        val value = samples[index].toDouble() / 32768.0
        sum += value * value
    }
    return sqrt(sum / count)
}
