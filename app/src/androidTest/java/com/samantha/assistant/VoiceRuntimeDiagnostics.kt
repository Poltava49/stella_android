package com.samantha.assistant

import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.Lifecycle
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
    private val dispatch: (Runnable) -> Boolean = { Handler(Looper.getMainLooper()).post(it) },
    private val remove: (Runnable) -> Unit = { Handler(Looper.getMainLooper()).removeCallbacks(it) },
    private val await: (CountDownLatch, Long) -> Boolean = { latch, budget -> latch.await(budget, TimeUnit.MILLISECONDS) },
) {
    enum class Point { review_wait, test_exit, setup }
    enum class Outcome { pass, fail, unknown }
    enum class Sample { ok, partial, unavailable, timeout }
    enum class Error { none, main_unavailable, timeout, read_failed, size_limit }
    enum class Visibility { visible, invisible, gone }
    data class Snapshot(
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
    private val started = clock()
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
                val requestStart = clock()
                try {
                    if (!dispatch(task)) { error = Error.main_unavailable }
                    else if (!await(done, (2000L - (clock() - requestStart)).coerceIn(0, 2000))) {
                        sample = Sample.timeout
                        error = Error.timeout
                    } else if (failed || result == null) {
                        sample = Sample.partial
                        error = Error.read_failed
                    } else {
                        snapshot = mergeViews(snapshot, checkNotNull(result))
                        sample = Sample.ok
                    }
                } finally {
                    cancelled.set(true)
                    try { remove(task) } catch (_: Throwable) { /* No diagnostic retry. */ }
                }
            }
        } catch (_: Throwable) { sample = Sample.partial; error = Error.read_failed }
        try { sink(format(snapshot, point, outcome, sample, error)) } catch (_: Throwable) { /* Keep original oracle. */ }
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
        var partial = false
        fun dimension(value: Int?): Int? = value?.takeIf { it in 0..16384 }.also { if (value != null && it == null) partial = true }
        fun coordinate(value: Int?): Int? = value?.takeIf { it in -65536..65536 }.also { if (value != null && it == null) partial = true }
        val json = JSONObject()
        json.put("schema_version", 1)
        json.put("case", "voice-question-runtime")
        json.put("point", point.name)
        json.put("outcome", outcome.name)
        json.put("pid", Process.myPid())
        json.put("elapsed_ms", (clock() - started).coerceIn(0, 300000))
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
        else format(Snapshot(), point, outcome, Sample.unavailable, Error.size_limit)
    }
}
