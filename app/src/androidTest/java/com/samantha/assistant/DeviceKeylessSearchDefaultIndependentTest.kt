package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.widget.Button
import android.widget.EditText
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
import com.samantha.core.WebSearchController as Core
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Default factory only. No Confirm/Send is invoked: this fixture performs no GET.
 * Actual Review/idle state is observed; no fake transport or network-counter hook is installed.
 */
@RunWith(AndroidJUnit4::class)
class DeviceKeylessSearchDefaultIndependentTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val monitor = ActivityLifecycleMonitorRegistry.getInstance()

    @Test
    fun absentBraveStoreDefaultUiReachesMwmblReviewBeforeAnySend() {
        assertSame(SamanthaApplication::class.java, context.applicationContext.javaClass)
        // A precondition failure is BLOCKED, never a manufactured missing-key RED or a skip.
        assertAbsentBraveFiles()
        val permissions = listOf(Manifest.permission.RECORD_AUDIO,
            Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
        val permissionState = permissions.map(context::checkSelfPermission)
        val query = "Проверка поиска без ключа"
        try {
            ActivityScenario.launch(HomeActivity::class.java).use {
                waitForScreen(HomeActivity::class.java)
                UiTestViewport.reveal(R.id.web_home_search)
                checkNotNull(device.wait(Until.findObject(By.res(context.packageName, "web_home_search")), WAIT_MS)).click()
                waitForScreen(WebSearchActivity::class.java)
                assertTrue("Actual default search must settle before Review", device.wait(Condition<UiDevice, Boolean> {
                    var ready = false
                    instrumentation.runOnMainSync {
                        val activity = monitor.getActivitiesInStage(Stage.RESUMED)
                            .filterIsInstance<WebSearchActivity>().singleOrNull()
                        val state = WebSearchCoordinator.get(context).state()
                        ready = activity?.findViewById<Button>(R.id.web_review)?.isEnabled == true &&
                            !state.busy && state.state is Core.State.Draft
                    }
                    ready
                }, WAIT_MS))
                onSearch { it.findViewById<EditText>(R.id.web_query).setText(query) }
                UiTestViewport.reveal(R.id.web_review)
                checkNotNull(device.wait(Until.findObject(By.res(context.packageName, "web_review")), WAIT_MS)).click()
                instrumentation.waitForIdleSync()
                onSearch { activity ->
                    val state = WebSearchCoordinator.get(context).state()
                    assertFalse("Review must not start a search worker", state.busy)
                    val error = (state.state as? Core.State.Error)?.code
                    assertTrue("Default keyless Review required; actual error=$error", state.state is Core.State.Review)
                    assertEquals(query, (state.state as Core.State.Review).query.value)
                    assertEquals(query, activity.findViewById<TextView>(R.id.web_review_query).text.toString())
                    assertTrue(activity.findViewById<Button>(R.id.web_confirm).isShown)
                    assertTrue(activity.findViewById<TextView>(R.id.web_status).text.contains("Mwmbl"))
                    // Deliberately do not click web_confirm or call coordinator.confirm.
                }
                assertEquals(permissionState, permissions.map(context::checkSelfPermission))
                assertAbsentBraveFiles()
            }
        } finally {
            // No credential clear/delete/replacement and no model or note operations.
            assertAbsentBraveFiles()
        }
    }

    private fun assertAbsentBraveFiles() {
        for (suffix in listOf("", ".bak", ".new")) {
            assertFalse("Missing-key fixture requires absent preserved Brave file$suffix",
                File(context.noBackupFilesDir, "web-search-credentials-v1$suffix").exists())
        }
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

    private fun onSearch(action: (WebSearchActivity) -> Unit) {
        instrumentation.runOnMainSync {
            action(monitor.getActivitiesInStage(Stage.RESUMED).filterIsInstance<WebSearchActivity>().single())
        }
    }

    private companion object {
        const val WAIT_MS = 15_000L
    }
}
