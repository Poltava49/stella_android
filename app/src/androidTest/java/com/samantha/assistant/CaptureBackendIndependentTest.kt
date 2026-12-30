package com.samantha.assistant

import android.os.Handler
import android.os.HandlerThread
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Same production facade, controlled driver only. Android native mapping remains source-only. */
@RunWith(AndroidJUnit4::class)
class CaptureBackendIndependentTest {
    private class Fatal : Error()
    private class Driver : RecorderDriver {
        val trace = mutableListOf<String>()
        var handle = false
        var active = true
        var constructError: Throwable? = null
        var partial = false
        val errors = mutableMapOf<String, Throwable>()
        private fun event(name: String) { trace.add(name); errors[name]?.let { throw it } }
        override fun construct(bufferBytes: Int) {
            event("build:$bufferBytes")
            if (partial) handle = true
            constructError?.let { throw it }
            handle = true
        }
        override fun hasHandle() = handle
        override fun initialized(): Boolean { event("initialized"); return true }
        override fun sessionId(): Int { event("session"); return 71 }
        override fun recording(): Boolean { event("recording"); return active }
        override fun start() { event("start") }
        override fun read(destination: ShortArray, offset: Int, count: Int): Int {
            event("read:$offset:$count"); return count
        }
        override fun routedInput(): CapturePort? { event("routed"); return null }
        override fun ownConfiguration(): CaptureConfiguration? { event("configuration"); return null }
        override fun stop() { event("stop") }
        override fun release() { event("release"); handle = false }
    }
    private class Worker : AutoCloseable {
        val thread = HandlerThread("capture97-independent-facade").apply { start() }
        val handler = Handler(thread.looper)
        fun <T> call(action: () -> T): T {
            val task = FutureTask<T> { action() }
            check(handler.post(task))
            try { return task.get(2, TimeUnit.SECONDS) }
            catch (e: ExecutionException) { throw checkNotNull(e.cause) }
        }
        override fun close() { thread.quitSafely(); thread.join(2000); assertFalse(thread.isAlive) }
    }
    private fun sameFailure(expected: Throwable, block: () -> Unit) {
        try { block(); fail("Expected original Throwable") } catch (actual: Throwable) { assertSame(expected, actual) }
    }
    private fun illegal(block: () -> Unit) {
        try { block(); fail("Expected IllegalStateException") } catch (_: IllegalStateException) { }
    }

