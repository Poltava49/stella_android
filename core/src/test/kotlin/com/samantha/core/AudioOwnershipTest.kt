package com.samantha.core

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class AudioOwnershipTest {
    @Test
    fun busyAndStaleReleaseNeverChangeCurrentDiagnosticOwner() {
        val ownership = AudioOwnership()
        assertEquals(AudioOwnershipSnapshot(null, null), ownership.snapshot)
        assertFalse(ownership.owns(1))
        assertFalse(ownership.release(1))
        assertTrue(ownership.acquire(1, AudioKind.DIAGNOSTIC))
        assertTrue(ownership.owns(1))
        assertFalse(ownership.owns(2))
        val diagnostic = ownership.snapshot
        assertFalse(ownership.acquire(2, AudioKind.DICTATION))
        assertFalse(ownership.acquire(1, AudioKind.DIAGNOSTIC))
        assertFalse(ownership.release(2))
        assertEquals(diagnostic, ownership.snapshot)
        assertTrue(ownership.release(1))
        assertFalse(ownership.release(1))
        assertTrue(ownership.acquire(2, AudioKind.DICTATION))
        val dictation = ownership.snapshot
        assertFalse(ownership.release(1))
        assertEquals(dictation, ownership.snapshot)
        assertTrue(ownership.owns(2))
        assertTrue(ownership.release(2))
        assertEquals(AudioOwnershipSnapshot(null, null), ownership.snapshot)
    }

    @Test
    fun zeroAndNegativeTokensAreOpaqueOwnerIdentifiers() {
        val ownership = AudioOwnership()
        assertTrue(ownership.acquire(0, AudioKind.DIAGNOSTIC))
        assertTrue(ownership.owns(0))
        assertTrue(ownership.release(0))
        assertTrue(ownership.acquire(-1, AudioKind.DICTATION))
        assertFalse(ownership.release(0))
        assertTrue(ownership.owns(-1))
        assertTrue(ownership.release(-1))
    }

    @Test
    fun concurrentAcquisitionHasOnlyOneWinner() {
        val ownership = AudioOwnership()
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(4)
        try {
            val tasks = (1L..16L).map { owner ->
                executor.submit<Pair<Long, Boolean>> {
                    assertTrue(start.await(5, TimeUnit.SECONDS))
                    owner to ownership.acquire(owner, AudioKind.DICTATION)
                }
            }
            start.countDown()
            val results = tasks.map { it.get(10, TimeUnit.SECONDS) }
            val winners = results.filter { it.second }
            assertEquals(1, winners.size)
            assertEquals(AudioOwnershipSnapshot(winners.single().first, AudioKind.DICTATION), ownership.snapshot)
            results.filterNot { it.second }.forEach { assertFalse(ownership.release(it.first)) }
            assertTrue(ownership.release(winners.single().first))
        } finally {
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        }
    }
    @Test
    fun speechCaptureAndDictationShareOneExclusiveLease() {
        AudioKind.entries.forEach { active ->
            val ownership = AudioOwnership()
            assertTrue(ownership.acquire(1, active))
            AudioKind.entries.forEach { contender ->
                assertFalse(ownership.acquire(2, contender))
                assertEquals(AudioOwnershipSnapshot(1, active), ownership.snapshot)
            }
            assertFalse(ownership.release(2))
            assertTrue(ownership.release(1))
            assertTrue(ownership.acquire(2, AudioKind.SPEECH))
            assertFalse(ownership.release(1))
            assertEquals(AudioOwnershipSnapshot(2, AudioKind.SPEECH), ownership.snapshot)
        }
    }

    @Test
    fun failedCaptureCleanupQuarantinesItsLeaseIrreversibly() {
        val ownership = AudioOwnership()
        assertTrue(ownership.acquire(11, AudioKind.DICTATION))
        val released = ownership.completeCleanup(11, success = false)
        val quarantined = AudioOwnershipSnapshot(11, AudioKind.DICTATION, quarantined = true)
        assertEquals(quarantined, ownership.snapshot)
        assertFalse(released)
        assertTrue(ownership.owns(11))
        assertFalse(ownership.acquire(12, AudioKind.SPEECH))
        assertFalse(ownership.completeCleanup(11, success = true))
        assertFalse(ownership.completeCleanup(11, success = false))
        assertFalse(ownership.release(11))
        assertFalse(ownership.release(12))
        assertFalse(ownership.completeCleanup(12, success = true))
        assertFalse(ownership.completeCleanup(12, success = false))
        assertEquals(quarantined, ownership.snapshot)
    }

    @Test
    fun staleCleanupCannotReleaseOrQuarantineANewerOwner() {
        val ownership = AudioOwnership()
        assertTrue(ownership.acquire(11, AudioKind.DIAGNOSTIC))
        assertTrue(ownership.completeCleanup(11, success = true))
        assertTrue(ownership.acquire(12, AudioKind.SPEECH))
        val current = ownership.snapshot
        assertFalse(ownership.completeCleanup(11, success = false))
        assertFalse(ownership.completeCleanup(11, success = true))
        assertEquals(current, ownership.snapshot)
        assertTrue(ownership.completeCleanup(12, success = true))
        assertEquals(AudioOwnershipSnapshot(null, null), ownership.snapshot)
        assertTrue(ownership.acquire(13, AudioKind.DICTATION))
        assertFalse(ownership.completeCleanup(12, success = false))
        assertEquals(AudioOwnershipSnapshot(13, AudioKind.DICTATION), ownership.snapshot)
    }

}
