package com.samantha.assistant

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.HandlerThread
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.*
import com.samantha.core.WakeServiceSessionPolicy.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual classifier/adapter/core authority; controlled platform reports, no hardware/native proof. */
@RunWith(AndroidJUnit4::class)
class WakeAssemblyOwnModeIndependentTest {
    @Test(timeout = 15000)
    fun retainedActualSetModeAttemptAllowsOnlyBoundedStarting(): Unit = Fixture(holdMode = true).use { f ->
        f.start(); await(f.backend.modeEntered)
        val first = f.own()
        assertEquals(WakeOwnModeStage.MODE_SETTING, first.stage)
        assertFalse(first.modeSetConfirmed); assertFalse(first.focusGranted)
        assertNotNull(first.inFlight); assertSame(first.inFlight, f.own().inFlight)
        val unexpected = AudioRuntime.ownership.beginUse(f.owner)
        try { assertNull("Actual setMode still owns its operation slot", unexpected) }
        finally { if (unexpected != null) AudioRuntime.ownership.finishUse(unexpected) }
        assertEquals(WakeModeClassification.OWN_STARTING, f.classify())
        assertEquals(WakeModeClassification.UNKNOWN, f.classify(f.current().copy(observation = first.copy(inFlight = null))))
        assertEquals(0, f.backend.recorder.readCalls.get()); assertEquals(0, f.queue.offers.get())
        f.backend.modeRelease.countDown(); await(f.backend.readEntered)
        assertTrue(f.own().modeSetConfirmed)
        assertNotSame(first.inFlight, f.own().inFlight)
        assertEquals(WakeModeClassification.OWN_CONFIRMED, f.classify())
    }

    @Test(timeout = 15000)
    fun settledModeAndHeldFocusNeverInventGrantedFocus() {
        Fixture(holdFocus = true).use { f ->
            f.start(); await(f.backend.focusEntered)
            val pending = f.own()
            assertEquals(WakeOwnModeStage.FOCUS_REQUESTING, pending.stage)
            assertTrue(pending.modeSetConfirmed); assertFalse(pending.focusGranted)
            assertNotNull(pending.inFlight)
            assertEquals(WakeModeClassification.OWN_STARTING, f.classify())
            // Literal classifier placement only; not an observed adapter MODE_CONFIRMED stage.
            val settled = pending.copy(stage = WakeOwnModeStage.MODE_CONFIRMED, inFlight = null)
            assertEquals(WakeModeClassification.OWN_STARTING, f.classify(f.current().copy(observation = settled)))
            assertEquals(WakeModeClassification.UNKNOWN, f.classify(f.current().copy(phase = Phase.LISTENING)))
            assertEquals(0, f.backend.recorder.readCalls.get()); assertEquals(0, f.queue.offers.get())
            f.backend.focusRelease.countDown(); await(f.backend.readEntered)
            assertTrue(f.own().focusGranted)
            assertEquals(WakeModeClassification.OWN_CONFIRMED, f.classify())
        }
        for (failure in listOf("focusFalse", "focusThrow", "modeThrow")) Fixture(failure = failure).use { f ->
            f.start(); await(f.failed)
            assertTrue(f.fence.revoked)
            assertEquals(WakeModeClassification.UNKNOWN, f.classify())
            f.audio { f.backend.focusCallback?.invoke(AudioManager.AUDIOFOCUS_GAIN) }
            assertTrue(f.fence.revoked)
            assertEquals(WakeModeClassification.UNKNOWN, f.classify())
            assertEquals(0, f.backend.recorder.readCalls.get()); assertEquals(0, f.queue.offers.get())
        }
    }

