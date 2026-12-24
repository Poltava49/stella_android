package com.samantha.core

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class CaptureRequestDispatcherTest {
    @Test
    fun foregroundPromotionIsImmediateBeforeBlockedCaptureQueue() {
        val dispatcher = CaptureRequestDispatcher(10)
        val events = mutableListOf<String>()
        val pending = mutableListOf<() -> Unit>()
        val caller = Thread.currentThread()
        assertEquals(CaptureDispatch.ACCEPTED, dispatcher.request(20, {
            assertSame(caller, Thread.currentThread())
            assertTrue(dispatcher.hasAccepted)
            assertEquals(20L, dispatcher.acceptedVoiceToken)
            events.add("foreground")
        }, {
            assertSame(caller, Thread.currentThread())
            assertEquals(listOf("foreground"), events)
            events.add("enqueued")
            pending.add { events.add("capture") }
        }))
        // No worker has executed, yet foreground promotion has already completed.
        assertEquals(listOf("foreground", "enqueued"), events)
        assertEquals(1, pending.size)
        pending.single().invoke()
        assertEquals(listOf("foreground", "enqueued", "capture"), events)
        assertEquals(10L, dispatcher.ownerToken)
    }

    @Test
    fun replayAndBusyCannotPromoteQueueOrChangeTheAcceptedPair() {
        val dispatcher = CaptureRequestDispatcher(10)
        var promoted = 0
        var enqueued = 0
        assertEquals(CaptureDispatch.ACCEPTED, dispatcher.request(20, { promoted++ }, { enqueued++ }))
        val forbidden = { fail("Rejected request must not invoke callbacks"); Unit }
        assertEquals(CaptureDispatch.REPLAY, dispatcher.request(20, forbidden, forbidden))
        assertEquals(CaptureDispatch.BUSY, dispatcher.request(21, forbidden, forbidden))
        assertEquals(CaptureDispatch.BUSY, dispatcher.request(null, forbidden, forbidden))
        assertTrue(dispatcher.hasAccepted)
        assertEquals(20L, dispatcher.acceptedVoiceToken)
        assertEquals(10L, dispatcher.ownerToken)
        assertEquals(1, promoted)
        assertEquals(1, enqueued)
        assertTrue(dispatcher.matchesStop(10, 20))
    }

    @Test
    fun nullDiagnosticTokenStillRequiresAnAcceptedRequestAndMatchingOwner() {
        val dispatcher = CaptureRequestDispatcher(10)
        assertFalse(dispatcher.hasAccepted)
        assertNull(dispatcher.acceptedVoiceToken)
        assertFalse(dispatcher.matchesStop(10, null))
        assertEquals(CaptureDispatch.ACCEPTED, dispatcher.request(null, {}, {}))
        assertTrue(dispatcher.hasAccepted)
        assertNull(dispatcher.acceptedVoiceToken)
        assertTrue(dispatcher.matchesStop(10, null))
        assertFalse(dispatcher.matchesStop(11, null))
        assertFalse(dispatcher.matchesStop(10, 0))
        assertEquals(CaptureDispatch.REPLAY, dispatcher.request(null, { fail() }, { fail() }))
        assertEquals(CaptureDispatch.BUSY, dispatcher.request(20, { fail() }, { fail() }))
        assertTrue(dispatcher.matchesStop(10, null))
    }

    @Test
    fun staleOwnerAndVoiceCannotMatchTheCurrentDictation() {
        val dispatcher = CaptureRequestDispatcher(10)
        dispatcher.request(20, {}, {})
        assertFalse(dispatcher.matchesStop(9, 20))
        assertFalse(dispatcher.matchesStop(10, 19))
        assertFalse(dispatcher.matchesStop(10, null))
        assertFalse(dispatcher.matchesStop(9, 19))
        assertTrue(dispatcher.matchesStop(10, 20))
    }

    @Test
    fun scopedStopCancelsLateDecodeEvenAfterAudioLeaseHasBeenReleased() {
        val owner = 10L
        val token = 20L
        val ownership = AudioOwnership()
        val dispatcher = CaptureRequestDispatcher(owner)
        val session = DictationSession(token) { 0 }
        assertTrue(ownership.acquire(owner, AudioKind.DICTATION))
        dispatcher.request(token, {}, {})
        assertTrue(session.confirmRoute(token))
        assertTrue(session.append(token, shortArrayOf(123), 1))
        assertTrue(session.finishCapture(token))
        val pcm = checkNotNull(session.captureReleased(token, true))
        assertTrue(ownership.release(owner))
        assertFalse(ownership.owns(owner))
        assertTrue(dispatcher.matchesStop(owner, token))
        if (dispatcher.matchesStop(owner, token)) assertTrue(session.cancel(token))
        assertNull(session.complete(token, "Запомни ключи"))
        assertFalse(session.canPresent(token))
        assertEquals(123.toByte(), pcm.bytes[0])
        pcm.bytes.fill(0)
    }

    @Test
    fun scopedStopAlsoInvalidatesACompletedProposalWaitingForUiDelivery() {
        val owner = 10L
        val token = 20L
        val ownership = AudioOwnership()
        val dispatcher = CaptureRequestDispatcher(owner)
        val session = DictationSession(token) { 0 }
        ownership.acquire(owner, AudioKind.DICTATION)
        dispatcher.request(token, {}, {})
        session.confirmRoute(token)
        session.append(token, shortArrayOf(1), 1)
        session.finishCapture(token)
        val pcm = checkNotNull(session.captureReleased(token, true))
        ownership.release(owner)
        assertNotNull(session.complete(token, "Стоп"))
        assertTrue(session.canPresent(token))
        assertTrue(dispatcher.matchesStop(owner, token))
        assertTrue(session.cancel(token))
        assertFalse(session.canPresent(token))
        pcm.bytes.fill(0)
    }

    @Test
    fun failedPromotionNeverEnqueuesAndCannotBeReplayedAsAnotherRequest() {
        val dispatcher = CaptureRequestDispatcher(10)
        var enqueued = false
        assertThrows(IllegalStateException::class.java) {
            dispatcher.request(20, { throw IllegalStateException("Foreground promotion rejected") }, { enqueued = true })
        }
        assertFalse(enqueued)
        assertTrue(dispatcher.hasAccepted)
        assertEquals(20L, dispatcher.acceptedVoiceToken)
        assertTrue(dispatcher.matchesStop(10, 20))
        assertEquals(CaptureDispatch.REPLAY, dispatcher.request(20, { fail() }, { fail() }))
        assertEquals(CaptureDispatch.BUSY, dispatcher.request(21, { fail() }, { fail() }))
    }

    @Test
    fun failedEnqueuePreservesPromotedRequestIdentityForScopedCleanup() {
        val dispatcher = CaptureRequestDispatcher(10)
        var promoted = false
        assertThrows(IllegalArgumentException::class.java) {
            dispatcher.request(20, { promoted = true }, { throw IllegalArgumentException("Queue rejected") })
        }
        assertTrue(promoted)
        assertTrue(dispatcher.hasAccepted)
        assertTrue(dispatcher.matchesStop(10, 20))
        assertEquals(CaptureDispatch.REPLAY, dispatcher.request(20, { fail() }, { fail() }))
    }

    @Test
    fun reentrantPromotionCannotReplaceTheAcceptedIdentity() {
        val dispatcher = CaptureRequestDispatcher(10)
        var enqueued = 0
        assertEquals(CaptureDispatch.ACCEPTED, dispatcher.request(20, {
            assertTrue(dispatcher.hasAccepted)
            assertEquals(CaptureDispatch.REPLAY, dispatcher.request(20, { fail() }, { fail() }))
            assertEquals(CaptureDispatch.BUSY, dispatcher.request(21, { fail() }, { fail() }))
        }, { enqueued++ }))
        assertEquals(1, enqueued)
        assertTrue(dispatcher.matchesStop(10, 20))
    }

    @Test
    fun concurrentRequestsPromoteAndEnqueueExactlyOneOwner() {
        val dispatcher = CaptureRequestDispatcher(10)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(4)
        var promoted = 0
        var enqueued = 0
        try {
            val tasks = (20L..35L).map { token ->
                executor.submit<Pair<Long, CaptureDispatch>> {
                    assertTrue(start.await(5, TimeUnit.SECONDS))
                    token to dispatcher.request(token, { promoted++ }, { enqueued++ })
                }
            }
            start.countDown()
            val results = tasks.map { it.get(10, TimeUnit.SECONDS) }
            val accepted = results.filter { it.second == CaptureDispatch.ACCEPTED }
            assertEquals(1, accepted.size)
            assertEquals(15, results.count { it.second == CaptureDispatch.BUSY })
            assertEquals(1, promoted)
            assertEquals(1, enqueued)
            assertEquals(accepted.single().first, dispatcher.acceptedVoiceToken)
            assertTrue(dispatcher.matchesStop(10, accepted.single().first))
        } finally {
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        }
    }
}
