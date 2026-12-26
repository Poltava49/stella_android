package com.samantha.assistant

import android.content.Intent
import android.os.Looper
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.samantha.core.DictationError
import com.samantha.core.DictationPhase
import java.math.BigDecimal
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Independent metadata/observer checks. These never replace the real Vosk/Qwen runtime case. */
@RunWith(AndroidJUnit4::class)
class VoiceRuntimeDiagnosticsIndependentTest {
    private val keys = setOf(
        "schema_version", "case", "point", "sample", "outcome", "pid", "elapsed_ms",
        "session_present", "callback_source_matches_retained", "phase", "error",
        "callback_entered", "callback_exited", "dictation_busy", "audio_busy", "pcm_present",
        "pcm_wiped", "qwen_created", "qwen_generated", "activity_state", "permissions_ready",
        "unlocked", "input_present", "input_nonblank", "input_visibility", "input_is_shown",
        "input_width", "input_height", "global_rect_available", "global_left", "global_top",
        "global_right", "global_bottom", "ask_present", "ask_visibility", "ask_enabled",
        "scroll_y", "viewport_width", "viewport_height", "font_scale", "diagnostic_error",
    )
    private val booleanKeys = setOf(
        "callback_source_matches_retained", "dictation_busy", "audio_busy", "pcm_present",
        "pcm_wiped", "permissions_ready", "unlocked", "input_present", "input_nonblank",
        "input_is_shown", "global_rect_available", "ask_present", "ask_enabled",
    )
    private val dimensionKeys = setOf("input_width", "input_height", "viewport_width", "viewport_height")
    private val coordinateKeys = setOf("global_left", "global_top", "global_right", "global_bottom", "scroll_y")
    private val counterKeys = setOf("callback_entered", "callback_exited", "qwen_created", "qwen_generated")

    private fun integer(json: JSONObject, key: String, low: Long, high: Long) {
        val value = json.get(key)
        assertTrue("$key must be an integer", value is Int || value is Long)
        assertTrue("$key out of bounds", (value as Number).toLong() in low..high)
    }

    private fun choice(json: JSONObject, key: String, allowed: Set<String>, nullable: Boolean = false) {
        if (nullable && json.isNull(key)) return
        assertTrue("$key must be a closed enum", json.get(key) is String && json.getString(key) in allowed)
    }

    private fun schema(encoded: String): JSONObject {
        assertTrue(encoded.toByteArray(Charsets.UTF_8).size <= 2048)
        val json = JSONObject(encoded)
        assertEquals(keys, json.keys().asSequence().toSet())
        assertEquals(1, json.get("schema_version"))
        assertEquals("voice-question-runtime", json.get("case"))
        choice(json, "point", setOf("review_wait", "test_exit", "setup"))
        choice(json, "sample", setOf("ok", "partial", "unavailable", "timeout"))
        choice(json, "outcome", setOf("pass", "fail", "unknown"))
        choice(json, "diagnostic_error", setOf("none", "main_unavailable", "timeout", "read_failed", "size_limit"))
        choice(json, "phase", setOf("CONNECTING", "CAPTURING", "WAITING_FOR_RELEASE", "DECODING", "COMPLETED", "CANCELLED", "FAILED"), true)
        choice(json, "error", setOf("ROUTE_TIMEOUT", "INVALID_PCM", "EMPTY_AUDIO", "NO_SPEECH", "TRANSCRIPT_LIMIT", "DECODE_TIMEOUT", "ROUTE_LOST", "CAPTURE_ERROR", "CLEANUP_ERROR", "ENGINE_ERROR", "BUSY"), true)
        choice(json, "activity_state", setOf("INITIALIZED", "CREATED", "STARTED", "RESUMED", "DESTROYED"), true)
        for (key in listOf("input_visibility", "ask_visibility")) choice(json, key, setOf("visible", "invisible", "gone"), true)
        integer(json, "pid", 1, Long.MAX_VALUE)
        integer(json, "elapsed_ms", 0, 300000)
        assertTrue(json.get("session_present") is Boolean)
        booleanKeys.forEach { assertTrue("$it must preserve nullable boolean", json.isNull(it) || json.get(it) is Boolean) }
        counterKeys.forEach { integer(json, it, 0, 1000) }
        dimensionKeys.forEach { if (!json.isNull(it)) integer(json, it, 0, 16384) }
        coordinateKeys.forEach { if (!json.isNull(it)) integer(json, it, -65536, 65536) }
        if (!json.isNull("font_scale")) {
            assertTrue(json.get("font_scale") is Number)
            val font = json.getDouble("font_scale")
            assertTrue(font.isFinite() && font in 0.1..10.0)
            assertTrue(BigDecimal(json.get("font_scale").toString()).stripTrailingZeros().scale() <= 2)
        }
        return json
    }