    @Test(timeout = 15000)
    fun fullCaptureRequiresActualCurrentCatalogAndAllReports() {
        Fixture().use { f ->
        f.full()
        val current = f.current(); val own = checkNotNull(current.observation)
        val capture = checkNotNull(own.capture); val config = checkNotNull(capture.configuration)
        val route = checkNotNull(current.routeObservation)
        val verdict = SelectedRouteVerifier.verify(f.selection, route, f.now.get())
        assertEquals(RouteStatus.REPORTED_ROUTE_CONSISTENT, verdict.status)
        assertEquals(PhysicalPairing.UNKNOWN, verdict.physicalPairing)
        assertEquals(WakeModeClassification.OWN_CONFIRMED, f.classify(current))
        val badReports = listOf(capture.copy(recording = false), capture.copy(sessionId = 0),
            capture.copy(configuration = null), capture.copy(configuration = config.copy(sessionId = 88)),
            capture.copy(configuration = config.copy(silenced = true)), capture.copy(routedInput = f.backend.output),
            capture.copy(activeConfigurations = listOf(config, config.copy(silenced = true))))
        val invalid = listOf(current.copy(observation = null), current.copy(routeObservation = null),
            current.copy(routeObservation = route.copy(ports = null)),
            current.copy(routeObservation = route.copy(ports = RouteEnumeration(emptyList(), f.catalog.outputs))),
            current.copy(routeObservation = route.copy(ports = RouteEnumeration(f.catalog.inputs + f.catalog.inputs, f.catalog.outputs))),
            current.copy(routeObservation = route.copy(recording = false)), current.copy(routeObservation = route.copy(epoch = null)),
            current.copy(observation = own.copy(focusGranted = false)), current.copy(observation = own.copy(modeSetConfirmed = false)),
            current.copy(observation = own.copy(capture = null))) + badReports.map { current.copy(observation = own.copy(capture = it)) }
        for (bad in invalid) {
            assertEquals(WakeModeClassification.UNKNOWN, f.classify(bad))
            assertEquals(WakeModeClassification.UNKNOWN, f.classify(bad.copy(phase = Phase.LISTENING)))
        }
        assertEquals(0, f.queue.offers.get()) // checks explicitly PROBE; no decoder publication proof claimed
            // Missing report AFTER a confirmed report is a loss, never a return to bootstrap.
            f.backend.configurationPresent = false
            f.backend.readRelease.countDown()
            await(f.failed)
            assertTrue(f.fence.revoked)
            assertEquals(WakeModeClassification.UNKNOWN, f.classify())
        }
        Fixture(ownReport = false).use { f ->
            // Single active own session cannot turn an initially missing own report into a conflict.
            f.full()
            val snapshot = f.own()
            assertEquals(WakeOwnModeStage.PROBING, snapshot.stage)
            assertNull(checkNotNull(snapshot.capture).configuration)
            assertEquals(1, checkNotNull(snapshot.capture).activeConfigurations.size)
            assertEquals(WakeModeClassification.OWN_STARTING, f.classify())
            assertEquals(0, f.queue.offers.get())
        }
        Fixture(ownReport = false, conflicting = true).use { f ->
            f.start(); await(f.failed)
            assertTrue(f.fence.revoked)
            assertEquals(WakeModeClassification.UNKNOWN, f.classify())
            assertEquals(0, f.backend.recorder.readCalls.get())
            assertEquals(0, f.queue.offers.get())
        }
    }

    @Test(timeout = 15000)
    fun foreignSameKindOwnerAndStaleContextNeverInheritOwnProof() {
        var retained: WakeOwnModeContext? = null
        Fixture().use { f ->
            f.full(); val current = f.current(); retained = current
            val otherIdentity = StreamIdentity.issue(); val otherFence = StreamFence.issue(otherIdentity)
            val otherOwner = (AudioRuntime.nextOwner() as OwnerAllocation.Granted).owner
            for (bad in listOf(current.copy(generation = current.generation + 1), current.copy(owner = otherOwner),
                current.copy(identity = otherIdentity), current.copy(fence = otherFence), current.copy(phase = Phase.OFF),
                current.copy(phase = Phase.STOPPING), current.copy(phase = Phase.ERROR))) {
                assertEquals(WakeModeClassification.UNKNOWN, f.classify(bad))
            }
            val newEpoch = checkNotNull(f.selections.enumerate(f.selection.owner, f.catalog))
            val replacement = (f.selections.select(f.selection.owner, newEpoch, 11, 12) as RouteSelectionResult.Selected).selection
            assertNotSame(f.selection, replacement); assertFalse(f.selections.isCurrent(f.selection))
            assertEquals(WakeModeClassification.UNKNOWN, f.classify(current))
            f.fence.revoke(); assertEquals(WakeModeClassification.UNKNOWN, f.classify(current))
        }
        val foreign = (AudioRuntime.nextOwner() as OwnerAllocation.Granted).owner
        assertTrue(AudioRuntime.ownership.acquire(foreign, AudioKind.VOICE_ACTIVATION))
        try {
            val before = AudioRuntime.ownership.snapshot
            assertEquals(WakeModeClassification.UNKNOWN,
                WakeCommunicationModeClassifier.classify(AudioManager.MODE_IN_COMMUNICATION, retained, 0))
            assertEquals(before, AudioRuntime.ownership.snapshot)
        } finally { assertTrue(AudioRuntime.ownership.release(foreign)) }
    }

