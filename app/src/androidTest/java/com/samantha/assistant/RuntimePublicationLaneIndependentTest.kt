package com.samantha.assistant

import android.os.Handler
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.samantha.core.InferenceKind
import com.samantha.core.InferenceOwnership
import com.samantha.core.ProcessQuarantinePhase
import com.samantha.core.PublicationReceipt
import com.samantha.core.RuntimeAdmissionAuthority
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** RP01/02/03/04/06: actual Android lane, fresh authorities, no global/native resources. */
@RunWith(AndroidJUnit4::class)
class RuntimePublicationLaneIndependentTest {
    private val main = Handler(Looper.getMainLooper())

    private fun onMain(action: () -> Unit) {
        assertNotSame("Instrumentation must not block main", Looper.getMainLooper(), Looper.myLooper())
        val done = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()
        assertTrue(main.post {
            try {
                assertSame(Looper.getMainLooper(), Looper.myLooper())
                action()
            } catch (error: Throwable) {
                failure.set(error)
            } finally {
                done.countDown()
            }
        })
        assertTrue("Actual main action must complete", done.await(5, TimeUnit.SECONDS))
        failure.get()?.let { throw it }
    }

    private class Source {
        val authority = RuntimeAdmissionAuthority()
        private val gate = InferenceOwnership(authority)
        private val lease = checkNotNull(gate.acquire(InferenceKind.LLM))
        val receipt: PublicationReceipt = checkNotNull(gate.publication(lease))
        init {
            // Publication identity survives physical resource release, as required by P92/P05.
            check(gate.complete(lease, true))
        }
        fun close() { authority.closePublication(receipt) }
    }

    @Test fun reentrantDeliveryKeepsEveryRecordInFifoOrder() {
        val source = Source()
        val events = mutableListOf<String>()
        val finished = CountDownLatch(1)
        try {
            onMain {
                RuntimePublicationLane.deliver(source.authority, source.receipt, {
                    events.add("outer-enter")
                    RuntimePublicationLane.deliver(source.authority, source.receipt,
                        { events.add("first") }, { events.add("first-ack") })
                    RuntimePublicationLane.deliver(source.authority, source.receipt,
                        { events.add("second") }, { events.add("second-ack"); finished.countDown() })
                    assertEquals(listOf("outer-enter"), events)
                    events.add("outer-exit")
                }, { events.add("outer-ack") })
            }
            assertTrue("Both deferred records must be acknowledged", finished.await(5, TimeUnit.SECONDS))
            onMain {
                assertEquals(listOf("outer-enter", "outer-exit", "outer-ack", "first", "first-ack", "second", "second-ack"), events)
                assertEquals(ProcessQuarantinePhase.CLEAR, source.authority.snapshot.phase)
            }
        } finally { onMain { source.close() } }
    }

    @Test fun requestInsideCallbackStaysPendingUntilExitAndDiscardsQueuedPrivateDelivery() {
        val source = Source()
        val finished = CountDownLatch(1)
        var calls = 0
        var acknowledgements = 0
        var outerAcknowledged = false
        var outerAcknowledgedAtDeniedAck = false
        try {
            onMain {
                RuntimePublicationLane.deliver(source.authority, source.receipt, {
                    val request = source.authority.requestQuarantineUnknown()
                    RuntimePublicationLane.requested(source.authority)
                    assertEquals(ProcessQuarantinePhase.REQUESTED, source.authority.snapshot.phase)
                    assertFalse("Active actual callback prevents completed latch", source.authority.commitQuarantine(request))
                    RuntimePublicationLane.deliver(source.authority, source.receipt, { calls++ }, {
                        acknowledgements++
                        outerAcknowledgedAtDeniedAck = outerAcknowledged
                        finished.countDown()
                    })
                    assertEquals(0, calls)
                    assertEquals(0, acknowledgements)
                    assertEquals(ProcessQuarantinePhase.REQUESTED, source.authority.snapshot.phase)
                }, { outerAcknowledged = true })
            }
            assertTrue("Denied queued delivery still needs its sole ack", finished.await(5, TimeUnit.SECONDS))
            onMain {
                assertEquals(ProcessQuarantinePhase.COMMITTED, source.authority.snapshot.phase)
                assertTrue("Outer ack must precede queued denied ack", outerAcknowledgedAtDeniedAck)
                assertEquals(0, calls)
                assertEquals(1, acknowledgements)
                assertNull(source.authority.beginPublication(source.receipt))
            }
        } finally { onMain { source.close() } }
    }

    private class SyntheticFatal : Error("Synthetic listener fatal")

    private fun verifyThrowable(primary: Throwable) {
        val source = Source()
        val secondary = IllegalStateException("Synthetic ack failure")
        var acknowledgements = 0
        var nextCalls = 0
        try {
            onMain {
                var caught: Throwable? = null
                try {
                    RuntimePublicationLane.deliver(source.authority, source.receipt,
                        { throw primary }, { acknowledgements++; throw secondary })
                } catch (error: Throwable) { caught = error }
                assertSame("Original listener failure must propagate unchanged", primary, caught)
                assertEquals(1, acknowledgements)
                assertEquals(1, primary.suppressed.size)
                assertSame(secondary, primary.suppressed.single())
                val attempt = checkNotNull(source.authority.beginPublication(source.receipt))
                assertTrue("finally must release the authority attempt", source.authority.finishPublication(attempt))
                RuntimePublicationLane.deliver(source.authority, source.receipt, { nextCalls++ })
                assertEquals("finally must also clear actual lane depth", 1, nextCalls)
            }
        } finally { onMain { source.close() } }
    }

    @Test fun runtimeExceptionPreservesPrimaryAndClearsAttemptAndLaneDepth() {
        verifyThrowable(IllegalArgumentException("Synthetic listener failure"))
    }

    @Test fun fatalPreservesPrimaryAndClearsAttemptAndLaneDepth() {
        verifyThrowable(SyntheticFatal())
    }

    @Test fun revokedReceiptNeverCallsActionAndAcknowledgesExactlyOnce() {
        val source = Source()
        var calls = 0
        var acknowledgements = 0
        try {
            onMain {
                assertTrue(source.authority.revokePublication(source.receipt))
                RuntimePublicationLane.deliver(source.authority, source.receipt,
                    { calls++ }, { acknowledgements++ })
                assertEquals(0, calls)
                assertEquals(1, acknowledgements)
            }
            // A real subsequent main turn excludes a second deferred ack for the denied record.
            onMain {
                assertEquals(0, calls)
                assertEquals(1, acknowledgements)
            }
        } finally { onMain { source.close() } }
    }
}
