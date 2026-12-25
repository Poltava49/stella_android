package com.samantha.core

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class InferenceOwnershipTest {
    @Test fun leaseExcludesBothKindsAndForeignCompletionIsInert() {
        val gate = InferenceOwnership()
        assertFalse(gate.snapshot.busy)
        val lease = checkNotNull(gate.acquire(InferenceKind.DICTATION))
        assertEquals(InferenceKind.DICTATION, gate.snapshot.kind)
        assertNull(gate.acquire(InferenceKind.LLM))
        assertNull(gate.acquire(InferenceKind.DICTATION))
        val foreign = checkNotNull(InferenceOwnership().acquire(InferenceKind.DICTATION))
        assertFalse(gate.complete(foreign, true))
        assertTrue(gate.snapshot.busy)
        assertTrue(gate.complete(lease, true))
        assertFalse(gate.complete(lease, false))
        assertFalse(gate.snapshot.quarantined)
        val next = checkNotNull(gate.acquire(InferenceKind.LLM))
        assertFalse(gate.complete(lease, true))
        assertTrue(gate.complete(next, true))
        assertFalse(gate.snapshot.busy)
    }
    @Test fun cleanupFailureQuarantinesUntilNewProcessEvenAfterDuplicateSuccess() {
        val gate = InferenceOwnership()
        val lease = checkNotNull(gate.acquire(InferenceKind.LLM))
        assertFalse(gate.complete(lease, false))
        assertTrue(gate.snapshot.quarantined)
        assertTrue(gate.snapshot.busy)
        assertFalse(gate.complete(lease, true))
        assertNull(gate.acquire(InferenceKind.DICTATION))
        assertNull(gate.acquire(InferenceKind.LLM))
    }
    @Test fun concurrentRequestsHaveOneWinnerUntilTheWinnerCompletes() {
        val gate = InferenceOwnership()
        val start = CountDownLatch(1)
        val attempted = CountDownLatch(2)
        val release = CountDownLatch(1)
        val winners = AtomicInteger()
        val threads = InferenceKind.entries.map { kind -> Thread {
            check(start.await(5, TimeUnit.SECONDS))
            val lease = gate.acquire(kind)
            if (lease != null) winners.incrementAndGet()
            attempted.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            if (lease != null) check(gate.complete(lease, true))
        }.apply { start() } }
        try {
            start.countDown()
            assertTrue(attempted.await(5, TimeUnit.SECONDS))
            assertEquals(1, winners.get())
            assertTrue(gate.snapshot.busy)
        } finally { release.countDown(); threads.forEach { it.join(5000) } }
        assertFalse(gate.snapshot.busy)
    }
}
