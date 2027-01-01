package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Default application only. No permission changes, model replacement, or note mutations.
 * These are UI observations, not native-generation or network-effect counters.
 */
@RunWith(AndroidJUnit4::class)
class UnifiedUserSmokeIndependentTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val monitor = ActivityLifecycleMonitorRegistry.getInstance()
    private val model = File(context.noBackupFilesDir, "llm/qwen3.gguf")
    private val permissions = listOf(
        Manifest.permission.RECORD_AUDIO,
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.POST_NOTIFICATIONS,
    )

    @Before
    fun requireExactProductionApplication() {
        assertSame(SamanthaApplication::class.java, context.applicationContext.javaClass)
    }

    @Test
    fun ap01DefaultLauncherVisitsAllFiveDestinationsAndBackReturnsToSameHome() {
        assertSettled()
        val permissionState = permissionState()
        val modelState = modelState()
        val launch = checkNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
        assertEquals(HomeActivity::class.java.name, launch.component?.className)
        ActivityScenario.launch<HomeActivity>(launch).use { scenario ->
            waitForScreen(HomeActivity::class.java)
            var original: HomeActivity? = null
            scenario.onActivity { original = it }
            val destinations = listOf(
                R.id.llm_open_button to LocalAnswerActivity::class.java,
                R.id.web_home_search to WebSearchActivity::class.java,
                R.id.os1_nav_memory to MemoryActivity::class.java,
                R.id.shell_say_button to VoiceInputActivity::class.java,
            )
            for ((button, destination) in destinations) {
                click(button)
                waitForScreen(destination)
                assertSettled()
                assertEquals(permissionState, permissionState())
                assertEquals(modelState, modelState())
                // No text from the real memory store is read, saved, or captured.
                assertTrue(device.pressBack())
                waitForScreen(HomeActivity::class.java)
                scenario.onActivity { assertSame(original, it) }
                assertSettled()
            }
            assertEquals(permissionState, permissionState())
            assertEquals(modelState, modelState())
            assertNoPermissionDialog()
        }
    }

    @Test
    fun ap02MissingModelKeepsAnswerDisabledAndRealSafCancelDoesNotInstall() {
        // Missing-model coverage must never be manufactured by deleting an installed model.
        assumeFalse("AP02 BLOCKED: preserve the existing default model", model.exists())
        assertSettled()
        val permissionState = permissionState()
        val partial = File(model.parentFile, "import.partial")
        val partialState = fileState(partial)
        ActivityScenario.launch(HomeActivity::class.java).use {
            waitForScreen(HomeActivity::class.java)
            click(R.id.llm_open_button)
            waitForScreen(LocalAnswerActivity::class.java)
            assertMissingModel()
            UiTestViewport.reveal(R.id.llm_question)
            checkNotNull(device.wait(Until.findObject(By.res(context.packageName, "llm_question")), WAIT_MS))
                .text = "Синтетический вопрос AP02"
            assertMissingModel()
            click(R.id.llm_install)
            assertTrue("The actual ACTION_OPEN_DOCUMENT picker must appear", device.wait(
                Condition<UiDevice, Boolean> {
                    device.hasObject(By.pkg("com.android.documentsui")) ||
                        device.hasObject(By.pkg("com.google.android.documentsui"))
                }, WAIT_MS,
            ))
            assertTrue(device.pressBack())
            waitForScreen(LocalAnswerActivity::class.java)
            assertMissingModel()
            assertFalse("Cancel must not create the default model", model.exists())
            assertEquals("Cancel must preserve any pre-existing partial file", partialState, fileState(partial))
            assertEquals(permissionState, permissionState())
            assertSettled()
            assertNoPermissionDialog()
            assertTrue(device.pressBack())
            waitForScreen(HomeActivity::class.java)
        }
    }

    private fun assertMissingModel() {
        assertTrue(device.wait(Until.hasObject(By.res(context.packageName, "llm_status")
            .text(context.getString(R.string.llm_missing))), WAIT_MS))
        onResumed(LocalAnswerActivity::class.java) { activity ->
            assertFalse(activity.findViewById<Button>(R.id.llm_ask).isEnabled)
            assertEquals("", activity.findViewById<TextView>(R.id.llm_answer).text.toString())
            assertTrue(activity.findViewById<View>(R.id.llm_question).isEnabled)
        }
        val state = LocalLlmCoordinator.get(context).snapshot()
        assertFalse(state.installed)
        assertFalse(state.busy)
        assertEquals(LocalLlmCoordinator.Status.IDLE, state.status)
    }

    private fun assertSettled() {
        assertFalse(AudioDiagnosticService.snapshot.running)
        assertFalse(DictationCoordinator.isBusy())
        assertNull(AudioRuntime.ownership.snapshot.owner)
        assertFalse(AudioRuntime.isBusy())
        assertFalse(InferenceRuntime.isBusy())
    }

    private fun permissionState(): List<Int> = permissions.map(context::checkSelfPermission)

    private fun modelState(): FileState = fileState(model)

    private fun fileState(file: File): FileState = FileState(file.exists(), file.length(), file.lastModified())

    private data class FileState(val exists: Boolean, val length: Long, val modifiedAt: Long)

    private fun assertNoPermissionDialog() {
        assertFalse(device.hasObject(By.pkg("com.android.permissioncontroller")))
        assertFalse(device.hasObject(By.pkg("com.google.android.permissioncontroller")))
    }

    private fun click(id: Int) {
        UiTestViewport.reveal(id)
        val name = context.resources.getResourceEntryName(id)
        checkNotNull(device.wait(Until.findObject(By.res(context.packageName, name)), WAIT_MS)).click()
    }

    private fun waitForScreen(type: Class<out Activity>) {
        assertTrue("Expected resumed ${type.simpleName}", device.wait(Condition<UiDevice, Boolean> {
            var found = false
            instrumentation.runOnMainSync {
                found = monitor.getActivitiesInStage(Stage.RESUMED).any(type::isInstance)
            }
            found
        }, WAIT_MS))
    }

    private fun <T : Activity> onResumed(type: Class<T>, action: (T) -> Unit) {
        instrumentation.runOnMainSync {
            val activity = checkNotNull(monitor.getActivitiesInStage(Stage.RESUMED).firstOrNull(type::isInstance))
            action(checkNotNull(type.cast(activity)))
        }
    }

    private companion object {
        const val WAIT_MS = 15_000L
    }
}
