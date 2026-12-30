package com.samantha.assistant

import android.Manifest
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.pm.PackageManager
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.*
import com.samantha.core.*
import com.samantha.core.OwnerAllocation
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Independent S89/P89 oracles using existing synthetic boundaries, never capture/JNI. */
@RunWith(AndroidJUnit4::class)
class UnifiedVoiceIndependentTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val repository get() = AndroidMemoryStorage(context).repository()
    private val tokens = AtomicLong(890_000)
    private val permissions = listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
    private class Engine(block: Boolean = false) : LocalLlmCoordinator.Engine {
        val calls = AtomicInteger(); val prompt = AtomicReference<ByteArray>()
        val callback = AtomicReference<(ByteArray) -> Unit>(); val generated = CountDownLatch(1)
        val release = CountDownLatch(if (block) 1 else 0)
        override fun create() = 1L
        override fun load(handle: Long, path: String) = true
        override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
            this.prompt.set(prompt.copyOf()); this.callback.set(callback); calls.incrementAndGet()
            callback(ANSWER.toByteArray()); generated.countDown(); check(release.await(15, TimeUnit.SECONDS)); return 0
        }
        override fun cancel(handle: Long) { release.countDown() }
        override fun close(handle: Long) {}
    }
    private class Fixture(val engine: Engine, val coordinator: LocalLlmCoordinator) : AutoCloseable {
        override fun close() {
            coordinator.cancel(); engine.release.countDown(); coordinator.workerBarrierForTests()
            LocalLlmCoordinator.setForTests(null); coordinator.shutdownForTests()
        }
    }
    private fun fixture(block: Boolean = false): Fixture {
        val bytes = byteArrayOf(8, 9, 0)
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val store = LocalModelStore(File(context.noBackupFilesDir, "independent89-model"), LocalModelStore.Spec(bytes.size.toLong(), hash))
        store.install(bytes.inputStream(), null) { false }
        val engine = Engine(block)
        val coordinator = LocalLlmCoordinator(context.applicationContext as Application, store, { engine })
        LocalLlmCoordinator.setForTests(coordinator); return Fixture(engine, coordinator)
    }
    private fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)
    private fun until(predicate: () -> Boolean) {
        assertTrue("Bounded independent89 checkpoint", device.wait(object : Condition<UiDevice, Boolean> {
            override fun apply(device: UiDevice) = predicate()
        }, 15_000))
    }
    private fun grant() { permissions.forEach { instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it) } }
    private fun click(host: VoiceInputActivity, id: Int) = main { host.findViewById<Button>(id).performClick() }
    private fun memory(host: VoiceInputActivity) = main {
        assertNotNull(host.findViewById<View>(R.id.voice_command_argument)); assertNull(host.findViewById<View>(R.id.voice_question_input))
        selectedText(host, false)
    }
    private fun question(host: VoiceInputActivity) = main {
        assertNotNull(host.findViewById<View>(R.id.voice_question_input)); assertNull(host.findViewById<View>(R.id.voice_command_argument))
        selectedText(host, true)
    }
    private fun selectedText(host: VoiceInputActivity, question: Boolean) {
        val selected = host.getString(if (question) R.string.voice_route_question_label else R.string.voice_route_memory_label)
        val other = host.getString(if (question) R.string.voice_route_memory_label else R.string.voice_route_question_label)
        assertEquals(host.getString(R.string.voice_route_selected, selected),
            host.findViewById<Button>(if (question) R.id.voice_route_question else R.id.voice_route_memory).text.toString())
        assertEquals(other,
            host.findViewById<Button>(if (question) R.id.voice_route_memory else R.id.voice_route_question).text.toString())
        val description = host.findViewById<TextView>(R.id.voice_route_status).text.toString()
        assertTrue("Textual mode and explanation", description.startsWith("$selected. ") && description.length > selected.length + 2)
    }
    private data class Proposal(val owner: DictationSession, val value: DictationProposal)
    private fun propose(host: VoiceInputActivity, text: String): Proposal {
        lateinit var result: Proposal
        main {
            val source = DictationSession(tokens.incrementAndGet()) { 0L }; host.bindSession(source)
            assertTrue(source.confirmRoute(source.token)); assertTrue(source.append(source.token, shortArrayOf(13, -21), 2))
            assertTrue(source.finishCapture(source.token)); val pcm = checkNotNull(source.captureReleased(source.token, true))
            try {
                val value = checkNotNull(source.complete(source.token, text)); result = Proposal(source, value); host.showProposal(source, value)
            } finally { pcm.bytes.fill(0) }
        }; return result
    }
    private fun textIs(host: VoiceInputActivity, id: Int, expected: String) = until {
        var matches = false; main { matches = host.findViewById<TextView>(id)?.text?.toString() == expected }; matches
    }
    private fun emptyQuestion(host: VoiceInputActivity) = main {
        assertEquals("", host.findViewById<EditText>(R.id.voice_question_input).text.toString())
        assertEquals("", host.findViewById<TextView>(R.id.voice_question_answer).text.toString())
        assertFalse(host.findViewById<Button>(R.id.voice_question_ask).isEnabled)
    }
    private fun noCapture() { assertFalse(AudioDiagnosticService.snapshot.running); assertFalse(DictationCoordinator.isBusy()) }
    private class Driver : SpeechDriver {
        lateinit var events: SpeechDriver.Listener
        val chunks = CopyOnWriteArrayList<String>(); val utterance = AtomicReference<String>()
        val started = CountDownLatch(1); val released = CountDownLatch(1)
        val stops = AtomicInteger(); val shutdowns = AtomicInteger()
        override fun initialize(listener: SpeechDriver.Listener) { events = listener; listener.onInitialized(null) }
        override fun configureRoute(deviceId: Int) = deviceId == 8901
        override fun routeMatches() = true
        override fun maxTextLength() = 512
        override fun speak(message: SpeechMessage, utteranceId: String): Boolean = error("No implicit generic speech")
        override fun speakText(chunk: String, utteranceId: String): Boolean {
            chunks.add(chunk); utterance.set(utteranceId); events.onStarted(utteranceId); started.countDown(); return true
        }
        override fun stop(): Boolean { stops.incrementAndGet(); return true }
        override fun shutdown(): Boolean { shutdowns.incrementAndGet(); return true }
        override fun releaseRoute(): Boolean { released.countDown(); return true }
    }
    private fun consent(host: VoiceInputActivity) {
        main { host.findViewById<Spinner>(R.id.full_speech_headsets).setSelection(1) }
        UiTestViewport.reveal(R.id.full_speech_read)
        until { var ready = false; main { ready = host.findViewById<Button>(R.id.full_speech_read).isEnabled }; ready }
        click(host, R.id.full_speech_read)
        until { device.hasObject(By.res(context.packageName, "full_speech_consent_confirm")) }
    }
    private fun resetSpeech() {
        FullSpeechEnvironment.factory = null; FullSpeechEnvironment.headsetReader = null
        FullSpeechEnvironment.permissionReader = null; FullSpeechEnvironment.unlockedReader = null
        FullSpeechEnvironment.consentObserver = null
    }
    private fun finishReached() = main {
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        listOf(Stage.RESUMED, Stage.STARTED, Stage.STOPPED, Stage.CREATED, Stage.PAUSED)
            .flatMap { monitor.getActivitiesInStage(it).toList() }.distinct()
            .filterIsInstance<VoiceInputActivity>().forEach { it.finish() }
    }

    @Test fun launcherMemoryQuestionConsentAndStopAreOneSameHostJourney() {
        assertTrue(repository.all().isEmpty())
        permissions.forEach { assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(it)) }
        val driver = Driver(); val factories = AtomicInteger(); val generic = AtomicInteger()
        var reachedHost: VoiceInputActivity? = null
        var originalSpeech: (() -> SpeechDriver)? = null
        var primary: Throwable? = null
        fixture(block = true).use { f ->
            FullSpeechEnvironment.headsetReader = { listOf(FullSpeechHeadset(8901, "Synthetic USB 89", false)) }
            FullSpeechEnvironment.factory = { factories.incrementAndGet(); driver }
            val launcher = checkNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
            assertEquals(HomeActivity::class.java.name, launcher.component?.className)
            try {
                ActivityScenario.launch<HomeActivity>(launcher).use {
                    UiTestViewport.reveal(R.id.shell_say_button)
                    checkNotNull(device.findObject(By.res(context.packageName, "shell_say_button"))).click()
                    var reached: VoiceInputActivity? = null
                    until {
                        main { reached = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                            .filterIsInstance<VoiceInputActivity>().singleOrNull() }; reached != null
                    }
                    val host = checkNotNull(reached); reachedHost = host; memory(host); noCapture()
                    main {
                        assertFalse(host.findViewById<Button>(R.id.voice_start_button).isEnabled)
                        assertTrue(host.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                        originalSpeech = host.speechFactory
                        host.speechFactory = { generic.incrementAndGet(); error("No implicit generic speech") }
                    }
                    assertFalse(device.hasObject(By.pkg("com.android.permissioncontroller")))
                    assertFalse(device.hasObject(By.pkg("com.google.android.permissioncontroller")))
                    assertEquals(0, f.engine.calls.get()); assertEquals(0, factories.get())
                    grant(); click(host, R.id.voice_refresh_button)
                    val save = propose(host, "Запомни: $NOTE")
                    assertTrue(repository.all().isEmpty())
                    assertFalse(File(context.noBackupFilesDir, AndroidMemoryStorage.FILE_NAME).exists())
                    main {
                        val confirm = host.findViewById<Button>(R.id.voice_command_confirm)
                        assertTrue(confirm.isEnabled); confirm.performClick(); confirm.performClick(); host.showProposal(save.owner, save.value)
                    }
                    textIs(host, R.id.voice_command_status, context.getString(R.string.voice_command_saved))
                    val saved = repository.all(); assertEquals(1, saved.size); assertEquals(NOTE, saved.single().text)
                    val search = propose(host, "Моя память: $MARKER"); click(host, R.id.voice_command_confirm)
                    textIs(host, R.id.voice_command_status, context.getString(R.string.voice_command_count, 1))
                    lateinit var oldMemoryConfirm: Button
                    main {
                        val results = host.findViewById<LinearLayout>(R.id.voice_command_results)
                        assertEquals(1, results.childCount); assertEquals(NOTE, (results.getChildAt(0) as TextView).text.toString())
                        oldMemoryConfirm = host.findViewById(R.id.voice_command_confirm)
                    }
                    until { !VoiceMemoryActions.isWorkerBusy() }
                    click(host, R.id.voice_route_question); question(host)
                    main { oldMemoryConfirm.performClick(); host.showProposal(search.owner, search.value) }
                    emptyQuestion(host); assertEquals(saved, repository.all())
                    val ask = propose(host, "Синтетический вопрос 89")
                    main {
                        host.findViewById<EditText>(R.id.voice_question_input).setText(EDITED)
                        val send = host.findViewById<Button>(R.id.voice_question_ask)
                        send.performClick(); send.performClick(); host.showProposal(ask.owner, ask.value)
                    }
                    assertTrue(f.engine.generated.await(5, TimeUnit.SECONDS))
                    click(host, R.id.voice_route_memory); question(host)
                    assertTrue(f.coordinator.snapshot().busy); assertEquals(1, f.engine.calls.get())
                    click(host, R.id.voice_route_question); question(host)
                    f.engine.release.countDown(); until { !f.coordinator.snapshot().busy }
                    textIs(host, R.id.voice_question_answer, ANSWER)
                    assertEquals(1, f.engine.calls.get()); assertArrayEquals(LocalAnswerPolicy.prompt(EDITED), f.engine.prompt.get())
                    assertEquals(saved, repository.all()); assertEquals(0, factories.get()); assertEquals(0, generic.get())
                    consent(host); assertEquals(0, factories.get()); click(host, R.id.full_speech_consent_cancel)
                    assertEquals(0, factories.get()); consent(host); click(host, R.id.full_speech_consent_confirm)
                    assertTrue(driver.started.await(5, TimeUnit.SECONDS)); assertEquals(1, factories.get())
                    assertEquals(ANSWER, driver.chunks.joinToString(""))
                    click(host, R.id.voice_route_memory); question(host); assertEquals(1, factories.get())
                    click(host, R.id.voice_cancel_button)
                    assertTrue(driver.released.await(5, TimeUnit.SECONDS)); until { !AudioRuntime.isBusy() }; emptyQuestion(host)
                    assertTrue(driver.stops.get() >= 1); assertEquals(1, driver.shutdowns.get())
                    driver.events.onDone(checkNotNull(driver.utterance.get()))
                    f.engine.callback.get().invoke("Late synthetic output".toByteArray())
                    main { host.showProposal(ask.owner, ask.value) }
                    emptyQuestion(host); assertEquals(1, factories.get()); assertEquals(saved, repository.all())
                    click(host, R.id.voice_route_memory); memory(host); noCapture()
                    assertEquals(1, f.engine.calls.get()); assertEquals(0, generic.get())
                    main { assertSame(host, ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                        .filterIsInstance<VoiceInputActivity>().single()) }
                }
            } catch (problem: Throwable) { primary = problem; throw problem }
            finally {
                try {
                    main { originalSpeech?.let { reachedHost?.speechFactory = it } }
                    finishReached(); until { !AudioRuntime.isBusy() }
                } catch (cleanup: Throwable) {
                    if (primary == null) throw cleanup else primary!!.addSuppressed(cleanup)
                } finally { resetSpeech() }
            }
        }
    }

    @Test fun reservationPendingCleanupAndOwnedLeasesSynchronouslyRejectRouteChange() {
        grant()
        fixture().use { f -> ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            lateinit var host: VoiceInputActivity; scenario.onActivity { host = it }
            val review = propose(host, "Запомни: $NOTE")
            val reservation = checkNotNull(DictationCoordinator.reserve { _, _ -> error("No capture") })
            val owner = (AudioRuntime.nextOwner() as? OwnerAllocation.Granted)?.owner ?: error("Unexpected Denied in audio owner test fixture")
            try {
                click(host, R.id.voice_route_question); memory(host); textIs(host, R.id.voice_command_argument, NOTE)
                assertTrue(DictationCoordinator.captureEnqueued(reservation, owner)); DictationCoordinator.cancel(reservation)
                assertTrue(DictationCoordinator.isBusy()); assertTrue(InferenceRuntime.isBusy())
                click(host, R.id.voice_route_question); memory(host); textIs(host, R.id.voice_command_argument, NOTE)
                assertTrue(DictationCoordinator.captureCleanupComplete(reservation.token, owner, true))
            } finally {
                DictationCoordinator.cancel(reservation); DictationCoordinator.captureCleanupComplete(reservation.token, owner, true)
            }
            for (kind in InferenceKind.values()) {
                val lease = checkNotNull(InferenceRuntime.ownership.acquire(kind))
                try { click(host, R.id.voice_route_question); memory(host); textIs(host, R.id.voice_command_argument, NOTE) }
                finally { assertTrue(InferenceRuntime.ownership.complete(lease, true)) }
            }
            for (kind in AudioKind.values()) {
                val token = (AudioRuntime.nextOwner() as? OwnerAllocation.Granted)?.owner ?: error("Unexpected Denied in audio owner test fixture"); assertTrue(AudioRuntime.ownership.acquire(token, kind))
                try { click(host, R.id.voice_route_question); memory(host); textIs(host, R.id.voice_command_argument, NOTE) }
                finally { assertTrue(AudioRuntime.ownership.completeCleanup(token, true)) }
            }
            click(host, R.id.voice_route_question); question(host); emptyQuestion(host)
            main { host.showProposal(review.owner, review.value) }; emptyQuestion(host)
            assertEquals(0, f.engine.calls.get()); assertTrue(repository.all().isEmpty()); noCapture()
        } }
    }

    @Test fun detachedQuestionStopCannotCancelNewMemoryOwnerAndSameModeIsNoOp() {
        grant()
        fixture().use { f -> ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            lateinit var host: VoiceInputActivity; scenario.onActivity { host = it }
            val first = propose(host, "Запомни: $NOTE")
            click(host, R.id.voice_route_memory); textIs(host, R.id.voice_command_argument, NOTE)
            assertTrue(first.owner.canPresent(first.owner.token)); click(host, R.id.voice_route_question); question(host)
            val old = propose(host, "Синтетический вопрос 89")
            lateinit var heldStop: Button; lateinit var heldAsk: Button
            main { heldStop = host.findViewById(R.id.voice_question_stop); heldAsk = host.findViewById(R.id.voice_question_ask) }
            click(host, R.id.voice_route_question); textIs(host, R.id.voice_question_input, "Синтетический вопрос 89")
            assertTrue(old.owner.canPresent(old.owner.token)); click(host, R.id.voice_route_memory); memory(host)
            val current = propose(host, "Запомни: $NOTE")
            main { heldStop.performClick(); heldAsk.performClick(); host.showProposal(old.owner, old.value) }
            textIs(host, R.id.voice_command_argument, NOTE)
            assertTrue(current.owner.canPresent(current.owner.token)); assertEquals(0, f.engine.calls.get())
            assertTrue(repository.all().isEmpty()); noCapture()
        } }
    }

    @Test fun inactiveAndModalHeldSelectorsHaveNoDeferredSwitch() {
        grant(); val driver = Driver(); val factories = AtomicInteger()
        fixture().use { f ->
            FullSpeechEnvironment.headsetReader = { listOf(FullSpeechHeadset(8901, "Synthetic USB 89", false)) }
            FullSpeechEnvironment.factory = { factories.incrementAndGet(); driver }
            try { ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
                lateinit var host: VoiceInputActivity; lateinit var held: Button
                scenario.onActivity { host = it; held = it.findViewById(R.id.voice_route_question) }
                scenario.moveToState(Lifecycle.State.CREATED); main { held.performClick() }; memory(host)
                scenario.moveToState(Lifecycle.State.RESUMED); memory(host)
                click(host, R.id.voice_route_question); question(host); propose(host, EDITED)
                click(host, R.id.voice_question_ask); assertTrue(f.engine.generated.await(5, TimeUnit.SECONDS))
                until { !f.coordinator.snapshot().busy }; textIs(host, R.id.voice_question_answer, ANSWER)
                main { held = host.findViewById(R.id.voice_route_memory) }; consent(host); main { held.performClick() }
                assertTrue(device.hasObject(By.res(context.packageName, "full_speech_consent_confirm")))
                assertEquals(0, factories.get()); assertTrue(driver.chunks.isEmpty())
                click(host, R.id.full_speech_consent_cancel); question(host)
                assertEquals(0, factories.get()); assertEquals(1, f.engine.calls.get())
                click(host, R.id.voice_route_memory); memory(host); noCapture()
            } } finally { until { !AudioRuntime.isBusy() }; resetSpeech() }
        }
    }

    @Test fun audioQuarantineRejectsRouteWithoutForceReleaseOrGateReplacement() {
        fixture().use { f -> ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            lateinit var host: VoiceInputActivity; scenario.onActivity { host = it }
            val owner = (AudioRuntime.nextOwner() as? OwnerAllocation.Granted)?.owner ?: error("Unexpected Denied in audio owner test fixture"); assertTrue(AudioRuntime.ownership.acquire(owner, AudioKind.DIAGNOSTIC))
            assertFalse(AudioRuntime.ownership.completeCleanup(owner, false))
            click(host, R.id.voice_route_question); memory(host)
            assertTrue(AudioRuntime.ownership.snapshot.quarantined); assertTrue(AudioRuntime.ownership.owns(owner))
            assertEquals(0, f.engine.calls.get()); assertTrue(repository.all().isEmpty())
        } }
        // Deliberate sticky quarantine ends with this Orchestrator process; never reset it.
    }

    @Test fun inferenceQuarantineRejectsRouteWithoutResettingProcessAuthority() {
        fixture().use { f -> ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            lateinit var host: VoiceInputActivity; scenario.onActivity { host = it }
            val gate = InferenceRuntime.ownership; val lease = checkNotNull(gate.acquire(InferenceKind.DICTATION))
            assertFalse(gate.complete(lease, false)); click(host, R.id.voice_route_question); memory(host)
            assertSame(gate, InferenceRuntime.ownership); assertTrue(gate.snapshot.quarantined)
            assertEquals(0, f.engine.calls.get()); assertTrue(repository.all().isEmpty())
        } }
    }

    @Test fun permissionPressureAndStoppedHostRevokeBothRoutesWithoutRestoration() {
        grant()
        fixture().use { f -> ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            lateinit var host: VoiceInputActivity; scenario.onActivity { host = it }
            for (route in listOf(R.id.voice_route_memory, R.id.voice_route_question)) {
                click(host, route)
                val questionRoute = route == R.id.voice_route_question
                val privateId = if (questionRoute) R.id.voice_question_input else R.id.voice_command_argument
                val proposalText = if (questionRoute) EDITED else "Запомни: $NOTE"
                val denied = AtomicBoolean(); lateinit var original: (String) -> Int
                main { original = host.permissionReader; host.permissionReader = { if (denied.get()) PackageManager.PERMISSION_DENIED else original(it) } }
                try {
                    var old = propose(host, proposalText); denied.set(true); textIs(host, privateId, "")
                    main { host.showProposal(old.owner, old.value) }; textIs(host, privateId, "")
                    denied.set(false); propose(host, proposalText)
                    val afterLocalPressure = if (questionRoute) "" else NOTE
                    main {
                        val observation = MemoryResourceProbe.controlledPressureBegin(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
                        host.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
                        MemoryResourceProbe.controlledPressureEnd(observation, ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
                    }
                    textIs(host, privateId, afterLocalPressure)
                    propose(host, proposalText)
                    main {
                        val observation = MemoryResourceProbe.controlledPressureBegin(null)
                        host.onLowMemory(); MemoryResourceProbe.controlledPressureEnd(observation, null)
                    }
                    textIs(host, privateId, afterLocalPressure)
                    old = propose(host, proposalText)
                    scenario.moveToState(Lifecycle.State.CREATED); scenario.moveToState(Lifecycle.State.RESUMED)
                    main { host.showProposal(old.owner, old.value) }; textIs(host, privateId, "")
                } finally { main { host.permissionReader = original } }
            }
            propose(host, EDITED); scenario.recreate(); scenario.onActivity { host = it }
            memory(host); textIs(host, R.id.voice_command_argument, "")
            main { assertTrue(host.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0) }
            assertEquals(0, f.engine.calls.get()); assertTrue(repository.all().isEmpty()); noCapture()
        } }
    }

    @Test fun currentRoutePressureMatrixSurvivesRoundTripAndDirectQuestionEntry() {
        grant()
        fixture().use { f ->
            val app = context.applicationContext as SamanthaApplication
            val low = ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
            for (directQuestion in listOf(false, true)) {
                val entry = android.content.Intent(context, VoiceInputActivity::class.java)
                    .putExtra(VoiceInputActivity.EXTRA_LOCAL_QUESTION, directQuestion)
                ActivityScenario.launch<VoiceInputActivity>(entry).use { scenario ->
                    lateinit var host: VoiceInputActivity; scenario.onActivity { host = it }
                    val routes = if (directQuestion) listOf(true, false) else listOf(false, true, false)
                    for (questionRoute in routes) {
                        click(host, if (questionRoute) R.id.voice_route_question else R.id.voice_route_memory)
                        if (questionRoute) question(host) else memory(host)
                        for (global in listOf(false, true)) for (level in listOf<Int?>(low - 1, low, low + 1, null)) {
                            click(host, R.id.voice_cancel_button)
                            val source = checkNotNull(DictationCoordinator.reserve { _, _ -> error("No capture in pressure matrix") })
                            try {
                                main {
                                    host.bindSession(source)
                                    assertEquals(DictationPhase.CONNECTING, source.snapshot.phase)
                                    assertTrue(host.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                                    val observation = MemoryResourceProbe.controlledPressureBegin(level)
                                    if (global) {
                                        if (level == null) app.onLowMemory() else app.onTrimMemory(level)
                                    } else {
                                        if (level == null) host.onLowMemory() else host.onTrimMemory(level)
                                    }
                                    MemoryResourceProbe.controlledPressureEnd(observation, level)
                                    val cancels = (level == null || level >= low) && (global || questionRoute)
                                    assertEquals("Current route pressure matrix", if (cancels) DictationPhase.CANCELLED
                                        else DictationPhase.CONNECTING, source.snapshot.phase)
                                    assertTrue(host.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                                }
                            } finally {
                                DictationCoordinator.cancel(source)
                                click(host, R.id.voice_cancel_button)
                            }
                            noCapture(); assertFalse(InferenceRuntime.isBusy()); assertEquals(0, f.engine.calls.get())
                            assertTrue(repository.all().isEmpty())
                        }
                    }
                }
            }
        }
    }

    @Test fun passiveSwitchAndUnsupportedMemoryCommandsNeverStartLocalInference() {
        fixture().use { f -> ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            lateinit var host: VoiceInputActivity; scenario.onActivity { host = it }
            permissions.forEach { assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(it)) }
            click(host, R.id.voice_route_question); question(host); click(host, R.id.voice_route_memory); memory(host)
            until {
                var measured = false
                main { measured = listOf(R.id.voice_route_memory, R.id.voice_route_question).all { id ->
                    val button = host.findViewById<Button>(id)
                    button.width >= UiStyle.dp(host, 48) && button.height >= UiStyle.dp(host, 48)
                } }
                measured
            }
            main {
                assertEquals(host.getString(R.string.voice_route_description,
                    host.getString(R.string.voice_route_memory_label), host.getString(R.string.voice_route_ready)),
                    host.findViewById<TextView>(R.id.voice_route_status).text.toString())
            }
            permissions.forEach { assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(it)) }
            assertEquals(0, f.engine.calls.get()); noCapture(); grant()
            for (text in listOf("Неизвестная команда 89", "Запомни", "Найди в интернете: синтетический запрос")) {
                propose(host, text); memory(host)
                main { host.findViewById<Button>(R.id.voice_command_confirm).performClick() }
                assertEquals(0, f.engine.calls.get()); assertTrue(repository.all().isEmpty())
            }
            propose(host, "Стоп"); textIs(host, R.id.voice_command_argument, "")
            assertEquals(0, f.engine.calls.get()); noCapture()
        } }
    }

    companion object {
        private const val MARKER = "саманта89маркер"
        private const val NOTE = "Купить чай саманта89маркер."
        private const val EDITED = "Запомни: синтетический вопрос 89"
        private const val ANSWER = "Синтетический локальный ответ 89"
    }
}
