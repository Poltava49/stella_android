package com.samantha.core

import org.junit.Assert.*
import org.junit.Test

class RuntimeGenerationAuthorTest {
    @Test fun cachedAcquisitionBetweenFactoryAndAssignmentKeepsReplacementBusy() {
        val cached = InferenceOwnership()
        val replacement = checkNotNull(cached.replacementForTests())
        val lease = checkNotNull(cached.acquire(InferenceKind.LLM))
        val published = replacement
        assertEquals(InferenceKind.LLM, published.snapshot.kind)
        assertNull(published.acquire(InferenceKind.DICTATION))
        assertFalse(published.complete(lease, true))
        assertTrue(cached.complete(lease, true))
        val next = checkNotNull(published.acquire(InferenceKind.DICTATION))
        assertNull(cached.acquire(InferenceKind.LLM))
        assertTrue(published.complete(next, true))
    }

    @Test fun localQuarantineDoesNotMigrateOrClearTheProcessQuarantine() {
        val authority = RuntimeAdmissionAuthority()
        val old = InferenceOwnership(authority)
        val lease = checkNotNull(old.acquire(InferenceKind.LLM))
        assertFalse(old.complete(lease, false))
        val replacement = checkNotNull(old.replacementForTests())
        assertTrue(old.snapshot.quarantined)
        assertFalse(replacement.snapshot.quarantined)
        val next = checkNotNull(replacement.acquire(InferenceKind.DICTATION))
        assertEquals(InferenceKind.DICTATION, old.snapshot.kind)
        assertFalse(old.complete(next, true))
        assertTrue(replacement.complete(next, true))
        authority.requestQuarantineUnknown()
        val later = checkNotNull(replacement.replacementForTests())
        assertSame(authority, later.authority)
        assertNull(later.acquire(InferenceKind.LLM))
        assertNull(old.acquire(InferenceKind.LLM))
    }

    @Test fun anOutstandingOperationCannotBeReplacedOrFinishedByAnotherGeneration() {
        val old = InferenceOwnership()
        val replacement = checkNotNull(old.replacementForTests())
        val lease = checkNotNull(old.acquire(InferenceKind.LLM))
        val attempt = checkNotNull(old.beginUse(lease))
        assertNull(replacement.replacementForTests())
        assertEquals(UseCompletion.IGNORED, replacement.finishUse(attempt))
        assertFalse(replacement.complete(lease, false))
        assertEquals(UseCompletion.CURRENT, old.finishUse(attempt))
        assertTrue(old.complete(lease, true))
        assertNotNull(replacement.replacementForTests())
    }
}
