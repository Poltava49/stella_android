package com.samantha.assistant

import android.app.Activity
import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Intent
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.UiDevice
import com.samantha.core.SpeechMessage
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** M08: actual API33 task/lifecycle navigation after app-global native Back opt-in. */
@RunWith(AndroidJUnit4::class)
class FullSpeechNonHostBackIndependentTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val monitor = ActivityLifecycleMonitorRegistry.getInstance()

    private fun <T> onMain(action: () -> T): T {
        val result = AtomicReference<T>()
        instrumentation.runOnMainSync { result.set(action()) }
        return result.get()
    }

    private fun until(predicate: () -> Boolean) {
        assertTrue("Expected real nonhost task/lifecycle outcome", device.wait(object : Condition<UiDevice, Boolean> {
            override fun apply(device: UiDevice) = predicate()
        }, 15_000L))
    }

    private fun alive(): List<Activity> = Stage.values()
        .filter { it != Stage.PRE_ON_CREATE && it != Stage.DESTROYED }
        .flatMap { monitor.getActivitiesInStage(it) }.distinct()

    private fun <A : Activity> resumed(type: Class<A>): A {
        until { onMain { monitor.getActivitiesInStage(Stage.RESUMED).count(type::isInstance) == 1 } }
        return onMain { type.cast(monitor.getActivitiesInStage(Stage.RESUMED).single(type::isInstance))!! }
    }

    private fun assertNoAudio() {
        assertFalse(AudioRuntime.isBusy()); assertFalse(AudioRuntime.ownership.snapshot.quarantined)
        assertFalse(AudioDiagnosticService.snapshot.running); assertFalse(DictationCoordinator.isBusy())
        assertFalse(InferenceRuntime.isBusy()); assertFalse(InferenceRuntime.isQuarantined())
    }

    private inner class Fixture : AutoCloseable {
        val factories = AtomicInteger()
        private val memory = File(context.noBackupFilesDir, AndroidMemoryStorage.FILE_NAME)
        private val memoryBefore = memory.takeIf { it.isFile }?.readBytes()
        init {
            assertNoAudio()
            assertNull(FullSpeechEnvironment.factory)
            FullSpeechEnvironment.factory = {
                factories.incrementAndGet()
                // A defensive fake prevents any accidental native TTS construction on a regression.
                object : SpeechDriver {
                    override fun initialize(listener: SpeechDriver.Listener) { listener.onInitialized(null) }
                    override fun configureRoute(deviceId: Int) = false
                    override fun routeMatches() = false
                    override fun speak(message: SpeechMessage, utteranceId: String) = false
                    override fun stop() = true
                    override fun shutdown() = true
                    override fun releaseRoute() = true
                }
            }
        }
        fun unchanged() {
            assertNoAudio(); assertEquals(0, factories.get())
            assertEquals(memoryBefore != null, memory.isFile)
            if (memoryBefore != null) assertArrayEquals("Navigation must not change memory bytes", memoryBefore, memory.readBytes())
            assertFalse(device.hasObject(By.res(context.packageName, "full_speech_consent_panel")))
        }
        override fun close() {
            try {
                onMain { alive().forEach { it.finish() } }
                instrumentation.waitForIdleSync()
            } finally { FullSpeechEnvironment.factory = null }
        }
    }

    private fun launcher(fresh: Boolean) {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(ComponentName(context, HomeActivity::class.java))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (fresh) intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        onMain { context.startActivity(intent) }
    }

    private fun task(activity: Activity): ActivityManager.RecentTaskInfo? = try {
        context.getSystemService(ActivityManager::class.java).appTasks.map { it.taskInfo }
            .singleOrNull { it.taskId == activity.taskId }
    } catch (_: IllegalArgumentException) {
        // A task removed by the real CLEAR_TASK can vanish during observation; keep waiting.
        null
    }

    private fun stack(activity: Activity, top: Class<out Activity>, count: Int) {
        until { onMain {
            val info = task(activity)
            info != null && info.baseActivity == ComponentName(context, HomeActivity::class.java) &&
                info.topActivity == ComponentName(context, top) && info.numActivities == count &&
                alive().none { it is AssistEntryActivity }
        } }
    }

    private fun click(viewId: Int) {
        UiTestViewport.reveal(viewId)
        val name = context.resources.getResourceEntryName(viewId)
        checkNotNull(device.findObject(By.res(context.packageName, name))).click()
    }

    @Test fun launcherRootBackBackgroundsTaskAndExplicitReentryIsSafe() {
        Fixture().use { fixture ->
            launcher(true)
            val home = resumed(HomeActivity::class.java)
            onMain {
                assertTrue(home.isTaskRoot)
                assertEquals(Intent.ACTION_MAIN, home.intent.action)
                assertTrue(home.intent.hasCategory(Intent.CATEGORY_LAUNCHER))
            }
            stack(home, HomeActivity::class.java, 1)
            fixture.unchanged()
            device.pressBack()
            until { !device.hasObject(By.pkg(context.packageName)) && onMain {
                monitor.getActivitiesInStage(Stage.RESUMED).none { it is HomeActivity }
            } }
            // Android12+ root launcher Back backgrounds the task; DESTROYED is not required.
            fixture.unchanged()
            launcher(false)
            val returned = resumed(HomeActivity::class.java)
            stack(returned, HomeActivity::class.java, 1)
            onMain {
                assertTrue(returned.isTaskRoot)
                assertNotNull(returned.findViewById<View>(R.id.shell_say_button))
            }
            fixture.unchanged()
        }
    }

    @Test fun diagnosticsAndSettingsBackReturnToTheirRealPreviousNonhosts() {
        Fixture().use { fixture ->
            launcher(true)
            val home = resumed(HomeActivity::class.java)
            click(R.id.os1_nav_settings)
            val settings = resumed(SettingsActivity::class.java)
            stack(settings, SettingsActivity::class.java, 2)
            click(R.id.shell_diagnostics_button)
            val main = resumed(MainActivity::class.java)
            stack(main, MainActivity::class.java, 3)
            fixture.unchanged()
            device.pressBack()
            assertSame(settings, resumed(SettingsActivity::class.java))
            stack(settings, SettingsActivity::class.java, 2)
            device.pressBack()
            assertSame(home, resumed(HomeActivity::class.java))
            stack(home, HomeActivity::class.java, 1)
            click(R.id.os1_nav_settings)
            resumed(SettingsActivity::class.java)
            device.pressBack()
            assertSame(home, resumed(HomeActivity::class.java))
            fixture.unchanged()
        }
    }

    private inner class GatewayProbe : AutoCloseable {
        private val events = linkedMapOf<Activity, MutableList<Stage>>()
        private val callback = ActivityLifecycleCallback { activity, stage ->
            if (activity is AssistEntryActivity) events.getOrPut(activity) { mutableListOf() }.add(stage)
        }
        init { onMain { monitor.addLifecycleCallback(callback) } }
        fun completed(expected: Int) {
            until { onMain { events.size == expected && events.values.all { Stage.DESTROYED in it } } }
            onMain {
                assertEquals(expected, events.size)
                events.values.forEach {
                    assertTrue(it.contains(Stage.PRE_ON_CREATE)); assertTrue(it.contains(Stage.CREATED))
                    assertFalse("NoDisplay gateway must finish before RESUMED", it.contains(Stage.RESUMED))
                    assertEquals(Stage.DESTROYED, it.last())
                }
                assertTrue(alive().none { it is AssistEntryActivity })
            }
        }
        override fun close() { onMain { monitor.removeLifecycleCallback(callback) } }
    }

    private fun unlocked() {
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        assertFalse("Actual disposable emulator must be unlocked", keyguard.isDeviceLocked)
        assertFalse("No keyguard mutation is allowed in this fixture", keyguard.isKeyguardLocked)
    }

    private fun assist(action: String?) {
        val intent = Intent(action).setComponent(ComponentName(context, AssistEntryActivity::class.java))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        onMain { context.startActivity(intent) }
    }

    @Test fun noDisplayAssistCompletesAndFreshStoppedVoiceBackReturnsHome() {
        Fixture().use { fixture ->
            launcher(true)
            resumed(HomeActivity::class.java)
            unlocked()
            GatewayProbe().use { gateway ->
                assist(Intent.ACTION_ASSIST)
                val voice = resumed(VoiceInputActivity::class.java)
                gateway.completed(1)
                stack(voice, VoiceInputActivity::class.java, 2)
                until { onMain {
                    !voice.findViewById<Button>(R.id.voice_finish_button).isEnabled &&
                        !voice.findViewById<Button>(R.id.voice_cancel_button).isEnabled
                } }
                onMain {
                    assertEquals("", voice.findViewById<TextView>(R.id.voice_transcript).text.toString())
                    assertFalse(voice.findViewById<Button>(R.id.voice_finish_button).isEnabled)
                    assertFalse(voice.findViewById<Button>(R.id.voice_cancel_button).isEnabled)
                    assertNull(voice.findViewById<View>(R.id.voice_question_input))
                    assertTrue("Assist must not forward external extras", voice.intent.extras?.isEmpty != false)
                    assertNull(voice.intent.data); assertNull(voice.intent.clipData)
                }
                fixture.unchanged()
                device.pressBack()
                val home = resumed(HomeActivity::class.java)
                stack(home, HomeActivity::class.java, 1)
                gateway.completed(1)
                fixture.unchanged()
            }
        }
    }

    @Test fun unsupportedAndNullNoDisplayActionsCompleteWithoutPollutingHomeStack() {
        Fixture().use { fixture ->
            launcher(true)
            val home = resumed(HomeActivity::class.java)
            unlocked()
            GatewayProbe().use { gateway ->
                for ((index, action) in listOf<String?>("com.samantha.assistant.UNSUPPORTED49", null).withIndex()) {
                    assist(action)
                    gateway.completed(index + 1)
                    assertSame(home, resumed(HomeActivity::class.java))
                    stack(home, HomeActivity::class.java, 1)
                    onMain { assertTrue(alive().none { it is VoiceInputActivity }) }
                    fixture.unchanged()
                }
            }
        }
    }
}
