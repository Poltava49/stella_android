package com.samantha.core

import org.junit.Assert.*
import org.junit.Test

/** Independent S86/P86 contract fixtures; pure authorities only, no Android latch reset. */
class RuntimeAdmissionIndependentTest {
    private fun lease(gate: InferenceOwnership) = checkNotNull(gate.acquire(InferenceKind.LLM))
    private fun publication(gate: InferenceOwnership, lease: InferenceLease) = checkNotNull(gate.publication(lease))
    private fun denial(actual: OwnerAllocation, reason: OwnerDenialReason) {
        assertTrue(actual is OwnerAllocation.Denied)
        assertEquals(reason, (actual as OwnerAllocation.Denied).reason)
    }

    @Test fun requestIsImmediateDenialButCommitWaitsOwnPublicationFinish() {
        val authority = RuntimeAdmissionAuthority()
        val inference = InferenceOwnership(authority)
        val audio = AudioOwnership(authority)
        assertEquals(ProcessQuarantinePhase.CLEAR, authority.snapshot.phase)
        assertNull(authority.snapshot.reason)
        assertFalse(authority.snapshot.quarantined)
        val a = lease(inference)
        val receipt = publication(inference, a)
        val admitted = checkNotNull(authority.beginPublication(receipt))
        val request = authority.requestQuarantineUnknown()
        assertSame(request, authority.requestQuarantineUnknown())
        assertEquals(ProcessQuarantinePhase.REQUESTED, authority.snapshot.phase)
        assertEquals(ProcessQuarantineReason.UNKNOWN_CROSS_RESOURCE, authority.snapshot.reason)
        assertTrue(authority.snapshot.quarantined)
        assertFalse(authority.commitQuarantine(request))
        assertNull(authority.beginPublication(receipt))
        assertNull(inference.beginUse(a))
        assertFalse(inference.canExecute(a))
        assertFalse(audio.acquire(0, AudioKind.DIAGNOSTIC))
        assertNull(InferenceOwnership(authority).acquire(InferenceKind.DICTATION))
        denial(authority.nextOwner(), OwnerDenialReason.QUARANTINED)
        // Already-admitted callback may finish before commit; no new publication admission.
        assertTrue(authority.finishPublication(admitted))
        assertFalse(authority.finishPublication(admitted))
        assertTrue(authority.commitQuarantine(request))
        assertFalse(authority.commitQuarantine(request))
        assertSame(request, authority.requestQuarantineUnknown())
        assertEquals(ProcessQuarantinePhase.COMMITTED, authority.snapshot.phase)
        assertNull(authority.beginPublication(receipt))
        assertTrue(inference.complete(a, true)) // own cleanup remains possible under global deny
        assertNull(inference.acquire(InferenceKind.LLM))
    }

    @Test fun foreignPublicationAndQuarantineCapabilitiesCannotFinishOrCommitOwnWork() {
        val a = RuntimeAdmissionAuthority()
        val b = RuntimeAdmissionAuthority()
        val ga = InferenceOwnership(a)
        val gb = InferenceOwnership(b)
        val ra = publication(ga, lease(ga))
        val rb = publication(gb, lease(gb))
        val pa = checkNotNull(a.beginPublication(ra))
        val pb = checkNotNull(b.beginPublication(rb))
        assertNull(a.beginPublication(rb))
        assertFalse(a.finishPublication(pb))
        assertFalse(a.revokePublication(rb))
        assertFalse(a.closePublication(rb))
        assertFalse(a.closePublication(ra))
        val qa = a.requestQuarantineUnknown()
        val qb = b.requestQuarantineUnknown()
        assertFalse(a.commitQuarantine(qb))
        assertFalse(a.commitQuarantine(qa)) // foreign finish did not remove own active callback
        assertTrue(a.finishPublication(pa))
        assertTrue(a.commitQuarantine(qa))
        assertFalse(b.commitQuarantine(qb))
        assertTrue(b.finishPublication(pb))
        assertTrue(b.commitQuarantine(qb))
    }

