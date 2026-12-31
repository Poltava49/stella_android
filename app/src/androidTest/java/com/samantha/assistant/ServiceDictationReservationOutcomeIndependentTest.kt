package com.samantha.assistant

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.CapturedPcm
import com.samantha.core.DictationPhase
import com.samantha.core.DictationSession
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

/** V05 reservation/outcome source-only subset of V06/V09/V11/V17.
 * Each selected method requires a fresh process; SC03 deliberately preserves sticky quarantine.
 * Actual coordinator/reservation/session/108/decoder/authority; controlled FFI is not JNI proof.
 * No adapter registration issuer, clock replacement, private reset or fabricated outcome.
 */
@RunWith(AndroidJUnit4::class)
class ServiceDictationReservationOutcomeIndependentTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private fun fresh() {
        assertEquals("Fresh process required", ProcessQuarantinePhase.CLEAR, RuntimeAdmission.authority.snapshot.phase)
        assertFalse(DictationCoordinator.isBusy())
        assertFalse(InferenceRuntime.isBusy())
        assertFalse(AudioRuntime.isBusy())
    }

    @Test(timeout = 15000)
    fun SC01ActualReservationRetainsAllocatedOwnerWithoutCaptureOrOutcome() {
        fresh()
        val notifications = AtomicInteger()
        val notified = CountDownLatch(1)
        val failure = AtomicReference<Throwable>()
        val retained = AtomicReference<DictationServiceOutcome>()
        val reservationRef = AtomicReference<DictationServiceReservation>()
        val reservation = checkNotNull(DictationCoordinator.reserveForService { actual ->
            try {
                notifications.incrementAndGet(); retained.set(actual)
                val same = checkNotNull(reservationRef.get()).session
                val result = checkNotNull(DictationCoordinator.takeServiceOutcome(actual, same))
                assertNull(result.proposal)
                assertNull(result.completion)
                assertEquals(DictationServiceCleanup.KNOWN, result.cleanup)
                assertNull(DictationCoordinator.takeServiceOutcome(actual, same))
            } catch (problem: Throwable) { failure.set(problem) }
            finally { notified.countDown() }
        })
        reservationRef.set(reservation)
        try {
            assertSame(reservation.session, DictationCoordinator.find(reservation.session.token))
            assertEquals(DictationPhase.CONNECTING, reservation.session.snapshot.phase)
            assertNull(reservation.session.captureStartedAtMs)
            assertEquals(0, reservation.session.snapshot.sampleCount)
            assertNull(AudioRuntime.ownership.snapshot.owner)
            assertTrue(DictationCoordinator.isBusy())
            assertTrue(InferenceRuntime.isBusy())
            assertEquals(0, notifications.get())
            // Competing service admission cannot replace the actual admitted session/owner.
            assertNull(DictationCoordinator.reserveForService { fail("Competing service outcome") })
            assertSame(reservation.session, DictationCoordinator.find(reservation.session.token))
            DictationCoordinator.cancelOwner(reservation.owner xor 1L, reservation.session.token)
            assertSame(reservation.session, DictationCoordinator.find(reservation.session.token))
            assertEquals(0, notifications.get())
        } finally {
            DictationCoordinator.cancel(reservation.session)
            DictationCoordinator.workerBarrierForTests()
            instrumentation.waitForIdleSync()
        }
        assertFalse(DictationCoordinator.isBusy())
        assertFalse(InferenceRuntime.isBusy())
        assertFalse(AudioRuntime.isBusy())
        assertTrue(notified.await(5, TimeUnit.SECONDS))
        instrumentation.waitForIdleSync()
        failure.get()?.let { throw AssertionError("Actual predecode terminal delivery assertion", it) }
        assertEquals(1, notifications.get())
        assertNull(DictationCoordinator.takeServiceOutcome(checkNotNull(retained.get()), reservation.session))
    }

    private class Turn(val reservation: DictationServiceReservation, val pcm: CapturedPcm)

    private fun released(reservation: DictationServiceReservation): Turn {
        val session = reservation.session
        assertTrue(DictationCoordinator.captureEnqueued(session, reservation.owner))
        assertTrue(session.confirmRoute(session.token))
        assertNotNull(session.captureStartedAtMs)
        val samples = shortArrayOf(12, -23)
        try { assertTrue(session.append(session.token, samples, samples.size)) }
        finally { samples.fill(0) }
        assertTrue(session.finishCapture(session.token))
        val pcm = checkNotNull(session.captureReleased(session.token, true))
        assertTrue(session.matchesCaptureRelease(pcm))
        // Controlled capture owns no Android recorder. Wrong ACK cannot release this real pending record.
        assertFalse(DictationCoordinator.captureCleanupComplete(session.token, reservation.owner xor 1L, true))
        assertTrue(DictationCoordinator.captureCleanupComplete(session.token, reservation.owner, true))
        return Turn(reservation, pcm)
    }

    private class Ffi(private val expected: ByteArray, private val closeFailure: Throwable?) : TinyAsrCalls {
        val events = CopyOnWriteArrayList<String>()
        val buffers = CopyOnWriteArrayList<ByteArray>()
        private val model = object : TinyAsrCalls.Models {}
        private val nativeSession = object : TinyAsrCalls.Session {}
        override fun load(asr: File, vad: File): TinyAsrCalls.Models {
            check(asr.name == "113-controlled-asr" && vad.name == "113-controlled-vad")
            events.add("LOAD"); return model
        }
        override fun newSession(models: TinyAsrCalls.Models): TinyAsrCalls.Session {
            check(models === model); events.add("NEW_SESSION"); return nativeSession
        }
        override fun push(session: TinyAsrCalls.Session, pcm: ByteArray, offset: Int, byteCount: Int): ByteArray {
            check(session === nativeSession && pcm === expected && offset == 0 && byteCount == 4)
            events.add("PUSH")
            return "[]".toByteArray().also { buffers.add(it) }
        }
        override fun finish(session: TinyAsrCalls.Session): ByteArray {
            check(session === nativeSession); events.add("FINISH")
            return "[{\"type\":\"commit\",\"words\":[{\"text\":\"Привет\",\"start\":0,\"end\":1}]}]"
                .toByteArray(Charsets.UTF_8).also { buffers.add(it) }
        }
        override fun closeSession(session: TinyAsrCalls.Session) {
            check(session === nativeSession); events.add("CLOSE_SESSION"); closeFailure?.let { throw it }
        }
        override fun closeModels(models: TinyAsrCalls.Models) {
            check(models === model); events.add("CLOSE_MODELS")
        }
    }

    private class Observed(turn: Turn, context: android.content.Context, closeFailure: Throwable?) {
        val calls = Ffi(turn.pcm.bytes, closeFailure)
        val port = AtomicReference<DictationNativeOperationPort>()
        val actualCompletions = CopyOnWriteArrayList<UseCompletion>()
        val beforeFinalizer = AtomicReference<DictationNativeSnapshot>()
        val control = Executors.newSingleThreadScheduledExecutor()
        private val anchor = checkNotNull(turn.reservation.session.decodeDeadlineMillis) - 30000L
        val supervisor = DictationNativeSupervisor(control, { anchor }, Executor { task ->
            DictationCoordinator.SHARED_WORKER.execute(task)
        }, DictationUseFinalizer { actual ->
            beforeFinalizer.set(checkNotNull(port.get()).snapshot())
            actual().also { actualCompletions.add(it) }
        })
        val factory = DictationObservedDecoderFactory { actual ->
            port.set(actual)
            TinyAsrDictationDecoder(calls, { _, cancelled ->
                check(!cancelled())
                // Public controlled model-source leaf; File objects are not opened or read.
                TinyAsrModelFiles(File(context.cacheDir, "113-controlled-asr"), File(context.cacheDir, "113-controlled-vad"))
            }, actual)
        }
        fun finish() { control.shutdown(); check(control.awaitTermination(5, TimeUnit.SECONDS)) }
    }

    private fun assertActualCleanup(turn: Turn, observed: Observed) {
        assertEquals(listOf("LOAD", "NEW_SESSION", "PUSH", "FINISH", "CLOSE_SESSION", "CLOSE_MODELS"), observed.calls.events.toList())
        assertTrue(observed.calls.buffers.all { bytes -> bytes.all { it == 0.toByte() } })
        assertTrue(turn.pcm.bytes.all { it == 0.toByte() })
        assertFalse(turn.reservation.session.matchesCaptureRelease(turn.pcm))
        assertEquals(1, observed.actualCompletions.size)
    }

    @Test(timeout = 15000)
    fun SC02ActualKnownOutcomeIsGuardedExactSessionOneShotAndNotReplayable() {
        fresh()
        val notified = CountDownLatch(1)
        val failure = AtomicReference<Throwable>()
        val retained = AtomicReference<DictationServiceOutcome>()
        val reservationRef = AtomicReference<DictationServiceReservation>()
        val notifications = AtomicInteger()
        val capturedText = AtomicReference<String>()
        val reservation = checkNotNull(DictationCoordinator.reserveForService { actual ->
            try {
                notifications.incrementAndGet(); retained.set(actual)
                val same = checkNotNull(reservationRef.get()).session
                val foreignSameToken = DictationSession(same.token, SystemClock::elapsedRealtime)
                assertNull(DictationCoordinator.takeServiceOutcome(actual, foreignSameToken))
                val result = checkNotNull(DictationCoordinator.takeServiceOutcome(actual, same))
                assertEquals(UseCompletion.CURRENT, result.completion)
                assertEquals(DictationServiceCleanup.KNOWN, result.cleanup)
                capturedText.set(checkNotNull(result.proposal).text)
                assertNull(DictationCoordinator.takeServiceOutcome(actual, same))
            } catch (problem: Throwable) { failure.set(problem) }
            finally { notified.countDown() }
        })
        reservationRef.set(reservation)
        val turn = released(reservation)
        val observed = Observed(turn, context, null)
        try {
            DictationCoordinator.decode(context, reservation.session, turn.pcm, observed.factory, observed.supervisor)
            DictationCoordinator.workerBarrierForTests()
            assertTrue(notified.await(5, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
            failure.get()?.let { throw AssertionError("Actual service delivery assertion", it) }
            assertEquals(1, notifications.get())
            assertEquals("Привет", capturedText.get())
            assertNull(DictationCoordinator.takeServiceOutcome(checkNotNull(retained.get()), reservation.session))
            assertActualCleanup(turn, observed)
            assertEquals(listOf(UseCompletion.CURRENT), observed.actualCompletions.toList())
            assertFalse(RuntimeAdmission.isQuarantined())
            assertFalse(InferenceRuntime.isBusy())
        } finally {
            DictationCoordinator.workerBarrierForTests(); observed.finish()
            DictationCoordinator.cancel(reservation.session)
        }
    }

    @Test(timeout = 15000)
    fun SC03ActualCloseFailureOnlyDeliversCleanupUnknownAndRetainsQuarantine() {
        fresh()
        val notified = CountDownLatch(1)
        val failure = AtomicReference<Throwable>()
        val retained = AtomicReference<DictationServiceOutcome>()
        val reservationRef = AtomicReference<DictationServiceReservation>()
        val notifications = AtomicInteger()
        val original = IllegalStateException("113 controlled recognizer-close failure")
        val reservation = checkNotNull(DictationCoordinator.reserveForService { actual ->
            try {
                notifications.incrementAndGet(); retained.set(actual)
                val same = checkNotNull(reservationRef.get()).session
                val result = checkNotNull(DictationCoordinator.takeServiceOutcome(actual, same))
                assertNull(result.proposal)
                assertEquals(DictationServiceCleanup.UNKNOWN, result.cleanup)
                assertEquals(UseCompletion.REVOKED, result.completion)
                assertNull(DictationCoordinator.takeServiceOutcome(actual, same))
            } catch (problem: Throwable) { failure.set(problem) }
            finally { notified.countDown() }
        })
        reservationRef.set(reservation)
        val turn = released(reservation)
        val observed = Observed(turn, context, original)
        try {
            DictationCoordinator.decode(context, reservation.session, turn.pcm, observed.factory, observed.supervisor)
            DictationCoordinator.workerBarrierForTests()
            assertTrue(notified.await(5, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
            failure.get()?.let { throw AssertionError("Actual cleanup-only service delivery assertion", it) }
            assertEquals(1, notifications.get())
            assertActualCleanup(turn, observed)
            assertSame(original, checkNotNull(observed.beforeFinalizer.get()).recognizerCloseFailure)
            assertEquals(DictationNativeRelease.UNKNOWN, checkNotNull(observed.beforeFinalizer.get()).recognizer)
            assertEquals(listOf(UseCompletion.REVOKED), observed.actualCompletions.toList())
            assertNull(DictationCoordinator.takeServiceOutcome(checkNotNull(retained.get()), reservation.session))
            assertTrue(RuntimeAdmission.authority.snapshot.quarantined)
            assertNull(DictationCoordinator.reserveForService { fail("Quarantined service outcome") })
        } finally {
            DictationCoordinator.workerBarrierForTests(); observed.finish()
            DictationCoordinator.cancel(reservation.session)
        }
        // Deliberately retain sticky quarantine; next selector must use a fresh process.
    }
}
