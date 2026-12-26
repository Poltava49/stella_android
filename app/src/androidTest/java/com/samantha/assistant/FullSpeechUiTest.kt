package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.view.WindowManager
import android.widget.Button
import android.widget.Spinner
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.UiDevice
import com.samantha.core.DictationSession
import com.samantha.core.MemoryNote
import com.samantha.core.SpeechMessage
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** New synthetic UI journeys. Native Android TTS is never constructed by these tests. */
@RunWith(AndroidJUnit4::class)
class FullSpeechUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private class Driver(private val clean: Boolean = true) : SpeechDriver {
        lateinit var listener: SpeechDriver.Listener
        val spoken = CountDownLatch(1)
        val cleanup = CountDownLatch(1)
        val requests = CopyOnWriteArrayList<Pair<String, String>>()
        override fun initialize(listener: SpeechDriver.Listener) { this.listener = listener; listener.onInitialized(null) }
        override fun configureRoute(deviceId: Int) = deviceId == 4901
        override fun routeMatches() = true
        override fun maxTextLength() = 512
        override fun speak(message: SpeechMessage, utteranceId: String): Boolean = error("Generic path is separate")
        override fun speakText(chunk: String, utteranceId: String): Boolean {
            requests.add(chunk to utteranceId); listener.onStarted(utteranceId); spoken.countDown(); return true
        }
        override fun stop() = clean
        override fun shutdown() = true
        override fun releaseRoute(): Boolean { cleanup.countDown(); return true }
    }
    private fun install(driver: Driver, factories: AtomicInteger) {
        FullSpeechEnvironment.headsetReader = { listOf(FullSpeechHeadset(4901, "Тестовые USB-наушники", false)) }
        FullSpeechEnvironment.factory = { factories.incrementAndGet(); driver }
    }
    private fun reset() {
        FullSpeechEnvironment.factory = null; FullSpeechEnvironment.headsetReader = null
        FullSpeechEnvironment.permissionReader = null; FullSpeechEnvironment.unlockedReader = null
    }
    private fun waitFor(condition: () -> Boolean) {
        assertTrue(device.wait(object : Condition<UiDevice, Boolean> {
            override fun apply(device: UiDevice) = condition()
        }, 15000))
    }
    private fun <A : Activity> ready(scenario: ActivityScenario<A>) {
        scenario.onActivity { it.findViewById<Spinner>(R.id.full_speech_headsets).setSelection(1) }
        UiTestViewport.reveal(R.id.full_speech_read)
        waitFor {
            var enabled = false
            scenario.onActivity { enabled = it.findViewById<Button>(R.id.full_speech_read).isEnabled }
            enabled
        }
    }
    private fun <A : Activity> read(scenario: ActivityScenario<A>, factories: AtomicInteger, prefix: String) {
        ready(scenario)
        scenario.onActivity { it.findViewById<Button>(R.id.full_speech_read).performClick() }
        instrumentation.waitForIdleSync()
        assertEquals("Consent must precede any native factory", 0, factories.get())
        assertTrue(device.hasObject(By.text("Прочитать выбранный текст?")))
        screenshot(scenario, "$prefix-consent.png")
        device.findObject(By.res("android", "button1")).click()
    }
    @Test fun noteRequiresEachConsentAndStopPreservesStoredText() {
        val repository = AndroidMemoryStorage(context).repository()
        val note = MemoryNote("00000000-0000-0000-0000-000000000049", 1L, NOTE)
        repository.save(note)
        val driver = Driver(); val factories = AtomicInteger(); install(driver, factories)
        try {
            ActivityScenario.launch(MemoryActivity::class.java).use { scenario ->
                waitFor { device.hasObject(By.res(context.packageName, "full_speech_note_read")) }
                scenario.onActivity { it.findViewById<Button>(R.id.full_speech_note_read).performClick() }
                read(scenario, factories, "full-speech-memory")
                assertTrue(driver.spoken.await(5, TimeUnit.SECONDS))
                assertEquals(NOTE, driver.requests.single().first)
                screenshot(scenario, "full-speech-memory-playing.png")
                scenario.onActivity { it.findViewById<Button>(R.id.full_speech_stop).performClick() }
                assertTrue(driver.cleanup.await(5, TimeUnit.SECONDS))
                waitFor { !AudioRuntime.isBusy() }
                screenshot(scenario, "full-speech-stopped.png")
                assertEquals(listOf(note), repository.all())
                ready(scenario)
                scenario.onActivity { it.findViewById<Button>(R.id.full_speech_read).performClick() }
                device.pressBack(); instrumentation.waitForIdleSync()
                assertEquals(1, factories.get())
                assertEquals(1, driver.requests.size)
            }
        } finally { reset() }
    }
    private class Engine : LocalLlmCoordinator.Engine {
        override fun create() = 1L
        override fun load(handle: Long, path: String) = true
        override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
            callback(ANSWER.toByteArray()); return 0
        }
        override fun cancel(handle: Long) {}
        override fun close(handle: Long) {}
    }
    private fun model(): LocalLlmCoordinator {
        val bytes = byteArrayOf(49, 1, 2)
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val store = LocalModelStore(File(context.noBackupFilesDir, "full-speech-ui"), LocalModelStore.Spec(bytes.size.toLong(), hash))
        store.install(bytes.inputStream(), null) { false }
        return LocalLlmCoordinator(context.applicationContext as Application, store, { Engine() }).also(LocalLlmCoordinator::setForTests)
    }
    @Test fun finishedTextAnswerIncludingNullFinalUpdateCanBeRead() {
        val llm = model(); val driver = Driver(); val factories = AtomicInteger(); install(driver, factories)
        try {
            ActivityScenario.launch(LocalAnswerActivity::class.java).use { scenario ->
                instrumentation.waitForIdleSync()
                scenario.onActivity {
                    it.findViewById<EditText>(R.id.llm_question).setText("Синтетический вопрос")
                    it.findViewById<Button>(R.id.llm_ask).performClick()
                }
                read(scenario, factories, "full-speech-local-answer")
                assertTrue(driver.spoken.await(5, TimeUnit.SECONDS))
                assertEquals(ANSWER, driver.requests.single().first)
                screenshot(scenario, "full-speech-local-answer-playing.png")
                scenario.onActivity { it.findViewById<Button>(R.id.full_speech_stop).performClick() }
                assertTrue(driver.cleanup.await(5, TimeUnit.SECONDS))
            }
        } finally { reset(); LocalLlmCoordinator.setForTests(null); llm.shutdownForTests() }
    }
    @Test fun completedVoiceQuestionAnswerUsesItsOwnConsent() {
        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
        }
        val llm = model(); val driver = Driver(); val factories = AtomicInteger(); install(driver, factories)
        try {
            val intent = Intent(context, VoiceInputActivity::class.java).putExtra(VoiceInputActivity.EXTRA_LOCAL_QUESTION, true)
            ActivityScenario.launch<VoiceInputActivity>(intent).use { scenario ->
                scenario.onActivity { activity ->
                    val source = DictationSession(49001) { 0L }
                    activity.bindSession(source)
                    assertTrue(source.confirmRoute(source.token))
                    assertTrue(source.append(source.token, shortArrayOf(1, -1), 2))
                    assertTrue(source.finishCapture(source.token))
                    val pcm = checkNotNull(source.captureReleased(source.token, true))
                    try { activity.showProposal(source, checkNotNull(source.complete(source.token, "Синтетический вопрос"))) }
                    finally { pcm.bytes.fill(0) }
                    activity.findViewById<Button>(R.id.voice_question_ask).performClick()
                }
                read(scenario, factories, "full-speech-voice-answer")
                assertTrue(driver.spoken.await(5, TimeUnit.SECONDS))
                assertEquals(ANSWER, driver.requests.single().first)
                screenshot(scenario, "full-speech-voice-answer-playing.png")
                scenario.onActivity { it.findViewById<Button>(R.id.full_speech_stop).performClick() }
                assertTrue(driver.cleanup.await(5, TimeUnit.SECONDS))
            }
        } finally { reset(); LocalLlmCoordinator.setForTests(null); llm.shutdownForTests() }
    }
    @Test fun uncertainCleanupShowsQuarantineAndDisablesReplay() {
        val driver = Driver(false); val factories = AtomicInteger(); install(driver, factories)
        AndroidMemoryStorage(context).repository().save(MemoryNote("00000000-0000-0000-0000-000000000050", 1L, NOTE))
        try {
            ActivityScenario.launch(MemoryActivity::class.java).use { scenario ->
                waitFor { device.hasObject(By.res(context.packageName, "full_speech_note_read")) }
                scenario.onActivity { it.findViewById<Button>(R.id.full_speech_note_read).performClick() }
                ready(scenario)
                scenario.onActivity { it.findViewById<Button>(R.id.full_speech_read).performClick() }
                device.findObject(By.res("android", "button1")).click()
                assertTrue(driver.spoken.await(5, TimeUnit.SECONDS))
                scenario.onActivity { it.findViewById<Button>(R.id.full_speech_stop).performClick() }
                waitFor { AudioRuntime.ownership.snapshot.quarantined }
                screenshot(scenario, "full-speech-cleanup-error.png")
                scenario.onActivity { assertFalse(it.findViewById<Button>(R.id.full_speech_read).isEnabled) }
                assertEquals(1, factories.get())
            }
        } finally { reset() }
    }
    private fun <A : Activity> screenshot(scenario: ActivityScenario<A>, name: String) {
        UiTestViewport.reveal(R.id.full_speech_stop)
        var secure = false
        scenario.onActivity {
            check(it.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
            secure = it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
            it.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        try {
            instrumentation.waitForIdleSync()
            val path = "/sdcard/Download/samantha-ui/$name"
            device.executeShellCommand("mkdir -p /sdcard/Download/samantha-ui")
            device.executeShellCommand("screencap -p $path")
            assertTrue((device.executeShellCommand("stat -c%s $path").trim().toLongOrNull() ?: 0) > 8)
        } finally { if (secure) scenario.onActivity { it.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) } }
    }
    companion object {
        private const val NOTE = "Синтетическая выбранная заметка для чтения."
        private const val ANSWER = "Синтетический завершённый ответ Саманты."
    }
}
