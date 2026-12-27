package com.samantha.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Each complete persistence journey runs within one Orchestrator data lifecycle. */
@RunWith(AndroidJUnit4::class)
class MemoryUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)

    @Before
    fun verifyAudioPermissionsAreAbsent() {
        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.POST_NOTIFICATIONS).forEach { permission ->
            assertEquals("Memory must work without $permission", PackageManager.PERMISSION_DENIED,
                context.checkSelfPermission(permission))
        }
    }

    @Test
    fun savesSearchesReopensAndDeletesOriginalNoteWithoutPermissions() {
        ActivityScenario.launch(MainActivity::class.java).use {
            click("open_memory_button")
            assertTrue("Memory should open from the audio screen", device.wait(Until.hasObject(
                By.res(context.packageName, "memory_input")), WAIT_MS))
            device.executeShellCommand("input keyevent KEYCODE_BACK")
            assertTrue("Back should return to audio diagnostics", device.wait(Until.hasObject(
                By.res(context.packageName, "open_memory_button")), WAIT_MS))
        }
        ActivityScenario.launch(MemoryActivity::class.java).use { scenario ->
            assertStatus("Заметок: 0")
            captureScreenshot("memory-empty.png")
            setText(scenario, R.id.memory_input, NOTE)
            click("memory_save_button")
            assertStatus("Сохранено. Заметок: 1")
            assertNoteVisible()
            captureScreenshot("memory-saved.png")

            setText(scenario, R.id.memory_query, "  ФИЛЬТР  ")
            click("memory_search_button")
            assertStatus("Заметок: 1")
            assertNoteVisible()
            captureScreenshot("memory-search.png")

            setText(scenario, R.id.memory_query, "несуществующий маркер")
            click("memory_search_button")
            assertStatus("Заметок: 0")
            assertNoteAbsent()
            setText(scenario, R.id.memory_query, "")
            click("memory_search_button")
            assertStatus("Заметок: 1")
            assertNoteVisible()

            scenario.recreate()
            assertStatus("Заметок: 1")
            assertNoteVisible()
            clickDelete()
            val cancel = By.res("android", "button2")
            checkNotNull(device.wait(Until.findObject(cancel), WAIT_MS)).click()
            assertTrue("Cancel should close the deletion dialog", device.wait(Until.gone(cancel), WAIT_MS))
            assertNoteVisible()
            assertStatus("Заметок: 1")

            clickDelete()
            val confirm = By.res("android", "button1")
            checkNotNull(device.wait(Until.findObject(confirm), WAIT_MS)).click()
            assertStatus("Удалено. Заметок: 0")
            assertNoteAbsent()
            scenario.recreate()
            assertStatus("Заметок: 0")
            assertNoteAbsent()
        }
    }

    @Test
    fun leavingMemoryClearsUnsavedTextAndSearch() {
        ActivityScenario.launch(MemoryActivity::class.java).use { scenario ->
            assertStatus("Заметок: 0")
            setText(scenario, R.id.memory_input, "Несохранённая заметка для проверки")
            setText(scenario, R.id.memory_query, "Личный поисковый запрос")
            val stopped = CountDownLatch(1)
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            lateinit var callback: ActivityLifecycleCallback
            scenario.onActivity { activity ->
                assertEquals(Stage.RESUMED, monitor.getLifecycleStageOf(activity))
                callback = ActivityLifecycleCallback { changed, stage ->
                    if (changed === activity && stage == Stage.STOPPED) stopped.countDown()
                }
                monitor.addLifecycleCallback(callback)
            }
            try {
                device.executeShellCommand("input keyevent KEYCODE_HOME")
                assertTrue("Memory should leave the foreground", device.wait(Until.gone(
                    By.pkg(context.packageName)), WAIT_MS))
                // An absent accessibility node does not prove that onStop has run.
                assertTrue("The same MemoryActivity must stop before it is reopened",
                    stopped.await(WAIT_MS, TimeUnit.MILLISECONDS))
                context.startActivity(Intent(context, MemoryActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                assertStatus("Заметок: 0")
                scenario.onActivity { activity ->
                    assertEquals("Unsaved text should be cleared on return", "",
                        activity.findViewById<EditText>(R.id.memory_input).text.toString())
                    assertEquals("Search should be cleared on return", "",
                        activity.findViewById<EditText>(R.id.memory_query).text.toString())
                }
                scenario.recreate()
                assertStatus("Заметок: 0")
            } finally {
                instrumentation.runOnMainSync { monitor.removeLifecycleCallback(callback) }
            }
        }
    }

    @Test
    fun invalidTextShowsValidationErrorAndCancellationDoesNotSave() {
        ActivityScenario.launch(MemoryActivity::class.java).use { scenario ->
            assertStatus("Заметок: 0")
            setText(scenario, R.id.memory_input, "  \n\t  ")
            click("memory_save_button")
            assertStatus(context.getString(R.string.memory_invalid_text))
            click("memory_cancel_button")
            scenario.onActivity { activity ->
                assertEquals("Cancel should clear the rejected draft", "",
                    activity.findViewById<EditText>(R.id.memory_input).text.toString())
            }
            click("memory_search_button")
            assertStatus("Заметок: 0")
            scenario.recreate()
            assertStatus("Заметок: 0")
        }
    }

    @Test
    fun invalidSearchQueryCannotMutateNotesDuringSaveOrDelete() {
        ActivityScenario.launch(MemoryActivity::class.java).use { scenario ->
            assertStatus("Заметок: 0")
            setText(scenario, R.id.memory_input, NOTE)
            setText(scenario, R.id.memory_query, "x".repeat(257))
            click("memory_save_button")
            assertStatus(context.getString(R.string.memory_invalid_query))
            setText(scenario, R.id.memory_query, "")
            click("memory_search_button")
            assertStatus("Заметок: 0")
            assertNoteAbsent()

            setText(scenario, R.id.memory_input, NOTE)
            click("memory_save_button")
            assertStatus("Сохранено. Заметок: 1")
            assertNoteVisible()
            setText(scenario, R.id.memory_query, "x".repeat(257))
            clickDelete()
            val confirm = By.res("android", "button1")
            checkNotNull(device.wait(Until.findObject(confirm), WAIT_MS)).click()
            assertStatus(context.getString(R.string.memory_invalid_query))
            setText(scenario, R.id.memory_query, "")
            click("memory_search_button")
            assertStatus("Заметок: 1")
            assertNoteVisible()
        }
    }

    private fun setText(scenario: ActivityScenario<MemoryActivity>, id: Int, text: String) {
        scenario.onActivity { activity -> activity.findViewById<EditText>(id).setText(text) }
    }

    private fun click(id: String) {
        UiTestViewport.reveal(when (id) {
            "open_memory_button" -> R.id.open_memory_button
            "memory_save_button" -> R.id.memory_save_button
            "memory_cancel_button" -> R.id.memory_cancel_button
            "memory_search_button" -> R.id.memory_search_button
            else -> error("Unknown test control $id")
        })
        val selector = By.res(context.packageName, id).enabled(true)
        checkNotNull(device.wait(Until.findObject(selector), WAIT_MS)) { "Missing enabled $id" }.click()
    }

    private fun clickDelete() {
        UiTestViewport.reveal(R.id.memory_results)
        val selector = By.descStartsWith("Удалить заметку ").enabled(true)
        checkNotNull(device.wait(Until.findObject(selector), WAIT_MS)) { "Missing note deletion button" }.click()
    }

    private fun assertStatus(text: String) {
        UiTestViewport.reveal(R.id.memory_status)
        assertTrue("Expected memory status: $text", device.wait(Until.hasObject(
            By.res(context.packageName, "memory_status").text(text)), WAIT_MS))
        UiTestViewport.reveal(R.id.memory_save_button)
        assertTrue("Memory operation must finish", device.wait(Until.hasObject(
            By.res(context.packageName, "memory_save_button").enabled(true)), WAIT_MS))
    }

    private fun assertNoteVisible() {
        UiTestViewport.reveal(R.id.memory_results)
        assertTrue("Exact original note should be visible", device.wait(Until.hasObject(
            By.res(context.packageName, "memory_results").hasDescendant(By.text(NOTE))), WAIT_MS))
    }

    private fun assertNoteAbsent() {
        instrumentation.runOnMainSync {
            val activity = ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(Stage.RESUMED).filterIsInstance<MemoryActivity>().single()
            val results = activity.findViewById<LinearLayout>(R.id.memory_results)
            assertFalse("The original note must be absent from the actual results tree", containsNote(results))
        }
        assertTrue("Note should be absent from results", device.wait(Until.gone(
            By.res(context.packageName, "memory_results").hasDescendant(By.text(NOTE))), WAIT_MS))
    }

    private fun containsNote(view: View): Boolean {
        if (view is TextView && view.text.toString() == NOTE) return true
        return view is ViewGroup && (0 until view.childCount).any { containsNote(view.getChildAt(it)) }
    }

    private fun captureScreenshot(name: String) {
        require(name in setOf("memory-empty.png", "memory-saved.png", "memory-search.png"))
        val directory = "/sdcard/Download/samantha-ui"
        val path = "$directory/$name"
        device.executeShellCommand("mkdir -p $directory")
        device.executeShellCommand("rm -f $path")
        device.executeShellCommand("screencap -p $path")
        val size = device.executeShellCommand("stat -c%s $path").trim().toLongOrNull()
        assertTrue("Screenshot must be a new file of at least eight bytes at $path", size != null && size >= 8L)
    }

    companion object {
        private const val WAIT_MS = 15_000L
        private const val NOTE = "Купить фильтр для воды.\nЗаказать до пятницы."
    }
}
