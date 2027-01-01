package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.os.Bundle
import android.os.SystemClock
import android.widget.Button
import android.widget.Spinner
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.WebSearchController
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** BV02 causal RED/GREEN on the independently reviewed seam-only baseline.
 * Actual Activity lifecycle and production Application; only catalog facts are controlled.
 * No permission change, capture click, service/backend replacement, native/model or authority reset.
 */
@RunWith(AndroidJUnit4::class)
class VoiceDeviceCatalogResumeIndependentTest {
    @Test(timeout = 30_000)
    fun lateCommunicationCatalogOnResumeRefreshesCaptureSelectorAndStartWithoutRestart() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val application = context.applicationContext as Application
        assertSame("SETUP: production Application required", SamanthaApplication::class.java, application.javaClass)
        val permissions = listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.POST_NOTIFICATIONS)
        val permissionsBefore = permissions.map(context::checkSelfPermission)
        assertTrue("SETUP: use already granted permissions; never grant or revoke here",
            permissionsBefore.all { it == PackageManager.PERMISSION_GRANTED })
        assertFalse("SETUP: unlocked device required", context.getSystemService(KeyguardManager::class.java).isDeviceLocked)
        assertIdle()
        val source = Catalog()
        val starts = AtomicInteger()
        val stops = AtomicInteger()
        val resumes = AtomicInteger()
        val preCreated = AtomicInteger()
        var host: VoiceInputActivity? = null
        val lifecycle = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
                if (activity !is VoiceInputActivity) return
                assertNull("SETUP: exactly one target Activity", host)
                preCreated.incrementAndGet()
                host = activity
                activity.deviceCatalogFactory = { actual ->
                    assertSame(activity, actual)
                    source
                }
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) { if (activity === host) starts.incrementAndGet() }
            override fun onActivityResumed(activity: Activity) { if (activity === host) resumes.incrementAndGet() }
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) { if (activity === host) stops.incrementAndGet() }
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        }
        instrumentation.runOnMainSync { application.registerActivityLifecycleCallbacks(lifecycle) }
        try {
            ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    assertSame(host, activity)
                    assertEquals(1, preCreated.get())
                    assertEquals(1, starts.get())
                    assertEquals(0, stops.get())
                    assertEquals(1, resumes.get())
                    assertTrue("SETUP: catalog source must actually be read", source.reads.get() > 0)
                    assertEquals(0, activity.findViewById<Spinner>(R.id.voice_devices).adapter.count)
                    assertFalse(activity.findViewById<Button>(R.id.voice_start_button).isEnabled)
                    assertOtherGuards(activity)
                }
                // No callback emission or manual Refresh: real onResume must re-read the source.
                source.facts = listOf(VoiceDeviceFact(12001, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, true, "Xiaomi"))
                scenario.moveToState(Lifecycle.State.STARTED)
                scenario.moveToState(Lifecycle.State.RESUMED)
                scenario.onActivity { activity ->
                    assertSame("SETUP: retain the same Activity", host, activity)
                    assertEquals("SETUP: no second onStart", 1, starts.get())
                    assertEquals("SETUP: no onStop", 0, stops.get())
                    assertEquals("SETUP: second real onResume", 2, resumes.get())
                    assertOtherGuards(activity)
                }
                val deadline = SystemClock.uptimeMillis() + 5_000
                var refreshed = false
                while (SystemClock.uptimeMillis() < deadline) {
                    scenario.onActivity { activity ->
                        refreshed = activity.findViewById<Spinner>(R.id.voice_devices).adapter.count == 1 &&
                            activity.findViewById<Button>(R.id.voice_start_button).isEnabled
                    }
                    if (refreshed) break
                    SystemClock.sleep(25)
                }
                scenario.onActivity { activity ->
                    assertOtherGuards(activity)
                    assertEquals("BV02_STALE_EMPTY: current SCO sink must appear after real resume",
                        1, activity.findViewById<Spinner>(R.id.voice_devices).adapter.count)
                    assertTrue("BV02_START: current candidate and allowed guards must enable Start",
                        activity.findViewById<Button>(R.id.voice_start_button).isEnabled)
                    assertTrue("BV02_SOURCE: resume must read fresh facts", source.reads.get() >= 2)
                    assertEquals(1, starts.get())
                    assertEquals(0, stops.get())
                    assertIdle()
                }
            }
            assertEquals("Permissions preserved", permissionsBefore, permissions.map(context::checkSelfPermission))
            assertIdle()
        } finally {
            instrumentation.runOnMainSync { application.unregisterActivityLifecycleCallbacks(lifecycle) }
        }
    }

    private fun assertOtherGuards(activity: VoiceInputActivity) {
        assertIdle()
        assertFalse("SETUP: memory worker must be idle", VoiceMemoryActions.isWorkerBusy())
        val search = activity.searchCoordinatorFactory().state()
        assertFalse("SETUP: search must be settled", search.busy)
        assertNotSame("SETUP: search must not require restart", WebSearchController.State.RestartRequired, search.state)
        assertFalse("SETUP: no full-speech consent", FullSpeechConfirmation.blocksUserActions(activity))
        assertFalse("SETUP: device remains unlocked", activity.getSystemService(KeyguardManager::class.java).isDeviceLocked)
    }

    private fun assertIdle() {
        assertFalse("SETUP: diagnostic must be idle", AudioDiagnosticService.snapshot.running)
        assertFalse("SETUP: dictation must be idle", DictationCoordinator.isBusy())
        assertNull("SETUP: no audio owner", AudioRuntime.ownership.snapshot.owner)
        assertFalse("SETUP: audio must be idle", AudioRuntime.isBusy())
        assertFalse("SETUP: inference must be idle", InferenceRuntime.isBusy())
    }

    private class Catalog : VoiceDeviceCatalog {
        @Volatile var facts: List<VoiceDeviceFact> = emptyList()
        val reads = AtomicInteger()
        private val listeners = mutableListOf<() -> Unit>()
        override fun snapshot(): List<VoiceDeviceFact> { reads.incrementAndGet(); return facts.toList() }
        override fun register(listener: () -> Unit) { listeners.add(listener) }
        override fun unregister(listener: () -> Unit) { listeners.removeAll { it === listener } }
    }
}
