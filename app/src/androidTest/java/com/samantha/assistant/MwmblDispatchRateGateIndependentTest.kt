package com.samantha.assistant

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual gate only. Operations are counted leaves, not network/owner capability evidence. */
@RunWith(AndroidJUnit4::class)
class MwmblDispatchRateGateIndependentTest {
    @Test fun firstActualOperationAndSeparate99910001001Boundaries() {
        for (elapsed in listOf(999L, 1000L, 1001L)) {
            val gate = MwmblDispatchRateGate(); var calls = 0
            assertEquals(MwmblDispatchRateGate.Decision.DISPATCHED, gate.dispatch({ 1000L }) { calls++ })
            val result = gate.dispatch({ 1000L + elapsed }) { calls++ }
            assertEquals(if (elapsed < 1000L) MwmblDispatchRateGate.Decision.RATE_LIMITED
                else MwmblDispatchRateGate.Decision.DISPATCHED, result)
            assertEquals(if (elapsed < 1000L) 1 else 2, calls)
        }
    }

    @Test fun rejectedAttemptCannotMoveActualDispatchAnchor() {
        val gate = MwmblDispatchRateGate(); var calls = 0
        gate.dispatch({ 1000L }) { calls++ }
        assertEquals(MwmblDispatchRateGate.Decision.RATE_LIMITED, gate.dispatch({ 1999L }) { calls++ })
        assertEquals(MwmblDispatchRateGate.Decision.DISPATCHED, gate.dispatch({ 2000L }) { calls++ })
        assertEquals(2, calls)
    }

    @Test fun invalidAndBackwardClockCannotInvokeOperation() {
        val gate = MwmblDispatchRateGate(); var calls = 0
        assertEquals(MwmblDispatchRateGate.Decision.INVALID_CLOCK, gate.dispatch({ -1L }) { calls++ })
        assertEquals(0, calls)
        gate.dispatch({ 5000L }) { calls++ }
        assertEquals(MwmblDispatchRateGate.Decision.INVALID_CLOCK, gate.dispatch({ 4999L }) { calls++ })
        assertEquals(1, calls)
    }

    @Test fun throwingClockCannotInvokeOperationOrReplaceOriginalFailure() {
        for (failure in listOf(IllegalStateException("Synthetic clock"), AssertionError("Synthetic clock error"))) {
            val gate = MwmblDispatchRateGate(); var calls = 0
            // S permits fail-closed classification or propagation, never an operation after failure.
            var caught: Throwable? = null
            try { gate.dispatch({ throw failure }) { calls++ } }
            catch (actual: Throwable) { caught = actual }
            if (caught != null) assertSame(failure, caught)
            assertEquals(0, calls)
        }
    }

    @Test fun failedActualOperationConsumesIntervalWithoutRetry() {
        val gate = MwmblDispatchRateGate(); var calls = 0
        val original = IOException("Synthetic unknown connect")
        val caught = assertThrows(IOException::class.java) {
            gate.dispatch({ 1000L }) { calls++; throw original }
        }
        assertSame(original, caught)
        assertEquals(MwmblDispatchRateGate.Decision.RATE_LIMITED, gate.dispatch({ 1999L }) { calls++ })
        assertEquals(1, calls)
    }

    @Test(timeout = 10000) fun heldActualOperationCannotQueueAnotherDispatchOrClockRead() {
        val gate = MwmblDispatchRateGate(); val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val calls = AtomicInteger(); val blockedClockReads = AtomicInteger()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val first = executor.submit<MwmblDispatchRateGate.Decision> {
                gate.dispatch({ 1000L }) {
                    calls.incrementAndGet(); entered.countDown()
                    assertTrue(release.await(3, TimeUnit.SECONDS))
                }
            }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            assertEquals(MwmblDispatchRateGate.Decision.RATE_LIMITED,
                gate.dispatch({ blockedClockReads.incrementAndGet(); 2000L }) { calls.incrementAndGet() })
            assertEquals(0, blockedClockReads.get()); assertEquals(1, calls.get())
            release.countDown()
            assertEquals(MwmblDispatchRateGate.Decision.DISPATCHED, first.get(2, TimeUnit.SECONDS))
            assertEquals(1, calls.get())
        } finally {
            release.countDown(); executor.shutdownNow()
            assertTrue(executor.awaitTermination(2, TimeUnit.SECONDS))
        }
    }
}
