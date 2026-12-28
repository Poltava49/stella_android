package com.samantha.core

/** Pure, caller-serialized policy; facts and claims do not prove platform authorization. */
class WakeServiceSessionPolicy(private val clock: () -> Long) {
    enum class Phase { OFF, STARTING, LISTENING, STOPPING, ERROR }
    enum class Reason {
        USER_STOP, MATCH, TIMEOUT, PERMISSION, NOTIFICATIONS, HEADSET, CALL,
        AUDIO_INTERRUPTED, BUSY, QUARANTINED, START_CONTEXT_LOST, ADAPTER_FAILURE, CLEANUP_UNKNOWN,
    }
    enum class Action { EXPLICIT_ENABLE, ABSENT }
    enum class Consent { SESSION_SCOPE_ACCEPTED, ABSENT }
    enum class Foreground { RESUMED, OTHER }
    enum class Lock { UNLOCKED, LOCKED }
    enum class Screen { INTERACTIVE, OFF }
    enum class Permissions { READY, MISSING }
    enum class Notifications { READY, MISSING }
    enum class Headset { SELECTED_READY, MISSING }
    enum class Resources { IDLE, BUSY, QUARANTINED }
    enum class Interruption { CLEAR, CALL, AUDIO_INTERRUPTED }
    data class AdmissionFacts(
        val action: Action, val consent: Consent, val foreground: Foreground, val lock: Lock,
        val screen: Screen, val permissions: Permissions, val notifications: Notifications,
        val headset: Headset, val resources: Resources, val interruption: Interruption, val observedAtMs: Long,
    )
    data class EnvironmentFacts(
        val foreground: Foreground, val lock: Lock, val screen: Screen, val permissions: Permissions,
        val notifications: Notifications, val headset: Headset, val resources: Resources,
        val interruption: Interruption, val observedAtMs: Long,
    )
    sealed interface Session
    private class IssuedSession : Session
    enum class EffectKind { START_WAKE, STOP_WAKE }
    sealed interface Effect {
        val kind: EffectKind
        val id: Int
        val session: Session
        val reason: Reason?
    }
    private class IssuedEffect(
        override val kind: EffectKind, override val id: Int,
        override val session: Session, override val reason: Reason?,
    ) : Effect
    enum class CleanupOutcome { RELEASED, FAILED, UNKNOWN }
    enum class Decision { ACCEPTED, DENIED, BUSY, IGNORED }
    enum class ClaimResult { AUTHORIZED, DENIED }
    data class Snapshot(val phase: Phase, val generation: Long?, val reason: Reason?, val deadlineElapsedMs: Long?)
    data class Transition(val snapshot: Snapshot, val decision: Decision, val effects: List<Effect>)
    data class ClaimOutcome(val result: ClaimResult, val snapshot: Snapshot, val effects: List<Effect>)
    sealed interface Event {
        data class Start(val facts: AdmissionFacts) : Event
        data class Started(val startEffect: Effect) : Event
        data class StartFailed(val startEffect: Effect) : Event
        data class Stop(val session: Session) : Event
        data class Match(val session: Session) : Event
        data class EnvironmentChanged(val session: Session, val facts: EnvironmentFacts) : Event
        data class Cleanup(val stopEffect: Effect, val outcome: CleanupOutcome) : Event
        object Tick : Event
    }
    var snapshot = Snapshot(Phase.OFF, null, null, null)
        private set
    private var generation = 0L
    private var lastTime: Long? = null
    private var session: Session? = null
    private var pending: Effect? = null
    private var claimed: Effect? = null
    private var stopIssued = false

    fun handle(event: Event): Transition {
        if (event is Event.Start && snapshot.phase != Phase.OFF) {
            return transition(if (snapshot.phase == Phase.ERROR) Decision.DENIED else Decision.BUSY)
        }
        if (!eligible(event)) return transition(Decision.IGNORED)
        val now = observe() ?: return transition(Decision.DENIED, emergencyStop())
        if (expired(now)) return transition(Decision.ACCEPTED, expire(now))
        return when (event) {
            is Event.Start -> start(event.facts, now)
            is Event.Started -> {
                val deadline = deadline(now, 600000) ?: return transition(Decision.DENIED, emergencyStop())
                claimed = null
                snapshot = Snapshot(Phase.LISTENING, generation, null, deadline)
                transition(Decision.ACCEPTED)
            }
            is Event.StartFailed -> transition(Decision.ACCEPTED, stop(Reason.ADAPTER_FAILURE, now))
            is Event.Stop -> transition(Decision.ACCEPTED, stop(Reason.USER_STOP, now))
            is Event.Match -> transition(Decision.ACCEPTED, stop(Reason.MATCH, now))
            is Event.EnvironmentChanged -> {
                val reason = hazard(event.facts, now)
                if (reason == null) transition(Decision.IGNORED)
                else transition(Decision.ACCEPTED, stop(reason, now))
            }
            is Event.Cleanup -> {
                if (event.outcome == CleanupOutcome.RELEASED) {
                    pending = null; claimed = null; session = null; stopIssued = false
                    snapshot = Snapshot(Phase.OFF, null, null, null)
                } else failClosed()
                transition(Decision.ACCEPTED)
            }
            Event.Tick -> transition(Decision.IGNORED)
        }
    }

