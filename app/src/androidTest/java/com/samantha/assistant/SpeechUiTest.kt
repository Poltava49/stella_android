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
        val path = "/sdcard/Download/samantha-ui/$name"
        device.executeShellCommand("mkdir -p /sdcard/Download/samantha-ui")
        device.executeShellCommand("rm -f $path")
        device.executeShellCommand("screencap -p $path")
        assertTrue(device.executeShellCommand("stat -c%s $path").trim().toLong() >= 8)
    }

    companion object {
        private const val WAIT = 15_000L
        private const val NOTE = "Проверить фильтр в тестовой заметке."
    }
}
