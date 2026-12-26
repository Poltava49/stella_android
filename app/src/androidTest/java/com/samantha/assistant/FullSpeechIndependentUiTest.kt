package com.samantha.assistant

import android.app.Activity
import android.app.Application
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.UiDevice
import com.samantha.core.MemoryNote
import com.samantha.core.SpeechMessage
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic text through actual host paths; no permission/lifecycle/consent bypass. */
@RunWith(AndroidJUnit4::class)
class FullSpeechIndependentUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private class Driver : SpeechDriver {
        lateinit var events: SpeechDriver.Listener
        val chunks = CopyOnWriteArrayList<String>()
        override fun initialize(listener: SpeechDriver.Listener) { events = listener; listener.onInitialized(null) }
        override fun configureRoute(deviceId: Int) = deviceId == 4919
        override fun routeMatches() = true
        override fun maxTextLength() = 512
        override fun speak(message: SpeechMessage, utteranceId: String): Boolean = error("not generic")
        override fun speakText(chunk: String, utteranceId: String): Boolean {
            chunks.add(chunk); events.onStarted(utteranceId); events.onDone(utteranceId); return true
        }
        override fun stop() = true
        override fun shutdown() = true
        override fun releaseRoute() = true
    }
    private fun until(predicate: () -> Boolean) {
        assertTrue(device.wait(object : Condition<UiDevice, Boolean> {
            override fun apply(device: UiDevice) = predicate()
        }, 15000))
    }
    private fun install(d: Driver, factories: AtomicInteger) {
        FullSpeechEnvironment.headsetReader = { listOf(FullSpeechHeadset(4919, "Synthetic wired", false)) }
        FullSpeechEnvironment.factory = { factories.incrementAndGet(); d }
    }
    private fun reset() { FullSpeechEnvironment.factory = null; FullSpeechEnvironment.headsetReader = null }
    private fun <A : Activity> openConsent(s: ActivityScenario<A>) {
        s.onActivity { it.findViewById<Spinner>(R.id.full_speech_headsets).setSelection(1) }
        UiTestViewport.reveal(R.id.full_speech_read)
        until { var ready = false; s.onActivity { ready = it.findViewById<Button>(R.id.full_speech_read).isEnabled }; ready }
        s.onActivity { it.findViewById<Button>(R.id.full_speech_read).performClick() }
        until { device.hasObject(By.res("android", "button1")) }
    }
    @Test fun selected4000UnitNoteSurvivesNegativeConsentThenReadsExactAllChunks() {
        val text = "С".repeat(3998) + "\uD83D\uDE00"
        val repository = AndroidMemoryStorage(context).repository()
        val note = MemoryNote("independent49", 1, text); repository.save(note)
        val before = repository.all()
        val d = Driver(); val factories = AtomicInteger(); install(d, factories)
        try {
            ActivityScenario.launch(MemoryActivity::class.java).use { s ->
                until { device.hasObject(By.res(context.packageName, "full_speech_note_read")) }
                s.onActivity { it.findViewById<Button>(R.id.full_speech_note_read).performClick() }
                openConsent(s)
                assertEquals(0, factories.get()); assertTrue(d.chunks.isEmpty()); assertFalse(AudioRuntime.isBusy())
                device.findObject(By.res("android", "button2")).click()
                instrumentation.waitForIdleSync()
                assertEquals(0, factories.get())
                openConsent(s) // New consent is required; positive dismiss must preserve this source.
                assertEquals(0, factories.get())
                device.findObject(By.res("android", "button1")).click()
                until { d.chunks.size == 8 && !AudioRuntime.isBusy() }
                assertEquals(1, factories.get())
                assertEquals(text, d.chunks.joinToString(""))
                assertEquals(before, repository.all())
                s.recreate(); instrumentation.waitForIdleSync()
                assertEquals(1, factories.get()); assertEquals(8, d.chunks.size)
            }
        } finally { reset() }
    }
    @Test fun limitAnswerWithSeparateNullFinalCallbackReadsExactTextAfterFreshConsent() {
        val text = "Синтетический LIMIT ответ " + "я".repeat(1000)
        val bytes = byteArrayOf(49, 9, 1)
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val store = LocalModelStore(File(context.noBackupFilesDir, "independent49-model"), LocalModelStore.Spec(bytes.size.toLong(), digest))
        store.install(bytes.inputStream(), null) { false }
        val engine = object : LocalLlmCoordinator.Engine {
            override fun create() = 1L
            override fun load(handle: Long, path: String) = true
            override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
                callback(text.toByteArray(Charsets.UTF_8)); return 1
            }
            override fun cancel(handle: Long) {}
            override fun close(handle: Long) {}
        }
        val llm = LocalLlmCoordinator(context.applicationContext as Application, store, { engine })
        LocalLlmCoordinator.setForTests(llm)
        val d = Driver(); val factories = AtomicInteger(); install(d, factories)
        try {
            ActivityScenario.launch(LocalAnswerActivity::class.java).use { s ->
                s.onActivity {
                    it.findViewById<EditText>(R.id.llm_question).setText("Different private question not speech input")
                    it.findViewById<Button>(R.id.llm_ask).performClick()
                }
                until { llm.snapshot().status == LocalLlmCoordinator.Status.LIMIT && !llm.snapshot().busy }
                openConsent(s)
                assertEquals(0, factories.get())
                device.findObject(By.res("android", "button1")).click()
                until { d.chunks.size == 3 && !AudioRuntime.isBusy() }
                assertEquals(text, d.chunks.joinToString(""))
                assertEquals(1, factories.get())
            }
        } finally { reset(); LocalLlmCoordinator.setForTests(null); llm.shutdownForTests() }
    }
    @Test fun memorySearchAndHeadsetRemovalInvalidatePendingConsentWithoutFactory() {
        AndroidMemoryStorage(context).repository().save(MemoryNote("stale49", 1, "Synthetic selected note"))
        val d = Driver(); val factories = AtomicInteger(); install(d, factories)
        try {
            ActivityScenario.launch(MemoryActivity::class.java).use { s ->
                until { device.hasObject(By.res(context.packageName, "full_speech_note_read")) }
                s.onActivity { it.findViewById<Button>(R.id.full_speech_note_read).performClick() }
                openConsent(s)
                FullSpeechEnvironment.headsetReader = { emptyList() }
                s.onActivity { it.fullSpeechControls.reloadHeadsets() }
                instrumentation.waitForIdleSync()
                assertFalse(device.hasObject(By.res("android", "button1")))
                assertEquals(0, factories.get()); assertTrue(d.chunks.isEmpty())
                FullSpeechEnvironment.headsetReader = { listOf(FullSpeechHeadset(4919, "Synthetic wired", false)) }
                s.onActivity { it.fullSpeechControls.reloadHeadsets() }
                openConsent(s)
                device.pressBack(); instrumentation.waitForIdleSync()
                s.onActivity { it.findViewById<Button>(R.id.memory_search_button).performClick() }
                instrumentation.waitForIdleSync()
                assertEquals(0, factories.get()); assertTrue(d.chunks.isEmpty())
            }
        } finally { reset() }
    }

    @Test fun currentVoiceOwnerReplacementRevokesItsPendingConsent() {
        listOf(android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.BLUETOOTH_CONNECT,
            android.Manifest.permission.POST_NOTIFICATIONS).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
        }
        val bytes = byteArrayOf(49, 8)
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val store = LocalModelStore(File(context.noBackupFilesDir, "independent49-voice"), LocalModelStore.Spec(bytes.size.toLong(), hash))
        store.install(bytes.inputStream(), null) { false }
        val engine = object : LocalLlmCoordinator.Engine {
            override fun create() = 1L
            override fun load(handle: Long, path: String) = true
            override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
                callback("Synthetic voice LIMIT answer".toByteArray()); return 1
            }
            override fun cancel(handle: Long) {}
            override fun close(handle: Long) {}
        }
        val llm = LocalLlmCoordinator(context.applicationContext as Application, store, { engine })
        LocalLlmCoordinator.setForTests(llm)
        val d = Driver(); val factories = AtomicInteger(); install(d, factories)
        try {
            val intent = android.content.Intent(context, VoiceInputActivity::class.java)
                .putExtra(VoiceInputActivity.EXTRA_LOCAL_QUESTION, true)
            ActivityScenario.launch<VoiceInputActivity>(intent).use { s ->
                s.onActivity { a ->
                    val source = com.samantha.core.DictationSession(49911) { 0L }
                    a.bindSession(source)
                    assertTrue(source.confirmRoute(source.token))
                    assertTrue(source.append(source.token, shortArrayOf(1, -1), 2))
                    assertTrue(source.finishCapture(source.token))
                    val pcm = checkNotNull(source.captureReleased(source.token, true))
                    try { a.showProposal(source, checkNotNull(source.complete(source.token, "Different synthetic question"))) }
                    finally { pcm.bytes.fill(0) }
                    a.findViewById<Button>(R.id.voice_question_ask).performClick()
                }
                until { llm.snapshot().status == LocalLlmCoordinator.Status.LIMIT && !llm.snapshot().busy }
                openConsent(s)
                assertEquals(0, factories.get())
                device.pressBack(); instrumentation.waitForIdleSync()
                assertEquals(0, factories.get())
                openConsent(s)
                s.onActivity { it.bindSession(com.samantha.core.DictationSession(49912) { 0L }) }
                instrumentation.waitForIdleSync()
                val positive = device.findObject(By.res("android", "button1"))
                positive?.click()
                instrumentation.waitForIdleSync()
                assertEquals(0, factories.get()); assertTrue(d.chunks.isEmpty())
            }
        } finally { reset(); LocalLlmCoordinator.setForTests(null); llm.shutdownForTests() }
    }

}
