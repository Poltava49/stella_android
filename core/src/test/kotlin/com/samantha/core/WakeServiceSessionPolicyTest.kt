package com.samantha.core

import com.samantha.core.WakeServiceSessionPolicy.*
import org.junit.Assert.*
import org.junit.Test

class WakeServiceSessionPolicyTest {
    private class Clock(var now: Long = 1000) {
        var reads = 0
        var failure: Throwable? = null
        fun read(): Long { reads++; failure?.let { throw it }; return now }
    }
    private class Fixture(now: Long = 1000) {
        val clock = Clock(now)
        val policy = WakeServiceSessionPolicy(clock::read)
        fun start(): Effect = policy.handle(Event.Start(admission(clock.now))).effects.single()
        fun listening(): Effect {
            val a = start(); assertEquals(ClaimResult.AUTHORIZED, policy.claim(a).result)
            assertEquals(Decision.ACCEPTED, policy.handle(Event.Started(a)).decision); return a
        }
        fun stopping(): Effect { val a = start(); return policy.handle(Event.Stop(a.session)).effects.single() }
    }
    companion object {
        private fun admission(now: Long) = AdmissionFacts(
            Action.EXPLICIT_ENABLE, Consent.SESSION_SCOPE_ACCEPTED, Foreground.RESUMED, Lock.UNLOCKED,
            Screen.INTERACTIVE, Permissions.READY, Notifications.READY, Headset.SELECTED_READY,
            Resources.IDLE, Interruption.CLEAR, now,
        )
        private fun environment(now: Long) = EnvironmentFacts(
            Foreground.RESUMED, Lock.UNLOCKED, Screen.INTERACTIVE, Permissions.READY,
            Notifications.READY, Headset.SELECTED_READY, Resources.IDLE, Interruption.CLEAR, now,
        )
    }
    private fun state(p: WakeServiceSessionPolicy, phase: Phase, g: Long?, reason: Reason?, deadline: Long?) {
        assertEquals(Snapshot(phase, g, reason, deadline), p.snapshot)
    }
    private fun effect(e: Effect, kind: EffectKind, session: Session, reason: Reason?) {
        assertEquals(kind, e.kind); assertEquals(if (kind == EffectKind.START_WAKE) 1 else 2, e.id)
        assertSame(session, e.session); assertEquals(reason, e.reason)
    }
    private fun inert(f: Fixture, block: () -> Unit) {
        val before = f.policy.snapshot; val reads = f.clock.reads; block()
        assertSame(before, f.policy.snapshot); assertEquals(reads, f.clock.reads)
    }
    @Test fun f01AdmissionFreshnessAndNewOptIn() {
        for (observed in listOf(2000L, 1000L, 999L, 2001L, -1L)) {
            val f = Fixture(2000); state(f.policy, Phase.OFF, null, null, null)
            inert(f) { assertTrue(f.policy.handle(Event.Tick).effects.isEmpty()) }
            val t = f.policy.handle(Event.Start(admission(observed))); assertEquals(1, f.clock.reads)
            if (observed == 2000L || observed == 1000L) {
                assertEquals(Decision.ACCEPTED, t.decision); state(f.policy, Phase.STARTING, 1, null, 32000)
                val a = t.effects.single(); effect(a, EffectKind.START_WAKE, a.session, null)
            } else {
                assertEquals(Decision.DENIED, t.decision); assertTrue(t.effects.isEmpty())
                state(f.policy, Phase.OFF, null, null, null); f.start(); assertEquals(1L, f.policy.snapshot.generation)
            }
        }
        val f = Fixture(0); val c = f.stopping(); f.policy.claim(c)
        f.policy.handle(Event.Cleanup(c, CleanupOutcome.RELEASED)); state(f.policy, Phase.OFF, null, null, null)
        assertEquals(Decision.DENIED, f.policy.handle(Event.Start(admission(0).copy(action = Action.ABSENT))).decision)
        assertEquals(Decision.DENIED, f.policy.handle(Event.Start(admission(0).copy(consent = Consent.ABSENT))).decision)
        f.start(); state(f.policy, Phase.STARTING, 2, null, 30000)
    }
    @Test fun f02EveryAdmissionGuard() {
        val a = admission(2000)
        for (facts in listOf(
            a.copy(action = Action.ABSENT), a.copy(consent = Consent.ABSENT),
            a.copy(foreground = Foreground.OTHER), a.copy(lock = Lock.LOCKED), a.copy(screen = Screen.OFF),
            a.copy(permissions = Permissions.MISSING), a.copy(notifications = Notifications.MISSING),
            a.copy(headset = Headset.MISSING), a.copy(resources = Resources.BUSY),
            a.copy(resources = Resources.QUARANTINED), a.copy(interruption = Interruption.CALL),
            a.copy(interruption = Interruption.AUDIO_INTERRUPTED),
        )) {
            val f = Fixture(2000); val t = f.policy.handle(Event.Start(facts))
            assertEquals(Decision.DENIED, t.decision); assertTrue(t.effects.isEmpty())
            state(f.policy, Phase.OFF, null, null, null); assertEquals(1, f.clock.reads)
            f.start(); assertEquals(1L, f.policy.snapshot.generation)
        }
    }
    @Test fun f03IdentityReplayAndBusy() {
        val p = Fixture(); val q = Fixture(); val a = p.start(); val b = q.start()
        assertNotSame(a, b); assertNotSame(a.session, b.session)
        inert(p) {
            assertEquals(ClaimResult.DENIED, p.policy.claim(b).result)
            for (event in listOf(Event.Started(b), Event.StartFailed(b), Event.Stop(b.session), Event.Match(b.session),
                Event.EnvironmentChanged(b.session, environment(-1)), Event.Cleanup(b, CleanupOutcome.RELEASED))) {
                assertEquals(Decision.IGNORED, p.policy.handle(event).decision)
            }
            assertEquals(Decision.BUSY, p.policy.handle(Event.Start(admission(1000))).decision)
        }
        val c = p.policy.handle(Event.Stop(a.session)).effects.single()
        val d = q.policy.handle(Event.Stop(b.session)).effects.single()
        inert(p) {
            assertEquals(ClaimResult.DENIED, p.policy.claim(d).result)
            assertEquals(Decision.IGNORED, p.policy.handle(Event.Cleanup(d, CleanupOutcome.RELEASED)).decision)
        }
        p.policy.claim(c); p.policy.handle(Event.Cleanup(c, CleanupOutcome.RELEASED)); val second = p.start()
        assertNotSame(second.session, a.session); assertEquals(2L, p.policy.snapshot.generation)
        inert(p) {
            assertEquals(ClaimResult.DENIED, p.policy.claim(a).result)
            for (e in listOf(Event.Started(a), Event.StartFailed(a), Event.Stop(a.session), Event.Cleanup(c, CleanupOutcome.RELEASED))) {
                assertEquals(Decision.IGNORED, p.policy.handle(e).decision)
            }
        }
    }
    @Test fun f04ClaimAndTypedAcknowledgements() {
        val f = Fixture(); val a = f.start()
        inert(f) {
            assertEquals(Decision.IGNORED, f.policy.handle(Event.Started(a)).decision)
            assertEquals(Decision.IGNORED, f.policy.handle(Event.StartFailed(a)).decision)
            assertEquals(Decision.IGNORED, f.policy.handle(Event.Cleanup(a, CleanupOutcome.RELEASED)).decision)
        }
        f.clock.now = 1001; assertEquals(ClaimResult.AUTHORIZED, f.policy.claim(a).result)
        inert(f) { assertEquals(ClaimResult.DENIED, f.policy.claim(a).result) }
        f.clock.now = 1002; assertTrue(f.policy.handle(Event.Started(a)).effects.isEmpty())
        state(f.policy, Phase.LISTENING, 1, null, 601002)
        inert(f) { assertEquals(Decision.IGNORED, f.policy.handle(Event.Started(a)).decision) }
        val other = Fixture(); val b = other.start(); other.policy.claim(b); other.clock.now = 1002
        val c = other.policy.handle(Event.StartFailed(b)).effects.single()
        effect(c, EffectKind.STOP_WAKE, b.session, Reason.ADAPTER_FAILURE)
        state(other.policy, Phase.STOPPING, 1, Reason.ADAPTER_FAILURE, 6002)
    }
    @Test fun f05ContextContinuationAndFreshness() {
        for (listening in listOf(false, true)) for (variant in 0..6) {
            val f = Fixture(); val a = if (listening) f.listening() else f.start(); f.clock.now = 2000
            val e = environment(2000)
            val facts = when (variant) {
                0 -> e.copy(foreground = Foreground.OTHER)
                1 -> e.copy(lock = Lock.LOCKED)
                2 -> e.copy(screen = Screen.OFF)
                3 -> e.copy(observedAtMs = 1000)
                4 -> e.copy(observedAtMs = 999)
                5 -> e.copy(observedAtMs = 2001)
                else -> e.copy(observedAtMs = -1)
            }
            val t = f.policy.handle(Event.EnvironmentChanged(a.session, facts))
            assertEquals(if (listening && variant < 4 || variant == 3) 0 else 1, t.effects.size)
            if (t.effects.isEmpty()) state(f.policy, if (listening) Phase.LISTENING else Phase.STARTING,
                1, null, if (listening) 601000 else 31000)
            else { state(f.policy, Phase.STOPPING, 1, Reason.START_CONTEXT_LOST, 7000)
                assertEquals(ClaimResult.DENIED, f.policy.claim(a).result) }
        }
    }
    @Test fun f06HazardsAndCommonPriority() {
        val hazards: List<Pair<Reason, (EnvironmentFacts) -> EnvironmentFacts>> = listOf(
            Reason.PERMISSION to { e -> e.copy(permissions = Permissions.MISSING) },
            Reason.NOTIFICATIONS to { e -> e.copy(notifications = Notifications.MISSING) },
            Reason.HEADSET to { e -> e.copy(headset = Headset.MISSING) },
            Reason.CALL to { e -> e.copy(interruption = Interruption.CALL) },
            Reason.AUDIO_INTERRUPTED to { e -> e.copy(interruption = Interruption.AUDIO_INTERRUPTED) },
            Reason.QUARANTINED to { e -> e.copy(resources = Resources.QUARANTINED) },
            Reason.BUSY to { e -> e.copy(resources = Resources.BUSY) },
            Reason.START_CONTEXT_LOST to { e -> e.copy(observedAtMs = -1) },
        )
        for (listening in listOf(false, true)) {
            for (i in hazards.indices) for (j in i until hazards.size) {
                if (i == 3 && j == 4 || i == 5 && j == 6) continue
                val f = Fixture(); val a = if (listening) f.listening() else f.start(); f.clock.now = 10000
                val facts = hazards[i].second(hazards[j].second(environment(10000)))
                val t = f.policy.handle(Event.EnvironmentChanged(a.session, facts))
                state(f.policy, Phase.STOPPING, 1, hazards[i].first, 15000)
                effect(t.effects.single(), EffectKind.STOP_WAKE, a.session, hazards[i].first)
            }
            for (time in listOf(8999L, 10001L, -1L)) for (missing in listOf(false, true)) {
                val f = Fixture(); val a = if (listening) f.listening() else f.start(); f.clock.now = 10000
                val t = f.policy.handle(Event.EnvironmentChanged(a.session, environment(time).copy(
                    permissions = if (missing) Permissions.MISSING else Permissions.READY,
                    foreground = Foreground.OTHER, lock = Lock.LOCKED,
                )))
                val reason = if (missing) Reason.PERMISSION else Reason.START_CONTEXT_LOST
                state(f.policy, Phase.STOPPING, 1, reason, 15000); assertEquals(reason, t.effects.single().reason)
            }
        }
    }
    @Test fun f07StopAndMatchHaveOnlyStopEffect() {
        for (listening in listOf(false, true)) for (match in listOf(false, true)) {
            val f = Fixture(); val a = if (listening) f.listening() else f.start()
            val c = f.policy.handle(if (match) Event.Match(a.session) else Event.Stop(a.session)).effects.single()
            val reason = if (match) Reason.MATCH else Reason.USER_STOP
            state(f.policy, Phase.STOPPING, 1, reason, 6000); effect(c, EffectKind.STOP_WAKE, a.session, reason)
            inert(f) {
                for (e in listOf(Event.Stop(a.session), Event.Match(a.session), Event.Started(a), Event.StartFailed(a),
                    Event.EnvironmentChanged(a.session, environment(-1)))) {
                    assertEquals(Decision.IGNORED, f.policy.handle(e).decision)
                }
                assertEquals(Decision.BUSY, f.policy.handle(Event.Start(admission(1000))).decision)
            }
        }
    }
    @Test fun f08QueuedStartRevokedAndRetainedValuesImmutable() {
        for (claimed in listOf(false, true)) {
            val f = Fixture(); val t = f.policy.handle(Event.Start(admission(1000))); val a = t.effects.single()
            if (claimed) f.policy.claim(a)
            val stopTransition = f.policy.handle(Event.Stop(a.session)); val c = stopTransition.effects.single()
            inert(f) {
                assertEquals(ClaimResult.DENIED, f.policy.claim(a).result)
                assertEquals(Decision.IGNORED, f.policy.handle(Event.Started(a)).decision)
                assertEquals(Decision.IGNORED, f.policy.handle(Event.StartFailed(a)).decision)
            }
            f.policy.claim(c); f.policy.handle(Event.Cleanup(c, CleanupOutcome.RELEASED)); f.start()
            assertEquals(Snapshot(Phase.STARTING, 1, null, 31000), t.snapshot)
            assertSame(a, t.effects.single()); assertSame(c, stopTransition.effects.single())
            effect(c, EffectKind.STOP_WAKE, a.session, Reason.USER_STOP)
            try {
                @Suppress("UNCHECKED_CAST")
                (t.effects as MutableList<Effect>).clear()
                fail("Caller mutated effects")
            } catch (_: UnsupportedOperationException) { }
        }
    }
    @Test fun f09StartupAndListeningDeadlinePrecedesEvent() {
        for (time in listOf(29999L, 30000L, 30001L)) {
            val f = Fixture(0); val a = f.start(); f.clock.now = time; val outcome = f.policy.claim(a)
            if (time == 29999L) {
                assertEquals(ClaimResult.AUTHORIZED, outcome.result); assertTrue(outcome.effects.isEmpty())
                f.policy.handle(Event.Started(a)); state(f.policy, Phase.LISTENING, 1, null, 629999)
            } else {
                assertEquals(ClaimResult.DENIED, outcome.result)
                state(f.policy, Phase.STOPPING, 1, Reason.TIMEOUT, time + 5000)
                assertEquals(Reason.TIMEOUT, outcome.effects.single().reason)
            }
        }
        for (kind in 0..5) {
            val f = Fixture(0); val a = f.start(); f.policy.claim(a); f.clock.now = 30000
            val event = when (kind) {
                0 -> Event.Started(a)
                1 -> Event.StartFailed(a)
                2 -> Event.Stop(a.session)
                3 -> Event.Match(a.session)
                4 -> Event.EnvironmentChanged(a.session, environment(-1).copy(permissions = Permissions.MISSING))
                else -> Event.Tick
            }
            val t = f.policy.handle(event); state(f.policy, Phase.STOPPING, 1, Reason.TIMEOUT, 35000)
            assertEquals(Reason.TIMEOUT, t.effects.single().reason)
        }
        for (time in listOf(599999L, 600000L, 600001L, 700000L)) for (kind in 0..3) {
            val f = Fixture(0); val a = f.listening(); f.clock.now = time
            val event = when (kind) {
                0 -> Event.Tick
                1 -> Event.Stop(a.session)
                2 -> Event.Match(a.session)
                else -> Event.EnvironmentChanged(a.session, environment(time))
            }
            val t = f.policy.handle(event)
            if (time >= 600000) {
                state(f.policy, Phase.STOPPING, 1, Reason.TIMEOUT, time + 5000)
                assertEquals(Reason.TIMEOUT, t.effects.single().reason)
            } else if (kind == 0 || kind == 3) {
                state(f.policy, Phase.LISTENING, 1, null, 600000); assertTrue(t.effects.isEmpty())
            } else assertEquals(if (kind == 1) Reason.USER_STOP else Reason.MATCH, t.effects.single().reason)
        }
    }
    @Test fun f10CleanupBoundariesAndPreservedPendingStop() {
        for (time in listOf(5999L, 6000L, 6001L)) for (outcome in CleanupOutcome.values()) {
            val f = Fixture(); val c = f.stopping()
            inert(f) { assertEquals(Decision.IGNORED, f.policy.handle(Event.Cleanup(c, outcome)).decision) }
            f.policy.claim(c); f.clock.now = time
            assertTrue(f.policy.handle(Event.Cleanup(c, outcome)).effects.isEmpty())
            if (time == 5999L && outcome == CleanupOutcome.RELEASED) state(f.policy, Phase.OFF, null, null, null)
            else state(f.policy, Phase.ERROR, 1, Reason.CLEANUP_UNKNOWN, null)
        }
        for (time in listOf(5999L, 6000L, 6001L)) {
            val f = Fixture(); val c = f.stopping(); f.clock.now = time; val first = f.policy.claim(c)
            assertTrue(first.effects.isEmpty())
            if (time == 5999L) assertEquals(ClaimResult.AUTHORIZED, first.result)
            else {
                assertEquals(ClaimResult.DENIED, first.result); state(f.policy, Phase.ERROR, 1, Reason.CLEANUP_UNKNOWN, null)
                val reads = f.clock.reads; f.clock.failure = AssertionError("Unexpected read")
                assertEquals(ClaimResult.AUTHORIZED, f.policy.claim(c).result); assertEquals(reads, f.clock.reads)
                effect(c, EffectKind.STOP_WAKE, c.session, Reason.USER_STOP)
                inert(f) {
                    assertEquals(ClaimResult.DENIED, f.policy.claim(c).result)
                    assertEquals(Decision.IGNORED, f.policy.handle(Event.Cleanup(c, CleanupOutcome.RELEASED)).decision)
                    assertEquals(Decision.DENIED, f.policy.handle(Event.Start(admission(time))).decision)
                    assertEquals(Decision.IGNORED, f.policy.handle(Event.Tick).decision)
                }
            }
        }
        val f = Fixture(); val c = f.stopping(); f.policy.claim(c); f.clock.now = 6000
        assertTrue(f.policy.handle(Event.Tick).effects.isEmpty())
        inert(f) { assertEquals(ClaimResult.DENIED, f.policy.claim(c).result) }
    }
    @Test fun f11ClockFaultsFailClosedAndFatalIdentity() {
        for (phase in 0..3) for (failure in 0..3) {
            val f = Fixture()
            val a = when (phase) { 0 -> null; 1 -> f.start(); 2 -> f.listening(); else -> f.stopping() }
            val sentinel = AssertionError("sentinel")
            when (failure) {
                0 -> f.clock.now = -1
                1 -> f.clock.now = if (phase == 0) -1 else 999
                2 -> f.clock.failure = IllegalStateException("not retained")
                else -> f.clock.failure = sentinel
            }
            val beforeReads = f.clock.reads; var effects = emptyList<Effect>()
            try {
                if (phase == 3) {
                    val claim = f.policy.claim(a!!); assertEquals(ClaimResult.DENIED, claim.result); effects = claim.effects
                } else effects = f.policy.handle(if (phase == 0) Event.Start(admission(1000)) else Event.Tick).effects
                assertNotEquals(3, failure)
            } catch (problem: AssertionError) { assertEquals(3, failure); assertSame(sentinel, problem) }
            assertEquals(beforeReads + 1, f.clock.reads)
            state(f.policy, Phase.ERROR, if (phase == 0) null else 1, Reason.CLEANUP_UNKNOWN, null)
            if (phase == 3) {
                assertTrue(effects.isEmpty()); val reads = f.clock.reads
                assertEquals(ClaimResult.AUTHORIZED, f.policy.claim(a!!).result); assertEquals(reads, f.clock.reads)
                assertEquals(Reason.USER_STOP, a.reason)
                inert(f) { assertEquals(ClaimResult.DENIED, f.policy.claim(a).result) }
            } else if (phase > 0 && failure != 3) {
                val c = effects.single(); effect(c, EffectKind.STOP_WAKE, a!!.session, Reason.CLEANUP_UNKNOWN)
                val reads = f.clock.reads; assertEquals(ClaimResult.AUTHORIZED, f.policy.claim(c).result)
                assertEquals(reads, f.clock.reads)
            } else assertTrue(effects.isEmpty())
        }
    }
    @Test fun f12FiniteOverflowFixtures() {
        val exact = Fixture(9223372036854745807L); exact.start()
        state(exact.policy, Phase.STARTING, 1, null, Long.MAX_VALUE)
        val overflow = Fixture(9223372036854745808L)
        assertTrue(overflow.policy.handle(Event.Start(admission(overflow.clock.now))).effects.isEmpty())
        state(overflow.policy, Phase.ERROR, null, Reason.CLEANUP_UNKNOWN, null)
        for (time in listOf(9223372036854175807L, 9223372036854175808L)) {
            val f = Fixture(time - 1000); val a = f.start(); f.policy.claim(a); f.clock.now = time
            val t = f.policy.handle(Event.Started(a))
            if (time == 9223372036854175807L) state(f.policy, Phase.LISTENING, 1, null, Long.MAX_VALUE)
            else { state(f.policy, Phase.ERROR, 1, Reason.CLEANUP_UNKNOWN, null)
                assertEquals(EffectKind.STOP_WAKE, t.effects.single().kind) }
        }
        for (time in listOf(9223372036854770807L, 9223372036854770808L)) {
            val f = Fixture(9223372036854174807L); val a = f.start(); f.policy.claim(a)
            f.clock.now = 9223372036854175807L; f.policy.handle(Event.Started(a)); f.clock.now = time
            val c = f.policy.handle(Event.Stop(a.session)).effects.single()
            if (time == 9223372036854770807L) state(f.policy, Phase.STOPPING, 1, Reason.USER_STOP, Long.MAX_VALUE)
            else {
                state(f.policy, Phase.ERROR, 1, Reason.CLEANUP_UNKNOWN, null); assertEquals(Reason.CLEANUP_UNKNOWN, c.reason)
                val reads = f.clock.reads; assertEquals(ClaimResult.AUTHORIZED, f.policy.claim(c).result)
                assertEquals(reads, f.clock.reads)
            }
        }
        val f = Fixture(); state(f.policy, Phase.OFF, null, null, null)
        val counter = WakeServiceSessionPolicy::class.java.getDeclaredField("generation")
        counter.isAccessible = true; counter.setLong(f.policy, Long.MAX_VALUE - 1)
        state(f.policy, Phase.OFF, null, null, null)
        val c = f.stopping(); assertEquals(Long.MAX_VALUE, f.policy.snapshot.generation)
        f.policy.claim(c); f.policy.handle(Event.Cleanup(c, CleanupOutcome.RELEASED))
        assertTrue(f.policy.handle(Event.Start(admission(1000))).effects.isEmpty())
        state(f.policy, Phase.ERROR, null, Reason.CLEANUP_UNKNOWN, null)
    }
    @Test fun f13NoPublicHandleIssuanceOrCopy() {
        for (type in listOf(Session::class.java, Effect::class.java)) {
            assertTrue(type.isInterface); assertEquals(0, type.constructors.size)
            assertTrue(type.methods.none { it.name == "copy" || it.name.startsWith("set") })
        }
        val f = Fixture(); val a = f.start()
        assertTrue(java.lang.reflect.Modifier.isPrivate(a.javaClass.modifiers))
        assertTrue(java.lang.reflect.Modifier.isPrivate(a.session.javaClass.modifiers))
    }
    @Test fun f14ExactlyOneReadWithSuccessiveClockValuesAndInertNoRead() {
        var reads = 0; val p = WakeServiceSessionPolicy { 1000L + reads++ }
        val t = p.handle(Event.Start(admission(1000))); val a = t.effects.single()
        assertEquals(1, reads); assertEquals(31000L, t.snapshot.deadlineElapsedMs)
        p.claim(a); assertEquals(2, reads); p.handle(Event.Started(a)); assertEquals(3, reads)
        state(p, Phase.LISTENING, 1, null, 601002)
        val q = Fixture(); val foreign = q.start()
        assertEquals(ClaimResult.DENIED, p.claim(foreign).result)
        assertEquals(Decision.IGNORED, p.handle(Event.Stop(foreign.session)).decision)
        assertEquals(Decision.BUSY, p.handle(Event.Start(admission(1000))).decision); assertEquals(3, reads)
    }
}
