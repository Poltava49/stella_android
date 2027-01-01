package com.samantha.assistant

import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.DictationPhase
import com.samantha.core.DictationSession
import com.samantha.core.InferenceKind
import com.samantha.core.InferenceOwnership
import com.samantha.core.ProcessQuarantinePhase
import org.junit.Assert.*
import org.junit.Test
import java.util.ArrayDeque
import java.util.concurrent.Delayed
import java.util.concurrent.Executor
import java.util.concurrent.FutureTask
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Each sticky-authority method requires a fresh instrumentation process. No resets. */
class DictationFirstStopIndependentTest {
    private class Task(command: Runnable) : FutureTask<Unit>(command, Unit), ScheduledFuture<Unit> {
        override fun getDelay(unit: TimeUnit): Long = unit.convert(250, TimeUnit.MILLISECONDS)
        override fun compareTo(other: Delayed): Int = 0
    }
    private class Control : ScheduledThreadPoolExecutor(1) {
        val pending = ArrayDeque<Task>()
        override fun schedule(command: Runnable, delay: Long, unit: TimeUnit): ScheduledFuture<*> {
            assertEquals(250L, unit.toMillis(delay))
            return Task(command).also { pending.addLast(it) }
        }
        fun pollOnce() { check(pending.isNotEmpty()); pending.removeFirst().run() }
    }
    private class Worker : Executor {
        var pending: Runnable? = null
        var dispatches = 0
        override fun execute(command: Runnable) {
            check(pending == null)
            dispatches++
            pending = command
        }
        fun release() { pending?.also { pending = null; it.run() } }
    }
    private class Assembly(clock: () -> Long) {
        val control = Control()
        val worker = Worker()
        val supervisor = DictationNativeSupervisor(control, clock, worker)
        val factories = AtomicInteger()
        val proposals = AtomicInteger()
        val session = checkNotNull(DictationCoordinator.reserve(observation = null) { _, _ -> proposals.incrementAndGet() })
        val pcm: com.samantha.core.CapturedPcm
        init {
            check(session.confirmRoute(session.token))
            check(session.append(session.token, shortArrayOf(21, 22, 23), 3))
            check(session.finishCapture(session.token))
            pcm = checkNotNull(session.captureReleased(session.token, true))
            DictationCoordinator.decode(InstrumentationRegistry.getInstrumentation().targetContext, session, pcm,
                DictationObservedDecoderFactory {
                    factories.incrementAndGet()
                    error("Stopped queued operation must not construct decoder")
                }, supervisor)
            check(worker.dispatches == 1 && worker.pending != null)
        }
        fun cleanup(expectedWorkerFailure: Throwable? = null) {
            try {
                try {
                    worker.release() // Same actual coordinator job reaches its own finally/wipe.
                } catch (failure: Throwable) {
                    if (expectedWorkerFailure == null) throw failure
                    assertSame(expectedWorkerFailure, failure)
                } finally {
                    assertTrue(pcm.bytes.all { it == 0.toByte() })
                    assertEquals(0, factories.get())
                    assertEquals(0, proposals.get())
                }
            } finally { control.shutdownNow() }
        }
    }

    @Test(timeout = 45000)
    fun firstStopAt1000AdoptedAt6000RequestsQuarantineBeforeQueuedUse() {
        val now = AtomicLong(1000)
        val stopRead = AtomicInteger()
        var stopping = false
        val fixture = Assembly {
            if (stopping && stopRead.getAndIncrement() == 0) now.getAndSet(6000) else now.get()
        }
        try {
            assertEquals(ProcessQuarantinePhase.CLEAR, RuntimeAdmission.authority.snapshot.phase)
            stopping = true
            DictationCoordinator.discard(fixture.session)
            // No timer, worker or follow-up cancel was invoked to manufacture expiry.
            assertTrue(stopRead.get() >= 2)
            assertTrue(RuntimeAdmission.authority.snapshot.quarantined)
            assertTrue(DictationCoordinator.isBusy())
            for (kind in InferenceKind.entries) assertNull(InferenceRuntime.ownership.acquire(kind))
            assertEquals(1, fixture.worker.dispatches)
            assertEquals(0, fixture.factories.get())
            assertTrue(fixture.pcm.bytes.any { it != 0.toByte() })
        } finally { fixture.cleanup() }
    }

    @Test(timeout = 45000)
    fun repeatedStopDoesNotRenewFirst1000AnchorAt6000Poll() {
        val now = AtomicLong(1000)
        val reads = AtomicInteger()
        val fixture = Assembly { reads.incrementAndGet(); now.get() }
        try {
            DictationCoordinator.discard(fixture.session)
            assertEquals(ProcessQuarantinePhase.CLEAR, RuntimeAdmission.authority.snapshot.phase)
            now.set(4000)
            val beforeRepeat = reads.get()
            DictationCoordinator.discard(fixture.session)
            assertEquals(beforeRepeat, reads.get())
            now.set(6000)
            fixture.control.pollOnce()
            assertTrue(RuntimeAdmission.authority.snapshot.quarantined)
            assertTrue(DictationCoordinator.isBusy())
            assertEquals(0, fixture.factories.get())
        } finally { fixture.cleanup() }
    }

    @Test(timeout = 45000)
    fun failedFirstStopClockWithDispatchedUnreturnedJobQuarantinesAndRetainsOriginal() {
        val original = IllegalStateException("first Stop clock unavailable")
        var failClock = false
        val fixture = Assembly { if (failClock) throw original else 1000L }
        try {
            failClock = true
            try {
                DictationCoordinator.discard(fixture.session)
                fail("Original first Stop clock failure required")
            } catch (failure: IllegalStateException) { assertSame(original, failure) }
            assertTrue(RuntimeAdmission.authority.snapshot.quarantined)
            assertTrue(DictationCoordinator.isBusy())
            assertEquals(0, fixture.factories.get())
        } finally { fixture.cleanup(original) }
    }

    @Test(timeout = 45000)
    fun foreignUnassociatedBindingIsRejectedBeforeClockAndFenceEffects() {
        val calls = AtomicInteger()
        val control = Control()
        val supervisor = DictationNativeSupervisor(control, { calls.incrementAndGet(); error("Foreign clock touched") }, Worker())
        val gate = InferenceOwnership()
        val lease = checkNotNull(gate.acquire(InferenceKind.DICTATION))
        val publication = checkNotNull(gate.publication(lease))
        val session = DictationSession(41) { 1000L }
        val fence = DictationNativeFence()
        val binding = DictationNativeBinding(session, session.token, null, gate, lease, publication, fence,
            DictationObservedDecoderFactory { error("Foreign factory touched") }, 31000L)
        try {
            supervisor.observePendingStop(binding, DictationNativeStop.CANCEL)
            assertEquals(0, calls.get())
            assertFalse(fence.revoked)
            assertEquals(ProcessQuarantinePhase.CLEAR, gate.authority.snapshot.phase)
            assertTrue(gate.canExecute(lease))
            assertSame(publication, gate.publication(lease))
            assertTrue(control.pending.isEmpty())
            assertEquals(DictationPhase.CONNECTING, session.snapshot.phase)
        } finally {
            gate.authority.closePublication(publication)
            gate.complete(lease, true)
            control.shutdownNow()
        }
    }
}
