package com.samantha.assistant

import android.Manifest
import android.graphics.Rect
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.samantha.core.DictationProposal
import com.samantha.core.DictationSession
import com.samantha.core.MemoryNote
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** UI tests never construct a TTS engine. The emulator has no eligible headset. */
@RunWith(AndroidJUnit4::class)
class SpeechUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val repository get() = AndroidMemoryStorage(context).repository()

    @Test
    fun confirmedSaveOffersExplicitSpeechButNoHeadsetCannotCreateAnEngine() {
        grantPermissions()
        val factories = AtomicInteger()
        ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            scenario.onActivity { it.speechFactory = { factories.incrementAndGet(); error("No engine without a headset") } }
            val result = propose(scenario, "Запомни: $NOTE")
            scenario.onActivity { activity ->
                assertFalse(activity.findViewById<View>(R.id.speech_controls).isShown)
                activity.findViewById<Button>(R.id.voice_command_confirm).performClick()
            }
            assertTrue(device.wait(Until.hasObject(By.res(context.packageName, "voice_command_status")
                .text(context.getString(R.string.voice_command_saved))), WAIT))
            assertBlocked(scenario)
            scenario.onActivity { it.findViewById<Button>(R.id.speech_start_button).performClick() }
            assertEquals(0, factories.get())
            assertEquals(listOf(NOTE), repository.all().map { it.text })
            screenshot(scenario, "speech-saved-no-headset.png")
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            scenario.onActivity { activity ->
                activity.showProposal(result.first, result.second)
                assertFalse(activity.findViewById<View>(R.id.speech_controls).isShown)
            }
            assertEquals(0, factories.get())
        }
        assertFalse(AudioRuntime.isBusy())
    }

    @Test
    fun confirmedSearchOffersGenericCountAndRecreationDiscardsSpeechOffer() {
        grantPermissions()
        repository.save(MemoryNote("00000000-0000-0000-0000-000000000022", 22, NOTE))
        val before = repository.all()
        ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            scenario.onActivity { it.speechFactory = { error("No native or fake speech may start automatically") } }
            val result = propose(scenario, "Моя память: фильтр")
            scenario.onActivity { activity ->
                assertFalse(activity.findViewById<View>(R.id.speech_controls).isShown)
                activity.findViewById<Button>(R.id.voice_command_confirm).performClick()
            }
            assertTrue(device.wait(Until.hasObject(By.res(context.packageName, "voice_command_status")
                .text(context.getString(R.string.voice_command_count, 1))), WAIT))
            assertBlocked(scenario)
            screenshot(scenario, "speech-search-no-headset.png")
            scenario.recreate()
            scenario.onActivity { activity ->
                activity.speechFactory = { error("A stale offer cannot initialize speech") }
                activity.showProposal(result.first, result.second)
                assertFalse(activity.findViewById<View>(R.id.speech_controls).isShown)
            }
            assertEquals(before, repository.all())
        }
        assertFalse(AudioRuntime.isBusy())
    }

    @Test
    fun missingPermissionsAndUnsupportedProposalNeverOfferSpeech() {
        ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            scenario.onActivity { it.speechFactory = { error("Permission denial cannot initialize speech") } }
            propose(scenario, "Запомни: $NOTE")
            scenario.onActivity { assertFalse(it.findViewById<View>(R.id.speech_controls).isShown) }
        }
        grantPermissions()
        ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            scenario.onActivity { it.speechFactory = { error("Unknown command cannot initialize speech") } }
            propose(scenario, "Найди в интернете погоду")
            scenario.onActivity { assertFalse(it.findViewById<View>(R.id.speech_controls).isShown) }
        }
        assertTrue(repository.all().isEmpty())
        assertFalse(AudioRuntime.isBusy())
    }

    private fun assertBlocked(scenario: ActivityScenario<VoiceInputActivity>) {
        scenario.onActivity { activity ->
            assertTrue(activity.findViewById<View>(R.id.speech_controls).isShown)
            assertFalse(activity.findViewById<Button>(R.id.speech_start_button).isEnabled)
            assertFalse(activity.findViewById<Button>(R.id.speech_stop_button).isEnabled)
            assertEquals(context.getString(R.string.speech_no_headset),
                activity.findViewById<TextView>(R.id.speech_status).text.toString())
        }
    }

    private fun propose(scenario: ActivityScenario<VoiceInputActivity>, text: String): Pair<DictationSession, DictationProposal> {
        var result: Pair<DictationSession, DictationProposal>? = null
        scenario.onActivity { activity ->
            val owner = DictationSession(900_000) { 0L }
            activity.bindSession(owner)
            assertTrue(owner.confirmRoute(owner.token))
            assertTrue(owner.append(owner.token, shortArrayOf(123), 1))
            assertTrue(owner.finishCapture(owner.token))
            val pcm = checkNotNull(owner.captureReleased(owner.token, true))
            try {
                val proposal = checkNotNull(owner.complete(owner.token, text))
                result = owner to proposal
                activity.showProposal(owner, proposal)
            } finally { pcm.bytes.fill(0) }
        }
        return checkNotNull(result)
    }

    private fun grantPermissions() {
        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.POST_NOTIFICATIONS).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
        }
    }

    private fun screenshot(scenario: ActivityScenario<VoiceInputActivity>, name: String) {
        require(name in setOf("speech-saved-no-headset.png", "speech-search-no-headset.png"))
        scenario.onActivity { activity ->
            val view = activity.findViewById<View>(R.id.speech_controls)
            view.requestRectangleOnScreen(Rect(0, 0, view.width, view.height), true)
        }
        device.waitForIdle()
        var screenshotHost: VoiceInputActivity? = null
        fun prepare(activity: VoiceInputActivity) {
            org.junit.Assert.assertEquals(context.packageName, activity.packageName)
            org.junit.Assert.assertEquals(VoiceInputActivity::class.java.name, activity.componentName.className)
            org.junit.Assert.assertTrue(activity.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0)
            val resumed = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).filterIsInstance<VoiceInputActivity>().single()
            org.junit.Assert.assertSame(activity, resumed)
            org.junit.Assert.assertTrue(activity.findViewById<Button>(R.id.voice_route_memory).isSelected)
            org.junit.Assert.assertTrue(activity.findViewById<android.view.View>(R.id.voice_question_input) == null)
            org.junit.Assert.assertTrue(activity.findViewById<android.view.View>(R.id.voice_question_answer) == null)
            val expected = when (name) {
                "speech-saved-no-headset.png" -> Triple("Запомни: Проверить фильтр в тестовой заметке.", "Проверить фильтр в тестовой заметке.", listOf<String>())
                "speech-search-no-headset.png" -> Triple("Моя память: фильтр", "фильтр", listOf<String>("Проверить фильтр в тестовой заметке."))
                else -> error("Unapproved synthetic screenshot")
            }
            org.junit.Assert.assertEquals(expected.first, activity.findViewById<TextView>(R.id.voice_transcript).text.toString())
            org.junit.Assert.assertEquals(expected.second, activity.findViewById<TextView>(R.id.voice_command_argument).text.toString())
            val results = activity.findViewById<android.widget.LinearLayout>(R.id.voice_command_results)
            org.junit.Assert.assertEquals(expected.third, (0 until results.childCount).map { (results.getChildAt(it) as TextView).text.toString() })
            val notes = AndroidMemoryStorage(context).repository().all().map { it.text }.sorted()
            val expectedNotes = when (name) {
                "speech-saved-no-headset.png" -> listOf<String>("Проверить фильтр в тестовой заметке.")
                "speech-search-no-headset.png" -> listOf<String>("Проверить фильтр в тестовой заметке.")
                else -> error("Unapproved synthetic repository")
            }
            org.junit.Assert.assertEquals(expectedNotes.sorted(), notes)
            val commandStatus = when (name) {
                "speech-saved-no-headset.png" -> context.getString(R.string.voice_command_saved)
                "speech-search-no-headset.png" -> context.getString(R.string.voice_command_count, 1)
                else -> error("Unapproved synthetic status")
            }
            org.junit.Assert.assertEquals(commandStatus, activity.findViewById<TextView>(R.id.voice_command_status).text.toString())
            org.junit.Assert.assertTrue(activity.findViewById<TextView>(R.id.voice_status).text.toString() in setOf("",
                context.getString(R.string.permissions_required), context.getString(R.string.voice_no_headset),
                context.getString(R.string.voice_ready), context.getString(R.string.voice_review)))
            org.junit.Assert.assertFalse(AudioDiagnosticService.snapshot.running)
            org.junit.Assert.assertFalse(DictationCoordinator.isBusy())
            org.junit.Assert.assertFalse(AudioRuntime.isBusy())
            org.junit.Assert.assertFalse(InferenceRuntime.isBusy())
            org.junit.Assert.assertTrue(activity.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE != 0)
            screenshotHost = activity
            activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        }
        var captureFailure: Throwable? = null
        try {
            scenario.onActivity { prepare(it) }
            instrumentation.waitForIdleSync()
            val path = "/sdcard/Download/samantha-ui/$name"
            device.executeShellCommand("mkdir -p /sdcard/Download/samantha-ui")
            device.executeShellCommand("rm -f $path")
            device.executeShellCommand("screencap -p $path")
            assertTrue(device.executeShellCommand("stat -c%s $path").trim().toLong() >= 8)
        } catch (failure: Throwable) {
            captureFailure = failure
            throw failure
        } finally {
            try {
                screenshotHost?.let { host ->
                    instrumentation.runOnMainSync {
                        host.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                        org.junit.Assert.assertTrue(host.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE != 0)
                    }
                }
            } catch (restoration: Throwable) {
                val primary = captureFailure
                if (primary != null) primary.addSuppressed(restoration) else throw restoration
            }
        }
    }

    companion object {
        private const val WAIT = 15_000L
        private const val NOTE = "Проверить фильтр в тестовой заметке."
    }
}
