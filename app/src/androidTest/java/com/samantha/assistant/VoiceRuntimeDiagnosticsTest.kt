package com.samantha.assistant

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VoiceRuntimeDiagnosticsTest {
    @Test fun boundedTypedFieldsNeverIncludePrivateValues() {
        val reporter = VoiceRuntimeDiagnostics(clock = { 0 })
        val json = JSONObject(reporter.format(VoiceRuntimeDiagnostics.Snapshot(
            callback_entered = 1001, callback_exited = -1, input_width = 16385,
            input_height = 16384, global_left = -65537, font_scale = Double.NaN,
        ), VoiceRuntimeDiagnostics.Point.review_wait, VoiceRuntimeDiagnostics.Outcome.fail))
        assertEquals(1000, json.getInt("callback_entered"))
        assertEquals(0, json.getInt("callback_exited"))
        assertTrue(json.isNull("input_width")); assertTrue(json.isNull("global_left"))
        assertTrue(json.isNull("font_scale")); assertEquals(16384, json.getInt("input_height"))
        assertEquals("partial", json.getString("sample"))
        assertFalse(json.has("text")); assertFalse(json.has("token"))
        assertTrue(json.toString().toByteArray().size <= 2048)
    }

    @Test fun timedOutMainTaskCannotReadAfterCancellation() {
        val output = mutableListOf<String>()
        var pending: Runnable? = null
        var reads = 0
        val reporter = VoiceRuntimeDiagnostics(clock = { 0 }, sink = { output.add(it) },
            dispatch = { pending = it; true }, remove = {}, await = { _, budget -> assertEquals(2000L, budget); false })
        reporter.report(VoiceRuntimeDiagnostics.Point.review_wait, VoiceRuntimeDiagnostics.Outcome.fail,
            { VoiceRuntimeDiagnostics.Snapshot(session_present = true) }, { reads++; VoiceRuntimeDiagnostics.Snapshot() })
        reporter.close(); checkNotNull(pending).run()
        assertEquals(0, reads)
        val json = JSONObject(output.single())
        assertEquals("timeout", json.getString("sample"))
        assertTrue(json.getBoolean("session_present")); assertTrue(json.isNull("input_present"))
        assertEquals("fail", json.getString("outcome"))
    }

    @Test fun reporterFailurePreservesOriginalAssertionIdentityAndFinallyPoint() {
        val original = AssertionError("synthetic-original")
        var caught: Throwable? = null
        val trace = mutableListOf<String>()
        val reporter = VoiceRuntimeDiagnostics(clock = { 0 }, sink = { trace.add(JSONObject(it).getString("point")); error("synthetic-sink") })
        try {
            try {
                reporter.report(VoiceRuntimeDiagnostics.Point.review_wait, VoiceRuntimeDiagnostics.Outcome.fail,
                    { VoiceRuntimeDiagnostics.Snapshot(input_nonblank = true) })
                throw original
            } finally {
                reporter.report(VoiceRuntimeDiagnostics.Point.test_exit, VoiceRuntimeDiagnostics.Outcome.fail,
                    { throw IllegalStateException("synthetic-private-message") })
                trace.add("close"); reporter.close()
            }
        } catch (failure: Throwable) { caught = failure }
        assertSame(original, caught)
        assertEquals(listOf("review_wait", "test_exit", "close"), trace)
    }

    @Test fun viewFailureAndRecordCapAreBounded() {
        val output = mutableListOf<String>()
        val reporter = VoiceRuntimeDiagnostics(clock = { 0 }, sink = { output.add(it) },
            dispatch = { it.run(); true }, remove = {}, await = { _, _ -> true })
        repeat(5) {
            reporter.report(VoiceRuntimeDiagnostics.Point.test_exit, VoiceRuntimeDiagnostics.Outcome.unknown,
                { VoiceRuntimeDiagnostics.Snapshot() }, { error("synthetic-secret") })
        }
        assertEquals(3, output.size)
        assertTrue(output.sumOf { it.toByteArray().size } <= 6144)
        output.forEach {
            assertFalse(it.contains("synthetic-secret"))
            assertEquals("read_failed", JSONObject(it).getString("diagnostic_error"))
        }
    }

    @Test fun completedMainObservationKeepsOriginalFalseOutcome() {
        val output = mutableListOf<String>()
        val reporter = VoiceRuntimeDiagnostics(clock = { 0 }, sink = { output.add(it) },
            dispatch = { it.run(); true }, remove = {}, await = { _, _ -> true })
        reporter.report(VoiceRuntimeDiagnostics.Point.review_wait, VoiceRuntimeDiagnostics.Outcome.fail,
            { VoiceRuntimeDiagnostics.Snapshot(callback_entered = 1, callback_exited = 1) },
            { VoiceRuntimeDiagnostics.Snapshot(input_nonblank = true) })
        val json = JSONObject(output.single())
        assertTrue(json.getBoolean("input_nonblank"))
        assertEquals("fail", json.getString("outcome"))
        assertEquals(1, json.getInt("callback_entered"))
    }
    @Test fun failedConstructorClockIsNotRetriedAndEmitsClosedFallback() {
        var calls = 0
        val output = mutableListOf<String>()
        val reporter = VoiceRuntimeDiagnostics(clock = { calls++; error("synthetic-private-clock") },
            sink = { output.add(it) })
        reporter.report(VoiceRuntimeDiagnostics.Point.setup, VoiceRuntimeDiagnostics.Outcome.unknown,
            { VoiceRuntimeDiagnostics.Snapshot() })
        assertEquals(1, calls)
        assertEquals(1, output.size)
        val json = JSONObject(output.single())
        assertEquals("unavailable", json.getString("sample"))
        assertEquals("read_failed", json.getString("diagnostic_error"))
        assertEquals("setup", json.getString("point"))
        assertEquals("unknown", json.getString("outcome"))
        assertTrue(json.isNull("input_nonblank"))
        assertFalse(output.single().contains("synthetic-private-clock"))
    }

    @Test fun laterClockFailureDoesNotRetryFormatterOrSink() {
        var calls = 0
        var writes = 0
        var encoded: String? = null
        val reporter = VoiceRuntimeDiagnostics(clock = {
            calls++
            if (calls == 1) 0L else error("synthetic-private-clock")
        }, sink = { writes++; encoded = it; error("synthetic-private-sink") })
        reporter.report(VoiceRuntimeDiagnostics.Point.review_wait, VoiceRuntimeDiagnostics.Outcome.fail,
            { VoiceRuntimeDiagnostics.Snapshot(session_present = true) })
        assertEquals(2, calls)
        assertEquals(1, writes)
        val json = JSONObject(checkNotNull(encoded))
        assertEquals("fail", json.getString("outcome"))
        assertTrue(json.getBoolean("session_present"))
        assertEquals("unavailable", json.getString("sample"))
        assertEquals("read_failed", json.getString("diagnostic_error"))
    }

    @Test fun missingActivityIsUnavailableAndRetainsKnownLifecycle() {
        val output = mutableListOf<String>()
        val reporter = VoiceRuntimeDiagnostics(clock = { 0 }, sink = { output.add(it) },
            dispatch = { it.run(); true }, remove = {}, await = { _, _ -> true })
        reporter.report(VoiceRuntimeDiagnostics.Point.review_wait, VoiceRuntimeDiagnostics.Outcome.fail,
            { VoiceRuntimeDiagnostics.Snapshot(session_present = true) },
            { reporter.sampleViews(null, androidx.lifecycle.Lifecycle.State.RESUMED) })
        val json = JSONObject(output.single())
        assertEquals("unavailable", json.getString("sample"))
        assertEquals("main_unavailable", json.getString("diagnostic_error"))
        assertEquals("RESUMED", json.getString("activity_state"))
        assertEquals("fail", json.getString("outcome"))
        assertTrue(json.getBoolean("session_present"))
        assertTrue(json.isNull("input_present"))
        assertTrue(json.isNull("input_nonblank"))
        assertFalse(json.has("view_observer_available"))
    }

    @Test fun allMonitorStagesMapToClosedLifecycleStates() {
        val reporter = VoiceRuntimeDiagnostics(clock = { 0 })
        val expected = mapOf(
            androidx.test.runner.lifecycle.Stage.PRE_ON_CREATE to androidx.lifecycle.Lifecycle.State.INITIALIZED,
            androidx.test.runner.lifecycle.Stage.CREATED to androidx.lifecycle.Lifecycle.State.CREATED,
            androidx.test.runner.lifecycle.Stage.STARTED to androidx.lifecycle.Lifecycle.State.STARTED,
            androidx.test.runner.lifecycle.Stage.RESUMED to androidx.lifecycle.Lifecycle.State.RESUMED,
            androidx.test.runner.lifecycle.Stage.PAUSED to androidx.lifecycle.Lifecycle.State.STARTED,
            androidx.test.runner.lifecycle.Stage.STOPPED to androidx.lifecycle.Lifecycle.State.CREATED,
            androidx.test.runner.lifecycle.Stage.RESTARTED to androidx.lifecycle.Lifecycle.State.CREATED,
            androidx.test.runner.lifecycle.Stage.DESTROYED to androidx.lifecycle.Lifecycle.State.DESTROYED,
        )
        assertEquals(androidx.test.runner.lifecycle.Stage.values().toSet(), expected.keys)
        expected.forEach { (stage, state) -> assertEquals(state, reporter.lifecycleState(stage)) }
    }

}
