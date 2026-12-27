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

    @Test fun prettyExportReassemblesAll64ClosedRecordsWithoutTruncation() {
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
        val rendered = ShellBackObservation.render(ShellBackObservation.PREFIX + original.toString())
        val lines = rendered.lines()
        assertTrue(lines.size > 64)
        assertTrue(lines.all { it.toByteArray(Charsets.UTF_8).size < 4096 })
        assertEquals(1, Regex(ShellBackObservation.PREFIX).findAll(rendered).count())
        val reassembled = lines.joinToString("\n").removePrefix(ShellBackObservation.PREFIX)
        assertClosedValuesEqual(original, JSONObject(reassembled))
        val oversized = JSONObject(original.toString()).put("invalidFixturePayload", "x".repeat(4096))
        try {
            ShellBackObservation.render(ShellBackObservation.PREFIX + oversized.toString())
            fail("Oversized physical lines must fail, never truncate")
        } catch (_: IllegalStateException) { /* Bound is enforced before println. */ }
    }

}
