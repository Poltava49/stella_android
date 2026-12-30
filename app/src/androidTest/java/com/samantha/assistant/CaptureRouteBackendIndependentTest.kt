package com.samantha.assistant

import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.HandlerThread
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual Android backend with an instance context that rejects every service lookup. */
@RunWith(AndroidJUnit4::class)
class CaptureRouteBackendIndependentTest {
    private class NoServices(context: Context) : ContextWrapper(context) {
        var lookups = 0
        override fun getApplicationContext(): Context = this
        override fun getSystemService(name: String): Any? {
            lookups++
            throw AssertionError("Unexpected platform service lookup")
        }
    }
    private class Worker : AutoCloseable {
        val thread = HandlerThread("capture97-independent-platform-guard").apply { start() }
        val handler = Handler(thread.looper)
        fun <T> call(action: () -> T): T {
            val task = FutureTask<T> { action() }; check(handler.post(task))
            try { return task.get(2, TimeUnit.SECONDS) }
            catch (e: ExecutionException) { throw checkNotNull(e.cause) }
        }
        override fun close() { thread.quitSafely(); thread.join(2000); assertFalse(thread.isAlive) }
    }
    @Test(timeout = 10000) fun t01ThroughT15EachActualBackendMethodRejectsWrongThreadBeforeEffects() {
        Worker().use { w ->
            val context = NoServices(InstrumentationRegistry.getInstrumentation().targetContext)
            val backend = AndroidCaptureRouteBackend(context, w.handler)
            val output = CapturePort(10, 7, false, true, "", "synthetic")
            val calls = listOf<() -> Unit>(
                { backend.communicationOutputs() }, { backend.communicationOutput() },
                { backend.activeConfigurations() }, { backend.mode() }, { backend.setMode(0) },
                { backend.requestFocus { fail("No focus callback") } }, { backend.abandonFocus() },
                { backend.registerDevices { fail("No device callback") } }, { backend.unregisterDevices() },
                { backend.registerCommunication { fail("No communication callback") } },
                { backend.unregisterCommunication() }, { backend.selectOutput(output) },
                { backend.clearOutput() }, { backend.minimumBufferBytes() }, { backend.reserveRecorder() },
            )
            for ((index, call) in calls.withIndex()) {
                try { call(); fail("T${index + 1}: expected worker guard") }
                catch (_: IllegalStateException) { }
                assertEquals("T${index + 1}: no platform service lookup", 0, context.lookups)
            }
            // No wrong-thread call published focus/listener/recorder ownership.
            w.call { assertTrue(backend.abandonFocus()); backend.unregisterDevices(); backend.unregisterCommunication() }
            assertEquals(0, context.lookups)
        }
    }
    @Test(timeout = 10000) fun i03ActualFactoryAndReserveHaveNoAudioAcquisitionEffects() {
        Worker().use { w ->
            val context = NoServices(InstrumentationRegistry.getInstrumentation().targetContext)
            val factory = AndroidCaptureBackendFactory()
            val first = factory.create(context, w.handler)
            val second = factory.create(context, w.handler)
            assertNotSame(first, second)
            w.call {
                val a = first.reserveRecorder(); val b = second.reserveRecorder()
                assertNotSame(a, b)
                assertEquals(CaptureRelease.CONFIRMED, a.release())
                assertEquals(CaptureRelease.CONFIRMED, b.release())
                assertEquals(CaptureRelease.CONFIRMED, a.release())
            }
            assertEquals(0, context.lookups)
        }
    }
}
