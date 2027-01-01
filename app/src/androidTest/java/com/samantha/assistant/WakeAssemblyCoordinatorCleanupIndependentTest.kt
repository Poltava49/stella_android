package com.samantha.assistant

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.*
import com.samantha.core.WakeServiceSessionPolicy as Policy
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual coordinator/shared gates. External platform/model/native ports are controlled.
 * EVERY method requires a fresh instrumentation process (default CI Orchestrator): quarantine is sticky.
 * No reset, hardware, real native model, private ledger hooks or forged owner/lease.
 */
@RunWith(AndroidJUnit4::class)
class WakeAssemblyCoordinatorCleanupIndependentTest {
    @Test(timeout = 20000)
    fun heldCreateModelAt5000QuarantinesBeforeLateHandleIsClosed() = createStall("model")

    @Test(timeout = 20000)
    fun heldCreateRecognizerAt5000QuarantinesBeforeLateHandlesAreClosed() = createStall("recognizer")

    private fun createStall(stage: String) = Fixture(createHeld = stage).use { f ->
        f.start(); await(f.native.createEntered)
        val retainedOwner = checkNotNull(AudioRuntime.ownership.snapshot.owner)
        assertEquals(AudioKind.VOICE_ACTIVATION, AudioRuntime.ownership.snapshot.kind)
        assertEquals(InferenceKind.VOICE_ACTIVATION, InferenceRuntime.ownership.snapshot.kind)
        f.now.set(4999); f.control { f.coordinator.tick() }
        assertFalse(RuntimeAdmission.isQuarantined())
        assertEquals(0, f.native.modelClosed.get())
        assertEquals(0, f.native.recognizerClosed.get())
        assertEquals(retainedOwner, AudioRuntime.ownership.snapshot.owner)
        f.now.set(5000); f.control { f.coordinator.tick() }
        f.assertCommittedQuarantine()
        assertEquals(retainedOwner, AudioRuntime.ownership.snapshot.owner)
        assertTrue(InferenceRuntime.ownership.snapshot.busy)
        assertFalse(AudioRuntime.ownership.canExecute(retainedOwner))
        assertEquals(0, f.native.modelClosed.get())
        assertEquals(0, f.native.recognizerClosed.get())
        assertEquals(0, f.native.accepted.get()); assertEquals(0, f.native.results.get())
        assertEquals(0, f.navigations.get())
        // Both external in-flight calls are released only after the quarantine assertions.
        f.now.set(5001)
        f.native.createRelease.countDown(); f.capture.readRelease.countDown()
        f.drainResourceLanes()
        assertEquals(1, f.native.modelClosed.get())
        assertEquals(if (stage == "recognizer") 1 else 0, f.native.recognizerClosed.get())
        assertEquals(if (stage == "recognizer") 1 else 0, f.native.recognizers.get())
        assertEquals(1, f.capture.released.get())
        assertTrue(checkNotNull(f.capture.bytes.get()).all { it == 0.toByte() })
        f.assertNoResurrection()
        // The native5000 and initial route5000 deadlines coincide; quarantine distinguishes native stall
        // from ordinary route Stop, but this is not an independent experiment on resource pressure.
    }

    @Test(timeout = 20000)
    fun normalStopHeldByteReadRetainsBothLeasesUntilSecondKnownAck() = Fixture().use { f ->
        f.listen()
        val owner = checkNotNull(AudioRuntime.ownership.snapshot.owner)
        f.stop(); await(f.native.modelCloseFinished); f.decoder { }; f.control { }
        assertEquals(Policy.Phase.STOPPING, f.phase())
        assertEquals(0, f.capture.released.get())
        assertEquals(owner, AudioRuntime.ownership.snapshot.owner)
        assertTrue(InferenceRuntime.ownership.snapshot.busy)
        assertFalse(RuntimeAdmission.isQuarantined())
        assertEquals(0, f.native.accepted.get()); assertEquals(0, f.native.results.get())
        assertEquals(0, f.navigations.get())
        f.capture.readRelease.countDown(); f.drainResourceLanes()
        assertTrue(checkNotNull(f.capture.bytes.get()).all { it == 0.toByte() })
        assertEquals(1, f.capture.released.get())
        assertEquals(1, f.native.modelClosed.get()); assertEquals(1, f.native.recognizerClosed.get())
        assertEquals(Policy.Phase.OFF, f.phase())
        assertFalse(AudioRuntime.isBusy()); assertFalse(InferenceRuntime.isBusy())
        assertFalse(RuntimeAdmission.isQuarantined())
        assertEquals(1, f.hostStopped.get()); assertEquals(0, f.navigations.get())
    }

