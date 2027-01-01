package com.samantha.core

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test

/** Actual repository/session. Store is an external counted IO leaf, not a repository model. */
class GuardedMemoryIndependentTest {
    private class Guard : MemoryEffectGuard {
        val current = AtomicBoolean(true)
        val checks = mutableListOf<MemoryEffectBoundary>()
        var before: ((MemoryEffectBoundary) -> Unit)? = null
        override fun check(boundary: MemoryEffectBoundary): MemoryEffectDecision {
            synchronized(checks) { checks.add(boundary) }
            before?.invoke(boundary)
            return if (current.get()) MemoryEffectDecision.CURRENT else MemoryEffectDecision.DENIED
        }
    }
    /** No authorization here: actual repository must guard its own boundary too. */
    private class Store : GuardedMemoryStorage {
        var notes: List<MemoryNote> = emptyList()
        val reads = AtomicInteger(); val writes = AtomicInteger(); val unguarded = AtomicInteger()
        val received = mutableListOf<MemoryEffectGuard>()
        var onRead: ((Int) -> Unit)? = null
        var onWrite: ((List<MemoryNote>) -> Unit)? = null
        override fun read(): List<MemoryNote> { unguarded.incrementAndGet(); error("Unguarded read") }
        override fun write(notes: List<MemoryNote>) { unguarded.incrementAndGet(); error("Unguarded write") }
        override fun read(guard: MemoryEffectGuard): List<MemoryNote> {
            received.add(guard); val count = reads.incrementAndGet(); onRead?.invoke(count); return notes.toList()
        }
        override fun write(notes: List<MemoryNote>, guard: MemoryEffectGuard) {
            received.add(guard); writes.incrementAndGet()
            onWrite?.invoke(notes) ?: run { this.notes = notes.toList() }
        }
    }
    private val id = "00000000-0000-0000-0000-000000000116"
    private val note = MemoryNote(id, 116L, "Точная Память")
    private fun session(repository: MemoryRepository, guard: Guard, text: String = "запомни Точная Память") =
        MemoryCommandSession(text, repository, { id }, { 116L }, guard)

    @Test fun guardedReviewAndSingleRunUseSameGuardAndPersistExactNote() {
        val store = Store(); val lock = Any(); val guard = Guard(); var ids = 0; var dates = 0
        val command = MemoryCommandSession("запомни Точная Память", MemoryRepository(store, lock),
            { ids++; id }, { dates++; 116L }, guard)
        assertEquals(MemoryCommandPhase.REVIEW, command.snapshot.phase)
        assertEquals(0, store.reads.get()); assertEquals(0, store.writes.get())
        assertTrue(command.request()); assertFalse(command.request())
        assertEquals(MemoryCommandResult.Saved, command.run { true })
        assertNull(command.run { fail("Duplicate worker claim"); true })
        assertEquals(1, ids); assertEquals(1, dates); assertEquals(1, store.writes.get())
        assertEquals(listOf(note), MemoryRepository(store, lock).all(guard))
        assertTrue(store.received.isNotEmpty()); assertTrue(store.received.all { it === guard })
        assertEquals(0, store.unguarded.get())
    }

    @Test fun legacyOnlyStorageHasNoFallbackForAnyGuardedEntry() {
        val calls = AtomicInteger()
        val legacy = object : MemoryStorage {
            override fun read(): List<MemoryNote> { calls.incrementAndGet(); return emptyList() }
            override fun write(notes: List<MemoryNote>) { calls.incrementAndGet() }
        }
        val repository = MemoryRepository(legacy, Any()); val guard = Guard()
        assertThrows(Exception::class.java) { repository.all(guard) }
        assertThrows(Exception::class.java) { repository.search("", guard) }
        assertThrows(Exception::class.java) { repository.save(note, guard) }
        assertEquals(0, calls.get())
    }

