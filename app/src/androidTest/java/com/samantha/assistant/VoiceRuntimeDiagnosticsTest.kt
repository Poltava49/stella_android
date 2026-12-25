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
}
