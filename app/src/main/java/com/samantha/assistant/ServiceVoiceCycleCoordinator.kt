package com.samantha.assistant

import android.app.Application
import com.samantha.core.RouteSelectionAuthority
import com.samantha.core.WebSearchController
import java.util.IdentityHashMap

/** Standalone inert policy patch by stream99_process; actual UI/leaf integration remains OPEN. */
internal class ServiceVoiceCycleCoordinator(
    application: Application,
    lanes: WakeLanes,
    selections: RouteSelectionAuthority,
    ports: ServiceVoiceCyclePortsFactory,
) {
    private enum class Phase {
        STARTING, WAKE, WAKE_CLEANUP, COMMAND, PREVIEW_CONFIRM, PREVIEW,
        SEND_CONFIRM, SEARCH, SPEAK_CONFIRM, SPEAK, STOPPING, OFF, ERROR,
    }
    private class Session : ServiceVoiceSession
    private class Turn : ServiceVoiceTurn
    private class Registration : ServiceVoiceRegistration
    private class Effect : ServiceVoiceEffectPermit
    private class Current(val session: Session, val turn: Turn, val route: Any,
        val cycleDeadline: Long, var phase: Phase, var phaseDeadline: Long) {
        var revoked = false
        var reason: ServiceVoiceStop? = null
        var cleanupAnchor: Long? = null
        var failure: Throwable? = null
    }
    private class Association(val current: Current, val registration: Registration,
        val phase: Phase, val actualLeaf: Any)
    private class Permit(val association: Association, val identity: Effect,
        val kind: ServiceVoiceEffect, val payload: Any, val deadline: Long) {
        var consumed = false
    }

    /** Pure private state: no external clocks, authority, cleanup or callbacks under its lock. */
    private class Policy {
        var current: Current? = null
            private set
        var stickyFailure: Throwable? = null
            private set
        private var lastTime: Long? = null
        private val registrations = IdentityHashMap<ServiceVoiceRegistration, Association>()
        private val permits = IdentityHashMap<ServiceVoiceEffectPermit, Permit>()
        fun snapshot() = ServiceVoiceCycleSnapshot(
            current?.phase?.name ?: if (stickyFailure == null) Phase.OFF.name else Phase.ERROR.name,
            current?.reason, current != null,
        )
        fun association(value: ServiceVoiceRegistration): Association? =
            registrations[value]?.takeIf { it.registration === value && it.current === current &&
                !it.current.revoked && it.phase == it.current.phase }
        fun permit(registration: ServiceVoiceRegistration, identity: ServiceVoiceEffectPermit,
            kind: ServiceVoiceEffect, payload: Any): Permit? {
            val entry = association(registration) ?: return null
            return permits[identity]?.takeIf { it.identity === identity && it.association === entry &&
                !it.consumed && it.kind == kind && it.payload === payload }
        }
        fun consume(candidate: Permit, now: Long): Boolean {
            val owner = candidate.association.current
            if (current !== owner || association(candidate.association.registration) !== candidate.association ||
                permits[candidate.identity] !== candidate || candidate.consumed) return false
            if (!observe(owner, now)) return false
            if (now >= candidate.deadline || now >= owner.phaseDeadline || now >= owner.cycleDeadline) {
                revoke(owner, ServiceVoiceStop.DEADLINE)
                anchor(owner, now)
                return false
            }
            candidate.consumed = true
            permits.remove(candidate.identity)
            return true
        }
        fun revoke(owner: Current, reason: ServiceVoiceStop): Boolean {
            if (current !== owner || owner.revoked) return false
            owner.revoked = true
            owner.reason = reason
            owner.phase = Phase.STOPPING
            permits.clear()
            registrations.clear()
            return true
        }
        fun anchor(owner: Current, now: Long) {
            if (current !== owner || owner.cleanupAnchor != null || !observe(owner, now)) return
            owner.cleanupAnchor = now
            owner.phaseDeadline = try { minOf(Math.addExact(now, 5000L), owner.cycleDeadline) }
            catch (failure: ArithmeticException) { fail(owner, failure); Long.MIN_VALUE }
        }
        fun fail(owner: Current, failure: Throwable) {
            if (current !== owner) return
            if (owner.failure == null) owner.failure = failure
            if (stickyFailure == null) stickyFailure = failure
            owner.revoked = true
            owner.phase = Phase.ERROR
            permits.clear()
            registrations.clear()
        }
        private fun observe(owner: Current, now: Long): Boolean {
            val previous = lastTime
            if (now < 0 || (previous != null && now < previous)) {
                fail(owner, IllegalStateException("Invalid service cycle clock"))
                return false
            }
            lastTime = now
            return true
        }
        // No visible admission/registration/permit issuer or cleanup setter is installed.
        // Real UI/leaf integration must bind actual receipts before adding issuance.
        // Local records cannot announce OFF, release shared owners or reset UNKNOWN.
    }

    private val lock = Any()
    private val policy = Policy()
    private val commits = object : ServiceVoiceEffectCommitGate {
        override fun consumeSearch(registration: ServiceVoiceRegistration,
            request: WebSearchController.Request, permit: ServiceVoiceEffectPermit): Boolean {
            val candidate = synchronized(lock) {
                policy.permit(registration, permit, ServiceVoiceEffect.SEARCH_SEND, request)
            } ?: return false
            val now = sample(candidate.association.current) ?: return false
            return synchronized(lock) { policy.consume(candidate, now) }
        }
        override fun consumeSpeech(registration: ServiceVoiceRegistration,
            text: String, permit: ServiceVoiceEffectPermit): Boolean {
            // String/type/effect enum alone never proves an actual immutable output-plan binding.
            return false
        }
    }
    private val observer = object : ServiceVoicePhaseObserver {
        override fun wakeSettled(registration: ServiceVoiceRegistration) = unassociated(registration)
        override fun dictationSettled(registration: ServiceVoiceRegistration,
            outcome: DictationServiceOutcome) = unassociated(registration)
        override fun searchSettled(registration: ServiceVoiceRegistration) = unassociated(registration)
        override fun outputSettled(registration: ServiceVoiceRegistration) = unassociated(registration)
        override fun interrupted(registration: ServiceVoiceRegistration, reason: ServiceVoiceStop) {
            val owner = synchronized(lock) { policy.association(registration)?.current } ?: return
            revoke(owner, reason)
        }
    }
    // Exactly once; reentrant callbacks encounter empty ledgers and never sample clock.
    // No returned platform/capture/native/search/speech port is called by construction.
    private val ports = ports.create(commits, observer)
    fun snapshot(): ServiceVoiceCycleSnapshot = synchronized(lock) { policy.snapshot() }
    fun stop(session: ServiceVoiceSession, reason: ServiceVoiceStop) {
        val owner = synchronized(lock) { policy.current?.takeIf { it.session === session } } ?: return
        revoke(owner, reason)
    }
    private fun unassociated(registration: ServiceVoiceRegistration) {
        synchronized(lock) { policy.association(registration) } ?: return
        // Notification alone never proves paired wake/108/search/output cleanup.
        // Actual operation-bound consumption belongs to separately scoped leaf adapters.
    }
    private fun sample(owner: Current): Long? = try { ports.clock() }
    catch (failure: Throwable) {
        synchronized(lock) { policy.fail(owner, failure) }
        if (failure is Error) throw failure
        null
    }
    private fun revoke(owner: Current, reason: ServiceVoiceStop) {
        // Revoke first, before an external clock call or any future cleanup effect.
        if (!synchronized(lock) { policy.revoke(owner, reason) }) return
        val now = sample(owner) ?: return
        synchronized(lock) { policy.anchor(owner, now) }
    }
}