    @Test(timeout = 15000)
    fun knownCallHasPriorityAndUnknownModeHasNoOptimisticClear(): Unit = Fixture().use { f ->
        f.full(); val current = f.current()
        assertEquals(WakeModeClassification.KNOWN_CALL, f.classify(current, AudioManager.MODE_IN_CALL))
        assertEquals(WakeModeClassification.NORMAL, f.classify(current, AudioManager.MODE_NORMAL))
        assertEquals(WakeModeClassification.UNKNOWN, f.classify(current, null))
        assertEquals(WakeModeClassification.UNKNOWN, f.classify(current, 999))
        assertEquals(WakeModeClassification.UNKNOWN, WakeCommunicationModeClassifier.classify(AudioManager.MODE_IN_COMMUNICATION, null, f.now.get()))
        assertEquals(WakeModeClassification.KNOWN_CALL, WakeCommunicationModeClassifier.classify(AudioManager.MODE_IN_CALL, null, f.now.get()))
    }

    @Test(timeout = 15000)
    fun finalNowHonoursLiteralThousandAndThousandOneBoundaries(): Unit = Fixture().use { f ->
        f.full(); val current = f.current()
        assertEquals(WakeModeClassification.OWN_CONFIRMED, f.classify(current))
        f.now.set(1000); assertEquals(WakeModeClassification.OWN_CONFIRMED, f.classify(current))
        f.now.set(1001); assertEquals(WakeModeClassification.UNKNOWN, f.classify(current))
        val own = checkNotNull(current.observation); val capture = checkNotNull(own.capture)
        val route = checkNotNull(current.routeObservation)
        // Fresh catalog cannot refresh a retained old capture interval.
        assertEquals(WakeModeClassification.UNKNOWN, f.classify(current.copy(routeObservation = route.copy(beginMs = 1001, endMs = 1001))))
        for (bad in listOf(capture.copy(beginMs = -1), capture.copy(beginMs = 2, endMs = 1), capture.copy(endMs = 1002)))
            assertEquals(WakeModeClassification.UNKNOWN, f.classify(current.copy(observation = own.copy(capture = bad))))
    }

    @Test(timeout = 15000)
    fun retainedListeningUsesActualNonrenewedCoreDeadlinePastSetupDeadline() {
        for (time in listOf(31000L, 599999L, 600000L, 600001L)) Fixture(listeningAt = time).use { f ->
            f.full(); assertEquals(Phase.LISTENING, f.policy.snapshot.phase)
            assertEquals(600000L, f.policy.snapshot.deadlineElapsedMs)
            val current = f.current(); assertEquals(600000L, current.deadlineMs)
            val expected = if (time < 600000) WakeModeClassification.OWN_CONFIRMED else WakeModeClassification.UNKNOWN
            assertEquals(expected, f.classify(current))
            val pending = checkNotNull(current.observation).copy(stage = WakeOwnModeStage.MODE_CONFIRMED, capture = null)
            assertEquals(WakeModeClassification.UNKNOWN, f.classify(current.copy(observation = pending)))
            assertEquals(600000L, f.policy.snapshot.deadlineElapsedMs)
        }
        // Actual policy + bound adapter, not whole-coordinator deadline extraction proof.
    }

