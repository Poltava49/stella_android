package com.samantha.core

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class RuntimeAdmissionAuthorTest {
    @Test fun requestedDeniesCachedGatesButAllowsOwnConfirmedCleanup() {
        val authority = RuntimeAdmissionAuthority()
        val audio = AudioOwnership(authority)
        val inference = InferenceOwnership(authority)
        assertEquals(ProcessAdmissionSnapshot(ProcessQuarantinePhase.CLEAR, null), authority.snapshot)
        assertTrue(audio.acquire(0, AudioKind.DIAGNOSTIC))
        val lease = checkNotNull(inference.acquire(InferenceKind.LLM))
        val request = authority.requestQuarantineUnknown()
        assertSame(request, authority.requestQuarantineUnknown())
        assertTrue(authority.snapshot.quarantined)
        assertTrue(audio.owns(0))
        assertFalse(audio.canExecute(0))
        assertFalse(inference.canExecute(lease))
        assertNull(audio.beginUse(0))
        assertNull(inference.beginUse(lease))
        assertFalse(AudioOwnership(authority).acquire(-1, AudioKind.SPEECH))
        assertNull(InferenceOwnership(authority).acquire(InferenceKind.DICTATION))
        assertTrue(audio.release(0))
        assertTrue(inference.complete(lease, true))
        assertFalse(audio.acquire(-1, AudioKind.SPEECH))
        assertTrue(authority.commitQuarantine(request))
        assertFalse(authority.commitQuarantine(request))
        assertSame(request, authority.requestQuarantineUnknown())
        assertEquals(ProcessQuarantinePhase.COMMITTED, authority.snapshot.phase)
        assertEquals(OwnerAllocation.Denied(OwnerDenialReason.QUARANTINED), authority.nextOwner())
    }

    @Test fun publicationOutlivesResourceButSerializesCallbacksAndCommit() {
        val authority = RuntimeAdmissionAuthority()
        val gate = InferenceOwnership(authority)
        val a = checkNotNull(gate.acquire(InferenceKind.LLM))
        val receipt = checkNotNull(gate.publication(a))
        assertSame(receipt, gate.publication(a))
        assertTrue(gate.complete(a, true))
        val b = checkNotNull(gate.acquire(InferenceKind.DICTATION))
        val other = checkNotNull(gate.publication(b))
        val attempt = checkNotNull(authority.beginPublication(receipt))
        assertNull(authority.beginPublication(other))
        assertFalse(authority.closePublication(receipt))
        val request = authority.requestQuarantineUnknown()
        assertFalse(authority.commitQuarantine(request))
        assertNull(authority.beginPublication(other))
        assertTrue(authority.finishPublication(attempt))
        assertFalse(authority.finishPublication(attempt))
        assertTrue(authority.commitQuarantine(request))
        assertNull(authority.beginPublication(receipt))
        assertTrue(authority.closePublication(receipt))
        assertTrue(gate.complete(b, true))
    }

    @Test fun publicationForeignReplayAndRevocationCannotAcknowledgeAnotherCallback() {
        val first = AudioOwnership()
        val second = AudioOwnership()
        assertTrue(first.acquire(-1, AudioKind.SPEECH))
        assertTrue(second.acquire(-1, AudioKind.SPEECH))
        val receipt = checkNotNull(first.publication(-1))
        val foreign = checkNotNull(second.publication(-1))
        assertNull(first.authority.beginPublication(foreign))
        assertFalse(first.authority.revokePublication(foreign))
        assertFalse(first.authority.closePublication(foreign))
        val own = checkNotNull(first.authority.beginPublication(receipt))
        val other = checkNotNull(second.authority.beginPublication(foreign))
        assertFalse(first.authority.finishPublication(other))
        assertTrue(first.authority.revokePublication(receipt))
        assertFalse(first.authority.revokePublication(receipt))
        assertNull(first.publication(-1))
        assertFalse(first.authority.closePublication(receipt))
        assertTrue(first.authority.finishPublication(own))
        assertTrue(first.authority.closePublication(receipt))
        assertFalse(first.authority.closePublication(receipt))
        assertNull(first.publication(-1))
        assertTrue(second.authority.finishPublication(other))
        assertTrue(first.release(-1))
        assertTrue(first.acquire(-1, AudioKind.SPEECH))
        assertNotSame(receipt, first.publication(-1))
    }

    @Test fun audioOutstandingCleanupRetainsOwnerAndOnlyOwnFinishRemovesSlot() {
        val gate = AudioOwnership()
        assertTrue(gate.acquire(0, AudioKind.DICTATION))
        val attempt = checkNotNull(gate.beginUse(0))
        assertNull(gate.beginUse(0))
        assertFalse(gate.release(0))
        assertFalse(gate.completeCleanup(0, true))
        assertFalse(gate.completeCleanup(-1, false))
        val foreignGate = AudioOwnership()
        assertTrue(foreignGate.acquire(0, AudioKind.SPEECH))
        val foreign = checkNotNull(foreignGate.beginUse(0))
        assertEquals(UseCompletion.IGNORED, gate.finishUse(foreign))
        assertTrue(gate.owns(0))
        assertEquals(UseCompletion.CURRENT, gate.finishUse(attempt))
        assertEquals(UseCompletion.IGNORED, gate.finishUse(attempt))
        assertTrue(gate.release(0))
        assertTrue(gate.acquire(-1, AudioKind.SPEECH))
        val late = checkNotNull(gate.beginUse(-1))
        assertFalse(gate.completeCleanup(-1, false))
        assertFalse(gate.completeCleanup(-1, true))
        assertEquals(UseCompletion.REVOKED, gate.finishUse(late))
        assertTrue(gate.owns(-1))
        assertTrue(gate.snapshot.quarantined)
        assertFalse(gate.release(-1))
        assertFalse(gate.authority.snapshot.quarantined)
    }

    @Test fun inferenceOutstandingFalseRetainsLeaseUntilWorkerFinishesLocallyRevoked() {
        val gate = InferenceOwnership()
        val lease = checkNotNull(gate.acquire(InferenceKind.LLM))
        val attempt = checkNotNull(gate.beginUse(lease))
        assertNull(gate.beginUse(lease))
        assertFalse(gate.complete(lease, true))
        assertFalse(gate.complete(lease, false))
        assertEquals(InferenceKind.LLM, gate.snapshot.kind)
        assertFalse(gate.complete(lease, true))
        assertEquals(UseCompletion.REVOKED, gate.finishUse(attempt))
        assertNull(gate.snapshot.kind)
        assertTrue(gate.snapshot.quarantined)
        assertFalse(gate.complete(lease, true))
        assertEquals(UseCompletion.IGNORED, gate.finishUse(attempt))
        assertFalse(gate.authority.snapshot.quarantined)
    }

    @Test fun namespaceMaxGrantedExactlyOnceWithStickyFirstReason() {
        val authority = RuntimeAdmissionAuthority()
        // Finite pure fixture only; no production seed/reset/clock or configured bound.
        val counter = RuntimeAdmissionAuthority::class.java.getDeclaredField("counter")
        counter.isAccessible = true
        counter.setLong(authority, Long.MAX_VALUE - 1)
        assertEquals(OwnerAllocation.Granted(Long.MAX_VALUE), authority.nextOwner())
        assertEquals(OwnerAllocation.Denied(OwnerDenialReason.EXHAUSTED), authority.nextOwner())
        assertEquals(ProcessQuarantineReason.OWNER_NAMESPACE_EXHAUSTED, authority.snapshot.reason)
        val receipt = authority.requestQuarantineUnknown()
        assertEquals(ProcessQuarantineReason.OWNER_NAMESPACE_EXHAUSTED, authority.snapshot.reason)
        assertEquals(OwnerAllocation.Denied(OwnerDenialReason.QUARANTINED), authority.nextOwner())
        assertEquals(Long.MAX_VALUE, counter.getLong(authority))
        assertTrue(authority.commitQuarantine(receipt))
        val unknown = RuntimeAdmissionAuthority()
        unknown.requestQuarantineUnknown()
        assertEquals(OwnerAllocation.Denied(OwnerDenialReason.QUARANTINED), unknown.nextOwner())
        assertEquals(ProcessQuarantineReason.UNKNOWN_CROSS_RESOURCE, unknown.snapshot.reason)
    }

    @Test fun requestDoesNotWaitForAdmittedPhysicalOperationAndLateFinishIsRevoked() {
        val authority = RuntimeAdmissionAuthority()
        val gate = InferenceOwnership(authority)
        val lease = checkNotNull(gate.acquire(InferenceKind.LLM))
        val attempt = checkNotNull(gate.beginUse(lease))
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        var result: UseCompletion? = null
        val worker = Thread {
            entered.countDown()
            try {
                check(release.await(5, TimeUnit.SECONDS))
                result = gate.finishUse(attempt)
            } finally { finished.countDown() }
        }
        worker.start()
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val request = authority.requestQuarantineUnknown()
            assertEquals(1L, finished.count)
            assertFalse(gate.complete(lease, true))
            assertTrue(authority.commitQuarantine(request))
            assertNull(gate.beginUse(lease))
        } finally { release.countDown(); worker.join(5000) }
        assertTrue(finished.await(1, TimeUnit.SECONDS))
        assertEquals(UseCompletion.REVOKED, result)
        assertTrue(gate.complete(lease, true))
    }

    @Test fun foreignQuarantineReceiptNeverCommitsAndAllocationIsShared() {
        val first = RuntimeAdmissionAuthority()
        val second = RuntimeAdmissionAuthority()
        assertEquals(OwnerAllocation.Granted(1), first.nextOwner())
        assertEquals(OwnerAllocation.Granted(2), first.nextOwner())
        val foreign = second.requestQuarantineUnknown()
        assertFalse(first.commitQuarantine(foreign))
        val own = first.requestQuarantineUnknown()
        assertFalse(first.commitQuarantine(foreign))
        assertTrue(first.commitQuarantine(own))
        assertTrue(second.commitQuarantine(foreign))
    }
}
