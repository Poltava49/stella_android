package com.samantha.assistant

import android.content.Context
import android.content.ContextWrapper
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.AudioKind
import com.samantha.core.AudioOwnership
import com.samantha.core.UseCompletion
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual backend callback bodies and its executor, without AudioManager/OS event delivery. */
@RunWith(AndroidJUnit4::class)
class CaptureCallbackBoundaryIndependentTest {
    private class Fatal : Error()
    private fun await(latch: CountDownLatch) { assertTrue("Bounded barrier", latch.await(2, TimeUnit.SECONDS)) }
    private class NoServices(context: Context) : ContextWrapper(context) {
        var lookups = 0
        override fun getApplicationContext(): Context = this
        override fun getSystemService(name: String): Any? { lookups++; throw AssertionError("No OS service permitted") }
    }
    private class Worker : AutoCloseable {
        val thread = HandlerThread("capture97-independent-callback-boundary").apply { start() }
        val handler = Handler(thread.looper)
        fun <T> call(action: () -> T): T {
            val task = FutureTask<T> { action() }; check(handler.post(task))
            try { return task.get(2, TimeUnit.SECONDS) } catch (error: ExecutionException) { throw checkNotNull(error.cause) }
        }
        override fun close() { thread.quitSafely(); thread.join(2000); assertFalse(thread.isAlive) }
    }
    private class Platform(context: Context) : CaptureCallbackPlatform {
        private val production = AndroidCaptureCallbackPlatform(context)
        var focusListener: AudioManager.OnAudioFocusChangeListener? = null
        var focusHandler: Handler? = null
        var request: AudioFocusRequest? = null
        var deviceCallback: AudioDeviceCallback? = null
        var deviceHandler: Handler? = null
        var communication: AudioManager.OnCommunicationDeviceChangedListener? = null
        var executor: Executor? = null
        var requestResult = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        var abandonResult = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        val events = Collections.synchronizedList(mutableListOf<String>())
        val failures = mutableMapOf<String, Throwable>()
        private fun event(name: String) { events.add(name); failures[name]?.let { throw it } }
        override fun createFocusRequest(listener: AudioManager.OnAudioFocusChangeListener, worker: Handler): AudioFocusRequest {
            focusListener = listener; focusHandler = worker
            return production.createFocusRequest(listener, worker).also { request = it; event("focus.create") }
        }
        override fun requestFocus(request: AudioFocusRequest): Int {
            assertSame(this.request, request); event("focus.request"); return requestResult
        }
        override fun abandonFocus(request: AudioFocusRequest): Int {
            assertSame(this.request, request); event("focus.abandon"); return abandonResult
        }
        override fun registerDevices(callback: AudioDeviceCallback, worker: Handler) {
            deviceCallback = callback; deviceHandler = worker; event("devices.register")
        }
        override fun unregisterDevices(callback: AudioDeviceCallback) {
            assertSame(deviceCallback, callback); event("devices.unregister")
        }
        override fun registerCommunication(executor: Executor, listener: AudioManager.OnCommunicationDeviceChangedListener) {
            this.executor = executor; communication = listener; event("communication.register")
        }
        override fun unregisterCommunication(listener: AudioManager.OnCommunicationDeviceChangedListener) {
            assertSame(communication, listener); event("communication.unregister")
        }
    }
    private inner class Fixture(val worker: Worker) : AutoCloseable {
        val context = NoServices(InstrumentationRegistry.getInstrumentation().targetContext)
        val platform = Platform(context)
        val backend = AndroidCaptureRouteBackend(context, worker.handler, platform)
        val delivered = Collections.synchronizedList(mutableListOf<String>())
        var deliveryAction: ((String) -> Unit)? = null
        private fun delivered(name: String) {
            assertSame(worker.handler.looper, Looper.myLooper()); assertSame(worker.thread, Thread.currentThread())
            delivered.add(name); deliveryAction?.invoke(name)
        }
        fun register() = worker.call {
            assertTrue(backend.requestFocus { value -> assertEquals(-1, value); delivered("F") })
            backend.registerDevices { removed -> assertTrue(removed.isEmpty()); delivered("D") }
            backend.registerCommunication { port -> assertNull(port); delivered("C") }
            assertSame(worker.handler, platform.focusHandler); assertSame(worker.handler, platform.deviceHandler)
        }
        fun enqueue(name: String) {
            when (name) {
                "F" -> assertTrue(checkNotNull(platform.focusHandler).post { checkNotNull(platform.focusListener).onAudioFocusChange(-1) })
                "D" -> assertTrue(checkNotNull(platform.deviceHandler).post { checkNotNull(platform.deviceCallback).onAudioDevicesRemoved(emptyArray<AudioDeviceInfo>()) })
                "C" -> checkNotNull(platform.executor).execute { checkNotNull(platform.communication).onCommunicationDeviceChanged(null) }
                else -> error("Unknown synthetic callback")
            }
        }
        override fun close() {
            worker.call { backend.unregisterDevices(); backend.unregisterCommunication(); assertTrue(backend.abandonFocus()) }
            assertEquals(0, context.lookups)
        }
    }

