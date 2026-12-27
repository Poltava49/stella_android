package com.samantha.assistant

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
        val path = "/sdcard/Download/samantha-ui/$name"
        device.executeShellCommand("mkdir -p /sdcard/Download/samantha-ui")
        device.executeShellCommand("rm -f $path")
        device.executeShellCommand("screencap -p $path")
        val size = device.executeShellCommand("stat -c%s $path").trim().toLongOrNull()
        assertTrue(size != null && size >= 8)
    }

    companion object { private const val WAIT_MS = 15_000L }
}
