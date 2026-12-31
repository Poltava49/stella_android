package com.samantha.assistant

import android.os.Handler
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.CapturedPcm
import com.samantha.core.DictationPhase
import com.samantha.core.DictationProposal
import com.samantha.core.DictationSession
import com.samantha.core.OwnerAllocation
import com.samantha.core.ProcessQuarantinePhase
import com.samantha.core.UseCompletion
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** CR-04/LF01-LF04. Each selected method requires its own fresh process.
 * Actual coordinator/session/authority/supervisor/decoder; controlled FFI is not JNI proof.
 * No reset, synthetic registration, success setter, model files or resource-free production lane.
 */
@RunWith(AndroidJUnit4::class)
class DictationObservedFactoryBoundaryIndependentTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private class Turn(val session: DictationSession, val pcm: CapturedPcm,
        val delivered: CountDownLatch, val proposals: CopyOnWriteArrayList<Pair<DictationSession, DictationProposal>>)

    private fun turn(): Turn {
        assertEquals("Fresh process required", ProcessQuarantinePhase.CLEAR, RuntimeAdmission.authority.snapshot.phase)
        assertFalse(InferenceRuntime.isBusy())
        assertFalse(AudioRuntime.isBusy())
        val delivered = CountDownLatch(1)
        val proposals = CopyOnWriteArrayList<Pair<DictationSession, DictationProposal>>()
        val session = checkNotNull(DictationCoordinator.reserve { actual, proposal ->
            proposals.add(actual to proposal); delivered.countDown()
        })
        val owner = when (val allocation = AudioRuntime.nextOwner()) {
            is OwnerAllocation.Granted -> allocation.owner
            is OwnerAllocation.Denied -> throw AssertionError("Unexpected denied capture fixture owner")
        }
        DictationCoordinator.associateOwner(session, owner)
        check(DictationCoordinator.captureEnqueued(session, owner))
        check(session.confirmRoute(session.token))
        val samples = shortArrayOf(12, -23)
        try { check(session.append(session.token, samples, samples.size)) }
        finally { samples.fill(0) }
        check(session.finishCapture(session.token))
        val pcm = checkNotNull(session.captureReleased(session.token, true))
        check(session.matchesCaptureRelease(pcm))
        // Controlled capture owns no Android recorder. The real capture ledger receives its exact own ACK.
        check(DictationCoordinator.captureCleanupComplete(session.token, owner, true))
        return Turn(session, pcm, delivered, proposals)
    }

    private fun assertReleased(turn: Turn) {
        assertTrue(turn.pcm.bytes.all { it == 0.toByte() })
        assertFalse(turn.session.matchesCaptureRelease(turn.pcm))
    }

    private fun assertNotAcquired(snapshot: DictationNativeSnapshot) {
        assertNull(snapshot.inFlight)
        assertEquals(DictationNativeRelease.NOT_ACQUIRED, snapshot.models)
        assertEquals(DictationNativeRelease.NOT_ACQUIRED, snapshot.recognizer)
        assertNull(snapshot.operationFailure)
        assertNull(snapshot.finishFailure)
        assertNull(snapshot.recognizerCloseFailure)
        assertNull(snapshot.modelCloseFailure)
    }

    @Test(timeout = 15000)
    fun LF01DualFactoryLiteralUsesActualStandardCoordinatorAndKnownSettlement() {
        val turn = turn()
        val old = DictationCoordinator.decoder
        val creations = AtomicInteger()
        val invocations = AtomicInteger()
        val actualPort = AtomicReference<DictationNativeOperationPort>()
        val before = AtomicReference<DictationNativeSnapshot>()
        val after = AtomicReference<DictationNativeSnapshot>()
        val outerContext = AtomicReference<android.content.Context>()
        val outerPcm = AtomicReference<CapturedPcm>()
        val outerCancelled = AtomicReference<() -> Boolean>()
        val innerContext = AtomicReference<android.content.Context>()
        val innerPcm = AtomicReference<CapturedPcm>()
        val innerCancelled = AtomicReference<() -> Boolean>()
        // Exact audited managed body: atomic observations plus a literal; no external resource acquisition.
        val literal = object : DictationCoordinator.Decoder, DictationObservedDecoderFactory {
            override fun recognize(context: android.content.Context, pcm: CapturedPcm,
                cancelled: () -> Boolean): String {
                invocations.incrementAndGet()
                innerContext.set(context); innerPcm.set(pcm); innerCancelled.set(cancelled)
                return "Привет"
            }
            override fun create(port: DictationNativeOperationPort): DictationCoordinator.Decoder {
                creations.incrementAndGet(); actualPort.set(port)
                val same = this
                return DictationCoordinator.Decoder { context, pcm, cancelled ->
                    outerContext.set(context); outerPcm.set(pcm); outerCancelled.set(cancelled)
                    before.set(port.snapshot())
                    try { same.recognize(context, pcm, cancelled) }
                    finally { after.set(port.snapshot()) }
                }
            }
        }
        DictationCoordinator.decoder = literal
        try {
            DictationCoordinator.decode(context, turn.session, turn.pcm)
            DictationCoordinator.workerBarrierForTests()
            assertTrue(turn.delivered.await(5, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
            assertEquals(1, creations.get()); assertEquals(1, invocations.get())
            assertSame(outerContext.get(), innerContext.get())
            assertSame(context.applicationContext, innerContext.get())
            assertSame(turn.pcm, outerPcm.get()); assertSame(turn.pcm, innerPcm.get())
            assertSame(outerCancelled.get(), innerCancelled.get())
            assertNotAcquired(checkNotNull(before.get()))
            assertNotAcquired(checkNotNull(after.get()))
            assertNotAcquired(checkNotNull(actualPort.get()).snapshot())
            assertEquals(1, turn.proposals.size)
            assertSame(turn.session, turn.proposals.single().first)
            assertEquals("Привет", turn.proposals.single().second.text)
            assertEquals(DictationPhase.COMPLETED, turn.session.snapshot.phase)
            assertFalse(InferenceRuntime.isBusy()); assertFalse(RuntimeAdmission.isQuarantined())
            assertReleased(turn)
        } finally {
            DictationCoordinator.workerBarrierForTests()
            DictationCoordinator.decoder = old
            DictationCoordinator.cancel(turn.session)
        }
    }

    @Test(timeout = 15000)
    fun LF02PlainLegacyLiteralRemainsCallableButCannotProveNativeCleanup() {
        val turn = turn()
        val old = DictationCoordinator.decoder
        val invocations = AtomicInteger()
        DictationCoordinator.decoder = DictationCoordinator.Decoder { _, _, _ ->
            invocations.incrementAndGet(); "Привет"
        }
        try {
            DictationCoordinator.decode(context, turn.session, turn.pcm)
            DictationCoordinator.workerBarrierForTests()
            instrumentation.waitForIdleSync()
            assertEquals(1, invocations.get())
            assertEquals(0, turn.proposals.size)
            assertFalse(turn.session.canPresent(turn.session.token))
            assertTrue(RuntimeAdmission.authority.snapshot.quarantined)
            assertTrue(InferenceRuntime.isQuarantined())
            assertNull(DictationCoordinator.reserve { _, _ -> fail("Quarantined proposal") })
            assertReleased(turn)
        } finally {
            DictationCoordinator.workerBarrierForTests()
            DictationCoordinator.decoder = old
            DictationCoordinator.cancel(turn.session)
            // Deliberately retain sticky process quarantine. Next method needs a fresh process.
        }
    }

    private class Ffi(private val expectedPcm: ByteArray, private val closeFailure: Throwable?) : TinyAsrCalls {
        val events = CopyOnWriteArrayList<String>()
        val threads = CopyOnWriteArrayList<Thread>()
        val buffers = CopyOnWriteArrayList<ByteArray>()
        private val model = object : TinyAsrCalls.Models {}
        private val session = object : TinyAsrCalls.Session {}
        private fun record(event: String) { events.add(event); threads.add(Thread.currentThread()) }
        override fun load(asr: File, vad: File): TinyAsrCalls.Models {
            record("LOAD"); check(asr.name == "108-controlled-asr" && vad.name == "108-controlled-vad")
            return model
        }
        override fun newSession(models: TinyAsrCalls.Models): TinyAsrCalls.Session {
            record("NEW_SESSION"); check(models === model); return session
        }
        override fun push(session: TinyAsrCalls.Session, pcm: ByteArray, offset: Int, byteCount: Int): ByteArray {
            record("PUSH"); check(session === this.session && pcm === expectedPcm && offset == 0 && byteCount == 4)
            return "[]".toByteArray(Charsets.UTF_8).also { buffers.add(it) }
        }
        override fun finish(session: TinyAsrCalls.Session): ByteArray {
            record("FINISH"); check(session === this.session)
            return "[{\"type\":\"commit\",\"words\":[{\"text\":\"Привет\",\"start\":0,\"end\":1}]}]"
                .toByteArray(Charsets.UTF_8).also { buffers.add(it) }
        }
        override fun closeSession(session: TinyAsrCalls.Session) {
            record("CLOSE_SESSION"); check(session === this.session); closeFailure?.let { throw it }
        }
        override fun closeModels(models: TinyAsrCalls.Models) { record("CLOSE_MODELS"); check(models === model) }
    }

    private class Observed(turn: Turn, context: android.content.Context, closeFailure: Throwable? = null) {
        val port = AtomicReference<DictationNativeOperationPort>()
        val calls = Ffi(turn.pcm.bytes, closeFailure)
        val posts = AtomicInteger()
        val delegates = AtomicInteger()
        val phaseBeforeDelegate = AtomicReference<ProcessQuarantinePhase>()
        val snapshotBeforeDelegate = AtomicReference<DictationNativeSnapshot>()
        val completion = AtomicReference<UseCompletion>()
        val control = Executors.newSingleThreadScheduledExecutor()
        private val anchor = checkNotNull(turn.session.decodeDeadlineMillis) - 30000L
        val supervisor = DictationNativeSupervisor(control, { anchor }, Executor { task ->
            posts.incrementAndGet(); DictationCoordinator.SHARED_WORKER.execute(task)
        }, DictationUseFinalizer { actual ->
            phaseBeforeDelegate.set(RuntimeAdmission.authority.snapshot.phase)
            snapshotBeforeDelegate.set(checkNotNull(port.get()).snapshot())
            delegates.incrementAndGet()
            actual().also { completion.set(it) }
        })
        val factory = DictationObservedDecoderFactory { actual ->
            port.set(actual)
            TinyAsrDictationDecoder(calls, { _, cancelled ->
                check(!cancelled())
                // Controlled model-source leaf only; these File objects are never opened/read/written.
                TinyAsrModelFiles(File(context.cacheDir, "108-controlled-asr"), File(context.cacheDir, "108-controlled-vad"))
            }, actual)
        }
        fun stopOwnControlAfterWorkerReturned() { control.shutdown(); check(control.awaitTermination(5, TimeUnit.SECONDS)) }
    }

    private fun assertSixActualBoundaries(observed: Observed) {
        assertEquals(listOf("LOAD", "NEW_SESSION", "PUSH", "FINISH", "CLOSE_SESSION", "CLOSE_MODELS"), observed.calls.events.toList())
        assertEquals(6, observed.calls.threads.size)
        assertTrue(observed.calls.threads.all { it === observed.calls.threads.first() })
        assertTrue(observed.calls.buffers.all { buffer -> buffer.all { it == 0.toByte() } })
        assertEquals(1, observed.posts.get()); assertEquals(1, observed.delegates.get())
    }

    @Test(timeout = 15000)
    fun LF03ActualSixBoundaryDecoderLedgerAndOuterSettlementPublishKnownResult() {
        val turn = turn()
        val observed = Observed(turn, context)
        try {
            DictationCoordinator.decode(context, turn.session, turn.pcm, observed.factory, observed.supervisor)
            DictationCoordinator.workerBarrierForTests()
            assertTrue(turn.delivered.await(5, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
            assertSixActualBoundaries(observed)
            assertEquals(ProcessQuarantinePhase.CLEAR, observed.phaseBeforeDelegate.get())
            assertEquals(UseCompletion.CURRENT, observed.completion.get())
            val snapshot = checkNotNull(observed.snapshotBeforeDelegate.get())
            assertNull(snapshot.inFlight)
            assertEquals(DictationNativeRelease.RELEASED, snapshot.recognizer)
            assertEquals(DictationNativeRelease.RELEASED, snapshot.models)
            assertNull(snapshot.operationFailure); assertNull(snapshot.finishFailure)
            assertNull(snapshot.recognizerCloseFailure); assertNull(snapshot.modelCloseFailure)
            assertEquals(1, turn.proposals.size)
            assertSame(turn.session, turn.proposals.single().first)
            assertEquals("Привет", turn.proposals.single().second.text)
            assertFalse(InferenceRuntime.isBusy()); assertFalse(RuntimeAdmission.isQuarantined())
            assertReleased(turn)
        } finally {
            DictationCoordinator.workerBarrierForTests()
            observed.stopOwnControlAfterWorkerReturned()
            DictationCoordinator.cancel(turn.session)
        }
    }

    @Test(timeout = 15000)
    fun LF04OriginalCloseFailureRequestsQuarantineBeforeActualOuterSettlement() {
        val turn = turn()
        val originalClose = IllegalStateException("108 controlled recognizer-close failure")
        val observed = Observed(turn, context, originalClose)
        val mainEntered = CountDownLatch(1)
        val mainRelease = CountDownLatch(1)
        val mainTimedOut = AtomicInteger()
        check(Handler(Looper.getMainLooper()).post {
            mainEntered.countDown()
            if (!mainRelease.await(8, TimeUnit.SECONDS)) mainTimedOut.incrementAndGet()
        })
        try {
            assertTrue(mainEntered.await(5, TimeUnit.SECONDS))
            DictationCoordinator.decode(context, turn.session, turn.pcm, observed.factory, observed.supervisor)
            DictationCoordinator.workerBarrierForTests()
            // Real main is bounded-held; actual REQUESTED cannot be hidden by an early COMMITTED callback.
            assertSixActualBoundaries(observed)
            assertEquals(ProcessQuarantinePhase.REQUESTED, observed.phaseBeforeDelegate.get())
            assertEquals(UseCompletion.REVOKED, observed.completion.get())
            val snapshot = checkNotNull(observed.snapshotBeforeDelegate.get())
            assertNull(snapshot.inFlight)
            assertSame(originalClose, snapshot.recognizerCloseFailure)
            assertNull(snapshot.operationFailure); assertNull(snapshot.finishFailure); assertNull(snapshot.modelCloseFailure)
            assertEquals(DictationNativeRelease.UNKNOWN, snapshot.recognizer)
            assertSame(originalClose, checkNotNull(observed.port.get()).snapshot().recognizerCloseFailure)
            assertEquals(ProcessQuarantinePhase.REQUESTED, RuntimeAdmission.authority.snapshot.phase)
            assertEquals(0, turn.proposals.size)
            assertFalse(turn.session.canPresent(turn.session.token))
            assertTrue(InferenceRuntime.isQuarantined())
            assertNull(DictationCoordinator.reserve { _, _ -> fail("Quarantined proposal") })
            assertReleased(turn)
        } finally {
            mainRelease.countDown()
            DictationCoordinator.workerBarrierForTests()
            instrumentation.waitForIdleSync()
            observed.stopOwnControlAfterWorkerReturned()
            DictationCoordinator.cancel(turn.session)
        }
        assertEquals(0, mainTimedOut.get())
        assertEquals(0, turn.proposals.size)
        assertTrue(RuntimeAdmission.authority.snapshot.quarantined)
        // No reset/late callback can return this process to CLEAR.
    }
}