    @Test(timeout = 20000)
    fun audioKnownAckCannotReleaseEitherLeaseWhileDecoderCloseIsHeld() = Fixture(holdClose = true).use { f ->
        f.listen(); val owner = checkNotNull(AudioRuntime.ownership.snapshot.owner)
        f.stop(); await(f.native.closeEntered)
        f.capture.readRelease.countDown(); f.audio { }; f.control { }
        assertEquals(1, f.capture.released.get())
        assertTrue(checkNotNull(f.capture.bytes.get()).all { it == 0.toByte() })
        assertEquals(0, f.native.recognizerClosed.get()); assertEquals(0, f.native.modelClosed.get())
        assertEquals(owner, AudioRuntime.ownership.snapshot.owner)
        assertTrue(InferenceRuntime.ownership.snapshot.busy)
        assertEquals(Policy.Phase.STOPPING, f.phase())
        assertFalse(RuntimeAdmission.isQuarantined()); assertEquals(0, f.hostStopped.get())
        f.native.closeRelease.countDown(); f.drainResourceLanes()
        assertEquals(Policy.Phase.OFF, f.phase())
        assertFalse(AudioRuntime.isBusy()); assertFalse(InferenceRuntime.isBusy())
        assertEquals(1, f.native.recognizerClosed.get()); assertEquals(1, f.native.modelClosed.get())
        assertEquals(1, f.hostStopped.get()); assertEquals(0, f.navigations.get())
    }

    @Test(timeout = 20000)
    fun cleanupAt5000CannotBeRepairedByLateTwoAcks() = Fixture(holdClose = true).use { f ->
        f.listen(); f.stop(); await(f.native.closeEntered)
        f.now.set(4999); f.control { f.coordinator.tick() }
        assertEquals(Policy.Phase.STOPPING, f.phase()); assertFalse(RuntimeAdmission.isQuarantined())
        assertEquals(0, f.capture.released.get()); assertEquals(0, f.native.modelClosed.get())
        f.now.set(5000); f.control { f.coordinator.tick() }
        f.assertCommittedQuarantine(); assertEquals(Policy.Phase.ERROR, f.phase())
        assertNotNull(AudioRuntime.ownership.snapshot.owner); assertTrue(InferenceRuntime.ownership.snapshot.busy)
        f.capture.readRelease.countDown(); f.native.closeRelease.countDown(); f.drainResourceLanes()
        assertEquals(1, f.capture.released.get()); assertEquals(1, f.native.modelClosed.get())
        assertEquals(1, f.native.recognizerClosed.get())
        f.now.set(5001); f.control { f.coordinator.tick() }
        f.assertNoResurrection(); assertNotEquals(Policy.Phase.OFF, f.phase())
        assertEquals(0, f.hostStopped.get())
    }

