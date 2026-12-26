package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Rect
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import android.widget.Spinner
import android.widget.EditText
import androidx.lifecycle.Lifecycle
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
        val stops = AtomicInteger()
        override fun initialize(listener: SpeechDriver.Listener) { this.listener = listener; listener.onInitialized(null) }
        override fun configureRoute(deviceId: Int) = deviceId == 4901
        override fun routeMatches() = true
        override fun maxTextLength() = 512
        override fun speak(message: SpeechMessage, utteranceId: String): Boolean = error("Generic path is separate")
        override fun speakText(chunk: String, utteranceId: String): Boolean {
            requests.add(chunk to utteranceId); listener.onStarted(utteranceId); spoken.countDown(); return true
        }
        override fun stop(): Boolean { stops.incrementAndGet(); return clean }
        override fun shutdown() = true
        override fun releaseRoute(): Boolean { cleanup.countDown(); return true }
    }
    private val consentTrace = ArrayList<FullSpeechConsentTrace>()
    private var traceTruncated = false
    private fun install(driver: Driver, factories: AtomicInteger) {
        FullSpeechEnvironment.consentObserver = { observation ->
            if (consentTrace.size < 64) consentTrace.add(observation) else traceTruncated = true
        }
        FullSpeechEnvironment.headsetReader = { listOf(FullSpeechHeadset(4901, "Тестовые USB-наушники", false)) }
        FullSpeechEnvironment.factory = { factories.incrementAndGet(); driver }
    }
    private fun reset() {
        FullSpeechEnvironment.consentObserver = null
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
        var backgroundRead: Button? = null
        scenario.onActivity {
            backgroundRead = it.findViewById<Button>(R.id.full_speech_read)
            backgroundRead!!.performClick()
        }
        instrumentation.waitForIdleSync()
        assertEquals("Consent must precede any native factory", 0, factories.get())
        assertTrue(device.hasObject(By.text("Прочитать выбранный текст?")))
        scenario.onActivity {
            assertFalse("Read is unavailable during its same-window confirmation", backgroundRead!!.isEnabled)
            assertNull("Background is detached during same-window confirmation",
                it.findViewById<Button>(R.id.full_speech_read))
        }
        screenshot(scenario, "$prefix-consent.png")
        device.findObject(By.res(context.packageName, "full_speech_consent_confirm")).click()
    }
    @Test fun noteRequiresEachConsentAndStopPreservesStoredText() {
        val repository = AndroidMemoryStorage(context).repository()
        val note = MemoryNote("00000000-0000-0000-0000-000000000049", 1L, NOTE)
        repository.save(note)
        val driver = Driver(); val factories = AtomicInteger(); install(driver, factories)
        try {
            ActivityScenario.launch(MemoryActivity::class.java).use { scenario ->
                waitFor {
                    scenario.onActivity { activity ->
                        val view = activity.findViewById<Button>(R.id.full_speech_note_read)
                        if (view != null && view.isLaidOut && view.width > 0 && view.height > 0 && view.isShown) {
                            view.requestRectangleOnScreen(Rect(0, 0, view.width, view.height), true)
                        }
                    }
                    device.hasObject(By.res(context.packageName, "full_speech_note_read"))
                }
                scenario.onActivity { it.findViewById<Button>(R.id.full_speech_note_read).performClick() }
                read(scenario, factories, "full-speech-memory")
                assertSpoken(scenario, driver, factories)
                assertEquals(NOTE, driver.requests.single().first)
                screenshot(scenario, "full-speech-memory-playing.png", driver)
                scenario.onActivity { it.findViewById<Button>(R.id.full_speech_stop).performClick() }
                assertTrue(driver.cleanup.await(5, TimeUnit.SECONDS))
                waitFor { !AudioRuntime.isBusy() }
                screenshot(scenario, "full-speech-stopped.png", driver)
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
                assertSpoken(scenario, driver, factories)
                assertEquals(ANSWER, driver.requests.single().first)
                screenshot(scenario, "full-speech-local-answer-playing.png", driver)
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
                assertSpoken(scenario, driver, factories)
                assertEquals(ANSWER, driver.requests.single().first)
                screenshot(scenario, "full-speech-voice-answer-playing.png", driver)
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
                waitFor {
                    scenario.onActivity { activity ->
                        val view = activity.findViewById<Button>(R.id.full_speech_note_read)
                        if (view != null && view.isLaidOut && view.width > 0 && view.height > 0 && view.isShown) {
                            view.requestRectangleOnScreen(Rect(0, 0, view.width, view.height), true)
                        }
                    }
                    device.hasObject(By.res(context.packageName, "full_speech_note_read"))
                }
                scenario.onActivity { it.findViewById<Button>(R.id.full_speech_note_read).performClick() }
                ready(scenario)
                scenario.onActivity { it.findViewById<Button>(R.id.full_speech_read).performClick() }
                device.findObject(By.res(context.packageName, "full_speech_consent_confirm")).click()
                assertSpoken(scenario, driver, factories)
                scenario.onActivity { it.findViewById<Button>(R.id.full_speech_stop).performClick() }
                waitFor { AudioRuntime.ownership.snapshot.quarantined }
                screenshot(scenario, "full-speech-cleanup-error.png", driver)
                scenario.onActivity { assertFalse(it.findViewById<Button>(R.id.full_speech_read).isEnabled) }
                assertEquals(1, factories.get())
            }
        } finally { reset() }
    }
    private fun <A : Activity> assertSpoken(scenario: ActivityScenario<A>, driver: Driver, factories: AtomicInteger) {
        val observed = driver.spoken.await(5, TimeUnit.SECONDS)
        assertTrue(if (observed) "Explicit positive reached fake speech" else positiveFailureEvidence(scenario, factories), observed)
    }
    /** Closed metadata only. Never read or report question, answer, note, headset label or exception text. */
    private fun <A : Activity> positiveFailureEvidence(scenario: ActivityScenario<A>, factories: AtomicInteger): String {
        val resumed = scenario.state == Lifecycle.State.RESUMED
        var host = "host=UNAVAILABLE"
        var trace = "trace=UNAVAILABLE"
        try {
            scenario.onActivity { activity ->
                trace = "trace=$consentTrace,truncated=$traceTruncated"
                val state = when (activity) {
                    is MemoryActivity -> activity.fullSpeechControls.coordinator.snapshot
                    is LocalAnswerActivity -> activity.fullSpeechControls.coordinator.snapshot
                    else -> null
                }
                val rendered = activity.findViewById<TextView>(R.id.full_speech_status)?.text?.toString()
                val statuses = listOf(
                    R.string.full_speech_headsets_unavailable to "HEADSETS_UNAVAILABLE",
                    R.string.full_speech_cleanup_error to "CLEANUP_ERROR",
                    R.string.full_speech_headset_missing to "HEADSET_MISSING",
                    R.string.full_speech_bluetooth_required to "BLUETOOTH_REQUIRED",
                    R.string.full_speech_source_missing to "SOURCE_MISSING",
                    R.string.full_speech_completed to "COMPLETED",
                    R.string.full_speech_cancelled to "CANCELLED",
                    R.string.full_speech_ready to "READY",
                    R.string.full_speech_invalid_text to "INVALID_TEXT",
                    R.string.full_speech_text_limit to "TEXT_LIMIT",
                    R.string.full_speech_voice_missing to "VOICE_UNAVAILABLE",
                    R.string.full_speech_route_rejected to "ROUTE_REJECTED",
                    R.string.full_speech_route_lost to "ROUTE_LOST",
                    R.string.full_speech_focus_lost to "FOCUS_LOST",
                    R.string.full_speech_access_lost to "ACCESS_LOST",
                    R.string.full_speech_timeout to "TIMEOUT",
                    R.string.full_speech_engine_limit to "ENGINE_LIMIT",
                    R.string.full_speech_engine_error to "ENGINE_ERROR",
                )
                val status = statuses.firstOrNull { activity.getString(it.first) == rendered }?.second
                    ?: if (rendered?.matches(Regex("Чтение: [0-9]{1,3} из [0-9]{1,3}\\.")) == true) "PROGRESS" else "UNRECOGNIZED"
                host = "focus=${activity.hasWindowFocus()},status=$status,phase=${state?.phase?.name ?: "UNAVAILABLE"},error=${state?.error?.name ?: "NONE"}"
            }
        } catch (_: RuntimeException) { host = "host=UNAVAILABLE" }
        val audio = AudioRuntime.ownership.snapshot
        return "No observed fake speak after positive: factories=${factories.get()},resumed=$resumed,$host," +
            "audioOwner=${audio.owner},audioKind=${audio.kind?.name ?: "NONE"},quarantined=${audio.quarantined},$trace"
    }
    private fun fullyVisible(activity: Activity, view: View): Boolean {
        if (!view.isShown || view.width <= 0 || view.height <= 0) return false
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val expected = Rect(location[0], location[1], location[0] + view.width, location[1] + view.height)
        val actual = Rect()
        val viewport = Rect()
        val scroll = activity.findViewById<View>(R.id.os1_scroll)
        if (!view.getGlobalVisibleRect(actual) || actual != expected || !scroll.getGlobalVisibleRect(viewport) || !viewport.contains(expected)) return false
        val navigation = activity.findViewById<View>(R.id.os1_navigation)
        val navBounds = Rect()
        return navigation == null || !navigation.isShown || !navigation.getGlobalVisibleRect(navBounds) || !Rect.intersects(expected, navBounds)
    }

    /** Closed geometry only: never include view text, labels, resource IDs or private payloads. */
    private fun captureGeometry(activity: Activity, view: View): String {
        fun bounded(value: Int) = value.coerceIn(-100_000, 100_000)
        fun rect(value: Rect) = "${bounded(value.left)},${bounded(value.top)},${bounded(value.right)},${bounded(value.bottom)}"
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val expected = Rect(location[0], location[1], location[0] + view.width, location[1] + view.height)
        val actual = Rect()
        val global = view.getGlobalVisibleRect(actual)
        val viewport = Rect()
        val viewportAvailable = activity.findViewById<View>(R.id.os1_scroll).getGlobalVisibleRect(viewport)
        val navigation = activity.findViewById<View>(R.id.os1_navigation)
        val navBounds = Rect()
        val navVisible = navigation != null && navigation.isShown && navigation.getGlobalVisibleRect(navBounds)
        return "shown=${view.isShown},attached=${view.isAttachedToWindow},laidOut=${view.isLaidOut},layoutRequested=${view.isLayoutRequested}," +
            "size=${bounded(view.width)},${bounded(view.height)},global=$global,expected=${rect(expected)},actual=${rect(actual)}," +
            "rectMatch=${actual == expected},viewportAvailable=$viewportAvailable,viewport=${rect(viewport)}," +
            "viewportContains=${viewportAvailable && viewport.contains(expected)},navVisible=$navVisible," +
            "nav=${rect(navBounds)},navIntersects=${navVisible && Rect.intersects(expected, navBounds)}"
    }

    /** Exact state/counters and settled current layout precede scrolling and the unchanged full-bounds oracle. */
    private fun <A : Activity> stateEvidence(scenario: ActivityScenario<A>, name: String, driver: Driver) {
        val playing = name.endsWith("-playing.png")
        val cleanupError = name == "full-speech-cleanup-error.png"
        require(playing || cleanupError || name == "full-speech-stopped.png")
        var lastSnapshot = "sample=UNAVAILABLE"
        val observed = device.wait(object : Condition<UiDevice, Boolean> {
            override fun apply(device: UiDevice): Boolean {
                var actual = false
                scenario.onActivity { activity ->
                    val status = activity.findViewById<TextView>(R.id.full_speech_status)
                    val stop = activity.findViewById<Button>(R.id.full_speech_stop)
                    val headset = activity.findViewById<Spinner>(R.id.full_speech_headsets)
                    val expected = when {
                        playing -> activity.getString(R.string.full_speech_progress, 1, 1)
                        cleanupError -> activity.getString(R.string.full_speech_cleanup_error)
                        else -> activity.getString(R.string.full_speech_cancelled)
                    }
                    val busy = AudioRuntime.isBusy()
                    val audio = AudioRuntime.ownership.snapshot
                    val state = if (playing) busy && !audio.quarantined &&
                        driver.requests.size == 1 && driver.stops.get() == 0 && driver.cleanup.count == 1L
                    else driver.stops.get() > 0 && driver.cleanup.count == 0L &&
                        busy == cleanupError && audio.quarantined == cleanupError
                    val focus = activity.hasWindowFocus()
                    val statusMatch = status.text.toString() == expected
                    val stopMatch = stop.isEnabled == playing
                    val headsetMatch = headset.selectedItem?.toString() == "Тестовые USB-наушники"
                    val guards = focus && state && statusMatch && stopMatch && headsetMatch
                    val layoutReady = listOf(status, stop, headset).all {
                        it.isShown && it.isAttachedToWindow && it.width > 0 && it.height > 0 && !it.isLayoutRequested
                    }
                    // A cleanup render may wrap to more lines than the preceding progress label.
                    // Request the current rectangle only after that expected state and layout exist.
                    if (guards && layoutReady) {
                        status.requestRectangleOnScreen(Rect(0, 0, status.width, status.height), true)
                    }
                    val statusVisible = fullyVisible(activity, status)
                    val stopVisible = fullyVisible(activity, stop)
                    val headsetVisible = fullyVisible(activity, headset)
                    actual = guards && layoutReady && statusVisible && stopVisible && headsetVisible
                    val speech = when (activity) {
                        is MemoryActivity -> activity.fullSpeechControls.coordinator.snapshot
                        is LocalAnswerActivity -> activity.fullSpeechControls.coordinator.snapshot
                        else -> null
                    }
                    // One bounded last sample replaces the previous sample; no persistent diagnostic log.
                    lastSnapshot = ("state=$state,focus=$focus,statusMatch=$statusMatch,stopEnabled=${stop.isEnabled}," +
                        "stopMatch=$stopMatch,headsetMatch=$headsetMatch,layoutReady=$layoutReady," +
                        "requests=${driver.requests.size.coerceIn(0, 1_000_000)},stops=${driver.stops.get().coerceIn(0, 1_000_000)}," +
                        "cleanup=${driver.cleanup.count.coerceIn(0L, 1_000_000L)},busy=$busy,quarantined=${audio.quarantined}," +
                        "ownerPresent=${audio.owner != null},audioKind=${audio.kind?.name ?: "NONE"}," +
                        "phase=${speech?.phase?.name ?: "UNAVAILABLE"},error=${speech?.error?.name ?: "NONE"}," +
                        "statusVisible=$statusVisible,stopVisible=$stopVisible,headsetVisible=$headsetVisible," +
                        "status={${captureGeometry(activity, status)}},stop={${captureGeometry(activity, stop)}}," +
                        "headset={${captureGeometry(activity, headset)}}").take(4096)
                }
                return actual
            }
        }, 15000)
        assertTrue("Required capture state/bounds not observed: $lastSnapshot", observed)
    }

    private fun <A : Activity> screenshot(scenario: ActivityScenario<A>, name: String, driver: Driver? = null) {
        if (name.endsWith("-consent.png")) UiTestViewport.reveal(R.id.full_speech_consent_confirm)
        else stateEvidence(scenario, name, checkNotNull(driver))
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
