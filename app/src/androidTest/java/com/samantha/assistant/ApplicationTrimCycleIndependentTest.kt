package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.*
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.AndroidJUnitRunner
import com.samantha.core.*
import java.io.File
import java.util.concurrent.*
import java.util.concurrent.atomic.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Startup factory override only. Actual App retains/owns its original cycle and lanes. */
class TrimCycleTestApplication : SamanthaApplication() {
    val factoryCalls = AtomicInteger()
    internal lateinit var trimLeaves: TrimCycleLeaves
    internal override fun createServiceVoicePorts(lanes: WakeLanes, selections: RouteSelectionAuthority,
        commit: ServiceVoiceEffectCommitGate, observer: ServiceVoicePhaseObserver): ServiceVoiceCyclePorts {
        factoryCalls.incrementAndGet()
        return TrimCycleLeaves(this, lanes, selections, observer).also { trimLeaves = it }.ports()
    }
}
class TrimCycleTestRunner : AndroidJUnitRunner() {
    override fun newApplication(cl: ClassLoader, className: String, context: Context): Application =
        super.newApplication(cl, TrimCycleTestApplication::class.java.name, context)
}

/** External leaves adapted from d545a47 fixture; actual owners/issued registrations remain product. */
internal class TrimCycleLeaves(private val app: TrimCycleTestApplication, private val lanes: WakeLanes,
    private val selections: RouteSelectionAuthority, private val observer: ServiceVoicePhaseObserver) {
    val leaves = WakeAssemblyFixture() // no installOnce/global decoder/environment hooks
    val starts = AtomicInteger(); val captures = AtomicInteger(); val stops = AtomicInteger()
    val reservation = AtomicReference<DictationServiceReservation>()
    val registration = AtomicReference<ServiceVoiceRegistration>()
    val decoderEntered = CountDownLatch(1); val decoderRelease = CountDownLatch(1)
    val decoderClosed = AtomicInteger(); val decodedPcm = AtomicReference<ByteArray>()
    val finished = AtomicInteger(); val foreignEffects = AtomicInteger()
    private val realWake = AndroidWakePlatformPort(app)
    private val rawMonitor = Any()
    private val currentBackend = AtomicReference<CaptureRouteBackend>()
    val createdBackends = CopyOnWriteArrayList<CaptureRouteBackend>()
    val modeTransitions = CopyOnWriteArrayList<Pair<CaptureRouteBackend, Int>>()
    val rawReads = CopyOnWriteArrayList<Pair<CaptureRouteBackend, Int>>()
    val rawCatalogReads = AtomicInteger()
    // Same functional backend instances receive actual owner setMode/restore calls.
    // Synchronization only publishes this controlled leaf's mutable raw mode across lanes.
    private val captureFactory = object : CaptureBackendFactory {
        override fun create(context: Context, worker: Handler): CaptureRouteBackend {
            val actual = leaves.captureFactory.create(context, worker)
            createdBackends.add(actual)
            currentBackend.set(actual)
            return object : CaptureRouteBackend by actual {
                override fun mode(): Int = synchronized(rawMonitor) { actual.mode() }
                override fun setMode(mode: Int) = synchronized(rawMonitor) {
                    actual.setMode(mode)
                    modeTransitions.add(actual to actual.mode())
                    Unit
                }
            }
        }
    }
    private val rawAudio = object : ServiceVoiceRawAudioSource {
        override fun routes(): RouteEnumeration {
            rawCatalogReads.incrementAndGet()
            return leaves.enumeration
        }
        override fun mode(): Int? = synchronized(rawMonitor) {
            val actual = currentBackend.get() ?: return@synchronized null
            actual.mode().also { rawReads.add(actual to it) }
        }
    }
    private val realCycle = AndroidServiceVoicePlatformPort(app, SystemClock::elapsedRealtime, rawAudio)
    private val host = object : ServiceVoiceServiceHost {
        private val held = AtomicBoolean(); private var snapshot = AudioDiagnosticService.Snapshot("controlled trim")
        override fun promote(stopId: Long) { check(stopId > 0) }
        override fun addMediaPlaybackType() { foreignEffects.incrementAndGet(); error("No output before held decode cleanup") }
        override fun permissionsGranted() = listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.POST_NOTIFICATIONS).all { app.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        override fun locked() = app.getSystemService(KeyguardManager::class.java).isDeviceLocked
        override fun newWakeLock() = object : CaptureWakeLock {
            override fun acquire(timeoutMillis: Long) { check(timeoutMillis > 0); held.set(true) }
            override fun isHeld() = held.get()
            override fun release() { check(held.compareAndSet(true, false)) }
        }
        override fun publish(snapshot: AudioDiagnosticService.Snapshot) { this.snapshot = snapshot }
        override fun snapshotRunning() = snapshot.running
        override fun stopForegroundAndSelf() { stops.incrementAndGet() }
        override fun stopSelf() { stops.incrementAndGet() }
    }
    private val dictation = DictationObservedDecoderFactory { actual ->
        val model = object : TinyAsrCalls.Models {}; val session = object : TinyAsrCalls.Session {}
        TinyAsrDictationDecoder(object : TinyAsrCalls {
            override fun load(asr: File, vad: File): TinyAsrCalls.Models = model
            override fun newSession(models: TinyAsrCalls.Models): TinyAsrCalls.Session { check(models === model); return session }
            override fun push(value: TinyAsrCalls.Session, pcm: ByteArray, offset: Int, byteCount: Int): ByteArray {
                check(value === session); decodedPcm.set(pcm); return "[]".toByteArray()
            }
            override fun finish(value: TinyAsrCalls.Session): ByteArray {
                check(value === session); decoderEntered.countDown()
                check(decoderRelease.await(5, TimeUnit.SECONDS))
                return "[]".toByteArray()
            }
            override fun closeSession(value: TinyAsrCalls.Session) { check(value === session); decoderClosed.incrementAndGet() }
            override fun closeModels(models: TinyAsrCalls.Models) { check(models === model) }
        }, { _, cancelled ->
            check(!cancelled()); TinyAsrModelFiles(File(app.cacheDir, "trim-asr-not-opened"), File(app.cacheDir, "trim-vad-not-opened"))
        }, actual)
    }
    fun drainControl() {
        val task = FutureTask<Unit> { }; check(lanes.control.post(task)); task.get(5, TimeUnit.SECONDS)
    }
    fun ports(): ServiceVoiceCyclePorts {
        WakeListeningService.ensureNotificationChannel(app)
        val observed = object : ServiceVoicePhaseObserver by observer {
            override fun dictationSettled(registration: ServiceVoiceRegistration, outcome: DictationServiceOutcome) {
                finished.incrementAndGet(); observer.dictationSettled(registration, outcome)
            }
        }
        val actual = AndroidServiceVoiceCaptureAdapter(app, captureFactory, dictation,
            DictationCoordinator.serviceNativeSupervisor, AudioRuntime.handler, observed)
        val capture = object : ServiceVoiceCaptureAdapter by actual {
            override fun reserve(registration: ServiceVoiceRegistration, mode: ServiceVoiceCapture, selection: RouteSelection,
                access: ServiceVoiceCaptureAccess, host: ServiceVoiceServiceHost): DictationServiceReservation? {
                val result = actual.reserve(registration, mode, selection, access, host)
                if (result != null) {
                    check(mode == ServiceVoiceCapture.COMMAND)
                    this@TrimCycleLeaves.registration.set(registration); reservation.set(result); captures.incrementAndGet()
                }
                return result
            }
        }
        return ServiceVoiceCyclePorts(
            clock = SystemClock::elapsedRealtime,
            platform = object : ServiceVoicePlatformPort {
                override fun observeVisible(activity: Activity) = realCycle.observeVisible(activity)
                override fun observeCurrent() = realCycle.observeCurrent()
                override fun observeServiceCurrent(context: ServiceVoiceOwnModeContext) = realCycle.observeServiceCurrent(context)
                override fun routes() = leaves.enumeration
                override fun startService(lookupId: Long) {
                    starts.incrementAndGet(); check(lanes.main.post { app.serviceVoiceCycleCoordinator.serviceStarted(lookupId, host) })
                }
            },
            wake = WakeAssemblyPorts(SystemClock::elapsedRealtime, object : WakeOwnModePlatformPort {
                override fun accessFacts() = realWake.accessFacts()
                override fun accessFacts(current: WakeOwnModeContext?) = realWake.accessFacts(current)
                override fun routes() = leaves.enumeration
                override fun startService(requestId: Long) = error("Actual bound cycle owns startup")
            }, object : WakeModelPort {
                override fun prepare(isCancelled: () -> Boolean): File { check(!isCancelled()); return File(app.cacheDir, "trim-wake-not-opened") }
            }, captureFactory, leaves.native, object : WakeNavigationPort {
                override fun openVoiceInput(lookupId: Long) { foreignEffects.incrementAndGet(); error("Service wake cannot navigate") }
            }),
            captureBackend = captureFactory, capture = capture, wakeNative = leaves.native,
            dictationFactory = dictation, dictationSupervisor = DictationCoordinator.serviceNativeSupervisor,
            search = object : ServiceVoiceSearchAdapter {
                override fun start(registration: ServiceVoiceRegistration, query: ServiceVoiceQuery, selection: RouteSelection,
                    permit: ServiceVoiceEffectPermit) { foreignEffects.incrementAndGet(); error("No consent/search") }
                override fun takeOutcome(registration: ServiceVoiceRegistration): ServiceVoiceSearchResult? = error("No search record")
                override fun stop(registration: ServiceVoiceRegistration) = error("No search record")
            }, speech = object : ServiceVoiceSpeechAdapter {
                override fun readMode(registration: ServiceVoiceRegistration): ServiceVoiceOutputModeObservation? = null
                override fun prompt(registration: ServiceVoiceRegistration, prompt: ServiceVoicePrompt, selection: RouteSelection) {
                    foreignEffects.incrementAndGet(); error("No output before stopped decode")
                }
                override fun preview(registration: ServiceVoiceRegistration, query: ServiceVoiceQuery, permit: ServiceVoiceEffectPermit,
                    selection: RouteSelection) = error("No output")
                override fun result(registration: ServiceVoiceRegistration, result: ServiceVoiceResult, permit: ServiceVoiceEffectPermit,
                    selection: RouteSelection) = error("No output")
                override fun takeCleanup(registration: ServiceVoiceRegistration): ServiceVoiceOutputResult? = error("No output record")
                override fun stop(registration: ServiceVoiceRegistration) = error("No output record")
            // These non-memory scenarios must fail if they enter any service-memory boundary.
            }, memory = object : ServiceMemoryAdapter {
                override fun start(registration: ServiceVoiceRegistration, request: ServiceMemoryRequest,
                    access: ServiceMemoryAccess) = error("Unexpected service-memory start")
                override fun takeOutcome(registration: ServiceVoiceRegistration,
                    completion: ServiceMemoryCompletion): ServiceMemoryResult? = error("No service-memory job")
                override fun stop(registration: ServiceVoiceRegistration) = error("No service-memory job")
            }, memoryUi = object : ServiceMemoryUiPort {
                override fun present(registration: ServiceVoiceRegistration,
                    request: ServiceMemoryRequest) = error("Unexpected service-memory UI")
                override fun takeAction(registration: ServiceVoiceRegistration,
                    action: ServiceMemoryUiAction): ServiceMemoryUiRead? = error("No service-memory action")
                override fun showResult(registration: ServiceVoiceRegistration,
                    result: ServiceMemoryResult) = error("No service-memory result")
                override fun readSelection(registration: ServiceVoiceRegistration): ServiceMemorySelection? =
                    error("No service-memory selection")
                override fun offerRead(registration: ServiceVoiceRegistration, selection: ServiceMemorySelection,
                    access: ServiceMemoryReadAccess) = error("Unexpected service-memory reading")
                override fun readMode(registration: ServiceVoiceRegistration): ServiceVoiceOutputModeObservation? =
                    error("No service-memory reading")
                override fun takeReadCleanup(registration: ServiceVoiceRegistration): ServiceMemoryReadCleanup? =
                    error("No service-memory reading")
                override fun stop(registration: ServiceVoiceRegistration) = error("No service-memory UI")
            })
    }
}

