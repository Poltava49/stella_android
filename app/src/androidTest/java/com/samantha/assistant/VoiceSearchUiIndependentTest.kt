package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.os.Parcel
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.samantha.core.DictationSession
import com.samantha.core.WebSearchController as Core
import com.samantha.core.WebSearchResult
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

internal class IndependentVoiceSearchInjection(private val c: WebSearchCoordinator) : Application.ActivityLifecycleCallbacks {
    override fun onActivityPreCreated(a: Activity, b: Bundle?) { if (a is VoiceInputActivity) a.searchCoordinatorFactory = { c } }
    override fun onActivityCreated(a: Activity, b: Bundle?) {}
    override fun onActivityStarted(a: Activity) {}
    override fun onActivityResumed(a: Activity) {}
    override fun onActivityPaused(a: Activity) {}
    override fun onActivityStopped(a: Activity) {}
    override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
    override fun onActivityDestroyed(a: Activity) {}
}

private class FocusObservation78 : Application.ActivityLifecycleCallbacks {
    enum class Event { LAUNCH_BEFORE, LAUNCH_AFTER, FOCUS_CALL_BEFORE, FOCUS_CALL_INSIDE,
        FOCUS_CALL_AFTER, PRE_CREATE, RESUME, PAUSE, DESTROY }
    private val counts = IntArray(Event.entries.size)
    private var emitted = 0
    private var dropped = 0
    private var focusTrue = 0
    private var focusFalse = 0
    private fun increment(value: Int) = if (value == Int.MAX_VALUE) value else value + 1
    @Synchronized fun callbackStart(): Long = if (emitted < 127) android.os.SystemClock.elapsedRealtime() else 0L
    @Synchronized fun record(event: Event, activity: Activity? = null, focus: Boolean? = null,
        start: Long = 0L, outcome: String = "OK", call: Int = 0): Int {
        counts[event.ordinal] = increment(counts[event.ordinal])
        if (event == Event.FOCUS_CALL_INSIDE) {
            if (focus == true) focusTrue = increment(focusTrue) else focusFalse = increment(focusFalse)
        }
        val number = if (event == Event.FOCUS_CALL_BEFORE) counts[event.ordinal] else call
        if (emitted >= 127) { dropped = increment(dropped); return number }
        // Lifecycle records never inspect a window. Metadata must not create decor.
        val snapshot = if (event == Event.FOCUS_CALL_INSIDE && activity != null) {
            val decor = activity.window.peekDecorView()
            " font=${activity.resources.configuration.fontScale}" +
                " decorPresent=${decor != null} attached=${decor?.isAttachedToWindow}" +
                " laidOut=${decor?.isLaidOut} width=${decor?.width} height=${decor?.height} focus=$focus"
        } else ""
        val end = android.os.SystemClock.elapsedRealtime()
        val timing = if (event == Event.FOCUS_CALL_INSIDE) " start=$start end=$end" else ""
        emitted++
        android.util.Log.i("SyntheticFocus78", "seq=$emitted t=$end tid=${android.os.Process.myTid()} " +
            "event=$event call=$number instance=${activity?.let { System.identityHashCode(it) } ?: 0} outcome=$outcome$timing$snapshot")
        return number
    }
    fun <T> withAfter(event: Event, call: Int = 0, action: () -> T): T {
        var primary: Throwable? = null
        try { return action() } catch (failure: Throwable) { primary = failure; throw failure }
        finally {
            try { record(event, outcome = if (primary == null) "OK" else "ERROR", call = call) }
            catch (failure: Throwable) {
                if (primary == null) throw failure
                if (failure !== primary) primary.addSuppressed(failure)
            }
        }
    }
    @Synchronized fun summary(outcome: String) {
        val counters = Event.entries.joinToString(",") { "$it=${counts[it.ordinal]}" }
        android.util.Log.i("SyntheticFocus78", "seq=${emitted + 1} t=${android.os.SystemClock.elapsedRealtime()} " +
            "tid=${android.os.Process.myTid()} event=SUMMARY instance=0 outcome=$outcome " +
            "emitted=${emitted + 1} dropped=$dropped true=$focusTrue false=$focusFalse counts=$counters")
    }
    override fun onActivityPreCreated(a: Activity, b: Bundle?) { if (a is VoiceInputActivity) record(Event.PRE_CREATE, a) }
    override fun onActivityResumed(a: Activity) { if (a is VoiceInputActivity) record(Event.RESUME, a) }
    override fun onActivityPaused(a: Activity) { if (a is VoiceInputActivity) record(Event.PAUSE, a) }
    override fun onActivityDestroyed(a: Activity) { if (a is VoiceInputActivity) record(Event.DESTROY, a) }
    override fun onActivityCreated(a: Activity, b: Bundle?) {}
    override fun onActivityStarted(a: Activity) {}
    override fun onActivityStopped(a: Activity) {}
    override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
}

