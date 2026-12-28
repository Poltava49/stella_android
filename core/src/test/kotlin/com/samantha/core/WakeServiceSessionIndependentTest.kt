package com.samantha.core

import com.samantha.core.WakeServiceSessionPolicy.*
import org.junit.Assert.*
import org.junit.Test

/** Independent literal contract fixtures from P81, not platform/audio evidence. */
class WakeServiceSessionIndependentTest {
    private class Fixture {
        var now = 0L
        var reads = 0
        var failure: Throwable? = null
        val policy = WakeServiceSessionPolicy { reads++; failure?.let { throw it }; now }
        fun start(facts: AdmissionFacts = admission(now)): Effect {
            val result = policy.handle(Event.Start(facts))
            assertEquals(Decision.ACCEPTED, result.decision)
            val effect = result.effects.single()
            assertEquals(EffectKind.START_WAKE, effect.kind); assertEquals(1, effect.id)
            assertNull(effect.reason)
            return effect
        }
        fun listen(): Effect {
            val effect = start()
            assertEquals(ClaimResult.AUTHORIZED, policy.claim(effect).result)
            assertEquals(Decision.ACCEPTED, policy.handle(Event.Started(effect)).decision)
            return effect
        }
        fun state(phase: Phase, reason: Reason? = null, deadline: Long? = null, generation: Long? = 1L) {
            assertEquals(Snapshot(phase, generation, reason, deadline), policy.snapshot)
        }
        fun inert(action: () -> Unit) {
            val before = policy.snapshot; val count = reads
            failure = AssertionError("inert input must not observe clock")
            try { action() } finally { failure = null }
            assertEquals(before, policy.snapshot); assertEquals(count, reads)
        }
        fun once(action: () -> Unit) { val count = reads; action(); assertEquals(count + 1, reads) }
        fun stop(owner: Session): Effect = policy.handle(Event.Stop(owner)).effects.single().also {
            assertEquals(EffectKind.STOP_WAKE, it.kind); assertEquals(2, it.id); assertSame(owner, it.session)
        }
    }
    companion object {
        private fun admission(time: Long) = AdmissionFacts(Action.EXPLICIT_ENABLE, Consent.SESSION_SCOPE_ACCEPTED,
            Foreground.RESUMED, Lock.UNLOCKED, Screen.INTERACTIVE, Permissions.READY, Notifications.READY,
            Headset.SELECTED_READY, Resources.IDLE, Interruption.CLEAR, time)
        private fun environment(time: Long) = EnvironmentFacts(Foreground.RESUMED, Lock.UNLOCKED, Screen.INTERACTIVE,
            Permissions.READY, Notifications.READY, Headset.SELECTED_READY, Resources.IDLE, Interruption.CLEAR, time)
        private fun stopMetadata(effect: Effect, session: Session, reason: Reason) {
            assertEquals(EffectKind.STOP_WAKE, effect.kind); assertEquals(2, effect.id)
            assertSame(session, effect.session); assertEquals(reason, effect.reason)
        }
    }

    @Test fun f01f02AdmissionEveryGuardAndLiteralFreshness() {
        val valid = admission(2000)
        val denied = listOf(valid.copy(action = Action.ABSENT), valid.copy(consent = Consent.ABSENT),
            valid.copy(foreground = Foreground.OTHER), valid.copy(lock = Lock.LOCKED), valid.copy(screen = Screen.OFF),
            valid.copy(permissions = Permissions.MISSING), valid.copy(notifications = Notifications.MISSING),
            valid.copy(headset = Headset.MISSING), valid.copy(resources = Resources.BUSY),
            valid.copy(resources = Resources.QUARANTINED), valid.copy(interruption = Interruption.CALL),
            valid.copy(interruption = Interruption.AUDIO_INTERRUPTED), valid.copy(observedAtMs = 999),
            valid.copy(observedAtMs = 2001), valid.copy(observedAtMs = -1))
        for (facts in denied) {
            val f = Fixture(); f.now = 2000
            f.once { val r = f.policy.handle(Event.Start(facts)); assertEquals(Decision.DENIED, r.decision); assertTrue(r.effects.isEmpty()) }
            f.state(Phase.OFF, generation = null)
            f.start(); f.state(Phase.STARTING, deadline = 32000)
        }
        for (observed in listOf(1000L, 2000)) {
            val f = Fixture(); f.now = 2000; f.once { f.start(valid.copy(observedAtMs = observed)) }
            f.state(Phase.STARTING, deadline = 32000)
        }
        val zero = Fixture(); zero.inert { assertEquals(Decision.IGNORED, zero.policy.handle(Event.Tick).decision) }
        zero.start(); zero.state(Phase.STARTING, deadline = 30000)
    }

