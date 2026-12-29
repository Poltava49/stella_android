package com.samantha.assistant

import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Spinner
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import com.samantha.core.SpeechMessage
import com.samantha.core.WebSearchController as Core
import com.samantha.core.WebSearchResult
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Controlled last-route race. No Android speech engine or native decoder is constructed. */
@RunWith(AndroidJUnit4::class)
class WebSearchCachedSendTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private class Driver : SpeechDriver {
        val finalRoute = CountDownLatch(1)
        val releaseRouteCheck = CountDownLatch(1)
        val cleaned = CountDownLatch(1)
        val sends = AtomicInteger()
        private val routes = AtomicInteger()
        override fun initialize(listener: SpeechDriver.Listener) = listener.onInitialized(null)
        override fun configureRoute(deviceId: Int) = true
        override fun routeMatches(): Boolean {
            if (routes.incrementAndGet() == 2) {
                finalRoute.countDown()
                check(releaseRouteCheck.await(5, TimeUnit.SECONDS))
            }
            return true
        }
        override fun maxTextLength() = 512
        override fun speak(message: SpeechMessage, utteranceId: String) = false
        override fun speakText(chunk: String, utteranceId: String): Boolean { sends.incrementAndGet(); return true }
        override fun stop() = true
        override fun shutdown() = true
        override fun releaseRoute(): Boolean { cleaned.countDown(); return true }
    }
    private class Store : WebSearchCredentialStore {
        override fun status(): CredentialResult<CredentialStatus> = CredentialResult.Success(CredentialStatus(true, 0))
        override fun replace(value: CharArray): CredentialResult<CredentialStatus> = error("No mutation in fixture")
        override fun delete(): CredentialResult<CredentialStatus> = error("No mutation in fixture")
        override fun readForRevision(expectedRevision: Long, use: (CharArray) -> Core.Outcome): Core.Outcome = error("Unused synthetic port")
    }
    @Test fun leaseRevokedBeforeFinalCachedGuardCannotSendWhileBindingCallbackIsHeld() {
        val item = checkNotNull(WebSearchResult.validate("Источник", "https://example.com/", "Фрагмент"))
        val coordinator = webMain { WebSearchCoordinator(Store(), SearchTransport { _, _, _, _ -> Core.Outcome.Success(listOf(item), 0) }) }
        val session = webMain { coordinator.attach {} }
        webEventually { webMain { !coordinator.state().busy } }
        webMain { coordinator.edit(session, "Синтетический запрос"); coordinator.review(session); coordinator.confirm(session) }
        webEventually { webMain { !coordinator.state().busy && coordinator.state().state is Core.State.Results } }
        val callbackEntered = CountDownLatch(1)
        val releaseCallback = CountDownLatch(1)
        val callbackDone = CountDownLatch(1)
        val cached = AtomicBoolean(true)
        val driver = Driver()
        val factories = AtomicInteger()
        val first = webMain { checkNotNull(coordinator.registerSourceAuthority(session, item) {
            callbackEntered.countDown()
            check(releaseCallback.await(5, TimeUnit.SECONDS))
        }) }
        val lease = webMain { checkNotNull(coordinator.registerSourceAuthority(session, item) { cached.set(false) }) }
        val previousFactory = FullSpeechEnvironment.factory
        val previousHeadsets = FullSpeechEnvironment.headsetReader
        val previousPermission = FullSpeechEnvironment.permissionReader
        val previousUnlocked = FullSpeechEnvironment.unlockedReader
        FullSpeechEnvironment.factory = { factories.incrementAndGet(); driver }
        FullSpeechEnvironment.headsetReader = { listOf(FullSpeechHeadset(7801, "Synthetic USB", false)) }
        FullSpeechEnvironment.permissionReader = { _, _ -> android.content.pm.PackageManager.PERMISSION_GRANTED }
        FullSpeechEnvironment.unlockedReader = { true }
        var controls: FullSpeechControls? = null
        var primaryFailure: Throwable? = null
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val layout = LinearLayout(activity).apply { id = R.id.os1_root; orientation = LinearLayout.VERTICAL }
                    activity.setContentView(layout)
                    val access = { cached.get() && lease.isValid }
                    controls = FullSpeechControls(activity, layout, "web-search-result",
                        cachedSourceAccess = access, additionalAccess = access)
                    controls!!.onResume()
                    controls!!.onFocusChanged(activity.hasWindowFocus())
                    controls!!.offer(Any(), "Фрагмент источника 1. example.com. Источник. Фрагмент")
                    activity.findViewById<Spinner>(R.id.full_speech_headsets).setSelection(1)
                    assertEquals(0, factories.get())
                }
                webEventually {
                    var ready = false
                    scenario.onActivity { activity ->
                        controls!!.onFocusChanged(activity.hasWindowFocus())
                        ready = activity.hasWindowFocus() && activity.findViewById<Button>(R.id.full_speech_read).isEnabled
                    }
                    ready
                }
                scenario.onActivity { it.findViewById<Button>(R.id.full_speech_read).performClick() }
                instrumentation.waitForIdleSync()
                assertEquals(0, factories.get())
                val device = UiDevice.getInstance(instrumentation)
                val positive = By.res(instrumentation.targetContext.packageName, "full_speech_consent_confirm")
                assertTrue("Actual same-window consent must be visible", device.wait(
                    androidx.test.uiautomator.Until.hasObject(positive), 15000))
                assertEquals("Visible consent has not constructed the driver", 0, factories.get())
                device.findObject(positive).click()
                assertTrue("Second final route query reached", driver.finalRoute.await(5, TimeUnit.SECONDS))
                Handler(Looper.getMainLooper()).post {
                    try { coordinator.cancel(session) } finally { callbackDone.countDown() }
                }
                try {
                    assertTrue("Early callback holds delivery to binding", callbackEntered.await(5, TimeUnit.SECONDS))
                    assertFalse(first.isValid)
                    assertFalse(lease.isValid)
                    assertTrue("Old binding cache is still true", cached.get())
                    driver.releaseRouteCheck.countDown()
                    assertTrue("Worker settles via existing cleanup", driver.cleaned.await(5, TimeUnit.SECONDS))
                    assertEquals("Revoked lease must deny the final cached send", 0, driver.sends.get())
                } catch (failure: Throwable) {
                    primaryFailure = failure
                    throw failure
                } finally {
                    driver.releaseRouteCheck.countDown()
                    releaseCallback.countDown()
                    var completionFailure: Throwable? = null
                    fun complete(action: () -> Unit) {
                        try { action() } catch (failure: Throwable) {
                            val original = primaryFailure
                            val earlierCompletion = completionFailure
                            when {
                                original != null -> if (original !== failure) original.addSuppressed(failure)
                                earlierCompletion != null -> if (earlierCompletion !== failure) earlierCompletion.addSuppressed(failure)
                                else -> completionFailure = failure
                            }
                        }
                    }
                    complete { assertTrue(callbackDone.await(5, TimeUnit.SECONDS)) }
                    complete { scenario.onActivity { controls?.onPause() } }
                    if (primaryFailure == null) completionFailure?.let { throw it }
                }
            }
        } catch (failure: Throwable) {
            primaryFailure = failure
            throw failure
        } finally {
            var cleanupFailure: Throwable? = null
            fun attempt(action: () -> Unit) {
                try { action() } catch (failure: Throwable) {
                    val original = primaryFailure
                    val earlierCleanup = cleanupFailure
                    when {
                        original != null -> if (original !== failure) original.addSuppressed(failure)
                        earlierCleanup != null -> if (earlierCleanup !== failure) earlierCleanup.addSuppressed(failure)
                        else -> cleanupFailure = failure
                    }
                }
            }
            try {
                attempt { driver.releaseRouteCheck.countDown() }
                attempt { releaseCallback.countDown() }
                attempt { webMain { controls?.onPause() } }
                attempt { webMain { coordinator.detach(session) } }
                attempt { webEventually { !AudioRuntime.isBusy() && webMain { !coordinator.state().busy } } }
            } finally {
                FullSpeechEnvironment.factory = previousFactory
                FullSpeechEnvironment.headsetReader = previousHeadsets
                FullSpeechEnvironment.permissionReader = previousPermission
                FullSpeechEnvironment.unlockedReader = previousUnlocked
            }
            if (primaryFailure == null) cleanupFailure?.let { throw it }
        }
    }
}
