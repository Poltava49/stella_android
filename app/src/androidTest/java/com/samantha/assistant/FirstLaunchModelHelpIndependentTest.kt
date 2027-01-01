package com.samantha.assistant

import android.app.Activity
import android.app.Instrumentation
import android.content.ActivityNotFoundException
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.UiDevice
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Official outbound-Intent boundary only: no browser GET, model import or engine replacement. */
@RunWith(AndroidJUnit4::class)
class FirstLaunchModelHelpIndependentTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)

    @Test fun actualHelpExposesPinnedAcquisitionWithoutImplicitExternalAction() = withScreen { scenario, outgoing ->
        scenario.onActivity { activity ->
            assertTrue(panel(activity)?.isShown != true)
            assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        }
        openHelp(scenario)
        scenario.onActivity { activity ->
            val text = textOf(checkNotNull(panel(activity)))
            assertTrue(text.contains("Qwen3-1.7B"))
            assertTrue(text.contains("Q4_K_M"))
            assertTrue(text.contains("Apache-2.0"))
            assertTrue(text.contains(REVISION))
            assertTrue(text.contains(HASH))
            assertTrue(text.replace(" ", "").replace("\u00a0", "").contains("1282439264"))
            assertTrue(text.contains("2,57") || text.contains("2.57"))
            assertTrue("Instructions must explain returning to file selection", text.contains("файл", true))
            assertTrue(button(activity, HELP).isEnabled)
            assertTrue(button(activity, OPEN).isEnabled)
            assertTrue(button(activity, CLOSE).isEnabled)
        }
        assertTrue(outgoing.isEmpty())
    }

    @Test fun onlySeparateCurrentTapEmitsOneExactPinnedViewIntent() = withScreen { scenario, outgoing ->
        openHelp(scenario)
        assertTrue(outgoing.isEmpty())
        click(scenario, OPEN)
        instrumentation.waitForIdleSync()
        assertEquals(1, outgoing.size)
        val intent = outgoing.single()
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(URL, intent.dataString)
        assertTrue(intent.extras == null || intent.extras!!.isEmpty)
        assertNull(intent.clipData)
        assertEquals(0, intent.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
        scenario.recreate()
        waitFocused(scenario)
        scenario.onActivity { assertTrue(panel(it)?.isShown != true) }
        assertEquals(1, outgoing.size)
    }

    @Test fun helpCloseAndRealPickerCancelDoNotImportOrReopenBrowser() = withScreen { scenario, outgoing ->
        openHelp(scenario)
        click(scenario, CLOSE)
        scenario.onActivity { activity ->
            assertTrue(panel(activity)?.isShown != true)
            assertTrue(activity.findViewById<Button>(R.id.llm_install).isEnabled)
        }
        // The helper monitor intentionally does NOT intercept ACTION_OPEN_DOCUMENT.
        UiTestViewport.reveal(R.id.llm_install)
        scenario.onActivity { it.findViewById<Button>(R.id.llm_install).performClick() }
        assertTrue("Real document picker did not replace the foreground Activity", device.wait(object : Condition<UiDevice, Boolean> {
            override fun apply(device: UiDevice): Boolean = device.currentPackageName in setOf("com.android.documentsui", "com.google.android.documentsui")
        }, 5_000))
        device.pressBack()
        waitFocused(scenario)
        scenario.onActivity { assertTrue(it.findViewById<Button>(R.id.llm_install).isEnabled) }
        assertTrue(outgoing.isEmpty())
    }

    @Test fun actualStartActivityMissingHandlerFaultKeepsFileSelectionAvailable() = browserFault { ActivityNotFoundException("Controlled missing handler") }

    @Test fun actualStartActivitySecurityFaultKeepsFileSelectionAvailable() = browserFault { SecurityException("Controlled browser denial") }

    @Test fun heldLinkCannotDispatchWhilePausedOrAfterActivityReplacement() = withScreen { scenario, outgoing ->
        openHelp(scenario)
        lateinit var retained: Button
        scenario.onActivity { retained = button(it, OPEN) }
        scenario.moveToState(Lifecycle.State.CREATED)
        // Clearing the old listener is also a valid cancellation; no callback-delivery claim.
        instrumentation.runOnMainSync { retained.performClick() }
        assertTrue(outgoing.isEmpty())
        scenario.moveToState(Lifecycle.State.RESUMED)
        waitFocused(scenario)
        scenario.recreate()
        waitFocused(scenario)
        instrumentation.runOnMainSync { retained.performClick() }
        scenario.onActivity { activity ->
            assertTrue(panel(activity)?.isShown != true)
            assertEquals("", activity.findViewById<EditText>(R.id.llm_question).text.toString())
            assertEquals("", activity.findViewById<TextView>(R.id.llm_answer).text.toString())
        }
        assertTrue(outgoing.isEmpty())
    }

    @Test fun actualFullSpeechConfirmationBlocksHeldHelpAndBrowserActions() = withScreen { scenario, outgoing ->
        openHelp(scenario)
        scenario.onActivity { activity ->
            val retainedOpen = button(activity, OPEN)
            val retainedHelp = button(activity, HELP)
            val confirmation = FullSpeechConfirmation(activity)
            try {
                confirmation.show({}, {})
                assertTrue(FullSpeechConfirmation.blocksUserActions(activity))
                assertTrue(retainedOpen.performClick())
                assertTrue(retainedHelp.performClick())
                assertTrue(FullSpeechConfirmation.blocksUserActions(activity))
            } finally { confirmation.close() }
        }
        assertTrue(outgoing.isEmpty())
    }

    private fun browserFault(failure: () -> RuntimeException) {
        assertSame("Default Application is required for first-launch acceptance",
            SamanthaApplication::class.java, context.applicationContext.javaClass)
        val calls = CopyOnWriteArrayList<Intent>()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_VIEW) return null
                calls.add(Intent(intent))
                throw failure()
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            preserveFiles {
                ActivityScenario.launch(LocalAnswerActivity::class.java).use { scenario ->
                    waitFocused(scenario)
                    openHelp(scenario)
                    click(scenario, OPEN)
                    assertEquals(1, calls.size)
                    assertEquals(URL, calls.single().dataString)
                    scenario.onActivity { activity ->
                        assertTrue(textOf(activity.findViewById(android.R.id.content)).contains("Не удалось открыть ссылку"))
                        assertFalse(textOf(activity.findViewById(android.R.id.content)).contains("Controlled"))
                        assertTrue(activity.findViewById<Button>(R.id.llm_install).isEnabled)
                    }
                }
            }
        } finally { instrumentation.removeMonitor(monitor) }
    }

    private fun withScreen(block: (ActivityScenario<LocalAnswerActivity>, List<Intent>) -> Unit) {
        assertSame("Default Application is required for first-launch acceptance",
            SamanthaApplication::class.java, context.applicationContext.javaClass)
        val outgoing = CopyOnWriteArrayList<Intent>()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_VIEW) return null
                outgoing.add(Intent(intent))
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            preserveFiles {
                ActivityScenario.launch(LocalAnswerActivity::class.java).use { scenario ->
                    waitFocused(scenario)
                    block(scenario, outgoing)
                }
            }
        } finally { instrumentation.removeMonitor(monitor) }
    }

    private fun preserveFiles(action: () -> Unit) {
        val coordinator = LocalLlmCoordinator.get(context)
        assertFalse(coordinator.snapshot().busy)
        val installed = coordinator.snapshot().installed
        val before = metadata()
        try { action() } finally {
            instrumentation.waitForIdleSync()
            assertFalse(coordinator.snapshot().busy)
            assertEquals(installed, coordinator.snapshot().installed)
            assertEquals(before, metadata())
        }
    }

    // Metadata only; a separately granted runner must hash protected inputs before/after the batch.
    private fun metadata(): List<List<Long>> = listOf(
        "llm/qwen3.gguf", "llm/import.partial", "samantha-memory-v1.bin",
        "samantha-memory-v1.bin.bak", "samantha-memory-v1.bin.new"
    ).map { name -> File(context.noBackupFilesDir, name).let { listOf(if (it.exists()) 1L else 0L, it.length(), it.lastModified()) } }

    private fun openHelp(scenario: ActivityScenario<LocalAnswerActivity>) {
        click(scenario, HELP)
        scenario.onActivity { assertTrue(panel(it)?.isShown == true) }
    }

    private fun click(scenario: ActivityScenario<LocalAnswerActivity>, name: String) {
        var viewId = 0
        scenario.onActivity { viewId = id(it, name) }
        UiTestViewport.reveal(viewId)
        scenario.onActivity { assertTrue(it.findViewById<Button>(viewId).performClick()) }
    }

    private fun waitFocused(scenario: ActivityScenario<LocalAnswerActivity>) {
        assertTrue("LocalAnswerActivity must actually regain foreground focus", device.wait(object : Condition<UiDevice, Boolean> {
            override fun apply(device: UiDevice): Boolean {
                var focused = false
                scenario.onActivity { focused = it.hasWindowFocus() && !it.isFinishing && !it.isDestroyed }
                return focused
            }
        }, 5_000))
    }

    private fun id(activity: Activity, name: String): Int {
        val found = activity.resources.getIdentifier(name, "id", activity.packageName)
        assertTrue("Actual model acquisition help control is missing: $name", found != 0)
        return found
    }
    private fun button(activity: Activity, name: String): Button = activity.findViewById(id(activity, name))
    private fun panel(activity: Activity): View? = activity.findViewById(id(activity, PANEL))
    private fun textOf(view: View): String = when (view) {
        is ViewGroup -> (0 until view.childCount).joinToString("\n") { textOf(view.getChildAt(it)) }
        is TextView -> view.text.toString()
        else -> ""
    }

    companion object {
        private const val HELP = "llm_model_help"
        private const val PANEL = "llm_model_help_panel"
        private const val OPEN = "llm_model_help_open"
        private const val CLOSE = "llm_model_help_close"
        private const val REVISION = "daeb8e2d528a760970442092f6bf1e55c3b659eb"
        private const val HASH = "d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5"
        private const val URL = "https://huggingface.co/ggml-org/Qwen3-1.7B-GGUF/resolve/daeb8e2d528a760970442092f6bf1e55c3b659eb/Qwen3-1.7B-Q4_K_M.gguf"
    }
}