    @Test fun f03f04ClaimedTypedAcknowledgementAndForeignIdentity() {
        val p = Fixture(); val a = p.start(); val q = Fixture(); val b = q.start()
        p.inert {
            assertEquals(Decision.IGNORED, p.policy.handle(Event.Started(a)).decision)
            assertEquals(Decision.IGNORED, p.policy.handle(Event.StartFailed(a)).decision)
            assertEquals(ClaimResult.DENIED, p.policy.claim(b).result)
            for (event in listOf(Event.Started(b), Event.StartFailed(b), Event.Stop(b.session), Event.Match(b.session),
                Event.EnvironmentChanged(b.session, environment(-1)), Event.Cleanup(b, CleanupOutcome.RELEASED))) {
                val r = p.policy.handle(event); assertEquals(Decision.IGNORED, r.decision); assertTrue(r.effects.isEmpty())
            }
            assertEquals(Decision.BUSY, p.policy.handle(Event.Start(admission(0))).decision)
        }
        p.now = 1001; p.once { assertEquals(ClaimResult.AUTHORIZED, p.policy.claim(a).result) }
        p.inert { assertEquals(ClaimResult.DENIED, p.policy.claim(a).result) }
        p.now = 1002; p.once { assertTrue(p.policy.handle(Event.Started(a)).effects.isEmpty()) }
        p.state(Phase.LISTENING, deadline = 601002)
        p.inert { p.policy.handle(Event.Started(a)); p.policy.handle(Event.StartFailed(a)) }
        val failed = Fixture(); val start = failed.start(); failed.policy.claim(start); failed.now = 1002
        val stop = failed.policy.handle(Event.StartFailed(start)).effects.single()
        stopMetadata(stop, start.session, Reason.ADAPTER_FAILURE)
        failed.state(Phase.STOPPING, Reason.ADAPTER_FAILURE, 6002)
    }

    @Test fun f05OnlyListeningContinuesContextLossWithoutExtendingDeadline() {
        val contexts: List<(EnvironmentFacts) -> EnvironmentFacts> = listOf({ it.copy(foreground = Foreground.OTHER) },
            { it.copy(lock = Lock.LOCKED) }, { it.copy(screen = Screen.OFF) },
            { it.copy(foreground = Foreground.OTHER, lock = Lock.LOCKED, screen = Screen.OFF) })
        for (listening in listOf(false, true)) for (change in contexts) {
            val f = Fixture(); val start = if (listening) f.listen() else f.start(); f.now = 2000
            f.once { val r = f.policy.handle(Event.EnvironmentChanged(start.session, change(environment(2000))))
                if (listening) assertTrue(r.effects.isEmpty()) else stopMetadata(r.effects.single(), start.session, Reason.START_CONTEXT_LOST) }
            if (listening) {
                f.state(Phase.LISTENING, deadline = 600000); f.now = 3000
                f.once { assertTrue(f.policy.handle(Event.EnvironmentChanged(start.session, environment(3000))).effects.isEmpty()) }
                f.state(Phase.LISTENING, deadline = 600000)
            } else {
                f.state(Phase.STOPPING, Reason.START_CONTEXT_LOST, 7000)
                f.inert { f.policy.handle(Event.EnvironmentChanged(start.session, environment(2000))) }
            }
        }
    }