    @Test(timeout = 20000)
    fun rejectedOwnedControlDispatchAttemptsBothPhysicalCleanupLanesWithoutFakeAcks() = Fixture().use { f ->
        f.listen()
        val owner = checkNotNull(AudioRuntime.ownership.snapshot.owner)
        // Only this fixture owns this looper. Never quit global main/audio publication lanes.
        f.controlThread.quitSafely(); f.controlThread.join(3000)
        assertFalse(f.controlThread.isAlive)
        assertFalse(f.controlHandler.post { fail("Dead owned control cannot accept delivery") })
        f.stop()
        f.assertCommittedQuarantine()
        await(f.native.modelCloseFinished)
        assertEquals(0, f.capture.released.get())
        assertEquals(owner, AudioRuntime.ownership.snapshot.owner)
        assertTrue(InferenceRuntime.ownership.snapshot.busy)
        f.capture.readRelease.countDown(); f.audio { }; f.decoder { }
        assertEquals(1, f.capture.released.get()); assertEquals(1, f.native.modelClosed.get())
        assertEquals(1, f.native.recognizerClosed.get())
        assertTrue(checkNotNull(f.capture.bytes.get()).all { it == 0.toByte() })
        // Physical close is not an accepted control ACK or permission to clear shared ownership.
        assertEquals(owner, AudioRuntime.ownership.snapshot.owner)
        assertTrue(InferenceRuntime.ownership.snapshot.busy)
        f.assertNoResurrection(); assertNotEquals(Policy.Phase.OFF, f.phase())
        assertEquals(0, f.hostStopped.get())
    }

    private class Fixture(createHeld: String? = null, holdClose: Boolean = false) : AutoCloseable {
        val now = AtomicLong(0)
        val controlThread = HandlerThread("104-cleanup-owned-control").apply { start() }
        private val decoderThread = HandlerThread("104-cleanup-owned-decoder").apply { start() }
        val controlHandler = Handler(controlThread.looper)
        private val decoderHandler = Handler(decoderThread.looper)
        private val request = AtomicLong()
        val navigations = AtomicInteger()
        val hostStopped = AtomicInteger()
        val capture = Capture()
        val native = Native(createHeld, holdClose)
        private val selections = RouteSelectionAuthority()
        private val catalog = RouteEnumeration(listOf(RoutePort(1041, RouteRole.INPUT, RouteFamily.USB_HEADSET)),
            listOf(RoutePort(1042, RouteRole.OUTPUT, RouteFamily.USB_HEADSET)))
        val coordinator: WakeCoordinator
        init {
            assertEquals(ProcessQuarantinePhase.CLEAR, RuntimeAdmission.authority.snapshot.phase)
            assertFalse(AudioRuntime.isBusy()); assertFalse(InferenceRuntime.isBusy())
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val ports = WakeAssemblyPorts(now::get, object : WakePlatformPort {
                // Synthetic CLEAR mode indicator only: own-mode classifier has separate actual tests.
                override fun accessFacts() = WakeAccessFacts(now.get(), Policy.Foreground.RESUMED,
                    Policy.Lock.UNLOCKED, Policy.Screen.INTERACTIVE, Policy.Permissions.READY,
                    Policy.Notifications.READY, Policy.Interruption.CLEAR)
                override fun routes() = catalog
                override fun startService(requestId: Long) { assertTrue(requestId > 0); request.set(requestId) }
            }, object : WakeModelPort {
                override fun prepare(isCancelled: () -> Boolean): File {
                    assertFalse(isCancelled()); return File(context.cacheDir, "controlled-model-not-opened")
                }
            }, object : CaptureBackendFactory {
                override fun create(context: Context, worker: Handler): CaptureRouteBackend {
                    assertSame(AudioRuntime.handler, worker); return capture
                }
            }, native, object : WakeNavigationPort {
                override fun openVoiceInput(lookupId: Long) { navigations.incrementAndGet() }
            })
            coordinator = main { WakeCoordinator(context, WakeLanes(Handler(Looper.getMainLooper()),
                controlHandler, AudioRuntime.handler, decoderHandler), ports, selections) }
        }
        fun start() {
            main {
                coordinator.routes()
                val selected = (coordinator.select(1041, 1042) as RouteSelectionResult.Selected).selection
                assertEquals(WakeEnableResult.REQUESTED, coordinator.enableFromVisibleUi(selected, true))
            }
            control { }
            assertTrue(request.get() > 0)
            main { coordinator.serviceStarted(request.get(), object : WakeServiceHost {
                override fun promote(stopId: Long) { assertTrue(stopId > 0) }
                override fun stopForegroundAndSelf() { hostStopped.incrementAndGet() }
            }) }
            control { }; main { }; control { }
            await(capture.readEntered)
        }
        fun listen() {
            start(); await(native.recognizerCreated)
            decoder { }; control { }; main { }
            assertEquals(Policy.Phase.LISTENING, phase())
            assertEquals(0, native.accepted.get()); assertEquals(0, native.results.get())
        }
        fun phase() = main { coordinator.snapshot().phase }
        fun stop() = main { coordinator.stopFromUi(checkNotNull(coordinator.snapshot().generation)) }
        fun control(action: () -> Unit) = lane(controlHandler, action)
        fun decoder(action: () -> Unit) = lane(decoderHandler, action)
        fun audio(action: () -> Unit) = lane(AudioRuntime.handler, action)
        fun drainResourceLanes() {
            audio { }; decoder { }
            if (controlThread.isAlive) { control { }; main { }; control { }; main { } }
            else main { }
        }
        fun assertCommittedQuarantine() {
            assertTrue(RuntimeAdmission.isQuarantined())
            main { }
            assertEquals(ProcessQuarantinePhase.COMMITTED, RuntimeAdmission.authority.snapshot.phase)
        }
        fun assertNoResurrection() {
            assertCommittedQuarantine()
            assertEquals(0, native.accepted.get()); assertEquals(0, native.results.get())
            assertEquals(0, navigations.get())
            assertNull(InferenceRuntime.ownership.acquire(InferenceKind.DICTATION))
            assertTrue(AudioRuntime.nextOwner() is OwnerAllocation.Denied)
        }
        override fun close() {
            // Every held port is released even when an assertion/checkpoint fails. No authority reset.
            native.createRelease.countDown(); native.closeRelease.countDown(); capture.readRelease.countDown()
            try {
                main { coordinator.snapshot().generation?.let(coordinator::stopFromUi) }
                drainResourceLanes()
                // A just-finished control command may have queued another physical cleanup attempt.
                audio { }; decoder { }
                if (controlThread.isAlive) { control { }; main { } }
            } finally {
                controlThread.quitSafely(); decoderThread.quitSafely()
                controlThread.join(3000); decoderThread.join(3000)
                assertFalse(controlThread.isAlive); assertFalse(decoderThread.isAlive)
            }
        }
    }