/** Each selector needs TrimCycleTestRunner + fresh process. Controlled source, not Android FGS proof. */
@RunWith(AndroidJUnit4::class)
class ApplicationTrimCycleIndependentTest {
    @Before fun grantDeclaredPermissionsThroughPlatform() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.POST_NOTIFICATIONS).forEach { permission ->
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, permission)
            assertEquals(PackageManager.PERMISSION_GRANTED, context.checkSelfPermission(permission))
        }
    }
    @Test(timeout = 45000) fun TV02UiHiddenAloneRetainsActualCycle() = exercise(20)
    @Test(timeout = 45000) fun TV03RunningLowStopsActualCycle() = exercise(10)
    @Test(timeout = 45000) fun TV03RunningCriticalStopsActualCycle() = exercise(15)
    @Test(timeout = 45000) fun TV03BackgroundPressureStopsActualCycle() = exercise(40)
    @Test(timeout = 45000) fun TV04UiHiddenThenCriticalUsesOnlyCriticalRevoke() = exercise(20, thenCritical = true)
    @Test(timeout = 45000) fun TV05LowMemoryStopsActualCycle() = exercise(null)

    private fun exercise(level: Int?, thenCritical: Boolean = false) {
        val i = InstrumentationRegistry.getInstrumentation()
        val app = i.targetContext.applicationContext as? TrimCycleTestApplication ?: error("TrimCycleTestRunner required")
        assertFalse(AudioRuntime.isBusy()); assertFalse(InferenceRuntime.isBusy()); assertFalse(RuntimeAdmission.isQuarantined())
        val cycle = webMain { app.serviceVoiceCycleCoordinator }
        val leaves = app.trimLeaves
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        var own: ServiceVoiceSession? = null
        try {
            i.waitForIdleSync()
            webEventually { var focused = false; scenario.onActivity { focused = it.hasWindowFocus() }; focused }
            val selection = webMain { (cycle.select(WakeAssemblyFixture.INPUT, WakeAssemblyFixture.OUTPUT) as RouteSelectionResult.Selected).selection }
            scenario.onActivity { own = checkNotNull(cycle.startFromVisibleUi(it, selection)) }
            webEventually { cycle.legacyWakeCoordinator.snapshot().phase == WakeServiceSessionPolicy.Phase.LISTENING }
            leaves.leaves.bytePermits.set(1)
            webEventually { leaves.captures.get() == 1 }
            leaves.leaves.shortPermits.set(2)
            // Actual command capture keeps its original20s limit; no fixture early finish.
            assertTrue(leaves.decoderEntered.await(25, TimeUnit.SECONDS))
            // The six placements must actually traverse service own-mode classification,
            // not escape through constant NORMAL or an unused raw injection.
            assertEquals(2, leaves.createdBackends.size)
            val commandBackend = leaves.createdBackends.last()
            assertTrue(leaves.rawCatalogReads.get() > 0)
            assertTrue(leaves.rawReads.any { it.first === commandBackend && it.second == AudioManager.MODE_IN_COMMUNICATION })
            for (backend in leaves.createdBackends) {
                val writes = leaves.modeTransitions.filter { it.first === backend }.map { it.second }
                assertEquals(listOf(AudioManager.MODE_IN_COMMUNICATION, AudioManager.MODE_NORMAL), writes)
            }
            val registration = checkNotNull(leaves.registration.get())
            val reservation = checkNotNull(leaves.reservation.get())
            assertEquals(1, app.factoryCalls.get()); assertEquals(1, leaves.starts.get())
            assertNull(cycle.snapshot().reason)
            i.runOnMainSync { if (level == null) app.onLowMemory() else app.onTrimMemory(level) }
            leaves.drainControl()
            if (level == 20) {
                i.waitForIdleSync()
                assertEquals("COMMAND", cycle.snapshot().phase)
                assertNull("UI hidden did not create an earlier revoke", cycle.snapshot().reason)
                assertSame(registration, leaves.registration.get()); assertSame(reservation, leaves.reservation.get())
                assertEquals(0, leaves.stops.get()); assertEquals(0, leaves.finished.get())
                if (thenCritical) i.runOnMainSync { app.onTrimMemory(15) }
                else webMain { cycle.stop(checkNotNull(own), ServiceVoiceStop.UI) }
            }
            webEventually { cycle.snapshot().phase == "STOPPING" || cycle.snapshot().phase == "ERROR" }
            assertEquals(if (level == 20 && !thenCritical) ServiceVoiceStop.UI else ServiceVoiceStop.MEMORY, cycle.snapshot().reason)
            assertTrue("Actual held native keeps admission", InferenceRuntime.isBusy())
            assertTrue("No false OFF while native held", cycle.snapshot().busy)
            assertEquals(0, leaves.decoderClosed.get()); assertEquals(0, leaves.finished.get())
            assertEquals(0, leaves.foreignEffects.get()); assertEquals(1, app.factoryCalls.get())
            leaves.decoderRelease.countDown()
            webEventually { !AudioRuntime.isBusy() && !InferenceRuntime.isBusy() && !cycle.snapshot().busy }
            assertEquals(1, leaves.decoderClosed.get())
            assertTrue(checkNotNull(leaves.decodedPcm.get()).all { it == 0.toByte() })
            assertEquals(1, leaves.starts.get()); assertEquals(1, leaves.captures.get())
            assertEquals(0, leaves.foreignEffects.get()); assertFalse(RuntimeAdmission.isQuarantined())
        } finally {
            leaves.decoderRelease.countDown()
            webMain { own?.let { cycle.stop(it, ServiceVoiceStop.UI) } }
            webEventually { !AudioRuntime.isBusy() && !InferenceRuntime.isBusy() }
            scenario.close()
            // App owns its shared lanes; test never shuts down/reset/recreates them.
        }
    }
}