    @Test(timeout = 10000) fun i04FifoFDC() { assertFifo(listOf("F", "D", "C")) }
    @Test(timeout = 10000) fun i04FifoFCD() { assertFifo(listOf("F", "C", "D")) }
    @Test(timeout = 10000) fun i04FifoDFC() { assertFifo(listOf("D", "F", "C")) }
    @Test(timeout = 10000) fun i04FifoDCF() { assertFifo(listOf("D", "C", "F")) }
    @Test(timeout = 10000) fun i04FifoCFD() { assertFifo(listOf("C", "F", "D")) }
    @Test(timeout = 10000) fun i04FifoCDF() { assertFifo(listOf("C", "D", "F")) }
    private fun assertFifo(order: List<String>) {
        Worker().use { w -> Fixture(w).use { f ->
            f.register(); val entered = CountDownLatch(1); val release = CountDownLatch(1)
            assertTrue(w.handler.post { entered.countDown(); await(release) })
            val sentinel = FutureTask<Unit> { f.delivered.add("sentinel") }
            try {
                await(entered); order.forEach(f::enqueue); assertTrue(w.handler.post(sentinel))
                assertTrue(f.delivered.isEmpty())
            } finally { release.countDown() }
            sentinel.get(2, TimeUnit.SECONDS)
            assertEquals(order + "sentinel", f.delivered)
            for (name in listOf("F", "D", "C")) assertEquals(1, f.delivered.count { it == name })
        } }
    }

    @Test(timeout = 10000) fun i04FocusCallbackDoesNotBlockIndependentOwnershipGate() { assertOutsideGate("F") }
    @Test(timeout = 10000) fun i04DeviceCallbackDoesNotBlockIndependentOwnershipGate() { assertOutsideGate("D") }
    @Test(timeout = 10000) fun i04CommunicationCallbackDoesNotBlockIndependentOwnershipGate() { assertOutsideGate("C") }
    private fun assertOutsideGate(name: String) {
        Worker().use { w -> Fixture(w).use { f ->
            f.register(); val gate = AudioOwnership(); assertTrue(gate.acquire(71, AudioKind.DIAGNOSTIC))
            val entered = CountDownLatch(1); val release = CountDownLatch(1)
            f.deliveryAction = { actual -> assertEquals(name, actual); entered.countDown(); await(release) }
            f.enqueue(name)
            var probe: Thread? = null
            try {
                await(entered)
                val result = FutureTask<Boolean> {
                    assertTrue(gate.canExecute(71)); val attempt = checkNotNull(gate.beginUse(71))
                    assertEquals(UseCompletion.CURRENT, gate.finishUse(attempt)); true
                }
                probe = Thread(result, "capture97-independent-gate-probe").apply { start() }
                assertTrue(result.get(2, TimeUnit.SECONDS)); assertEquals(1L, release.count)
            } finally { release.countDown(); probe?.join(2000); assertFalse(probe?.isAlive == true) }
            w.call { Unit }; assertEquals(listOf(name), f.delivered)
        } }
    }

