package com.samantha.assistant

import android.app.AlertDialog
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.widget.Button
import android.widget.Spinner
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import com.samantha.core.RouteEnumeration
import com.samantha.core.RouteFamily
import com.samantha.core.RoutePort
import com.samantha.core.RouteRole
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Controlled external catalog + real Activity. Each method needs its own fresh startup runner process.
 * Listener inspection reads only UI callback identity; it never creates capabilities or mutates policy.
 * No physical audio, production-default Application, permission grant or native proof is claimed.
 */
@RunWith(AndroidJUnit4::class)
class WakeRouteSelectionRefreshIndependentTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val fixture: WakeAssemblyFixture get() {
        val app = context.applicationContext
        check(app is WakeAssemblyTestApplication) { "Select explicit WakeAssemblyTestRunner in a fresh process" }
        return app.wakeFixture
    }
    private fun catalog(input: List<Pair<Int, RouteFamily>> = listOf(370 to RouteFamily.SCO),
        output: List<Pair<Int, RouteFamily>> = listOf(366 to RouteFamily.SCO)) = RouteEnumeration(
        input.map { RoutePort(it.first, RouteRole.INPUT, it.second) },
        output.map { RoutePort(it.first, RouteRole.OUTPUT, it.second) })
    private fun noWork() {
        assertEquals(0, fixture.serviceStarts.get()); assertTrue(fixture.recorders.isEmpty())
        assertEquals(0, fixture.decodes.get()); assertEquals(0, fixture.navigationCalls.get())
        assertEquals(0, fixture.searchRequests.get()); assertEquals(0, fixture.fullFactories.get())
    }
    private fun withScreen(raw: RouteEnumeration = catalog(), service: Boolean = true,
        test: (ActivityScenario<WakeListeningActivity>) -> Unit) {
        fixture.routeEnumerationOverride = raw
        noWork()
        try {
            ActivityScenario.launch<WakeListeningActivity>(Intent(context, WakeListeningActivity::class.java)
                .putExtra(WakeListeningService.MODE_SERVICE, service)).use { scenario ->
                instrumentation.waitForIdleSync(); test(scenario)
            }
        } finally { noWork() }
    }
    private fun <T> ui(scenario: ActivityScenario<WakeListeningActivity>, read: (WakeListeningActivity) -> T): T {
        val result = AtomicReference<Result<T>>()
        scenario.onActivity { activity -> result.set(runCatching { read(activity) }) }
        return result.get().getOrThrow()
    }
    private fun rows(scenario: ActivityScenario<WakeListeningActivity>, id: Int): List<String> = ui(scenario) {
        val adapter = it.findViewById<Spinner>(id).adapter
        (0 until adapter.count).map { index -> adapter.getItem(index).toString() }
    }
    private fun selected(scenario: ActivityScenario<WakeListeningActivity>, id: Int): String = ui(scenario) {
        it.findViewById<Spinner>(id).selectedItem.toString()
    }
    private fun selectedIndex(scenario: ActivityScenario<WakeListeningActivity>, id: Int): Int = ui(scenario) {
        it.findViewById<Spinner>(id).selectedItemPosition
    }
    private fun enabled(scenario: ActivityScenario<WakeListeningActivity>): Boolean = ui(scenario) {
        it.findViewById<Button>(R.id.wake_start).isEnabled
    }
    private fun refresh(scenario: ActivityScenario<WakeListeningActivity>) {
        ui(scenario) { assertTrue(it.findViewById<Button>(R.id.wake_refresh).performClick()) }
        instrumentation.waitForIdleSync()
    }
    private fun choose(scenario: ActivityScenario<WakeListeningActivity>, id: Int, expectedId: Int) {
        val text = rows(scenario, id).single { it.contains(expectedId.toString()) }
        val resource = context.resources.getResourceEntryName(id)
        checkNotNull(device.findObject(By.res(context.packageName, resource))).click()
        instrumentation.waitForIdleSync()
        checkNotNull(device.findObject(By.text(text))).click()
        instrumentation.waitForIdleSync()
        assertEquals(text, selected(scenario, id))
    }
    private fun chooseBoth(scenario: ActivityScenario<WakeListeningActivity>) {
        choose(scenario, R.id.wake_input, 370); choose(scenario, R.id.wake_output, 366)
    }
    private fun callback(scenario: ActivityScenario<WakeListeningActivity>): AudioDeviceCallback = ui(scenario) { activity ->
        val fields = activity.javaClass.declaredFields.filter { AudioDeviceCallback::class.java.isAssignableFrom(it.type) }
        val callbacks = fields.mapNotNull { field -> field.isAccessible = true; field.get(activity) as? AudioDeviceCallback }
        check(callbacks.size == 1) { "Expected exactly one actual Activity-owned AudioDeviceCallback, not a surrogate" }
        callbacks.single()
    }
    private fun notifyAdded(callback: AudioDeviceCallback) {
        instrumentation.runOnMainSync { callback.onAudioDevicesAdded(emptyArray<AudioDeviceInfo>()) }
        instrumentation.waitForIdleSync()
    }
    private fun consent(scenario: ActivityScenario<WakeListeningActivity>): AlertDialog = ui(scenario) { activity ->
        val dialogs = activity.javaClass.declaredFields.filter { AlertDialog::class.java.isAssignableFrom(it.type) }
            .mapNotNull { field -> field.isAccessible = true; field.get(activity) as? AlertDialog }
        checkNotNull(dialogs.singleOrNull { it.isShowing }) { "Actual visible consent dialog is required" }
    }

    @Test fun allFourEligibleFamiliesAreShownAndOtherNeverBecomesDevice() {
        val values = listOf(370 to RouteFamily.SCO, 371 to RouteFamily.BLE_HEADSET,
            372 to RouteFamily.WIRED_HEADSET, 373 to RouteFamily.USB_HEADSET, 999 to RouteFamily.OTHER)
        withScreen(catalog(values, values)) { scenario ->
            for (id in listOf(R.id.wake_input, R.id.wake_output)) {
                val actual = rows(scenario, id)
                assertEquals(5, actual.size)
                for (port in 370..373) assertTrue(actual.any { it.contains(port.toString()) })
                assertFalse(actual.any { it.contains("999") })
                assertEquals(0, selectedIndex(scenario, id))
            }
            assertFalse(enabled(scenario))
        }
    }

    @Test fun wrongRoleAndDuplicateHiddenByOtherStayUnavailable() {
        val invalid = listOf(
            RouteEnumeration(listOf(RoutePort(370, RouteRole.OUTPUT, RouteFamily.SCO)),
                listOf(RoutePort(366, RouteRole.OUTPUT, RouteFamily.SCO))),
            catalog(listOf(370 to RouteFamily.OTHER, 370 to RouteFamily.SCO)),
        )
        withScreen(invalid.first()) { scenario ->
            for (raw in invalid) {
                fixture.routeEnumerationOverride = raw; refresh(scenario)
                assertFalse(enabled(scenario))
                assertEquals(0, selectedIndex(scenario, R.id.wake_input))
                assertEquals(0, selectedIndex(scenario, R.id.wake_output))
                assertEquals(1, rows(scenario, R.id.wake_input).size)
                assertEquals(1, rows(scenario, R.id.wake_output).size)
            }
        }
    }

    @Test fun direction128IsVisibleAnd129IsNotSanitized() {
        withScreen(catalog((1..128).map { it to RouteFamily.SCO })) { scenario ->
            assertEquals(129, rows(scenario, R.id.wake_input).size)
            fixture.routeEnumerationOverride = catalog((1..129).map { it to RouteFamily.SCO })
            refresh(scenario)
            assertEquals(1, rows(scenario, R.id.wake_input).size)
            assertFalse(enabled(scenario))
        }
    }

    @Test fun bothExplicitSelectionsAreRequiredEvenWhenOnlyOnePairExists() {
        withScreen { scenario ->
            assertFalse(enabled(scenario))
            choose(scenario, R.id.wake_output, 366)
            assertFalse(enabled(scenario))
            choose(scenario, R.id.wake_input, 370)
            assertTrue(enabled(scenario))
            noWork()
        }
    }

    @Test fun emptyDirectionsAndExistingDevicesWithoutChoiceHaveDifferentStatus() {
        withScreen { scenario ->
            val withoutChoice = ui(scenario) { it.findViewById<android.widget.TextView>(R.id.wake_status).text.toString() }
            for (raw in listOf(catalog(emptyList()), catalog(output = emptyList()), catalog(emptyList(), emptyList()))) {
                fixture.routeEnumerationOverride = raw; refresh(scenario)
                assertFalse(enabled(scenario))
                val unavailable = ui(scenario) { it.findViewById<android.widget.TextView>(R.id.wake_status).text.toString() }
                assertNotEquals(withoutChoice, unavailable)
            }
        }
    }

    @Test fun explicitFullPortChoiceSurvivesReorderAndOtherInsertion() {
        withScreen(catalog(listOf(371 to RouteFamily.USB_HEADSET, 370 to RouteFamily.SCO),
            listOf(367 to RouteFamily.USB_HEADSET, 366 to RouteFamily.SCO))) { scenario ->
            chooseBoth(scenario)
            fixture.routeEnumerationOverride = catalog(listOf(999 to RouteFamily.OTHER, 370 to RouteFamily.SCO, 371 to RouteFamily.USB_HEADSET),
                listOf(366 to RouteFamily.SCO, 998 to RouteFamily.OTHER, 367 to RouteFamily.USB_HEADSET))
            refresh(scenario)
            assertTrue(selected(scenario, R.id.wake_input).contains("370"))
            assertTrue(selected(scenario, R.id.wake_output).contains("366"))
            assertTrue(enabled(scenario))
        }
    }

    @Test fun disappearanceAndSameIdFamilyChangeResetOnlyAffectedChoice() {
        withScreen { scenario ->
            chooseBoth(scenario)
            fixture.routeEnumerationOverride = catalog(listOf(371 to RouteFamily.SCO))
            refresh(scenario)
            assertEquals(0, selectedIndex(scenario, R.id.wake_input))
            assertTrue(selected(scenario, R.id.wake_output).contains("366"))
            assertFalse(enabled(scenario))
            fixture.routeEnumerationOverride = catalog(); refresh(scenario); chooseBoth(scenario)
            fixture.routeEnumerationOverride = catalog(listOf(370 to RouteFamily.BLE_HEADSET))
            refresh(scenario)
            assertEquals(0, selectedIndex(scenario, R.id.wake_input))
            assertTrue(selected(scenario, R.id.wake_output).contains("366"))
            assertFalse(enabled(scenario))
        }
    }

    @Test fun recreationDoesNotRestoreConsentOrImplicitSelection() {
        withScreen { scenario ->
            chooseBoth(scenario); assertTrue(enabled(scenario))
            scenario.recreate(); instrumentation.waitForIdleSync()
            assertEquals(0, selectedIndex(scenario, R.id.wake_input))
            assertEquals(0, selectedIndex(scenario, R.id.wake_output))
            assertFalse(enabled(scenario))
        }
    }

    @Test fun resumeWithoutStopRefreshesChangedExternalCatalog() {
        withScreen { scenario ->
            chooseBoth(scenario)
            scenario.moveToState(Lifecycle.State.STARTED)
            fixture.routeEnumerationOverride = catalog(listOf(371 to RouteFamily.SCO))
            scenario.moveToState(Lifecycle.State.RESUMED); instrumentation.waitForIdleSync()
            assertFalse(rows(scenario, R.id.wake_input).any { it.contains("370") })
            assertTrue(rows(scenario, R.id.wake_input).any { it.contains("371") })
            assertEquals(0, selectedIndex(scenario, R.id.wake_input))
            assertFalse(enabled(scenario))
        }
    }

    @Test fun permissionResultRefreshesWithoutSelectingOrRequestingWork() {
        withScreen { scenario ->
            fixture.routeEnumerationOverride = catalog(listOf(371 to RouteFamily.SCO))
            val before = fixture.routeCatalogReads.get()
            // Notification wiring only: this does not change the actual Android permission.
            ui(scenario) { it.onRequestPermissionsResult(104, arrayOf(android.Manifest.permission.BLUETOOTH_CONNECT),
                intArrayOf(android.content.pm.PackageManager.PERMISSION_DENIED)) }
            instrumentation.waitForIdleSync()
            assertTrue("Permission-result notification refreshes the external catalog boundary",
                fixture.routeCatalogReads.get() > before)
            assertEquals(0, selectedIndex(scenario, R.id.wake_input))
            assertFalse(enabled(scenario))
        }
    }

    @Test fun actualOwnedCallbackRefreshesAndOldPausedCallbackIsInert() {
        withScreen { scenario ->
            val listener = callback(scenario)
            fixture.routeEnumerationOverride = catalog(listOf(371 to RouteFamily.SCO))
            notifyAdded(listener)
            assertTrue(rows(scenario, R.id.wake_input).any { it.contains("371") })
            scenario.moveToState(Lifecycle.State.STARTED)
            val before = fixture.routeCatalogReads.get()
            fixture.routeEnumerationOverride = catalog(listOf(372 to RouteFamily.SCO))
            notifyAdded(listener)
            assertEquals("Paused old listener cannot enumerate", before, fixture.routeCatalogReads.get())
            scenario.moveToState(Lifecycle.State.RESUMED); instrumentation.waitForIdleSync()
            assertTrue(rows(scenario, R.id.wake_input).any { it.contains("372") })
        }
    }

    @Test fun refreshedSameDisplayIdsRevokeActualConsent() {
        withScreen { scenario ->
            chooseBoth(scenario)
            ui(scenario) { assertTrue(it.findViewById<Button>(R.id.wake_start).performClick()) }
            instrumentation.waitForIdleSync()
            val old = consent(scenario)
            notifyAdded(callback(scenario))
            assertFalse(old.isShowing)
            assertTrue(selected(scenario, R.id.wake_input).contains("370"))
            assertTrue(selected(scenario, R.id.wake_output).contains("366"))
            noWork()
        }
    }

    @Test fun renderTicksDoNotContinuouslyEnumerateOrRevokeConsent() {
        withScreen { scenario ->
            chooseBoth(scenario)
            ui(scenario) { assertTrue(it.findViewById<Button>(R.id.wake_start).performClick()) }
            instrumentation.waitForIdleSync()
            val dialog = consent(scenario)
            val before = fixture.routeCatalogReads.get()
            val tickWindow = java.util.concurrent.CountDownLatch(1)
            instrumentation.runOnMainSync {
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ tickWindow.countDown() }, 600L)
            }
            assertTrue("Finite window includes existing render ticks", tickWindow.await(2, java.util.concurrent.TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
            assertEquals("Render-only ticks must not enumerate", before, fixture.routeCatalogReads.get())
            assertTrue("No unrelated tick revokes fresh actual consent", dialog.isShowing)
        }
    }

    @Test fun pauseAndModeSwitchDismissActualConsentWithoutLateWork() {
        withScreen { scenario ->
            chooseBoth(scenario)
            ui(scenario) { assertTrue(it.findViewById<Button>(R.id.wake_start).performClick()) }
            instrumentation.waitForIdleSync()
            val old = consent(scenario)
            scenario.moveToState(Lifecycle.State.STARTED)
            assertFalse(old.isShowing)
            scenario.moveToState(Lifecycle.State.RESUMED); instrumentation.waitForIdleSync()
            noWork()
            ui(scenario) { activity ->
                fun children(view: android.view.View): List<android.view.View> = listOf(view) +
                    if (view is android.view.ViewGroup) (0 until view.childCount).flatMap { children(view.getChildAt(it)) }
                    else emptyList()
                val mode = children(activity.window.decorView).filterIsInstance<android.widget.CheckBox>()
                    .single { it.text.toString() == activity.getString(R.string.service_voice_mode) }
                assertTrue(mode.performClick())
            }
            instrumentation.waitForIdleSync()
            noWork()
        }
    }

    @Test fun negativeActualConsentCannotStartAnyWork() {
        withScreen { scenario ->
            chooseBoth(scenario)
            ui(scenario) { assertTrue(it.findViewById<Button>(R.id.wake_start).performClick()) }
            instrumentation.waitForIdleSync()
            val dialog = consent(scenario)
            instrumentation.runOnMainSync { assertTrue(dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()) }
            instrumentation.waitForIdleSync()
            assertFalse(dialog.isShowing)
            assertEquals(0, fixture.native.modelCreations.get())
            noWork()
        }
    }

    @Test fun legacyModeUsesSameExplicitChoiceAndRefreshRules() {
        withScreen(service = false) { scenario ->
            assertFalse(enabled(scenario))
            chooseBoth(scenario); assertTrue(enabled(scenario))
            fixture.routeEnumerationOverride = catalog(listOf(371 to RouteFamily.SCO))
            refresh(scenario)
            assertEquals(0, selectedIndex(scenario, R.id.wake_input))
            assertFalse(enabled(scenario))
        }
    }
}