    @Test fun f06EveryHazardAndEveryRepresentablePriorityPair() {
        val hazards: List<Pair<Reason, (EnvironmentFacts) -> EnvironmentFacts>> = listOf(
            Reason.PERMISSION to { e: EnvironmentFacts -> e.copy(permissions = Permissions.MISSING) },
            Reason.NOTIFICATIONS to { e: EnvironmentFacts -> e.copy(notifications = Notifications.MISSING) },
            Reason.HEADSET to { e: EnvironmentFacts -> e.copy(headset = Headset.MISSING) },
            Reason.CALL to { e: EnvironmentFacts -> e.copy(interruption = Interruption.CALL) },
            Reason.AUDIO_INTERRUPTED to { e: EnvironmentFacts -> e.copy(interruption = Interruption.AUDIO_INTERRUPTED) },
            Reason.QUARANTINED to { e: EnvironmentFacts -> e.copy(resources = Resources.QUARANTINED) },
            Reason.BUSY to { e: EnvironmentFacts -> e.copy(resources = Resources.BUSY) },
            Reason.START_CONTEXT_LOST to { e: EnvironmentFacts -> e.copy(observedAtMs = 8999) })
        for (listening in listOf(false, true)) for (i in hazards.indices) for (j in i until hazards.size) {
            if ((i == 3 && j == 4) || (i == 5 && j == 6)) continue
            val f = Fixture(); val a = if (listening) f.listen() else f.start(); f.now = 10000
            val facts = hazards[i].second(hazards[j].second(environment(10000)))
            f.once { val result = f.policy.handle(Event.EnvironmentChanged(a.session, facts))
                stopMetadata(result.effects.single(), a.session, hazards[i].first) }
            f.state(Phase.STOPPING, hazards[i].first, 15000)
        }
        for (listening in listOf(false, true)) for (observed in listOf(8999L, 10001, -1)) for (missing in listOf(false, true)) {
            val f = Fixture(); val a = if (listening) f.listen() else f.start(); f.now = 10000
            val facts = environment(observed).copy(permissions = if (missing) Permissions.MISSING else Permissions.READY)
            val reason = if (missing) Reason.PERMISSION else Reason.START_CONTEXT_LOST
            stopMetadata(f.policy.handle(Event.EnvironmentChanged(a.session, facts)).effects.single(), a.session, reason)
            f.state(Phase.STOPPING, reason, 15000)
        }
        val f = Fixture(); val a = f.start(); f.now = 10000
        val contextAndPermission = environment(10000).copy(foreground = Foreground.OTHER, permissions = Permissions.MISSING)
        stopMetadata(f.policy.handle(Event.EnvironmentChanged(a.session, contextAndPermission)).effects.single(), a.session, Reason.PERMISSION)
    }

    @Test fun f07f08QueuedStartIsRevokedBeforeStopAndOldCompletionCannotReleaseNewGeneration() {
        for (claimed in listOf(false, true)) for (matched in listOf(false, true)) {
            val f = Fixture(); val a = f.start(); if (claimed) f.policy.claim(a)
            f.now = 1000
            val event = if (matched) Event.Match(a.session) else Event.Stop(a.session)
            val reason = if (matched) Reason.MATCH else Reason.USER_STOP
            val stop = f.policy.handle(event).effects.single(); stopMetadata(stop, a.session, reason)
            f.state(Phase.STOPPING, reason, 6000)
            f.inert {
                assertEquals(ClaimResult.DENIED, f.policy.claim(a).result)
                for (e in listOf(Event.Started(a), Event.StartFailed(a), Event.Stop(a.session), Event.Match(a.session),
                    Event.EnvironmentChanged(a.session, environment(-1)), Event.Cleanup(stop, CleanupOutcome.RELEASED))) {
                    val r = f.policy.handle(e); assertEquals(Decision.IGNORED, r.decision); assertTrue(r.effects.isEmpty())
                }
                assertEquals(Decision.BUSY, f.policy.handle(Event.Start(admission(1000))).decision)
            }
            f.policy.claim(stop); f.policy.handle(Event.Cleanup(stop, CleanupOutcome.RELEASED))
            f.state(Phase.OFF, generation = null)
            f.once { assertEquals(Decision.DENIED, f.policy.handle(Event.Start(admission(1000).copy(consent = Consent.ABSENT))).decision) }
            val next = f.start(); assertNotSame(a.session, next.session); f.state(Phase.STARTING, deadline = 31000, generation = 2)
            f.inert {
                assertEquals(ClaimResult.DENIED, f.policy.claim(a).result)
                assertEquals(ClaimResult.DENIED, f.policy.claim(stop).result)
                for (old in listOf(Event.Started(a), Event.StartFailed(a), Event.Stop(a.session), Event.Match(a.session),
                    Event.Cleanup(stop, CleanupOutcome.RELEASED), Event.EnvironmentChanged(a.session, environment(-1)))) {
                    assertTrue(f.policy.handle(old).effects.isEmpty())
                }
            }
        }
        val f = Fixture(); val a = f.listen(); f.now = 1000
        stopMetadata(f.policy.handle(Event.Match(a.session)).effects.single(), a.session, Reason.MATCH)
        f.state(Phase.STOPPING, Reason.MATCH, 6000)
    }