    private class Native(private val held: String?, holdClose: Boolean) : WakeNativeDriver {
        private val model = object : WakeNativeDriver.ModelHandle {}
        private val recognizer = object : WakeNativeDriver.RecognizerHandle {}
        val createEntered = CountDownLatch(1)
        val createRelease = CountDownLatch(if (held == null) 0 else 1)
        val recognizerCreated = CountDownLatch(1)
        val closeEntered = CountDownLatch(1)
        val closeRelease = CountDownLatch(if (holdClose) 1 else 0)
        val modelCloseFinished = CountDownLatch(1)
        val recognizers = AtomicInteger()
        val modelClosed = AtomicInteger()
        val recognizerClosed = AtomicInteger()
        val accepted = AtomicInteger()
        val results = AtomicInteger()
        override fun createModel(modelDirectory: File): WakeNativeDriver.ModelHandle {
            if (held == "model") { createEntered.countDown(); await(createRelease) }
            return model
        }
        override fun createRecognizer(model: WakeNativeDriver.ModelHandle, sampleRate: Float): WakeNativeDriver.RecognizerHandle {
            assertSame(this.model, model); assertEquals(16000f, sampleRate, 0f)
            recognizers.incrementAndGet()
            if (held == "recognizer") { createEntered.countDown(); await(createRelease) }
            recognizerCreated.countDown(); return recognizer
        }
        override fun accept(recognizer: WakeNativeDriver.RecognizerHandle, pcm: ByteArray, byteCount: Int): Boolean {
            assertSame(this.recognizer, recognizer); accepted.incrementAndGet(); return true
        }
        override fun result(recognizer: WakeNativeDriver.RecognizerHandle): String {
            assertSame(this.recognizer, recognizer); results.incrementAndGet(); return "{\"text\":\"саманта\"}"
        }
        override fun closeRecognizer(recognizer: WakeNativeDriver.RecognizerHandle) {
            assertSame(this.recognizer, recognizer); closeEntered.countDown(); await(closeRelease)
            assertEquals(1, recognizerClosed.incrementAndGet())
        }
        override fun closeModel(model: WakeNativeDriver.ModelHandle) {
            assertSame(this.model, model); assertEquals(1, modelClosed.incrementAndGet()); modelCloseFinished.countDown()
        }
    }

