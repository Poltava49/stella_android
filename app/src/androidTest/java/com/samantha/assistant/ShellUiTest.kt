package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.util.TypedValue
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Real Activity/navigation journeys. No native speech engine or microphone is started. */
@RunWith(AndroidJUnit4::class)
class ShellUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val monitor = ActivityLifecycleMonitorRegistry.getInstance()
    private var backObservation: ShellBackObservation? = null
    private val permissions = listOf(Manifest.permission.RECORD_AUDIO,
        Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)

    @Before
    fun verifyCleanState() {
        permissions.forEach { assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(it)) }
        assertNoAudio()
    }

    @Test
    fun launcherShowsHomeWithoutPermissionDialogsOrAudio() {
        val intent = checkNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
        assertEquals(HomeActivity::class.java.name, intent.component?.className)
        ActivityScenario.launch<HomeActivity>(intent).use { scenario ->
            waitForScreen(HomeActivity::class.java)
            assertTrue(device.wait(Until.hasObject(By.res(context.packageName, "shell_home_status")
                .text(context.getString(R.string.shell_access_required))), WAIT_MS))
            scenario.onActivity { activity ->
                assertTrue(activity.findViewById<TextView>(R.id.shell_home_title).isAccessibilityHeading)
                assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO,
                    activity.findViewById<View>(R.id.shell_presence).importantForAccessibility)
            }
            permissions.forEach { assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(it)) }
            assertFalse(device.hasObject(By.pkg("com.android.permissioncontroller")))
            assertFalse(device.hasObject(By.pkg("com.google.android.permissioncontroller")))
            // The baseline primary action must fit without any programmatic scrolling.
            assertControlGeometry(R.id.shell_say_button)
            assertNoAudio()
            screenshot("shell-home.png")
        }
    }

    @Test
    fun sayOpensStoppedVoiceAndBackReturnsTheSameHome() {
        ActivityScenario.launch(HomeActivity::class.java).use { scenario ->
            var home: HomeActivity? = null
            scenario.onActivity { home = it }
            click(R.id.shell_say_button)
            waitForScreen(VoiceInputActivity::class.java)
            show(R.id.voice_status)
            assertTrue(device.wait(Until.hasObject(By.res(context.packageName, "voice_status")
                .text(context.getString(R.string.permissions_required))), WAIT_MS))
            onResumed(VoiceInputActivity::class.java) { activity ->
                assertFalse(activity.findViewById<Button>(R.id.voice_start_button).isEnabled)
                assertEquals("", activity.findViewById<TextView>(R.id.voice_transcript).text.toString())
            }
            assertNoAudio()
            back()
            waitForScreen(HomeActivity::class.java)
            scenario.onActivity { assertSame(home, it) }
        }
    }

    @Test
    fun memoryNeedsNoAudioPermissionAndTabDepartureClearsTheDraft() {
        ActivityScenario.launch(HomeActivity::class.java).use {
            click(R.id.os1_nav_memory)
            waitForScreen(MemoryActivity::class.java)
            show(R.id.memory_status)
            assertTrue(device.wait(Until.hasObject(By.res(context.packageName, "memory_status")
                .text(context.getString(R.string.memory_count, 0))), WAIT_MS))
            val stopped = CountDownLatch(1)
            lateinit var callback: ActivityLifecycleCallback
            onResumed(MemoryActivity::class.java) { activity ->
                activity.findViewById<EditText>(R.id.memory_input).setText("Несохранённая мысль для проверки")
                activity.findViewById<EditText>(R.id.memory_query).setText("Личный запрос для проверки")
                callback = ActivityLifecycleCallback { changed, stage ->
                    if (changed === activity && stage == Stage.STOPPED) stopped.countDown()
                }
                monitor.addLifecycleCallback(callback)
            }
            try {
                click(R.id.os1_nav_settings)
                waitForScreen(SettingsActivity::class.java)
                assertTrue("Memory must actually stop before checking the next visit",
                    stopped.await(WAIT_MS, TimeUnit.MILLISECONDS))
                click(R.id.os1_nav_memory)
                waitForScreen(MemoryActivity::class.java)
                onResumed(MemoryActivity::class.java) { activity ->
                    assertEquals("", activity.findViewById<EditText>(R.id.memory_input).text.toString())
                    assertEquals("", activity.findViewById<EditText>(R.id.memory_query).text.toString())
                }
                permissions.forEach { assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(it)) }
                assertNoAudio()
                back()
                waitForScreen(HomeActivity::class.java)
            } finally {
                instrumentation.runOnMainSync { monitor.removeLifecycleCallback(callback) }
            }
        }
    }

    @Test
    fun repeatedTabsAndCurrentTabDoNotAccumulateSections() {
        ActivityScenario.launch(HomeActivity::class.java).use { scenario ->
            var original: HomeActivity? = null
            scenario.onActivity { original = it }
            click(R.id.os1_nav_home)
            scenario.onActivity { assertSame(original, it) }
            repeat(3) {
                click(R.id.os1_nav_memory)
                waitSingleSection(MemoryActivity::class.java)
                click(R.id.os1_nav_settings)
                waitSingleSection(SettingsActivity::class.java)
                var settings: SettingsActivity? = null
                onResumed(SettingsActivity::class.java) { settings = it }
                click(R.id.os1_nav_settings)
                onResumed(SettingsActivity::class.java) { assertSame(settings, it) }
                click(R.id.os1_nav_memory)
                waitSingleSection(MemoryActivity::class.java)
                click(R.id.os1_nav_home)
                waitSingleSection(HomeActivity::class.java)
                scenario.onActivity { assertSame(original, it) }
            }
            assertNoAudio()
            back()
            assertTrue("Back from the root must leave the app, not reveal another section",
                device.wait(Until.gone(By.pkg(context.packageName)), WAIT_MS))
        }
    }

    @Test
    fun settingsRefreshActualPermissionsAfterRecreationAndShowFullMitNotice() {
        ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
            waitForScreen(SettingsActivity::class.java)
            assertPermission(R.id.shell_permission_microphone, R.string.shell_microphone, false)
            assertPermission(R.id.shell_permission_bluetooth, R.string.shell_bluetooth, false)
            assertPermission(R.id.shell_permission_notifications, R.string.shell_notifications, false)
            screenshot("shell-settings.png")
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
            assertEquals(PackageManager.PERMISSION_GRANTED, context.checkSelfPermission(Manifest.permission.RECORD_AUDIO))
            scenario.recreate()
            waitForScreen(SettingsActivity::class.java)
            assertPermission(R.id.shell_permission_microphone, R.string.shell_microphone, true)
            assertPermission(R.id.shell_permission_bluetooth, R.string.shell_bluetooth, false)
            assertPermission(R.id.shell_permission_notifications, R.string.shell_notifications, false)
            click(R.id.shell_license_button)
            assertTrue(device.wait(Until.hasObject(By.res("android", "message").textContains("MIT License")), WAIT_MS))
            assertTrue(device.hasObject(By.res("android", "message")
                .textContains("Copyright (c) 2026 Nicholas Vasilescu")))
            checkNotNull(device.wait(Until.findObject(By.res("android", "button1")), WAIT_MS)).click()
            assertTrue(device.wait(Until.gone(By.res("android", "message")), WAIT_MS))
            assertNoAudio()
        }
    }

    @Test
    fun systemSettingsOpenOnlyOnTapAndBackReturnsToSettings() {
        ActivityScenario.launch(HomeActivity::class.java).use {
            click(R.id.os1_nav_settings)
            waitForScreen(SettingsActivity::class.java)
            for (id in listOf(R.id.shell_app_settings_button, R.id.shell_android_settings_button)) {
                click(id)
                assertTrue("An explicit settings action must reach Android settings",
                    device.wait(Until.hasObject(By.pkg("com.android.settings")), WAIT_MS))
                back()
                assertTrue(device.wait(Until.gone(By.pkg("com.android.settings")), WAIT_MS))
                waitForScreen(SettingsActivity::class.java)
            }
            permissions.forEach { assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(it)) }
            assertNoAudio()
        }
    }

    @Test
    fun diagnosticsRemainReachableAndBackReturnsThroughSettingsToHome() {
        ActivityScenario.launch(HomeActivity::class.java).use {
            val observation = ShellBackObservation()
            backObservation = observation
            var primary: Throwable? = null
            try {
                click(R.id.os1_nav_settings)
                waitForScreen(SettingsActivity::class.java)
                click(R.id.shell_diagnostics_button)
                waitForScreen(MainActivity::class.java)
                show(R.id.status_text)
                assertTrue(device.wait(Until.hasObject(By.res(context.packageName, "status_text")
                    .text(context.getString(R.string.permissions_required))), WAIT_MS))
                onResumed(MainActivity::class.java) { assertFalse(it.findViewById<Button>(R.id.start_capture_button).isEnabled) }
                assertNoAudio()
                observedBack(1)
                waitForScreen(SettingsActivity::class.java)
                observedBack(2)
                waitForScreen(HomeActivity::class.java)
            } catch (error: Throwable) {
                primary = error
                throw error
            } finally {
                backObservation = null
                observation.finish(primary) { line ->
                    instrumentation.sendStatus(0, android.os.Bundle().apply { putString("stream", line + "\n") })
                }
            }
        }
    }

    @Test
    fun fontScaleTwoAndLandscapeKeepRequiredActionsUnclippedAndTouchable() {
        val originalFont = setting("font_scale")
        val originalAutoRotate = setting("accelerometer_rotation")
        val originalUserRotation = setting("user_rotation")
        val originalRotation = device.displayRotation
        try {
            device.executeShellCommand("settings put system accelerometer_rotation 0")
            device.executeShellCommand("settings put system user_rotation 0")
            device.executeShellCommand("settings put system font_scale 2.0")
            ActivityScenario.launch(HomeActivity::class.java).use {
                waitConfiguration(Configuration.ORIENTATION_PORTRAIT, 2f)
                assertTouchable(R.id.shell_say_button)
                navigationTouchable()
                screenshot("shell-large-font.png")
                click(R.id.shell_say_button)
                waitForScreen(VoiceInputActivity::class.java)
                back()
                waitForScreen(HomeActivity::class.java)
                device.executeShellCommand("settings put system user_rotation 1")
                waitConfiguration(Configuration.ORIENTATION_LANDSCAPE, 2f)
                assertTouchable(R.id.shell_say_button)
                navigationTouchable()
                screenshot("shell-landscape.png")
                click(R.id.os1_nav_settings)
                waitForScreen(SettingsActivity::class.java)
                listOf(R.id.shell_app_settings_button, R.id.shell_android_settings_button,
                    R.id.shell_diagnostics_button, R.id.shell_license_button).forEach(::assertTouchable)
                navigationTouchable()
                click(R.id.os1_nav_memory)
                waitForScreen(MemoryActivity::class.java)
                show(R.id.memory_status)
                assertTrue("Memory must finish its real initial load before actions are checked",
                    device.wait(Condition<UiDevice, Boolean> {
                        var ready = false
                        onResumed(MemoryActivity::class.java) { activity ->
                            ready = activity.findViewById<TextView>(R.id.memory_status).text.toString() ==
                                activity.getString(R.string.memory_count, 0) &&
                                activity.findViewById<Button>(R.id.memory_save_button).isEnabled
                        }
                        ready
                    }, WAIT_MS))
                listOf(R.id.memory_save_button, R.id.memory_cancel_button, R.id.memory_search_button)
                    .forEach(::assertTouchable)
                navigationTouchable()
                assertNoAudio()
            }
        } finally {
            restoreSetting("font_scale", originalFont)
            restoreSetting("user_rotation", originalUserRotation)
            restoreSetting("accelerometer_rotation", originalAutoRotate)
            val expectedFont = originalFont.toFloatOrNull() ?: 1f
            assertTrue("The emulator font scale must be restored", device.wait(Condition<UiDevice, Boolean> {
                kotlin.math.abs(context.resources.configuration.fontScale - expectedFont) < 0.01f
            }, WAIT_MS))
            assertTrue("The emulator rotation must be restored", device.wait(Condition<UiDevice, Boolean> {
                device.displayRotation == originalRotation
            }, WAIT_MS))
        }
    }

    private fun assertPermission(id: Int, label: Int, granted: Boolean) {
        show(id)
        val text = context.getString(R.string.shell_permission_state, context.getString(label),
            context.getString(if (granted) R.string.shell_permission_allowed else R.string.shell_permission_denied))
        assertTrue(device.wait(Until.hasObject(By.res(context.packageName, context.resources.getResourceEntryName(id))
            .text(text)), WAIT_MS))
    }

    private fun assertNoAudio() {
        assertFalse(AudioDiagnosticService.snapshot.running)
        assertFalse(DictationCoordinator.isBusy())
        assertNull(AudioRuntime.ownership.snapshot.owner)
    }

    private fun waitForScreen(type: Class<out Activity>) {
        assertTrue("Expected resumed ${type.simpleName}", device.wait(Condition<UiDevice, Boolean> {
            var found = false
            instrumentation.runOnMainSync {
                backObservation?.snapshotReached()
                found = monitor.getActivitiesInStage(Stage.RESUMED).any(type::isInstance)
            }
            found
        }, WAIT_MS))
    }

    private fun <T : Activity> onResumed(type: Class<T>, action: (T) -> Unit) {
        instrumentation.runOnMainSync {
            backObservation?.snapshotReached()
            val activity = monitor.getActivitiesInStage(Stage.RESUMED).firstOrNull(type::isInstance)
            assertNotNull("Expected a resumed ${type.simpleName}", activity)
            action(checkNotNull(type.cast(checkNotNull(activity))))
        }
    }

    private fun waitSingleSection(expected: Class<out Activity>) {
        waitForScreen(expected)
        assertTrue("Exactly one Home and one selected section may remain", device.wait(Condition<UiDevice, Boolean> {
            var valid = false
            instrumentation.runOnMainSync {
                val alive = Stage.values().filter { it != Stage.PRE_ON_CREATE && it != Stage.DESTROYED }
                    .flatMap { monitor.getActivitiesInStage(it) }.distinct()
                val homes = alive.count { it is HomeActivity }
                val sections = alive.filter { it is SettingsActivity || it is MemoryActivity }
                valid = homes == 1 && if (expected == HomeActivity::class.java) sections.isEmpty()
                    else sections.size == 1 && expected.isInstance(sections.single())
            }
            valid
        }, WAIT_MS))
    }

    private fun show(id: Int): UiObject2 {
        val name = context.resources.getResourceEntryName(id)
        assertTrue("The target view must be laid out: $name", device.wait(Condition<UiDevice, Boolean> {
            var ready = false
            instrumentation.runOnMainSync {
                val activity = monitor.getActivitiesInStage(Stage.RESUMED).firstOrNull()
                val view = activity?.findViewById<View>(id)
                if (view != null && view.width > 0 && view.height > 0) {
                    view.requestRectangleOnScreen(Rect(0, 0, view.width, view.height), true)
                    ready = true
                }
            }
            ready
        }, WAIT_MS))
        return checkNotNull(device.wait(Until.findObject(By.res(context.packageName, name)), WAIT_MS)) {
            "Expected accessible visible $name"
        }
    }

    private fun click(id: Int) { show(id).click() }

    private fun assertTouchable(id: Int) {
        show(id)
        assertControlGeometry(id)
    }

    private fun assertControlGeometry(id: Int) {
        instrumentation.runOnMainSync {
            val activity = checkNotNull(monitor.getActivitiesInStage(Stage.RESUMED).firstOrNull())
            val view = activity.findViewById<View>(id)
            val visible = Rect()
            val shown = view.getGlobalVisibleRect(visible)
            val scroll = activity.findViewById<android.widget.ScrollView>(R.id.os1_scroll)
            val config = activity.resources.configuration
            val geometry = "id=${activity.resources.getResourceEntryName(id)} " +
                "measured=${view.width}x${view.height} visible=$visible " +
                "root=${view.rootView.width}x${view.rootView.height} " +
                "scrollHeight=${scroll?.height} scrollY=${scroll?.scrollY} " +
                "windowDp=${config.screenWidthDp}x${config.screenHeightDp} font=${config.fontScale}"
            assertTrue("The entire control must be visible: $geometry", shown)
            assertTrue("The control must not be clipped horizontally: $geometry", visible.width() >= view.width - 1)
            assertTrue("The control must not be clipped vertically: $geometry", visible.height() >= view.height - 1)
            val minimum = UiStyle.dp(activity, 48)
            assertTrue("Touch width must be at least48dp", view.width >= minimum)
            assertTrue("Touch height must be at least48dp", view.height >= minimum)
            assertTrue(view.isEnabled && view.isClickable)
            val text = view as TextView
            assertTrue("The action needs a readable Russian label", text.text.isNotBlank())
            val layout = checkNotNull(text.layout)
            assertTrue("All label lines must fit vertically",
                layout.height <= text.height - text.compoundPaddingTop - text.compoundPaddingBottom)
            for (line in 0 until layout.lineCount) assertEquals("Labels may not be ellipsized", 0, layout.getEllipsisCount(line))
            val minimumText = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f,
                activity.resources.displayMetrics)
            assertTrue("Buttons keep the specified16sp text size", text.textSize >= minimumText - 0.5f)
        }
    }

    private fun navigationTouchable() {
        listOf(R.id.os1_nav_home, R.id.os1_nav_memory, R.id.os1_nav_settings).forEach(::assertTouchable)
    }

    private fun waitConfiguration(orientation: Int, fontScale: Float) {
        assertTrue("Expected the actual requested configuration", device.wait(Condition<UiDevice, Boolean> {
            var matches = false
            instrumentation.runOnMainSync {
                val activity = monitor.getActivitiesInStage(Stage.RESUMED).filterIsInstance<HomeActivity>().firstOrNull()
                matches = activity != null && activity.resources.configuration.orientation == orientation &&
                    kotlin.math.abs(activity.resources.configuration.fontScale - fontScale) < 0.01f
            }
            matches
        }, WAIT_MS))
    }

    private fun setting(name: String): String = device.executeShellCommand("settings get system $name").trim()

    private fun restoreSetting(name: String, value: String) {
        if (value == "null") device.executeShellCommand("settings delete system $name")
        else {
            require(value.matches(Regex("[0-9.]+")))
            device.executeShellCommand("settings put system $name $value")
        }
    }

    private fun observedBack(index: Int) {
        backObservation?.command(index, ShellBackObservation.CommandStatus.REQUESTED)
        try {
            back()
        } catch (error: Throwable) {
            backObservation?.command(index, ShellBackObservation.CommandStatus.THREW)
            throw error
        }
        backObservation?.command(index, ShellBackObservation.CommandStatus.RETURNED)
    }

    private fun back() { device.executeShellCommand("input keyevent KEYCODE_BACK") }

    private fun screenshot(name: String) {
        require(name in setOf("shell-home.png", "shell-settings.png", "shell-large-font.png", "shell-landscape.png"))
        val directory = "/sdcard/Download/samantha-ui"
        val path = "$directory/$name"
        device.executeShellCommand("mkdir -p $directory")
        device.executeShellCommand("rm -f $path")
        device.executeShellCommand("screencap -p $path")
        val size = device.executeShellCommand("stat -c%s $path").trim().toLongOrNull()
        assertTrue("Screenshot must be newly created", size != null && size >= 8L)
    }

    companion object { private const val WAIT_MS = 15_000L }
}