    @Test fun f03ForeignStopCannotClaimOrAcknowledgeAnotherOwnersCleanup() {
        val p = Fixture(); val a = p.start(); val c = p.stop(a.session)
        val q = Fixture(); val b = q.start(); val d = q.stop(b.session)
        p.inert { assertEquals(ClaimResult.DENIED, p.policy.claim(d).result) }
        p.policy.claim(c); q.policy.claim(d)
        p.inert {
            for (event in listOf(Event.Cleanup(d, CleanupOutcome.RELEASED), Event.Started(d), Event.StartFailed(d))) {
                val r = p.policy.handle(event); assertEquals(Decision.IGNORED, r.decision); assertTrue(r.effects.isEmpty())
            }
        }
        p.state(Phase.STOPPING, Reason.USER_STOP, 5000)
        p.policy.handle(Event.Cleanup(c, CleanupOutcome.RELEASED)); p.state(Phase.OFF, generation = null)
        q.state(Phase.STOPPING, Reason.USER_STOP, 5000)
    }

    @Test fun f09StartupAndListeningDeadlinePrecedesEligibleEvent() {
        for (time in listOf(29999L, 30000, 30001)) {
            val f = Fixture(); val a = f.start(); f.now = time
            f.once {
                val r = f.policy.claim(a)
                if (time == 29999L) { assertEquals(ClaimResult.AUTHORIZED, r.result); assertTrue(r.effects.isEmpty()) }
                else { assertEquals(ClaimResult.DENIED, r.result); stopMetadata(r.effects.single(), a.session, Reason.TIMEOUT) }
            }
            if (time != 29999L) f.state(Phase.STOPPING, Reason.TIMEOUT, if (time == 30000L) 35000 else 35001)
        }
        for (kind in 0..5) for (time in listOf(29999L, 30000, 30001)) {
            val f = Fixture(); val a = f.start(); f.policy.claim(a); f.now = time
            val e = when (kind) {
                0 -> Event.Started(a); 1 -> Event.StartFailed(a); 2 -> Event.Stop(a.session)
                3 -> Event.Match(a.session); 4 -> Event.EnvironmentChanged(a.session, environment(time).copy(permissions = Permissions.MISSING))
                else -> Event.Tick
            }
            val r = f.policy.handle(e)
            if (time >= 30000) {
                stopMetadata(r.effects.single(), a.session, Reason.TIMEOUT)
                f.state(Phase.STOPPING, Reason.TIMEOUT, if (time == 30000L) 35000 else 35001)
            } else if (kind == 0) f.state(Phase.LISTENING, deadline = 629999)
        }
        for (kind in 0..3) for (time in listOf(599999L, 600000, 600001, 700000)) {
            val f = Fixture(); val a = f.listen(); f.now = time
            val e = when (kind) { 0 -> Event.Tick; 1 -> Event.Stop(a.session); 2 -> Event.Match(a.session)
                else -> Event.EnvironmentChanged(a.session, environment(time).copy(permissions = Permissions.MISSING)) }
            f.once {
                val r = f.policy.handle(e)
                if (time >= 600000) stopMetadata(r.effects.single(), a.session, Reason.TIMEOUT)
                else if (kind == 0) { assertEquals(Decision.IGNORED, r.decision); assertTrue(r.effects.isEmpty()) }
            }
            if (time >= 600000) {
                val deadline = when (time) { 600000L -> 605000L; 600001L -> 605001L; else -> 705000L }
                f.state(Phase.STOPPING, Reason.TIMEOUT, deadline)
            } else if (kind == 0) f.state(Phase.LISTENING, deadline = 600000)
        }
    }

