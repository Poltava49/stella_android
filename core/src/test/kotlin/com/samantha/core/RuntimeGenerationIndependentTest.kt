package com.samantha.core

import org.junit.Assert.*
import org.junit.Test

/** GSP86 public-operation oracles; no slot reflection, retirement or fabricated old API RED. */
class RuntimeGenerationIndependentTest {
    private fun acquire(gate: InferenceOwnership) = checkNotNull(gate.acquire(InferenceKind.LLM))
    private fun replacement(gate: InferenceOwnership): InferenceOwnership = checkNotNull(gate.replacementForTests())
    private fun assertForeign(foreign: InferenceOwnership, lease: InferenceLease, attempt: UseAttempt) {
        val before = foreign.snapshot
        assertFalse(foreign.complete(lease, true))
        assertFalse(foreign.complete(lease, false))
        assertFalse(foreign.canExecute(lease))
        assertNull(foreign.beginUse(lease))
        assertNull(foreign.publication(lease))
        assertEquals(UseCompletion.IGNORED, foreign.finishUse(attempt))
        assertEquals(before, foreign.snapshot)
    }

    @Test fun cachedAcquireBeforeFactoryRefusesReplacementWithoutMutatingOwner() {
        val old = InferenceOwnership()
        val lease = acquire(old)
        val before = old.snapshot
        assertNull(old.replacementForTests())
        assertEquals(before, old.snapshot)
        assertTrue(old.canExecute(lease))
        assertTrue(old.complete(lease, true))
        assertNotNull(old.replacementForTests())
    }

    @Test fun oldAcquireBetweenFactoryReturnAndReferenceAssignmentRemainsVisibleToReplacement() {
        val old = InferenceOwnership()
        var runtimeReference = old
        val next = replacement(old)
        assertNotSame(old, next)
        assertSame(old.authority, next.authority)
        val oldLease = acquire(old) // the exact factory-return → Runtime-assignment window
        runtimeReference = next
        assertSame(next, runtimeReference)
        assertEquals(InferenceKind.LLM, runtimeReference.snapshot.kind)
        assertTrue(runtimeReference.snapshot.busy)
        assertNull(runtimeReference.acquire(InferenceKind.DICTATION))
        assertNull(runtimeReference.replacementForTests())
        assertFalse(runtimeReference.complete(oldLease, true))
        assertTrue(old.complete(oldLease, true))
        val newLease = acquire(runtimeReference)
        assertFalse(old.complete(newLease, true))
        assertTrue(runtimeReference.complete(newLease, true))
    }

    @Test fun afterAssignmentEitherClearFacadeCanWinButNeverBoth() {
        for (oldWins in listOf(true, false)) {
            val old = InferenceOwnership()
            val assigned = replacement(old)
            val winner = if (oldWins) old else assigned
            val loser = if (oldWins) assigned else old
            val first = acquire(winner)
            assertNull(loser.acquire(InferenceKind.DICTATION))
            assertEquals(winner.snapshot.kind, loser.snapshot.kind)
            assertFalse(loser.complete(first, false))
            assertTrue(winner.complete(first, true))
            val second = acquire(loser)
            assertNull(winner.acquire(InferenceKind.LLM))
            assertFalse(winner.complete(first, true)) // stale/replayed old lease cannot release new work
            assertEquals(InferenceKind.LLM, winner.snapshot.kind)
            assertTrue(loser.complete(second, true))
        }
    }

