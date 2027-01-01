package com.samantha.assistant

import android.view.View
import android.widget.Button
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.UiDevice
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Baseline-compatible DL01 RED. No click, model mutation or new download API. */
@RunWith(AndroidJUnit4::class)
class DeviceModelDownloadEntryIndependentTest {
    @Test fun missingModelProductionScreenOffersActualDownloadAndFileSelection() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assertEquals(
            "Use the production Application, without controlled model/engine replacement",
            SamanthaApplication::class.java,
            context.applicationContext.javaClass,
        )
        val model = File(context.noBackupFilesDir, "llm/qwen3.gguf")
        assertFalse("PRECONDITION: default production model must already be missing; never delete it for this test", model.exists())
        val coordinator = LocalLlmCoordinator.get(context.applicationContext)
        assertFalse("PRECONDITION: no existing process job may be replaced", coordinator.snapshot().busy)
        assertFalse("PRECONDITION: actual default store must report model missing", coordinator.snapshot().installed)
        try {
            ActivityScenario.launch(LocalAnswerActivity::class.java).use { scenario ->
                val device = UiDevice.getInstance(instrumentation)
                assertTrue("Actual LocalAnswerActivity did not become focused", device.wait(object : Condition<UiDevice, Boolean> {
                    override fun apply(device: UiDevice): Boolean {
                        var focused = false
                        scenario.onActivity { focused = it.hasWindowFocus() && !it.isFinishing && !it.isDestroyed }
                        return focused
                    }
                }, 5_000L))
                var downloadId = 0
                scenario.onActivity { activity ->
                    // Dynamic lookup compiles on the original APK: absence must be a UI assertion,
                    // never a missing symbol, dependency, generated resource or transport setup failure.
                    downloadId = activity.resources.getIdentifier("llm_download", "id", activity.packageName)
                    assertTrue("DD-01: actual missing-model Download control is absent: llm_download", downloadId != 0)
                    val download = activity.findViewById<View>(downloadId)
                    assertTrue("DD-01: llm_download must be an actual Button", download is Button)
                    assertTrue("DD-01: missing-model Download control must be visible", download.isShown)
                    assertTrue("DD-01: current missing-model Download must be enabled", download.isEnabled)
                    assertTrue("DD-01: label must identify model download", (download as Button).text.toString().startsWith("Скачать модель"))
                    val selectFile = activity.findViewById<Button>(R.id.llm_install)
                    assertTrue("Existing SAF alternative must remain visible and enabled", selectFile.isShown && selectFile.isEnabled)
                }
                UiTestViewport.reveal(downloadId)
            }
        } finally {
            assertFalse("This causal UI test must never install or delete a production model", model.exists())
        }
    }
}
