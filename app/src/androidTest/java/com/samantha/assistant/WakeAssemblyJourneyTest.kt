package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.UiDevice
import com.samantha.core.ProcessQuarantinePhase
import com.samantha.core.WakeServiceSessionPolicy
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Each method requires the startup runner and its own process. No native/provider calls. */
@RunWith(AndroidJUnit4::class)
class WakeAssemblyJourneyTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private fun <T> main(action: () -> T): T {
        val value = AtomicReference<Result<T>>()
        instrumentation.runOnMainSync { value.set(runCatching(action)) }
        return value.get().getOrThrow()
    }
    private fun until(message: String, condition: () -> Boolean) {
        assertTrue(message, device.wait(object : Condition<UiDevice, Boolean> {
            override fun apply(device: UiDevice) = condition()
        }, 5000L))
    }
    private fun <A : Activity> current(type: Class<A>): A? = main {
        ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance(type).singleOrNull()
    }
    private fun click(id: String) {
        reveal(id)
        val objectOnScreen = checkNotNull(device.findObject(By.res(context.packageName, id))) { "Visible production control $id" }
        assertTrue("Enabled production control $id", objectOnScreen.isEnabled)
        objectOnScreen.click(); instrumentation.waitForIdleSync()
    }
    private fun text(id: String, value: String) {
        reveal(id)
        val field = checkNotNull(device.findObject(By.res(context.packageName, id)))
        field.text = value
        instrumentation.waitForIdleSync()
    }
    private fun choose(id: String, label: String) {
        click(id)
        val option = checkNotNull(device.findObject(By.textContains(label)))
        option.click(); instrumentation.waitForIdleSync()
    }
    private fun app(): WakeAssemblyTestApplication {
        val actual = context.applicationContext
        assertTrue("Select WakeAssemblyTestRunner; default runner cannot supply startup composition", actual is WakeAssemblyTestApplication)
        return actual as WakeAssemblyTestApplication
    }
    private fun launchWake(): ActivityScenario<HomeActivity> {
        assertEquals(ProcessQuarantinePhase.CLEAR, RuntimeAdmission.authority.snapshot.phase)
        assertFalse(AudioRuntime.isBusy()); assertFalse(InferenceRuntime.isBusy())
        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
            assertEquals(PackageManager.PERMISSION_GRANTED, context.checkSelfPermission(it))
        }
        val intent = checkNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
        assertEquals(HomeActivity::class.java.name, intent.component?.className)
        val scenario = ActivityScenario.launch<HomeActivity>(intent)
        click("os1_nav_settings"); until("actual Settings", { current(SettingsActivity::class.java) != null })
        click("shell_diagnostics_button"); until("actual diagnostics", { current(MainActivity::class.java) != null })
        click("open_wake_button"); until("actual wake UI", { current(WakeListeningActivity::class.java) != null })
        assertEquals(0, app().wakeFixture.serviceStarts.get())
        return scenario
    }
    private fun startListening() {
        choose("wake_input", "${WakeAssemblyFixture.INPUT}")
        choose("wake_output", "${WakeAssemblyFixture.OUTPUT}")
        click("wake_start")
        assertEquals(0, app().wakeFixture.serviceStarts.get())
        checkNotNull(device.findObject(By.res("android", "button1"))).click()
        until("actual service reaches LISTENING", {
            main { app().wakeCoordinator.snapshot().phase == WakeServiceSessionPolicy.Phase.LISTENING }
        })
        assertEquals(1, app().wakeFixture.serviceStarts.get())
        assertEquals(0, app().wakeFixture.navigationCalls.get())
        assertNotNull(AudioRuntime.ownership.snapshot.owner)
        assertNotNull(InferenceRuntime.ownership.snapshot.kind)
        assertTrue(app().wakeFixture.recorders.single().started.get())
    }
    private fun matchAndReachActualCommand(holdCleanup: Boolean) {
        val f = app().wakeFixture
        f.holdCleanup.set(holdCleanup)
        f.bytePermits.incrementAndGet()
        if (holdCleanup) {
            assertTrue("audio cleanup actually reached", f.audioReleaseEntered.await(5, TimeUnit.SECONDS))
            assertTrue("decoder cleanup actually reached", f.decoderReleaseEntered.await(5, TimeUnit.SECONDS))
            assertEquals(0, f.navigationCalls.get()); assertNull(current(VoiceInputActivity::class.java))
            f.audioRelease.countDown()
            instrumentation.waitForIdleSync()
            assertEquals("decoder acknowledgement still required", 0, f.navigationCalls.get())
            f.decoderRelease.countDown()
        }
        until("real bridge navigates to actual voice host", { current(VoiceInputActivity::class.java) != null })
        until("actual command recorder started", { f.recorders.size == 2 && f.recorders[1].started.get() })
        assertEquals(1, f.navigationCalls.get())
        assertEquals(1, f.native.results.get())
        assertEquals(1, f.native.recognizerCloses.get()); assertEquals(1, f.native.modelCloses.get())
        assertEquals(1, f.recorders[0].released.get())
        f.shortPermits.incrementAndGet()
        until("actual command PCM captured", { f.shortSamples.get() == 1 })
        click("voice_finish_button")
        until("actual decoder consumed CapturedPcm", { f.decodes.get() == 1 })
        until("actual command review", { device.hasObject(By.res(context.packageName, "voice_command_confirm")) || device.hasObject(By.res(context.packageName, "voice_search_import")) })
        assertFalse(AudioDiagnosticService.snapshot.running)
        assertEquals(1, f.recorders[1].released.get())
        assertEquals(0, f.fullFactories.get()); assertEquals(0, f.searchRequests.get())
    }
    private fun stopAndRestore(scenario: ActivityScenario<HomeActivity>?, primary: Throwable?) {
        val f = app().wakeFixture
        var cleanupFailure: Throwable? = null
        fun attempt(action: () -> Unit) {
            try { action() } catch (failure: Throwable) {
                val original = primary ?: cleanupFailure
                if (original == null) cleanupFailure = failure else if (original !== failure) original.addSuppressed(failure)
            }
        }
        f.releaseBarriers()
        attempt {
            if (f.installed.get()) main {
                val coordinator = app().wakeCoordinator
                coordinator.snapshot().generation?.let(coordinator::stopFromUi)
            }
        }
        attempt {
            listOf("full_speech_stop", "voice_cancel_button").forEach { id ->
                device.findObject(By.res(context.packageName, id))?.takeIf { it.isEnabled }?.click()
            }
        }
        attempt { scenario?.close() }
        attempt { until("owned resources quiescent", { !AudioRuntime.isBusy() && !InferenceRuntime.isBusy() }) }
        attempt { f.restoreAfterQuiescentCleanup() }
        if (primary == null) cleanupFailure?.let { throw it }
    }

    @Test(timeout = 120_000L) fun realFgsWakeCleanupCommandSaveAndExplicitFullNoteSpeechAreOneJourney() {
        val f = app().wakeFixture
        val repository = AndroidMemoryStorage(context).repository()
        assertTrue("Disposable test storage must begin empty", repository.all().isEmpty())
        var scenario: ActivityScenario<HomeActivity>? = null
        var primary: Throwable? = null
        try {
            scenario = launchWake()
            startListening()
            matchAndReachActualCommand(holdCleanup = true)
            assertTrue("No write before actual command confirmation", repository.all().isEmpty())
            click("voice_command_confirm")
            until("actual memory saved", { repository.all().size == 1 })
            val note = repository.all().single()
            assertEquals("Проверить фильтр Саманты 104", note.text)
            assertEquals(0, f.searchRequests.get()); assertTrue(f.fullSpeaks.isEmpty())
            click("os1_nav_memory")
            until("actual memory screen", { current(MemoryActivity::class.java) != null })
            text("memory_query", "фильтр Саманты 104"); click("memory_search_button")
            until("actual matching note read control", { device.hasObject(By.res(context.packageName, "full_speech_note_read")) })
            click("full_speech_note_read")
            choose("full_speech_headsets", "CONTROLLED_CATALOG 104")
            click("full_speech_read")
            assertEquals(0, f.fullFactories.get()); assertTrue(f.fullSpeaks.isEmpty())
            device.pressBack(); instrumentation.waitForIdleSync()
            assertFalse(device.hasObject(By.res(context.packageName, "full_speech_consent_confirm")))
            assertEquals(0, f.fullFactories.get())
            click("full_speech_read"); click("full_speech_consent_confirm")
            until("explicit full note speech", { f.fullSpeaks.size == 1 })
            assertFullSpeechProgress(f)
            assertEquals(listOf(note.text), f.fullSpeaks.toList())
            assertEquals(listOf(WakeAssemblyFixture.OUTPUT), f.fullDeviceIds.toList())
            assertSame(current(MemoryActivity::class.java), f.fullFactoryActivities.single())
            assertEquals(listOf(note), repository.all())
            click("full_speech_stop")
            until("full speech owned cleanup", { f.fullReleases.get() == 1 && !AudioRuntime.isBusy() })
            assertEquals(1, f.fullFactories.get()); assertEquals(listOf(note), repository.all())
        } catch (failure: Throwable) { primary = failure; throw failure }
        finally { stopAndRestore(scenario, primary) }
    }

    @Test(timeout = 120_000L) fun realWakeCommandSearchRequiresNetworkReviewAndFreshFullSourceSpeechConsent() {
        val f = app().wakeFixture
        f.command = "найди в интернете Синтетический запрос104"
        val repository = AndroidMemoryStorage(context).repository()
        assertTrue("Disposable test storage must begin empty", repository.all().isEmpty())
        var scenario: ActivityScenario<HomeActivity>? = null
        var primary: Throwable? = null
        try {
            scenario = launchWake(); startListening(); matchAndReachActualCommand(holdCleanup = false)
            click("voice_search_import")
            text("web_query", "Синтетическая правка104"); click("web_review")
            assertEquals(0, f.searchRequests.get()); assertEquals(0, f.fullFactories.get())
            click("web_confirm")
            until("actual source shown", { device.hasObject(By.textContains("Источник104")) })
            assertEquals(1, f.searchRequests.get())
            assertEquals(listOf("Синтетическая правка104"), f.sentQueries.toList())
            reveal("web_results")
            checkNotNull(device.findObject(By.text(context.getString(R.string.web_read_source)))).click()
            choose("full_speech_headsets", "CONTROLLED_CATALOG 104")
            click("full_speech_read")
            device.pressBack(); instrumentation.waitForIdleSync()
            assertEquals(0, f.fullFactories.get()); assertTrue(f.fullSpeaks.isEmpty())
            click("full_speech_read"); click("full_speech_consent_confirm")
            until("explicit full source speech", { f.fullSpeaks.size == 1 })
            assertFullSpeechProgress(f)
            assertEquals(listOf("Фрагмент источника 1. example.com. Источник104. Синтетический фрагмент104"), f.fullSpeaks.toList())
            assertEquals(listOf(WakeAssemblyFixture.OUTPUT), f.fullDeviceIds.toList())
            assertSame(current(VoiceInputActivity::class.java), f.fullFactoryActivities.single())
            click("full_speech_stop")
            until("source speech owned cleanup", { f.fullReleases.get() == 1 && !AudioRuntime.isBusy() })
            assertTrue(repository.all().isEmpty()); assertEquals(1, f.searchRequests.get())
        } catch (failure: Throwable) { primary = failure; throw failure }
        finally { stopAndRestore(scenario, primary) }
    }

    @Test(timeout = 120_000L) fun actualStartConsentCancelAndStopNeverNavigateOrDecodeCommand() {
        val f = app().wakeFixture
        var scenario: ActivityScenario<HomeActivity>? = null
        var primary: Throwable? = null
        try {
            scenario = launchWake()
            choose("wake_input", "${WakeAssemblyFixture.INPUT}")
            choose("wake_output", "${WakeAssemblyFixture.OUTPUT}")
            click("wake_start")
            checkNotNull(device.findObject(By.res("android", "button2"))).click()
            instrumentation.waitForIdleSync()
            assertEquals(0, f.serviceStarts.get()); assertTrue(f.recorders.isEmpty())
            startListening(); click("wake_stop")
            until("actual Stop reaches OFF", { main { app().wakeCoordinator.snapshot().phase == WakeServiceSessionPolicy.Phase.OFF } })
            assertEquals(0, f.navigationCalls.get()); assertEquals(0, f.decodes.get())
            assertEquals(0, f.searchRequests.get()); assertEquals(0, f.fullFactories.get())
            assertTrue(f.fullSpeaks.isEmpty()); assertFalse(AudioRuntime.isBusy()); assertFalse(InferenceRuntime.isBusy())
            assertEquals(1, f.recorders.single().released.get())
            assertEquals(ProcessQuarantinePhase.CLEAR, RuntimeAdmission.authority.snapshot.phase)
        } catch (failure: Throwable) { primary = failure; throw failure }
        finally { stopAndRestore(scenario, primary) }
    }

    private fun assertFullSpeechProgress(f: WakeAssemblyFixture) {
        until("current utterance started callback receipt", { f.fullStartedUtterances.size == 1 })
        reveal("full_speech_status")
        val expected = context.getString(R.string.full_speech_progress, 1, 1)
        until("actual full speech progress after current utterance callback", {
            device.hasObject(By.res(context.packageName, "full_speech_status").text(expected))
        })
    }

    @android.annotation.SuppressLint("DiscouragedApi") // Fixed UI test IDs, no product lookup or state mutation.
    private fun reveal(id: String) {
        val resource = context.resources.getIdentifier(id, "id", context.packageName)
        assertTrue("Production ID exists: $id", resource != 0)
        UiTestViewport.reveal(resource)
    }
}
