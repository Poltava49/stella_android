package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import com.samantha.core.DictationSession
import com.samantha.core.SpeechMessage
import com.samantha.core.WebSearchController as Core
import com.samantha.core.WebSearchResult
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual host, controlled search/TTS ports, and test-side View.draw; no engine/JNI calls. */
@RunWith(AndroidJUnit4::class)
class VoiceSearchJourneyTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private class Driver : SpeechDriver {
        val sends = AtomicInteger()
        val sent = CountDownLatch(1)
        @Volatile var text: String? = null
        override fun initialize(listener: SpeechDriver.Listener) = listener.onInitialized(null)
        override fun configureRoute(deviceId: Int) = true
        override fun routeMatches() = true
        override fun maxTextLength() = 512
        override fun speak(message: SpeechMessage, utteranceId: String) = false
        override fun speakText(chunk: String, utteranceId: String): Boolean { text = chunk; sends.incrementAndGet(); sent.countDown(); return true }
        override fun stop() = true
        override fun shutdown() = true
        override fun releaseRoute() = true
    }
    private class Inject(private val coordinator: WebSearchCoordinator) : Application.ActivityLifecycleCallbacks {
        override fun onActivityPreCreated(activity: Activity, state: Bundle?) {
            if (activity is VoiceInputActivity) activity.searchCoordinatorFactory = { coordinator }
        }
        override fun onActivityCreated(activity: Activity, state: Bundle?) {}
        override fun onActivityStarted(activity: Activity) {}
        override fun onActivityResumed(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivityStopped(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
    }
    private fun capture(activity: Activity, name: String) {
        assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        val root = activity.window.decorView
        assertTrue(root.width > 0 && root.height > 0)
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val temporary = File(checkNotNull(activity.getExternalFilesDir(null)), name)
        try {
            temporary.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            assertTrue(temporary.length() > 8)
            // Same test-side export as WebSearchProductUiTest; the app never writes public Download directly.
            device.executeShellCommand("mkdir -p /sdcard/Download/samantha-ui")
            device.executeShellCommand("cp ${temporary.absolutePath} /sdcard/Download/samantha-ui/$name")
            assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        } finally {
            bitmap.recycle()
            temporary.delete()
        }
    }
    private fun captureVisible(scenario: ActivityScenario<VoiceInputActivity>, name: String, anchor: Int) {
        // Layout and scrolling must finish on the instrumentation thread before drawing on main.
        UiTestViewport.reveal(anchor)
        instrumentation.waitForIdleSync()
        scenario.onActivity { activity ->
            val view = activity.findViewById<View>(anchor)
            val visible = android.graphics.Rect()
            assertTrue("Relevant control must be visible in the capture", view.getGlobalVisibleRect(visible))
            assertTrue(visible.width() > 0 && visible.height() > 0)
            val related = if (anchor == R.id.web_confirm) R.id.web_review_query else R.id.voice_search_argument
            assertTrue("Relevant query/argument must share the captured viewport",
                activity.findViewById<View>(related).getGlobalVisibleRect(android.graphics.Rect()))
            capture(activity, name)
        }
    }
    private fun captureResults(scenario: ActivityScenario<VoiceInputActivity>) {
        UiTestViewport.reveal(R.id.web_results)
        webEventually {
            var laidOut = false
            scenario.onActivity { activity ->
                val read = descendants(activity.window.decorView).filterIsInstance<Button>().single {
                    it.text.toString() == activity.getString(R.string.web_read_source)
                }
                if (read.isLaidOut && read.width > 0 && read.height > 0) {
                    read.requestRectangleOnScreen(android.graphics.Rect(0, 0, read.width, read.height), true)
                    laidOut = true
                }
            }
            laidOut
        }
        instrumentation.waitForIdleSync()
        scenario.onActivity { activity ->
            val read = descendants(activity.window.decorView).filterIsInstance<Button>().single {
                it.text.toString() == activity.getString(R.string.web_read_source)
            }
            assertTrue(read.getGlobalVisibleRect(android.graphics.Rect()))
            for (text in listOf("Источник", "https://example.com/source", "Синтетический фрагмент")) {
                assertTrue("Result text must share the read-button viewport: $text",
                    descendants(activity.window.decorView).filterIsInstance<TextView>().any {
                        it.text.contains(text) && it.getGlobalVisibleRect(android.graphics.Rect())
                    })
            }
            capture(activity, "voice-search-results.png")
        }
    }
    private fun descendants(view: View): List<View> = listOf(view) +
        if (view is ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
    private fun proposal(host: VoiceInputActivity) {
        val owner = DictationSession(78003) { 0L }
        host.bindSession(owner)
        assertTrue(owner.confirmRoute(owner.token)); assertTrue(owner.append(owner.token, shortArrayOf(10, -20), 2))
        assertTrue(owner.finishCapture(owner.token))
        val pcm = checkNotNull(owner.captureReleased(owner.token, true))
        try { host.showProposal(owner, checkNotNull(owner.complete(owner.token, "найди в интернете Синтетический запрос"))) }
        finally { pcm.bytes.fill(0) }
    }
    @Test fun actualVoiceImportReviewResultsConsentAndModernBackKeepSeparatePermissions() {
        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.POST_NOTIFICATIONS).forEach { instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it) }
        val requests = AtomicInteger()
        val item = checkNotNull(WebSearchResult.validate("Источник", "https://example.com/source", "Синтетический фрагмент"))
        val coordinator = webMain { WebSearchCoordinator(WebSearchTestStore(), SearchTransport { _, _, _, _ ->
            requests.incrementAndGet(); Core.Outcome.Success(listOf(item), 0)
        }) }
        val application = context.applicationContext as Application
        val injection = Inject(coordinator)
        val oldFactory = FullSpeechEnvironment.factory
        val oldHeadsets = FullSpeechEnvironment.headsetReader
        val oldUnlocked = FullSpeechEnvironment.unlockedReader
        val driver = Driver(); val factories = AtomicInteger()
        FullSpeechEnvironment.factory = { factories.incrementAndGet(); driver }
        FullSpeechEnvironment.headsetReader = { listOf(FullSpeechHeadset(7803, "Synthetic USB", false)) }
        FullSpeechEnvironment.unlockedReader = { true }
        application.registerActivityLifecycleCallbacks(injection)
        var primaryFailure: Throwable? = null
        try {
            ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
                webEventually { var focused = false; scenario.onActivity { focused = it.hasWindowFocus() }; focused }
                lateinit var retainedImport: Button
                scenario.onActivity { host ->
                    proposal(host)
                    retainedImport = host.findViewById(R.id.voice_search_import)
                    assertEquals("", host.findViewById<EditText>(R.id.web_query).text.toString())
                }
                captureVisible(scenario, "voice-search-import.png", R.id.voice_search_import)
                scenario.onActivity { retainedImport.performClick() }
                webEventually { webMain { !coordinator.state().busy } }
                scenario.onActivity { host -> host.findViewById<EditText>(R.id.web_query).setText("Показанный запрос"); host.findViewById<Button>(R.id.web_review).performClick() }
                assertEquals(0, requests.get())
                assertTrue(device.pressBack())
                webEventually { var draft = false; scenario.onActivity { draft = it.findViewById<EditText>(R.id.web_query)?.text?.isEmpty() == true && it.findViewById<View>(R.id.web_confirm) == null }; draft }
                scenario.onActivity { host ->
                    host.findViewById<EditText>(R.id.web_query).setText("Показанный запрос")
                    host.findViewById<Button>(R.id.web_review).performClick()
                    assertEquals("Показанный запрос", host.findViewById<TextView>(R.id.web_review_query).text.toString())
                }
                captureVisible(scenario, "voice-search-review.png", R.id.web_confirm)
                scenario.onActivity { it.findViewById<Button>(R.id.web_confirm).performClick() }
                webEventually { requests.get() == 1 && webMain { !coordinator.state().busy } }
                captureResults(scenario)
                scenario.onActivity { host ->
                    descendants(host.window.decorView).filterIsInstance<Button>().single {
                        it.text.toString() == host.getString(R.string.web_read_source)
                    }.performClick()
                    host.findViewById<Spinner>(R.id.full_speech_headsets).setSelection(1)
                }
                webEventually { var ready = false; scenario.onActivity { ready = it.findViewById<Button>(R.id.full_speech_read)?.isEnabled == true }; ready }
                scenario.onActivity { it.findViewById<Button>(R.id.full_speech_read).performClick() }
                instrumentation.waitForIdleSync()
                assertEquals(0, factories.get())
                scenario.onActivity { host ->
                    capture(host, "voice-search-consent.png")
                    // A detached background import must not mutate private UI behind the modal.
                    val original = retainedImport.rootView.findViewById<TextView>(R.id.voice_search_status)?.text?.toString()
                    retainedImport.performClick()
                    assertEquals(original, retainedImport.rootView.findViewById<TextView>(R.id.voice_search_status)?.text?.toString())
                }
                assertTrue(device.pressBack())
                instrumentation.waitForIdleSync()
                assertEquals(0, factories.get())
                scenario.onActivity { host -> assertNotNull(host.findViewById<View>(R.id.voice_route_memory)); host.findViewById<Button>(R.id.full_speech_read).performClick() }
                instrumentation.waitForIdleSync()
                device.findObject(By.res(context.packageName, "full_speech_consent_confirm")).click()
                assertTrue(driver.sent.await(5, TimeUnit.SECONDS))
                assertEquals(1, driver.sends.get())
                assertEquals("Фрагмент источника 1. example.com. Источник. Синтетический фрагмент", driver.text)
                scenario.onActivity { it.findViewById<Button>(R.id.voice_cancel_button).performClick() }
                webEventually { !AudioRuntime.isBusy() && webMain { !coordinator.state().busy } }
                assertTrue(device.pressBack())
            }
        } catch (failure: Throwable) {
            primaryFailure = failure
            throw failure
        } finally {
            try {
                application.unregisterActivityLifecycleCallbacks(injection)
                webEventually { !AudioRuntime.isBusy() && webMain { !coordinator.state().busy } }
            } catch (cleanupFailure: Throwable) {
                val primary = primaryFailure
                if (primary != null) primary.addSuppressed(cleanupFailure) else throw cleanupFailure
            } finally {
                FullSpeechEnvironment.factory = oldFactory
                FullSpeechEnvironment.headsetReader = oldHeadsets
                FullSpeechEnvironment.unlockedReader = oldUnlocked
            }
        }
    }
}
