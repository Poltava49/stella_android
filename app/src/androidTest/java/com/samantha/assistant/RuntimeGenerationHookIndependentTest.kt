package com.samantha.assistant

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.samantha.core.InferenceKind
import com.samantha.core.InferenceLease
import com.samantha.core.InferenceOwnership
import com.samantha.core.ProcessQuarantinePhase
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual existing hook with synthetic core leases only: no native, model or global reset. */
@RunWith(AndroidJUnit4::class)
class RuntimeGenerationHookIndependentTest {
    private class Fixture {
        private val owned = mutableListOf<Pair<InferenceOwnership, InferenceLease>>()
        fun start() {
            assertEquals(ProcessQuarantinePhase.CLEAR, RuntimeAdmission.authority.snapshot.phase)
            assertNull(InferenceRuntime.ownership.snapshot.kind)
            InferenceRuntime.resetForTests() // the accepted local-only existing hook
            assertFalse(InferenceRuntime.ownership.snapshot.busy)
        }
        fun acquire(gate: InferenceOwnership): InferenceLease =
            checkNotNull(gate.acquire(InferenceKind.LLM)).also { owned.add(gate to it) }
        fun finish(gate: InferenceOwnership, lease: InferenceLease) {
            assertTrue(gate.complete(lease, true))
            owned.removeAll { it.first === gate && it.second === lease }
        }
        fun settledLocalFalse(gate: InferenceOwnership, lease: InferenceLease) {
            assertFalse(gate.complete(lease, false))
            assertNull(gate.snapshot.kind)
            owned.removeAll { it.first === gate && it.second === lease }
        }
        fun close() {
            var failure: Throwable? = null
            fun attempt(action: () -> Unit) {
                try { action() } catch (error: Throwable) {
                    val original = failure
                    if (original == null) failure = error else if (original !== error) original.addSuppressed(error)
                }
            }
            for ((gate, lease) in owned.asReversed()) attempt {
                // No physical resources/attempts exist in this fixture. Never release via another facade.
                if (gate.snapshot.kind != null) check(gate.complete(lease, true))
            }
            owned.clear()
            attempt { assertEquals(ProcessQuarantinePhase.CLEAR, RuntimeAdmission.authority.snapshot.phase) }
            attempt { InferenceRuntime.resetForTests() }
            attempt { assertFalse(InferenceRuntime.ownership.snapshot.busy) }
            failure?.let { throw it }
        }
    }

    private fun fixture(block: (Fixture) -> Unit) {
        val fixture = Fixture()
        var primary: Throwable? = null
        try {
            fixture.start()
            block(fixture)
        } catch (error: Throwable) {
            primary = error
            throw error
        } finally {
            try { fixture.close() } catch (cleanup: Throwable) {
                val original = primary
                if (original == null) throw cleanup else if (original !== cleanup) original.addSuppressed(cleanup)
            }
        }
    }

    @Test fun cachedOldAcquireImmediatelyAfterActualResetBlocksNewFacade() = fixture { f ->
        val old = InferenceRuntime.ownership
        val authority = old.authority
        InferenceRuntime.resetForTests()
        val current = InferenceRuntime.ownership
        assertNotSame(old, current)
        assertSame(authority, current.authority)
        assertSame(RuntimeAdmission.authority, current.authority)
        val a = f.acquire(old) // actual Runtime assignment has already happened; cached old remains legal
        assertEquals(InferenceKind.LLM, current.snapshot.kind)
        assertTrue(InferenceRuntime.isBusy())
        assertNull(current.acquire(InferenceKind.DICTATION))
        assertFalse(current.complete(a, true))
        assertTrue(old.canExecute(a))
        f.finish(old, a)
        val b = f.acquire(current)
        assertFalse(old.complete(b, true))
        assertEquals(InferenceKind.LLM, old.snapshot.kind)
        f.finish(current, b)
    }

    @Test fun activeLeaseMakesActualResetRefuseWithoutReplacingCurrentReference() = fixture { f ->
        val old = InferenceRuntime.ownership
        val lease = f.acquire(old)
        var refused = false
        try { InferenceRuntime.resetForTests() } catch (_: IllegalStateException) { refused = true }
        assertTrue("Actual hook must report setup refusal at an active slot", refused)
        assertSame(old, InferenceRuntime.ownership)
        assertTrue(old.canExecute(lease))
        assertEquals(InferenceKind.LLM, InferenceRuntime.ownership.snapshot.kind)
        f.finish(old, lease)
        InferenceRuntime.resetForTests()
        assertNotSame(old, InferenceRuntime.ownership)
        assertSame(old.authority, InferenceRuntime.ownership.authority)
    }

    @Test fun localFalseThenActualResetClearsOnlyNewFacadeAndRetainsOldStickyBit() = fixture { f ->
        val old = InferenceRuntime.ownership
        val lease = f.acquire(old)
        f.settledLocalFalse(old, lease)
        assertTrue(old.snapshot.quarantined)
        assertEquals(ProcessQuarantinePhase.CLEAR, RuntimeAdmission.authority.snapshot.phase)
        InferenceRuntime.resetForTests()
        val current = InferenceRuntime.ownership
        assertNotSame(old, current)
        assertSame(old.authority, current.authority)
        assertFalse(current.snapshot.quarantined)
        assertTrue(old.snapshot.quarantined)
        assertNull(old.acquire(InferenceKind.LLM))
        val fresh = f.acquire(current)
        assertEquals(InferenceKind.LLM, old.snapshot.kind)
        assertTrue(old.snapshot.quarantined)
        assertFalse(old.complete(fresh, true))
        f.finish(current, fresh)
        assertFalse(current.snapshot.busy)
        assertTrue(old.snapshot.busy)
        assertEquals(ProcessQuarantinePhase.CLEAR, RuntimeAdmission.authority.snapshot.phase)
    }
}
