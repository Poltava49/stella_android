package com.samantha.assistant

import android.app.Activity
import android.view.KeyEvent
import android.view.Window
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShellBackObservationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun main(action: () -> Unit) = instrumentation.runOnMainSync { action() }
    private fun delegate(handler: (java.lang.reflect.Method, Array<out Any?>) -> Any?): Window.Callback =
        Proxy.newProxyInstance(Window.Callback::class.java.classLoader, arrayOf(Window.Callback::class.java)) {
            _, method, args -> handler(method, args ?: emptyArray())
        } as Window.Callback
    private fun json(probe: ShellBackObservation) = JSONObject(probe.result())
    private fun rows(probe: ShellBackObservation) = json(probe).getJSONArray("records")

    @Test fun everyCallbackSignatureForwardsOnceArgumentsReturnsAndExceptionIdentity() {
        val methods = Window.Callback::class.java.methods.filter { it.declaringClass != Any::class.java }
        assertEquals("Review SDK additions explicitly", 25, methods.size)
        for (method in methods) {
            for (answer in listOf(false, true)) {
                val probe = ShellBackObservation()
                var calls = 0
                val args = method.parameterTypes.map { type ->
                    when {
                        type == java.lang.Boolean.TYPE -> answer
                        type == Integer.TYPE -> 3
                        type == KeyEvent::class.java -> KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK)
                        type.isInterface -> Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, _, _ -> null }
                        else -> null
                    }
                }.toTypedArray()
                val original = delegate { observed, forwarded ->
                    assertEquals(method, observed); calls++
                    assertEquals(args.size, forwarded.size)
                    args.indices.forEach { index ->
                        if (method.parameterTypes[index].isPrimitive) assertEquals(args[index], forwarded[index])
                        else assertSame(args[index], forwarded[index])
                    }
                    if (method.returnType == java.lang.Boolean.TYPE) answer else null
                }
                main {
                    val returned = method.invoke(probe.wrap(original, ShellBackObservation.Owner.SETTINGS), *args)
                    assertEquals(if (method.returnType == java.lang.Boolean.TYPE) answer else null, returned)
                }
                assertEquals(method.toString(), 1, calls)
                val failure = IllegalStateException("synthetic private payload")
                calls = 0
                val throwing = delegate { _, _ -> calls++; throw failure }
                main {
                    try {
                        method.invoke(probe.wrap(throwing, ShellBackObservation.Owner.SETTINGS), *args)
                        fail("Delegate exception must propagate")
                    } catch (error: InvocationTargetException) { assertSame(failure, error.targetException) }
                }
                assertEquals(1, calls)
                assertFalse(probe.result().contains("synthetic private payload"))
            }
        }
    }

    @Test fun backOnlyFocusIndependentClosedSchemaAndCap() {
        val probe = ShellBackObservation(clock = { 7L }, pid = { 123 })
        val callback = probe.wrap(delegate { method, _ -> if (method.returnType == java.lang.Boolean.TYPE) false else null },
            ShellBackObservation.Owner.SETTINGS)
        main {
            callback.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A))
            assertEquals(0, rows(probe).length())
            callback.onWindowFocusChanged(false)
            callback.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
            assertEquals(2, rows(probe).length())
            val focus = rows(probe).getJSONObject(0)
            assertFalse(focus.getBoolean("focused")); assertTrue(focus.isNull("resumed"))
            assertTrue(focus.isNull("stage")); assertTrue(focus.isNull("command"))
            assertEquals(setOf("seq", "elapsedRealtimeMs", "testPid", "kind", "activity", "stage", "resumed",
                "focused", "backAction", "command", "commandStatus"), focus.keys().asSequence().toSet())
            repeat(62) { callback.onWindowFocusChanged(true) }
            assertEquals("COMPLETE", json(probe).getString("status"))
            repeat(1000) { callback.onWindowFocusChanged(false) }
        }
        assertEquals(64, rows(probe).length())
        assertEquals(1, rows(probe).getJSONObject(0).getInt("seq"))
        assertFalse(rows(probe).getJSONObject(0).getBoolean("focused"))
        assertTrue(json(probe).getBoolean("overflow")); assertTrue(json(probe).getBoolean("dropped"))
        assertEquals("INCOMPLETE", json(probe).getString("status"))
        assertEquals(setOf("schemaVersion", "status", "overflow", "dropped", "observerError", "cleanupError", "records"),
            json(probe).keys().asSequence().toSet())
    }

    @Test fun asyncMarkersUseSourceTimeAndCloseNeverDrainsThem() {
        val queued = ArrayList<Runnable>()
        var time = 10L
        val probe = ShellBackObservation(post = { queued.add(it); true }, clock = { time-- }, pid = { 42 },
            await = { false })
        probe.command(1, ShellBackObservation.CommandStatus.REQUESTED)
        probe.command(1, ShellBackObservation.CommandStatus.RETURNED)
        assertEquals(0, rows(probe).length())
        main { queued.removeAt(0).run(); queued.removeAt(0).run() }
        assertEquals(10, rows(probe).getJSONObject(0).getLong("elapsedRealtimeMs").toInt())
        assertEquals(9, rows(probe).getJSONObject(1).getLong("elapsedRealtimeMs").toInt())
        assertTrue(rows(probe).getJSONObject(0).isNull("focused"))
        probe.command(2, ShellBackObservation.CommandStatus.REQUESTED)
        probe.command(2, ShellBackObservation.CommandStatus.THREW)
        val primary = AssertionError("body")
        var exports = 0
        probe.finish(primary) { exports++; assertTrue(it.startsWith(ShellBackObservation.PREFIX)) }
        main { queued.forEach { it.run() } }
        assertEquals(2, rows(probe).length()); assertTrue(json(probe).getBoolean("dropped"))
        assertEquals(1, exports); assertEquals(1, primary.suppressed.size)
    }

    @Test fun observerFailureStillDelegatesAndExportFailurePreservesPrimary() {
        val probe = ShellBackObservation(post = { false }, clock = { throw IllegalStateException("private") })
        var calls = 0
        main {
            val callback = probe.wrap(delegate { _, _ -> calls++; true }, ShellBackObservation.Owner.HOME)
            assertTrue(callback.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK)))
        }
        assertEquals(1, calls); assertTrue(json(probe).getBoolean("observerError"))
        val primary = AssertionError("primary")
        val exportFailure = IllegalStateException("export")
        probe.finish(primary) { throw exportFailure }
        assertSame(exportFailure, primary.suppressed.single())
        assertFalse(probe.result().contains("private"))
        val noPrimary = ShellBackObservation(post = { false })
        try { noPrimary.finish(null) {}; fail("Cleanup post failure cannot pass") }
        catch (_: AssertionError) { assertTrue(json(noPrimary).getBoolean("cleanupError")) }
        val throwingPost = ShellBackObservation(post = { throw IllegalStateException("post") })
        val postPrimary = AssertionError("body")
        throwingPost.finish(postPrimary) {}
        assertEquals(1, postPrimary.suppressed.size)
        assertTrue(json(throwingPost).getBoolean("cleanupError"))
    }

    @Test fun actualInstallationSnapshotAndOwnershipSafeRestore() {
        for (foreignReplacement in listOf(false, true)) {
            ActivityScenario.launch(HomeActivity::class.java).use { scenario ->
                val probe = ShellBackObservation()
                var activity: Activity? = null
                var original: Window.Callback? = null
                val foreign = delegate { method, _ -> if (method.returnType == java.lang.Boolean.TYPE) false else null }
                scenario.onActivity {
                    activity = it; original = it.window.callback
                    probe.snapshotReached()
                    assertNotSame(original, it.window.callback)
                    probe.snapshotReached() // Must not wrap our wrapper again.
                    assertEquals(ShellBackObservation.Owner.HOME, probe.owner(it))
                    assertEquals(ShellBackObservation.Owner.UNKNOWN, probe.owner(null))
                    assertEquals(ShellBackObservation.Owner.OTHER, probe.owner(Activity()))
                    if (foreignReplacement) it.window.callback = foreign
                }
                val primary = if (foreignReplacement) AssertionError("original body") else null
                probe.finish(primary) {}
                main {
                    assertSame(if (foreignReplacement) foreign else original, activity!!.window.callback)
                    if (foreignReplacement) activity!!.window.callback = original
                }
                assertEquals(foreignReplacement, json(probe).getBoolean("cleanupError"))
                val snapshot = rows(probe).getJSONObject(0)
                assertEquals("SNAPSHOT", snapshot.getString("kind"))
                assertTrue(snapshot.getBoolean("resumed")); assertFalse(snapshot.isNull("focused"))
                val count = rows(probe).length()
                main { probe.snapshotReached() }
                assertEquals(count, rows(probe).length())
            }
        }
    }
    @Test fun partialInstallAndRestoreExceptionRemainFailuresAndReleaseObserver() {
        for (failOn in listOf(1, 2)) {
            ActivityScenario.launch(HomeActivity::class.java).use { scenario ->
                var assignments = 0
                val probe = ShellBackObservation(setCallback = { window, callback ->
                    assignments++
                    if (failOn == 1) window.callback = callback
                    if (assignments == failOn) throw IllegalStateException("synthetic setter")
                    window.callback = callback
                })
                var activity: HomeActivity? = null
                var original: Window.Callback? = null
                scenario.onActivity {
                    activity = it; original = it.window.callback
                    probe.snapshotReached()
                }
                val primary = AssertionError("body")
                probe.finish(primary) {}
                assertEquals(1, primary.suppressed.size)
                assertTrue(json(probe).getBoolean(if (failOn == 1) "observerError" else "cleanupError"))
                main {
                    if (failOn == 1) assertSame(original, activity!!.window.callback)
                    activity!!.window.callback = original
                }
                assertEquals("INCOMPLETE", json(probe).getString("status"))
            }
        }
    }

    private fun assertClosedValuesEqual(expected: Any?, actual: Any?) {
        when (expected) {
            is JSONObject -> {
                assertTrue(actual is JSONObject)
                actual as JSONObject
                assertEquals(expected.keys().asSequence().toSet(), actual.keys().asSequence().toSet())
                expected.keys().forEach { key -> assertClosedValuesEqual(expected.get(key), actual.get(key)) }
            }
            is org.json.JSONArray -> {
                assertTrue(actual is org.json.JSONArray)
                actual as org.json.JSONArray
                assertEquals(expected.length(), actual.length())
                repeat(expected.length()) { assertClosedValuesEqual(expected.get(it), actual.get(it)) }
            }
            is Number -> {
                assertTrue(actual is Number)
                assertEquals(expected.toString(), actual.toString())
            }
            else -> assertEquals(expected, actual)
        }
    }

    @Test fun fileExportRoundTripsAll64ClosedRecordsWithoutTruncation() {
        val probe = ShellBackObservation(clock = { Long.MAX_VALUE }, pid = { Int.MAX_VALUE })
        val callback = probe.wrap(delegate { _, _ -> null }, ShellBackObservation.Owner.OTHER)
        main { repeat(64) { callback.onWindowFocusChanged(false) } }
        val original = json(probe)
        val records = original.getJSONArray("records")
        // Exercise every closed enum and nullable field, preserving kind-specific meanings.
        repeat(64) { index ->
            val row = records.getJSONObject(index)
            val kind = ShellBackObservation.Kind.values()[index % ShellBackObservation.Kind.values().size]
            row.put("kind", kind.name)
            row.put("activity", ShellBackObservation.Owner.values()[index % ShellBackObservation.Owner.values().size].name)
            row.put("elapsedRealtimeMs", if (index % 2 == 0) Long.MAX_VALUE else 0L)
            row.put("testPid", if (index % 2 == 0) Int.MAX_VALUE else 1)
            row.put("focused", JSONObject.NULL)
            when (kind) {
                ShellBackObservation.Kind.LIFECYCLE, ShellBackObservation.Kind.SNAPSHOT -> {
                    val stages = androidx.test.runner.lifecycle.Stage.values()
                    val stage = stages[(index / 6) % stages.size]
                    row.put("stage", stage.name).put("resumed", stage == androidx.test.runner.lifecycle.Stage.RESUMED)
                    if (kind == ShellBackObservation.Kind.SNAPSHOT) row.put("focused", index % 2 == 0)
                }
                ShellBackObservation.Kind.FOCUS -> row.put("focused", index % 2 == 0)
                ShellBackObservation.Kind.BACK_CALLBACK -> row.put("backAction",
                    ShellBackObservation.Action.values()[(index / 6) % ShellBackObservation.Action.values().size].name)
                ShellBackObservation.Kind.COMMAND_BEGIN, ShellBackObservation.Kind.COMMAND_END -> {
                    row.put("activity", "UNKNOWN").put("command", 1 + (index / 6) % 2)
                    row.put("commandStatus", if (kind == ShellBackObservation.Kind.COMMAND_BEGIN) "REQUESTED"
                        else if ((index / 6) % 2 == 0) "RETURNED" else "THREW")
                }
            }
        }
        val payload = ShellBackObservation.PREFIX + original.toString()
        var calls = 0
        ShellBackObservation.exportFile(payload) { command ->
            calls++
            assertEquals("mkdir -p /sdcard/Download/samantha-ui && rm -f ${ShellBackObservation.EXPORT_PATH} && " +
                "printf '%s' '$payload' > ${ShellBackObservation.EXPORT_PATH} && cat ${ShellBackObservation.EXPORT_PATH}", command)
            payload
        }
        assertEquals(1, calls)
        assertTrue(payload.toByteArray(Charsets.UTF_8).size <= 32768)
        assertClosedValuesEqual(original, JSONObject(payload.removePrefix(ShellBackObservation.PREFIX)))
    }
    private fun payload(count: Int): String {
        val probe = ShellBackObservation(clock = { Long.MAX_VALUE }, pid = { Int.MAX_VALUE })
        val callback = probe.wrap(delegate { _, _ -> null }, ShellBackObservation.Owner.UNKNOWN)
        main { repeat(count) { callback.onWindowFocusChanged(false) } }
        return ShellBackObservation.PREFIX + probe.result()
    }

    @Test fun fileSinkRejectsInvalidSchemaAndTransportBeforeShell() {
        val valid = payload(1)
        val prefix = ShellBackObservation.PREFIX
        fun mutated(change: (JSONObject) -> Unit): String {
            val json = JSONObject(valid.removePrefix(prefix)); change(json)
            return prefix + json.toString()
        }
        val invalid = mutableListOf(
            "", valid + "\n", valid + " ", valid + valid, "\uFEFF" + valid,
            valid + "'", valid + "\u0000", valid + "\u001F", valid + "\u007F", valid + "\u009F",
            valid + "\u00A0", valid + "А", prefix + JSONObject(valid.removePrefix(prefix)).toString(2),
            valid.replace("\"schemaVersion\":1", "\"schemaVersion\":1,\"schemaVersion\":1"),
            valid.replace("\"schemaVersion\":1", "\"schemaVersion\":1.0"),
            valid.replace(Long.MAX_VALUE.toString(), "9223372036854775808"),
            mutated { it.put("unknown", 1) }, mutated { it.remove("status") },
            mutated { it.put("schemaVersion", "1") }, mutated { it.put("overflow", "false") },
            mutated { it.put("status", "UNKNOWN") }, mutated { it.put("overflow", true) },
            mutated { it.put("records", JSONObject.NULL) },
        )
        val rowChanges: List<(JSONObject) -> Unit> = listOf(
            { it.put("unknown", 1) }, { it.remove("stage") }, { it.put("seq", 2) },
            { it.put("kind", "INVALID") }, { it.put("activity", "INVALID") },
            { it.put("focused", JSONObject.NULL) }, { it.put("focused", "false") },
            { it.put("testPid", 0) }, { it.put("testPid", Int.MAX_VALUE.toLong() + 1) },
            { it.put("testPid", "1") }, { it.put("elapsedRealtimeMs", -1) },
            { it.put("elapsedRealtimeMs", "9223372036854775808") },
            { it.put("stage", "RESUMED") }, { it.put("resumed", false) },
            { it.put("command", 1) }, { it.put("commandStatus", "REQUESTED") },
            { it.put("backAction", "DOWN") }, { it.put("activity", "\\u0027") },
            { it.put("activity", "\\u0410") },
        )
        rowChanges.forEach { change -> invalid.add(mutated { change(it.getJSONArray("records").getJSONObject(0)) }) }
        invalid.add(mutated {
            val rows = it.getJSONArray("records")
            repeat(64) { rows.put(JSONObject(rows.getJSONObject(0).toString()).put("seq", rows.length() + 1)) }
        })
        invalid.forEachIndexed { index, candidate ->
            var calls = 0
            try {
                ShellBackObservation.exportFile(candidate) { calls++; candidate }
                fail("Guard case $index accepted")
            } catch (error: AssertionError) {
                assertEquals("Guard case $index", "Invalid observation export", error.message)
            }
            assertEquals("Guard case $index", 0, calls)
        }
        ShellBackObservation.transportGuard("x".repeat(32768))
        try { ShellBackObservation.transportGuard("x".repeat(32769)); fail("Cap exceeded") }
        catch (_: IllegalArgumentException) { /* Transport guard is independently bounded. */ }
    }

    @Test fun exactReadbackOnlyAndExportFailuresPreservePrimary() {
        for (count in listOf(0, 1, 64)) {
            val valid = payload(count)
            var calls = 0
            ShellBackObservation.exportFile(valid) { calls++; valid }
            assertEquals(1, calls)
            for (badReadback in listOf("", ShellBackObservation.PREFIX, valid.dropLast(1), valid + "\n",
                valid + " ", valid + valid, "shell error", payload(if (count == 0) 1 else 0))) {
                calls = 0
                try {
                    ShellBackObservation.exportFile(valid) { calls++; badReadback }
                    fail("Mismatched readback accepted")
                } catch (_: IllegalStateException) { /* No retry or alternate sink. */ }
                assertEquals(1, calls)
            }
        }
        for (cleanupFails in listOf(false, true)) {
            val valid = payload(0)
            for (guardFails in listOf(false, true)) {
                val primary = AssertionError("body")
                val probe = ShellBackObservation(post = { if (cleanupFails) false else { it.run(); true } })
                var calls = 0
                try {
                    try { throw primary } finally {
                        probe.finish(primary) {
                            ShellBackObservation.exportFile(if (guardFails) "invalid" else valid) {
                                calls++; throw IllegalStateException("private shell text")
                            }
                        }
                    }
                } catch (caught: Throwable) { assertSame(primary, caught) }
                assertEquals(if (guardFails) 0 else 1, calls)
                assertEquals(1, primary.suppressed.size)
                assertFalse(primary.suppressed[0].toString().contains("private shell text"))
            }
        }
        val probe = ShellBackObservation(post = { it.run(); true })
        try {
            probe.finish(null) { ShellBackObservation.exportFile(payload(0)) { throw IllegalStateException("shell") } }
            fail("Export failure without primary accepted")
        } catch (error: AssertionError) { assertEquals("Observation export failed", error.message) }
    }

}