@RunWith(AndroidJUnit4::class)
class VoiceSearchUiIndependentTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val query = "PRIVATE_QUERY_INDEPENDENT_78"
    private val answer = "PRIVATE_ANSWER_INDEPENDENT_78"
    private fun proposal(host: VoiceInputActivity) {
        val owner = DictationSession(78141) { 0L }
        host.bindSession(owner)
        check(owner.confirmRoute(owner.token)); check(owner.append(owner.token, shortArrayOf(1, 2), 2))
        check(owner.finishCapture(owner.token))
        val pcm = checkNotNull(owner.captureReleased(owner.token, true))
        try { host.showProposal(owner, checkNotNull(owner.complete(owner.token, "найди в интернете $query"))) }
        finally { pcm.bytes.fill(0) }
        host.findViewById<Button>(R.id.voice_search_import).performClick()
    }
    private fun secure(a: Activity) = assertTrue(a.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
    private fun ready(c: WebSearchCoordinator) = webEventually { webMain { !c.state().busy } }
    private fun <T> host(c: WebSearchCoordinator, trace: FocusObservation78? = null, action: (ActivityScenario<VoiceInputActivity>) -> T): T {
        val app = context.applicationContext as Application
        val injection = IndependentVoiceSearchInjection(c)
        val oldUnlocked = FullSpeechEnvironment.unlockedReader
        val oldHeadsets = FullSpeechEnvironment.headsetReader
        val oldFactory = FullSpeechEnvironment.factory
        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
            .forEach { instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it) }
        FullSpeechEnvironment.unlockedReader = { true }
        FullSpeechEnvironment.headsetReader = { listOf(FullSpeechHeadset(78144, "Synthetic USB", false)) }
        FullSpeechEnvironment.factory = { error("No positive TTS consent in independent UI test") }
        app.registerActivityLifecycleCallbacks(injection)
        var traceRegistered = false
        var primary: Throwable? = null
        try {
            // Preserve the original path for every caller without diagnostic opt-in.
            if (trace == null) {
                return ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
                    webEventually { var focused = false; scenario.onActivity { focused = it.hasWindowFocus() }; focused }
                    action(scenario)
                }
            }
            app.registerActivityLifecycleCallbacks(trace)
            traceRegistered = true
            trace.record(FocusObservation78.Event.LAUNCH_BEFORE)
            val scenario = try { ActivityScenario.launch(VoiceInputActivity::class.java) }
            catch (failure: Throwable) {
                try { trace.record(FocusObservation78.Event.LAUNCH_AFTER, outcome = "ERROR") }
                catch (observerFailure: Throwable) { if (observerFailure !== failure) failure.addSuppressed(observerFailure) }
                throw failure
            }
            return scenario.use {
                // Own the launched scenario before any diagnostic recording can throw.
                trace.record(FocusObservation78.Event.LAUNCH_AFTER)
                webEventually {
                    var focused = false
                    val call = trace.record(FocusObservation78.Event.FOCUS_CALL_BEFORE)
                    trace.withAfter(FocusObservation78.Event.FOCUS_CALL_AFTER, call) {
                        scenario.onActivity { a ->
                            val start = trace.callbackStart()
                            focused = a.hasWindowFocus()
                            trace.record(FocusObservation78.Event.FOCUS_CALL_INSIDE, a, focused, start, call = call)
                        }
                    }
                    focused
                }
                action(scenario)
            }
        } catch (failure: Throwable) { primary = failure; throw failure }
        finally {
            if (trace == null) {
                app.unregisterActivityLifecycleCallbacks(injection)
                FullSpeechEnvironment.unlockedReader = oldUnlocked
                FullSpeechEnvironment.headsetReader = oldHeadsets
                FullSpeechEnvironment.factory = oldFactory
            } else {
                var cleanupFailure: Throwable? = null
                for (cleanup in listOf<() -> Unit>(
                    { if (traceRegistered) app.unregisterActivityLifecycleCallbacks(trace) },
                    { app.unregisterActivityLifecycleCallbacks(injection) },
                    { FullSpeechEnvironment.unlockedReader = oldUnlocked },
                    { FullSpeechEnvironment.headsetReader = oldHeadsets },
                    { FullSpeechEnvironment.factory = oldFactory },
                )) {
                    try { cleanup() } catch (failure: Throwable) {
                        if (primary != null) primary.addSuppressed(failure)
                        else if (cleanupFailure == null) cleanupFailure = failure else cleanupFailure!!.addSuppressed(failure)
                    }
                }
                if (primary == null) cleanupFailure?.let { throw it }
            }
        }
    }
    private fun assertPrivateState(a: Activity) {
        secure(a)
        val state = Bundle()
        instrumentation.callActivityOnSaveInstanceState(a, state)
        for (bundle in listOf(state, a.intent.extras ?: Bundle())) {
            val parcel = Parcel.obtain()
            try {
                parcel.writeBundle(bundle)
                val bytes = parcel.marshall()
                for (sentinel in listOf(query, answer)) {
                    assertFalse(String(bytes, Charsets.UTF_16LE).contains(sentinel))
                    assertFalse(String(bytes, Charsets.UTF_8).contains(sentinel))
                }
            } finally { parcel.recycle() }
        }
    }
    private fun bounds(s: ActivityScenario<VoiceInputActivity>, id: Int) {
        s.onActivity { a -> val v = a.findViewById<View>(id); v.requestRectangleOnScreen(Rect(0, 0, v.width, v.height), true) }
        instrumentation.waitForIdleSync()
        s.onActivity { a ->
            val v = a.findViewById<View>(id); val rect = Rect()
            assertTrue(v.getGlobalVisibleRect(rect)); assertTrue(rect.width() >= v.width - 1); assertTrue(rect.height() >= v.height - 1)
            assertTrue(v.width >= UiStyle.dp(a, 48)); assertTrue(v.height >= UiStyle.dp(a, 48))
        }
    }
    private fun restore(key: String, value: String, table: String) {
        if (value == "null") device.executeShellCommand("settings delete $table $key")
        else { check(value.matches(Regex("[0-9.]+"))); device.executeShellCommand("settings put $table $key $value") }
    }
    @Test fun fontTwoServedImeAndReviewButtonsKeepPrivateVoiceStateOutOfSavedPayloads() {
        val oldFont = device.executeShellCommand("settings get system font_scale").trim()
        val oldIme = device.executeShellCommand("settings get secure show_ime_with_hard_keyboard").trim()
        val item = checkNotNull(WebSearchResult.validate("Источник", "https://example.com/", answer))
        val c = webMain { WebSearchCoordinator(WebSearchTestStore(), SearchTransport { _, _, _, _ -> Core.Outcome.Success(listOf(item), 0) }) }
        val focusTrace = FocusObservation78()
        var completed = false
        var primary: Throwable? = null
        try {
            device.executeShellCommand("settings put system font_scale 2.0")
            device.executeShellCommand("settings put secure show_ime_with_hard_keyboard 1")
            webEventually { kotlin.math.abs(context.resources.configuration.fontScale - 2f) < 0.01f }
            host(c, trace = focusTrace) { s ->
                s.onActivity { proposal(it) }; ready(c)
                UiTestViewport.reveal(R.id.web_query)
                s.onActivity { a ->
                    val field = a.findViewById<EditText>(R.id.web_query)
                    val visible = Rect()
                    assertTrue(field.isAttachedToWindow && field.isLaidOut && field.isShown)
                    assertTrue(field.width > 0 && field.height > 0)
                    assertTrue(field.getGlobalVisibleRect(visible))
                    assertTrue(visible.width() >= field.width - 1 && visible.height() >= field.height - 1)
                    assertTrue(field.requestFocus())
                }
                webEventually {
                    var served = false
                    s.onActivity { a -> val v = a.findViewById<EditText>(R.id.web_query); served = a.hasWindowFocus() && v.isFocused && a.getSystemService(InputMethodManager::class.java).isActive(v) }
                    served
                }
                s.onActivity { a ->
                    val field = a.findViewById<EditText>(R.id.web_query)
                    val visible = Rect()
                    assertTrue(field.isAttachedToWindow && field.isLaidOut && field.isShown)
                    assertTrue(field.width > 0 && field.height > 0 && field.getGlobalVisibleRect(visible))
                    assertTrue(visible.width() >= field.width - 1 && visible.height() >= field.height - 1)
                    assertTrue(a.hasWindowFocus() && field.isFocused && a.getSystemService(InputMethodManager::class.java).isActive(field))
                    a.getSystemService(InputMethodManager::class.java).showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
                }
                webEventually { var shown = false; s.onActivity { shown = it.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true }; shown }
                var postImeTouch: Pair<Int, Int>? = null
                s.onActivity { a ->
                    val field = a.findViewById<EditText>(R.id.web_query)
                    val visible = Rect()
                    val hasRect = field.getGlobalVisibleRect(visible)
                    val root = a.findViewById<View>(R.id.os1_root)
                    val scroll = a.findViewById<View>(R.id.os1_scroll)
                    val insets = a.window.decorView.rootWindowInsets
                    // Structural evidence only: never log query, answer, note or credential text.
                    android.util.Log.i("SyntheticViewport78", "postImeBeforeReveal attached=${field.isAttachedToWindow} " +
                        "shown=${field.isShown} laidOut=${field.isLaidOut} focused=${field.isFocused} " +
                        "windowFocus=${a.hasWindowFocus()} hasRect=$hasRect rect=${visible.toShortString()} " +
                        "field=${field.width}x${field.height} layoutRequested=${field.isLayoutRequested} " +
                        "root=${root.width}x${root.height} padding=${root.paddingLeft},${root.paddingTop},${root.paddingRight},${root.paddingBottom} " +
                        "scroll=${scroll.width}x${scroll.height} scrollY=${scroll.scrollY} " +
                        "imeVisible=${insets?.isVisible(WindowInsets.Type.ime())} imeBottom=${insets?.getInsets(WindowInsets.Type.ime())?.bottom}")
                    val container = scroll as android.widget.ScrollView
                    assertEquals(1, container.childCount)
                    val child = container.getChildAt(0) as ViewGroup
                    assertTrue(child.isAttachedToWindow && child.isLaidOut && child.width > 0 && child.height > 0)
                    assertFalse(child.isClickable || child.isLongClickable)
                    assertTrue(child.paddingLeft >= UiStyle.dp(a, 8))
                    val scrollRect = Rect()
                    assertTrue(container.getGlobalVisibleRect(scrollRect) && !scrollRect.isEmpty)
                    val childLocation = IntArray(2); child.getLocationOnScreen(childLocation)
                    val childRect = Rect(childLocation[0], childLocation[1], childLocation[0] + child.width, childLocation[1] + child.height)
                    val x = childLocation[0] + child.paddingLeft / 2
                    val y = scrollRect.centerY()
                    fun strictlyInside(rect: Rect) = x > rect.left && x < rect.right && y > rect.top && y < rect.bottom
                    assertTrue(x > childLocation[0] && x < childLocation[0] + child.paddingLeft)
                    assertTrue(strictlyInside(scrollRect) && strictlyInside(childRect))
                    val decor = a.window.decorView
                    val decorLocation = IntArray(2); decor.getLocationOnScreen(decorLocation)
                    val currentInsets = checkNotNull(insets)
                    val bars = currentInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    val ime = currentInsets.getInsets(WindowInsets.Type.ime())
                    val safeRect = Rect(decorLocation[0] + bars.left, decorLocation[1] + bars.top,
                        decorLocation[0] + decor.width - bars.right,
                        decorLocation[1] + decor.height - maxOf(bars.bottom, ime.bottom))
                    assertTrue(strictlyInside(safeRect))
                    assertFalse(container.isHorizontalScrollBarEnabled)
                    assertFalse(a.resources.configuration.isScreenRound)
                    var minimumScrollbarTouch = 0
                    if (container.isVerticalScrollBarEnabled) {
                        val position = container.verticalScrollbarPosition
                        assertTrue(position == View.SCROLLBAR_POSITION_RIGHT ||
                            (position == View.SCROLLBAR_POSITION_DEFAULT && container.layoutDirection == View.LAYOUT_DIRECTION_LTR))
                        // Read the actual platform dimension through public Resources, never a hidden Java API.
                        val dimension = a.resources.getIdentifier("config_minScrollbarTouchTarget", "dimen", "android")
                        assertTrue(dimension != 0)
                        minimumScrollbarTouch = a.resources.getDimensionPixelSize(dimension)
                        assertTrue(minimumScrollbarTouch > 0)
                        val location = IntArray(2); container.getLocationOnScreen(location)
                        assertTrue(x < location[0] + container.width - container.paddingRight -
                            maxOf(minimumScrollbarTouch, container.verticalScrollbarWidth))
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
                    android.util.Log.i("SyntheticViewport78", "postImeTouch x=$x y=$y paddingLeft=${child.paddingLeft} " +
                        "scroll=${scrollRect.toShortString()} child=${childRect.toShortString()} safe=${safeRect.toShortString()} scrollbarMin=$minimumScrollbarTouch")
                    postImeTouch = x to y
                }
                val touch = checkNotNull(postImeTouch)
                assertTrue("The single ordinary padding touch must be injected", device.click(touch.first, touch.second))
                // IME padding changes the scroll viewport after the earlier pre-focus reveal.
                UiTestViewport.reveal(R.id.web_query)
                instrumentation.waitForIdleSync()
                webEventually {
                    var ready = false
                    s.onActivity { a ->
                        val field = a.findViewById<EditText>(R.id.web_query)
                        val visible = Rect()
                        ready = field.isAttachedToWindow && field.isLaidOut && field.isShown &&
                            field.width > 0 && field.height > 0 && field.getGlobalVisibleRect(visible) &&
                            visible.width() >= field.width - 1 && visible.height() >= field.height - 1 &&
                            a.hasWindowFocus() && field.isFocused &&
                            a.getSystemService(InputMethodManager::class.java).isActive(field) &&
                            a.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true &&
                            kotlin.math.abs(a.resources.configuration.fontScale - 2f) < 0.01f && field.text.toString() == query
                    }
                    ready
                }
                s.onActivity { a ->
                    assertEquals(2f, a.resources.configuration.fontScale, 0.01f); assertPrivateState(a)
                    val field = a.findViewById<EditText>(R.id.web_query)
                    val visible = Rect()
                    assertTrue("Actual imported query must be visible in the font2/IME capture", field.isShown && field.getGlobalVisibleRect(visible))
                    assertTrue(visible.width() > 0 && visible.height() > 0)
                    assertEquals(query, field.text.toString())
                    assertTrue(a.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true)
                    val root = a.window.decorView
                    fun checkedDrawGeometry(stage: String): List<Int> {
                        val rect = Rect()
                        val hasRect = field.getGlobalVisibleRect(rect)
                        val insets = root.rootWindowInsets
                        val editorLocation = IntArray(2); field.getLocationOnScreen(editorLocation)
                        val decorLocation = IntArray(2); root.getLocationOnScreen(decorLocation)
                        val paper = a.findViewById<View>(R.id.os1_root)
                        val scroll = a.findViewById<View>(R.id.os1_scroll)
                        val geometry = listOf(rect.left, rect.top, rect.right, rect.bottom, field.width, field.height,
                            editorLocation[0], editorLocation[1], decorLocation[0], decorLocation[1],
                            root.width, root.height, paper.paddingLeft, paper.paddingTop, paper.paddingRight,
                            paper.paddingBottom, scroll.width, scroll.height, scroll.scrollY,
                            field.scrollX, field.scrollY, insets?.getInsets(WindowInsets.Type.ime())?.bottom ?: -1)
                        android.util.Log.i("SyntheticViewport78", "$stage hasRect=$hasRect geometry=$geometry " +
                            "attached=${field.isAttachedToWindow} shown=${field.isShown} laidOut=${field.isLaidOut} " +
                            "focused=${field.isFocused} windowFocus=${a.hasWindowFocus()} imeVisible=${insets?.isVisible(WindowInsets.Type.ime())}")
                        assertSame("Capture must keep the actual editor instance", field, a.findViewById<EditText>(R.id.web_query))
                        assertTrue(field.isAttachedToWindow && field.isLaidOut && field.isShown)
                        assertTrue(field.width > 0 && field.height > 0 && hasRect)
                        assertTrue(rect.width() >= field.width - 1 && rect.height() >= field.height - 1)
                        assertTrue(a.hasWindowFocus() && field.isFocused && a.getSystemService(InputMethodManager::class.java).isActive(field))
                        assertEquals(2f, a.resources.configuration.fontScale, 0.01f)
                        assertEquals(query, field.text.toString())
                        assertTrue(insets?.isVisible(WindowInsets.Type.ime()) == true)
                        return geometry
                    }
                    assertTrue("Observer must stay within existing editor padding", field.paddingLeft >= 6 && field.paddingTop >= 6)
                    val marker = android.graphics.drawable.ColorDrawable(Color.CYAN).apply { setBounds(2, 2, 6, 6) }
                    val png = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                    val directory = checkNotNull(a.getExternalFilesDir(null))
                    val temporary = File(directory, "voice-search-independent-font-ime.png")
                    val diagnostic = File(directory, "voice-search-independent-viewport-diagnostic.png")
                    fun exportBitmap(target: File) {
                        target.outputStream().use { assertTrue(png.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                        assertTrue(target.length() > 8)
                        device.executeShellCommand("mkdir -p /sdcard/Download/samantha-ui")
                        device.executeShellCommand("cp ${target.absolutePath} /sdcard/Download/samantha-ui/${target.name}")
                    }
                    var drawn = false
                    var captureFailure: Throwable? = null
                    try {
                        val before = checkedDrawGeometry("preDraw")
                        field.overlay.add(marker)
                        root.draw(Canvas(png))
                        drawn = true
                        val after = checkedDrawGeometry("postDraw")
                        assertEquals("Editor/decor/viewport geometry must not change during draw", before, after)
                        val left = before[6] - before[8] + marker.bounds.left
                        val top = before[7] - before[9] + marker.bounds.top
                        assertTrue(left >= 0 && top >= 0 && left + 4 <= png.width && top + 4 <= png.height)
                        for (y in top until top + 4) for (x in left until left + 4)
                            assertEquals("Actual editor overlay must participate in the captured bitmap", Color.CYAN, png.getPixel(x, y))
                        // Participation is only a draw oracle; readable query still needs PNG review.
                        exportBitmap(temporary)
                    } catch (failure: Throwable) { captureFailure = failure; throw failure }
                    finally {
                        var cleanupFailure: Throwable? = null
                        for (cleanup in listOf<() -> Unit>(
                            { if (drawn) exportBitmap(diagnostic) },
                            { field.overlay.remove(marker) },
                            { png.recycle() },
                            { assertTrue("Owned temporary PNG must be removed", !temporary.exists() || temporary.delete()) },
                            { assertTrue("Owned diagnostic PNG must be removed", !diagnostic.exists() || diagnostic.delete()) },
                        )) {
                            try { cleanup() } catch (failure: Throwable) {
                                if (captureFailure != null) captureFailure.addSuppressed(failure)
                                else if (cleanupFailure == null) cleanupFailure = failure else cleanupFailure!!.addSuppressed(failure)
                            }
                        }
                        if (captureFailure == null) cleanupFailure?.let { throw it }
                    }
                }
                device.pressBack(); instrumentation.waitForIdleSync()
                s.onActivity { it.findViewById<Button>(R.id.web_review).performClick() }
                bounds(s, R.id.web_confirm); bounds(s, R.id.web_cancel); bounds(s, R.id.voice_cancel_button)
                s.onActivity { assertPrivateState(it); it.findViewById<Button>(R.id.web_confirm).performClick() }
                ready(c)
                s.onActivity { a ->
                    assertTrue(c.state().state is Core.State.Results); assertPrivateState(a)
                    fun descendants(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { descendants(v.getChildAt(it)) } else emptyList()
                    descendants(a.window.decorView).filterIsInstance<Button>().single { it.text.toString() == a.getString(R.string.web_read_source) }.performClick()
                    a.findViewById<Spinner>(R.id.full_speech_headsets).setSelection(1)
                }
                bounds(s, R.id.full_speech_read); bounds(s, R.id.full_speech_stop)
                s.onActivity { it.findViewById<Button>(R.id.full_speech_read).performClick() }
                bounds(s, R.id.full_speech_consent_confirm); bounds(s, R.id.full_speech_consent_cancel)
                s.onActivity { a -> assertPrivateState(a); a.findViewById<Button>(R.id.full_speech_consent_cancel).performClick() }
                s.recreate()
                s.onActivity { a -> assertEquals("", a.findViewById<EditText>(R.id.web_query).text.toString()); assertPrivateState(a) }
            }
            completed = true
        } catch (failure: Throwable) { primary = failure; throw failure }
        finally {
            var cleanupFailure: Throwable? = null
            for (cleanup in listOf<() -> Unit>({ restore("font_scale", oldFont, "system") }, { restore("show_ime_with_hard_keyboard", oldIme, "secure") }, { ready(c) })) {
                try { cleanup() } catch (failure: Throwable) { if (primary != null) primary.addSuppressed(failure) else if (cleanupFailure == null) cleanupFailure = failure else cleanupFailure!!.addSuppressed(failure) }
            }
            try { focusTrace.summary(if (primary != null || cleanupFailure != null) "FAIL" else if (completed) "PASS" else "UNKNOWN") }
            catch (failure: Throwable) {
                if (primary != null) primary.addSuppressed(failure)
                else if (cleanupFailure == null) cleanupFailure = failure else cleanupFailure!!.addSuppressed(failure)
            }
            if (primary == null && cleanupFailure != null) throw cleanupFailure!!
        }
    }

    @Test fun heldSearchCloserRejectsRouteAndCaptureWithoutDeferredRetry() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1); val calls = AtomicInteger()
        val c = webMain { WebSearchCoordinator(WebSearchTestStore(), SearchTransport { request, _, cancellation, gate ->
            check(gate.allowed(request)); calls.incrementAndGet()
            cancellation.registerClose { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
            Core.Outcome.Empty
        }) }
        var primary: Throwable? = null
        try {
            host(c) { s ->
                s.onActivity { proposal(it) }; ready(c)
                s.onActivity { a -> a.findViewById<Button>(R.id.web_review).performClick(); a.findViewById<Button>(R.id.web_confirm).performClick() }
                assertTrue(entered.await(5, TimeUnit.SECONDS))
                var memoryText = ""
                s.onActivity { a ->
                    assertTrue(c.state().busy); memoryText = a.findViewById<Button>(R.id.voice_route_memory).text.toString()
                    a.findViewById<Button>(R.id.voice_route_question).performClick()
                    a.findViewById<Button>(R.id.voice_start_button).performClick()
                    assertEquals(memoryText, a.findViewById<Button>(R.id.voice_route_memory).text.toString())
                    assertNull(a.findViewById<View>(R.id.voice_question_stop))
                    assertFalse(DictationCoordinator.isBusy()); assertFalse(AudioRuntime.isBusy())
                }
                release.countDown(); ready(c)
                s.onActivity { a ->
                    assertEquals(memoryText, a.findViewById<Button>(R.id.voice_route_memory).text.toString())
                    assertNull(a.findViewById<View>(R.id.voice_question_stop)); assertFalse(DictationCoordinator.isBusy())
                    assertEquals(1, calls.get())
                    a.findViewById<Button>(R.id.voice_route_question).performClick()
                    assertNotNull(a.findViewById<View>(R.id.voice_question_stop))
                }
            }
        } catch (failure: Throwable) { primary = failure; throw failure }
        finally {
            release.countDown()
            try { ready(c) }
            catch (cleanup: Throwable) { if (primary != null) primary.addSuppressed(cleanup) else throw cleanup }
        }
    }

    @Test fun secureVoiceWindowExcludesSubmittedMarkerWithBracketingCompositorControls() {
        fun <T : Activity> capture(type: Class<T>, secureWindow: Boolean) {
            ActivityScenario.launch(type).use { s ->
                val frame = CountDownLatch(1); val draws = AtomicInteger(); var marker: View? = null
                try {
                    webEventually { var ready = false; s.onActivity { ready = it.hasWindowFocus() && it.window.decorView.isLaidOut }; ready }
                    s.onActivity { a ->
                        assertEquals(if (secureWindow) WindowManager.LayoutParams.FLAG_SECURE else 0, a.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)
                        val root = a.window.decorView as ViewGroup
                        marker = object : View(a) {
                            override fun onDraw(canvas: Canvas) {
                                canvas.drawColor(Color.MAGENTA)
                                if (canvas.isHardwareAccelerated && draws.incrementAndGet() == 1) post { viewTreeObserver.registerFrameCommitCallback { frame.countDown() }; invalidate() }
                            }
                        }
                        root.addView(marker, ViewGroup.LayoutParams(-1, -1)); root.bringChildToFront(marker); marker!!.invalidate()
                    }
                    assertTrue(frame.await(5, TimeUnit.SECONDS)); instrumentation.waitForIdleSync()
                    s.onActivity { a ->
                        val v = checkNotNull(marker); assertTrue(v.isAttachedToWindow && v.isLaidOut && v.width > 0 && v.height > 0); assertTrue(draws.get() >= 2)
                        val bitmap = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
                        try { v.draw(Canvas(bitmap)); assertEquals(Color.MAGENTA, bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)) } finally { bitmap.recycle() }
                        if (secureWindow) secure(a)
                    }
                    val screenshot = instrumentation.uiAutomation.takeScreenshot()
                    if (!secureWindow) assertNotNull(screenshot)
                    screenshot?.let { bitmap -> try {
                        val pixels = IntArray(bitmap.width * bitmap.height); bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                        if (secureWindow) assertEquals(0, pixels.count { it == Color.MAGENTA }) else assertTrue(pixels.any { it == Color.MAGENTA })
                    } finally { bitmap.recycle() } }
                } finally { s.onActivity { a -> marker?.let { (it.parent as? ViewGroup)?.removeView(it) }; if (secureWindow) secure(a) } }
            }
        }
        capture(HomeActivity::class.java, false); capture(VoiceInputActivity::class.java, true); capture(HomeActivity::class.java, false)
    }
}