    @Test fun f10TimelyClaimedCleanupOnlyAndExpiredPendingStopIsPreserved() {
        for (time in listOf(5999L, 6000, 6001)) for (outcome in CleanupOutcome.values()) {
            val f = Fixture(); val a = f.start(); f.now = 1000; val stop = f.stop(a.session)
            f.inert { assertEquals(Decision.IGNORED, f.policy.handle(Event.Cleanup(stop, outcome)).decision) }
            f.policy.claim(stop); f.now = time
            f.once { assertTrue(f.policy.handle(Event.Cleanup(stop, outcome)).effects.isEmpty()) }
            if (time == 5999L && outcome == CleanupOutcome.RELEASED) f.state(Phase.OFF, generation = null)
            else {
                f.state(Phase.ERROR, Reason.CLEANUP_UNKNOWN)
                f.inert { f.policy.handle(Event.Cleanup(stop, CleanupOutcome.RELEASED)); assertEquals(Decision.DENIED, f.policy.handle(Event.Start(admission(time))).decision) }
            }
        }
        for (time in listOf(5999L, 6000, 6001)) {
            val f = Fixture(); val a = f.start(); f.now = 1000; val stop = f.stop(a.session)
            f.now = 2000; f.inert { f.policy.handle(Event.Stop(a.session)); f.policy.handle(Event.Match(a.session)) }
            f.state(Phase.STOPPING, Reason.USER_STOP, 6000); f.now = time
            val r = f.policy.claim(stop); assertTrue(r.effects.isEmpty())
            if (time == 5999L) assertEquals(ClaimResult.AUTHORIZED, r.result)
            else {
                assertEquals(ClaimResult.DENIED, r.result); f.state(Phase.ERROR, Reason.CLEANUP_UNKNOWN)
                f.inert { val emergency = f.policy.claim(stop); assertEquals(ClaimResult.AUTHORIZED, emergency.result); assertTrue(emergency.effects.isEmpty()) }
                stopMetadata(stop, a.session, Reason.USER_STOP)
                f.inert { assertEquals(ClaimResult.DENIED, f.policy.claim(stop).result); f.policy.handle(Event.Cleanup(stop, CleanupOutcome.RELEASED)) }
                f.state(Phase.ERROR, Reason.CLEANUP_UNKNOWN)
            }
        }
    }

    @Test fun f11PendingStopSurvivesEveryClockFaultIncludingSameFatalIdentity() {
        for (fault in listOf("negative", "backwards", "throwable", "fatal")) {
            val f = Fixture(); val a = f.start(); f.now = 1000; val stop = f.stop(a.session)
            val fatal = AssertionError("fatal sentinel"); val nonFatal = Throwable("private diagnostic")
            when (fault) { "negative" -> f.now = -1; "backwards" -> f.now = 999
                "throwable" -> f.failure = nonFatal; else -> f.failure = fatal }
            val before = f.reads
            if (fault == "fatal") {
                try { f.policy.claim(stop); fail("fatal must propagate") } catch (problem: AssertionError) { assertSame(fatal, problem) }
            } else {
                val r = f.policy.claim(stop); assertEquals(ClaimResult.DENIED, r.result); assertTrue(r.effects.isEmpty())
            }
            assertEquals(before + 1, f.reads); f.state(Phase.ERROR, Reason.CLEANUP_UNKNOWN)
            stopMetadata(stop, a.session, Reason.USER_STOP)
            f.inert { val r = f.policy.claim(stop); assertEquals(ClaimResult.AUTHORIZED, r.result); assertTrue(r.effects.isEmpty()) }
            f.inert { assertEquals(ClaimResult.DENIED, f.policy.claim(stop).result); f.policy.handle(Event.Cleanup(stop, CleanupOutcome.RELEASED)); f.policy.handle(Event.Tick) }
            f.state(Phase.ERROR, Reason.CLEANUP_UNKNOWN)
        }
    }