    fun claim(effect: Effect): ClaimOutcome {
        if (pending !== effect) return claimOutcome(ClaimResult.DENIED)
        if (snapshot.phase == Phase.ERROR && effect.kind == EffectKind.STOP_WAKE) {
            pending = null; claimed = effect
            return claimOutcome(ClaimResult.AUTHORIZED)
        }
        if (snapshot.phase != Phase.STARTING && snapshot.phase != Phase.STOPPING) return claimOutcome(ClaimResult.DENIED)
        val now = observe() ?: return claimOutcome(ClaimResult.DENIED, emergencyStop())
        if (expired(now)) return claimOutcome(ClaimResult.DENIED, expire(now))
        pending = null; claimed = effect
        return claimOutcome(ClaimResult.AUTHORIZED)
    }

    private fun active() = snapshot.phase == Phase.STARTING || snapshot.phase == Phase.LISTENING
    private fun eligible(event: Event): Boolean = when (event) {
        is Event.Start -> snapshot.phase == Phase.OFF
        is Event.Started -> snapshot.phase == Phase.STARTING && claimed === event.startEffect
        is Event.StartFailed -> snapshot.phase == Phase.STARTING && claimed === event.startEffect
        is Event.Stop -> active() && session === event.session
        is Event.Match -> active() && session === event.session
        is Event.EnvironmentChanged -> active() && session === event.session
        is Event.Cleanup -> snapshot.phase == Phase.STOPPING && claimed === event.stopEffect
        Event.Tick -> active() || snapshot.phase == Phase.STOPPING
    }
    private fun start(f: AdmissionFacts, now: Long): Transition {
        if (f.action != Action.EXPLICIT_ENABLE || f.consent != Consent.SESSION_SCOPE_ACCEPTED ||
            f.foreground != Foreground.RESUMED || f.lock != Lock.UNLOCKED || f.screen != Screen.INTERACTIVE ||
            f.permissions != Permissions.READY || f.notifications != Notifications.READY ||
            f.headset != Headset.SELECTED_READY || f.resources != Resources.IDLE ||
            f.interruption != Interruption.CLEAR || !fresh(f.observedAtMs, now)
        ) return transition(Decision.DENIED)
        if (generation == Long.MAX_VALUE) { failClosed(); return transition(Decision.DENIED) }
        val deadline = deadline(now, 30000) ?: return transition(Decision.DENIED)
        generation++
        val issued = IssuedSession()
        session = issued; stopIssued = false; claimed = null
        val effect = IssuedEffect(EffectKind.START_WAKE, 1, issued, null)
        pending = effect
        snapshot = Snapshot(Phase.STARTING, generation, null, deadline)
        return transition(Decision.ACCEPTED, listOf(effect))
    }
    private fun fresh(observed: Long, now: Long) = observed >= 0 && observed <= now && now - observed <= 1000
    private fun hazard(f: EnvironmentFacts, now: Long): Reason? = when {
        f.permissions != Permissions.READY -> Reason.PERMISSION
        f.notifications != Notifications.READY -> Reason.NOTIFICATIONS
        f.headset != Headset.SELECTED_READY -> Reason.HEADSET
        f.interruption == Interruption.CALL -> Reason.CALL
        f.interruption == Interruption.AUDIO_INTERRUPTED -> Reason.AUDIO_INTERRUPTED
        f.resources == Resources.QUARANTINED -> Reason.QUARANTINED
        f.resources == Resources.BUSY -> Reason.BUSY
        !fresh(f.observedAtMs, now) || (snapshot.phase == Phase.STARTING &&
            (f.foreground != Foreground.RESUMED || f.lock != Lock.UNLOCKED || f.screen != Screen.INTERACTIVE)) -> Reason.START_CONTEXT_LOST
        else -> null
    }
    private fun expired(now: Long) = snapshot.deadlineElapsedMs?.let { now >= it } == true
    private fun expire(now: Long): List<Effect> = if (snapshot.phase == Phase.STOPPING) {
        failClosed(); emptyList()
    } else stop(Reason.TIMEOUT, now)
    private fun stop(reason: Reason, now: Long): List<Effect> {
        // Revoke Start before creating any Stop, including cleanup-deadline overflow.
        pending = null; claimed = null
        val deadline = deadline(now, 5000) ?: return emergencyStop()
        snapshot = Snapshot(Phase.STOPPING, generation, reason, deadline)
        return issueStop(reason)
    }
    private fun issueStop(reason: Reason): List<Effect> {
        val owner = session ?: return emptyList()
        if (stopIssued) return emptyList()
        val effect = IssuedEffect(EffectKind.STOP_WAKE, 2, owner, reason)
        pending = effect; stopIssued = true
        return listOf(effect)
    }
    private fun emergencyStop() = issueStop(Reason.CLEANUP_UNKNOWN)
    private fun deadline(now: Long, duration: Long): Long? {
        if (now > Long.MAX_VALUE - duration) { failClosed(); return null }
        return now + duration
    }
    private fun observe(): Long? {
        val now = try { clock() } catch (problem: Throwable) {
            failClosed()
            if (problem is Error) throw problem
            return null
        }
        if (now < 0 || lastTime?.let { now < it } == true) { failClosed(); return null }
        lastTime = now
        return now
    }
    private fun failClosed() {
        if (pending?.kind == EffectKind.START_WAKE) pending = null
        if (claimed?.kind == EffectKind.START_WAKE) claimed = null
        snapshot = Snapshot(Phase.ERROR, snapshot.generation, Reason.CLEANUP_UNKNOWN, null)
    }
    private fun transition(decision: Decision, effects: List<Effect> = emptyList()) = Transition(snapshot, decision, effects)
    private fun claimOutcome(result: ClaimResult, effects: List<Effect> = emptyList()) = ClaimOutcome(result, snapshot, effects)
}