    @Test(timeout = 10000) fun b01CallbacksRejectWrongWorkerBeforeCallingUser() {
        Worker().use { w -> Fixture(w).use { f ->
            f.register()
            val calls = listOf<() -> Unit>(
                { checkNotNull(f.platform.focusListener).onAudioFocusChange(-1) },
                { checkNotNull(f.platform.deviceCallback).onAudioDevicesRemoved(emptyArray<AudioDeviceInfo>()) },
                { checkNotNull(f.platform.communication).onCommunicationDeviceChanged(null) },
            )
            for (call in calls) {
                try { call(); fail("Expected worker guard") } catch (_: IllegalStateException) { }
                assertTrue(f.delivered.isEmpty())
            }
        } }
    }
    @Test(timeout = 10000) fun b01TwoInstancesKeepCallbacksAndCleanupAddressedByIdentity() {
        Worker().use { w -> Fixture(w).use { first -> Fixture(w).use { next ->
            first.register(); next.register()
            assertNotSame(first.platform.focusListener, next.platform.focusListener)
            assertNotSame(first.platform.request, next.platform.request)
            assertNotSame(first.platform.deviceCallback, next.platform.deviceCallback)
            assertNotSame(first.platform.communication, next.platform.communication)
            val before = next.platform.events.toList()
            first.close(); first.close()
            for (step in listOf("focus.abandon", "devices.unregister", "communication.unregister"))
                assertEquals(step, 1, first.platform.events.count { it == step })
            assertEquals(before, next.platform.events)
            next.enqueue("C"); w.call { Unit }; assertEquals(listOf("C"), next.delivered)
            assertTrue(first.delivered.isEmpty())
        } } }
    }
    @Test(timeout = 10000) fun b02PartialRegistrationRuntimeAndFatalPreserveOriginalIdentityAndLedger() {
        for (position in listOf("focus.request", "devices.register", "communication.register")) {
            for (fatal in listOf(false, true)) Worker().use { w -> Fixture(w).use { f ->
                val original: Throwable = if (fatal) Fatal() else RuntimeException("synthetic registration")
                f.platform.failures[position] = original
                var thrown: Throwable? = null
                w.call {
                    try {
                        when (position) {
                            "focus.request" -> f.backend.requestFocus { fail("No delivered event") }
                            "devices.register" -> f.backend.registerDevices { fail("No delivered event") }
                            else -> f.backend.registerCommunication { fail("No delivered event") }
                        }
                    } catch (error: Throwable) { thrown = error }
                }
                assertSame(original, thrown); f.platform.failures.clear(); f.close()
                val cleanup = when (position) {
                    "focus.request" -> "focus.abandon"; "devices.register" -> "devices.unregister"; else -> "communication.unregister"
                }
                assertEquals(1, f.platform.events.count { it == cleanup }); assertTrue(f.delivered.isEmpty())
            } }
        }
    }
    @Test(timeout = 10000) fun b02FocusRequestAndAbandonKeepGrantedDeniedBooleanResults() {
        for (granted in listOf(true, false)) Worker().use { w -> Fixture(w).use { f ->
            val value = if (granted) AudioManager.AUDIOFOCUS_REQUEST_GRANTED else AudioManager.AUDIOFOCUS_REQUEST_FAILED
            f.platform.requestResult = value; f.platform.abandonResult = value
            w.call { assertEquals(granted, f.backend.requestFocus { fail("No delivered event") }); assertEquals(granted, f.backend.abandonFocus()) }
        } }
    }
}
