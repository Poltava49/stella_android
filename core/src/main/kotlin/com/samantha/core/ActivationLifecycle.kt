package com.samantha.core

/** Caller-serialized policy only. Facts and cleanup acknowledgements are supplied by an adapter. */
class ActivationLifecycle(private val clock: () -> Long) {
    enum class Phase { OFF, STARTING, LISTENING, STOPPING, BLOCKED, ERROR }
    enum class Reason {
        USER_STOP, TIMEOUT, PERMISSION, NOTIFICATIONS, HEADSET, BUSY, QUARANTINED,
        AUDIO_INTERRUPTED, LOCKED, NAVIGATION, MEMORY, MODEL, DECODER, SERVICE, CLEANUP_UNKNOWN, STALE,
    }
    data class Snapshot(val phase: Phase, val generation: Long?, val reason: Reason?, val deadlineElapsedMs: Long?)
    data class StartFacts(
        val userAction: Boolean, val consent: Boolean, val resumed: Boolean, val unlocked: Boolean,
        val interactive: Boolean, val permissionsReady: Boolean, val notificationsReady: Boolean,
        val headsetReady: Boolean, val audioIdle: Boolean, val inferenceIdle: Boolean,
        val quarantined: Boolean, val knownInterruption: Boolean,
    )
    sealed interface StartResult {
        data class ACCEPTED(val generation: Long) : StartResult
        object BUSY : StartResult
        data class DENIED(val reason: Reason) : StartResult
    }
    var snapshot = Snapshot(Phase.OFF, null, null, null)
        private set
    private var generationCounter = 0L
    private var lastTime: Long? = null

    fun start(facts: StartFacts): StartResult {
        if (snapshot.phase in listOf(Phase.STARTING, Phase.LISTENING, Phase.STOPPING)) return StartResult.BUSY
        if (snapshot.phase == Phase.ERROR) return StartResult.DENIED(Reason.CLEANUP_UNKNOWN)
        val denied = when {
            !facts.userAction || !facts.consent || !facts.resumed -> Reason.STALE
            !facts.unlocked || !facts.interactive -> Reason.LOCKED
            !facts.permissionsReady -> Reason.PERMISSION
            !facts.notificationsReady -> Reason.NOTIFICATIONS
            !facts.headsetReady -> Reason.HEADSET
            facts.knownInterruption -> Reason.AUDIO_INTERRUPTED
            facts.quarantined -> Reason.QUARANTINED
            !facts.audioIdle || !facts.inferenceIdle -> Reason.BUSY
            else -> null
        }
        if (denied != null) {
            snapshot = Snapshot(Phase.BLOCKED, null, denied, null)
            return StartResult.DENIED(denied)
        }
        val now = observe() ?: return StartResult.DENIED(Reason.CLEANUP_UNKNOWN)
        val deadline = deadline(now, 30000) ?: return StartResult.DENIED(Reason.CLEANUP_UNKNOWN)
        if (generationCounter == Long.MAX_VALUE) { failClosed(); return StartResult.DENIED(Reason.CLEANUP_UNKNOWN) }
        generationCounter++ // checked above, never wraps or reuses a generation
        snapshot = Snapshot(Phase.STARTING, generationCounter, null, deadline)
        return StartResult.ACCEPTED(generationCounter)
    }
    fun ready(generation: Long) {
        if (!current(generation, Phase.STARTING)) return
        val now = observe() ?: return
        if (now >= snapshot.deadlineElapsedMs!!) { stopping(now, Reason.TIMEOUT); return }
        val deadline = deadline(now, 600000) ?: return
        snapshot = snapshot.copy(phase = Phase.LISTENING, deadlineElapsedMs = deadline)
    }
    fun stop(generation: Long, reason: Reason) {
        if (snapshot.generation != generation || snapshot.phase !in listOf(Phase.STARTING, Phase.LISTENING)) return
        val now = observe() ?: return
        stopping(now, reason)
    }
    fun cleanup(generation: Long, success: Boolean) {
        if (!current(generation, Phase.STOPPING)) return
        val now = observe() ?: return
        if (!success || now >= snapshot.deadlineElapsedMs!!) { failClosed(); return }
        snapshot = Snapshot(Phase.OFF, null, null, null)
    }
    fun tick() {
        if (snapshot.phase !in listOf(Phase.STARTING, Phase.LISTENING, Phase.STOPPING)) return
        val now = observe() ?: return
        if (now < snapshot.deadlineElapsedMs!!) return
        if (snapshot.phase == Phase.STOPPING) failClosed() else stopping(now, Reason.TIMEOUT)
    }
    private fun current(generation: Long, phase: Phase) = snapshot.generation == generation && snapshot.phase == phase
    private fun stopping(now: Long, reason: Reason) {
        val deadline = deadline(now, 5000) ?: return
        snapshot = snapshot.copy(phase = Phase.STOPPING, reason = reason, deadlineElapsedMs = deadline)
    }
    private fun observe(): Long? {
        val now = clock()
        if (now < 0 || lastTime?.let { now < it } == true) { failClosed(); return null }
        lastTime = now
        return now
    }
    private fun deadline(now: Long, duration: Long): Long? {
        if (now > Long.MAX_VALUE - duration) { failClosed(); return null }
        return now + duration
    }
    private fun failClosed() { snapshot = Snapshot(Phase.ERROR, snapshot.generation, Reason.CLEANUP_UNKNOWN, null) }
}