    private class Fixture(holdMode: Boolean = false, holdFocus: Boolean = false,
        listeningAt: Long? = null, failure: String? = null, ownReport: Boolean = true, conflicting: Boolean = false) : AutoCloseable {
        val now = AtomicLong(0)
        val policy = WakeServiceSessionPolicy { now.get() }
        val identity = StreamIdentity.issue()
        val fence = StreamFence.issue(identity)
        val generation = 1L
        val owner = (AudioRuntime.nextOwner() as OwnerAllocation.Granted).owner
        val selections = RouteSelectionAuthority()
        // Independent controlled catalog, not synthesized from selected/reported pair.
        val catalog = RouteEnumeration(listOf(RoutePort(11, RouteRole.INPUT, RouteFamily.WIRED_HEADSET)),
            listOf(RoutePort(12, RouteRole.OUTPUT, RouteFamily.WIRED_HEADSET)))
        val selection: RouteSelection
        val backend = Backend(holdMode, holdFocus, failure, ownReport, conflicting)
        val queue = Queue()
        val failed = CountDownLatch(1)
        private val controlThread = HandlerThread("own-mode-test-control").apply { start() }
        private val control = Handler(controlThread.looper)
        private val failures = AtomicInteger()
        val adapter: WakeCaptureAdapter
        init {
            assertTrue(AudioRuntime.ownership.acquire(owner, AudioKind.VOICE_ACTIVATION))
            val routeOwner = checkNotNull(selections.openOwner())
            val epoch = checkNotNull(selections.enumerate(routeOwner, catalog))
            selection = (selections.select(routeOwner, epoch, 11, 12) as RouteSelectionResult.Selected).selection
            val started = policy.handle(Event.Start(AdmissionFacts(Action.EXPLICIT_ENABLE, Consent.SESSION_SCOPE_ACCEPTED,
                Foreground.RESUMED, Lock.UNLOCKED, Screen.INTERACTIVE, Permissions.READY, Notifications.READY,
                Headset.SELECTED_READY, Resources.IDLE, Interruption.CLEAR, 0))).effects.single()
            assertEquals(ClaimResult.AUTHORIZED, policy.claim(started).result)
            if (listeningAt != null) {
                assertEquals(Decision.ACCEPTED, policy.handle(Event.Started(started)).decision)
                now.set(listeningAt)
            }
            assertEquals(generation, policy.snapshot.generation)
            adapter = WakeCaptureAdapter(context = InstrumentationRegistry.getInstrumentation().targetContext,
                audio = AudioRuntime.handler, control = control, identity = identity, fence = fence,
                owner = owner, generation = generation, selection = selection,
                factory = object : CaptureBackendFactory {
                    override fun create(context: Context, worker: Handler): CaptureRouteBackend {
                        assertSame(AudioRuntime.handler, worker); return backend
                    }
                }, queue = queue, checks = object : WakeStreamChecks {
                    override fun captureAdmission(identity: StreamIdentity): StreamCaptureAdmission = StreamCaptureAdmission.PROBE
                    override fun permits(identity: StreamIdentity, boundary: StreamBoundary): Boolean = false
                }, clock = { now.get() }, onObservation = {}, onBlock = { fail("PROBE must not publish PCM") },
                onFailure = { failures.incrementAndGet(); failed.countDown() })
        }
        fun start() { assertTrue(AudioRuntime.handler.post { adapter.start() }) }
        fun full() { start(); await(backend.readEntered); assertEquals(0, failures.get()) }
        fun own(): WakeOwnCommunicationObservation = checkNotNull(adapter.communicationSnapshot())
        fun current(): WakeOwnModeContext {
            val own = adapter.communicationSnapshot()
            // Controlled external catalog + actual adapter reports. This does not claim coordinator routes() ordering.
            val route = own?.capture?.let { observed ->
                RouteObservation(selection, selection.epoch, observed.beginMs, observed.endMs, catalog,
                    observed.recording, observed.configuration?.sessionId == observed.sessionId,
                    observed.configuration?.silenced, catalog.outputs.single(), catalog.inputs.single(),
                    if (observed.configuration?.input?.id == 11) catalog.inputs.single() else null)
            }
            return WakeOwnModeContext(generation, owner, identity, fence, selection, selections,
                policy.snapshot.phase, checkNotNull(policy.snapshot.deadlineElapsedMs), own, route)
        }
        fun classify(current: WakeOwnModeContext = current(), mode: Int? = AudioManager.MODE_IN_COMMUNICATION) =
            WakeCommunicationModeClassifier.classify(mode, current, now.get())
        fun audio(action: () -> Unit) {
            val task = FutureTask { action() }; assertTrue(AudioRuntime.handler.post(task)); task.get(3, TimeUnit.SECONDS)
        }
        override fun close() {
            // Finally encompasses every checkpoint: release held external calls before FIFO teardown.
            backend.modeRelease.countDown(); backend.focusRelease.countDown(); backend.readRelease.countDown()
            try {
                val done = CountDownLatch(1)
                assertTrue(adapter.requestStop { done.countDown() }); await(done)
                val task = FutureTask { adapter.cleanup() }
                assertTrue(AudioRuntime.handler.post(task))
                assertEquals(CaptureRelease.CONFIRMED, task.get(3, TimeUnit.SECONDS).release)
                assertTrue(AudioRuntime.ownership.release(owner))
            } finally { controlThread.quitSafely(); controlThread.join(3000) }
        }
    }

