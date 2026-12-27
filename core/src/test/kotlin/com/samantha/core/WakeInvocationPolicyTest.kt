package com.samantha.core

import com.samantha.core.WakeInvocationPolicy.*
import org.junit.Assert.*
import org.junit.Test

class WakeInvocationPolicyTest {
    private class F {
        var now = 1000L
        var reads = 0
        var failure: Throwable? = null
        val policy = WakeInvocationPolicy { reads++; failure?.let { throw it }; now }
        fun start() { assertEquals(Admission.ACCEPTED, policy.beginGeneration(1)) }
        fun match() { start(); assertEquals(Admission.ACCEPTED, policy.recordMatch(1, Ceiling.FOREGROUND_AUTO_CAPTURE, true)) }
        fun issue(): Invocation { match(); return (policy.cleanupConfirmed(1, true, facts()) as CleanupResult.ISSUED).invocation }
        fun state(phase: Phase, g: Long? = 1, expiry: Long? = null) = assertEquals(Snapshot(phase, g, expiry), policy.snapshot)
        fun inert(action: () -> Unit) { val old = policy.snapshot; val n = reads; action(); assertEquals(old, policy.snapshot); assertEquals(n, reads) }
    }
    companion object {
        private fun facts() = FreshFacts(true, true, true, true, true, true, true, true, false, false, true, true)
    }
    @Test fun generationAndAcknowledgementAreExplicit() {
        val f = F(); f.state(Phase.EMPTY, null)
        for (g in listOf(0L, -1)) { val n = f.reads; assertEquals(Admission.DENIED, f.policy.beginGeneration(g)); f.state(Phase.REVOKED, null); assertEquals(n, f.reads) }
        f.start(); f.state(Phase.ARMED)
        f.inert { assertEquals(Admission.DENIED, f.policy.recordMatch(1, Ceiling.FOREGROUND_AUTO_CAPTURE, false)); assertSame(CleanupResult.DENIED, f.policy.cleanupConfirmed(1, true, facts())) }
        f.policy.recordMatch(1, Ceiling.FOREGROUND_AUTO_CAPTURE, true); f.state(Phase.WAIT_CLEANUP)
        f.inert { f.policy.recordMatch(1, Ceiling.NOTIFICATION_ONLY, true); f.policy.cleanupConfirmed(2, true, facts()) }
        val token = (f.policy.cleanupConfirmed(1, true, facts()) as CleanupResult.ISSUED).invocation; f.state(Phase.READY, expiry = 6000)
        f.inert { assertSame(CleanupResult.DENIED, f.policy.cleanupConfirmed(1, true, facts())) }
        assertEquals(ConsumeResult.RESERVED, f.policy.consume(token, facts())); f.state(Phase.CONSUMED, expiry = 6000)
        assertEquals(BeginResult.AUTHORIZED, f.policy.authorizeBegin(token, facts())); f.state(Phase.SPENT)
        f.inert { f.policy.authorizeBegin(token, facts()); f.policy.consume(token, facts()) }
        assertEquals(Admission.ACCEPTED, f.policy.beginGeneration(2)); f.state(Phase.ARMED, 2)
        for (g in listOf(2L, 1, 0, -1)) { val n = f.reads; assertEquals(Admission.DENIED, f.policy.beginGeneration(g)); f.state(Phase.REVOKED, 2); assertEquals(n, f.reads) }
        assertEquals(Admission.ACCEPTED, f.policy.beginGeneration(Long.MAX_VALUE)); f.state(Phase.ARMED, Long.MAX_VALUE)
        assertEquals(Admission.DENIED, f.policy.beginGeneration(Long.MAX_VALUE)); f.state(Phase.REVOKED, Long.MAX_VALUE)
    }
    @Test fun cleanupFailureAndBackgroundNeverIssue() {
        for (kind in 0..2) {
            val f = F(); f.start()
            f.policy.recordMatch(1, if (kind == 1) Ceiling.NOTIFICATION_ONLY else Ceiling.FOREGROUND_AUTO_CAPTURE, true)
            if (kind == 2) f.policy.revoke(1)
            assertSame(CleanupResult.DENIED, f.policy.cleanupConfirmed(1, kind != 0, facts()))
            f.state(if (kind == 0) Phase.ERROR else Phase.REVOKED)
            f.inert { f.policy.cleanupConfirmed(1, true, facts()) }
            if (kind == 0) f.inert { f.policy.revoke(1); assertEquals(Admission.DENIED, f.policy.beginGeneration(2)) }
        }
    }
    @Test fun eachFactIsFreshAndTargetFactsApplyOnlyToTarget() {
        val broken = listOf(
            facts().copy(resumed = false), facts().copy(unlocked = false), facts().copy(interactive = false),
            facts().copy(permissionsReady = false), facts().copy(notificationsReady = false), facts().copy(headsetReady = false),
            facts().copy(audioIdle = false), facts().copy(inferenceIdle = false), facts().copy(quarantined = true), facts().copy(knownInterruption = true),
            facts().copy(targetResumed = false), facts().copy(trustedTargetAck = false),
        )
        for ((i, bad) in broken.withIndex()) {
            val issuance = F(); issuance.match(); val result = issuance.policy.cleanupConfirmed(1, true, bad)
            if (i < 10) { assertSame(CleanupResult.DENIED, result); issuance.state(Phase.REVOKED) }
            else { assertTrue(result is CleanupResult.ISSUED); issuance.state(Phase.READY, expiry = 6000) }
            for (final in listOf(false, true)) {
                val f = F(); val token = f.issue()
                if (final) { f.policy.consume(token, facts()); assertEquals(BeginResult.DENIED, f.policy.authorizeBegin(token, bad)) }
                else assertEquals(ConsumeResult.DENIED, f.policy.consume(token, bad))
                f.state(Phase.REVOKED); f.inert { f.policy.consume(token, facts()); f.policy.authorizeBegin(token, facts()) }
            }
        }
    }
    @Test fun identityRevocationAndReservationAreSingleUse() {
        for (reserved in listOf(false, true)) {
            val a = F(); val ta = a.issue(); val b = F(); val tb = b.issue()
            if (reserved) b.policy.consume(tb, facts())
            b.failure = Error()
            b.inert { assertEquals(ConsumeResult.DENIED, b.policy.consume(ta, facts())); assertEquals(BeginResult.DENIED, b.policy.authorizeBegin(ta, facts())); b.policy.revoke(2) }
            b.failure = null
            if (reserved) assertEquals(BeginResult.AUTHORIZED, b.policy.authorizeBegin(tb, facts()))
            else assertEquals(ConsumeResult.RESERVED, b.policy.consume(tb, facts()))
            b.policy.revoke(1); b.state(Phase.REVOKED)
            val c = F(); val tc = c.issue(); if (reserved) c.policy.consume(tc, facts())
            c.policy.beginGeneration(2); c.policy.recordMatch(2, Ceiling.FOREGROUND_AUTO_CAPTURE, true)
            val next = (c.policy.cleanupConfirmed(2, true, facts()) as CleanupResult.ISSUED).invocation
            assertNotSame(tc, next); c.inert { c.policy.consume(tc, facts()); c.policy.authorizeBegin(tc, facts()); c.policy.revoke(1) }
        }
        val f = F(); val t = f.issue(); f.policy.consume(t, facts()); val reads = f.reads; f.failure = Error()
        assertEquals(ConsumeResult.DENIED, f.policy.consume(t, facts())); assertEquals(reads, f.reads); f.state(Phase.REVOKED)
        f.inert { f.policy.authorizeBegin(t, facts()) }
        val fresh = F(); fresh.inert { fresh.policy.consume(t, facts()); fresh.policy.authorizeBegin(t, facts()) }
    }
    @Test fun inclusiveExpiryAndOverflowUseLiteralTimes() {
        for (time in listOf(5999L, 6000, 6001)) for (operation in listOf("consume", "authorize", "tickReady", "tickConsumed")) {
            val f = F(); val t = f.issue()
            if (operation in listOf("authorize", "tickConsumed")) { f.now = 1001; f.policy.consume(t, facts()) }
            f.now = time; val n = f.reads
            when (operation) {
                "consume" -> assertEquals(if (time < 6000) ConsumeResult.RESERVED else ConsumeResult.DENIED, f.policy.consume(t, facts()))
                "authorize" -> assertEquals(if (time < 6000) BeginResult.AUTHORIZED else BeginResult.DENIED, f.policy.authorizeBegin(t, facts()))
                else -> f.policy.tick()
            }
            assertEquals(n + 1, f.reads)
            if (time >= 6000) f.state(Phase.REVOKED)
            else when (operation) {
                "authorize" -> f.state(Phase.SPENT)
                "tickReady" -> f.state(Phase.READY, expiry = 6000)
                else -> f.state(Phase.CONSUMED, expiry = 6000)
            }
        }
        val f = F(); val t = f.issue(); f.now = 5999; f.policy.consume(t, facts()); f.now = 6000
        assertEquals(BeginResult.DENIED, f.policy.authorizeBegin(t, facts())); f.state(Phase.REVOKED)
        for (safe in listOf(true, false)) {
            val max = F(); max.match(); max.now = Long.MAX_VALUE - 5000 + if (safe) 0 else 1
            val result = max.policy.cleanupConfirmed(1, true, facts())
            if (safe) { assertTrue(result is CleanupResult.ISSUED); max.state(Phase.READY, expiry = Long.MAX_VALUE); max.now = Long.MAX_VALUE; max.policy.tick(); max.state(Phase.REVOKED) }
            else { assertSame(CleanupResult.DENIED, result); max.state(Phase.ERROR) }
        }
    }
    @Test fun singleClockSnapshotAndInactiveOperations() {
        var now = 1000L; var reads = 0
        val policy = WakeInvocationPolicy { reads++; now++ }
        assertEquals(Admission.ACCEPTED, policy.beginGeneration(1)); assertEquals(1, reads)
        assertEquals(Admission.ACCEPTED, policy.recordMatch(1, Ceiling.FOREGROUND_AUTO_CAPTURE, true)); assertEquals(2, reads)
        val token = (policy.cleanupConfirmed(1, true, facts()) as CleanupResult.ISSUED).invocation
        assertEquals(3, reads); assertEquals(Snapshot(Phase.READY, 1, 6002), policy.snapshot)
        assertEquals(BeginResult.DENIED, policy.authorizeBegin(token, facts())); assertEquals(3, reads)
        policy.tick(); assertEquals(4, reads)
        assertEquals(ConsumeResult.RESERVED, policy.consume(token, facts())); assertEquals(5, reads)
        assertEquals(Snapshot(Phase.CONSUMED, 1, 6002), policy.snapshot)
        assertEquals(BeginResult.AUTHORIZED, policy.authorizeBegin(token, facts())); assertEquals(6, reads)
        policy.tick(); policy.revoke(99); assertEquals(6, reads)
        val both = F(); both.match()
        assertTrue(both.policy.cleanupConfirmed(1, true, facts().copy(targetResumed = false, trustedTargetAck = false)) is CleanupResult.ISSUED)
        val f = F(); f.start(); f.failure = Error()
        f.inert { f.policy.tick(); f.policy.recordMatch(1, Ceiling.FOREGROUND_AUTO_CAPTURE, false); f.policy.cleanupConfirmed(1, true, facts()) }
    }
    @Test fun maximumTimeAndInvalidTickDropCapabilities() {
        for (operation in listOf("consume", "authorize")) for (at in listOf(Long.MAX_VALUE - 1, Long.MAX_VALUE)) {
            val f = F(); f.match(); f.now = Long.MAX_VALUE - 5000
            val token = (f.policy.cleanupConfirmed(1, true, facts()) as CleanupResult.ISSUED).invocation
            if (operation == "authorize") f.policy.consume(token, facts())
            f.now = at
            if (operation == "consume") assertEquals(if (at < Long.MAX_VALUE) ConsumeResult.RESERVED else ConsumeResult.DENIED, f.policy.consume(token, facts()))
            else assertEquals(if (at < Long.MAX_VALUE) BeginResult.AUTHORIZED else BeginResult.DENIED, f.policy.authorizeBegin(token, facts()))
            if (at == Long.MAX_VALUE) f.state(Phase.REVOKED)
            else if (operation == "consume") f.state(Phase.CONSUMED, expiry = Long.MAX_VALUE) else f.state(Phase.SPENT)
        }
        for (consumed in listOf(false, true)) for (invalid in listOf(-1L, 999L)) {
            val f = F(); val token = f.issue(); if (consumed) f.policy.consume(token, facts())
            f.now = invalid; f.policy.tick(); f.state(Phase.ERROR)
            f.now = 1000; f.inert { f.policy.consume(token, facts()); f.policy.authorizeBegin(token, facts()); f.policy.beginGeneration(2) }
        }
        val f = F(); val token = f.issue(); f.failure = Throwable()
        assertEquals(Admission.DENIED, f.policy.beginGeneration(2)); f.state(Phase.ERROR)
        f.failure = null; f.inert { f.policy.consume(token, facts()) }
    }
    @Test fun opaqueHandleAndPrivateFinalIssuedObject() {
        val f = F(); val token = f.issue()
        assertTrue(Invocation::class.java.isInterface)
        assertTrue(java.lang.reflect.Modifier.isPrivate(token.javaClass.modifiers))
        assertTrue(java.lang.reflect.Modifier.isFinal(token.javaClass.modifiers))
        assertEquals("Invocation", token.toString())
        assertFalse(token is java.io.Serializable)
        assertTrue(token.javaClass.methods.none { it.name == "copy" })
        assertTrue(Snapshot::class.java.declaredFields.none { Invocation::class.java.isAssignableFrom(it.type) })
    }
    @Test fun clockFailuresCloseBeforeThrowAndNeverRecover() {
        for (operation in 0..5) for (failure in listOf(Throwable("sentinel"), RuntimeException("sentinel"), Error("sentinel"))) {
            val f = F()
            var token: Invocation? = null
            when (operation) { 1 -> f.start(); 2 -> f.match(); in 3..5 -> { token = f.issue(); if (operation == 4) f.policy.consume(token, facts()) } }
            f.failure = failure; val reads = f.reads
            try {
                when (operation) {
                    0 -> assertEquals(Admission.DENIED, f.policy.beginGeneration(1))
                    1 -> assertEquals(Admission.DENIED, f.policy.recordMatch(1, Ceiling.FOREGROUND_AUTO_CAPTURE, true))
                    2 -> assertSame(CleanupResult.DENIED, f.policy.cleanupConfirmed(1, true, facts()))
                    3 -> assertEquals(ConsumeResult.DENIED, f.policy.consume(token!!, facts()))
                    4 -> assertEquals(BeginResult.DENIED, f.policy.authorizeBegin(token!!, facts()))
                    else -> f.policy.tick()
                }
                assertFalse(failure is Error)
            } catch (caught: Error) { assertSame(failure, caught) }
            assertEquals(reads + 1, f.reads); f.state(Phase.ERROR, if (operation == 0) null else 1)
            f.failure = null; f.inert { f.policy.beginGeneration(2); f.policy.revoke(1); f.policy.tick() }
        }
        val negative = F(); negative.now = -1; negative.policy.beginGeneration(1); negative.state(Phase.ERROR, null)
        val backward = F(); backward.start(); backward.now = 999; backward.policy.recordMatch(1, Ceiling.FOREGROUND_AUTO_CAPTURE, true); backward.state(Phase.ERROR)
        for (reserved in listOf(false, true)) {
            val f = F(); val token = f.issue(); if (reserved) f.policy.consume(token, facts())
            f.now = -1
            if (reserved) f.policy.authorizeBegin(token, facts()) else f.policy.consume(token, facts())
            f.state(Phase.ERROR)
        }
    }
}
