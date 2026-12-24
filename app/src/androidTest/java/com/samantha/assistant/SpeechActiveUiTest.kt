package com.samantha.assistant

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.widget.Button
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.samantha.core.DictationProposal
import com.samantha.core.DictationSession
import com.samantha.core.MemoryNote
import com.samantha.core.SpeechMessage
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Actual memory/UI journeys, synthetic headset ID and fake driver; no TTS or AudioDeviceInfo. */
@RunWith(AndroidJUnit4::class)
class SpeechActiveUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val repository get() = AndroidMemoryStorage(context).repository()

    @Before
    fun grantRealPermissionsInFreshOrchestratorProcess() {
        assertFalse(AudioRuntime.isBusy())
        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.POST_NOTIFICATIONS).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
        }
        assertTrue(repository.all().isEmpty())
    }

    @Test
    fun savedOutcomeStartsOnlyOnTapAndStopCleansUpWithoutChangingTheNote() {
        val driver = FakeDriver()
        val factories = AtomicInteger()
        ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            installFake(scenario, driver, factories)
            proposeAndConfirm(scenario, "Запомни: $PRIVATE_NOTE", context.getString(R.string.voice_command_saved))
            val saved = repository.all()
            assertEquals(listOf(PRIVATE_NOTE), saved.map { it.text })
            assertEquals("A confirmed outcome cannot autoplay", 0, factories.get())
            scenario.onActivity { activity ->
                val start = activity.findViewById<Button>(R.id.speech_start_button)
                assertTrue(start.isShown && start.isEnabled)
                start.performClick()
                start.performClick()
            }
            await(driver.spoken, "The explicit tap must reach only the fake speech driver")
            assertEquals(1, factories.get())
            assertEquals(listOf(SpeechMessage.Saved), driver.requests.map { it.first })
            assertSpeechStatus(scenario, R.string.speech_speaking)
            scenario.onActivity { activity ->
                val stop = activity.findViewById<Button>(R.id.speech_stop_button)
                assertTrue(stop.isShown && stop.isEnabled)
                stop.performClick()
            }
            awaitCleanup(driver)
            assertSpeechStatus(scenario, R.string.speech_cancelled)
            scenario.onActivity { activity ->
                assertFalse(activity.findViewById<Button>(R.id.speech_stop_button).isEnabled)
                assertTrue("Only another explicit tap could repeat a generic result",
                    activity.findViewById<Button>(R.id.speech_start_button).isEnabled)
            }
            driver.listener.onDone(driver.requests.single().second)
            drainWorker()
            assertEquals(1, factories.get())
            assertEquals(1, driver.requests.size)
            assertEquals(saved, repository.all())
        }
        assertFalse(AudioRuntime.isBusy())
    }

    @Test
    fun activeSearchSpeechStopsOnBackgroundAndRecreationAndLateDoneCannotRestoreOffer() {
        seedNote()
        val before = repository.all()
        ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            for (recreate in listOf(false, true)) {
                val driver = FakeDriver()
                val factories = AtomicInteger()
                installFake(scenario, driver, factories)
                val result = proposeAndConfirm(scenario, "Моя память: фильтр",
                    context.getString(R.string.voice_command_count, 1))
                startSpeech(scenario, driver)
                assertEquals(listOf(SpeechMessage.SearchCount(1)), driver.requests.map { it.first })
                if (recreate) scenario.recreate() else {
                    scenario.moveToState(Lifecycle.State.CREATED)
                    scenario.moveToState(Lifecycle.State.RESUMED)
                }
                awaitCleanup(driver)
                driver.listener.onDone(driver.requests.single().second)
                scenario.onActivity { activity ->
                    // A recreated Activity also receives a fake factory before any possible tap.
                    activity.speechFactory = { factories.incrementAndGet(); driver }
                    activity.speechHeadsetReader = { HEADSET }
                    activity.showProposal(result.first, result.second)
                }
                drainWorker()
                assertOfferAbsent(scenario)
                assertEquals(1, factories.get())
                assertEquals(1, driver.requests.size)
                assertEquals(before, repository.all())
            }
        }
        assertFalse(AudioRuntime.isBusy())
    }

    @Test
    fun activeSearchSpeechStopsOnSourceCancellationAndSimulatedPermissionLoss() {
        seedNote()
        val before = repository.all()
        for (losePermission in listOf(false, true)) {
            val driver = FakeDriver()
            val factories = AtomicInteger()
            val denyNotifications = AtomicBoolean(false)
            ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
                installFake(scenario, driver, factories)
                scenario.onActivity { activity ->
                    activity.permissionReader = { permission ->
                        if (permission == Manifest.permission.POST_NOTIFICATIONS && denyNotifications.get()) {
                            PackageManager.PERMISSION_DENIED
                        } else context.checkSelfPermission(permission)
                    }
                }
                val result = proposeAndConfirm(scenario, "Моя память: фильтр",
                    context.getString(R.string.voice_command_count, 1))
                startSpeech(scenario, driver)
                assertEquals(listOf(SpeechMessage.SearchCount(1)), driver.requests.map { it.first })
                scenario.onActivity { activity ->
                    if (losePermission) {
                        // This changes a production dependency answer, not the OS permission itself.
                        denyNotifications.set(true)
                        activity.findViewById<Button>(R.id.speech_start_button).performClick()
                    } else result.first.cancel(result.first.token)
                }
                awaitCleanup(driver)
                assertTrue("Production poll must actually hide the speech controls", device.wait(
                    Condition<UiDevice, Boolean> {
                        var hidden = false
                        scenario.onActivity { activity ->
                            hidden = activity.findViewById<View>(R.id.speech_controls).visibility == View.GONE
                        }
                        hidden
                    }, WAIT_MS))
                if (losePermission) {
                    scrollTo(scenario, R.id.voice_status)
                    assertTrue(device.wait(Until.hasObject(By.res(context.packageName, "voice_status")
                        .text(context.getString(R.string.permissions_required))), WAIT_MS))
                }
                assertOfferAbsent(scenario)
                driver.listener.onDone(driver.requests.single().second)
                scenario.onActivity { activity ->
                    denyNotifications.set(false)
                    activity.showProposal(result.first, result.second)
                    activity.findViewById<Button>(R.id.speech_start_button).performClick()
                }
                drainWorker()
                assertOfferAbsent(scenario)
                assertEquals(1, factories.get())
                assertEquals(1, driver.requests.size)
                assertEquals(before, repository.all())
            }
            assertFalse(AudioRuntime.isBusy())
        }
    }

    private fun seedNote() {
        repository.save(MemoryNote("00000000-0000-0000-0000-000000000033", 33, PRIVATE_NOTE))
    }

    private fun installFake(scenario: ActivityScenario<VoiceInputActivity>, driver: FakeDriver, factories: AtomicInteger) {
        scenario.onActivity { activity ->
            activity.speechHeadsetReader = { HEADSET }
            activity.speechFactory = { factories.incrementAndGet(); driver }
        }
    }

    private fun proposeAndConfirm(
        scenario: ActivityScenario<VoiceInputActivity>,
        text: String,
        status: String,
    ): Pair<DictationSession, DictationProposal> {
        var result: Pair<DictationSession, DictationProposal>? = null
        scenario.onActivity { activity ->
            val owner = DictationSession(tokens.incrementAndGet()) { 0L }
            activity.bindSession(owner)
            assertTrue(owner.confirmRoute(owner.token))
            assertTrue(owner.append(owner.token, shortArrayOf(123), 1))
            assertTrue(owner.finishCapture(owner.token))
            val pcm = checkNotNull(owner.captureReleased(owner.token, true))
            try {
                val proposal = checkNotNull(owner.complete(owner.token, text))
                result = owner to proposal
                activity.showProposal(owner, proposal)
                val confirm = activity.findViewById<Button>(R.id.voice_command_confirm)
                assertTrue(confirm.isShown && confirm.isEnabled)
                confirm.performClick()
            } finally { pcm.bytes.fill(0) }
        }
        scrollTo(scenario, R.id.voice_command_status)
        assertTrue(device.wait(Until.hasObject(By.res(context.packageName, "voice_command_status").text(status)), WAIT_MS))
        return checkNotNull(result)
    }

    private fun startSpeech(scenario: ActivityScenario<VoiceInputActivity>, driver: FakeDriver) {
        scenario.onActivity { activity ->
            val start = activity.findViewById<Button>(R.id.speech_start_button)
            assertTrue(start.isShown && start.isEnabled)
            start.performClick()
        }
        await(driver.spoken, "Explicit playback must reach fake driver")
        assertSpeechStatus(scenario, R.string.speech_speaking)
    }

    private fun assertSpeechStatus(scenario: ActivityScenario<VoiceInputActivity>, resource: Int) {
        scrollTo(scenario, R.id.speech_status)
        assertTrue(device.wait(Until.hasObject(By.res(context.packageName, "speech_status")
            .text(context.getString(resource))), WAIT_MS))
    }

    private fun scrollTo(scenario: ActivityScenario<VoiceInputActivity>, id: Int) {
        scenario.onActivity { activity ->
            val view = activity.findViewById<View>(id)
            view.requestRectangleOnScreen(Rect(0, 0, view.width, view.height), true)
        }
    }

    private fun assertOfferAbsent(scenario: ActivityScenario<VoiceInputActivity>) {
        scenario.onActivity { activity ->
            assertFalse(activity.findViewById<View>(R.id.speech_controls).isShown)
            assertFalse(activity.findViewById<Button>(R.id.speech_start_button).isEnabled)
            assertFalse(activity.findViewById<Button>(R.id.speech_stop_button).isEnabled)
        }
    }

    private fun awaitCleanup(driver: FakeDriver) {
        await(driver.released, "Cancellation must run fake cleanup")
        drainWorker()
        assertEquals(listOf("stop", "shutdown", "release"), driver.cleanup.toList())
        assertFalse(AudioRuntime.isBusy())
    }

    private fun drainWorker() {
        repeat(4) {
            val barrier = CountDownLatch(1)
            AudioRuntime.handler.post { barrier.countDown() }
            await(barrier, "Audio worker must reach its FIFO barrier")
        }
    }

    private fun await(latch: CountDownLatch, message: String) {
        assertTrue(message, latch.await(10, TimeUnit.SECONDS))
    }

    private class FakeDriver : SpeechDriver {
        @Volatile lateinit var listener: SpeechDriver.Listener
        val spoken = CountDownLatch(1)
        val released = CountDownLatch(1)
        val requests = CopyOnWriteArrayList<Pair<SpeechMessage, String>>()
        val cleanup = CopyOnWriteArrayList<String>()
        override fun initialize(listener: SpeechDriver.Listener) {
            checkWorker(); this.listener = listener; listener.onInitialized(null)
        }
        override fun configureRoute(deviceId: Int): Boolean {
            checkWorker(); assertEquals(HEADSET, deviceId); return true
        }
        override fun routeMatches(): Boolean { checkWorker(); return true }
        override fun speak(message: SpeechMessage, utteranceId: String): Boolean {
            checkWorker(); requests.add(message to utteranceId); spoken.countDown(); return true
        }
        override fun stop(): Boolean { checkWorker(); cleanup.add("stop"); return true }
        override fun shutdown(): Boolean { checkWorker(); cleanup.add("shutdown"); return true }
        override fun releaseRoute(): Boolean {
            checkWorker(); cleanup.add("release"); released.countDown(); return true
        }
        private fun checkWorker() = assertEquals(AudioRuntime.handler.looper, Looper.myLooper())
    }

    companion object {
        private const val WAIT_MS = 15_000L
        private const val HEADSET = 33
        private const val PRIVATE_NOTE = "Проверить фильтр в синтетической личной заметке."
        private val tokens = AtomicLong(950_000)
    }
}
