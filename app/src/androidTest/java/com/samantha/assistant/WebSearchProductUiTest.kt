package com.samantha.assistant

import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.samantha.core.WebSearchController as Core
import com.samantha.core.WebSearchResult
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WebSearchProductUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private fun fixture(store: WebSearchTestStore = WebSearchTestStore(), calls: AtomicInteger = AtomicInteger(),
        outcome: Core.Outcome = Core.Outcome.Empty): WebSearchCoordinator = webMain {
        WebSearchCoordinator(store, SearchTransport { request, _, cancellation, gate ->
            if (cancellation.isCancelled || !gate.allowed(request)) Core.Outcome.Cancelled
            else { calls.incrementAndGet(); outcome }
        })
    }
    private fun ready(c: WebSearchCoordinator) = webEventually { webMain { !c.state().busy } }
    private fun review(scenario: ActivityScenario<WebSearchActivity>) {
        scenario.onActivity {
            it.findViewById<EditText>(R.id.web_query).setText("  Синтетический  поиск  ")
            it.findViewById<Button>(R.id.web_review).performClick()
        }
        scenario.onActivity {
            assertEquals("Синтетический  поиск", it.findViewById<TextView>(R.id.web_review_query).text.toString())
            assertTrue(it.findViewById<Button>(R.id.web_confirm).isShown)
            assertTrue(it.findViewById<TextView>(R.id.web_status).text.contains("Brave"))
        }
    }
    private fun assertSecure(activity: android.app.Activity) {
        assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
    }
    private fun capture(activity: android.app.Activity, name: String) {
        assertSecure(activity)
        val root = activity.findViewById<View>(R.id.os1_root)
        assertTrue(root.width > 0 && root.height > 0)
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val file = File(checkNotNull(context.getExternalFilesDir(null)), name)
        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
        assertTrue(file.length() > 8)
        device.executeShellCommand("mkdir -p /sdcard/Download/samantha-ui")
        device.executeShellCommand("cp ${file.absolutePath} /sdcard/Download/samantha-ui/$name")
        assertSecure(activity)
        // Test-side View.draw, not a compositor capture; FLAG_SECURE was never removed.
    }
    @Suppress("DEPRECATION")
    @Test fun homeAndSettingsExposeManualSearchWithoutRuntimePermissions() {
        fun open(button: String, destination: String) {
            val target = androidx.test.uiautomator.UiSelector().resourceId(context.packageName + ":id/" + button)
            val scroll = androidx.test.uiautomator.UiScrollable(androidx.test.uiautomator.UiSelector()
                .resourceId(context.packageName + ":id/os1_scroll"))
            assertTrue(scroll.scrollIntoView(target))
            assertTrue(androidx.test.uiautomator.UiObject(target).click())
            assertTrue(device.wait(androidx.test.uiautomator.Until.hasObject(
                androidx.test.uiautomator.By.res(context.packageName, destination)), 5000))
        }
        ActivityScenario.launch(HomeActivity::class.java).use {
            open("web_home_search", "web_query")
            assertTrue(device.pressBack())
            assertTrue(device.wait(androidx.test.uiautomator.Until.hasObject(
                androidx.test.uiautomator.By.res(context.packageName, "shell_say_button")), 5000))
        }
        ActivityScenario.launch(SettingsActivity::class.java).use {
            open("web_settings_search", "web_key")
            assertTrue(device.pressBack())
        }
        for (permission in listOf(android.Manifest.permission.RECORD_AUDIO,
            android.Manifest.permission.BLUETOOTH_CONNECT, android.Manifest.permission.POST_NOTIFICATIONS)) {
            assertEquals(android.content.pm.PackageManager.PERMISSION_DENIED, context.checkSelfPermission(permission))
        }
    }
    @Test fun manualReviewNeedsConfirmationDoubleTapStartsOnceAndRendersPlainResults() {
        val calls = AtomicInteger()
        val item = checkNotNull(WebSearchResult.validate("<b>Источник</b>", "https://example.com/a", "Синтетическое описание"))
        val c = fixture(calls = calls, outcome = Core.Outcome.Success(listOf(item), 0))
        ActivityScenario.launch(WebSearchActivity::class.java).use { scenario ->
            scenario.onActivity { it.bindForTest(c) }; ready(c)
            review(scenario); assertEquals(0, calls.get())
            instrumentation.waitForIdleSync()
            scenario.onActivity { capture(it, "web-search-review.png") }
            scenario.onActivity { activity ->
                val confirm = activity.findViewById<Button>(R.id.web_confirm)
                confirm.performClick(); confirm.performClick()
            }
            webEventually { webMain { c.state().state is Core.State.Results } }
            assertEquals(1, calls.get())
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertSecure(activity)
                assertEquals("", activity.findViewById<EditText>(R.id.web_query).text.toString())
                val results = activity.findViewById<ViewGroup>(R.id.web_results)
                assertTrue((0 until results.childCount).map { results.getChildAt(it) }.filterIsInstance<TextView>().any { it.text.toString() == item.title })
                capture(activity, "web-search-results.png")
            }
        }
    }
    @Test fun noConfiguredKeyShowsSetupWithoutNetworkAndRecreateDropsReviewAndText() {
        val calls = AtomicInteger(); val c = fixture(WebSearchTestStore(false), calls)
        ActivityScenario.launch(WebSearchActivity::class.java).use { scenario ->
            scenario.onActivity { it.bindForTest(c) }; ready(c)
            scenario.onActivity {
                it.findViewById<EditText>(R.id.web_query).setText("синтетический")
                it.findViewById<Button>(R.id.web_review).performClick()
                assertEquals(it.getString(R.string.web_error_setup_required), it.findViewById<TextView>(R.id.web_status).text.toString())
            }
            assertEquals(0, calls.get())
            scenario.recreate()
            scenario.onActivity {
                assertSecure(it)
                assertEquals("", it.findViewById<EditText>(R.id.web_query).text.toString())
                assertNull(it.findViewById<Button>(R.id.web_confirm))
                val field = it.findViewById<EditText>(R.id.web_query)
                assertFalse(field.isSaveEnabled); assertFalse(field.isSaveFromParentEnabled)
                assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, field.importantForAutofill)
                assertTrue(field.imeOptions and android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
            }
        }
    }
    @Test fun settingsMaskedEmptyKeyExplicitSaveAndSeparateDeleteConfirmation() {
        val store = WebSearchTestStore(false); val c = fixture(store)
        ActivityScenario.launch(WebSearchSettingsActivity::class.java).use { scenario ->
            scenario.onActivity { it.bindForTest(c) }; ready(c)
            scenario.onActivity {
                assertSecure(it)
                val field = it.findViewById<EditText>(R.id.web_key)
                assertEquals("", field.text.toString())
                assertNotNull(field.transformationMethod)
                assertFalse(field.isSaveEnabled)
                field.setText("SyntheticKeyOnly")
                assertEquals(0, store.writes.get())
                it.findViewById<Button>(R.id.web_save_key).performClick()
                assertEquals("", field.text.toString())
            }
            ready(c); assertEquals(1, store.writes.get())
            instrumentation.waitForIdleSync()
            scenario.onActivity {
                capture(it, "web-search-settings.png")
                it.findViewById<Button>(R.id.web_delete_key).performClick()
                assertEquals(1, store.writes.get())
                it.findViewById<Button>(R.id.web_confirm_delete).performClick()
            }
            ready(c); assertEquals(2, store.writes.get()); assertFalse(store.configured)
            scenario.recreate()
            scenario.onActivity { assertEquals("", it.findViewById<EditText>(R.id.web_key).text.toString()) }
        }
    }
    @Test fun backgroundDetachCancelsBlockedRequestAndLateCompletionDoesNotRestoreResults() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val c = webMain { WebSearchCoordinator(WebSearchTestStore(), SearchTransport { _, _, _, _ ->
            entered.countDown(); release.await(5, TimeUnit.SECONDS); Core.Outcome.Empty
        }) }
        try {
            ActivityScenario.launch(WebSearchActivity::class.java).use { scenario ->
                scenario.onActivity { it.bindForTest(c) }; ready(c); review(scenario)
                scenario.onActivity { it.findViewById<Button>(R.id.web_confirm).performClick() }
                assertTrue(entered.await(5, TimeUnit.SECONDS))
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
                assertTrue(webMain { c.state().state is Core.State.Stopping })
                release.countDown(); ready(c)
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
                scenario.onActivity {
                    assertEquals("", it.findViewById<EditText>(R.id.web_query).text.toString())
                    assertNull(it.findViewById<Button>(R.id.web_confirm))
                }
                assertTrue(webMain { c.state().state is Core.State.Draft })
            }
        } finally { release.countDown() }
    }
    @Test fun sourceOpensOnlyOnSeparateTapWithBrowsabilityAndNoPrivateExtras() {
        val item = checkNotNull(WebSearchResult.validate("Источник", "https://example.com/a", null))
        val requests = AtomicInteger()
        val c = fixture(calls = requests, outcome = Core.Outcome.Success(listOf(item), 0))
        val captured = AtomicReference<Intent>()
        val source = AtomicReference<Button>()
        val browserCalls = AtomicInteger()
        val unavailable = java.util.concurrent.atomic.AtomicBoolean(true)
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_VIEW) return null
                browserCalls.incrementAndGet()
                if (unavailable.get()) throw android.content.ActivityNotFoundException("Synthetic browser unavailable")
                captured.set(Intent(intent)); return Instrumentation.ActivityResult(android.app.Activity.RESULT_CANCELED, null)
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            ActivityScenario.launch(WebSearchActivity::class.java).use { scenario ->
                scenario.onActivity { it.bindForTest(c) }; ready(c); review(scenario)
                scenario.onActivity { it.findViewById<Button>(R.id.web_confirm).performClick() }
                webEventually { webMain { c.state().state is Core.State.Results } }
                assertNull(captured.get())
                val resultsBeforeFailure = webMain { c.state().state }
                assertTrue(resultsBeforeFailure is Core.State.Results)
                // API33 delivers a synthetic ActivityResult through pause/resume, revoking results.
                // Exercise unavailable first; keep the successful intercepted launch last.
                scenario.onActivity {
                    val box = it.findViewById<ViewGroup>(R.id.web_results)
                    val button = (0 until box.childCount).map { index -> box.getChildAt(index) }
                        .filterIsInstance<Button>().first { button -> button.text.toString() == it.getString(R.string.web_open_source) }
                    source.set(button)
                    button.performClick()
                    assertEquals(it.getString(R.string.web_error_browser_unavailable),
                        it.findViewById<TextView>(R.id.web_status).text.toString())
                }
                assertNull(captured.get())
                assertEquals(1, browserCalls.get())
                assertEquals("Browser failure must not retry search", 1, requests.get())
                assertSame("Browser failure must preserve core results", resultsBeforeFailure, webMain { c.state().state })
                unavailable.set(false)
                scenario.onActivity { checkNotNull(source.get()).performClick() }
                val intent = checkNotNull(captured.get())
                assertEquals(item.url, intent.dataString)
                assertTrue(intent.hasCategory(Intent.CATEGORY_BROWSABLE))
                assertTrue(intent.extras == null || intent.extras!!.isEmpty)
                assertEquals(0, intent.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
                assertEquals(2, browserCalls.get())
                assertEquals("Source taps must not retry search", 1, requests.get())
                // The successful synthetic ActivityResult must exercise the real pause/resume revoke.
                webEventually { webMain { c.state().state is Core.State.Draft } }
                scenario.onActivity {
                    assertEquals("", it.findViewById<EditText>(R.id.web_query).text.toString())
                    assertEquals(0, it.findViewById<ViewGroup>(R.id.web_results).childCount)
                }
            }
        } finally { instrumentation.removeMonitor(monitor) }
    }
    @Test fun fontTwoImeAndBackKeepReviewControlsTouchableWithoutRemovingSecureFlag() {
        val oldFont = device.executeShellCommand("settings get system font_scale").trim()
        val oldKeyboard = device.executeShellCommand("settings get secure show_ime_with_hard_keyboard").trim()
        try {
            device.executeShellCommand("settings put system font_scale 2.0")
            device.executeShellCommand("settings put secure show_ime_with_hard_keyboard 1")
            webEventually { kotlin.math.abs(context.resources.configuration.fontScale - 2f) < 0.01f }
            val c = fixture()
            ActivityScenario.launch(WebSearchActivity::class.java).use { scenario ->
                scenario.onActivity { it.bindForTest(c) }; ready(c)
                scenario.onActivity { assertTrue(it.findViewById<EditText>(R.id.web_query).requestFocus()) }
                // A resumed Activity alone does not mean InputMethodManager serves its editor yet.
                webEventually {
                    var served = false
                    if (scenario.state == androidx.lifecycle.Lifecycle.State.RESUMED) scenario.onActivity {
                        val field = it.findViewById<EditText>(R.id.web_query)
                        served = it.hasWindowFocus() && field.isAttachedToWindow && field.isShown &&
                            field.isFocused && it.getSystemService(InputMethodManager::class.java).isActive(field)
                    }
                    served
                }
                scenario.onActivity {
                    val field = it.findViewById<EditText>(R.id.web_query)
                    val input = it.getSystemService(InputMethodManager::class.java)
                    assertTrue("IME editor must remain served at the single show request",
                        it.hasWindowFocus() && field.isAttachedToWindow && field.isShown &&
                            field.isFocused && input.isActive(field))
                    input.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
                }
                webEventually {
                    var visible = false
                    scenario.onActivity { visible = it.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true }
                    visible
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity {
                    assertEquals(2f, it.resources.configuration.fontScale, 0.01f)
                    capture(it, "web-search-large-font-ime.png")
                }
                device.pressBack(); instrumentation.waitForIdleSync()
                review(scenario)
                for (id in listOf(R.id.web_confirm, R.id.web_cancel)) {
                    scenario.onActivity {
                        val view = it.findViewById<View>(id)
                        view.requestRectangleOnScreen(Rect(0, 0, view.width, view.height), true)
                    }
                    instrumentation.waitForIdleSync()
                    scenario.onActivity {
                        val view = it.findViewById<Button>(id); val rect = Rect()
                        assertTrue(view.getGlobalVisibleRect(rect))
                        assertTrue(rect.width() >= view.width - 1); assertTrue(rect.height() >= view.height - 1)
                        assertTrue(view.width >= UiStyle.dp(it, 48)); assertTrue(view.height >= UiStyle.dp(it, 48))
                        assertTrue(view.layout.height <= view.height - view.compoundPaddingTop - view.compoundPaddingBottom)
                    }
                }
                scenario.onActivity { it.onBackPressed() }
                assertTrue(webMain { c.state().state is Core.State.Draft })
            }
        } finally {
            restore("system", "font_scale", oldFont)
            restore("secure", "show_ime_with_hard_keyboard", oldKeyboard)
        }
    }
    private fun restore(table: String, key: String, value: String) {
        if (value == "null") device.executeShellCommand("settings delete $table $key")
        else if (value.matches(Regex("[0-9.]+"))) device.executeShellCommand("settings put $table $key $value")
        else fail("Unexpected numeric test setting")
    }
    @Test fun literalOutcomesExposeLocalActionAndRequireFreshReviewBeforeSecondRequest() {
        val outcomes = listOf(Core.Outcome.Empty, Core.Outcome.NoSafe, Core.Outcome.Cancelled) + listOf(
            Core.Code.CredentialStorageError, Core.Code.AuthenticationFailed, Core.Code.RateLimited,
            Core.Code.ProviderUnavailable, Core.Code.RequestRejected, Core.Code.RedirectRejected,
            Core.Code.NetworkError, Core.Code.TlsError, Core.Code.Timeout, Core.Code.ResponseLimit,
            Core.Code.InvalidResponse).map { Core.Outcome.Failure(it) }
        for (outcome in outcomes) {
            val calls = AtomicInteger(); val c = fixture(calls = calls, outcome = outcome)
            ActivityScenario.launch(WebSearchActivity::class.java).use { scenario ->
                scenario.onActivity { it.bindForTest(c) }; ready(c); review(scenario)
                scenario.onActivity { it.findViewById<Button>(R.id.web_confirm).performClick() }; ready(c)
                scenario.onActivity { activity ->
                    val expected = when (outcome) {
                        Core.Outcome.Empty -> R.string.web_empty
                        Core.Outcome.NoSafe -> R.string.web_no_safe
                        Core.Outcome.Cancelled -> R.string.web_cancelled
                        is Core.Outcome.Failure -> webErrorResource(outcome.code)
                        else -> error("Unexpected fixture outcome")
                    }
                    assertEquals(activity.getString(expected), activity.findViewById<TextView>(R.id.web_status).text.toString())
                    assertTrue(activity.findViewById<Button>(R.id.web_new_query).isEnabled)
                    assertEquals(1, calls.get())
                    activity.findViewById<Button>(R.id.web_new_query).performClick()
                }
                assertEquals(1, calls.get()); review(scenario); assertEquals(1, calls.get())
                scenario.onActivity { it.findViewById<Button>(R.id.web_confirm).performClick() }; ready(c)
                assertEquals(2, calls.get())
            }
        }
    }
    @Test fun invalidQueryAndMissingKeyAreLocalAndReviewEditsCancelRecreateRevokeHeldButton() {
        for (configured in listOf(false, true)) {
            val calls = AtomicInteger(); val c = fixture(WebSearchTestStore(configured), calls)
            ActivityScenario.launch(WebSearchActivity::class.java).use { scenario ->
                scenario.onActivity { it.bindForTest(c) }; ready(c)
                scenario.onActivity {
                    it.findViewById<EditText>(R.id.web_query).setText(if (configured) " " else "синтетический")
                    it.findViewById<Button>(R.id.web_review).performClick()
                    assertEquals(it.getString(if (configured) R.string.web_error_invalid_query else R.string.web_error_setup_required),
                        it.findViewById<TextView>(R.id.web_status).text.toString())
                    assertTrue(it.findViewById<Button>(R.id.web_new_query).isEnabled)
                    assertTrue(it.findViewById<Button>(R.id.web_settings).isEnabled)
                    it.findViewById<Button>(R.id.web_new_query).performClick()
                }
                assertTrue(webMain { c.state().state is Core.State.Draft })
                assertEquals(0, calls.get())
            }
        }
        val calls = AtomicInteger(); val c = fixture(calls = calls)
        ActivityScenario.launch(WebSearchActivity::class.java).use { scenario ->
            scenario.onActivity { it.bindForTest(c) }; ready(c)
            for (action in listOf(R.id.web_edit, R.id.web_cancel)) {
                review(scenario)
                scenario.onActivity {
                    val old = it.findViewById<Button>(R.id.web_confirm)
                    val warning = it.findViewById<TextView>(R.id.web_status).text.toString()
                    assertTrue(warning.contains("Brave")); assertTrue(warning.contains("отправлен", true)); assertTrue(warning.contains("платной квоты", true))
                    it.findViewById<Button>(action).performClick(); old.performClick()
                }
                assertEquals(0, calls.get())
            }
            review(scenario)
            val held = AtomicReference<Button>()
            scenario.onActivity { held.set(it.findViewById(R.id.web_confirm)) }
            scenario.recreate()
            scenario.onActivity { assertNull(it.findViewById<Button>(R.id.web_confirm)); held.get().performClick() }
            assertEquals(0, calls.get())
        }
    }
    @Test fun visibleSearchingCancelAndFatalRestartAreActualBlockedUiStates() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1); val calls = AtomicInteger()
        val c = webMain { WebSearchCoordinator(WebSearchTestStore(), SearchTransport { _, _, _, _ ->
            calls.incrementAndGet(); entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); Core.Outcome.Empty
        }) }
        try {
            ActivityScenario.launch(WebSearchActivity::class.java).use { scenario ->
                scenario.onActivity { it.bindForTest(c) }; ready(c); review(scenario)
                scenario.onActivity { it.findViewById<Button>(R.id.web_confirm).performClick() }
                assertTrue(entered.await(5, TimeUnit.SECONDS))
                scenario.onActivity {
                    val cancel = it.findViewById<Button>(R.id.web_cancel)
                    assertTrue(cancel.isShown && cancel.isEnabled); cancel.performClick()
                }
                assertTrue(webMain { c.state().state is Core.State.Stopping })
                release.countDown(); ready(c); assertEquals(1, calls.get())
                scenario.onActivity {
                    assertEquals(it.getString(R.string.web_cancelled), it.findViewById<TextView>(R.id.web_status).text.toString())
                    assertTrue(it.findViewById<Button>(R.id.web_new_query).isEnabled)
                }
            }
        } finally { release.countDown() }
        val fatalCalls = AtomicInteger()
        val fatal = webMain { WebSearchCoordinator(WebSearchTestStore(), SearchTransport { _, _, _, _ ->
            fatalCalls.incrementAndGet(); throw AssertionError("Controlled fatal UI boundary")
        }) }
        ActivityScenario.launch(WebSearchActivity::class.java).use { scenario ->
            scenario.onActivity { it.bindForTest(fatal) }; ready(fatal); review(scenario)
            scenario.onActivity { it.findViewById<Button>(R.id.web_confirm).performClick() }; ready(fatal)
            scenario.onActivity {
                assertEquals(it.getString(R.string.web_restart_required), it.findViewById<TextView>(R.id.web_status).text.toString())
                assertEquals(View.GONE, it.findViewById<Button>(R.id.web_review).visibility)
                assertEquals(View.GONE, it.findViewById<EditText>(R.id.web_query).visibility)
            }
            assertEquals(1, fatalCalls.get()); assertSame(Core.State.RestartRequired, webMain { fatal.state().state })
        }
        // Busy is a coordinator admission condition, not a reachable Core.State.Error(Busy).
    }
    @Test fun resultTextIsPlainAndHeldSourceCannotOpenWhilePausedOrAfterNewOwner() {
        val item = checkNotNull(WebSearchResult.validate("<script>title()</script>", "https://example.com/plain", "<b>description</b>"))
        val c = fixture(outcome = Core.Outcome.Success(listOf(item), 0))
        val attempts = AtomicInteger()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_VIEW) return null
                attempts.incrementAndGet(); return Instrumentation.ActivityResult(android.app.Activity.RESULT_CANCELED, null)
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            ActivityScenario.launch(WebSearchActivity::class.java).use { scenario ->
                scenario.onActivity { it.bindForTest(c) }; ready(c); review(scenario)
                scenario.onActivity { it.findViewById<Button>(R.id.web_confirm).performClick() }; ready(c)
                val source = AtomicReference<Button>()
                scenario.onActivity { activity ->
                    val box = activity.findViewById<ViewGroup>(R.id.web_results)
                    val labels = (0 until box.childCount).map { box.getChildAt(it) }.filterIsInstance<TextView>().filter { it !is Button }
                    assertEquals(listOf(item.title, item.description, item.url), labels.map { it.text.toString() })
                    labels.forEach {
                        assertFalse(it.isClickable); assertEquals(0, it.autoLinkMask)
                        val text = it.text
                        if (text is android.text.Spanned) assertEquals(0, text.getSpans(0, text.length, android.text.style.URLSpan::class.java).size)
                    }
                    source.set((0 until box.childCount).map { box.getChildAt(it) }.filterIsInstance<Button>().first())
                }
                assertEquals(0, attempts.get())
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
                webMain { source.get().performClick() }; assertEquals(0, attempts.get())
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
                scenario.onActivity { source.get().performClick(); assertEquals(0, it.findViewById<ViewGroup>(R.id.web_results).childCount) }
                assertEquals(0, attempts.get()); assertTrue(webMain { c.state().state is Core.State.Draft })
            }
        } finally { instrumentation.removeMonitor(monitor) }
        // Unsafe typed items cannot be constructed by validate(); parser/core rejection is tested separately.
        assertNull(WebSearchResult.validate("unsafe", "http://example.com/", null))
    }
    private fun assertPrivateFlags(field: EditText) {
        assertFalse(field.isSaveEnabled); assertFalse(field.isSaveFromParentEnabled)
        assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, field.importantForAutofill)
        assertTrue(field.inputType and android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0)
        assertTrue(field.imeOptions and android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
        assertTrue(field.imeOptions and android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI != 0)
    }
    private fun emptySavedState(activity: android.app.Activity) {
        val state = Bundle().apply { putString("synthetic-sentinel", "removed") }
        activity.javaClass.getDeclaredMethod("onSaveInstanceState", Bundle::class.java).apply { isAccessible = true }.invoke(activity, state)
        assertTrue(state.isEmpty)
        assertTrue(activity.intent.extras == null || activity.intent.extras!!.isEmpty)
        assertSecure(activity)
    }
    @Test fun actualPrivateFieldsSavedBundlesAndUnsavedKeyAreClearedAcrossLifecycle() {
        val c = fixture()
        ActivityScenario.launch(WebSearchActivity::class.java).use { scenario ->
            scenario.onActivity { it.bindForTest(c) }; ready(c)
            scenario.onActivity {
                val field = it.findViewById<EditText>(R.id.web_query); field.setText("synthetic draft")
                assertPrivateFlags(field); emptySavedState(it)
            }
        }
        ActivityScenario.launch(WebSearchSettingsActivity::class.java).use { scenario ->
            scenario.onActivity { it.bindForTest(c) }; ready(c)
            scenario.onActivity {
                val field = it.findViewById<EditText>(R.id.web_key); field.setText("UnsavedSyntheticOnly")
                assertPrivateFlags(field); assertNotNull(field.transformationMethod); emptySavedState(it)
            }
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            scenario.onActivity { assertEquals("", it.findViewById<EditText>(R.id.web_key).text.toString()) }
            scenario.onActivity { it.findViewById<EditText>(R.id.web_key).setText("UnsavedAgain") }
            scenario.recreate()
            scenario.onActivity { assertEquals("", it.findViewById<EditText>(R.id.web_key).text.toString()) }
        }
    }

    @Suppress("DEPRECATION")
    @Test fun activeBackAndActualSettingsReturnNeverRestorePriorPrivateRoute() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1); val calls = AtomicInteger()
        val c = webMain { WebSearchCoordinator(WebSearchTestStore(), SearchTransport { _, _, _, _ ->
            calls.incrementAndGet(); entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); Core.Outcome.Empty
        }) }
        try {
            ActivityScenario.launch(WebSearchActivity::class.java).use { scenario ->
                scenario.onActivity { it.bindForTest(c) }; ready(c); review(scenario)
                scenario.onActivity { it.findViewById<Button>(R.id.web_confirm).performClick() }
                assertTrue(entered.await(5, TimeUnit.SECONDS))
                scenario.onActivity { it.onBackPressed() }
                // Back schedules finish; wait for its real onPause/detach before observing cancellation.
                webEventually { scenario.state == androidx.lifecycle.Lifecycle.State.DESTROYED }
                assertTrue(webMain { c.state().state is Core.State.Stopping })
                release.countDown(); ready(c)
                assertSame(Core.State.Cancelled, webMain { c.state().state })
            }
            ActivityScenario.launch(WebSearchActivity::class.java).use { scenario ->
                scenario.onActivity { it.bindForTest(c) }; ready(c)
                assertTrue(webMain { c.state().state is Core.State.Draft })
                review(scenario)
                scenario.onActivity { it.findViewById<Button>(R.id.web_settings).performClick() }
                assertTrue(device.wait(androidx.test.uiautomator.Until.hasObject(
                    androidx.test.uiautomator.By.res(context.packageName, "web_key")), 5000))
                assertTrue(device.pressBack())
                webEventually { webMain { c.state().state is Core.State.Draft } }
                scenario.onActivity {
                    assertEquals("", it.findViewById<EditText>(R.id.web_query).text.toString())
                    assertNull(it.findViewById<Button>(R.id.web_confirm))
                    assertEquals(0, it.findViewById<ViewGroup>(R.id.web_results).childCount)
                }
                assertEquals(1, calls.get())
            }
        } finally { release.countDown() }
    }

    @Test fun secureWindowsExcludeActuallyDrawnMarkerFromCompositorScreenshot() {
        fun <T : android.app.Activity> verify(type: Class<T>, secure: Boolean) {
            ActivityScenario.launch(type).use { scenario ->
                val marker = AtomicReference<View>()
                val hardwareDraws = AtomicInteger()
                val frameCommits = AtomicInteger()
                val frames = CountDownLatch(1)
                val stage = AtomicReference("window readiness pending")
                try {
                    webEventually {
                        // ActivityScenario.state waits for idle; read it on the instrumentation thread.
                        val resumed = scenario.state == androidx.lifecycle.Lifecycle.State.RESUMED
                        var ready = false
                        scenario.onActivity { activity ->
                            val decor = activity.window.decorView as ViewGroup
                            ready = resumed &&
                                decor.isAttachedToWindow && decor.isLaidOut && decor.width > 0 &&
                                decor.height > 0 && decor.hasWindowFocus()
                            stage.set("window: attached=${decor.isAttachedToWindow}, laidOut=${decor.isLaidOut}, " +
                                "focused=${decor.hasWindowFocus()}, size=${decor.width}x${decor.height}")
                        }
                        ready
                    }
                    scenario.onActivity { activity ->
                        if (secure) assertSecure(activity) else assertEquals(0,
                            activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)
                        val decor = activity.window.decorView as ViewGroup
                        assertTrue(decor.isHardwareAccelerated)
                        val view = object : View(activity) {
                            override fun onDraw(canvas: Canvas) {
                                canvas.drawColor(android.graphics.Color.MAGENTA)
                                // Count only rendering into the hardware window, never native View.draw below.
                                if (canvas.isHardwareAccelerated && hardwareDraws.incrementAndGet() == 1) {
                                    // Schedule a following frame only after this real marker draw.
                                    post {
                                        viewTreeObserver.registerFrameCommitCallback {
                                            frameCommits.incrementAndGet()
                                            frames.countDown()
                                        }
                                        invalidate()
                                    }
                                }
                            }
                        }
                        marker.set(view)
                        // A normal child participates in attachment/layout/display-list traversal.
                        // The former manually laid-out overlay did not prove hardware marker drawing.
                        decor.addView(view, ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                        decor.bringChildToFront(view)
                        view.invalidate()
                    }
                    val committed = frames.await(5, TimeUnit.SECONDS)
                    assertTrue("Hardware marker frame not submitted: ${stage.get()}, " +
                        "draws=${hardwareDraws.get()}, commits=${frameCommits.get()}", committed)
                    instrumentation.waitForIdleSync()
                    scenario.onActivity { activity ->
                        if (secure) assertSecure(activity) else assertEquals(0,
                            activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)
                        val decor = activity.window.decorView as ViewGroup
                        val view = marker.get()
                        stage.set("marker: attached=${view.isAttachedToWindow}, laidOut=${view.isLaidOut}, " +
                            "focused=${decor.hasWindowFocus()}, size=${view.width}x${view.height}, " +
                            "draws=${hardwareDraws.get()}, commits=${frameCommits.get()}")
                        assertSame(decor, view.parent)
                        assertTrue(stage.get(), view.isAttachedToWindow && view.isLaidOut && view.isShown &&
                            decor.hasWindowFocus() && view.width > 0 && view.height > 0)
                        assertTrue(stage.get(), hardwareDraws.get() >= 2 && frameCommits.get() == 1)
                        val native = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                        try {
                            view.draw(Canvas(native))
                            assertEquals(android.graphics.Color.MAGENTA, native.getPixel(native.width / 2, native.height / 2))
                        } finally { native.recycle() }
                    }
                    // A submitted hardware frame is a prerequisite, not proof of compositor contents.
                    // Android13 may deny an entire display capture containing a secure surface.
                    // Same-API positive controls bracket each secure case, so null alone cannot pass.
                    val screenshot = instrumentation.uiAutomation.takeScreenshot()
                    if (!secure) assertNotNull("Nonsecure compositor capture must work: ${stage.get()}", screenshot)
                    if (screenshot != null) try {
                        val pixels = IntArray(screenshot.width * screenshot.height)
                        screenshot.getPixels(pixels, 0, screenshot.width, 0, 0, screenshot.width, screenshot.height)
                        val markerPixels = pixels.count { it == android.graphics.Color.MAGENTA }
                        val observation = "${stage.get()}, capture=${screenshot.width}x${screenshot.height}, markerPixels=$markerPixels"
                        if (secure) assertEquals("Secure marker escaped to display screenshot: $observation", 0, markerPixels)
                        else assertTrue("Submitted nonsecure marker missing from compositor capture: $observation", markerPixels > 0)
                    } finally { screenshot.recycle() }
                    scenario.onActivity { if (secure) assertSecure(it) }
                } finally {
                    android.util.Log.i("WebSearchCaptureProbe", "${type.simpleName}: ${stage.get()}, " +
                        "draws=${hardwareDraws.get()}, commits=${frameCommits.get()}")
                    scenario.onActivity { activity ->
                        marker.get()?.let { (it.parent as? ViewGroup)?.removeView(it) }
                        if (secure) assertSecure(activity) else assertEquals(0,
                            activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)
                    }
                }
            }
        }
        for (type in listOf(WebSearchActivity::class.java, WebSearchSettingsActivity::class.java)) {
            verify(HomeActivity::class.java, false)
            verify(type, true)
            verify(HomeActivity::class.java, false)
        }
    }

}
