package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.samantha.core.DictationSession
import com.samantha.core.WebSearchController as Core
import com.samantha.core.WebSearchResult
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual VoiceInputActivity journey. Synthetic search/engine only; no native/model quality claim.
 * PNGs use test-side View.draw with the editor-overlay participation oracle from
 * VoiceSearchUiIndependentTest. Readable PNG review and compositor/hardware checks remain independent.
 */
@RunWith(AndroidJUnit4::class)
class WebSearchSummaryVoiceUiAuthorTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val application get() = context.applicationContext as Application
    private val device = UiDevice.getInstance(instrumentation)
    private val query = "Когда открыт зал?"
    private class Inject(private val search: WebSearchCoordinator) : Application.ActivityLifecycleCallbacks {
        override fun onActivityPreCreated(activity: Activity, state: Bundle?) {
            if (activity is VoiceInputActivity) activity.searchCoordinatorFactory = { search }
        }
        override fun onActivityCreated(activity: Activity, state: Bundle?) {}
        override fun onActivityStarted(activity: Activity) {}
        override fun onActivityResumed(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivityStopped(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
    }
    private class Engine : LocalLlmCoordinator.Engine {
        override fun create() = 92L
        override fun load(handle: Long, path: String) = true
        override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
            callback("{\"status\":\"READY\",\"claims\":[{\"text\":\"Зал открыт в среду.\",\"sources\":[1]}]}".toByteArray())
            return 0
        }
        override fun cancel(handle: Long) {}
        override fun close(handle: Long) {}
    }
    private fun descendants(view: View): List<View> = listOf(view) +
        if (view is ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
    private fun secure(activity: Activity) = assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
    private fun rectangle(view: View) {
        val rect = Rect()
        assertTrue(view.isShown && view.getGlobalVisibleRect(rect))
        assertEquals(view.width, rect.width()); assertEquals(view.height, rect.height())
    }
    // Bounded numeric observations only: no text, query, URL, event payload or private state.
    // stage 0=initial rectangle, 1=geometry entry, 2=before draw, 3=after draw, 4=scroll event.
    private var viewportRows = 0
    private fun observeViewport(stage: Int, activity: Activity, anchor: View) {
        if (viewportRows >= 16) return
        val row = viewportRows++
        val root = activity.window.decorView
        val scroll = activity.findViewById<View>(R.id.os1_scroll)
        val paper = activity.findViewById<View>(R.id.os1_root)
        val rect = Rect(); val hasRect = anchor.getGlobalVisibleRect(rect)
        val location = IntArray(2); anchor.getLocationOnScreen(location)
        val decor = IntArray(2); root.getLocationOnScreen(decor)
        val viewport = Rect(); scroll.getGlobalVisibleRect(viewport)
        val insets = root.rootWindowInsets
        val ime = insets?.getInsets(WindowInsets.Type.ime())
        val bars = insets?.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val served = activity.getSystemService(InputMethodManager::class.java).isActive(anchor)
        android.util.Log.i("Summary92Viewport", "row=$row stage=$stage " +
            "rect=${rect.left},${rect.top},${rect.right},${rect.bottom} hasRect=$hasRect " +
            "editor=${anchor.width},${anchor.height},${location[0]},${location[1]},${anchor.scrollX},${anchor.scrollY} " +
            "decor=${root.width},${root.height},${decor[0]},${decor[1]} " +
            "scroll=${scroll.width},${scroll.height},${scroll.scrollX},${scroll.scrollY} " +
            "viewport=${viewport.left},${viewport.top},${viewport.right},${viewport.bottom} " +
            "padding=${paper.paddingLeft},${paper.paddingTop},${paper.paddingRight},${paper.paddingBottom} " +
            "ime=${insets?.isVisible(WindowInsets.Type.ime())},${ime?.left},${ime?.top},${ime?.right},${ime?.bottom} " +
            "bars=${bars?.left},${bars?.top},${bars?.right},${bars?.bottom} " +
            "flags=${anchor.isAttachedToWindow},${anchor.isLaidOut},${anchor.isLayoutRequested},${root.isLayoutRequested},${scroll.isLayoutRequested},${anchor.isFocused},${activity.hasWindowFocus()},$served")
    }
    /** T78 preparation: one ordinary touch in verified inert padding; no focus/IME mutation. */
    private fun postImePaddingPoint(activity: VoiceInputActivity): Pair<Int, Int> {
        val container = activity.findViewById<android.widget.ScrollView>(R.id.os1_scroll)
        assertEquals(1, container.childCount)
        val child = container.getChildAt(0) as ViewGroup
        assertTrue(child.isAttachedToWindow && child.isLaidOut && child.width > 0 && child.height > 0)
        assertFalse(child.isClickable || child.isLongClickable)
        assertTrue(child.paddingLeft >= UiStyle.dp(activity, 8))
        val viewport = Rect()
        assertTrue(container.getGlobalVisibleRect(viewport) && !viewport.isEmpty)
        val childLocation = IntArray(2); child.getLocationOnScreen(childLocation)
        val childRect = Rect(childLocation[0], childLocation[1], childLocation[0] + child.width, childLocation[1] + child.height)
        val x = childLocation[0] + child.paddingLeft / 2
        val y = viewport.centerY()
        fun strictlyInside(rect: Rect) = x > rect.left && x < rect.right && y > rect.top && y < rect.bottom
        assertTrue(x > childLocation[0] && x < childLocation[0] + child.paddingLeft)
        assertTrue(strictlyInside(viewport) && strictlyInside(childRect))
        val decor = activity.window.decorView
        val origin = IntArray(2); decor.getLocationOnScreen(origin)
        val insets = checkNotNull(decor.rootWindowInsets)
        val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val ime = insets.getInsets(WindowInsets.Type.ime())
        val safeRect = Rect(origin[0] + bars.left, origin[1] + bars.top,
            origin[0] + decor.width - bars.right, origin[1] + decor.height - maxOf(bars.bottom, ime.bottom))
        assertTrue(strictlyInside(safeRect))
        assertFalse(container.isHorizontalScrollBarEnabled)
        assertFalse(activity.resources.configuration.isScreenRound)
        if (container.isVerticalScrollBarEnabled) {
            val position = container.verticalScrollbarPosition
            assertTrue(position == View.SCROLLBAR_POSITION_RIGHT ||
                (position == View.SCROLLBAR_POSITION_DEFAULT && container.layoutDirection == View.LAYOUT_DIRECTION_LTR))
            val dimension = activity.resources.getIdentifier("config_minScrollbarTouchTarget", "dimen", "android")
            assertTrue(dimension != 0)
            val minimumTouch = activity.resources.getDimensionPixelSize(dimension)
            assertTrue(minimumTouch > 0)
            val location = IntArray(2); container.getLocationOnScreen(location)
            assertTrue(x < location[0] + container.width - container.paddingRight -
                maxOf(minimumTouch, container.verticalScrollbarWidth))
        }
        fun outsideDescendants(parent: ViewGroup) {
            for (index in 0 until parent.childCount) {
                val descendant = parent.getChildAt(index)
                val rect = Rect()
                if (descendant.isShown && descendant.getGlobalVisibleRect(rect)) assertFalse(rect.contains(x, y))
                if (descendant is ViewGroup) outsideDescendants(descendant)
            }
        }
        outsideDescendants(child)
        return x to y
    }
    private fun capture(scenario: ActivityScenario<VoiceInputActivity>, id: Int, name: String, button: Boolean = true) {
        UiTestViewport.reveal(id)
        instrumentation.waitForIdleSync()
        scenario.onActivity { activity ->
            secure(activity)
            assertEquals(2f, activity.resources.configuration.fontScale, 0.01f)
            val anchor = activity.findViewById<View>(id)
            if (id == R.id.web_query) observeViewport(0, activity, anchor)
            rectangle(anchor)
            if (button) {
                assertTrue(anchor.width >= UiStyle.dp(activity, 48)); assertTrue(anchor.height >= UiStyle.dp(activity, 48))
            }
            val root = activity.window.decorView
            val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            val file = File(checkNotNull(context.getExternalFilesDir(null)), name)
            val editor = if (id == R.id.web_query) anchor as EditText else null
            val marker = android.graphics.drawable.ColorDrawable(Color.CYAN).apply { setBounds(2, 2, 6, 6) }
            fun geometry(): List<Int> {
                if (editor != null) observeViewport(1, activity, anchor)
                rectangle(anchor)
                val location = IntArray(2); anchor.getLocationOnScreen(location)
                val origin = IntArray(2); root.getLocationOnScreen(origin)
                if (editor != null) {
                    assertSame(editor, activity.findViewById<EditText>(R.id.web_query))
                    assertTrue(editor.isAttachedToWindow && editor.isLaidOut && editor.isFocused)
                    assertTrue(activity.hasWindowFocus() && activity.getSystemService(InputMethodManager::class.java).isActive(editor))
                    assertEquals(query, editor.text.toString())
                    assertTrue(root.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true)
                }
                val paper = activity.findViewById<View>(R.id.os1_root)
                val scroll = activity.findViewById<View>(R.id.os1_scroll)
                return listOf(location[0], location[1], origin[0], origin[1], anchor.width, anchor.height,
                    root.width, root.height, anchor.scrollX, anchor.scrollY, scroll.scrollY,
                    paper.paddingLeft, paper.paddingTop, paper.paddingRight, paper.paddingBottom,
                    root.rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom ?: -1)
            }
            fun export(target: File) {
                target.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                assertTrue(target.length() > 8)
                device.executeShellCommand("mkdir -p /sdcard/Download/samantha-ui")
                device.executeShellCommand("cp ${target.absolutePath} /sdcard/Download/samantha-ui/${target.name}")
            }
            var primary: Throwable? = null
            var drawn = false
            val observedTree = if (editor != null) root.viewTreeObserver else null
            val scrollObserver = android.view.ViewTreeObserver.OnScrollChangedListener { observeViewport(4, activity, anchor) }
            observedTree?.addOnScrollChangedListener(scrollObserver)
            try {
                val before = geometry()
                if (editor != null) {
                    assertTrue(editor.paddingLeft >= 6 && editor.paddingTop >= 6)
                    editor.overlay.add(marker)
                }
                if (editor != null) observeViewport(2, activity, anchor)
                root.draw(Canvas(bitmap)); drawn = true
                if (editor != null) observeViewport(3, activity, anchor)
                assertEquals("Actual editor/decor/viewport must not move during draw", before, geometry())
                if (editor != null) {
                    val left = before[0] - before[2] + 2
                    val top = before[1] - before[3] + 2
                    assertTrue(left >= 0 && top >= 0 && left + 4 <= bitmap.width && top + 4 <= bitmap.height)
                    for (y in top until top + 4) for (x in left until left + 4)
                        assertEquals("Actual query editor must participate in bitmap", Color.CYAN, bitmap.getPixel(x, y))
                }
                export(file)
            } catch (failure: Throwable) {
                primary = failure
                if (drawn) try { export(file) } catch (exportFailure: Throwable) { if (failure !== exportFailure) failure.addSuppressed(exportFailure) }
                throw failure
            } finally {
                var cleanupFailure: Throwable? = null
                for (cleanup in listOf<() -> Unit>({ if (observedTree?.isAlive == true) observedTree.removeOnScrollChangedListener(scrollObserver) }, { editor?.overlay?.remove(marker) }, { bitmap.recycle() }, { check(!file.exists() || file.delete()) })) {
                    try { cleanup() } catch (failure: Throwable) {
                        if (primary != null) { if (primary !== failure) primary.addSuppressed(failure) }
                        else if (cleanupFailure == null) cleanupFailure = failure
                        else if (cleanupFailure !== failure) cleanupFailure!!.addSuppressed(failure)
                    }
                }
                if (primary == null) cleanupFailure?.let { throw it }
            }
            secure(activity)
        }
    }
    private fun tap(scenario: ActivityScenario<VoiceInputActivity>, id: Int) {
        UiTestViewport.reveal(id)
        instrumentation.waitForIdleSync()
        scenario.onActivity { activity ->
            val view = activity.findViewById<Button>(id)
            rectangle(view); assertTrue(view.isEnabled); assertTrue(view.performClick())
        }
    }
    private fun proposal(host: VoiceInputActivity) {
        val session = DictationSession(92003) { 0L }
        host.bindSession(session)
        assertTrue(session.confirmRoute(session.token))
        assertTrue(session.append(session.token, shortArrayOf(10, -20), 2))
        assertTrue(session.finishCapture(session.token))
        val pcm = checkNotNull(session.captureReleased(session.token, true))
        try { host.showProposal(session, checkNotNull(session.complete(session.token, "найди в интернете $query"))) }
        finally { pcm.bytes.fill(0) }
    }
    private fun restoreSetting(table: String, key: String, value: String) {
        device.executeShellCommand(if (value == "null" || value.isEmpty()) "settings delete $table $key" else "settings put $table $key $value")
    }
    private fun overrideValue(output: String) = output.lineSequence().firstOrNull { it.startsWith("Override") }?.substringAfter(":")?.trim()

    @Test fun actualVoiceCommandImportReviewSummaryReadyAtFontTwo() {
        val oldFont = device.executeShellCommand("settings get system font_scale").trim()
        val oldKeyboard = device.executeShellCommand("settings get secure show_ime_with_hard_keyboard").trim()
        val oldSize = overrideValue(device.executeShellCommand("wm size"))
        val oldDensity = overrideValue(device.executeShellCommand("wm density"))
        val oldFactory = FullSpeechEnvironment.factory
        val oldHeadsets = FullSpeechEnvironment.headsetReader
        val oldPermission = FullSpeechEnvironment.permissionReader
        val oldUnlocked = FullSpeechEnvironment.unlockedReader
        val previousLlm = LocalLlmCoordinator.get(context)
        val directory = File(context.noBackupFilesDir, "summary-voice-author-${UUID.randomUUID()}")
        val factories = AtomicInteger(); val speechFactories = AtomicInteger(); val requests = AtomicInteger()
        var llm: LocalLlmCoordinator? = null
        var search: WebSearchCoordinator? = null
        var injection: Inject? = null
        var scenario: ActivityScenario<VoiceInputActivity>? = null
        var singletonChanged = false
        var shutdownSucceeded = false
        var primary: Throwable? = null
        try {
            // Orchestrator clears package data between tests; prepare real permissions per fixture.
            // Idempotent grants preserve permissions that were already granted on entry.
            val permissions = listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
            permissions.forEach { instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it) }
            for (permission in listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS))
                assertEquals("Runner must pregrant $permission", PackageManager.PERMISSION_GRANTED, context.checkSelfPermission(permission))
            device.executeShellCommand("wm size 320x640")
            device.executeShellCommand("wm density 160")
            device.executeShellCommand("settings put system font_scale 2.0")
            device.executeShellCommand("settings put secure show_ime_with_hard_keyboard 1")
            webEventually { kotlin.math.abs(context.resources.configuration.fontScale - 2f) < 0.01f }
            val bytes = byteArrayOf(1, 2, 3)
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            val store = LocalModelStore(directory, LocalModelStore.Spec(3, digest))
            store.install(bytes.inputStream(), 3L) { false }
            val local = LocalLlmCoordinator(application, store, { factories.incrementAndGet(); Engine() })
            llm = local
            LocalLlmCoordinator.setForTests(local); singletonChanged = true
            val item = checkNotNull(WebSearchResult.validate("Зал", "https://example.com/hall", "Зал открыт в среду."))
            val coordinator = webMain { WebSearchCoordinator(WebSearchTestStore(), SearchTransport { request, _, cancellation, gate ->
                if (cancellation.isCancelled || !gate.allowed(request)) Core.Outcome.Cancelled
                else { requests.incrementAndGet(); Core.Outcome.Success(listOf(item), 0) }
            }) }
            search = coordinator
            FullSpeechEnvironment.factory = { speechFactories.incrementAndGet(); error("No speech without separate consent") }
            FullSpeechEnvironment.headsetReader = { emptyList() }
            FullSpeechEnvironment.permissionReader = { _, name -> context.checkSelfPermission(name) }
            FullSpeechEnvironment.unlockedReader = { true }
            val inject = Inject(coordinator); injection = inject
            application.registerActivityLifecycleCallbacks(inject)
            val hostScenario = ActivityScenario.launch(VoiceInputActivity::class.java); scenario = hostScenario
            webEventually { var focused = false; hostScenario.onActivity { focused = it.hasWindowFocus() }; focused }
            assertEquals(320, device.displayWidth); assertEquals(640, device.displayHeight)
            hostScenario.onActivity { secure(it); proposal(it) }
            capture(hostScenario, R.id.voice_search_import, "summary92-voice-import-font2.png")
            tap(hostScenario, R.id.voice_search_import)
            webEventually { webMain { !coordinator.state().busy } }
            UiTestViewport.reveal(R.id.web_query)
            hostScenario.onActivity { activity ->
                val editor = activity.findViewById<EditText>(R.id.web_query)
                assertEquals(query, editor.text.toString())
                assertFalse(editor.isSaveEnabled); assertFalse(editor.isSaveFromParentEnabled)
                assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, editor.importantForAutofill)
                assertTrue(editor.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
                assertTrue(editor.requestFocus())
            }
            webEventually {
                var served = false
                hostScenario.onActivity { activity ->
                    val editor = activity.findViewById<EditText>(R.id.web_query)
                    served = activity.hasWindowFocus() && editor.isFocused && activity.getSystemService(InputMethodManager::class.java).isActive(editor)
                }
                served
            }
            hostScenario.onActivity { activity ->
                val editor = activity.findViewById<EditText>(R.id.web_query)
                assertTrue(activity.getSystemService(InputMethodManager::class.java).showSoftInput(editor, InputMethodManager.SHOW_IMPLICIT))
            }
            var paddingPoint: Pair<Int, Int>? = null
            webEventually {
                var visible = false
                hostScenario.onActivity {
                    visible = it.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
                    if (visible) paddingPoint = postImePaddingPoint(it)
                }
                visible
            }
            val touch = checkNotNull(paddingPoint)
            assertTrue("The single ordinary padding touch must be injected", device.click(touch.first, touch.second))
            capture(hostScenario, R.id.web_query, "summary92-voice-editor-ime-font2.png", button = false)
            assertTrue(device.pressBack())
            webEventually { var hidden = false; hostScenario.onActivity { hidden = it.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == false }; hidden }
            tap(hostScenario, R.id.web_review)
            hostScenario.onActivity { assertEquals(query, it.findViewById<TextView>(R.id.web_review_query).text.toString()) }
            assertEquals(0, requests.get()); assertEquals(0, factories.get())
            capture(hostScenario, R.id.web_confirm, "summary92-voice-search-review-font2.png")
            tap(hostScenario, R.id.web_confirm)
            webEventually { webMain { !coordinator.state().busy && coordinator.state().state is Core.State.Results } }
            assertEquals(1, requests.get())
            tap(hostScenario, R.id.web_summary_open)
            lateinit var oldReviewQuery: TextView
            hostScenario.onActivity {
                oldReviewQuery = it.findViewById(R.id.web_summary_query)
                assertEquals(query, oldReviewQuery.text.toString())
            }
            assertEquals(0, factories.get())
            capture(hostScenario, R.id.web_summary_query, "summary92-voice-summary-query-font2.png", button = false)
            capture(hostScenario, R.id.web_summary_generate, "summary92-voice-summary-review-font2.png")
            tap(hostScenario, R.id.web_summary_generate)
            webEventually { var ready = false; hostScenario.onActivity { ready = it.findViewById<TextView>(R.id.web_summary_claim)?.text?.toString() == "Зал открыт в среду." }; ready }
            assertEquals(1, factories.get()); assertEquals(0, speechFactories.get())
            capture(hostScenario, R.id.web_summary_status, "summary92-voice-summary-heading-font2.png", button = false)
            capture(hostScenario, R.id.web_summary_claim, "summary92-voice-summary-ready-font2.png", button = false)
            capture(hostScenario, R.id.web_summary_clear, "summary92-voice-summary-sources-font2.png")
            lateinit var oldClaim: TextView
            lateinit var oldStatus: TextView
            lateinit var oldClose: Button
            hostScenario.onActivity { activity ->
                secure(activity)
                assertNull(activity.intent.extras)
                val saved = Bundle()
                instrumentation.callActivityOnSaveInstanceState(activity, saved)
                assertTrue(saved.isEmpty)
                val summary = activity.findViewById<ViewGroup>(R.id.web_summary_body)
                for (id in listOf(R.id.web_summary_body, R.id.web_summary_content, R.id.web_summary_status, R.id.web_summary_claim, R.id.web_summary_clear))
                    assertFalse("Summary view must not save private state", activity.findViewById<View>(id).isSaveEnabled)
                val texts = descendants(summary).filterIsInstance<TextView>().map { it.text.toString() }
                assertTrue(texts.contains("Сводка может содержать ошибки. Проверьте источники."))
                assertTrue(texts.contains("Источники: 1")); assertFalse(texts.any { it.contains("\"status\"") })
                oldClaim = activity.findViewById(R.id.web_summary_claim)
                oldStatus = activity.findViewById(R.id.web_summary_status)
                oldClose = activity.findViewById(R.id.web_summary_clear)
                assertEquals("Сводка по найденным фрагментам", oldStatus.text.toString())
                assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, oldStatus.accessibilityLiveRegion)
                assertEquals(0, oldClaim.autoLinkMask); assertTrue(oldClaim.urls.isEmpty())
                assertFalse(oldClaim.isClickable); assertFalse(oldClaim.hasOnClickListeners())
                val content = activity.findViewById<ViewGroup>(R.id.web_summary_content)
                assertEquals(5, content.childCount)
                val notice = content.getChildAt(0) as TextView
                assertEquals("Сводка может содержать ошибки. Проверьте источники.", notice.text.toString())
                assertSame(oldClaim, content.getChildAt(1))
                assertEquals("Источники: 1", (content.getChildAt(2) as TextView).text.toString())
                val source = content.getChildAt(3) as Button
                assertEquals("Открыть источник", source.text.toString())
                assertEquals("Источник 1", source.contentDescription.toString())
                assertSame(oldClose, content.getChildAt(4))
                for (button in listOf(source, oldClose)) {
                    assertTrue(button.isEnabled && button.hasOnClickListeners())
                    val node = button.createAccessibilityNodeInfo()
                    try {
                        assertEquals(button.text.toString(), node.text.toString())
                        assertEquals(button.contentDescription?.toString(), node.contentDescription?.toString())
                        assertTrue(node.isEnabled && node.isClickable)
                        assertTrue(node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK })
                    } finally { node.recycle() }
                }
            }
            hostScenario.recreate()
            webEventually { var focused = false; hostScenario.onActivity { focused = it.hasWindowFocus() }; focused }
            fun assertNoRestoration() {
                hostScenario.onActivity { activity ->
                    secure(activity)
                    assertEquals("", oldReviewQuery.text.toString())
                    assertEquals("", oldClaim.text.toString())
                    assertEquals("", oldStatus.text.toString())
                    assertEquals("", oldClose.text.toString())
                    assertFalse(oldClose.hasOnClickListeners())
                    assertFalse(oldClose.performClick())
                    assertNull(activity.findViewById<View>(R.id.web_summary_query))
                    assertNull(activity.findViewById<View>(R.id.web_summary_claim))
                    assertEquals(View.GONE, activity.findViewById<View>(R.id.web_summary_body).visibility)
                    assertEquals("", activity.findViewById<EditText>(R.id.web_query).text.toString())
                    assertNull(activity.intent.extras)
                    val saved = Bundle()
                    instrumentation.callActivityOnSaveInstanceState(activity, saved)
                    assertTrue(saved.isEmpty)
                    // Existing Detach ends in Cancelled. The new host has an empty editor;
                    // only a new explicit import may attach/open a Draft, never recreation.
                    assertSame(Core.State.Cancelled, coordinator.state().state)
                    assertFalse(coordinator.state().busy)
                }
                assertEquals(1, requests.get()); assertEquals(1, factories.get()); assertEquals(0, speechFactories.get())
            }
            assertNoRestoration()
            hostScenario.moveToState(Lifecycle.State.CREATED)
            hostScenario.moveToState(Lifecycle.State.RESUMED)
            webEventually { var focused = false; hostScenario.onActivity { focused = it.hasWindowFocus() }; focused }
            assertNoRestoration()
        } catch (failure: Throwable) { primary = failure; throw failure }
        finally {
            var cleanupFailure: Throwable? = null
            fun cleanup(action: () -> Unit) { try { action() } catch (failure: Throwable) {
                val original = primary
                if (original != null) { if (original !== failure) original.addSuppressed(failure) }
                else if (cleanupFailure == null) cleanupFailure = failure
                else if (cleanupFailure !== failure) cleanupFailure!!.addSuppressed(failure)
            } }
            cleanup { scenario?.close() }
            cleanup { injection?.let(application::unregisterActivityLifecycleCallbacks) }
            cleanup { llm?.shutdownForTests(); shutdownSucceeded = true }
            cleanup { check(shutdownSucceeded) { "Singleton retained because worker shutdown was not confirmed" }; if (singletonChanged) LocalLlmCoordinator.setForTests(previousLlm) }
            cleanup { search?.let { value -> webEventually { webMain { !value.state().busy } } } }
            cleanup { check(shutdownSucceeded) { "Model directory retained because worker shutdown was not confirmed" }; check(!directory.exists() || directory.deleteRecursively()) }
            // Never revoke this instrumented UID here: revocation may terminate cleanup/result delivery.
            // Orchestrator owns post-test permission reset. Direct owned-emulator runs leave grants,
            // as existing voice fixtures do; this fixture is not authorized for a user's phone.
            FullSpeechEnvironment.factory = oldFactory; FullSpeechEnvironment.headsetReader = oldHeadsets
            FullSpeechEnvironment.permissionReader = oldPermission; FullSpeechEnvironment.unlockedReader = oldUnlocked
            cleanup { restoreSetting("system", "font_scale", oldFont) }
            cleanup { restoreSetting("secure", "show_ime_with_hard_keyboard", oldKeyboard) }
            cleanup { device.executeShellCommand("wm size ${oldSize ?: "reset"}") }
            cleanup { device.executeShellCommand("wm density ${oldDensity ?: "reset"}") }
            if (primary == null) cleanupFailure?.let { throw it }
        }
    }
}
