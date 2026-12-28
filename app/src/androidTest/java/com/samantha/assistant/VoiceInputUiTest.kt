package com.samantha.assistant

import android.widget.TextView

import android.widget.Button

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VoiceInputUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val permissions = listOf(Manifest.permission.RECORD_AUDIO,
        Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)

    @Test
    fun opensWithoutPermissionsAndReturnsWithoutCapture() {
        permissions.forEach { assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(it)) }
        ActivityScenario.launch(MainActivity::class.java).use {
            checkNotNull(device.wait(Until.findObject(By.res(context.packageName, "open_voice_button")), WAIT_MS)).click()
            assertDisabled(context.getString(R.string.permissions_required))
            captureScreenshot("voice-empty.png")
            device.executeShellCommand("input keyevent KEYCODE_BACK")
            assertTrue(device.wait(Until.hasObject(By.res(context.packageName, "open_voice_button")), WAIT_MS))
            assertFalse(AudioDiagnosticService.snapshot.running)
            assertFalse(DictationCoordinator.isBusy())
        }
    }

    @Test
    fun permissionsWithoutHeadsetKeepVoiceCaptureDisabledAfterRecreation() {
        permissions.forEach { instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it) }
        val headsetTypes = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET)
        assertTrue(context.getSystemService(AudioManager::class.java).availableCommunicationDevices.none { it.type in headsetTypes })
        ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            assertDisabled(context.getString(R.string.voice_no_headset))
            captureScreenshot("voice-no-headset.png")
            scenario.recreate()
            assertDisabled(context.getString(R.string.voice_no_headset))
        }
        assertFalse(AudioDiagnosticService.snapshot.running)
        assertFalse(DictationCoordinator.isBusy())
    }

    private fun assertDisabled(message: String) {
        UiTestViewport.reveal(R.id.voice_status)
        assertTrue(device.wait(Until.hasObject(By.res(context.packageName, "voice_status").text(message)), WAIT_MS))
        UiTestViewport.reveal(R.id.voice_start_button)
        assertTrue(device.wait(Until.hasObject(By.res(context.packageName, "voice_start_button").enabled(false)), WAIT_MS))
        UiTestViewport.reveal(R.id.voice_finish_button)
        assertTrue(device.wait(Until.hasObject(By.res(context.packageName, "voice_finish_button").enabled(false)), WAIT_MS))
        assertFalse(AudioDiagnosticService.snapshot.running)
    }

    private fun captureScreenshot(name: String) {
        require(name in setOf("voice-empty.png", "voice-no-headset.png"))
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
                "voice-empty.png" -> Triple("", "", listOf<String>())
                "voice-no-headset.png" -> Triple("", "", listOf<String>())
                else -> error("Unapproved synthetic screenshot")
            }
            org.junit.Assert.assertEquals(expected.first, activity.findViewById<TextView>(R.id.voice_transcript).text.toString())
            org.junit.Assert.assertEquals(expected.second, activity.findViewById<TextView>(R.id.voice_command_argument).text.toString())
            val results = activity.findViewById<android.widget.LinearLayout>(R.id.voice_command_results)
            org.junit.Assert.assertEquals(expected.third, (0 until results.childCount).map { (results.getChildAt(it) as TextView).text.toString() })
            val notes = AndroidMemoryStorage(context).repository().all().map { it.text }.sorted()
            val expectedNotes = when (name) {
                "voice-empty.png" -> listOf<String>()
                "voice-no-headset.png" -> listOf<String>()
                else -> error("Unapproved synthetic repository")
            }
            org.junit.Assert.assertEquals(expectedNotes.sorted(), notes)
            val commandStatus = when (name) {
                "voice-empty.png" -> ""
                "voice-no-headset.png" -> ""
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
            instrumentation.runOnMainSync {
                val activity = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).filterIsInstance<VoiceInputActivity>().single()
                prepare(activity)
            }
            instrumentation.waitForIdleSync()
            val path = "/sdcard/Download/samantha-ui/$name"
            device.executeShellCommand("mkdir -p /sdcard/Download/samantha-ui")
            device.executeShellCommand("rm -f $path")
            device.executeShellCommand("screencap -p $path")
            val size = device.executeShellCommand("stat -c%s $path").trim().toLongOrNull()
            assertTrue(size != null && size >= 8)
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

    companion object { private const val WAIT_MS = 15_000L }
}
