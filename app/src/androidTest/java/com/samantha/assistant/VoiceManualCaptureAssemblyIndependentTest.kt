package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.widget.Button
import android.widget.Spinner
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** DV07 controlled service assembly, explicitly NOT default production App or physical mic proof.
 * Actual VoiceInput click/reservation/framework Service/CaptureDelegate/OwnedCaptureRecorder;
 * existing fixture controls backend reports only. No PCM permits, native/ASR or ownership resets.
 * Each selected method requires WakeAssemblyTestRunner and its own fresh process.
 */
@RunWith(AndroidJUnit4::class)
class VoiceManualCaptureAssemblyIndependentTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)

    @Test(timeout = 40_000)
    fun actualManualStartReachesServiceRecorderAndCancelRetainsOwnerUntilKnownCleanup() = withAssembly { scenario, fixture, _ ->
        await("Start available") {
            var enabled = false
            scenario.onActivity { enabled = it.findViewById<Button>(R.id.voice_start_button).isEnabled }
            enabled
        }
        // Real visible UI click, not bindSession/showProposal/intent/service invocation by the test.
        UiTestViewport.reveal(R.id.voice_start_button)
        val actualStart = checkNotNull(device.findObject(By.res(context.packageName, "voice_start_button")))
        assertTrue(actualStart.isEnabled)
        actualStart.click()
        await("actual service capture started and dictation route confirmed") {
            var capturing = false
            scenario.onActivity { capturing = it.findViewById<Button>(R.id.voice_finish_button).isEnabled }
            fixture.recorders.size == 1 && fixture.recorders.single().started.get() &&
                AudioDiagnosticService.snapshot.running && DictationCoordinator.isBusy() && capturing
        }
        val recorder = fixture.recorders.single()
        val owner = checkNotNull(AudioRuntime.ownership.snapshot.owner)
        assertEquals(0, recorder.released.get())
        assertNoNativeOrOtherEffects(fixture)
        fixture.holdCleanup.set(true)
        UiTestViewport.reveal(R.id.voice_cancel_button)
        val actualCancel = checkNotNull(device.findObject(By.res(context.packageName, "voice_cancel_button")))
        assertTrue(actualCancel.isEnabled)
        actualCancel.click()
        assertTrue("Actual recorder release entered", fixture.audioReleaseEntered.await(5, TimeUnit.SECONDS))
        assertEquals("Held release is not known cleanup", 0, recorder.released.get())
        assertEquals("Original owner retained until actual release", owner, AudioRuntime.ownership.snapshot.owner)
        assertTrue(AudioRuntime.isBusy())
        scenario.onActivity { assertFalse(it.findViewById<Button>(R.id.voice_start_button).isEnabled) }
        assertNoNativeOrOtherEffects(fixture)
        fixture.releaseBarriers()
        await("actual cleanup completes") { recorder.released.get() == 1 && settled() }
        assertFalse(recorder.started.get())
        assertEquals(1, fixture.recorders.size)
        assertNoNativeOrOtherEffects(fixture)
    }

    @Test(timeout = 30_000)
    fun heldManualStartRechecksLateRemovedCatalogBeforeReservationOrRecorder() = withAssembly { scenario, fixture, catalog ->
        await("Initial selected route permits Start") {
            var enabled = false
            scenario.onActivity { enabled = it.findViewById<Button>(R.id.voice_start_button).isEnabled }
            enabled
        }
        val readsBefore = catalog.reads.get()
        scenario.onActivity { activity ->
            val heldStart = activity.findViewById<Button>(R.id.voice_start_button)
            assertTrue(heldStart.isEnabled)
            // No event signal: render is deliberately stale when the real listener is invoked.
            catalog.available = false
            heldStart.performClick()
            assertTrue("Click must read fresh platform facts", catalog.reads.get() > readsBefore)
            assertEquals(0, activity.findViewById<Spinner>(R.id.voice_devices).adapter.count)
            assertFalse(heldStart.isEnabled)
            assertFalse("No session was bound", activity.findViewById<Button>(R.id.voice_cancel_button).isEnabled)
            assertTrue("No owner/reservation from stale selection", settled())
        }
        assertTrue(fixture.recorders.isEmpty())
        assertNoNativeOrOtherEffects(fixture)
    }

    private fun withAssembly(test: (ActivityScenario<VoiceInputActivity>, WakeAssemblyFixture, Catalog) -> Unit) {
        val app = context.applicationContext
        assertSame("Explicit controlled App required; this is not default App acceptance",
            WakeAssemblyTestApplication::class.java, app.javaClass)
        val application = app as WakeAssemblyTestApplication
        val fixture = application.wakeFixture
        assertFalse("SETUP: fresh process required", fixture.installed.get())
        assertTrue("SETUP: no existing owned resources", settled())
        val permissions = listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.POST_NOTIFICATIONS)
        val permissionState = permissions.map(context::checkSelfPermission)
        assertTrue("SETUP: use existing grants only", permissionState.all { it == PackageManager.PERMISSION_GRANTED })
        assertFalse("SETUP: unlocked device required", context.getSystemService(KeyguardManager::class.java).isDeviceLocked)
        fixture.installOnce() // Existing scoped controlled composition, never creates a wake coordinator.
        val catalog = Catalog(fixture)
        var host: VoiceInputActivity? = null
        val observer = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
                if (activity is VoiceInputActivity) {
                    assertNull(host)
                    host = activity
                    activity.deviceCatalogFactory = { actual -> assertSame(activity, actual); catalog }
                }
            }
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        }
        instrumentation.runOnMainSync { application.registerActivityLifecycleCallbacks(observer) }
        var scenario: ActivityScenario<VoiceInputActivity>? = null
        var primary: Throwable? = null
        try {
            val launched = ActivityScenario.launch(VoiceInputActivity::class.java)
            scenario = launched
            test(launched, fixture, catalog)
            assertEquals(permissionState, permissions.map(context::checkSelfPermission))
        } catch (failure: Throwable) {
            primary = failure
            throw failure
        } finally {
            // Release only this fixture's finite own barriers. No service kill/reset/force-stop.
            var cleanupFailure: Throwable? = null
            fun attempt(action: () -> Unit) {
                try { action() } catch (failure: Throwable) {
                    val original = primary ?: cleanupFailure
                    if (original == null) cleanupFailure = failure
                    else if (original !== failure) original.addSuppressed(failure)
                }
            }
            fixture.releaseBarriers()
            attempt { scenario?.onActivity { it.findViewById<Button>(R.id.voice_cancel_button).performClick() } }
            attempt { scenario?.close() }
            var cleanupKnown = false
            attempt {
                await("actual own cleanup before restoring ports") { settled() }
                cleanupKnown = true
            }
            // Unknown settlement never restores ports, and never manufactures an ACK.
            if (cleanupKnown) attempt { fixture.restoreAfterQuiescentCleanup() }
            attempt { instrumentation.runOnMainSync { application.unregisterActivityLifecycleCallbacks(observer) } }
            if (primary == null) cleanupFailure?.let { throw it }
        }
    }

    private fun assertNoNativeOrOtherEffects(fixture: WakeAssemblyFixture) {
        assertEquals(0, fixture.shortPermits.get())
        assertEquals(0, fixture.bytePermits.get())
        assertEquals(0, fixture.shortSamples.get())
        assertEquals(0, fixture.decodes.get())
        assertEquals(0, fixture.native.accepts.get())
        assertEquals(0, fixture.native.results.get())
        assertEquals(0, fixture.searchRequests.get())
        assertEquals(0, fixture.fullFactories.get())
        assertEquals(0, fixture.navigationCalls.get())
        assertEquals("No WakeListeningService started", 0, fixture.serviceStarts.get())
    }
    private fun settled(): Boolean = !AudioDiagnosticService.snapshot.running &&
        !DictationCoordinator.isBusy() && !AudioRuntime.isBusy() && !InferenceRuntime.isBusy()
    private fun await(label: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 5_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(25)
        }
        fail("Finite assembly condition not reached: $label")
    }
    private class Catalog(private val fixture: WakeAssemblyFixture) : VoiceDeviceCatalog {
        var available = true
        val reads = AtomicInteger()
        override fun snapshot(): List<VoiceDeviceFact> {
            reads.incrementAndGet()
            return if (available) listOf(VoiceDeviceFact(fixture.output.id, fixture.output.type,
                fixture.output.sink, fixture.output.label)) else emptyList()
        }
        override fun register(listener: () -> Unit) = Unit
        override fun unregister(listener: () -> Unit) = Unit
    }
}
