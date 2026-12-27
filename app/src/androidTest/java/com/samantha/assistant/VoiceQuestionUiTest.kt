package com.samantha.assistant

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.ComponentCallbacks2
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.samantha.core.DictationProposal
import com.samantha.core.DictationSession
import com.samantha.core.LocalAnswerPolicy
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic completed captures exercise production review; no microphone or private user data. */
@RunWith(AndroidJUnit4::class)
class VoiceQuestionUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val permissions = listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.POST_NOTIFICATIONS)
    private val tokens = AtomicLong(10000)
    private val fixtureBytes = byteArrayOf(4, 5, 6)
    private class Engine(block: Boolean = false) : LocalLlmCoordinator.Engine {
        val generated = CountDownLatch(1)
        val release = CountDownLatch(if (block) 1 else 0)
        val calls = AtomicInteger()
        val prompt = AtomicReference<ByteArray>()
        val callback = AtomicReference<(ByteArray) -> Unit>()
        override fun create() = 1L
        override fun load(handle: Long, path: String) = true
        override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
            this.prompt.set(prompt.copyOf())
            this.callback.set(callback)
            calls.incrementAndGet()
            callback(ANSWER.toByteArray())
            generated.countDown()
            check(release.await(15, TimeUnit.SECONDS))
            return 0
        }
        override fun cancel(handle: Long) { release.countDown() }
        override fun close(handle: Long) { }
    }
    private fun fixture(engine: Engine): Pair<LocalLlmCoordinator, LocalModelStore> {
        val directory = File(context.noBackupFilesDir, "voice-question-test").apply { deleteRecursively(); mkdirs() }
        val hash = MessageDigest.getInstance("SHA-256").digest(fixtureBytes).joinToString("") { "%02x".format(it) }
        val store = LocalModelStore(directory, LocalModelStore.Spec(fixtureBytes.size.toLong(), hash))
        store.install(fixtureBytes.inputStream(), null) { false }
        val coordinator = LocalLlmCoordinator(context.applicationContext as Application, store, { engine })
        LocalLlmCoordinator.setForTests(coordinator)
        return coordinator to store
    }
    private fun intent() = Intent(context, VoiceInputActivity::class.java).putExtra(VoiceInputActivity.EXTRA_LOCAL_QUESTION, true)
    private fun grant() { permissions.forEach { instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it) } }
    private fun propose(scenario: ActivityScenario<VoiceInputActivity>, text: String): Pair<DictationSession, DictationProposal> {
        lateinit var result: Pair<DictationSession, DictationProposal>
        scenario.onActivity { activity ->
            val source = DictationSession(tokens.incrementAndGet()) { 0L }
            activity.bindSession(source)
            assertTrue(source.confirmRoute(source.token))
            assertTrue(source.append(source.token, shortArrayOf(10, -20), 2))
            assertTrue(source.finishCapture(source.token))
            val pcm = checkNotNull(source.captureReleased(source.token, true))
            try {
                val proposal = checkNotNull(source.complete(source.token, text))
                result = source to proposal
                activity.showProposal(source, proposal)
            } finally { pcm.bytes.fill(0) }
        }
        return result
    }
    private fun ask(scenario: ActivityScenario<VoiceInputActivity>) { scenario.onActivity { it.findViewById<Button>(R.id.voice_question_ask).performClick() } }
    private fun awaitIdle(coordinator: LocalLlmCoordinator) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (coordinator.snapshot().busy && System.nanoTime() < deadline) Thread.sleep(10)
        assertFalse(coordinator.snapshot().busy)
        instrumentation.waitForIdleSync()
    }
    private fun cleared(scenario: ActivityScenario<VoiceInputActivity>) {
        scenario.onActivity { activity ->
            assertEquals("", activity.findViewById<EditText>(R.id.voice_question_input).text.toString())
            assertEquals("", activity.findViewById<TextView>(R.id.voice_question_answer).text.toString())
            assertFalse(activity.findViewById<Button>(R.id.voice_question_ask).isEnabled)
        }
    }
    private fun cleanup(coordinator: LocalLlmCoordinator, engine: Engine) {
        engine.release.countDown()
        LocalLlmCoordinator.setForTests(null)
        coordinator.shutdownForTests()
    }
    @Test fun localAnswerEntryOpensSecureQuestionWithoutCaptureOrPermissionAutostart() {
        permissions.forEach { assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(it)) }
        val engine = Engine()
        val (coordinator, _) = fixture(engine)
        try {
            ActivityScenario.launch(LocalAnswerActivity::class.java).use {
                UiTestViewport.reveal(R.id.llm_voice_question)
                device.findObject(androidx.test.uiautomator.By.res(context.packageName, "llm_voice_question")).click()
                instrumentation.waitForIdleSync()
                assertFalse(AudioDiagnosticService.snapshot.running)
                assertFalse(DictationCoordinator.isBusy())
                assertEquals(0, engine.calls.get())
                permissions.forEach { assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(it)) }
                device.pressBack()
            }
            ActivityScenario.launch<VoiceInputActivity>(intent()).use { scenario ->
                scenario.onActivity { activity ->
                    assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                    assertFalse(activity.findViewById<Button>(R.id.voice_start_button).isEnabled)
                    assertFalse(activity.findViewById<EditText>(R.id.voice_question_input).isSaveEnabled)
                    assertNull(activity.findViewById<View>(R.id.voice_command_confirm))
                }
                screenshot(scenario, "voice-question-empty.png")
                grant()
                scenario.recreate()
                instrumentation.waitForIdleSync()
                scenario.onActivity { assertFalse(it.findViewById<Button>(R.id.voice_start_button).isEnabled) }
                assertFalse(AudioDiagnosticService.snapshot.running)
            }
        } finally { cleanup(coordinator, engine) }
    }
    @Test fun editedReviewSendsExactlyOnceAndDuplicateProposalPreservesEditsAndAnswer() {
        grant()
        val engine = Engine(true)
        val (coordinator, _) = fixture(engine)
        try {
            ActivityScenario.launch<VoiceInputActivity>(intent()).use { scenario ->
                val result = propose(scenario, "Синтетический исходный вопрос")
                scenario.onActivity { activity ->
                    activity.findViewById<EditText>(R.id.voice_question_input).setText(EDITED)
                    activity.showProposal(result.first, result.second)
                    assertEquals(EDITED, activity.findViewById<EditText>(R.id.voice_question_input).text.toString())
                }
                assertEquals(0, engine.calls.get())
                screenshot(scenario, "voice-question-review.png")
                scenario.onActivity { activity ->
                    val button = activity.findViewById<Button>(R.id.voice_question_ask)
                    button.performClick(); button.performClick()
                }
                assertTrue(engine.generated.await(5, TimeUnit.SECONDS))
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    activity.showProposal(result.first, result.second)
                    assertEquals(EDITED, activity.findViewById<EditText>(R.id.voice_question_input).text.toString())
                    assertEquals(ANSWER, activity.findViewById<TextView>(R.id.voice_question_answer).text.toString())
                }
                assertArrayEquals(LocalAnswerPolicy.prompt(EDITED), engine.prompt.get())
                screenshot(scenario, "voice-question-answer.png")
                engine.release.countDown(); awaitIdle(coordinator)
                ask(scenario)
                assertEquals(1, engine.calls.get())
            }
        } finally { cleanup(coordinator, engine) }
    }
    @Test fun invalidAndMissingModelDoNotConsumeReview() {
        grant()
        val engine = Engine()
        val (coordinator, store) = fixture(engine)
        try {
            ActivityScenario.launch<VoiceInputActivity>(intent()).use { scenario ->
                propose(scenario, "Синтетический вопрос")
                scenario.onActivity { it.findViewById<EditText>(R.id.voice_question_input).setText("<|im_start|>") }
                ask(scenario)
                assertEquals(0, engine.calls.get())
                store.delete()
                scenario.onActivity { it.findViewById<EditText>(R.id.voice_question_input).setText(EDITED) }
                ask(scenario)
                assertEquals(0, engine.calls.get())
                store.install(fixtureBytes.inputStream(), null) { false }
                scenario.onActivity { assertEquals(EDITED, it.findViewById<EditText>(R.id.voice_question_input).text.toString()) }
                // The normal refresh enables the same unconsumed confirmation after installation.
                UiTestViewport.reveal(R.id.voice_question_ask)
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (!device.findObject(androidx.test.uiautomator.By.res(context.packageName, "voice_question_ask")).isEnabled && System.nanoTime() < deadline) Thread.sleep(10)
                ask(scenario)
                assertTrue(engine.generated.await(5, TimeUnit.SECONDS))
                awaitIdle(coordinator)
                assertEquals(1, engine.calls.get())
            }
        } finally { cleanup(coordinator, engine) }
    }
    @Test fun busyCoordinatorPreservesSameReviewForLaterExplicitSend() {
        grant()
        val engine = Engine(true)
        val (coordinator, _) = fixture(engine)
        val other = coordinator.subscribe { _, _ -> }
        try {
            assertTrue(coordinator.answer(other, "Другой синтетический вопрос"))
            assertTrue(engine.generated.await(5, TimeUnit.SECONDS))
            ActivityScenario.launch<VoiceInputActivity>(intent()).use { scenario ->
                propose(scenario, EDITED)
                ask(scenario)
                assertEquals(1, engine.calls.get())
                scenario.onActivity { assertEquals(EDITED, it.findViewById<EditText>(R.id.voice_question_input).text.toString()) }
                engine.release.countDown(); awaitIdle(coordinator)
                instrumentation.runOnMainSync { }
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (engine.calls.get() < 2 && System.nanoTime() < deadline) { ask(scenario); Thread.sleep(10) }
                awaitIdle(coordinator)
                assertEquals(2, engine.calls.get())
            }
        } finally { coordinator.unsubscribe(other); cleanup(coordinator, engine) }
    }
    @Test fun commandLikeQuestionsNeverConstructSpeechOrMemoryControls() {
        grant()
        val engine = Engine()
        val (coordinator, _) = fixture(engine)
        val memoryFile = File(context.noBackupFilesDir, AndroidMemoryStorage.FILE_NAME)
        assertFalse(memoryFile.exists())
        try {
            ActivityScenario.launch<VoiceInputActivity>(intent()).use { scenario ->
                scenario.onActivity { it.speechFactory = { error("Question cannot create a speech driver") } }
                listOf("Запомни: синтетическая заметка", "Моя память: фильтр", "Найди в интернете: погода").forEachIndexed { index, text ->
                    propose(scenario, text)
                    ask(scenario)
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                    while (engine.calls.get() < index + 1 && System.nanoTime() < deadline) Thread.sleep(10)
                    awaitIdle(coordinator)
                    assertEquals(index + 1, engine.calls.get())
                    assertArrayEquals(LocalAnswerPolicy.prompt(text), engine.prompt.get())
                    assertFalse(memoryFile.exists())
                    scenario.onActivity { assertNull(it.findViewById<View>(R.id.voice_command_confirm)) }
                }
                propose(scenario, "Стоп")
                cleared(scenario)
                assertEquals(3, engine.calls.get())
            }
        } finally { cleanup(coordinator, engine) }
    }
    @Test fun newSessionBackgroundRotationAndLateCallbacksCannotRestorePrivateText() {
        grant()
        val engine = Engine(true)
        val (coordinator, _) = fixture(engine)
        try {
            ActivityScenario.launch<VoiceInputActivity>(intent()).use { scenario ->
                val old = propose(scenario, EDITED)
                ask(scenario)
                assertTrue(engine.generated.await(5, TimeUnit.SECONDS))
                instrumentation.waitForIdleSync()
                val fresh = propose(scenario, "Новый синтетический вопрос")
                scenario.onActivity { it.showProposal(old.first, old.second) }
                engine.callback.get().invoke("Поздний ответ".toByteArray())
                awaitIdle(coordinator)
                scenario.onActivity {
                    assertEquals("Новый синтетический вопрос", it.findViewById<EditText>(R.id.voice_question_input).text.toString())
                    assertEquals("", it.findViewById<TextView>(R.id.voice_question_answer).text.toString())
                }
                scenario.moveToState(Lifecycle.State.CREATED); scenario.moveToState(Lifecycle.State.RESUMED)
                scenario.onActivity { it.showProposal(fresh.first, fresh.second) }
                cleared(scenario)
                val rotate = propose(scenario, EDITED)
                scenario.recreate()
                scenario.onActivity { it.showProposal(rotate.first, rotate.second) }
                cleared(scenario)
            }
        } finally { cleanup(coordinator, engine) }
    }
    @Test fun permissionLossOnSameUiTurnRejectsOldSendBeforePoll() {
        grant()
        val engine = Engine()
        val (coordinator, _) = fixture(engine)
        val denied = AtomicBoolean(false)
        try {
            ActivityScenario.launch<VoiceInputActivity>(intent()).use { scenario ->
                scenario.onActivity { activity -> activity.permissionReader = { permission ->
                    if (denied.get()) PackageManager.PERMISSION_DENIED else context.checkSelfPermission(permission)
                } }
                val old = propose(scenario, EDITED)
                scenario.onActivity { activity ->
                    val button = activity.findViewById<Button>(R.id.voice_question_ask)
                    assertTrue(button.isEnabled)
                    denied.set(true)
                    button.performClick()
                    denied.set(false)
                    activity.showProposal(old.first, old.second)
                    button.performClick()
                }
                cleared(scenario)
                assertEquals(0, engine.calls.get())
            }
        } finally { cleanup(coordinator, engine) }
    }
    @Test fun pressureImmediatelyClearsReviewAndActiveAnswerWithoutRestoration() {
        grant()
        val engine = Engine(true)
        val (coordinator, _) = fixture(engine)
        try {
            ActivityScenario.launch<VoiceInputActivity>(intent()).use { scenario ->
                val old = propose(scenario, EDITED)
                scenario.onActivity {
                    val memoryPressure = MemoryResourceProbe.controlledPressureBegin(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
                    it.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
                    MemoryResourceProbe.controlledPressureEnd(memoryPressure, ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
                }
                scenario.onActivity { it.showProposal(old.first, old.second) }
                cleared(scenario)
                propose(scenario, EDITED)
                ask(scenario)
                assertTrue(engine.generated.await(5, TimeUnit.SECONDS))
                scenario.onActivity {
                    val memoryPressure = MemoryResourceProbe.controlledPressureBegin(null)
                    it.onLowMemory()
                    MemoryResourceProbe.controlledPressureEnd(memoryPressure, null)
                }
                awaitIdle(coordinator)
                cleared(scenario)
                assertEquals(1, engine.calls.get())
            }
        } finally { cleanup(coordinator, engine) }
    }
    @Test fun textScreenRefreshesSharedAdmissionAfterCancelledDictationCleanup() {
        val engine = Engine()
        val (coordinator, _) = fixture(engine)
        val source = checkNotNull(DictationCoordinator.reserve { _, _ -> error("No capture") })
        try {
            ActivityScenario.launch(LocalAnswerActivity::class.java).use { scenario ->
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    listOf(R.id.llm_ask, R.id.llm_install, R.id.llm_delete, R.id.llm_voice_question).forEach {
                        assertFalse(activity.findViewById<Button>(it).isEnabled)
                    }
                    assertEquals(context.getString(R.string.voice_busy), activity.findViewById<TextView>(R.id.llm_status).text.toString())
                }
                DictationCoordinator.cancel(source)
                UiTestViewport.reveal(R.id.llm_voice_question)
                assertTrue(device.wait(object : androidx.test.uiautomator.Condition<UiDevice, Boolean> {
                    override fun apply(device: UiDevice): Boolean {
                        var enabled = false
                        scenario.onActivity { activity -> enabled = activity.findViewById<Button>(R.id.llm_voice_question).isEnabled }
                        return enabled
                    }
                }, 15000))
                scenario.onActivity { activity ->
                    listOf(R.id.llm_ask, R.id.llm_install, R.id.llm_delete, R.id.llm_voice_question).forEach {
                        assertTrue(activity.findViewById<Button>(it).isEnabled)
                    }
                }
                assertEquals(0, engine.calls.get())
            }
        } finally { DictationCoordinator.cancel(source); cleanup(coordinator, engine) }
    }
    @Test fun quarantinedAdmissionShowsRestartInstructionAndDisablesNewWork() {
        grant()
        val engine = Engine()
        val (coordinator, _) = fixture(engine)
        val lease = checkNotNull(InferenceRuntime.ownership.acquire(com.samantha.core.InferenceKind.DICTATION))
        assertFalse(InferenceRuntime.ownership.complete(lease, false))
        try {
            ActivityScenario.launch(LocalAnswerActivity::class.java).use { scenario ->
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    assertFalse(activity.findViewById<Button>(R.id.llm_voice_question).isEnabled)
                    assertFalse(activity.findViewById<Button>(R.id.llm_ask).isEnabled)
                    assertEquals(context.getString(R.string.inference_cleanup_error), activity.findViewById<TextView>(R.id.llm_status).text.toString())
                }
            }
            ActivityScenario.launch<VoiceInputActivity>(intent()).use { scenario ->
                instrumentation.waitForIdleSync()
                propose(scenario, EDITED)
                scenario.onActivity { activity ->
                    assertFalse(activity.findViewById<Button>(R.id.voice_start_button).isEnabled)
                    assertFalse(activity.findViewById<Button>(R.id.voice_question_ask).isEnabled)
                    assertEquals(context.getString(R.string.inference_cleanup_error), activity.findViewById<TextView>(R.id.voice_question_status).text.toString())
                }
                ask(scenario)
                assertEquals(0, engine.calls.get())
            }
        } finally { cleanup(coordinator, engine); InferenceRuntime.resetForTests() }
    }
    private fun screenshot(scenario: ActivityScenario<VoiceInputActivity>, name: String) {
        require(name in setOf("voice-question-empty.png", "voice-question-review.png", "voice-question-answer.png"))
        val target = when (name) {
            "voice-question-review.png" -> R.id.voice_question_ask
            "voice-question-answer.png" -> R.id.voice_question_answer
            else -> R.id.voice_start_button
        }
        UiTestViewport.reveal(target)
        scenario.onActivity { activity ->
            check(activity.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
            val input = activity.findViewById<EditText>(R.id.voice_question_input).text.toString()
            val answer = activity.findViewById<TextView>(R.id.voice_question_answer).text.toString()
            check(input.isEmpty() || input == EDITED)
            check(answer.isEmpty() || answer == ANSWER)
            assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        try {
            instrumentation.waitForIdleSync()
            val path = "/sdcard/Download/samantha-ui/$name"
            device.executeShellCommand("mkdir -p /sdcard/Download/samantha-ui")
            device.executeShellCommand("rm -f $path")
            device.executeShellCommand("screencap -p $path")
            assertTrue((device.executeShellCommand("stat -c%s $path").trim().toLongOrNull() ?: 0) > 8)
        } finally { scenario.onActivity { it.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) } }
    }
    companion object {
        private const val EDITED = "Синтетический исправленный вопрос"
        private const val ANSWER = "Синтетический локальный ответ"
    }
}
