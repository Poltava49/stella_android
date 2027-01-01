package com.samantha.assistant

import android.Manifest
import android.app.Application
import android.app.Activity
import android.app.KeyguardManager
import android.content.pm.PackageManager
import android.content.Context
import android.media.AudioManager
import android.os.*
import androidx.lifecycle.Lifecycle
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

/** Fresh process per selector. Actual private cycle/UI/storage issuers; only external leaves controlled. */
@RunWith(AndroidJUnit4::class)
class ServiceMemoryUiRoutingIndependentTest {
    @Before fun grantDeclaredPermissionsThroughPlatform() {
        val i = InstrumentationRegistry.getInstrumentation()
        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS).forEach {
            i.uiAutomation.grantRuntimePermission(i.targetContext.packageName, it)
            assertEquals(PackageManager.PERMISSION_GRANTED, i.targetContext.checkSelfPermission(it))
        }
    }
    @Test(timeout = 60000) fun MV01SaveNeedsActualReviewButtonAndCommitsOnlyOnce() = Fixture("запомни запись116").use { f ->
        f.command(); assertEquals(ServiceMemoryOperation.SAVE, f.request.get().operation)
        assertEquals("запись116", f.request.get().readArgument())
        assertEquals(0, f.jobs.get()); assertTrue("Before explicit Save no persisted namespace", f.storeRoot.listFiles().orEmpty().isEmpty())
        assertEquals(0, f.results.get()); assertEquals(0, f.factories.get())
        f.scenario.onActivity { activity ->
            val button = activity.findViewById<android.widget.Button>(R.id.voice_command_confirm)
            assertTrue(button.isEnabled); button.performClick(); button.performClick()
        }
        eventually { f.results.get() == 1 }
        assertEquals(1, f.repository.all().size); assertEquals("запись116", f.repository.all().single().text)
        f.main { assertTrue(texts(f.layout).contains(f.app.getString(R.string.voice_command_saved))) }
        f.drain(); assertEquals(1, f.jobs.get()); assertEquals(1, f.results.get()); assertEquals(0, f.factories.get())
        assertEquals(1, f.host.promotions.get()); assertEquals(1, f.starts.get())
    }
    @Test(timeout = 60000) fun MV07SearchRendersBothWithoutAutomaticFirstSelection() = Fixture("моя память", listOf(A, B)).use { f ->
        f.command(); assertEquals(ServiceMemoryOperation.SEARCH, f.request.get().operation)
        assertEquals(0, f.results.get()); f.confirm(); eventually { f.results.get() == 1 }
        f.main { assertTrue(buttons(f.layout).any { it.text.toString() == A.text }); assertTrue(buttons(f.layout).any { it.text.toString() == B.text }) }
        assertEquals(0, f.selected.get()); assertNull(f.readRegistration.get()); assertEquals(0, f.factories.get())
        assertNull(f.main { f.memoryUi.readSelection(f.uiRegistration.get()) })
    }
    @Test(timeout = 60000) fun MV03ReviewCancelNeverCreatesStorageOrReadWork() = Fixture("запомни отмена116").use { f ->
        f.command(); f.cancel(); eventually { !f.main { f.cycle.snapshot().busy } }
        assertEquals(0, f.jobs.get()); assertTrue(f.storeRoot.listFiles().orEmpty().isEmpty()); assertEquals(0, f.results.get())
        assertNull(f.request.get().readArgument()); assertEquals(0, f.factories.get()); assertFalse(MemoryCommandWorker.isBusy())
        f.main { assertEquals(0, f.layout.childCount) }
    }
    @Test(timeout = 60000) fun MV08SelectThenNegative049NeverStartsSpeechAndSettlesAddressedRead() = Fixture("моя память", listOf(A, B)).use { f ->
        f.command(); f.confirm(); eventually { f.results.get() == 1 }; f.select(A)
        eventually { f.readRegistration.get() != null }; assertEquals(1, f.selected.get()); assertEquals(0, f.factories.get())
        f.read()
        f.scenario.onActivity { activity ->
            assertNotNull(activity.findViewById<android.view.View>(R.id.full_speech_consent_panel))
            activity.findViewById<android.widget.Button>(R.id.full_speech_consent_cancel).performClick()
        }
        eventually { !f.main { f.cycle.snapshot().busy } }
        assertEquals(0, f.factories.get()); assertNull(f.actualSpeech.get())
        assertFalse(AudioRuntime.isBusy()); assertFalse(InferenceRuntime.isBusy()); assertEquals(listOf(A, B), f.repository.all())
    }
    @Test(timeout = 60000) fun MV08Positive049CreatesActualWorkOnlyAfterSelectedNoteAndConsent() = Fixture("моя память", listOf(A, B)).use { f ->
        f.command(); f.confirm(); eventually { f.results.get() == 1 }; f.select(B)
        eventually { f.readRegistration.get() != null }; f.read(); assertEquals(0, f.factories.get())
        f.scenario.onActivity { it.findViewById<android.widget.Button>(R.id.full_speech_consent_confirm).performClick() }
        eventually { f.factories.get() == 1 }; eventually { f.actualSpeech.get() != null }
        // Actual049 Work proved only. No own-mode driver observation is manufactured;
        // full route/speak/chunk acceptance remains OPEN rather than treating refusal as speech PASS.
        eventually { !AudioRuntime.isBusy() }; assertEquals(1, f.factories.get()); assertEquals(listOf(A, B), f.repository.all())
    }
    @Test(timeout = 60000) fun MV17StopBefore049StartSettlesWithoutSessionAndRejectsRetainedPositive() = Fixture("моя память", listOf(A, B)).use { f ->
        f.command(); f.confirm(); eventually { f.results.get() == 1 }; f.select(A)
        eventually { f.readRegistration.get() != null }; f.read()
        var retained: android.widget.Button? = null
        f.scenario.onActivity { retained = it.findViewById(R.id.full_speech_consent_confirm) }
        assertNotNull(retained); assertEquals(0, f.factories.get())
        f.main { f.cycle.stop(checkNotNull(f.session.get()), ServiceVoiceStop.UI) }
        eventually { !f.main { f.cycle.snapshot().busy } }
        f.main { retained!!.performClick() }; f.drain()
        assertEquals(0, f.factories.get()); assertNull(f.actualSpeech.get())
        assertFalse(AudioRuntime.isBusy()); assertFalse(InferenceRuntime.isBusy()); assertFalse(RuntimeAdmission.isQuarantined())
        assertEquals(listOf(A, B), f.repository.all())
    }
    @Test(timeout = 60000) fun MV11ActualPauseRevokesReviewAndRetainedButtonCannotWriteOnResume() = Fixture("запомни скрыто116").use { f ->
        f.command(); var retained: android.widget.Button? = null
        f.scenario.onActivity { retained = it.findViewById(R.id.voice_command_confirm) }
        f.scenario.moveToState(Lifecycle.State.STARTED); eventually { !f.main { f.cycle.snapshot().busy } }
        f.main { retained!!.performClick() }; f.scenario.moveToState(Lifecycle.State.RESUMED); f.drain()
        assertEquals(0, f.jobs.get()); assertTrue(f.storeRoot.listFiles().orEmpty().isEmpty()); assertEquals(0, f.results.get())
        assertNull(f.request.get().readArgument()); assertEquals(0, f.factories.get())
    }
    private class Fixture(private val commandText: String, notes: List<MemoryNote> = emptyList()) : AutoCloseable {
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
        val host = Host(app, true)
        val storeRoot = File(app.cacheDir, "116-ui-${java.util.UUID.randomUUID()}").apply { check(mkdir()) }
        val storageContext = object : android.content.ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getNoBackupFilesDir(): File = storeRoot
        }
        val repository = AndroidMemoryStorage(storageContext).repository()
        val uiRegistration = AtomicReference<ServiceVoiceRegistration>()
        val readRegistration = AtomicReference<ServiceVoiceRegistration>()
        val request = AtomicReference<ServiceMemoryRequest>()
        val results = AtomicInteger(); val selected = AtomicInteger(); val factories = AtomicInteger(); val jobs = AtomicInteger()
        val actualSpeech = AtomicReference<FullSpeechSession>()
        lateinit var memoryUi: AndroidServiceMemoryUiPort
        lateinit var layout: android.widget.LinearLayout
        lateinit var cycle: ServiceVoiceCycleCoordinator
        lateinit var selection: RouteSelection
        lateinit var scenario: ActivityScenario<MainActivity>
            private set
        init {
            try {
                assertFalse(RuntimeAdmission.isQuarantined()); assertFalse(AudioRuntime.isBusy()); assertFalse(InferenceRuntime.isBusy())
                decodeRelease.countDown()
                assertNull(FullSpeechEnvironment.factory); assertNull(FullSpeechEnvironment.headsetReader)
                FullSpeechEnvironment.headsetReader = { listOf(FullSpeechHeadset(WakeAssemblyFixture.OUTPUT, "controlled hardware leaf", true)) }
                FullSpeechEnvironment.factory = {
                    factories.incrementAndGet()
                    object : FullSpeechCommitDriver {
                        override fun installFullSpeechCommit(session: FullSpeechSession, commit: FullSpeechCommitHook) { actualSpeech.set(session) }
                        override fun initialize(listener: SpeechDriver.Listener) = error("No own-mode observation supplied")
                        override fun configureRoute(deviceId: Int): Boolean = error("No manufactured route readiness")
                        override fun routeMatches() = false
                        override fun speak(message: SpeechMessage, utteranceId: String): Boolean = error("No generic speech")
                        override fun stop() = true
                        override fun shutdown() = true
                        override fun releaseRoute() = true
                    }
                }
                notes.forEach(repository::save)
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
                                return "{\"text\":\"саманта\"}"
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
                        val dictation = controlledDictationFactory()
                        val actualCapture = AndroidServiceVoiceCaptureAdapter(app, captureBackend,
                            dictation, DictationCoordinator.serviceNativeSupervisor, AudioRuntime.handler, observed)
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
                                val memoryObserver = observer as ServiceMemoryObserver
                                val memory = AndroidServiceMemoryAdapter(storageContext, memoryObserver)
                                val observedMemory = object : ServiceMemoryAdapter by memory {
                                    override fun start(registration: ServiceVoiceRegistration, request: ServiceMemoryRequest, access: ServiceMemoryAccess) {
                                        jobs.incrementAndGet(); memory.start(registration, request, access)
                                    }
                                }
                                memoryUi = AndroidServiceMemoryUiPort(memory, memoryObserver)
                                val observedUi = object : ServiceMemoryUiPort by memoryUi {
                                    override fun present(registration: ServiceVoiceRegistration, request: ServiceMemoryRequest) {
                                        uiRegistration.set(registration); this@Fixture.request.set(request); memoryUi.present(registration, request)
                                    }
                                    override fun takeAction(registration: ServiceVoiceRegistration, action: ServiceMemoryUiAction): ServiceMemoryUiRead? {
                                        val actual = memoryUi.takeAction(registration, action)
                                        if (actual?.decision == ServiceMemoryUiDecision.SELECT_NOTE) selected.incrementAndGet()
                                        return actual
                                    }
                                    override fun showResult(registration: ServiceVoiceRegistration, result: ServiceMemoryResult) { memoryUi.showResult(registration, result); results.incrementAndGet() }
                                    override fun offerRead(registration: ServiceVoiceRegistration, selection: ServiceMemorySelection, access: ServiceMemoryReadAccess) { readRegistration.set(registration); memoryUi.offerRead(registration, selection, access) }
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
                            }, speech = object : ServiceVoiceSpeechAdapter {
                                override fun readMode(registration: ServiceVoiceRegistration): ServiceVoiceOutputModeObservation? = error("No output record entered")
                                override fun prompt(registration: ServiceVoiceRegistration, prompt: ServiceVoicePrompt, selection: RouteSelection) = error("Unexpected output")
                                override fun preview(registration: ServiceVoiceRegistration, query: ServiceVoiceQuery,
                                    permit: ServiceVoiceEffectPermit, selection: RouteSelection) = error("Unexpected output")
                                override fun result(registration: ServiceVoiceRegistration, result: ServiceVoiceResult,
                                    permit: ServiceVoiceEffectPermit, selection: RouteSelection) = error("Unexpected output")
                                override fun takeCleanup(registration: ServiceVoiceRegistration): ServiceVoiceOutputResult? = error("Unexpected output read")
                                override fun stop(registration: ServiceVoiceRegistration) = error("No output record entered")
                            }, memory = observedMemory, memoryUi = observedUi)
                    }) }
                // Actual lifecycle observers above precede real Activity creation/resume/focus.
                scenario = ActivityScenario.launch(MainActivity::class.java)
                instrumentation.waitForIdleSync()
                eventually { var focused = false; scenario.onActivity { focused = it.hasWindowFocus() }; focused }
                scenario.onActivity { activity ->
                    layout = android.widget.LinearLayout(activity).apply { orientation = android.widget.LinearLayout.VERTICAL }
                    activity.findViewById<android.widget.LinearLayout>(R.id.os1_root).addView(layout)
                    memoryUi.attachVisible(activity, layout)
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
                releaseFixture(failure, stopOwnCycle = false)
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
                    return "[{\"type\":\"commit\",\"words\":[{\"text\":${org.json.JSONObject.quote(commandText)},\"start\":0,\"end\":1}]}]"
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
        fun command() {
            listen(); leaves.bytePermits.set(1); eventually { captures.get() == 1 }; leaves.shortPermits.set(2)
            assertTrue("Actual original20s command capture", callbackDone.await(25, TimeUnit.SECONDS))
            eventually { uiRegistration.get() != null }; drain()
            assertEquals(1, host.promotions.get()); assertEquals(1, starts.get()); assertEquals(1, captures.get())
        }
        fun confirm() = scenario.onActivity { it.findViewById<android.widget.Button>(R.id.voice_command_confirm).performClick() }
        fun cancel() = scenario.onActivity { activity -> buttons(layout).single { it.text.toString() == activity.getString(R.string.memory_cancel) }.performClick() }
        fun select(note: MemoryNote) = scenario.onActivity { buttons(layout).single { it.text.toString() == note.text }.performClick() }
        fun read() = scenario.onActivity { activity ->
            activity.findViewById<android.widget.Spinner>(R.id.full_speech_headsets).setSelection(1)
            val button = activity.findViewById<android.widget.Button>(R.id.full_speech_read)
            assertTrue("Actual consent control enabled", button.isEnabled); button.performClick()
        }
        fun <T> main(action: () -> T): T = lane(mainHandler, action)
        fun drain() { repeat(4) { lane(AudioRuntime.handler) {}; lane(decoder) {}; lane(control) {}; main {} } }
        private class CleanupFailure(val primaryFailure: Throwable,
            val cleanupFailures: List<Throwable>) : RuntimeException("Fixture cleanup failed", primaryFailure)

        /** Keep every failure explicitly; no cleanup step depends on an earlier step succeeding. */
        private fun releaseFixture(primary: Throwable? = null, stopOwnCycle: Boolean) {
            val failures = mutableListOf<Throwable>()
            fun attempt(action: () -> Unit) {
                try { action() } catch (failure: Throwable) { failures.add(failure) }
            }
            attempt { currentRelease.countDown() }
            attempt { decodeRelease.countDown() }
            if (stopOwnCycle) {
                attempt { main { session.get()?.let { cycle.stop(it, ServiceVoiceStop.UI) } } }
                attempt { drain() }
                attempt { assertFalse("Actual own cleanup before thread quit", AudioRuntime.isBusy()) }
                attempt { assertFalse(InferenceRuntime.isBusy()) }
            }
            if (this::scenario.isInitialized) {
                if (this::memoryUi.isInitialized) attempt { scenario.onActivity { memoryUi.detachVisible(it) } }
                attempt { scenario.close() }
            }
            attempt { FullSpeechEnvironment.factory = null }
            attempt { FullSpeechEnvironment.headsetReader = null }
            attempt { controlThread.quitSafely() }
            attempt { decoderThread.quitSafely() }
            attempt { controlThread.join(3000) }
            attempt { decoderThread.join(3000) }
            if (stopOwnCycle) {
                attempt { assertFalse(controlThread.isAlive) }
                attempt { assertFalse(decoderThread.isAlive) }
            }
            if (primary != null) {
                if (failures.isEmpty()) throw primary
                throw CleanupFailure(primary, failures.toList())
            }
            if (failures.size == 1) throw failures.single()
            if (failures.isNotEmpty()) throw CleanupFailure(failures.first(), failures.drop(1))
        }
        override fun close() = releaseFixture(stopOwnCycle = true)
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
    companion object {
        private val A = MemoryNote("00000000-0000-4000-8000-000000000116", 2000, "запись A116")
        private val B = MemoryNote("00000000-0000-4000-8000-000000000117", 1000, "запись B116")
        private fun texts(view: android.view.View): List<String> = when (view) {
            is android.widget.TextView -> listOf(view.text.toString())
            is android.view.ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
            else -> emptyList()
        }
        private fun buttons(view: android.view.View): List<android.widget.Button> = when (view) {
            is android.widget.Button -> listOf(view)
            is android.view.ViewGroup -> (0 until view.childCount).flatMap { buttons(view.getChildAt(it)) }
            else -> emptyList()
        }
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