    @Test(timeout = 10000) fun r01ReservationReleaseBeforeConstructIsConfirmedAndClosesFacade() {
        Worker().use { w ->
            val d = Driver(); val r = OwnedCaptureRecorder(w.handler, d)
            w.call { assertEquals(CaptureRelease.CONFIRMED, r.release()); assertEquals(CaptureRelease.CONFIRMED, r.release()) }
            w.call { illegal { r.construct(3200) } }
            assertTrue(d.trace.isEmpty())
        }
    }
    @Test(timeout = 10000) fun r02r03CreatedRecorderCheckStopReleaseTraceIsExactAndIdempotent() {
        for (active in listOf(false, true)) Worker().use { w ->
            val d = Driver().apply { this.active = active }; val r = OwnedCaptureRecorder(w.handler, d)
            w.call { r.construct(3200); assertEquals(CaptureRelease.CONFIRMED, r.release()); assertEquals(CaptureRelease.CONFIRMED, r.release()) }
            assertEquals(if (active) listOf("build:3200", "recording", "stop", "release")
                else listOf("build:3200", "recording", "release"), d.trace)
        }
    }
    @Test(timeout = 10000) fun r04r05r19r20ConstructErrorsWithAndWithoutPartialHandleStayUnknown() {
        for (error in listOf(RuntimeException("synthetic"), Fatal())) for (partial in listOf(false, true)) Worker().use { w ->
            val d = Driver().apply { constructError = error; this.partial = partial }
            val r = OwnedCaptureRecorder(w.handler, d)
            w.call { sameFailure(error) { r.construct(3200) } }
            w.call { assertEquals(CaptureRelease.UNKNOWN, r.release()); assertEquals(CaptureRelease.UNKNOWN, r.release()) }
            assertEquals(if (partial) listOf("build:3200", "recording", "stop", "release") else listOf("build:3200"), d.trace)
        }
    }
    @Test(timeout = 10000) fun r06r07r08ConstructReplayNeverAcquiresAgain() {
        for (mode in listOf("created", "closed", "failed")) Worker().use { w ->
            val d = Driver(); val r = OwnedCaptureRecorder(w.handler, d)
            w.call {
                when (mode) {
                    "created" -> r.construct(3200)
                    "closed" -> r.release()
                    else -> { val e = RuntimeException(); d.constructError = e; sameFailure(e) { r.construct(3200) } }
                }
                illegal { r.construct(3200) }
                r.release()
                illegal { r.construct(3200) }
            }
            assertEquals(if (mode == "closed") 0 else 1, d.trace.count { it.startsWith("build:") })
        }
    }
    @Test(timeout = 10000) fun r09r10r11r12DisconnectCheckAndStopErrorsStillReleaseConfirmed() {
        for (operation in listOf("recording", "stop")) for (error in listOf(IllegalStateException(), SecurityException())) Worker().use { w ->
            val d = Driver().apply { errors[operation] = error }; val r = OwnedCaptureRecorder(w.handler, d)
            w.call { r.construct(3200); assertEquals(CaptureRelease.CONFIRMED, r.release()) }
            assertEquals(1, d.trace.count { it == "release" })
        }
    }
    @Test(timeout = 10000) fun r13r14r15OtherRuntimeCleanupFailuresAreUnknownWithoutRethrow() {
        for (operation in listOf("recording", "stop", "release")) Worker().use { w ->
            val d = Driver().apply { errors[operation] = RuntimeException("synthetic") }
            val r = OwnedCaptureRecorder(w.handler, d)
            w.call { r.construct(3200); assertEquals(CaptureRelease.UNKNOWN, r.release()); assertEquals(CaptureRelease.UNKNOWN, r.release()) }
            assertEquals(1, d.trace.count { it == "release" })
        }
    }
    @Test(timeout = 10000) fun r16r17r18FatalCleanupFailuresRetainIdentityAndStickyUnknown() {
        for (operation in listOf("recording", "stop", "release")) Worker().use { w ->
            val f = Fatal(); val d = Driver().apply { errors[operation] = f }; val r = OwnedCaptureRecorder(w.handler, d)
            w.call { r.construct(3200); sameFailure(f) { r.release() }; assertEquals(CaptureRelease.UNKNOWN, r.release()) }
            assertEquals(1, d.trace.count { it == "release" })
        }
    }
    @Test(timeout = 10000) fun t16ThroughT24WrongThreadHasNoDriverEffects() {
        Worker().use { w ->
            val d = Driver(); val r = OwnedCaptureRecorder(w.handler, d)
            val calls = listOf<() -> Unit>({ r.construct(3200) }, { r.initialized() }, { r.sessionId() },
                { r.recording() }, { r.start() }, { r.read(ShortArray(4), 1, 2) },
                { r.routedInput() }, { r.ownConfiguration() }, { r.release() })
            for (call in calls) { illegal(call); assertTrue(d.trace.isEmpty()) }
            w.call { assertEquals(CaptureRelease.CONFIRMED, r.release()) }
        }
    }
    @Test(timeout = 10000) fun i06RecorderForwardingPreservesArgumentsAndNullValues() {
        Worker().use { w ->
            val d = Driver(); val r = OwnedCaptureRecorder(w.handler, d)
            w.call {
                r.construct(3201); assertTrue(r.initialized()); assertEquals(71, r.sessionId())
                assertTrue(r.recording()); r.start(); assertEquals(2, r.read(ShortArray(5), 1, 2))
                assertNull(r.routedInput()); assertNull(r.ownConfiguration()); r.release()
            }
            assertTrue(d.trace.contains("build:3201")); assertTrue(d.trace.contains("read:1:2"))
        }
    }
    @Test(timeout = 10000) fun i06GetterFailuresPreserveThrowableIdentityRatherThanReturningNullOrEmpty() {
        for (operation in listOf("initialized", "session", "recording", "routed", "configuration")) {
            for (error in listOf(RuntimeException("synthetic getter"), Fatal())) Worker().use { w ->
                val d = Driver(); val r = OwnedCaptureRecorder(w.handler, d)
                w.call {
                    r.construct(3200); d.errors[operation] = error
                    sameFailure(error) {
                        when (operation) {
                            "initialized" -> r.initialized()
                            "session" -> r.sessionId()
                            "recording" -> r.recording()
                            "routed" -> r.routedInput()
                            else -> r.ownConfiguration()
                        }
                    }
                    assertEquals(1, d.trace.count { it == operation })
                    d.errors.clear(); r.release()
                }
            }
        }
    }

}