    @Test fun activeAndPendingAttemptOfEitherIssuerRejectFactoryAndForeignCompletion() {
        val a = InferenceOwnership()
        val b = replacement(a)
        for ((issuer, foreign) in listOf(a to b, b to a)) {
            val lease = acquire(issuer)
            val receipt = checkNotNull(issuer.publication(lease))
            assertNull(issuer.replacementForTests())
            assertNull(foreign.replacementForTests())
            val attempt = checkNotNull(issuer.beginUse(lease))
            assertForeign(foreign, lease, attempt)
            assertFalse(issuer.complete(lease, true))
            assertEquals(InferenceKind.LLM, foreign.snapshot.kind)
            assertNull(issuer.replacementForTests())
            assertNull(foreign.replacementForTests())
            assertSame(receipt, issuer.publication(lease))
            assertEquals(UseCompletion.CURRENT, issuer.finishUse(attempt))
            assertEquals(UseCompletion.IGNORED, issuer.finishUse(attempt))
            assertTrue(issuer.complete(lease, true))
            assertFalse(foreign.snapshot.busy)
            assertNotNull(foreign.replacementForTests())
        }
    }

    @Test fun localFalseClearsOnlyIssuersSlotAndFreshFacadeDoesNotClearOldQuarantine() {
        val old = InferenceOwnership()
        val failed = acquire(old)
        assertFalse(old.complete(failed, false))
        assertNull(old.snapshot.kind)
        assertTrue(old.snapshot.quarantined)
        assertEquals(ProcessQuarantinePhase.CLEAR, old.authority.snapshot.phase)
        val fresh = replacement(old)
        assertSame(old.authority, fresh.authority)
        assertFalse(fresh.snapshot.quarantined)
        assertTrue(old.snapshot.quarantined)
        assertNull(old.acquire(InferenceKind.LLM))
        val work = acquire(fresh)
        assertEquals(InferenceKind.LLM, old.snapshot.kind)
        assertTrue(old.snapshot.quarantined)
        assertFalse(fresh.snapshot.quarantined)
        assertFalse(old.canExecute(work))
        assertFalse(old.complete(work, true))
        assertTrue(fresh.complete(work, true))
        assertTrue(old.snapshot.busy) // own sticky quarantine survives new resource completion
        assertFalse(fresh.snapshot.busy)
    }

    @Test fun pendingLocalFalseCannotManufactureEmptySlotBeforeOwnFinish() {
        val old = InferenceOwnership()
        val sibling = replacement(old)
        val lease = acquire(old)
        val attempt = checkNotNull(old.beginUse(lease))
        assertFalse(old.complete(lease, false))
        assertEquals(InferenceKind.LLM, sibling.snapshot.kind)
        assertTrue(old.snapshot.quarantined)
        assertFalse(sibling.snapshot.quarantined)
        assertNull(old.replacementForTests())
        assertNull(sibling.replacementForTests())
        assertForeign(sibling, lease, attempt)
        assertEquals(UseCompletion.REVOKED, old.finishUse(attempt))
        assertEquals(UseCompletion.IGNORED, sibling.finishUse(attempt))
        assertNull(sibling.snapshot.kind)
        val fresh = replacement(old)
        val newLease = acquire(fresh)
        assertFalse(old.complete(lease, true))
        assertFalse(sibling.complete(newLease, true))
        assertTrue(fresh.complete(newLease, true))
    }

    @Test fun repeatedEmptyFactoriesShareFamilyButDefaultConstructorsRemainIndependent() {
        val authority = RuntimeAdmissionAuthority()
        val old = InferenceOwnership(authority)
        val a = replacement(old)
        val b = replacement(old)
        assertNotSame(a, b)
        assertSame(authority, a.authority)
        assertSame(authority, b.authority)
        val independent = InferenceOwnership(authority)
        val own = acquire(a)
        val separate = acquire(independent) // same process authority is not same resource slot
        assertNull(old.acquire(InferenceKind.DICTATION))
        assertNull(b.acquire(InferenceKind.DICTATION))
        assertFalse(independent.complete(own, true))
        assertFalse(a.complete(separate, true))
        assertTrue(a.complete(own, true))
        assertTrue(independent.canExecute(separate))
        val familyNew = acquire(b)
        assertFalse(old.complete(familyNew, true))
        assertTrue(b.complete(familyNew, true))
        assertTrue(independent.complete(separate, true))
    }