    @Test fun f11FaultRevokesStartAndIssuesOnlyOneEmergencyStopWithoutRetainingException() {
        for (listening in listOf(false, true)) for (fault in listOf("negative", "backwards", "throwable", "fatal")) {
            val f = Fixture(); f.now = 1000; val a = if (listening) f.listen() else f.start()
            val fatal = AssertionError("fatal sentinel")
            when (fault) { "negative" -> f.now = -1; "backwards" -> f.now = 999
                "throwable" -> f.failure = Throwable("private diagnostic"); else -> f.failure = fatal }
            val before = f.reads
            if (fault == "fatal") {
                try { f.policy.handle(Event.Tick); fail("fatal must propagate") } catch (problem: AssertionError) { assertSame(fatal, problem) }
            } else {
                val result = f.policy.handle(Event.Tick)
                val stop = result.effects.single(); stopMetadata(stop, a.session, Reason.CLEANUP_UNKNOWN)
                f.inert { assertEquals(ClaimResult.AUTHORIZED, f.policy.claim(stop).result) }
                f.inert { assertTrue(f.policy.handle(Event.Cleanup(stop, CleanupOutcome.RELEASED)).effects.isEmpty()) }
            }
            assertEquals(before + 1, f.reads); f.state(Phase.ERROR, Reason.CLEANUP_UNKNOWN)
            f.inert { assertEquals(ClaimResult.DENIED, f.policy.claim(a).result); assertEquals(Decision.DENIED, f.policy.handle(Event.Start(admission(1000))).decision) }
        }
        val f = Fixture(); f.failure = Throwable("not retained")
        assertTrue(f.policy.handle(Event.Start(admission(0))).effects.isEmpty())
        f.state(Phase.ERROR, Reason.CLEANUP_UNKNOWN, generation = null)
    }

    @Test fun f12FiniteCounterAndDeadlineOverflowUseLiteralLongs() {
        for (time in listOf(9223372036854745807L, 9223372036854745808L)) {
            val f = Fixture(); f.now = time; val r = f.policy.handle(Event.Start(admission(time)))
            if (time == 9223372036854745807L) f.state(Phase.STARTING, deadline = 9223372036854775807L)
            else { assertTrue(r.effects.isEmpty()); f.state(Phase.ERROR, Reason.CLEANUP_UNKNOWN, generation = null) }
        }
        for (time in listOf(9223372036854175807L, 9223372036854175808L)) {
            val f = Fixture(); f.now = time - 1000; val a = f.start(); f.policy.claim(a); f.now = time
            val r = f.policy.handle(Event.Started(a))
            if (time == 9223372036854175807L) f.state(Phase.LISTENING, deadline = 9223372036854775807L)
            else { f.state(Phase.ERROR, Reason.CLEANUP_UNKNOWN); stopMetadata(r.effects.single(), a.session, Reason.CLEANUP_UNKNOWN) }
        }
        for (time in listOf(9223372036854770807L, 9223372036854770808L)) {
            val f = Fixture(); f.now = 9223372036854175807L; val a = f.listen(); f.now = time
            val r = f.policy.handle(Event.Stop(a.session))
            if (time == 9223372036854770807L) f.state(Phase.STOPPING, Reason.USER_STOP, 9223372036854775807L)
            else { f.state(Phase.ERROR, Reason.CLEANUP_UNKNOWN); stopMetadata(r.effects.single(), a.session, Reason.CLEANUP_UNKNOWN) }
        }
        val f = Fixture()
        val field = WakeServiceSessionPolicy::class.java.getDeclaredField("generation")
        field.isAccessible = true; field.setLong(f.policy, 9223372036854775806L)
        f.state(Phase.OFF, generation = null)
        val a = f.start(); f.state(Phase.STARTING, deadline = 30000, generation = 9223372036854775807L)
        val stop = f.stop(a.session); f.policy.claim(stop); f.policy.handle(Event.Cleanup(stop, CleanupOutcome.RELEASED))
        f.state(Phase.OFF, generation = null)
        val denied = f.policy.handle(Event.Start(admission(0))); assertEquals(Decision.DENIED, denied.decision)
        assertTrue(denied.effects.isEmpty()); f.state(Phase.ERROR, Reason.CLEANUP_UNKNOWN, generation = null)
    }

