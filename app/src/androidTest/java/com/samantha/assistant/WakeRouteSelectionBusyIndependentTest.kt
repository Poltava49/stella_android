package com.samantha.assistant

import android.Manifest
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.widget.Button
import android.widget.Spinner
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.UiDevice
import com.samantha.core.RouteEnumeration
import com.samantha.core.RouteFamily
import com.samantha.core.RoutePort
import com.samantha.core.RouteRole
import com.samantha.core.WakeServiceSessionPolicy
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Fresh-process controlled runner only. Actual coordinator phases are reached through UI consent.
 * Existing fake external recorder/native handles do not prove physical audio or production native ASR.
 * Runtime, including these permission actions, requires a separate exact ROOT execution grant.
 */
@RunWith(AndroidJUnit4::class)
class WakeRouteSelectionBusyIndependentTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val app: WakeAssemblyTestApplication get() = context.applicationContext.let {
        check(it is WakeAssemblyTestApplication) { "Select WakeAssemblyTestRunner in a fresh process" }; it
    }
    private val fixture get() = app.wakeFixture
    private fun <T> main(block: () -> T): T {
        val result = AtomicReference<Result<T>>()
        instrumentation.runOnMainSync { result.set(runCatching(block)) }
        return result.get().getOrThrow()
    }
    private fun until(message: String, condition: () -> Boolean) {
        assertTrue(message, device.wait(object : Condition<UiDevice, Boolean> {
            override fun apply(device: UiDevice) = condition()
        }, 5000L))
    }
    private fun callback(activity: WakeListeningActivity): AudioDeviceCallback {
        val found = activity.javaClass.declaredFields.filter { AudioDeviceCallback::class.java.isAssignableFrom(it.type) }
            .mapNotNull { field -> field.isAccessible = true; field.get(activity) as? AudioDeviceCallback }
        return checkNotNull(found.singleOrNull()) { "Exact Activity-owned listener is required" }
    }
    private fun callbackMustDefer(scenario: ActivityScenario<WakeListeningActivity>, removed: Boolean = false) {
        val priorAdapter = AtomicReference<Any>()
        var before = -1
        scenario.onActivity { activity ->
            priorAdapter.set(activity.findViewById<Spinner>(R.id.wake_input).adapter)
            before = fixture.routeCatalogMainReads.get()
            if (removed) callback(activity).onAudioDevicesRemoved(emptyArray<AudioDeviceInfo>())
            else callback(activity).onAudioDevicesAdded(emptyArray<AudioDeviceInfo>())
        }
        instrumentation.waitForIdleSync()
        scenario.onActivity { activity ->
            assertSame("Queued notification cannot rebind a busy adapter", priorAdapter.get(),
                activity.findViewById<Spinner>(R.id.wake_input).adapter)
            assertEquals("Queued notification cannot enumerate on UI while busy", before, fixture.routeCatalogMainReads.get())
        }
    }
    private fun choose(scenario: ActivityScenario<WakeListeningActivity>, id: Int, port: Int) {
        var label = ""
        scenario.onActivity { activity ->
            val adapter = activity.findViewById<Spinner>(id).adapter
            label = (0 until adapter.count).map { adapter.getItem(it).toString() }.single { it.contains(port.toString()) }
        }
        checkNotNull(device.findObject(By.res(context.packageName, context.resources.getResourceEntryName(id)))).click()
        instrumentation.waitForIdleSync()
        checkNotNull(device.findObject(By.text(label))).click()
        instrumentation.waitForIdleSync()
    }
    private fun chooseAndOpenConsent(scenario: ActivityScenario<WakeListeningActivity>) {
        choose(scenario, R.id.wake_input, WakeAssemblyFixture.INPUT)
        choose(scenario, R.id.wake_output, WakeAssemblyFixture.OUTPUT)
        until("Activity owns visible focus", {
            var focused = false; scenario.onActivity { focused = it.hasWindowFocus() }; focused
        })
        scenario.onActivity { assertTrue(it.findViewById<Button>(R.id.wake_start).performClick()) }
        instrumentation.waitForIdleSync()
        assertEquals(0, fixture.serviceStarts.get())
    }
    private fun positive() {
        checkNotNull(device.findObject(By.res("android", "button1"))).click()
        instrumentation.waitForIdleSync()
    }
    private fun withLegacy(action: (ActivityScenario<WakeListeningActivity>) -> Unit) {
        assertFalse(AudioRuntime.isBusy()); assertFalse(InferenceRuntime.isBusy())
        for (permission in listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.POST_NOTIFICATIONS)) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, permission)
        var scenario: ActivityScenario<WakeListeningActivity>? = null
        var primary: Throwable? = null
        try {
            scenario = ActivityScenario.launch(Intent(context, WakeListeningActivity::class.java)
                .putExtra(WakeListeningService.MODE_SERVICE, false))
            instrumentation.waitForIdleSync()
            action(scenario)
        } catch (failure: Throwable) { primary = failure; throw failure }
        finally {
            var cleanupFailure: Throwable? = null
            fun attempt(action: () -> Unit) {
                try { action() } catch (failure: Throwable) {
                    val original = primary ?: cleanupFailure
                    if (original == null) cleanupFailure = failure
                    else if (original !== failure) original.addSuppressed(failure)
                }
            }
            fixture.releaseBarriers()
            attempt { main { app.wakeCoordinator.snapshot().generation?.let(app.wakeCoordinator::stopFromUi) } }
            attempt { scenario?.close() }
            attempt { until("Actual controlled recorder/native owners settle", { !AudioRuntime.isBusy() && !InferenceRuntime.isBusy() }) }
            attempt { fixture.restoreAfterQuiescentCleanup() }
            if (primary == null) cleanupFailure?.let { throw it }
        }
    }

    @Test fun startingCallbackKeepsActualCatalogAndCannotRestartSession() {
        fixture.holdModelCreation.set(true)
        withLegacy { scenario ->
            chooseAndOpenConsent(scenario); positive()
            assertTrue("Actual startup reached external model barrier", fixture.modelCreationEntered.await(2, TimeUnit.SECONDS))
            try {
                assertEquals(WakeServiceSessionPolicy.Phase.STARTING, main { app.wakeCoordinator.snapshot().phase })
                callbackMustDefer(scenario)
                assertEquals(1, fixture.serviceStarts.get())
                assertEquals(1, fixture.native.modelCreations.get())
            } finally { fixture.modelCreationRelease.countDown() }
        }
    }

    @Test fun listeningAndHeldStoppingDeferDirtyCatalogUntilActualOff() {
        withLegacy { scenario ->
            chooseAndOpenConsent(scenario); positive()
            until("Actual legacy session listens", { main { app.wakeCoordinator.snapshot().phase == WakeServiceSessionPolicy.Phase.LISTENING } })
            assertEquals(1, fixture.serviceStarts.get())
            callbackMustDefer(scenario)
            fixture.holdCleanup.set(true)
            scenario.onActivity { assertTrue(it.findViewById<Button>(R.id.wake_stop).performClick()) }
            assertTrue(fixture.audioReleaseEntered.await(1, TimeUnit.SECONDS))
            assertTrue(fixture.decoderReleaseEntered.await(1, TimeUnit.SECONDS))
            try {
                assertEquals(WakeServiceSessionPolicy.Phase.STOPPING, main { app.wakeCoordinator.snapshot().phase })
                fixture.routeEnumerationOverride = RouteEnumeration(
                    listOf(RoutePort(371, RouteRole.INPUT, RouteFamily.SCO)),
                    listOf(RoutePort(366, RouteRole.OUTPUT, RouteFamily.SCO)))
                callbackMustDefer(scenario, removed = true)
            } finally { fixture.releaseBarriers() }
            until("Actual owned cleanup reaches OFF", { main { app.wakeCoordinator.snapshot().phase == WakeServiceSessionPolicy.Phase.OFF } })
            until("Deferred dirty catalog reaches actual UI", {
                var fresh = false
                scenario.onActivity { activity ->
                    val input = activity.findViewById<Spinner>(R.id.wake_input)
                    fresh = (0 until input.adapter.count).any { input.adapter.getItem(it).toString().contains("371") } &&
                        input.selectedItemPosition == 0
                }
                fresh
            })
            assertEquals(1, fixture.serviceStarts.get())
        }
    }

    @Test fun routeRemovalAfterConsentCannotBecomeListeningOnOldIds() {
        withLegacy { scenario ->
            chooseAndOpenConsent(scenario)
            // No notification: exercises the existing platform/backend fresh-read guard after UI selection.
            fixture.routeEnumerationOverride = RouteEnumeration(emptyList(), emptyList())
            positive()
            until("Attempt has an actual denial or completed start attempt", {
                var denied = false
                scenario.onActivity { activity ->
                    val status = activity.findViewById<android.widget.TextView>(R.id.wake_status).text.toString()
                    denied = status == activity.getString(R.string.wake_denied) ||
                        status == activity.getString(R.string.wake_route_unavailable)
                }
                val phase = main { app.wakeCoordinator.snapshot().phase }
                denied || (fixture.serviceStarts.get() > 0 && !AudioRuntime.isBusy() && !InferenceRuntime.isBusy() &&
                    (phase == WakeServiceSessionPolicy.Phase.ERROR || phase == WakeServiceSessionPolicy.Phase.OFF))
            })
            assertNotEquals(WakeServiceSessionPolicy.Phase.LISTENING, main { app.wakeCoordinator.snapshot().phase })
            assertTrue(fixture.recorders.none { it.started.get() })
            assertEquals(0, fixture.navigationCalls.get())
            assertEquals(0, fixture.decodes.get())
            assertEquals(0, fixture.searchRequests.get())
        }
    }
}
