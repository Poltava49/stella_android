package com.samantha.assistant

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.widget.Button
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.UiDevice
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual default Application/Settings; intercepted SAF Cancel writes no document or network. */
@RunWith(AndroidJUnit4::class)
class DeviceDiagnosticsSettingsIndependentTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as SamanthaApplication
    private val device = UiDevice.getInstance(instrumentation)
    private fun ready(scenario: ActivityScenario<SettingsActivity>) {
        assertTrue(device.wait(Condition<UiDevice, Boolean> {
            var focused = false
            scenario.onActivity { focused = it.hasWindowFocus() }
            focused
        }, 5000))
    }
    private fun click(scenario: ActivityScenario<SettingsActivity>, id: Int) {
        UiTestViewport.reveal(id)
        scenario.onActivity {
            val button = it.findViewById<Button>(id)
            assertNotNull(button); assertTrue(button.isEnabled); assertTrue(button.performClick())
        }
        instrumentation.waitForIdleSync()
    }

    @Test fun actualSettingsStartsStopsAndExportsOneImmutableSnapshotOnlyThroughCancelledSaf() {
        assertSame(SamanthaApplication::class.java, app.javaClass)
        val selected = AtomicReference<Intent>(); val sends = AtomicInteger()
        var active: SettingsActivity? = null
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_CREATE_DOCUMENT) return null
                sends.incrementAndGet(); selected.set(Intent(intent))
                checkNotNull(active)
                assertTrue("Actual snapshot owner exists before launching picker", app.deviceDiagnosticExporter.state().busy)
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
                ready(scenario); scenario.onActivity { active = it }
                click(scenario, R.id.diagnostics_clear)
                assertFalse(app.deviceDiagnostics.state().recording)
                click(scenario, R.id.diagnostics_start)
                assertTrue(app.deviceDiagnostics.state().recording)
                // Synthetic fact on the SAME application-owned sink, not a fabricated snapshot.
                app.deviceDiagnostics.record(DeviceDiagnosticEvent.Gate(DiagnosticArea.CAPTURE,
                    DiagnosticGate.AUDIO_IDLE, DiagnosticFlag.UNKNOWN))
                assertTrue(app.deviceDiagnostics.state().eventCount > 0)
                click(scenario, R.id.diagnostics_stop)
                assertFalse(app.deviceDiagnostics.state().recording)
                val snapshot = app.deviceDiagnostics.snapshot()
                click(scenario, R.id.diagnostics_export)
                assertEquals(1, sends.get())
                val intent = checkNotNull(selected.get())
                assertEquals("application/zip", intent.type)
                assertTrue(intent.hasCategory(Intent.CATEGORY_OPENABLE))
                assertEquals("samantha-diagnostics.zip", intent.getStringExtra(Intent.EXTRA_TITLE))
                assertNull(intent.data); assertFalse(intent.hasExtra(Intent.EXTRA_STREAM))
                assertEquals(snapshot.eventCount, app.deviceDiagnostics.state().eventCount)
                assertFalse(app.deviceDiagnostics.state().recording)
                scenario.onActivity {
                    assertTrue(it.findViewById<Button>(R.id.diagnostics_start).isEnabled)
                    assertTrue(it.findViewById<Button>(R.id.diagnostics_clear).isEnabled)
                }
                assertEquals(1, sends.get()) // Cancel/resume never reopens picker.
                click(scenario, R.id.diagnostics_clear)
                assertEquals(0, app.deviceDiagnostics.state().eventCount)
            }
        } finally {
            active = null; instrumentation.removeMonitor(monitor)
        }
    }

    @Test fun voluntarilyStartedApplicationSessionSurvivesSettingsPauseAndRecreationUntilActualStop() {
        assertSame(SamanthaApplication::class.java, app.javaClass)
        ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
            ready(scenario); click(scenario, R.id.diagnostics_clear); click(scenario, R.id.diagnostics_start)
            app.deviceDiagnostics.record(DeviceDiagnosticEvent.Stage(DiagnosticArea.TTS,
                DiagnosticStage.UNKNOWN, DiagnosticCode.CLEANUP_UNKNOWN, DiagnosticFlag.UNKNOWN))
            val count = app.deviceDiagnostics.state().eventCount
            scenario.moveToState(Lifecycle.State.CREATED)
            assertTrue(app.deviceDiagnostics.state().recording)
            assertTrue(app.deviceDiagnostics.state().eventCount >= count)
            scenario.moveToState(Lifecycle.State.RESUMED); ready(scenario)
            scenario.recreate(); ready(scenario)
            assertTrue(app.deviceDiagnostics.state().recording)
            assertTrue(app.deviceDiagnostics.state().eventCount >= count)
            click(scenario, R.id.diagnostics_stop)
            assertFalse(app.deviceDiagnostics.state().recording)
            val stopped = app.deviceDiagnostics.state()
            app.deviceDiagnostics.record(DeviceDiagnosticEvent.Gate(DiagnosticArea.WAKE,
                DiagnosticGate.SELECTED_ROUTE, DiagnosticFlag.UNKNOWN))
            assertEquals(stopped.eventCount, app.deviceDiagnostics.state().eventCount)
            click(scenario, R.id.diagnostics_clear)
        }
    }
}
