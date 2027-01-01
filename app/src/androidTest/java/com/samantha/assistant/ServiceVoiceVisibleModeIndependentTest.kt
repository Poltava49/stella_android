package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.CheckBox
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.UiDevice
import com.samantha.core.ProcessQuarantinePhase
import com.samantha.core.WakeServiceSessionPolicy
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Partial V01/V02/V14 UI placements: actual UI/permissions and controlled wake/Stop.
 * These tests do not observe service dictation/search/TTS effect denial. Those gates
 * require an actual service-leaf fixture and remain open, as does a full cycle.
 * Each method requires a fresh WakeAssemblyTestRunner process. The denied case also
 * requires initially denied RECORD_AUDIO; no permission revoke/process kill/reset.
 * Existing startup ports control only routes/capture/wake-native leaves. Application,
 * visible facts, permission checks, service, cycle and UI remain production objects.
 */
@RunWith(AndroidJUnit4::class)
class ServiceVoiceVisibleModeIndependentTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val permissions = listOf(Manifest.permission.RECORD_AUDIO,
        Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
    private fun app(): WakeAssemblyTestApplication = context.applicationContext.let {
        check(it is WakeAssemblyTestApplication) { "Requires existing WakeAssemblyTestRunner" }
        it
    }
    private fun <T> main(action: () -> T): T {
        val result = AtomicReference<Result<T>>()
        instrumentation.runOnMainSync { result.set(runCatching(action)) }
        return result.get().getOrThrow()
    }
    private fun until(message: String, condition: () -> Boolean) {
        assertTrue(message, device.wait(object : Condition<UiDevice, Boolean> {
            override fun apply(device: UiDevice) = condition()
        }, 5000L))
    }
    private fun click(id: Int) {
        UiTestViewport.reveal(id)
        val control = checkNotNull(device.findObject(By.res(context.packageName,
            context.resources.getResourceEntryName(id))))
        assertTrue("Actual enabled control", control.isEnabled)
        control.click()
        instrumentation.waitForIdleSync()
    }
    private fun dialogButton(name: String) {
        checkNotNull(device.findObject(By.res("android", name))).click()
        instrumentation.waitForIdleSync()
    }
    private class Creations : Application.ActivityLifecycleCallbacks {
        val created = CopyOnWriteArrayList<Class<out Activity>>()
        val resumed = CopyOnWriteArrayList<Class<out Activity>>()
        override fun onActivityCreated(a: Activity, state: Bundle?) { created.add(a.javaClass) }
        override fun onActivityResumed(a: Activity) { resumed.add(a.javaClass) }
        override fun onActivityStarted(a: Activity) = Unit
        override fun onActivityPaused(a: Activity) = Unit
        override fun onActivityStopped(a: Activity) = Unit
        override fun onActivitySaveInstanceState(a: Activity, state: Bundle) = Unit
        override fun onActivityDestroyed(a: Activity) = Unit
    }
    private fun assertNoWakeMatchOrNavigation(f: WakeAssemblyFixture) {
        assertEquals(0, f.navigationCalls.get())
        assertEquals(0, f.native.results.get())
    }
    private fun assertOff() {
        val snapshot = main { app().serviceVoiceCycleCoordinator.snapshot() }
        assertEquals("OFF", snapshot.phase)
        assertFalse(snapshot.busy)
        assertEquals(WakeServiceSessionPolicy.Phase.OFF, main { app().wakeCoordinator.snapshot().phase })
        assertFalse(AudioRuntime.isBusy())
        assertFalse(InferenceRuntime.isBusy())
    }
    private fun runVisible(action: (ActivityScenario<WakeListeningActivity>, Creations) -> Unit) {
        assertEquals(ProcessQuarantinePhase.CLEAR, RuntimeAdmission.authority.snapshot.phase)
        val application = app()
        val trace = Creations()
        application.registerActivityLifecycleCallbacks(trace)
        var scenario: ActivityScenario<WakeListeningActivity>? = null
        var primary: Throwable? = null
        try {
            // The mode extra selects presentation only. It must not issue start/consent authority.
            val launched = ActivityScenario.launch<WakeListeningActivity>(Intent(context, WakeListeningActivity::class.java)
                .putExtra(WakeListeningService.MODE_SERVICE, true))
            scenario = launched
            until("Actual visible focused Activity", {
                var focused = false
                launched.onActivity { focused = it.hasWindowFocus() }
                focused
            })
            launched.onActivity { activity ->
                val box = activity.findViewById<android.view.ViewGroup>(R.id.wake_card)
                    .let { card -> (0 until card.childCount).map { card.getChildAt(it) } }
                    .filterIsInstance<CheckBox>().single()
                assertEquals(context.getString(R.string.service_voice_mode), box.text.toString())
                assertTrue(box.isChecked)
            }
            assertOff()
            assertTrue(application.wakeFixture.recorders.isEmpty())
            assertNoWakeMatchOrNavigation(application.wakeFixture)
            assertEquals(listOf(WakeListeningActivity::class.java), trace.created.toList())
            action(launched, trace)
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
            application.wakeFixture.releaseBarriers()
            attempt { device.findObject(By.res("android", "button2"))?.click(); instrumentation.waitForIdleSync() }
            attempt { scenario?.onActivity { application.serviceVoiceCycleCoordinator.stopFromVisibleUi(it) } }
            attempt { until("Actual own cleanup before restoring fixture", {
                !AudioRuntime.isBusy() && !InferenceRuntime.isBusy() &&
                    main { !application.serviceVoiceCycleCoordinator.snapshot().busy }
            }) }
            attempt { scenario?.close() }
            attempt { application.wakeFixture.restoreAfterQuiescentCleanup() }
            application.unregisterActivityLifecycleCallbacks(trace)
            if (primary == null) cleanupFailure?.let { throw it }
        }
    }
    private fun showServiceConsent() {
        click(R.id.wake_start)
        assertTrue(device.hasObject(By.text(context.getString(R.string.service_voice_consent_title))))
        assertTrue(device.hasObject(By.text(context.getString(R.string.service_voice_consent))))
        assertTrue(app().wakeFixture.recorders.isEmpty())
        assertOff()
    }

    @Test(timeout = 30_000L)
    fun modeIntentAndCancelledConsentNeverStartOrLaunchAfterHome() {
        runVisible { _, trace ->
            showServiceConsent()
            dialogButton("button2")
            assertOff()
            assertTrue(app().wakeFixture.recorders.isEmpty())
            assertNoWakeMatchOrNavigation(app().wakeFixture)
            val creations = trace.created.toList()
            val resumes = trace.resumed.toList()
            device.pressHome()
            until("Actual Home leaves application foreground", {
                device.currentPackageName != context.packageName
            })
            instrumentation.waitForIdleSync()
            assertOff()
            assertEquals(creations, trace.created.toList())
            assertEquals(resumes, trace.resumed.toList())
            assertNoWakeMatchOrNavigation(app().wakeFixture)
        }
    }

    @Test(timeout = 30_000L)
    fun actualMissingMicrophonePermissionDeniesAcceptedServiceConsentWithoutAutoretry() {
        assertEquals("Fresh denied permission prerequisite", PackageManager.PERMISSION_DENIED,
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO))
        permissions.filter { it != Manifest.permission.RECORD_AUDIO }.forEach {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
        }
        runVisible { scenario, trace ->
            showServiceConsent()
            dialogButton("button1")
            until("Actual admission reports denial", {
                device.hasObject(By.res(context.packageName, "wake_status")
                    .text(context.getString(R.string.wake_denied)))
            })
            assertOff()
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            until("Actual focus returns", { var focused = false; scenario.onActivity { focused = it.hasWindowFocus() }; focused })
            instrumentation.waitForIdleSync()
            assertOff()
            assertTrue(app().wakeFixture.recorders.isEmpty())
            assertNoWakeMatchOrNavigation(app().wakeFixture)
            assertEquals(listOf(WakeListeningActivity::class.java), trace.created.toList())
            assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.RECORD_AUDIO))
        }
    }

    @Test(timeout = 30_000L)
    fun explicitServiceStopSettlesControlledWakeWithoutWakeMatchOrNavigation() {
        permissions.forEach { instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it) }
        runVisible { _, trace ->
            val f = app().wakeFixture
            showServiceConsent()
            dialogButton("button1")
            until("Actual service wake owner is LISTENING", {
                main { app().wakeCoordinator.snapshot().phase == WakeServiceSessionPolicy.Phase.LISTENING }
            })
            assertTrue(main { app().serviceVoiceCycleCoordinator.snapshot().busy })
            assertTrue(f.recorders.single().started.get())
            assertEquals(0, f.bytePermits.get()) // No controlled wake PCM is supplied.
            assertEquals(0, f.native.results.get())
            click(R.id.wake_stop)
            until("Explicit service Stop settles addressed owners", {
                main { !app().serviceVoiceCycleCoordinator.snapshot().busy } &&
                    !AudioRuntime.isBusy() && !InferenceRuntime.isBusy()
            })
            assertOff()
            assertEquals(1, f.recorders.single().released.get())
            assertEquals(1, f.native.recognizerCloses.get())
            assertEquals(1, f.native.modelCloses.get())
            assertNoWakeMatchOrNavigation(f)
            assertEquals(listOf(WakeListeningActivity::class.java), trace.created.toList())
            assertEquals(ProcessQuarantinePhase.CLEAR, RuntimeAdmission.authority.snapshot.phase)
        }
    }
}