    private class Backend(holdMode: Boolean, holdFocus: Boolean, private val failure: String?, ownReport: Boolean, private val conflicting: Boolean) : CaptureRouteBackend {
        @Volatile var configurationPresent = ownReport
        val input = CapturePort(11, AudioDeviceInfo.TYPE_WIRED_HEADSET, true, false, "controlled", "input")
        val output = CapturePort(12, AudioDeviceInfo.TYPE_WIRED_HEADSET, false, true, "controlled", "output")
        val modeEntered = CountDownLatch(1)
        val modeRelease = CountDownLatch(if (holdMode) 1 else 0)
        val focusEntered = CountDownLatch(1)
        val focusRelease = CountDownLatch(if (holdFocus) 1 else 0)
        val readEntered = CountDownLatch(1)
        val readRelease = CountDownLatch(1)
        var focusCallback: ((Int) -> Unit)? = null
        private var currentMode = AudioManager.MODE_NORMAL
        val recorder = Recorder(this)
        override fun mode() = currentMode
        override fun setMode(mode: Int) {
            currentMode = mode
            if (mode == AudioManager.MODE_IN_COMMUNICATION) {
                modeEntered.countDown(); await(modeRelease)
                if (failure == "modeThrow") throw IllegalStateException("controlled setMode failure")
            }
        }
        override fun requestFocus(onChange: (Int) -> Unit): Boolean {
            focusCallback = onChange; focusEntered.countDown(); await(focusRelease)
            if (failure == "focusThrow") throw IllegalStateException("controlled focus failure")
            return failure != "focusFalse"
        }
        override fun abandonFocus() = true
        override fun communicationOutputs() = listOf(output)
        override fun communicationOutput() = output
        override fun activeConfigurations() = if (conflicting) listOf(CaptureConfiguration(77, input, false),
            CaptureConfiguration(77, output, true)) else listOf(CaptureConfiguration(77, input, false))
        override fun registerDevices(onRemoved: (List<Int>) -> Unit) = Unit
        override fun unregisterDevices() = Unit
        override fun registerCommunication(onChanged: (CapturePort?) -> Unit) = Unit
        override fun unregisterCommunication() = Unit
        override fun selectOutput(output: CapturePort) = output === this.output
        override fun clearOutput() = Unit
        override fun minimumBufferBytes() = 3200
        override fun reserveRecorder(): CaptureRecorder = recorder
    }
    private class Recorder(private val backend: Backend) : CaptureRecorder, Pcm16ByteReader {
        val readCalls = AtomicInteger()
        override fun construct(bufferBytes: Int) { assertEquals(3200, bufferBytes) }
        override fun initialized() = true
        override fun sessionId() = 77
        override fun recording() = true
        override fun start() = Unit
        override fun read(destination: ShortArray, offset: Int, count: Int): Int = error("No Short fallback")
        override fun readPcm16(destination: ByteArray, offset: Int, count: Int): Int {
            readCalls.incrementAndGet(); backend.readEntered.countDown(); await(backend.readRelease); return 0
        }
        override fun routedInput() = backend.input
        override fun ownConfiguration(): CaptureConfiguration? = if (backend.configurationPresent) CaptureConfiguration(77, backend.input, false) else null
        override fun release() = CaptureRelease.CONFIRMED
    }
    private class Queue : WakeStreamQueue {
        private val bytes = ByteArray(3200)
        val offers = AtomicInteger()
        override fun acquireCapture(identity: StreamIdentity) = bytes
        override fun releaseCapture(identity: StreamIdentity, bytes: ByteArray) {
            assertSame(this.bytes, bytes); assertTrue(bytes.all { it == 0.toByte() })
        }
        override fun releaseDecoding(block: StreamBlock) = error("No decoder")
        override fun offer(identity: StreamIdentity, bytes: ByteArray, byteCount: Int): StreamOffer {
            offers.incrementAndGet(); return StreamOffer.REJECTED_WIPED
        }
        override fun take(identity: StreamIdentity): StreamBlock? = null
        override fun revoke(identity: StreamIdentity) = Unit
    }
    companion object {
        private fun await(latch: CountDownLatch) { assertTrue("Controlled boundary timed out", latch.await(3, TimeUnit.SECONDS)) }
    }
}
