package com.samantha.assistant

import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.samantha.core.DictationError
import com.samantha.core.DictationPhase
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Test-only, closed metadata. Never accepts private text or production objects for serialization. */
internal class VoiceRuntimeDiagnostics(
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val sink: (String) -> Unit = { Log.i("SamanthaVoiceRuntimeDiag", it); Unit },
    private val dispatch: ((Runnable) -> Boolean)? = null,
    private val remove: ((Runnable) -> Unit)? = null,
    private val await: (CountDownLatch, Long) -> Boolean = { latch, budget -> latch.await(budget, TimeUnit.MILLISECONDS) },
) {
    enum class Point { review_wait, test_exit, setup }
    enum class Outcome { pass, fail, unknown }
    enum class Sample { ok, partial, unavailable, timeout }
    enum class Error { none, main_unavailable, timeout, read_failed, size_limit }
    enum class Visibility { visible, invisible, gone }
    data class Snapshot(
        // Sampler control metadata only; never included in the closed JSON fields.
        val view_observer_available: Boolean = true,
        val session_present: Boolean=false,
        val callback_source_matches_retained: Boolean?=null,
        val phase: DictationPhase?=null,
        val error: DictationError?=null,
        val callback_entered: Int=0,
        val callback_exited: Int=0,
        val dictation_busy: Boolean?=null,
        val audio_busy: Boolean?=null,
        val pcm_present: Boolean?=null,
        val pcm_wiped: Boolean?=null,
        val qwen_created: Int=0,
        val qwen_generated: Int=0,
        val activity_state: Lifecycle.State?=null,
        val permissions_ready: Boolean?=null,
        val unlocked: Boolean?=null,
        val input_present: Boolean?=null,
        val input_nonblank: Boolean?=null,
        val input_visibility: Visibility?=null,
        val input_is_shown: Boolean?=null,
        val input_width: Int?=null,
        val input_height: Int?=null,
        val global_rect_available: Boolean?=null,
        val global_left: Int?=null,
        val global_top: Int?=null,
        val global_right: Int?=null,
        val global_bottom: Int?=null,
        val ask_present: Boolean?=null,
        val ask_visibility: Visibility?=null,
        val ask_enabled: Boolean?=null,
        val scroll_y: Int?=null,
        val viewport_width: Int?=null,
        val viewport_height: Int?=null,
        val font_scale: Double?=null,
    )
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val clockFailed = AtomicBoolean(false)
    private val started = readClock()
    private val pid = Process.myPid()

    private fun readClock(): Long? {
        if (clockFailed.get()) return null
        return try { clock() } catch (_: Throwable) { clockFailed.set(true); null }
    }
    private val closing = AtomicBoolean(false)
    private var records = 0

    fun close() { closing.set(true) }

    /** Reporter failures never replace the original test exception. */
    fun report(point: Point, outcome: Outcome, base: () -> Snapshot, views: (() -> Snapshot)? = null) {
        if (records >= 3) return
        records++
        var snapshot = Snapshot()
        var sample = Sample.unavailable
        var error = Error.none
        try {
            snapshot = base()
            if (views != null && !closing.get()) {
                val cancelled = AtomicBoolean(false)
                val done = CountDownLatch(1)
                var result: Snapshot? = null
                var failed = false
                val task = Runnable {
                    if (cancelled.get() || closing.get()) return@Runnable
                    try { result = views() } catch (_: Throwable) { failed = true }
                    finally { done.countDown() }
                }
                val requestStart = checkNotNull(readClock())
                try {
                    if (!(dispatch?.invoke(task) ?: mainHandler.post(task))) { error = Error.main_unavailable }
                    else if (!await(done, (2000L - (checkNotNull(readClock()) - requestStart)).coerceIn(0, 2000))) {
                        sample = Sample.timeout
                        error = Error.timeout
                    } else if (failed || result == null) {
                        sample = Sample.partial
                        error = Error.read_failed
                    } else {
                        val observed = checkNotNull(result)
                        snapshot = mergeViews(snapshot, observed)
                        if (observed.view_observer_available) {
                            sample = Sample.ok
                        } else {
                            sample = Sample.unavailable
                            error = Error.main_unavailable
                        }
                    }
                } finally {
                    cancelled.set(true)
                    try { if (remove != null) remove.invoke(task) else if (dispatch == null) mainHandler.removeCallbacks(task) } catch (_: Throwable) { /* No diagnostic retry. */ }
                }
            }
        } catch (_: Throwable) { sample = Sample.partial; error = Error.read_failed }
        val encoded = try { format(snapshot, point, outcome, sample, error) }
            catch (_: Throwable) { fallback(point, outcome, snapshot.session_present, Error.read_failed) }
        try { sink(encoded) } catch (_: Throwable) { /* One sink attempt; keep original oracle. */ }
    }

    /** Pure mapping of the instrumentation monitor's stage to the closed lifecycle vocabulary. */
    fun lifecycleState(stage: Stage): Lifecycle.State = when (stage) {
        Stage.PRE_ON_CREATE -> Lifecycle.State.INITIALIZED
        Stage.CREATED, Stage.STOPPED, Stage.RESTARTED -> Lifecycle.State.CREATED
        Stage.STARTED, Stage.PAUSED -> Lifecycle.State.STARTED
        Stage.RESUMED -> Lifecycle.State.RESUMED
        Stage.DESTROYED -> Lifecycle.State.DESTROYED
    }

    fun sampleViews(activity: android.app.Activity?, state: Lifecycle.State? = null): Snapshot {
        val target = activity ?: return Snapshot(view_observer_available = false, activity_state = state)
        // Unlike ActivityScenario.state, this existing main-thread lookup never waits for idle.
        // The optional state is only useful for missing-observer tests, never a real Activity override.
        val observedState = lifecycleState(ActivityLifecycleMonitorRegistry.getInstance().getLifecycleStageOf(target))
        val input = target.findViewById<android.widget.EditText>(R.id.voice_question_input)
        val ask = target.findViewById<android.widget.Button>(R.id.voice_question_ask)
        val rectangle = android.graphics.Rect()
        val visible = input?.getGlobalVisibleRect(rectangle)
        val content = target.findViewById<android.view.View>(android.R.id.content)
        var parent: android.view.ViewParent? = input?.parent
        var scroll: android.widget.ScrollView? = null
        while (parent is android.view.View) {
            if (parent is android.widget.ScrollView) { scroll = parent; break }
            parent = parent.parent
        }
        fun visibility(value: Int?) = when (value) {
            android.view.View.VISIBLE -> VoiceRuntimeDiagnostics.Visibility.visible
            android.view.View.INVISIBLE -> VoiceRuntimeDiagnostics.Visibility.invisible
            android.view.View.GONE -> VoiceRuntimeDiagnostics.Visibility.gone
            else -> null
        }
        return VoiceRuntimeDiagnostics.Snapshot(
            activity_state = observedState,
            permissions_ready = listOf(android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.BLUETOOTH_CONNECT,
                android.Manifest.permission.POST_NOTIFICATIONS).all { target.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED },
            unlocked = !target.getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked,
            input_present = input != null, input_nonblank = input?.text?.isNotBlank(),
            input_visibility = visibility(input?.visibility), input_is_shown = input?.isShown,
            input_width = input?.width, input_height = input?.height, global_rect_available = visible,
            global_left = if (visible == true) rectangle.left else null, global_top = if (visible == true) rectangle.top else null,
            global_right = if (visible == true) rectangle.right else null, global_bottom = if (visible == true) rectangle.bottom else null,
            ask_present = ask != null, ask_visibility = visibility(ask?.visibility), ask_enabled = ask?.isEnabled,
            scroll_y = scroll?.scrollY, viewport_width = (scroll ?: content)?.width,
            viewport_height = (scroll ?: content)?.height, font_scale = target.resources.configuration.fontScale.toDouble(),
        )
    }

    private fun mergeViews(base: Snapshot, view: Snapshot) = base.copy(
        activity_state = view.activity_state,
        permissions_ready = view.permissions_ready,
        unlocked = view.unlocked,
        input_present = view.input_present,
        input_nonblank = view.input_nonblank,
        input_visibility = view.input_visibility,
        input_is_shown = view.input_is_shown,
        input_width = view.input_width,
        input_height = view.input_height,
        global_rect_available = view.global_rect_available,
        global_left = view.global_left,
        global_top = view.global_top,
        global_right = view.global_right,
        global_bottom = view.global_bottom,
        ask_present = view.ask_present,
        ask_visibility = view.ask_visibility,
        ask_enabled = view.ask_enabled,
        scroll_y = view.scroll_y,
        viewport_width = view.viewport_width,
        viewport_height = view.viewport_height,
        font_scale = view.font_scale,
    )

    fun format(value: Snapshot, point: Point, outcome: Outcome, sample: Sample = Sample.ok, error: Error = Error.none): String {
        val start = started ?: return fallback(point, outcome, value.session_present, Error.read_failed)
        val now = readClock() ?: return fallback(point, outcome, value.session_present, Error.read_failed)
        var partial = false
        fun dimension(value: Int?): Int? = value?.takeIf { it in 0..16384 }.also { if (value != null && it == null) partial = true }
        fun coordinate(value: Int?): Int? = value?.takeIf { it in -65536..65536 }.also { if (value != null && it == null) partial = true }
        val json = JSONObject()
        json.put("schema_version", 1)
        json.put("case", "voice-question-runtime")
        json.put("point", point.name)
        json.put("outcome", outcome.name)
        json.put("pid", pid)
        json.put("elapsed_ms", (now - start).coerceIn(0, 300000))
        json.put("session_present", value.session_present)
        json.put("callback_source_matches_retained", value.callback_source_matches_retained ?: JSONObject.NULL)
        json.put("phase", value.phase?.name ?: JSONObject.NULL)
        json.put("error", value.error?.name ?: JSONObject.NULL)
        json.put("callback_entered", value.callback_entered.coerceIn(0, 1000))
        json.put("callback_exited", value.callback_exited.coerceIn(0, 1000))
        json.put("dictation_busy", value.dictation_busy ?: JSONObject.NULL)
        json.put("audio_busy", value.audio_busy ?: JSONObject.NULL)
        json.put("pcm_present", value.pcm_present ?: JSONObject.NULL)
        json.put("pcm_wiped", value.pcm_wiped ?: JSONObject.NULL)
        json.put("qwen_created", value.qwen_created.coerceIn(0, 1000))
        json.put("qwen_generated", value.qwen_generated.coerceIn(0, 1000))
        json.put("activity_state", value.activity_state?.name ?: JSONObject.NULL)
        json.put("permissions_ready", value.permissions_ready ?: JSONObject.NULL)
        json.put("unlocked", value.unlocked ?: JSONObject.NULL)
        json.put("input_present", value.input_present ?: JSONObject.NULL)
        json.put("input_nonblank", value.input_nonblank ?: JSONObject.NULL)
        json.put("input_visibility", value.input_visibility?.name ?: JSONObject.NULL)
        json.put("input_is_shown", value.input_is_shown ?: JSONObject.NULL)
        json.put("input_width", dimension(value.input_width) ?: JSONObject.NULL)
        json.put("input_height", dimension(value.input_height) ?: JSONObject.NULL)
        json.put("global_rect_available", value.global_rect_available ?: JSONObject.NULL)
        json.put("global_left", coordinate(value.global_left) ?: JSONObject.NULL)
        json.put("global_top", coordinate(value.global_top) ?: JSONObject.NULL)
        json.put("global_right", coordinate(value.global_right) ?: JSONObject.NULL)
        json.put("global_bottom", coordinate(value.global_bottom) ?: JSONObject.NULL)
        json.put("ask_present", value.ask_present ?: JSONObject.NULL)
        json.put("ask_visibility", value.ask_visibility?.name ?: JSONObject.NULL)
        json.put("ask_enabled", value.ask_enabled ?: JSONObject.NULL)
        json.put("scroll_y", coordinate(value.scroll_y) ?: JSONObject.NULL)
        json.put("viewport_width", dimension(value.viewport_width) ?: JSONObject.NULL)
        json.put("viewport_height", dimension(value.viewport_height) ?: JSONObject.NULL)
        json.put("font_scale", value.font_scale?.takeIf { it.isFinite() && it in 0.1..10.0 }?.let { kotlin.math.round(it * 100) / 100 }.also { if (value.font_scale != null && it == null) partial = true } ?: JSONObject.NULL)
        json.put("sample", if (partial && sample == Sample.ok) Sample.partial.name else sample.name)
        json.put("diagnostic_error", error.name)
        val encoded = json.toString()
        return if (encoded.toByteArray(Charsets.UTF_8).size <= 2048) encoded
        else fallback(point, outcome, value.session_present, Error.size_limit)
    }
    /** Closed fallback: no serializer/clock recursion and no exception payload. */
    private fun fallback(point: Point, outcome: Outcome, sessionPresent: Boolean, error: Error): String =
        """{"schema_version":1,"case":"voice-question-runtime","point":"${point.name}","outcome":"${outcome.name}","pid":$pid,"elapsed_ms":0,"session_present":$sessionPresent,"callback_source_matches_retained":null,"phase":null,"error":null,"callback_entered":0,"callback_exited":0,"dictation_busy":null,"audio_busy":null,"pcm_present":null,"pcm_wiped":null,"qwen_created":0,"qwen_generated":0,"activity_state":null,"permissions_ready":null,"unlocked":null,"input_present":null,"input_nonblank":null,"input_visibility":null,"input_is_shown":null,"input_width":null,"input_height":null,"global_rect_available":null,"global_left":null,"global_top":null,"global_right":null,"global_bottom":null,"ask_present":null,"ask_visibility":null,"ask_enabled":null,"scroll_y":null,"viewport_width":null,"viewport_height":null,"font_scale":null,"sample":"unavailable","diagnostic_error":"${error.name}"}"""
}
