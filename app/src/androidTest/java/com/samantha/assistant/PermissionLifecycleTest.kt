package com.samantha.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.provider.Settings
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.util.regex.Pattern
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Orchestrator clears target data outside its process after each independent test. */
@RunWith(AndroidJUnit4::class)
class PermissionLifecycleTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val permissions = listOf(
        Manifest.permission.RECORD_AUDIO,
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.POST_NOTIFICATIONS,
    )

    @Before
    fun verifyCleanPermissionState() {
        permissions.forEach { permission ->
            assertEquals("Orchestrator must reset $permission", PackageManager.PERMISSION_DENIED,
                context.checkSelfPermission(permission))
        }
        assertFalse(AudioDiagnosticService.snapshot.running)
    }

    @Test
    fun cleanLaunchRequiresPermissionsAndDisablesCapture() {
        ActivityScenario.launch(MainActivity::class.java).use {
            assertStoppedWithoutPermission()
            captureScreenshot("clean-launch.png")
        }
    }

    @Test
    fun denyingSystemMicrophonePromptKeepsCaptureStopped() {
        grantPermissions(permissions.filter { it != Manifest.permission.RECORD_AUDIO })
        ActivityScenario.launch(MainActivity::class.java).use {
            UiTestViewport.reveal(R.id.refresh_devices_button)
            val refresh = By.res(context.packageName, "refresh_devices_button")
            checkNotNull(device.wait(Until.findObject(refresh), WAIT_MS)).click()
            val denySelector = By.res(Pattern.compile(
                "com\\.(android|google\\.android)\\.permissioncontroller:id/permission_deny_button"))
            val deny = device.wait(Until.findObject(denySelector), WAIT_MS)
            checkNotNull(deny) { "Expected the system microphone permission dialog" }
            device.waitForIdle(WAIT_MS)
            val denyBounds = deny.visibleBounds
            assertFalse("System deny button must have visible bounds", denyBounds.isEmpty)
            device.executeShellCommand("input tap ${denyBounds.centerX()} ${denyBounds.centerY()}")
            assertTrue("System dialog should close", device.wait(Until.gone(denySelector), WAIT_MS))
            assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.RECORD_AUDIO))
            assertStoppedWithoutPermission()
            captureScreenshot("microphone-denied.png")
        }
    }

    @Test
    fun grantedPermissionsWithoutHeadsetKeepCaptureDisabled() {
        grantPermissions(permissions)
        assertNoHeadset()
        ActivityScenario.launch(MainActivity::class.java).use {
            UiTestViewport.reveal(R.id.refresh_devices_button)
            val refresh = By.res(context.packageName, "refresh_devices_button")
            checkNotNull(device.wait(Until.findObject(refresh), WAIT_MS)).click()
            assertStoppedWithPermission()
            captureScreenshot("granted-no-headset.png")
        }
    }

    @Test
    fun homeSettingsAndRecreationPreserveStoppedState() {
        grantPermissions(permissions)
        assertNoHeadset()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertStoppedWithPermission()
            device.executeShellCommand("input keyevent KEYCODE_HOME")
            assertTrue("App should leave foreground", device.wait(Until.gone(By.pkg(context.packageName)), WAIT_MS))
            // This journey owns diagnostics; the new Home launcher is covered by ShellUiTest.
            val launchIntent = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            context.startActivity(launchIntent)
            assertStoppedWithPermission()
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            assertTrue("App settings should open", device.wait(Until.hasObject(By.pkg("com.android.settings")), WAIT_MS))
            device.executeShellCommand("input keyevent KEYCODE_BACK")
            assertTrue("App settings should leave foreground after Back",
                device.wait(Until.gone(By.pkg("com.android.settings")), WAIT_MS))
            assertStoppedWithPermission()
            scenario.recreate()
            assertStoppedWithPermission()
            captureScreenshot("recreated.png")
        }
    }

    private fun captureScreenshot(name: String) {
        require(name in setOf("clean-launch.png", "microphone-denied.png", "granted-no-headset.png", "recreated.png"))
        val directory = "/sdcard/Download/samantha-ui"
        val path = "$directory/$name"
        device.executeShellCommand("mkdir -p $directory")
        device.executeShellCommand("rm -f $path")
        device.executeShellCommand("screencap -p $path")
        val size = device.executeShellCommand("stat -c%s $path").trim().toLongOrNull()
        assertTrue("Screenshot must be a new file of at least eight bytes at $path", size != null && size >= 8L)
    }

    private fun grantPermissions(selected: List<String>) {
        selected.forEach { permission ->
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, permission)
            assertEquals("Permission must actually be granted", PackageManager.PERMISSION_GRANTED,
                context.checkSelfPermission(permission))
        }
    }

    private fun assertNoHeadset() {
        val headsetTypes = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET)
        assertTrue("This scenario requires an emulator without a headset",
            context.getSystemService(AudioManager::class.java).availableCommunicationDevices.none { it.type in headsetTypes })
    }

    private fun assertStoppedWithoutPermission() {
        UiTestViewport.reveal(R.id.status_text)
        assertTrue("Permission explanation should be visible", device.wait(Until.hasObject(
            By.res(context.packageName, "status_text").text(context.getString(R.string.permissions_required))), WAIT_MS))
        assertCaptureDisabled()
    }

    private fun assertStoppedWithPermission() {
        UiTestViewport.reveal(R.id.status_text)
        permissions.forEach { permission ->
            assertEquals(PackageManager.PERMISSION_GRANTED, context.checkSelfPermission(permission))
        }
        assertTrue("Stopped state should be visible", device.wait(Until.hasObject(
            By.res(context.packageName, "status_text").textContains("Остановлено")), WAIT_MS))
        assertCaptureDisabled()
    }

    private fun assertCaptureDisabled() {
        UiTestViewport.reveal(R.id.start_capture_button)
        assertTrue("Start must be disabled", device.wait(Until.hasObject(
            By.res(context.packageName, "start_capture_button").enabled(false)), WAIT_MS))
        assertFalse("No capture session may be active", AudioDiagnosticService.snapshot.running)
    }

    companion object {
        private const val WAIT_MS = 15_000L
    }
}
