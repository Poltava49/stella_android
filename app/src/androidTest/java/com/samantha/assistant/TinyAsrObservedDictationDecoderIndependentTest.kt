package com.samantha.assistant

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.samantha.core.CapturedPcm
import java.io.File
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual three-argument decoder, public operation port, fake external native calls only.
 * These tests observe action execution; they issue no coordinator/owner/cleanup authority.
 */
@RunWith(AndroidJUnit4::class)
class TinyAsrObservedDictationDecoderIndependentTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val all = listOf(DictationNativeCall.LOAD, DictationNativeCall.NEW_SESSION,
        DictationNativeCall.PUSH, DictationNativeCall.FINISH,
        DictationNativeCall.CLOSE_SESSION, DictationNativeCall.CLOSE_MODELS)

    private class Calls : TinyAsrCalls {
        val trace = mutableListOf<DictationNativeCall>()
        val events = mutableListOf<ByteArray>()
        val failures = mutableMapOf<DictationNativeCall, Throwable>()
        val models = object : TinyAsrCalls.Models {}
        val session = object : TinyAsrCalls.Session {}
        val worker = Thread.currentThread()
        fun enter(call: DictationNativeCall) {
            assertSame(worker, Thread.currentThread())
            assertTrue("Earlier event bytes wiped before next FFI", events.all { a -> a.all { it == 0.toByte() } })
            trace += call
            failures[call]?.let { throw it }
        }
        override fun load(asr: File, vad: File): TinyAsrCalls.Models {
            enter(DictationNativeCall.LOAD)
            assertEquals(File("/verified-pair/asr.tzf"), asr)
            assertEquals(File("/verified-pair/vad.onnx"), vad)
            return models
        }
        override fun newSession(models: TinyAsrCalls.Models): TinyAsrCalls.Session {
            assertSame(this.models, models); enter(DictationNativeCall.NEW_SESSION); return session
        }
        override fun push(session: TinyAsrCalls.Session, pcm: ByteArray, offset: Int, byteCount: Int): ByteArray {
            assertSame(this.session, session); enter(DictationNativeCall.PUSH)
            assertEquals(0, offset); assertEquals(2, byteCount)
            assertEquals(0x5a.toByte(), pcm[0]); assertEquals(0x5a.toByte(), pcm[1])
            return "[]".toByteArray().also { events += it }
        }
        override fun finish(session: TinyAsrCalls.Session): ByteArray {
            assertSame(this.session, session); enter(DictationNativeCall.FINISH)
            return "[]".toByteArray().also { events += it }
        }
        override fun closeSession(session: TinyAsrCalls.Session) {
            assertSame(this.session, session); enter(DictationNativeCall.CLOSE_SESSION)
        }
        override fun closeModels(models: TinyAsrCalls.Models) {
            assertSame(this.models, models); enter(DictationNativeCall.CLOSE_MODELS)
        }
    }

    private class Port(private val calls: Calls) : DictationNativeOperationPort {
        val before = mutableListOf<DictationNativeCall>()
        val after = mutableListOf<DictationNativeCall>()
        val failuresBefore = mutableMapOf<DictationNativeCall, Throwable>()
        val failuresAfter = mutableMapOf<DictationNativeCall, Throwable>()
        var afterAction: (DictationNativeCall) -> Unit = {}
        override fun <T : Any> run(call: DictationNativeCall, action: () -> T): T {
            assertSame(calls.worker, Thread.currentThread())
            before += call
            failuresBefore[call]?.let { throw it }
            val prior = calls.trace.size
            val value = action()
            assertEquals("Port delegates actual action exactly once", prior + 1, calls.trace.size)
            assertEquals(call, calls.trace.last())
            after += call
            afterAction(call)
            failuresAfter[call]?.let { throw it }
            return value
        }
        override fun snapshot(): DictationNativeSnapshot =
            throw AssertionError("Decoder must not trust an injected cleanup snapshot")
    }

    private inner class Fixture {
        val calls = Calls()
        val port = Port(calls)
        val pcm = ByteArray(9) { 0x5a }
        var cancelled = false
        val decoder = TinyAsrDictationDecoder(calls, { _, _ ->
            TinyAsrModelFiles(File("/verified-pair/asr.tzf"), File("/verified-pair/vad.onnx"))
        }, port)
        fun decode(): String = decoder.recognize(context, CapturedPcm(pcm, 2)) { cancelled }
        fun wiped() {
            assertTrue("Entire original PCM including unused tail", pcm.all { it == 0.toByte() })
            assertTrue("All returned push/finish event bytes", calls.events.all { a -> a.all { it == 0.toByte() } })
        }
    }
    private class QuietFailure(label: String) : RuntimeException(label, null, false, false)
    private class QuietError(label: String) : Error(label, null, false, false)
    private fun failure(action: () -> Unit): Throwable {
        try { action() } catch (original: Throwable) { return original }
        throw AssertionError("Expected no draft after failure or cancellation")
    }

    @Test fun allSixActionsHaveExactObservedOrderAndCount() {
        val f = Fixture()
        assertEquals("", f.decode())
        assertEquals(all, f.calls.trace); assertEquals(all, f.port.before); assertEquals(all, f.port.after)
        all.forEach { call -> assertEquals(1, f.calls.trace.count { it == call }) }
        assertEquals(2, f.calls.events.size); f.wiped()
    }

    @Test fun afterLoadAndNewSessionObserverThrowRetainsActualReturnedHandlesForCleanup() {
        for (stage in listOf(DictationNativeCall.LOAD, DictationNativeCall.NEW_SESSION)) {
            val f = Fixture(); val original = QuietFailure("after-$stage")
            f.port.failuresAfter[stage] = original
            assertSame(original, failure { f.decode() })
            val expected = if (stage == DictationNativeCall.LOAD)
                listOf(DictationNativeCall.LOAD, DictationNativeCall.CLOSE_MODELS)
                else listOf(DictationNativeCall.LOAD, DictationNativeCall.NEW_SESSION,
                    DictationNativeCall.CLOSE_SESSION, DictationNativeCall.CLOSE_MODELS)
            assertEquals(expected, f.calls.trace); assertEquals(expected, f.port.before); assertEquals(expected, f.port.after)
            assertEquals(1, f.calls.trace.count { it == DictationNativeCall.CLOSE_MODELS })
            assertEquals(if (stage == DictationNativeCall.LOAD) 0 else 1,
                f.calls.trace.count { it == DictationNativeCall.CLOSE_SESSION })
            f.wiped()
        }
    }

    @Test fun returnedEventBytesAreWipedWhenAfterPushOrFinishObserverThrows() {
        for (stage in listOf(DictationNativeCall.PUSH, DictationNativeCall.FINISH)) {
            val f = Fixture(); val original = QuietFailure("after-$stage")
            f.port.failuresAfter[stage] = original
            assertSame(original, failure { f.decode() })
            val expected = if (stage == DictationNativeCall.PUSH) all.filter { it != DictationNativeCall.FINISH } else all
            assertEquals(expected, f.calls.trace); assertEquals(expected, f.port.before); assertEquals(expected, f.port.after)
            assertEquals(if (stage == DictationNativeCall.PUSH) 1 else 2, f.calls.events.size)
            f.wiped()
        }
    }

    @Test fun afterCloseObserverFailureDeniesDraftAndStillAttemptsEveryOwnCloseOnce() {
        for (stage in listOf(DictationNativeCall.CLOSE_SESSION, DictationNativeCall.CLOSE_MODELS)) {
            val f = Fixture(); val original = QuietFailure("after-$stage")
            f.port.failuresAfter[stage] = original
            assertSame(original, failure { f.decode() })
            assertEquals(all, f.calls.trace); assertEquals(all, f.port.before); assertEquals(all, f.port.after)
            assertEquals(1, f.calls.trace.count { it == DictationNativeCall.CLOSE_SESSION })
            assertEquals(1, f.calls.trace.count { it == DictationNativeCall.CLOSE_MODELS })
            f.wiped()
        }
    }

    @Test fun observedOperationFinishAndCloseLedgerKeepsExactOriginalErrorPriority() {
        for (operation in listOf(DictationNativeCall.PUSH, DictationNativeCall.FINISH)) {
            for (errorSlot in listOf<DictationNativeCall?>(null, operation,
                DictationNativeCall.CLOSE_SESSION, DictationNativeCall.CLOSE_MODELS)) {
                val f = Fixture()
                val o = if (errorSlot == operation) QuietError("operation") else QuietFailure("operation")
                val r = if (errorSlot == DictationNativeCall.CLOSE_SESSION) QuietError("session") else QuietFailure("session")
                val m = if (errorSlot == DictationNativeCall.CLOSE_MODELS) QuietError("models") else QuietFailure("models")
                f.port.failuresAfter[operation] = o
                f.port.failuresAfter[DictationNativeCall.CLOSE_SESSION] = r
                f.port.failuresAfter[DictationNativeCall.CLOSE_MODELS] = m
                val expected: Throwable = when (errorSlot) {
                    DictationNativeCall.CLOSE_SESSION -> r
                    DictationNativeCall.CLOSE_MODELS -> m
                    else -> o
                }
                assertSame(expected, failure { f.decode() })
                assertTrue("Suppression-disabled originals stay original", expected.suppressed.isEmpty())
                val trace = if (operation == DictationNativeCall.PUSH) all.filter { it != DictationNativeCall.FINISH } else all
                assertEquals(trace, f.calls.trace); assertEquals(trace, f.port.before); assertEquals(trace, f.port.after)
                f.wiped()
            }
        }
    }

    @Test fun cancellationAfterEveryObservedActionDeniesDraftWithoutSkippingOwnCleanup() {
        for (stage in all) {
            val f = Fixture(); f.port.afterAction = { if (it == stage) f.cancelled = true }
            assertTrue(failure { f.decode() } is CancellationException)
            val expected = when (stage) {
                DictationNativeCall.LOAD -> listOf(DictationNativeCall.LOAD, DictationNativeCall.CLOSE_MODELS)
                DictationNativeCall.NEW_SESSION -> listOf(DictationNativeCall.LOAD, DictationNativeCall.NEW_SESSION,
                    DictationNativeCall.CLOSE_SESSION, DictationNativeCall.CLOSE_MODELS)
                DictationNativeCall.PUSH -> all.filter { it != DictationNativeCall.FINISH }
                else -> all
            }
            assertEquals(expected, f.calls.trace); assertEquals(expected, f.port.before); assertEquals(expected, f.port.after)
            f.wiped()
        }
    }

    @Test fun portRejectionBeforeAcquisitionNeverInventsReturnedHandles() {
        for (stage in listOf(DictationNativeCall.LOAD, DictationNativeCall.NEW_SESSION)) {
            val f = Fixture(); val original = QuietFailure("before-$stage")
            f.port.failuresBefore[stage] = original
            assertSame(original, failure { f.decode() })
            if (stage == DictationNativeCall.LOAD) {
                assertTrue(f.calls.trace.isEmpty()); assertEquals(listOf(stage), f.port.before); assertTrue(f.port.after.isEmpty())
            } else {
                assertEquals(listOf(DictationNativeCall.LOAD, DictationNativeCall.CLOSE_MODELS), f.calls.trace)
                assertEquals(listOf(DictationNativeCall.LOAD, stage, DictationNativeCall.CLOSE_MODELS), f.port.before)
                assertEquals(listOf(DictationNativeCall.LOAD, DictationNativeCall.CLOSE_MODELS), f.port.after)
            }
            f.wiped()
        }
    }

    @Test fun actionFailureRemainsOriginalAndCannotCreateAfterActionObservation() {
        for (stage in all) {
            val f = Fixture(); val original = QuietFailure("action-$stage")
            f.calls.failures[stage] = original
            assertSame(original, failure { f.decode() })
            val expected = when (stage) {
                DictationNativeCall.LOAD -> listOf(stage)
                DictationNativeCall.NEW_SESSION -> listOf(DictationNativeCall.LOAD, stage, DictationNativeCall.CLOSE_MODELS)
                DictationNativeCall.PUSH -> all.filter { it != DictationNativeCall.FINISH }
                else -> all
            }
            assertEquals(expected, f.calls.trace); assertEquals(expected, f.port.before)
            assertEquals(expected.filter { it != stage }, f.port.after)
            assertEquals(1, f.calls.trace.count { it == stage })
            f.wiped()
        }
    }
}
