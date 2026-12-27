package com.samantha.core

/** Caller-serialized capability policy. Supplied facts are not platform authorization. */
class WakeInvocationPolicy(private val clock: () -> Long) {
    enum class Phase { EMPTY, ARMED, WAIT_CLEANUP, READY, CONSUMED, SPENT, REVOKED, ERROR }
    enum class Ceiling { FOREGROUND_AUTO_CAPTURE, NOTIFICATION_ONLY }
    data class Snapshot(val phase: Phase, val generation: Long?, val expiresAtMs: Long?)
    data class FreshFacts(
        val resumed: Boolean, val unlocked: Boolean, val interactive: Boolean, val permissionsReady: Boolean,
        val notificationsReady: Boolean, val headsetReady: Boolean, val audioIdle: Boolean, val inferenceIdle: Boolean,
        val quarantined: Boolean, val knownInterruption: Boolean, val targetResumed: Boolean, val trustedTargetAck: Boolean,
    )
    sealed interface Invocation
    private class Token : Invocation {
        override fun toString() = "Invocation"
    }
    enum class Admission { ACCEPTED, DENIED }
    sealed interface CleanupResult {
        data class ISSUED(val invocation: Invocation) : CleanupResult
        object DENIED : CleanupResult
    }
    enum class ConsumeResult { RESERVED, DENIED }
    enum class BeginResult { AUTHORIZED, DENIED }
    var snapshot = Snapshot(Phase.EMPTY, null, null)
        private set
    private var lastTime: Long? = null
    private var ceiling: Ceiling? = null
    private var token: Invocation? = null

    fun beginGeneration(g: Long): Admission {
        if (snapshot.phase == Phase.ERROR) return Admission.DENIED
        if (g <= 0 || snapshot.generation?.let { g <= it } == true) { terminal(Phase.REVOKED); return Admission.DENIED }
        observe() ?: return Admission.DENIED
        token = null; ceiling = null; snapshot = Snapshot(Phase.ARMED, g, null)
        return Admission.ACCEPTED
    }
    fun recordMatch(g: Long, ceiling: Ceiling, listening: Boolean): Admission {
        if (!current(g, Phase.ARMED) || !listening) return Admission.DENIED
        observe() ?: return Admission.DENIED
        this.ceiling = ceiling; snapshot = snapshot.copy(phase = Phase.WAIT_CLEANUP)
        return Admission.ACCEPTED
    }
    fun cleanupConfirmed(g: Long, success: Boolean, facts: FreshFacts): CleanupResult {
        if (!current(g, Phase.WAIT_CLEANUP)) return CleanupResult.DENIED
        val now = observe() ?: return CleanupResult.DENIED
        if (!success) { terminal(Phase.ERROR); return CleanupResult.DENIED }
        if (ceiling != Ceiling.FOREGROUND_AUTO_CAPTURE || !admitted(facts)) { terminal(Phase.REVOKED); return CleanupResult.DENIED }
        if (now > Long.MAX_VALUE - 5000) { terminal(Phase.ERROR); return CleanupResult.DENIED }
        val invocation = Token()
        token = invocation; snapshot = snapshot.copy(phase = Phase.READY, expiresAtMs = now + 5000)
        return CleanupResult.ISSUED(invocation)
    }
    fun consume(invocation: Invocation, facts: FreshFacts): ConsumeResult {
        if (token !== invocation) return ConsumeResult.DENIED
        if (snapshot.phase == Phase.CONSUMED) { terminal(Phase.REVOKED); return ConsumeResult.DENIED }
        if (snapshot.phase != Phase.READY) return ConsumeResult.DENIED
        if (!eligible(facts)) return ConsumeResult.DENIED
        snapshot = snapshot.copy(phase = Phase.CONSUMED)
        return ConsumeResult.RESERVED
    }
    fun authorizeBegin(invocation: Invocation, facts: FreshFacts): BeginResult {
        if (token !== invocation || snapshot.phase != Phase.CONSUMED) return BeginResult.DENIED
        if (!eligible(facts)) return BeginResult.DENIED
        terminal(Phase.SPENT)
        return BeginResult.AUTHORIZED
    }
    fun revoke(g: Long) {
        if (snapshot.generation == g && snapshot.phase != Phase.ERROR) terminal(Phase.REVOKED)
    }
    fun tick() {
        if (snapshot.phase != Phase.READY && snapshot.phase != Phase.CONSUMED) return
        val now = observe() ?: return
        if (now >= snapshot.expiresAtMs!!) terminal(Phase.REVOKED)
    }
    private fun current(g: Long, phase: Phase) = snapshot.generation == g && snapshot.phase == phase
    private fun admitted(f: FreshFacts) = f.resumed && f.unlocked && f.interactive && f.permissionsReady &&
        f.notificationsReady && f.headsetReady && f.audioIdle && f.inferenceIdle && !f.quarantined && !f.knownInterruption
    private fun eligible(f: FreshFacts): Boolean {
        val now = observe() ?: return false
        if (now >= snapshot.expiresAtMs!! || !admitted(f) || !f.targetResumed || !f.trustedTargetAck) {
            terminal(Phase.REVOKED); return false
        }
        return true
    }
    private fun observe(): Long? {
        val now = try { clock() } catch (problem: Throwable) {
            terminal(Phase.ERROR)
            if (problem is Error) throw problem
            return null
        }
        if (now < 0 || lastTime?.let { now < it } == true) { terminal(Phase.ERROR); return null }
        lastTime = now
        return now
    }
    private fun terminal(phase: Phase) {
        token = null; ceiling = null; snapshot = Snapshot(phase, snapshot.generation, null)
    }
}