    @Test fun initialDenialPreservesTypedFailureWithNoStorageEffect() {
        val store = Store(); val repository = MemoryRepository(store, Any()); val guard = Guard()
        guard.current.set(false)
        assertThrows(MemoryAccessRevoked::class.java) { repository.all(guard) }
        assertThrows(MemoryAccessRevoked::class.java) { repository.search("", guard) }
        assertThrows(MemoryAccessRevoked::class.java) { repository.save(note, guard) }
        assertEquals(0, store.reads.get()); assertEquals(0, store.writes.get()); assertEquals(0, store.unguarded.get())
    }

    @Test(timeout = 10000) fun denialDuringActualSharedLockWaitPreventsFirstRead() {
        val store = Store(); val lock = Any(); val guard = Guard()
        val command = session(MemoryRepository(store, lock), guard); assertTrue(command.request())
        val worker = AtomicReference<Thread>(); val authorized = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val work = synchronized(lock) {
                val future = executor.submit<MemoryCommandResult?> {
                    worker.set(Thread.currentThread()); command.run { authorized.countDown(); true }
                }
                assertTrue(authorized.await(2, TimeUnit.SECONDS))
                val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
                while (worker.get().state != Thread.State.BLOCKED && System.nanoTime() < end) Thread.yield()
                assertEquals("Actual transaction lock wait", Thread.State.BLOCKED, worker.get().state)
                guard.current.set(false); future
            }
            assertNull(work.get(2, TimeUnit.SECONDS)); assertEquals(MemoryCommandPhase.CANCELLED, command.snapshot.phase)
            assertEquals(0, store.reads.get()); assertEquals(0, store.writes.get())
        } finally { executor.shutdownNow(); assertTrue(executor.awaitTermination(2, TimeUnit.SECONDS)) }
    }

    @Test(timeout = 10000) fun revokeDuringHeldReadForbidsWriteAndCancelDoesNotWait() {
        val store = Store(); val guard = Guard(); val entered = CountDownLatch(1); val release = CountDownLatch(1)
        store.onRead = { entered.countDown(); assertTrue(release.await(3, TimeUnit.SECONDS)) }
        val command = session(MemoryRepository(store, Any()), guard); assertTrue(command.request())
        val executor = Executors.newFixedThreadPool(2)
        try {
            val work = executor.submit<MemoryCommandResult?> { command.run { true } }
            assertTrue(entered.await(2, TimeUnit.SECONDS)); guard.current.set(false)
            executor.submit { command.cancel() }.get(1, TimeUnit.SECONDS)
            assertFalse(work.isDone); assertFalse(command.canPresent())
            release.countDown(); assertNull(work.get(2, TimeUnit.SECONDS))
            assertEquals(MemoryCommandPhase.CANCELLED, command.snapshot.phase)
            assertEquals(1, store.reads.get()); assertEquals(0, store.writes.get())
        } finally { release.countDown(); executor.shutdownNow(); assertTrue(executor.awaitTermination(2, TimeUnit.SECONDS)) }
    }

    @Test fun checkAfterRepositoryReadPreventsWrite() {
        val store = Store(); val guard = Guard(); store.onRead = { guard.current.set(false) }
        val command = session(MemoryRepository(store, Any()), guard); assertTrue(command.request())
        assertNull(command.run { true }); assertEquals(MemoryCommandPhase.CANCELLED, command.snapshot.phase)
        assertEquals(1, store.reads.get()); assertEquals(0, store.writes.get()); assertFalse(command.canPresent())
    }

    @Test fun searchCannotPublishDataReadBeforeRevoke() {
        val store = Store(); store.notes = listOf(note); val guard = Guard(); store.onRead = { guard.current.set(false) }
        val command = session(MemoryRepository(store, Any()), guard, "моя память точная")
        assertTrue(command.request()); assertNull(command.run { true })
        assertEquals(MemoryCommandPhase.CANCELLED, command.snapshot.phase); assertFalse(command.canPresent())
        assertEquals(1, store.reads.get()); assertEquals(0, store.writes.get())
    }

    @Test fun idempotentExistingNoteNeedsFreshPublish() {
        val store = Store(); store.notes = listOf(note); val guard = Guard()
        guard.before = { if (it == MemoryEffectBoundary.PUBLISH) guard.current.set(false) }
        assertThrows(MemoryAccessRevoked::class.java) { MemoryRepository(store, Any()).save(note, guard) }
        assertTrue(guard.checks.contains(MemoryEffectBoundary.PUBLISH))
        assertEquals(1, store.reads.get()); assertEquals(0, store.writes.get())
    }

    @Test fun revokeAfterWriteIsUnknownCommitWithoutForcedReadbackOrRetry() {
        val store = Store(); val guard = Guard(); store.onWrite = { store.notes = it.toList(); guard.current.set(false) }
        val command = session(MemoryRepository(store, Any()), guard); assertTrue(command.request())
        assertNull(command.run { true })
        assertEquals(MemoryError.UNKNOWN, command.snapshot.error); assertFalse(command.canPresent())
        assertEquals(MemoryCommandPhase.UNKNOWN, command.snapshot.phase); assertEquals(listOf(note), store.notes)
        assertEquals(1, store.writes.get()); assertEquals(1, store.reads.get())
        assertNull(command.run { true }); assertFalse(command.request())
    }

    @Test fun revokeInVerificationReadCannotProduceSavedOrAnotherRead() {
        val store = Store(); val guard = Guard(); store.onRead = { if (it == 2) guard.current.set(false) }
        val command = session(MemoryRepository(store, Any()), guard); assertTrue(command.request())
        assertNull(command.run { true })
        assertEquals(MemoryError.UNKNOWN, command.snapshot.error); assertFalse(command.canPresent())
        assertEquals(MemoryCommandPhase.UNKNOWN, command.snapshot.phase); assertEquals(listOf(note), store.notes)
        assertEquals(1, store.writes.get()); assertEquals(2, store.reads.get())
        assertNull(command.run { true }); assertEquals(2, store.reads.get())
    }

    @Test fun ordinaryUnknownCommittedSaveUsesOneSameGuardReconciliationRead() {
        val store = Store(); val guard = Guard()
        store.onWrite = { store.notes = it.toList(); throw IOException("Synthetic lost acknowledgement") }
        val command = session(MemoryRepository(store, Any()), guard); assertTrue(command.request())
        assertEquals(MemoryCommandResult.Saved, command.run { true })
        assertEquals(1, store.writes.get()); assertEquals(2, store.reads.get())
        assertTrue(store.received.all { it === guard }); assertEquals(0, store.unguarded.get())
        assertNull(command.run { true }); assertEquals(listOf(note), store.notes)
    }

    @Test fun ordinaryUnknownUncommittedSaveNeverWritesAgain() {
        val store = Store(); val guard = Guard(); store.onWrite = { throw IOException("Synthetic precommit error") }
        val command = session(MemoryRepository(store, Any()), guard); assertTrue(command.request())
        assertEquals(MemoryCommandResult.Unknown, command.run { true })
        assertEquals(1, store.writes.get()); assertEquals(2, store.reads.get()); assertTrue(store.notes.isEmpty())
        assertNull(command.run { true }); assertEquals(1, store.writes.get())
    }

    @Test fun revokeAndUnknownWriteFailureCannotForceReconciliationRead() {
        val store = Store(); val guard = Guard()
        store.onWrite = { store.notes = it.toList(); guard.current.set(false); throw IOException("Unknown commit") }
        val command = session(MemoryRepository(store, Any()), guard); assertTrue(command.request())
        assertNull(command.run { true })
        assertEquals(MemoryError.UNKNOWN, command.snapshot.error); assertFalse(command.canPresent())
        assertEquals(MemoryCommandPhase.UNKNOWN, command.snapshot.phase)
        assertEquals(1, store.writes.get()); assertEquals(1, store.reads.get()); assertEquals(listOf(note), store.notes)
        assertNull(command.run { true }); assertFalse(command.request())
    }

    @Test fun guardErrorRetainsOriginalIdentityAndPerformsNoIo() {
        val store = Store(); val guard = Guard(); val original = AssertionError("Synthetic guard error")
        guard.before = { throw original }
        val caught = assertThrows(AssertionError::class.java) { MemoryRepository(store, Any()).save(note, guard) }
        assertSame(original, caught); assertEquals(0, store.reads.get()); assertEquals(0, store.writes.get())
    }

    @Test fun adapterTypedReadDenialKeepsSameExceptionThroughRepositoryWrapping() {
        val store = Store(); val guard = Guard(); val original = MemoryAccessRevoked(false)
        store.onRead = {
            guard.current.set(false)
            assertEquals(MemoryEffectDecision.DENIED, guard.check(MemoryEffectBoundary.READ))
            throw original
        }
        val caught = assertThrows(MemoryAccessRevoked::class.java) { MemoryRepository(store, Any()).all(guard) }
        assertSame(original, caught); assertFalse(caught.writeStarted)
        assertEquals(1, store.reads.get()); assertEquals(0, store.writes.get())
    }

    @Test fun adapterTypedPostStartDenialKeepsSameExceptionThroughRepositoryWrapping() {
        val store = Store(); val guard = Guard(); val original = MemoryAccessRevoked(true)
        store.onWrite = {
            guard.current.set(false)
            assertEquals(MemoryEffectDecision.DENIED, guard.check(MemoryEffectBoundary.FINISH_WRITE))
            throw original
        }
        val repository = MemoryRepository(store, Any())
        val caught = assertThrows(MemoryAccessRevoked::class.java) { repository.save(note, guard) }
        assertSame(original, caught); assertTrue(caught.writeStarted)
        assertEquals(1, store.reads.get()); assertEquals(1, store.writes.get())
    }


    @Test fun sessionTypedPostStartDenialIsUnknownWithoutReconciliationRead() {
        val store = Store(); val guard = Guard()
        store.onWrite = {
            guard.current.set(false)
            assertEquals(MemoryEffectDecision.DENIED, guard.check(MemoryEffectBoundary.FINISH_WRITE))
            throw MemoryAccessRevoked(true)
        }
        val command = session(MemoryRepository(store, Any()), guard); assertTrue(command.request())
        assertNull(command.run { true })
        assertEquals(MemoryError.UNKNOWN, command.snapshot.error); assertFalse(command.canPresent())
        assertEquals(MemoryCommandPhase.UNKNOWN, command.snapshot.phase)
        assertEquals(1, store.reads.get()); assertEquals(1, store.writes.get())
        assertNull(command.run { true }); assertFalse(command.request())
    }


    /** Transport check only: does not claim that a real Android stream was closed. */
    @Test fun cleanupUnknownCarrierFromReadKeepsBothFailuresAndIsNotStorageFailure() {
        val primary = IOException("Synthetic read failure"); val cleanup = IOException("Synthetic close failure")
        val transport = MemoryCleanupUnknown(primary, cleanup)
        val store = Store(); store.onRead = { throw transport }
        val caught = assertThrows(MemoryCleanupUnknown::class.java) {
            MemoryRepository(store, Any()).all(Guard())
        }
        assertSame(transport, caught); assertSame(primary, caught.primaryFailure)
        assertSame(cleanup, caught.cleanupFailure); assertSame(primary, caught.cause)
        assertEquals(1, store.reads.get()); assertEquals(0, store.writes.get())
    }

    /** Actual session must not reconcile cleanup transport as an ordinary unknown save. */
    @Test fun sessionPassesCleanupUnknownFromWriteWithoutReconcileOrSaved() {
        val primary = IOException("Synthetic stream write failure"); val cleanup = IOException("Synthetic failWrite failure")
        val transport = MemoryCleanupUnknown(primary, cleanup)
        val store = Store(); store.onWrite = { throw transport }; val guard = Guard()
        val command = session(MemoryRepository(store, Any()), guard); assertTrue(command.request())
        val caught = assertThrows(MemoryCleanupUnknown::class.java) { command.run { true } }
        assertSame(transport, caught); assertSame(primary, caught.primaryFailure)
        assertSame(cleanup, caught.cleanupFailure); assertFalse(command.canPresent())
        assertEquals(1, store.reads.get()); assertEquals(1, store.writes.get())
        assertNull(command.run { true }); assertFalse(command.request())
    }

}
