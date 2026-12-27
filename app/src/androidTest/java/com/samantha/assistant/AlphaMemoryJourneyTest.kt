package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.UiDevice
import com.samantha.core.DictationProposal
import com.samantha.core.DictationSession
import com.samantha.core.SpeechMessage
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Connected UI coverage with synthetic completed ASR and fake TTS; no native audio claim. */
@RunWith(AndroidJUnit4::class)
class AlphaMemoryJourneyTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val repository get() = AndroidMemoryStorage(context).repository()
    private val permissions = listOf(Manifest.permission.RECORD_AUDIO,
        Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
    private class Driver : SpeechDriver {
        lateinit var listener: SpeechDriver.Listener
        val requests = CopyOnWriteArrayList<String>()
        val started = CountDownLatch(1)
        val released = CountDownLatch(1)
        val stops = AtomicInteger()
        val shutdowns = AtomicInteger()
        val releases = AtomicInteger()
        override fun initialize(listener: SpeechDriver.Listener) { this.listener = listener; listener.onInitialized(null) }
        override fun configureRoute(deviceId: Int) = deviceId == 6060
        override fun routeMatches() = true
        override fun maxTextLength() = 512
        override fun speak(message: SpeechMessage, utteranceId: String): Boolean = error("Generic path is not this journey")
        override fun speakText(chunk: String, utteranceId: String): Boolean {
            requests.add(chunk); listener.onStarted(utteranceId); started.countDown(); return true
        }
        override fun stop(): Boolean { stops.incrementAndGet(); return true }
        override fun shutdown(): Boolean { shutdowns.incrementAndGet(); return true }
        override fun releaseRoute(): Boolean { releases.incrementAndGet(); released.countDown(); return true }
    }
    private fun waitFor(check: () -> Boolean) {
        assertTrue("Bounded journey checkpoint", device.wait(object : Condition<UiDevice, Boolean> {
            override fun apply(device: UiDevice) = check()
        }, 15_000))
    }
    private fun <A : Activity> reached(type: Class<A>, action: (A) -> Unit) {
        instrumentation.runOnMainSync {
            val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filter { type.isInstance(it) }.single()
            action(type.cast(activity)!!)
        }
    }
    private fun awaitScreen(type: Class<out Activity>) {
        waitFor {
            var present = false
            instrumentation.runOnMainSync {
                present = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .any { type.isInstance(it) }
            }
            present
        }
    }
    private fun click(id: Int) {
        UiTestViewport.reveal(id)
        val view = device.findObject(By.res(context.packageName, context.resources.getResourceEntryName(id)))
        assertNotNull("Reached control", view); view.click(); instrumentation.waitForIdleSync()
    }
    private fun noCapture() {
        assertFalse(AudioDiagnosticService.snapshot.running)
        assertFalse(DictationCoordinator.isBusy())
    }
    private data class Proposal(val owner: DictationSession, val value: DictationProposal)
    private fun propose(token: Long, text: String): Proposal {
        var result: Proposal? = null
        reached(VoiceInputActivity::class.java) { activity ->
            val owner = DictationSession(token) { 0L }
            activity.bindSession(owner)
            assertTrue(owner.confirmRoute(token))
            assertTrue(owner.append(token, shortArrayOf(123, -456), 2))
            assertTrue(owner.finishCapture(token))
            val pcm = checkNotNull(owner.captureReleased(token, true))
            try {
                val value = checkNotNull(owner.complete(token, text))
                result = Proposal(owner, value); activity.showProposal(owner, value)
            } finally { pcm.bytes.fill(0) }
        }
        return checkNotNull(result)
    }
    private fun status(id: Int, expected: String) {
        UiTestViewport.reveal(id)
        waitFor { device.hasObject(By.res(context.packageName, context.resources.getResourceEntryName(id)).text(expected)) }
    }
    private fun assertArgument(expected: String) = reached(VoiceInputActivity::class.java) {
        assertEquals(expected, it.findViewById<TextView>(R.id.voice_command_argument).text.toString())
    }
    private fun readyToRead() {
        reached(MemoryActivity::class.java) { it.findViewById<Spinner>(R.id.full_speech_headsets).setSelection(1) }
        UiTestViewport.reveal(R.id.full_speech_read)
        waitFor {
            var enabled = false
            reached(MemoryActivity::class.java) { enabled = it.findViewById<Button>(R.id.full_speech_read).isEnabled }
            enabled
        }
    }

    @Test
    fun launcherVoiceSaveSearchAndExplicitNoteSpeechRemainOneJourney() {
        permissions.forEach { assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(it)) }
        assertTrue(repository.all().isEmpty())
        assertFalse(File(context.noBackupFilesDir, AndroidMemoryStorage.FILE_NAME).exists())
        noCapture(); assertFalse(AudioRuntime.isBusy()); assertFalse(AudioRuntime.ownership.snapshot.quarantined)
        val driver = Driver(); val factories = AtomicInteger(); val genericFactories = AtomicInteger()
        var voice: VoiceInputActivity? = null
        var originalSpeechFactory: (() -> SpeechDriver)? = null
        var scenario: ActivityScenario<HomeActivity>? = null
        var primary: Throwable? = null
        FullSpeechEnvironment.headsetReader = { listOf(FullSpeechHeadset(6060, "Тестовые USB-наушники", false)) }
        FullSpeechEnvironment.factory = { factories.incrementAndGet(); driver }
        try {
            val intent = checkNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
            assertEquals(HomeActivity::class.java.name, intent.component?.className)
            scenario = ActivityScenario.launch<HomeActivity>(intent)
            awaitScreen(HomeActivity::class.java)
            var launchedHome: HomeActivity? = null
            reached(HomeActivity::class.java) { launchedHome = it }
            assertFalse(device.hasObject(By.pkg("com.android.permissioncontroller")))
            assertFalse(device.hasObject(By.pkg("com.google.android.permissioncontroller")))
            permissions.forEach { assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(it)) }
            noCapture(); assertEquals(0, factories.get())
            click(R.id.shell_say_button); awaitScreen(VoiceInputActivity::class.java)
            reached(VoiceInputActivity::class.java) {
                voice = it; originalSpeechFactory = it.speechFactory
                it.speechFactory = { genericFactories.incrementAndGet(); error("No implicit generic TTS") }
                assertFalse(it.findViewById<Button>(R.id.voice_start_button).isEnabled)
                assertEquals("", it.findViewById<TextView>(R.id.voice_transcript).text.toString())
            }
            status(R.id.voice_status, context.getString(R.string.permissions_required)); noCapture()
            permissions.forEach { instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it) }
            click(R.id.voice_refresh_button)
            val save = propose(600_001, "Запомни: $NOTE")
            assertArgument(NOTE)
            assertTrue(repository.all().isEmpty())
            assertFalse(File(context.noBackupFilesDir, AndroidMemoryStorage.FILE_NAME).exists())
            reached(VoiceInputActivity::class.java) {
                val confirm = it.findViewById<Button>(R.id.voice_command_confirm)
                assertTrue(confirm.isShown && confirm.isEnabled)
                confirm.performClick(); confirm.performClick(); it.showProposal(save.owner, save.value)
            }
            status(R.id.voice_command_status, context.getString(R.string.voice_command_saved))
            val saved = repository.all(); assertEquals(1, saved.size); assertEquals(NOTE, saved.single().text)
            reached(VoiceInputActivity::class.java) { it.showProposal(save.owner, save.value) }
            assertEquals(saved, repository.all())
            val search = propose(600_002, "Моя память: $MARKER")
            assertArgument(MARKER)
            reached(VoiceInputActivity::class.java) {
                assertEquals(0, it.findViewById<LinearLayout>(R.id.voice_command_results).childCount)
                it.showProposal(save.owner, save.value)
            }
            assertArgument(MARKER); assertEquals(saved, repository.all())
            click(R.id.voice_command_confirm)
            status(R.id.voice_command_status, context.getString(R.string.voice_command_count, 1))
            reached(VoiceInputActivity::class.java) {
                val results = it.findViewById<LinearLayout>(R.id.voice_command_results)
                assertEquals(1, results.childCount); assertEquals(NOTE, (results.getChildAt(0) as TextView).text.toString())
                it.showProposal(search.owner, search.value)
            }
            assertEquals(saved, repository.all()); assertEquals(0, genericFactories.get()); assertEquals(0, factories.get()); noCapture()
            device.pressBack(); instrumentation.waitForIdleSync()
            awaitScreen(HomeActivity::class.java)
            reached(HomeActivity::class.java) { assertSame("Back returns to the launcher Home", launchedHome, it) }
            click(R.id.os1_nav_memory); awaitScreen(MemoryActivity::class.java)
            reached(MemoryActivity::class.java) { it.findViewById<EditText>(R.id.memory_query).setText(MARKER) }
            click(R.id.memory_search_button)
            status(R.id.memory_status, context.getString(R.string.memory_count, 1))
            assertEquals(saved, repository.all())
            click(R.id.full_speech_note_read); readyToRead()
            click(R.id.full_speech_read)
            assertTrue(device.hasObject(By.res(context.packageName, "full_speech_consent_confirm")))
            assertEquals(0, factories.get()); assertTrue(driver.requests.isEmpty()); assertEquals(saved, repository.all())
            device.pressBack(); instrumentation.waitForIdleSync()
            assertFalse(device.hasObject(By.res(context.packageName, "full_speech_consent_confirm")))
            assertEquals(0, factories.get()); assertTrue(driver.requests.isEmpty()); assertEquals(saved, repository.all())
            readyToRead(); click(R.id.full_speech_read)
            assertEquals(0, factories.get()); assertTrue(driver.requests.isEmpty())
            click(R.id.full_speech_consent_confirm)
            assertTrue(driver.started.await(5, TimeUnit.SECONDS))
            assertEquals(1, factories.get()); assertEquals(listOf(NOTE), driver.requests.toList())
            assertEquals(saved, repository.all()); noCapture()
            waitFor {
                var enabled = false
                reached(MemoryActivity::class.java) { enabled = it.findViewById<Button>(R.id.full_speech_stop).isEnabled }
                enabled
            }
            click(R.id.full_speech_stop)
            assertTrue(driver.released.await(5, TimeUnit.SECONDS))
            waitFor { !AudioRuntime.isBusy() }
            assertTrue(driver.stops.get() >= 1); assertEquals(1, driver.shutdowns.get()); assertEquals(1, driver.releases.get())
            assertEquals(saved, repository.all()); noCapture(); assertEquals(0, genericFactories.get())
            println("ALPHA_MEMORY_JOURNEY checkpoints=launch,review,save,search,consent-cancel,consent-confirm,stop")
        } catch (problem: Throwable) { primary = problem; throw problem }
        finally {
            var cleanupProblem: Throwable? = null
            fun cleanup(action: () -> Unit) {
                try { action() } catch (problem: Throwable) {
                    if (primary != null) primary!!.addSuppressed(problem)
                    else if (cleanupProblem == null) cleanupProblem = problem
                    else cleanupProblem!!.addSuppressed(problem)
                }
            }
            cleanup {
                instrumentation.runOnMainSync {
                    originalSpeechFactory?.let { factory -> voice?.speechFactory = factory }
                    ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                        .filterIsInstance<MemoryActivity>().forEach { it.fullSpeechControls.clear() }
                }
            }
            cleanup { waitFor { !AudioRuntime.isBusy() }; noCapture() }
            FullSpeechEnvironment.factory = null; FullSpeechEnvironment.headsetReader = null
            FullSpeechEnvironment.permissionReader = null; FullSpeechEnvironment.unlockedReader = null
            FullSpeechEnvironment.consentObserver = null
            cleanup {
                instrumentation.runOnMainSync {
                    val monitor = ActivityLifecycleMonitorRegistry.getInstance()
                    listOf(Stage.RESUMED, Stage.STARTED, Stage.STOPPED, Stage.CREATED, Stage.PAUSED)
                        .flatMap { monitor.getActivitiesInStage(it).toList() }.distinct()
                        .filter { it is VoiceInputActivity || it is MemoryActivity }.forEach { it.finish() }
                }
            }
            cleanup { scenario?.close() }
            if (primary == null) cleanupProblem?.let { throw it }
        }
    }

    companion object {
        private const val MARKER = "альфа601маркер"
        private const val NOTE = "Купить чай альфа601маркер."
    }
}
