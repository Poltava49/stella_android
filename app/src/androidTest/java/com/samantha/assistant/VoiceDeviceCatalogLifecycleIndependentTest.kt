package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
import android.os.SystemClock
import android.widget.Button
import android.widget.Spinner
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.WebSearchController
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Five finite BV01–04 catalog cases on the actual UI. No capture/native/model execution.
 * Exact production Application; controlled facts/events only. DV07 actual capture remains OPEN.
 * Each selected method requires its own fresh process; no permissions/ownership are reset.
 */
@RunWith(AndroidJUnit4::class)
class VoiceDeviceCatalogLifecycleIndependentTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test(timeout = 30_000)
    fun foregroundAddedSignalReadsWholeCatalogWithoutStartingAudio() = withScreen(emptyList()) { scenario, source ->
        scenario.onActivity { assertEquals(0, selector(it).adapter.count) }
        val before = source.reads.get()
        scenario.onActivity {
            source.facts = listOf(sco(12011, "Xiaomi"))
            source.currentListener()()
        }
        await(scenario) { selector(it).adapter.count == 1 && start(it).isEnabled }
        scenario.onActivity {
            assertTrue(source.reads.get() > before)
            assertTrue(selector(it).adapter.getItem(0).toString().contains("Xiaomi"))
            assertIdle()
        }
    }

    @Test(timeout = 30_000)
    fun reorderRetainsSelectedIdentityAndReconnectRequiresExplicitChoice() =
        withScreen(listOf(sco(12021, "Same"), sco(12022, "Same"))) { scenario, source ->
            scenario.onActivity { selector(it).setSelection(1) }
            await(scenario) { selector(it).selectedItemPosition == 1 && start(it).isEnabled }
            scenario.onActivity {
                source.facts = listOf(sco(12022, "Same"), sco(12021, "Same"))
                source.currentListener()()
            }
            await(scenario) { selector(it).selectedItemPosition == 0 && start(it).isEnabled }
            scenario.onActivity {
                assertTrue(selector(it).selectedItem.toString().contains("12022"))
                source.facts = listOf(sco(12021, "Same"))
                source.currentListener()()
            }
            await(scenario) { selector(it).adapter.count == 1 && !start(it).isEnabled }
            scenario.onActivity {
                source.facts = listOf(sco(12022, "Same"), sco(12021, "Same"))
                source.currentListener()()
            }
            await(scenario) { selector(it).adapter.count == 2 && !start(it).isEnabled }
            scenario.onActivity { selector(it).setSelection(0) }
            await(scenario) { start(it).isEnabled }
            scenario.onActivity { assertTrue(selector(it).selectedItem.toString().contains("12022")) }
        }

    @Test(timeout = 30_000)
    fun retiredListenerCannotRefreshStoppedOrReenteredActivity() = withScreen(emptyList()) { scenario, source ->
        lateinit var oldListener: () -> Unit
        lateinit var retained: Spinner
        scenario.onActivity { oldListener = source.currentListener(); retained = selector(it) }
        scenario.moveToState(Lifecycle.State.CREATED)
        val stoppedReads = source.reads.get()
        instrumentation.runOnMainSync {
            assertTrue(source.unregistered.any { it === oldListener })
            source.facts = listOf(sco(12031, "ASUS"))
            oldListener()
            assertEquals(stoppedReads, source.reads.get())
            assertEquals(0, retained.adapter.count)
        }
        scenario.moveToState(Lifecycle.State.RESUMED)
        await(scenario) { selector(it).adapter.count == 1 && start(it).isEnabled }
        val reenteredReads = source.reads.get()
        scenario.onActivity {
            val current = source.currentListener()
            assertNotSame(oldListener, current)
            source.facts = emptyList()
            oldListener()
            assertEquals(reenteredReads, source.reads.get())
            assertEquals(1, selector(it).adapter.count)
            current()
        }
        await(scenario) { selector(it).adapter.count == 0 && !start(it).isEnabled }
    }

    @Test(timeout = 30_000)
    fun actualSelectorAdmitsOnlySupportedSinkTypesAndUsesNeutralNames() {
        val supported = listOf(sco(12041, "Xiaomi"),
            VoiceDeviceFact(12042, AudioDeviceInfo.TYPE_BLE_HEADSET, true, "ASUS"),
            VoiceDeviceFact(12043, AudioDeviceInfo.TYPE_WIRED_HEADSET, true, ""),
            VoiceDeviceFact(12044, AudioDeviceInfo.TYPE_USB_HEADSET, true, "USB"))
        val unsupported = listOf(VoiceDeviceFact(12045, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, true, "Xiaomi"),
            VoiceDeviceFact(12046, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, true, "ASUS"),
            VoiceDeviceFact(12047, AudioDeviceInfo.TYPE_BUILTIN_MIC, false, "ASUS"),
            VoiceDeviceFact(12048, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, true, "wired"),
            VoiceDeviceFact(12049, AudioDeviceInfo.TYPE_UNKNOWN, true, "unknown"),
            VoiceDeviceFact(12050, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, false, "source only"))
        withScreen(supported + unsupported) { scenario, source ->
            scenario.onActivity {
                assertEquals(4, selector(it).adapter.count)
                val labels = (0 until selector(it).adapter.count).map { i -> selector(it).adapter.getItem(i).toString() }
                supported.forEach { fact -> assertTrue(labels.any { label -> label.contains(fact.id.toString()) }) }
                unsupported.forEach { fact -> assertFalse(labels.any { label -> label.contains(fact.id.toString()) }) }
                assertTrue(labels.single { label -> label.contains("12043") }.contains("Гарнитура"))
                assertTrue(start(it).isEnabled)
                source.facts = unsupported
                source.currentListener()()
            }
            await(scenario) { selector(it).adapter.count == 0 && !start(it).isEnabled }
        }
    }

    @Test(timeout = 30_000)
    fun catalogFaultClearsOldSelectorAndHeldStartCannotBypassPermissionDenial() =
        withScreen(listOf(sco(12061, "Xiaomi"))) { scenario, source ->
            lateinit var heldStart: Button
            scenario.onActivity {
                heldStart = start(it)
                source.failure = SecurityException("Controlled catalog unavailable")
                source.currentListener()()
            }
            await(scenario) { selector(it).adapter.count == 0 && !start(it).isEnabled }
            scenario.onActivity {
                assertEquals(it.getString(R.string.voice_catalog_unavailable),
                    it.findViewById<TextView>(R.id.voice_status).text.toString())
                source.failure = null
                it.findViewById<Button>(R.id.voice_refresh_button).performClick()
                // The old choice was revoked by the failed read; recovery needs actual explicit choice.
                selector(it).setSelection(0)
            }
            await(scenario) { selector(it).adapter.count == 1 && start(it).isEnabled }
            scenario.onActivity { activity ->
                activity.permissionReader = { permission -> if (permission == Manifest.permission.RECORD_AUDIO)
                    PackageManager.PERMISSION_DENIED else activity.checkSelfPermission(permission) }
                source.currentListener()()
                heldStart.performClick()
                assertFalse(start(activity).isEnabled)
                assertEquals(activity.getString(R.string.permissions_required),
                    activity.findViewById<TextView>(R.id.voice_status).text.toString())
                assertIdle()
                activity.permissionReader = activity::checkSelfPermission
            }
        }

    private fun withScreen(initial: List<VoiceDeviceFact>, test: (ActivityScenario<VoiceInputActivity>, Catalog) -> Unit) {
        val app = context.applicationContext as Application
        assertSame(SamanthaApplication::class.java, app.javaClass)
        val permissions = listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.POST_NOTIFICATIONS)
        val originalPermissions = permissions.map(context::checkSelfPermission)
        assertTrue("SETUP: already granted permissions required", originalPermissions.all { it == PackageManager.PERMISSION_GRANTED })
        assertFalse("SETUP: device must be unlocked", context.getSystemService(KeyguardManager::class.java).isDeviceLocked)
        assertIdle()
        val audio = context.getSystemService(AudioManager::class.java)
        val originalMode = audio.mode
        val originalOutput = audio.communicationDevice?.id
        val source = Catalog(initial)
        var host: VoiceInputActivity? = null
        val lifecycle = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
                if (activity is VoiceInputActivity) {
                    assertNull(host)
                    host = activity
                    activity.deviceCatalogFactory = { actual -> assertSame(activity, actual); source }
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
        instrumentation.runOnMainSync { app.registerActivityLifecycleCallbacks(lifecycle) }
        try {
            ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
                scenario.onActivity {
                    assertSame(host, it)
                    assertTrue(source.reads.get() > 0)
                    assertFalse("SETUP: memory worker must be idle", VoiceMemoryActions.isWorkerBusy())
                    val search = it.searchCoordinatorFactory().state()
                    assertFalse("SETUP: search must be settled", search.busy)
                    assertNotSame("SETUP: search must not require restart", WebSearchController.State.RestartRequired, search.state)
                    assertFalse("SETUP: no consent dialog", FullSpeechConfirmation.blocksUserActions(it))
                }
                test(scenario, source)
            }
            assertEquals(originalPermissions, permissions.map(context::checkSelfPermission))
            assertEquals(originalMode, audio.mode)
            assertEquals(originalOutput, audio.communicationDevice?.id)
            assertIdle()
        } finally {
            instrumentation.runOnMainSync { app.unregisterActivityLifecycleCallbacks(lifecycle) }
        }
    }

    private fun await(scenario: ActivityScenario<VoiceInputActivity>, condition: (VoiceInputActivity) -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 5_000
        var satisfied = false
        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity { satisfied = condition(it) }
            if (satisfied) return
            SystemClock.sleep(25)
        }
        assertTrue("Finite actual UI condition was not reached", satisfied)
    }
    private fun selector(activity: VoiceInputActivity): Spinner = activity.findViewById(R.id.voice_devices)
    private fun start(activity: VoiceInputActivity): Button = activity.findViewById(R.id.voice_start_button)
    private fun sco(id: Int, name: String) = VoiceDeviceFact(id, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, true, name)
    private fun assertIdle() {
        assertFalse(AudioDiagnosticService.snapshot.running)
        assertFalse(DictationCoordinator.isBusy())
        assertNull(AudioRuntime.ownership.snapshot.owner)
        assertFalse(AudioRuntime.isBusy())
        assertFalse(InferenceRuntime.isBusy())
    }
    private class Catalog(initial: List<VoiceDeviceFact>) : VoiceDeviceCatalog {
        var facts = initial
        var failure: RuntimeException? = null
        val reads = AtomicInteger()
        private val listeners = mutableListOf<() -> Unit>()
        val unregistered = mutableListOf<() -> Unit>()
        override fun snapshot(): List<VoiceDeviceFact> { reads.incrementAndGet(); failure?.let { throw it }; return facts.toList() }
        override fun register(listener: () -> Unit) { listeners.add(listener) }
        override fun unregister(listener: () -> Unit) { unregistered.add(listener); listeners.removeAll { it === listener } }
        fun currentListener(): () -> Unit = listeners.single()
    }
}