    @Test fun retainedReceiptDoesNotHoldResourceOrInterfereWithDifferentOwnerLease() {
        val authority = RuntimeAdmissionAuthority()
        val gate = InferenceOwnership(authority)
        val a = lease(gate)
        val receiptA = publication(gate, a)
        assertSame(receiptA, gate.publication(a))
        val operationA = checkNotNull(gate.beginUse(a))
        // A stream publication is independent of the sole occupied operation slot.
        val streamA = checkNotNull(authority.beginPublication(receiptA))
        assertNull(gate.beginUse(a))
        assertTrue(authority.finishPublication(streamA))
        assertEquals(UseCompletion.CURRENT, gate.finishUse(operationA))
        assertTrue(gate.complete(a, true))
        assertFalse(gate.snapshot.busy)
        val b = lease(gate)
        val receiptB = publication(gate, b)
        assertNotSame(receiptA, receiptB)
        val heldFinalA = checkNotNull(authority.beginPublication(receiptA))
        assertTrue(gate.canExecute(b))
        assertNull(authority.beginPublication(receiptB))
        assertTrue(authority.finishPublication(heldFinalA))
        assertTrue(authority.closePublication(receiptA))
        assertTrue(gate.canExecute(b))
        assertFalse(gate.complete(a, true))
        assertTrue(gate.complete(b, true))
    }

    @Test fun revokeAndCloseAreOwnMonotonicButNeverFinishActiveCallback() {
        val authority = RuntimeAdmissionAuthority()
        val gate = InferenceOwnership(authority)
        val a = lease(gate)
        val receipt = publication(gate, a)
        val running = checkNotNull(authority.beginPublication(receipt))
        assertTrue(authority.revokePublication(receipt))
        assertFalse(authority.revokePublication(receipt))
        assertNull(gate.publication(a)) // no second OPEN receipt for same grant
        assertNull(authority.beginPublication(receipt))
        assertFalse(authority.closePublication(receipt))
        val request = authority.requestQuarantineUnknown()
        assertFalse(authority.commitQuarantine(request))
        assertTrue(authority.finishPublication(running))
        assertTrue(authority.closePublication(receipt))
        assertFalse(authority.closePublication(receipt))
        assertTrue(authority.commitQuarantine(request))
        assertNull(gate.publication(a))
        assertTrue(gate.complete(a, true))
    }

    @Test fun audioOpaqueOwnersOutstandingCleanupAndLocalFalseRemainAddressed() {
        for (owner in listOf(0L, -7L, Long.MIN_VALUE)) {
            val authority = RuntimeAdmissionAuthority()
            val gate = AudioOwnership(authority)
            assertTrue(gate.acquire(owner, AudioKind.DICTATION))
            val attempt = checkNotNull(gate.beginUse(owner))
            assertNull(gate.beginUse(owner))
            assertFalse(gate.release(owner))
            assertFalse(gate.completeCleanup(owner, true))
            assertTrue(gate.owns(owner))
            assertFalse(gate.completeCleanup(owner + 1, false))
            assertFalse(gate.snapshot.quarantined)
            assertEquals(UseCompletion.CURRENT, gate.finishUse(attempt))
            assertEquals(UseCompletion.IGNORED, gate.finishUse(attempt))
            assertTrue(gate.release(owner))
            assertFalse(gate.release(owner))
            assertTrue(gate.acquire(owner, AudioKind.SPEECH))
            val blocked = checkNotNull(gate.beginUse(owner))
            assertFalse(gate.completeCleanup(owner, false))
            assertTrue(gate.owns(owner))
            assertFalse(gate.canExecute(owner))
            assertEquals(ProcessQuarantinePhase.CLEAR, authority.snapshot.phase)
            assertEquals(UseCompletion.REVOKED, gate.finishUse(blocked))
            assertFalse(gate.completeCleanup(owner, true))
            assertTrue(gate.snapshot.quarantined)
            assertNotNull(InferenceOwnership(authority).acquire(InferenceKind.LLM))
        }
    }

