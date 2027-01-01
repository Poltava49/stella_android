package com.samantha.assistant

import android.Manifest
import android.app.Application
import android.app.Activity
import android.app.KeyguardManager
import android.content.pm.PackageManager
import android.content.Context
import android.media.AudioManager
import android.os.*
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.*
import java.io.File
import java.util.concurrent.*
import java.util.concurrent.atomic.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Actual cycle/private issuers/wake/capture. Every selector needs fresh process. Controlled external
 * backend/native/host, actual Android lifecycle/mode. No fake capability, constant NORMAL or reset.
 * Pre-search negative sentinels never produce success/receipt. No JNI/model/HTTP/output evidence.
 */
@RunWith(AndroidJUnit4::class)
class ServiceVoiceCycleCoordinatorRegressionIndependentTest {
    @Before fun grantDeclaredPermissionsThroughPlatform() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.POST_NOTIFICATIONS).forEach { permission ->
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, permission)
            assertEquals(PackageManager.PERMISSION_GRANTED, context.checkSelfPermission(permission))
        }
    }

    @Test(timeout = 20000)
    fun C04ImmediateStopBeforeAdmitHasActualNoAcquisitionSettlement() = Fixture().use { f ->
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        check(f.control.post { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) })
        await(entered)
        try {
            f.scenario.onActivity { activity ->
                val session = checkNotNull(f.cycle.startFromVisibleUi(activity, f.selection))
                f.session.set(session); f.cycle.stop(session, ServiceVoiceStop.UI)
            }
            assertEquals(0, f.starts.get()); assertEquals(0, f.host.promotions.get())
            assertEquals(0, f.leaves.recorders.size); assertEquals(0, f.leaves.native.accepts.get())
            assertNull(AudioRuntime.ownership.snapshot.owner); assertFalse(InferenceRuntime.isBusy())
        } finally { release.countDown() }
        f.drain(); eventually { f.cycle.snapshot().phase == "OFF" }
        assertEquals(0, f.starts.get()); assertEquals(0, f.captures.get())
        assertFalse(AudioRuntime.isBusy()); assertFalse(InferenceRuntime.isBusy())
        assertFalse(RuntimeAdmission.isQuarantined())
    }
    @Test(timeout = 20000)
    fun C02FreshInvalidLookupStopsUnacceptedHost() = Fixture().use { f ->
        f.main { f.cycle.serviceStarted(-1, f.host) }
        assertEquals(1, f.host.stops.get()); assertEquals(0, f.host.promotions.get())
        assertEquals(0, f.starts.get()); assertEquals(0, f.leaves.recorders.size)
        assertEquals("OFF", f.cycle.snapshot().phase)
    }
    @Test(timeout = 20000)
    fun C02ReplayOnAcceptedSameHostCannotStopIt() = Fixture().use { f ->
        f.listen(); f.main { f.cycle.serviceStarted(-1, f.host) }
        assertEquals(0, f.host.stops.get()); assertEquals(1, f.host.promotions.get())
        assertEquals(1, f.starts.get())
    }
    @Test(timeout = 20000)
    fun C03ObservationAgedDuringActualBlockingReadRefusesCapture() = blocked(false)
    @Test(timeout = 20000)
    fun C03SelectionRevokedDuringActualBlockingReadRefusesCapture() = blocked(true)
    private fun blocked(revoke: Boolean) = Fixture().use { f ->
        f.listen(); f.holdCurrent.set(true); f.leaves.bytePermits.set(1); await(f.currentRead)
        try {
            if (revoke) assertTrue(f.selections.revoke(f.selection)) else f.offset.set(1001)
            assertEquals(0, f.captures.get())
        } finally { f.currentRelease.countDown() }
        f.drain(); eventually { f.cycle.snapshot().phase == "OFF" }
        assertEquals(1, f.leaves.native.results.get())
        assertEquals(1, f.leaves.native.recognizerCloses.get()); assertEquals(1, f.leaves.native.modelCloses.get())
        assertEquals(0, f.captures.get()); assertFalse(AudioRuntime.isBusy()); assertFalse(InferenceRuntime.isBusy())
        assertFalse(RuntimeAdmission.isQuarantined())
    }
    @Test(timeout = 20000)
    fun C05TrustedMixedCaseTrimmedFinalReachesActualCommandReservation() = Fixture("  СамАнТа  ").use { f ->
        f.listen(); f.leaves.bytePermits.set(1); await(f.reserved)
        assertEquals(1, f.captures.get()); assertEquals(1, f.leaves.native.results.get())
        assertEquals(1, f.leaves.native.recognizerCloses.get()); assertEquals(1, f.leaves.native.modelCloses.get())
        val actual = checkNotNull(f.reservation.get())
        assertSame(actual.session, DictationCoordinator.find(actual.session.token))
        assertEquals(0, f.host.stops.get())
    }
    @Test(timeout = 45000)
    fun C01ActualGuardedDecisionSurvivesDelayedControlAfterOwnerClearsProposal() = Fixture(holdDecode = true).use { f ->
        val controlHeld = CountDownLatch(1); val controlRelease = CountDownLatch(1)
        try {
            f.listen(); f.leaves.bytePermits.set(1); await(f.reserved)
            f.leaves.shortPermits.set(2)
            // Actual command capture keeps its original20s limit; no clock setter/early finish.
            assertTrue("Actual20s capture -> observed decode", f.decodeEntered.await(25, TimeUnit.SECONDS))
            check(f.control.post { controlHeld.countDown(); check(controlRelease.await(5, TimeUnit.SECONDS)) })
            await(controlHeld); f.decodeRelease.countDown(); await(f.callbackDone)
            f.instrumentation.waitForIdleSync()
            val reservation = checkNotNull(f.reservation.get())
            assertNull(DictationCoordinator.takeServiceOutcome(checkNotNull(f.actualOutcome.get()), reservation.session))
            assertTrue(checkNotNull(f.decodedPcm.get()).all { it == 0.toByte() })
            assertEquals(2, f.eventBuffers.size)
            assertTrue(f.eventBuffers.all { bytes -> bytes.all { it == 0.toByte() } })
            assertEquals(0, f.promptEffects.get())
            assertEquals(0, f.workCreations.get())
            controlRelease.countDown(); await(f.workCreated)
            assertEquals(1, f.workCreations.get())
            assertEquals(1, f.host.playbackTypes.get())
            val workOwner = checkNotNull(f.outputOwner.get())
            assertEquals(workOwner, AudioRuntime.ownership.snapshot.owner)
            assertEquals(AudioKind.SPEECH, AudioRuntime.ownership.snapshot.kind)
            assertEquals(0, f.promptEffects.get())
            assertEquals(1, f.captures.get())
            // Value transfer is proved at actual downstream Work creation. Stop before any
            // route/configure/speak: this selector does not claim successful output readiness.
            f.main { f.cycle.stop(checkNotNull(f.session.get()), ServiceVoiceStop.UI) }
        } finally { f.decodeRelease.countDown(); controlRelease.countDown(); f.workRelease.countDown() }
    }

    private class Fixture(private val finalText: String = "саманта", private val holdDecode: Boolean = false) : AutoCloseable {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as Application
        val leaves = WakeAssemblyFixture() // NEVER installOnce or mutate global decoder/FullSpeechEnvironment.
        val selections = RouteSelectionAuthority()
        val controlThread = HandlerThread("113-cycle-independent-control").apply { start() }
        val decoderThread = HandlerThread("113-cycle-independent-decoder").apply { start() }
        val control = Handler(controlThread.looper)
        val mainHandler = Handler(Looper.getMainLooper())
        val decoder = Handler(decoderThread.looper)
        val offset = AtomicLong(); val starts = AtomicInteger(); val captures = AtomicInteger()
        val session = AtomicReference<ServiceVoiceSession>()
        val reservation = AtomicReference<DictationServiceReservation>()
        val reserved = CountDownLatch(1); val holdCurrent = AtomicBoolean()
        val currentRead = CountDownLatch(1); val currentRelease = CountDownLatch(1)
        val decodeEntered = CountDownLatch(1); val decodeRelease = CountDownLatch(1)
        val callbackDone = CountDownLatch(1); val actualOutcome = AtomicReference<DictationServiceOutcome>()
        val decodedPcm = AtomicReference<ByteArray>()
        val eventBuffers = CopyOnWriteArrayList<ByteArray>()
        val promptEffects = AtomicInteger(); val promptText = AtomicReference<String>(); val promptSent = CountDownLatch(1)
        val workCreations = AtomicInteger(); val workCreated = CountDownLatch(1); val workRelease = CountDownLatch(1)
        val outputOwner = AtomicReference<Long>()
        private val rawMode = AtomicInteger(app.getSystemService(AudioManager::class.java).mode)
        private val captureBackend = object : CaptureBackendFactory {
            override fun create(context: Context, worker: Handler): CaptureRouteBackend {
                val actual = leaves.captureFactory.create(context, worker)
                return object : CaptureRouteBackend by actual {
                    override fun setMode(mode: Int) {
                        actual.setMode(mode)
                        rawMode.set(actual.mode()) // only a real controlled backend setter updates this observation
                    }
                }
            }
        }
        val host = Host(app, holdDecode)
        lateinit var cycle: ServiceVoiceCycleCoordinator
        lateinit var selection: RouteSelection
        lateinit var scenario: ActivityScenario<MainActivity>
            private set
        init {
            try {
                assertFalse(RuntimeAdmission.isQuarantined()); assertFalse(AudioRuntime.isBusy()); assertFalse(InferenceRuntime.isBusy())
                val realWake = main { AndroidWakePlatformPort(app) }
                val realCycle = main { WakeListeningService.ensureNotificationChannel(app); AndroidServiceVoicePlatformPort(app,
                    { SystemClock.elapsedRealtime() + offset.get() }, serviceAudio = object : ServiceVoiceRawAudioSource {
                        override fun routes() = leaves.enumeration
                        override fun mode(): Int = rawMode.get()
                    }) }
                cycle = main { ServiceVoiceCycleCoordinator(app,
                    WakeLanes(mainHandler, control, AudioRuntime.handler, decoder), selections,
                    ServiceVoiceCyclePortsFactory { commit, observer ->
                        val native = object : WakeNativeDriver by leaves.native {
                            override fun result(recognizer: WakeNativeDriver.RecognizerHandle): String {
                                leaves.native.result(recognizer)
                                return "{\"text\":\"$finalText\"}"
                            }
                        }
                        val wakePlatform = object : WakeOwnModePlatformPort {
                            override fun accessFacts() = realWake.accessFacts()
                            override fun accessFacts(current: WakeOwnModeContext?) = realWake.accessFacts(current)
                            override fun routes() = leaves.enumeration
                            override fun startService(requestId: Long) = error("Must route through bound cycle startup")
                        }
                        val observed = object : ServiceVoicePhaseObserver by observer {
                            override fun dictationSettled(registration: ServiceVoiceRegistration, outcome: DictationServiceOutcome) {
                                actualOutcome.set(outcome)
                                try { observer.dictationSettled(registration, outcome) } finally { callbackDone.countDown() }
                            }
                        }
                        val dictation = if (holdDecode) controlledDictationFactory() else DictationCoordinator.serviceObservedFactory
                        val actualCapture = AndroidServiceVoiceCaptureAdapter(app, captureBackend,
                            dictation, DictationCoordinator.serviceNativeSupervisor, AudioRuntime.handler, observed)
                        lateinit var speechOwner: FullSpeechCoordinator
                        speechOwner = FullSpeechCoordinator({
                            val token = checkNotNull(speechOwner.currentToken)
                            check(AudioRuntime.ownership.snapshot.owner == token &&
                                AudioRuntime.ownership.snapshot.kind == AudioKind.SPEECH)
                            outputOwner.set(token); workCreations.incrementAndGet(); workCreated.countDown()
                            check(workRelease.await(5, TimeUnit.SECONDS))
                            PromptDriver(promptEffects, promptText, promptSent)
                        })
                        val capture = object : ServiceVoiceCaptureAdapter by actualCapture {
                            override fun readMode(registration: ServiceVoiceRegistration): ServiceVoiceCaptureModeObservation? =
                                actualCapture.readMode(registration)
                            override fun reserve(registration: ServiceVoiceRegistration, mode: ServiceVoiceCapture,
                                selection: RouteSelection, access: ServiceVoiceCaptureAccess,
                                host: ServiceVoiceServiceHost): DictationServiceReservation? {
                                val actual = actualCapture.reserve(registration, mode, selection, access, host)
                                if (actual != null) {
                                    assertEquals(ServiceVoiceCapture.COMMAND, mode)
                                    reservation.set(actual); captures.incrementAndGet(); reserved.countDown()
                                }
                                return actual
                            }
                        }
                        ServiceVoiceCyclePorts(
                            clock = { SystemClock.elapsedRealtime() + offset.get() },
                            platform = object : ServiceVoicePlatformPort {
                                override fun observeVisible(activity: Activity) = realCycle.observeVisible(activity)
                                override fun routes() = leaves.enumeration
                                override fun startService(lookupId: Long) {
                                    starts.incrementAndGet(); check(mainHandler.post { cycle.serviceStarted(lookupId, this@Fixture.host) })
                                }
                                override fun observeServiceCurrent(context: ServiceVoiceOwnModeContext): ServiceVoiceModeAccessFacts {
                                    val actual = realCycle.observeServiceCurrent(context)
                                    if (holdCurrent.compareAndSet(true, false)) {
                                        currentRead.countDown(); check(currentRelease.await(5, TimeUnit.SECONDS))
                                    }
                                    return actual
                                }
                                override fun observeCurrent(): WakeModeAccessFacts {
                                    val actual = realCycle.observeCurrent()
                                    if (holdCurrent.compareAndSet(true, false)) {
                                        currentRead.countDown(); check(currentRelease.await(5, TimeUnit.SECONDS))
                                    }
                                    return actual // actual timestamp/mode/access, never manufacture NORMAL
                                }
                            }, captureBackend = captureBackend, capture = capture, wakeNative = native,
                            wake = WakeAssemblyPorts({ SystemClock.elapsedRealtime() + offset.get() }, wakePlatform,
                                object : WakeModelPort {
                                    override fun prepare(isCancelled: () -> Boolean): File {
                                        check(!isCancelled()); return File(app.cacheDir, "113-controlled-model-not-opened")
                                    }
                                }, captureBackend, native, object : WakeNavigationPort {
                                    override fun openVoiceInput(lookupId: Long) = error("Service wake cannot navigate")
                                }),
                            dictationFactory = DictationCoordinator.serviceObservedFactory,
                            dictationSupervisor = DictationCoordinator.serviceNativeSupervisor,
                            search = object : ServiceVoiceSearchAdapter {
                                override fun start(registration: ServiceVoiceRegistration, query: ServiceVoiceQuery,
                                    selection: RouteSelection, permit: ServiceVoiceEffectPermit) = error("Unexpected search before consent")
                                override fun takeOutcome(registration: ServiceVoiceRegistration): ServiceVoiceSearchResult? = error("Unexpected search read")
                                override fun stop(registration: ServiceVoiceRegistration) = error("No search record entered")
                            }, speech = if (holdDecode) createServiceVoiceSpeechAdapter(
                                speechOwner, commit, observer, selections) else object : ServiceVoiceSpeechAdapter {
                                override fun readMode(registration: ServiceVoiceRegistration): ServiceVoiceOutputModeObservation? = error("No output record entered")
                                override fun prompt(registration: ServiceVoiceRegistration, prompt: ServiceVoicePrompt, selection: RouteSelection) = error("Unexpected output")
                                override fun preview(registration: ServiceVoiceRegistration, query: ServiceVoiceQuery,
                                    permit: ServiceVoiceEffectPermit, selection: RouteSelection) = error("Unexpected output")
                                override fun result(registration: ServiceVoiceRegistration, result: ServiceVoiceResult,
                                    permit: ServiceVoiceEffectPermit, selection: RouteSelection) = error("Unexpected output")
                                override fun takeCleanup(registration: ServiceVoiceRegistration): ServiceVoiceOutputResult? = error("Unexpected output read")
                                override fun stop(registration: ServiceVoiceRegistration) = error("No output record entered")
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
                    }) }
                // Actual lifecycle observers above precede real Activity creation/resume/focus.
                scenario = ActivityScenario.launch(MainActivity::class.java)
                instrumentation.waitForIdleSync()
                eventually { var focused = false; scenario.onActivity { focused = it.hasWindowFocus() }; focused }
                scenario.onActivity { activity ->
                    val facts = realCycle.observeVisible(activity)
                    assertEquals(WakeServiceSessionPolicy.Foreground.RESUMED, facts.foreground)
                    assertEquals(WakeServiceSessionPolicy.Permissions.READY, facts.permissions)
                    assertEquals(WakeServiceSessionPolicy.Notifications.READY, facts.notifications)
                    assertEquals(WakeServiceSessionPolicy.Interruption.CLEAR, facts.interruption)
                    assertEquals(WakeServiceSessionPolicy.Lock.UNLOCKED, facts.lock)
                    assertEquals(WakeServiceSessionPolicy.Screen.INTERACTIVE, facts.screen)
                    assertFalse(cycle.routes().inputs.isEmpty())
                    selection = (cycle.select(WakeAssemblyFixture.INPUT, WakeAssemblyFixture.OUTPUT) as RouteSelectionResult.Selected).selection
                }
            } catch (failure: Throwable) {
                currentRelease.countDown(); decodeRelease.countDown(); workRelease.countDown()
                if (this::scenario.isInitialized) scenario.close()
                controlThread.quitSafely(); decoderThread.quitSafely()
                controlThread.join(3000); decoderThread.join(3000)
                throw failure
            }
        }
        private fun controlledDictationFactory() = DictationObservedDecoderFactory { actual ->
            val model = object : TinyAsrCalls.Models {}
            val nativeSession = object : TinyAsrCalls.Session {}
            val calls = object : TinyAsrCalls {
                override fun load(asr: File, vad: File): TinyAsrCalls.Models {
                    check(asr.name == "113-asr-not-opened" && vad.name == "113-vad-not-opened"); return model
                }
                override fun newSession(models: TinyAsrCalls.Models): TinyAsrCalls.Session {
                    check(models === model); return nativeSession
                }
                override fun push(session: TinyAsrCalls.Session, pcm: ByteArray, offset: Int, byteCount: Int): ByteArray {
                    check(session === nativeSession && offset >= 0 && byteCount > 0)
                    decodedPcm.set(pcm)
                    return "[]".toByteArray().also { eventBuffers.add(it) }
                }
                override fun finish(session: TinyAsrCalls.Session): ByteArray {
                    check(session === nativeSession); decodeEntered.countDown()
                    check(decodeRelease.await(5, TimeUnit.SECONDS))
                    return "[{\"type\":\"commit\",\"words\":[{\"text\":\"найди в интернете погоду\",\"start\":0,\"end\":1}]}]"
                        .toByteArray(Charsets.UTF_8).also { eventBuffers.add(it) }
                }
                override fun closeSession(session: TinyAsrCalls.Session) { check(session === nativeSession) }
                override fun closeModels(models: TinyAsrCalls.Models) { check(models === model) }
            }
            TinyAsrDictationDecoder(calls, { _, cancelled ->
                check(!cancelled())
                TinyAsrModelFiles(File(app.cacheDir, "113-asr-not-opened"), File(app.cacheDir, "113-vad-not-opened"))
            }, actual)
        }
        fun listen() {
            scenario.onActivity { session.set(checkNotNull(cycle.startFromVisibleUi(it, selection))) }
            eventually { main { cycle.legacyWakeCoordinator.snapshot().phase } == WakeServiceSessionPolicy.Phase.LISTENING }
        }
        fun <T> main(action: () -> T): T = lane(mainHandler, action)
        fun drain() { repeat(4) { lane(AudioRuntime.handler) {}; lane(decoder) {}; lane(control) {}; main {} } }
        override fun close() {
            currentRelease.countDown(); decodeRelease.countDown(); workRelease.countDown()
            try {
                main { session.get()?.let { cycle.stop(it, ServiceVoiceStop.UI) } }; drain()
                assertFalse("Actual own cleanup before thread quit", AudioRuntime.isBusy()); assertFalse(InferenceRuntime.isBusy())
            } finally {
                scenario.close(); controlThread.quitSafely(); decoderThread.quitSafely()
                controlThread.join(3000); decoderThread.join(3000)
                assertFalse(controlThread.isAlive); assertFalse(decoderThread.isAlive)
            }
        }
    }
    private class Host(private val app: Application, private val allowPrompt: Boolean) : ServiceVoiceServiceHost {
        val promotions = AtomicInteger(); val stops = AtomicInteger(); val playbackTypes = AtomicInteger()
        private val held = AtomicBoolean()
        private var snapshot = AudioDiagnosticService.Snapshot("controlled")
        override fun promote(stopId: Long) { check(stopId > 0); promotions.incrementAndGet() }
        override fun addMediaPlaybackType() {
            check(allowPrompt) { "No output phase" }
            check(promotions.get() == 1 && stops.get() == 0) { "Playback requires same accepted live host" }
            check(playbackTypes.incrementAndGet() == 1) { "Only one expected neutral-prompt type addition" }
        }
        override fun permissionsGranted() = listOf(Manifest.permission.RECORD_AUDIO,
            Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
            .all { app.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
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
    private class PromptDriver(private val effects: AtomicInteger,
        private val text: AtomicReference<String>, private val sent: CountDownLatch) : FullSpeechCommitDriver {
        private val chosen = VoiceDescriptor("113-controlled-installed-ru", "ru", "RU", false, true)
        private lateinit var listener: SpeechDriver.Listener
        private lateinit var session: FullSpeechSession
        private lateinit var hook: FullSpeechCommitHook
        private var routed = false
        override fun installFullSpeechCommit(session: FullSpeechSession, commit: FullSpeechCommitHook) {
            this.session = session; hook = commit
        }
        override fun initialize(listener: SpeechDriver.Listener) { this.listener = listener; listener.onInitialized(null) }
        override fun configureRoute(deviceId: Int): Boolean {
            routed = deviceId == WakeAssemblyFixture.OUTPUT; return routed
        }
        override fun routeMatches() = routed
        override fun maxTextLength() = 512
        override fun speak(message: SpeechMessage, utteranceId: String): Boolean = error("Generic path forbidden")
        override fun speakText(chunk: String, utteranceId: String): Boolean = FullSpeechVoiceBoundary.send(
            chosen, { routed }, { chosen }, { listOf(chosen) }, {
                if (!hook.beforeSpeak(session, chunk, utteranceId)) return@send false
                effects.incrementAndGet(); text.set(chunk); listener.onStarted(utteranceId); sent.countDown(); true
            }, { routed }, { routed })
        override fun stop() = true
        override fun shutdown() = true
        override fun releaseRoute(): Boolean { routed = false; return true }
    }
    companion object {
        private fun await(latch: CountDownLatch) = assertTrue("Actual source checkpoint", latch.await(5, TimeUnit.SECONDS))
        private fun <T> lane(handler: Handler, action: () -> T): T {
            if (Looper.myLooper() === handler.looper) return action()
            val task = FutureTask(action); check(handler.post(task)); return task.get(5, TimeUnit.SECONDS)
        }
        private fun eventually(predicate: () -> Boolean) {
            val deadline = SystemClock.elapsedRealtime() + 5000
            while (!predicate() && SystemClock.elapsedRealtime() < deadline) Thread.sleep(10)
            assertTrue("Finite actual condition", predicate())
        }
    }
}