    @Test fun globalRequestAndCommitSurviveEveryEmptyFacadeReplacementWithoutCounterReset() {
        val authority = RuntimeAdmissionAuthority()
        val old = InferenceOwnership(authority)
        assertEquals(1L, (authority.nextOwner() as OwnerAllocation.Granted).owner)
        val beforeRequest = replacement(old)
        val request = authority.requestQuarantineUnknown()
        for (committed in listOf(false, true)) {
            if (committed) assertTrue(authority.commitQuarantine(request))
            val fresh = replacement(old)
            for (facade in listOf(old, beforeRequest, fresh)) {
                assertSame(authority, facade.authority)
                assertNull(facade.acquire(InferenceKind.LLM))
                assertTrue(facade.snapshot.quarantined)
            }
            assertEquals(if (committed) ProcessQuarantinePhase.COMMITTED else ProcessQuarantinePhase.REQUESTED, authority.snapshot.phase)
            assertEquals(ProcessQuarantineReason.UNKNOWN_CROSS_RESOURCE, authority.snapshot.reason)
            assertEquals(OwnerDenialReason.QUARANTINED, (authority.nextOwner() as OwnerAllocation.Denied).reason)
            assertSame(request, authority.requestQuarantineUnknown())
        }
        val clear = RuntimeAdmissionAuthority()
        val initial = InferenceOwnership(clear)
        assertEquals(1L, (clear.nextOwner() as OwnerAllocation.Granted).owner)
        replacement(initial)
        assertEquals(2L, (clear.nextOwner() as OwnerAllocation.Granted).owner)
    }

    @Test fun maxExhaustionReasonRemainsStickyAcrossFactoryAndCommit() {
        val authority = RuntimeAdmissionAuthority()
        RuntimeAdmissionAuthority::class.java.getDeclaredField("counter").also {
            it.isAccessible = true
            it.setLong(authority, Long.MAX_VALUE - 1)
        } // same approved finite pure MAX fixture; never a production seed/reset
        val old = InferenceOwnership(authority)
        assertEquals(Long.MAX_VALUE, (authority.nextOwner() as OwnerAllocation.Granted).owner)
        replacement(old)
        assertEquals(OwnerDenialReason.EXHAUSTED, (authority.nextOwner() as OwnerAllocation.Denied).reason)
        val fresh = replacement(old)
        assertEquals(ProcessQuarantineReason.OWNER_NAMESPACE_EXHAUSTED, authority.snapshot.reason)
        assertNull(fresh.acquire(InferenceKind.LLM))
        val request = authority.requestQuarantineUnknown()
        assertTrue(authority.commitQuarantine(request))
        replacement(fresh)
        assertEquals(ProcessQuarantineReason.OWNER_NAMESPACE_EXHAUSTED, authority.snapshot.reason)
        assertEquals(OwnerDenialReason.QUARANTINED, (authority.nextOwner() as OwnerAllocation.Denied).reason)
    }

    @Test fun retainedReceiptSurvivesPhysicalReleaseFactoryAndDifferentFacadeResource() {
        val old = InferenceOwnership()
        val a = acquire(old)
        val receiptA = checkNotNull(old.publication(a))
        assertTrue(old.complete(a, true))
        val fresh = replacement(old) // a retained receipt is not resource occupancy
        val b = acquire(fresh)
        val receiptB = checkNotNull(fresh.publication(b))
        assertNotSame(receiptA, receiptB)
        assertNull(old.publication(b))
        val deliveryA = checkNotNull(old.authority.beginPublication(receiptA))
        assertTrue(fresh.canExecute(b))
        assertTrue(old.authority.finishPublication(deliveryA))
        assertTrue(old.authority.closePublication(receiptA))
        assertTrue(fresh.canExecute(b))
        assertFalse(old.complete(b, true))
        assertTrue(fresh.complete(b, true))
    }
}