    @Test fun exactSchemaPreservesUnknownVersusFalse() {
        val reporter = VoiceRuntimeDiagnostics(clock = { 0 })
        val unknown = schema(reporter.format(VoiceRuntimeDiagnostics.Snapshot(), VoiceRuntimeDiagnostics.Point.setup, VoiceRuntimeDiagnostics.Outcome.unknown))
        booleanKeys.forEach { assertTrue(unknown.isNull(it)) }
        (dimensionKeys + coordinateKeys + setOf("font_scale", "phase", "error", "activity_state", "input_visibility", "ask_visibility")).forEach { assertTrue(unknown.isNull(it)) }
        assertFalse(unknown.getBoolean("session_present"))
        val observed = schema(reporter.format(VoiceRuntimeDiagnostics.Snapshot(input_present = false, input_nonblank = false, pcm_present = false, pcm_wiped = false), VoiceRuntimeDiagnostics.Point.review_wait, VoiceRuntimeDiagnostics.Outcome.fail))
        for (key in listOf("input_present", "input_nonblank", "pcm_present", "pcm_wiped")) {
            assertFalse(observed.isNull(key)); assertEquals(false, observed.get(key))
        }
    }

    @Test fun exactEnumsAndAllGeometryBoundariesRemainClosed() {
        val reporter = VoiceRuntimeDiagnostics(clock = { 0 })
        for (phase in DictationPhase.values()) schema(reporter.format(VoiceRuntimeDiagnostics.Snapshot(phase = phase), VoiceRuntimeDiagnostics.Point.review_wait, VoiceRuntimeDiagnostics.Outcome.pass))
        for (error in DictationError.values()) schema(reporter.format(VoiceRuntimeDiagnostics.Snapshot(error = error), VoiceRuntimeDiagnostics.Point.test_exit, VoiceRuntimeDiagnostics.Outcome.fail))
        for (state in Lifecycle.State.values()) schema(reporter.format(VoiceRuntimeDiagnostics.Snapshot(activity_state = state), VoiceRuntimeDiagnostics.Point.test_exit, VoiceRuntimeDiagnostics.Outcome.pass))
        for (visibility in VoiceRuntimeDiagnostics.Visibility.values()) schema(reporter.format(VoiceRuntimeDiagnostics.Snapshot(input_visibility = visibility, ask_visibility = visibility), VoiceRuntimeDiagnostics.Point.review_wait, VoiceRuntimeDiagnostics.Outcome.pass))
        val json = schema(reporter.format(VoiceRuntimeDiagnostics.Snapshot(
            input_width = 0, input_height = 16384, viewport_width = 16384, viewport_height = 0,
            global_left = -65536, global_top = 65536, global_right = 0, global_bottom = -65536, scroll_y = 65536,
            callback_entered = 1000, callback_exited = 0, qwen_created = 0, qwen_generated = 1000,
        ), VoiceRuntimeDiagnostics.Point.review_wait, VoiceRuntimeDiagnostics.Outcome.pass))
        assertEquals("ok", json.getString("sample"))
        assertEquals(-65536, json.getInt("global_left")); assertEquals(16384, json.getInt("viewport_width"))
    }

    @Test fun everyInvalidGeometryAndCounterIsBoundedWithoutPrivateFallback() {
        val reporter = VoiceRuntimeDiagnostics(clock = { 0 })
        val json = schema(reporter.format(VoiceRuntimeDiagnostics.Snapshot(
            input_width = -1, input_height = 16385, viewport_width = Int.MAX_VALUE, viewport_height = Int.MIN_VALUE,
            global_left = -65537, global_top = 65537, global_right = Int.MAX_VALUE, global_bottom = Int.MIN_VALUE, scroll_y = 65537,
            callback_entered = Int.MAX_VALUE, callback_exited = Int.MIN_VALUE, qwen_created = 1001, qwen_generated = -1,
        ), VoiceRuntimeDiagnostics.Point.test_exit, VoiceRuntimeDiagnostics.Outcome.fail))
        (dimensionKeys + coordinateKeys).forEach { assertTrue(json.isNull(it)) }
        assertEquals("partial", json.getString("sample"))
        assertEquals(1000, json.getInt("callback_entered")); assertEquals(0, json.getInt("callback_exited"))
        assertEquals(1000, json.getInt("qwen_created")); assertEquals(0, json.getInt("qwen_generated"))
    }

