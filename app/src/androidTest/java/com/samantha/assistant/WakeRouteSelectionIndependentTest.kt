package com.samantha.assistant

import android.content.Intent
import android.widget.Button
import android.widget.CheckBox
import android.widget.Spinner
import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.RouteEnumeration
import com.samantha.core.RouteFamily
import com.samantha.core.RoutePort
import com.samantha.core.RouteRole
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual Activity with controlled external routes, not default App or physical SCO proof.
 * Each method requires WakeAssemblyTestRunner and its own fresh process. Never presses Start.
 */
@RunWith(AndroidJUnit4::class)
class WakeRouteSelectionIndependentTest {
    @Test fun serviceMixedCatalogShowsOnlyEligibleRowsAndExplicitPlaceholders() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val application = context.applicationContext
        assertTrue("Explicit controlled WakeAssemblyTestRunner is required", application is WakeAssemblyTestApplication)
        val fixture = (application as WakeAssemblyTestApplication).wakeFixture
        fixture.routeEnumerationOverride = RouteEnumeration(
            listOf(RoutePort(1, RouteRole.INPUT, RouteFamily.OTHER),
                RoutePort(2, RouteRole.INPUT, RouteFamily.OTHER),
                RoutePort(370, RouteRole.INPUT, RouteFamily.SCO)),
            listOf(RoutePort(3, RouteRole.OUTPUT, RouteFamily.OTHER),
                RoutePort(366, RouteRole.OUTPUT, RouteFamily.SCO)),
        )
        fun noWorkStarted() {
            assertEquals(0, fixture.serviceStarts.get())
            assertTrue(fixture.recorders.isEmpty())
            assertEquals(0, fixture.decodes.get())
            assertEquals(0, fixture.searchRequests.get())
            assertEquals(0, fixture.fullFactories.get())
            assertEquals(0, fixture.navigationCalls.get())
        }
        noWorkStarted()
        val intent = Intent(context, WakeListeningActivity::class.java)
            .putExtra(WakeListeningService.MODE_SERVICE, true)
        try {
            ActivityScenario.launch<WakeListeningActivity>(intent).use { scenario ->
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    fun descendants(view: View): List<View> = listOf(view) +
                        if (view is ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) }
                        else emptyList()
                    val service = descendants(activity.window.decorView).filterIsInstance<CheckBox>()
                        .single { it.text.toString() == activity.getString(R.string.service_voice_mode) }
                    assertTrue("Actual service mode must be checked", service.isChecked)
                    val input = activity.findViewById<Spinner>(R.id.wake_input)
                    val output = activity.findViewById<Spinner>(R.id.wake_output)
                    fun labels(spinner: Spinner) = (0 until spinner.adapter.count)
                        .map { spinner.adapter.getItem(it).toString() }
                    val inputRows = labels(input)
                    val outputRows = labels(output)
                    noWorkStarted()
                    val unsupported = activity.getString(R.string.wake_family_other)
                    // First causal baseline failure: the actual adapter still contains OTHER.
                    assertFalse("Unsupported input must not be a selectable route: $inputRows",
                        inputRows.any { it.contains(unsupported) })
                    assertFalse("Unsupported output must not be a selectable route: $outputRows",
                        outputRows.any { it.contains(unsupported) })
                    assertEquals("Input placeholder plus SCO370", 2, inputRows.size)
                    assertEquals("Output placeholder plus SCO366", 2, outputRows.size)
                    assertTrue(inputRows[1].contains("370"))
                    assertTrue(outputRows[1].contains("366"))
                    assertFalse("Placeholder is not an implicit input device", inputRows[0].contains("370"))
                    assertFalse("Placeholder is not an implicit output device", outputRows[0].contains("366"))
                    assertEquals("No implicit input selection", 0, input.selectedItemPosition)
                    assertEquals("No implicit output selection", 0, output.selectedItemPosition)
                    assertFalse("Both actual ports require explicit selection",
                        activity.findViewById<Button>(R.id.wake_start).isEnabled)
                }
            }
        } finally {
            noWorkStarted()
        }
    }
}