    @Test fun f13f14RetainedViewsAndEqualClockAreStableAndEachEligibleBoundaryReadsOnce() {
        val f = Fixture(); val initial = f.policy.snapshot
        val result = f.policy.handle(Event.Start(admission(0))); val a = result.effects.single()
        val retained = result.snapshot
        try { (result.effects as MutableList<Effect>).clear() }
        catch (_: UnsupportedOperationException) { }
        catch (_: ClassCastException) { }
        assertEquals(1, result.effects.size); assertSame(a, result.effects.single())
        assertEquals(Snapshot(Phase.OFF, null, null, null), initial)
        f.once { assertEquals(ClaimResult.AUTHORIZED, f.policy.claim(a).result) }
        f.once { f.policy.handle(Event.Started(a)) }; f.state(Phase.LISTENING, deadline = 600000)
        f.once { assertEquals(Decision.IGNORED, f.policy.handle(Event.Tick).decision) }
        f.once { assertTrue(f.policy.handle(Event.EnvironmentChanged(a.session, environment(0))).effects.isEmpty()) }
        assertEquals(Snapshot(Phase.STARTING, 1, null, 30000), retained)
        f.once { f.stop(a.session) }
        assertEquals(EffectKind.START_WAKE, a.kind); assertEquals(1, a.id); assertNull(a.reason)
        assertEquals(Snapshot(Phase.STARTING, 1, null, 30000), result.snapshot)
    }

    @Test fun f02AllInvalidAdmissionCannotCreateAuthorityOrConsumeGeneration() {
        val f = Fixture(); f.now = 2000
        val allInvalid = AdmissionFacts(Action.ABSENT, Consent.ABSENT, Foreground.OTHER, Lock.LOCKED,
            Screen.OFF, Permissions.MISSING, Notifications.MISSING, Headset.MISSING,
            Resources.QUARANTINED, Interruption.CALL, -1)
        f.once {
            val result = f.policy.handle(Event.Start(allInvalid))
            assertEquals(Decision.DENIED, result.decision); assertTrue(result.effects.isEmpty())
            assertEquals(Snapshot(Phase.OFF, null, null, null), result.snapshot)
        }
        f.state(Phase.OFF, generation = null)
        val accepted = f.start(admission(2000))
        assertEquals(EffectKind.START_WAKE, accepted.kind)
        f.state(Phase.STARTING, deadline = 32000, generation = 1)
    }

    @Test fun f06AllInvalidRepresentableEnvironmentKeepsPermissionAsHighestPriority() {
        for (listening in listOf(false, true)) for (resources in listOf(Resources.BUSY, Resources.QUARANTINED)) {
            for (interruption in listOf(Interruption.CALL, Interruption.AUDIO_INTERRUPTED)) {
                val f = Fixture(); val a = if (listening) f.listen() else f.start(); f.now = 10000
                val allInvalid = EnvironmentFacts(Foreground.OTHER, Lock.LOCKED, Screen.OFF,
                    Permissions.MISSING, Notifications.MISSING, Headset.MISSING, resources, interruption, -1)
                f.once {
                    val result = f.policy.handle(Event.EnvironmentChanged(a.session, allInvalid))
                    assertEquals(Decision.ACCEPTED, result.decision)
                    assertEquals(Snapshot(Phase.STOPPING, 1, Reason.PERMISSION, 15000), result.snapshot)
                    stopMetadata(result.effects.single(), a.session, Reason.PERMISSION)
                }
                f.state(Phase.STOPPING, Reason.PERMISSION, 15000)
                f.inert { assertEquals(ClaimResult.DENIED, f.policy.claim(a).result) }
            }
        }
    }
}