    @Test fun fontAndElapsedBoundsDoNotPublishNonfiniteOrExcessPrecision() {
        var now = 0L
        val reporter = VoiceRuntimeDiagnostics(clock = { now })
        for (font in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 0.099, 10.001)) {
            val json = schema(reporter.format(VoiceRuntimeDiagnostics.Snapshot(font_scale = font), VoiceRuntimeDiagnostics.Point.review_wait, VoiceRuntimeDiagnostics.Outcome.fail))
            assertTrue(json.isNull("font_scale")); assertEquals("partial", json.getString("sample"))
        }
        for ((font, expected) in listOf(0.1 to 0.1, 10.0 to 10.0, 1.234 to 1.23, 1.236 to 1.24)) {
            val json = schema(reporter.format(VoiceRuntimeDiagnostics.Snapshot(font_scale = font), VoiceRuntimeDiagnostics.Point.review_wait, VoiceRuntimeDiagnostics.Outcome.pass))
            assertEquals(expected, json.getDouble("font_scale"), 0.000001)
        }
        for ((time, expected) in listOf(-1L to 0L, 0L to 0L, 300000L to 300000L, 300001L to 300000L)) {
            now = time
            assertEquals(expected, schema(reporter.format(VoiceRuntimeDiagnostics.Snapshot(), VoiceRuntimeDiagnostics.Point.test_exit, VoiceRuntimeDiagnostics.Outcome.unknown)).getLong("elapsed_ms"))
        }
    }

    @Test fun viewSampleCannotOverwriteSessionCountersOrOriginalFalse() {
        val output = mutableListOf<String>()
        val reporter = VoiceRuntimeDiagnostics(clock = { 0 }, sink = { output.add(it) }, dispatch = { it.run(); true }, remove = {}, await = { _, _ -> true })
        reporter.report(VoiceRuntimeDiagnostics.Point.review_wait, VoiceRuntimeDiagnostics.Outcome.fail,
            { VoiceRuntimeDiagnostics.Snapshot(session_present = true, callback_source_matches_retained = true, phase = DictationPhase.COMPLETED, callback_entered = 1, callback_exited = 1, qwen_created = 0) },
            { VoiceRuntimeDiagnostics.Snapshot(session_present = false, callback_source_matches_retained = false, phase = DictationPhase.FAILED, callback_entered = 99, qwen_created = 99, input_present = true, input_nonblank = true) })
        val json = schema(output.single())
        assertTrue(json.getBoolean("session_present")); assertTrue(json.getBoolean("callback_source_matches_retained"))
        assertEquals("COMPLETED", json.getString("phase")); assertEquals(1, json.getInt("callback_entered"))
        assertEquals(1, json.getInt("callback_exited")); assertEquals(0, json.getInt("qwen_created"))
        assertTrue(json.getBoolean("input_nonblank")); assertEquals("fail", json.getString("outcome"))
    }

    @Test fun unavailableMainPreservesBaseAndNeverReadsViews() {
        val output = mutableListOf<String>()
        var reads = 0
        val reporter = VoiceRuntimeDiagnostics(clock = { 0 }, sink = { output.add(it) }, dispatch = { false }, remove = {})
        reporter.report(VoiceRuntimeDiagnostics.Point.review_wait, VoiceRuntimeDiagnostics.Outcome.fail,
            { VoiceRuntimeDiagnostics.Snapshot(session_present = true, pcm_wiped = true) },
            { reads++; VoiceRuntimeDiagnostics.Snapshot(input_nonblank = true) })
        val json = schema(output.single())
        assertEquals(0, reads); assertEquals("unavailable", json.getString("sample"))
        assertEquals("main_unavailable", json.getString("diagnostic_error"))
        assertTrue(json.getBoolean("pcm_wiped")); assertTrue(json.isNull("input_nonblank"))
    }

    @Test fun mainBudgetIncludesDispatchCostAndLateTasksNeverReadAfterTimeoutOrClose() {
        var now = 0L
        var task: Runnable? = null
        var reads = 0
        val output = mutableListOf<String>()
        val reporter = VoiceRuntimeDiagnostics(clock = { now }, sink = { output.add(it) },
            dispatch = { task = it; now += 350; true }, remove = {},
            await = { _, budget -> assertEquals(1650L, budget); false })
        reporter.report(VoiceRuntimeDiagnostics.Point.review_wait, VoiceRuntimeDiagnostics.Outcome.fail,
            { VoiceRuntimeDiagnostics.Snapshot(session_present = true) }, { reads++; VoiceRuntimeDiagnostics.Snapshot() })
        checkNotNull(task).run()
        assertEquals(0, reads)
        reporter.close(); checkNotNull(task).run()
        assertEquals(0, reads)
        val json = schema(output.single())
        assertEquals("timeout", json.getString("sample")); assertEquals("timeout", json.getString("diagnostic_error"))
        var dispatches = 0
        val closed = VoiceRuntimeDiagnostics(clock = { 0 }, sink = { schema(it) }, dispatch = { dispatches++; true })
        closed.close()
        closed.report(VoiceRuntimeDiagnostics.Point.test_exit, VoiceRuntimeDiagnostics.Outcome.unknown,
            { VoiceRuntimeDiagnostics.Snapshot() }, { reads++; VoiceRuntimeDiagnostics.Snapshot() })
        assertEquals(0, dispatches); assertEquals(0, reads)
    }

    @Test fun observerAndSinkExceptionsCannotMaskOriginalThrowableOrLeakMessages() {
        val secret = "SYNTHETIC_PRIVATE_SENTINEL:/user/audio.wav:recognized-text"
        for (failurePoint in listOf("base", "view", "dispatch", "await", "remove", "sink")) {
            val original = AssertionError("synthetic-original")
            val output = mutableListOf<String>()
            val reporter = VoiceRuntimeDiagnostics(clock = { 0 }, sink = { output.add(it); if (failurePoint == "sink") throw IllegalStateException(secret) },
                dispatch = { if (failurePoint == "dispatch") throw IllegalStateException(secret); it.run(); true },
                remove = { if (failurePoint == "remove") throw IllegalStateException(secret) },
                await = { _, _ -> if (failurePoint == "await") throw IllegalStateException(secret); true })
            var caught: Throwable? = null
            try {
                try { throw original }
                finally {
                    reporter.report(VoiceRuntimeDiagnostics.Point.test_exit, VoiceRuntimeDiagnostics.Outcome.fail,
                        { if (failurePoint == "base") throw IllegalStateException(secret); VoiceRuntimeDiagnostics.Snapshot() },
                        { if (failurePoint == "view") throw IllegalStateException(secret); VoiceRuntimeDiagnostics.Snapshot() })
                    reporter.close()
                }
            } catch (failure: Throwable) { caught = failure }
            assertSame("reporter must preserve identity for $failurePoint", original, caught)
            assertEquals(1, output.size)
            output.forEach { assertFalse(it.contains(secret)); schema(it) }
        }
    }

    @Test fun recordAndUtf8CapsApplyAcrossSuccessFailureAndSetupPoints() {
        val output = mutableListOf<String>()
        val reporter = VoiceRuntimeDiagnostics(clock = { 300000 }, sink = { output.add(it) })
        repeat(8) { index ->
            reporter.report(VoiceRuntimeDiagnostics.Point.values()[index % 3], VoiceRuntimeDiagnostics.Outcome.unknown,
                { VoiceRuntimeDiagnostics.Snapshot(callback_entered = Int.MAX_VALUE, qwen_created = Int.MAX_VALUE, input_width = 16384, global_left = -65536, font_scale = 10.0) })
        }
        assertEquals(3, output.size)
        assertTrue(output.sumOf { it.toByteArray(Charsets.UTF_8).size } <= 6144)
        output.forEach { schema(it) }
    }

    @Test fun constructorClockFailureCannotReplaceAnExistingAssertion() {
        val original = AssertionError("synthetic-original")
        var caught: Throwable? = null
        try {
            try { throw original }
            finally {
                val reporter = VoiceRuntimeDiagnostics(clock = { throw IllegalStateException("synthetic-private-clock") }, sink = {})
                reporter.report(VoiceRuntimeDiagnostics.Point.test_exit, VoiceRuntimeDiagnostics.Outcome.fail, { VoiceRuntimeDiagnostics.Snapshot() })
                reporter.close()
            }
        } catch (failure: Throwable) { caught = failure }
        assertSame("diagnostic clock failure must not mask original assertion", original, caught)
    }

    @Test fun serializationClockFailureEmitsBoundedUnavailableWithoutPrivateMessage() {
        val secret = "SYNTHETIC_PRIVATE_CLOCK:/user/audio.wav"
        var clockCalls = 0
        val output = mutableListOf<String>()
        val reporter = VoiceRuntimeDiagnostics(clock = { if (clockCalls++ == 0) 0 else throw IllegalStateException(secret) }, sink = { output.add(it) })
        reporter.report(VoiceRuntimeDiagnostics.Point.review_wait, VoiceRuntimeDiagnostics.Outcome.fail, { VoiceRuntimeDiagnostics.Snapshot(session_present = true) })
        assertEquals("formatter failure still requires one bounded fallback", 1, output.size)
        val json = schema(output.single())
        assertEquals("unavailable", json.getString("sample"))
        assertEquals("read_failed", json.getString("diagnostic_error"))
        assertEquals("fail", json.getString("outcome")); assertFalse(output.single().contains(secret))
    }

    @Test fun missingActivityAfterScenarioEntryIsUnavailableAndPreservesOriginalFailure() {
        val original = AssertionError("synthetic-partial-setup")
        val output = mutableListOf<String>()
        val trace = mutableListOf<String>()
        val reporter = VoiceRuntimeDiagnostics(clock = { 0 }, sink = { output.add(it) },
            dispatch = { it.run(); true }, remove = {}, await = { _, _ -> true })
        var caught: Throwable? = null
        try {
            trace.add("scenario_entered")
            try {
                // Controlled setup failure before the Activity reference is retained. The collector
                // below is the actual extracted runtime collector, not a copied stand-in.
                throw original
            } finally {
                trace.add("test_exit")
                reporter.report(VoiceRuntimeDiagnostics.Point.test_exit, VoiceRuntimeDiagnostics.Outcome.fail,
                    { VoiceRuntimeDiagnostics.Snapshot() },
                    { reporter.sampleViews(null, Lifecycle.State.RESUMED) })
                reporter.close()
                trace.add("scenario_close")
            }
        } catch (failure: Throwable) { caught = failure }
        assertSame(original, caught)
        assertEquals(listOf("scenario_entered", "test_exit", "scenario_close"), trace)
        val json = schema(output.single())
        assertEquals("test_exit", json.getString("point"))
        assertEquals("fail", json.getString("outcome"))
        assertEquals("missing Activity cannot be reported as a successful view observation", "unavailable", json.getString("sample"))
        assertEquals("RESUMED", json.getString("activity_state"))
        val unobserved = dimensionKeys + coordinateKeys + setOf(
            "permissions_ready", "unlocked", "input_present", "input_nonblank", "input_visibility",
            "input_is_shown", "global_rect_available", "ask_present", "ask_visibility", "ask_enabled", "font_scale",
        )
        unobserved.forEach { assertTrue("$it must remain unobserved", json.isNull(it)) }
    }


    @Test fun actualActivityObservationUsesDefaultMainReporterWithoutIdleWaitFailure() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val intent = Intent(instrumentation.targetContext, VoiceInputActivity::class.java)
            .putExtra(VoiceInputActivity.EXTRA_LOCAL_QUESTION, true)
        ActivityScenario.launch<VoiceInputActivity>(intent).use { scenario ->
            val activity = AtomicReference<VoiceInputActivity?>()
            // Existing ActivityScenario fixture setup only. The diagnostic observer below must
            // use its actual default main dispatch and never call scenario.state/onActivity.
            scenario.onActivity { activity.set(it) }
            val output = mutableListOf<String>()
            val observedOnMain = AtomicBoolean(false)
            val reporter = VoiceRuntimeDiagnostics(sink = { output.add(it) })
            try {
                reporter.report(VoiceRuntimeDiagnostics.Point.review_wait, VoiceRuntimeDiagnostics.Outcome.unknown,
                    { VoiceRuntimeDiagnostics.Snapshot() }, {
                        observedOnMain.set(Looper.myLooper() == Looper.getMainLooper())
                        reporter.sampleViews(checkNotNull(activity.get()))
                    })
                assertTrue("actual observer must run on the platform main thread", observedOnMain.get())
                val json = schema(output.single())
                assertEquals("review_wait", json.getString("point"))
                assertEquals("unknown", json.getString("outcome"))
                assertEquals("actual Activity metadata must be available", "ok", json.getString("sample"))
                assertEquals("none", json.getString("diagnostic_error"))
                assertEquals("RESUMED", json.getString("activity_state"))
                assertTrue(json.getBoolean("input_present"))
                assertTrue(json.getBoolean("ask_present"))
                for (key in listOf("permissions_ready", "unlocked", "input_nonblank", "input_is_shown", "ask_enabled")) {
                    assertFalse("$key must be an actual observation", json.isNull(key))
                }
            } finally {
                reporter.close()
                activity.set(null)
            }
        }
    }

}