    private class Capture : CaptureRouteBackend {
        private val input = CapturePort(1041, AudioDeviceInfo.TYPE_USB_HEADSET, true, false, "controlled104", "input")
        private val output = CapturePort(1042, AudioDeviceInfo.TYPE_USB_HEADSET, false, true, "controlled104", "output")
        val readEntered = CountDownLatch(1)
        val readRelease = CountDownLatch(1)
        val released = AtomicInteger()
        val bytes = AtomicReference<ByteArray>()
        private val config = CaptureConfiguration(10400, input, false)
        private var currentMode = AudioManager.MODE_NORMAL
        private val recorder = object : CaptureRecorder, Pcm16ByteReader {
            override fun construct(bufferBytes: Int) { assertEquals(3200, bufferBytes) }
            override fun initialized() = true
            override fun sessionId() = 10400
            override fun recording() = true
            override fun start() = Unit
            override fun read(destination: ShortArray, offset: Int, count: Int): Int = error("No Short fallback")
            override fun readPcm16(destination: ByteArray, offset: Int, count: Int): Int {
                assertEquals(0, offset); assertEquals(3200, count)
                assertTrue(bytes.compareAndSet(null, destination))
                destination.fill(37); readEntered.countDown(); await(readRelease)
                return 3200
            }
            override fun routedInput() = input
            override fun ownConfiguration() = config
            override fun release(): CaptureRelease { assertEquals(1, released.incrementAndGet()); return CaptureRelease.CONFIRMED }
        }
        override fun communicationOutputs() = listOf(output)
        override fun communicationOutput() = output
        override fun activeConfigurations() = listOf(config)
        override fun mode() = currentMode
        override fun setMode(mode: Int) { currentMode = mode }
        override fun requestFocus(onChange: (Int) -> Unit) = true
        override fun abandonFocus() = true
        override fun registerDevices(onRemoved: (List<Int>) -> Unit) = Unit
        override fun unregisterDevices() = Unit
        override fun registerCommunication(onChanged: (CapturePort?) -> Unit) = Unit
        override fun unregisterCommunication() = Unit
        override fun selectOutput(output: CapturePort) = this.output === output
        override fun clearOutput() = Unit
        override fun minimumBufferBytes() = 3200
        override fun reserveRecorder(): CaptureRecorder = recorder
    }

    companion object {
        private fun await(latch: CountDownLatch) { assertTrue("Controlled external boundary timed out", latch.await(5, TimeUnit.SECONDS)) }
        private fun lane(handler: Handler, action: () -> Unit) {
            val task = FutureTask { action() }; assertTrue("Owned lane accepts work", handler.post(task)); task.get(5, TimeUnit.SECONDS)
        }
        private fun <T> main(action: () -> T): T {
            val result = AtomicReference<Result<T>>()
            InstrumentationRegistry.getInstrumentation().runOnMainSync { result.set(runCatching(action)) }
            return result.get().getOrThrow()
        }
    }
}
