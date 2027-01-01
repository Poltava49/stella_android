package com.samantha.assistant

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual Controls and production App owner. Only external picker delivery is intercepted.
 * Separate Settings tests cover the Activity-owned wiring. No private field access or fabricated request.
 */
@RunWith(AndroidJUnit4::class)
class DeviceDiagnosticsSafAddressIndependentTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as SamanthaApplication
    private val floorKey = "diagnostics.nextSafRequest"
    private fun seedStoppedSession() {
        app.deviceDiagnostics.clear(); app.deviceDiagnostics.start()
        app.deviceDiagnostics.record(DeviceDiagnosticEvent.Gate(DiagnosticArea.WAKE,
            DiagnosticGate.AUDIO_CLEAN, DiagnosticFlag.UNKNOWN))
        app.deviceDiagnostics.stop()
    }
    private class Fixture(activity: SettingsActivity, state: Bundle? = null) {
        val layout = LinearLayout(activity)
        val controls = DeviceDiagnosticsControls(activity, layout, state)
        fun click(id: Int) {
            val button = layout.findViewById<Button>(id)
            assertNotNull(button); assertTrue(button.isEnabled); assertTrue(button.performClick())
        }
        fun saved(): Bundle = Bundle().also(controls::saveState)
    }
    private fun monitor(): Instrumentation.ActivityMonitor = object : Instrumentation.ActivityMonitor() {
        override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
            if (intent.action != Intent.ACTION_CREATE_DOCUMENT) return null
            // Real Settings dispatches this harmless cancel to its own unrelated Controls.
            // The tested Controls retain their own addressed request until result()/cancel below.
            return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
        }
    }
    private fun assertPending() {
        assertTrue(app.deviceDiagnosticExporter.state().busy)
        assertEquals(DiagnosticExportStatus.PICKING, app.deviceDiagnosticExporter.state().status)
    }
    private fun staleResultsCannotTouchCurrent(controls: DeviceDiagnosticsControls, oldCode: Int) {
        val unchanged = app.deviceDiagnostics.snapshot()
        controls.result(oldCode, Activity.RESULT_OK,
            Intent().setData(Uri.parse("content://synthetic.diagnostics/old-document")))
        assertPending()
        controls.result(oldCode, Activity.RESULT_CANCELED, null)
        assertPending()
        assertEquals(unchanged.eventCount, app.deviceDiagnostics.state().eventCount)
    }

    @Test fun oldSuccessAndOldCancelAfterExplicitCancelCannotConsumeNewActualPendingRequest() {
        assertSame(SamanthaApplication::class.java, app.javaClass)
        val monitor = monitor(); instrumentation.addMonitor(monitor)
        var fixture: Fixture? = null
        try {
            ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    seedStoppedSession()
                    val own = Fixture(activity).also { fixture = it }
                    own.click(R.id.diagnostics_export)
                    val oldCode = own.saved().getInt(floorKey) - 1
                    assertPending(); own.click(R.id.diagnostics_cancel)
                    assertFalse(app.deviceDiagnosticExporter.state().busy)
                    own.click(R.id.diagnostics_export)
                    val currentCode = own.saved().getInt(floorKey) - 1
                    assertTrue(currentCode > oldCode); assertPending()
                    staleResultsCannotTouchCurrent(own.controls, oldCode)
                    // A real delivery for the current address is still accepted, exactly once.
                    own.controls.result(currentCode, Activity.RESULT_CANCELED, null)
                    assertFalse(app.deviceDiagnosticExporter.state().busy)
                    assertEquals(DiagnosticExportStatus.CANCELLED, app.deviceDiagnosticExporter.state().status)
                    own.controls.result(currentCode, Activity.RESULT_OK,
                        Intent().setData(Uri.parse("content://synthetic.diagnostics/replayed-document")))
                    assertFalse(app.deviceDiagnosticExporter.state().busy)
                    own.controls.dispose(); fixture = null; app.deviceDiagnostics.clear()
                }
            }
        } finally {
            instrumentation.runOnMainSync { fixture?.controls?.dispose() }
            instrumentation.removeMonitor(monitor)
        }
    }

    @Test fun recreationRestoresOnlyAddressFloorAndOldDeliveryCannotConsumeNewSnapshot() {
        assertSame(SamanthaApplication::class.java, app.javaClass)
        val monitor = monitor(); instrumentation.addMonitor(monitor)
        var old: Fixture? = null; var current: Fixture? = null
        val restored = Bundle(); var oldCode = -1
        try {
            ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    seedStoppedSession(); val own = Fixture(activity).also { old = it }
                    own.click(R.id.diagnostics_export); assertPending()
                    own.controls.saveState(restored)
                    assertEquals(setOf(floorKey), restored.keySet())
                    oldCode = restored.getInt(floorKey) - 1
                    own.controls.dispose()
                    assertFalse(app.deviceDiagnosticExporter.state().busy)
                }
                scenario.recreate()
                scenario.onActivity { activity ->
                    val own = Fixture(activity, restored).also { current = it }
                    assertFalse(app.deviceDiagnosticExporter.state().busy) // No restored snapshot/URI or auto-export.
                    own.click(R.id.diagnostics_export)
                    val currentCode = own.saved().getInt(floorKey) - 1
                    assertTrue(currentCode > oldCode); assertPending()
                    staleResultsCannotTouchCurrent(own.controls, oldCode)
                    // Disposed old UI cannot cancel a different current request either.
                    checkNotNull(old).controls.result(currentCode, Activity.RESULT_CANCELED, null)
                    assertPending()
                    own.controls.result(currentCode, Activity.RESULT_CANCELED, null)
                    assertFalse(app.deviceDiagnosticExporter.state().busy)
                    own.controls.dispose(); current = null; old = null; app.deviceDiagnostics.clear()
                }
            }
        } finally {
            instrumentation.runOnMainSync { old?.controls?.dispose(); current?.controls?.dispose() }
            instrumentation.removeMonitor(monitor)
        }
    }
}