    @Test fun inferencePendingFalseRetainsLeaseUntilOwnFinishAndNeverPromotesGlobal() {
        val authority = RuntimeAdmissionAuthority()
        val gate = InferenceOwnership(authority)
        val a = lease(gate)
        val foreignGate = InferenceOwnership(authority)
        val foreignLease = lease(foreignGate)
        val foreignAttempt = checkNotNull(foreignGate.beginUse(foreignLease))
        val own = checkNotNull(gate.beginUse(a))
        assertFalse(gate.complete(a, true))
        assertEquals(InferenceKind.LLM, gate.snapshot.kind)
        assertFalse(gate.complete(foreignLease, false))
        assertEquals(UseCompletion.IGNORED, gate.finishUse(foreignAttempt))
        assertFalse(gate.complete(a, false))
        assertEquals(InferenceKind.LLM, gate.snapshot.kind)
        assertTrue(gate.snapshot.quarantined)
        assertEquals(ProcessQuarantinePhase.CLEAR, authority.snapshot.phase)
        assertEquals(UseCompletion.REVOKED, gate.finishUse(own))
        assertNull(gate.snapshot.kind)
        assertTrue(gate.snapshot.busy)
        assertFalse(gate.complete(a, true))
        assertNull(gate.acquire(InferenceKind.LLM))
        assertEquals(UseCompletion.CURRENT, foreignGate.finishUse(foreignAttempt))
        assertTrue(foreignGate.complete(foreignLease, true))
    }

    @Test fun sharedAuthorityDeniesOldAndNewGatesWhileAutonomousDefaultsStayIndependent() {
        val shared = RuntimeAdmissionAuthority()
        val audio = AudioOwnership(shared)
        val inference = InferenceOwnership(shared)
        assertSame(shared, audio.authority)
        assertSame(shared, inference.authority)
        assertTrue(audio.acquire(9, AudioKind.DIAGNOSTIC))
        val a = lease(inference)
        val attempt = checkNotNull(inference.beginUse(a))
        val request = shared.requestQuarantineUnknown()
        assertEquals(UseCompletion.REVOKED, inference.finishUse(attempt))
        assertTrue(inference.complete(a, true))
        assertTrue(audio.release(9))
        assertFalse(audio.acquire(10, AudioKind.SPEECH))
        assertNull(inference.acquire(InferenceKind.LLM))
        assertFalse(AudioOwnership(shared).acquire(10, AudioKind.SPEECH))
        assertNull(InferenceOwnership(shared).acquire(InferenceKind.LLM))
        assertTrue(shared.commitQuarantine(request))
        assertTrue(AudioOwnership().acquire(0, AudioKind.DIAGNOSTIC))
        assertNotNull(InferenceOwnership().acquire(InferenceKind.DICTATION))
        denial(shared.nextOwner(), OwnerDenialReason.QUARANTINED)
    }

    @Test fun finiteMaxCounterHasOneMaxThenExhaustedStickyFirstReasonAndNoWrap() {
        val authority = RuntimeAdmissionAuthority()
        // Approved pure-only finite fixture. No setter/reset/seed is added to production.
        RuntimeAdmissionAuthority::class.java.getDeclaredField("counter").also {
            it.isAccessible = true
            it.setLong(authority, Long.MAX_VALUE - 1)
        }
        val max = authority.nextOwner()
        assertTrue(max is OwnerAllocation.Granted)
        assertEquals(Long.MAX_VALUE, (max as OwnerAllocation.Granted).owner)
        denial(authority.nextOwner(), OwnerDenialReason.EXHAUSTED)
        assertEquals(ProcessQuarantinePhase.REQUESTED, authority.snapshot.phase)
        assertEquals(ProcessQuarantineReason.OWNER_NAMESPACE_EXHAUSTED, authority.snapshot.reason)
        repeat(3) { denial(authority.nextOwner(), OwnerDenialReason.QUARANTINED) }
        val request = authority.requestQuarantineUnknown()
        assertEquals(ProcessQuarantineReason.OWNER_NAMESPACE_EXHAUSTED, authority.snapshot.reason)
        assertTrue(authority.commitQuarantine(request))
        denial(authority.nextOwner(), OwnerDenialReason.QUARANTINED)
        val firstUnknown = RuntimeAdmissionAuthority()
        firstUnknown.requestQuarantineUnknown()
        denial(firstUnknown.nextOwner(), OwnerDenialReason.QUARANTINED)
        assertEquals(ProcessQuarantineReason.UNKNOWN_CROSS_RESOURCE, firstUnknown.snapshot.reason)
        val ordinary = RuntimeAdmissionAuthority()
        assertEquals(1L, (ordinary.nextOwner() as OwnerAllocation.Granted).owner)
        assertEquals(2L, (ordinary.nextOwner() as OwnerAllocation.Granted).owner)
    }
}
