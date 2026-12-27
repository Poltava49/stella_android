package com.samantha.assistant

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.KeyboardShortcutGroup
import android.view.KeyEvent
import android.view.Menu
import android.view.Window
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

/** Test-only observations. Callback receipt is neither shell delivery nor consumption evidence. */
internal class ShellBackObservation(
    private val post: (Runnable) -> Boolean = { Handler(Looper.getMainLooper()).post(it) },
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val pid: () -> Int = Process::myPid,
    private val await: (CountDownLatch) -> Boolean = { it.await(5, TimeUnit.SECONDS) },
    private val setCallback: (Window, Window.Callback) -> Unit = { window, callback -> window.callback = callback },
) {
    enum class Owner { HOME, SETTINGS, DIAGNOSTICS, UNKNOWN, OTHER }
    enum class Kind { LIFECYCLE, FOCUS, SNAPSHOT, BACK_CALLBACK, COMMAND_BEGIN, COMMAND_END }
    enum class Action { DOWN, UP, MULTIPLE, OTHER }
    enum class CommandStatus { REQUESTED, RETURNED, THREW }
    private data class Record(
        val elapsed: Long, val pid: Int, val kind: Kind, val owner: Owner,
        val stage: Stage? = null, val focused: Boolean? = null, val action: Action? = null,
        val command: Int? = null, val commandStatus: CommandStatus? = null,
    )
    private data class Installed(val window: Window, val original: Window.Callback, val wrapper: Window.Callback)
    private val lock = Any()
    private val records = ArrayList<Record>(64)
    private val windows = ArrayList<Installed>(3)
    private var closed = false
    private var pending = 0
    private var commands = 0
    private var overflow = false
    private var dropped = false
    private var observerError = false
    private var cleanupError = false
    private var listening = false
    private val monitor get() = ActivityLifecycleMonitorRegistry.getInstance()
    private val listener = ActivityLifecycleCallback { activity, stage ->
        observe { record(Kind.LIFECYCLE, owner(activity), stage = stage) }
    }

    internal fun owner(activity: Activity?): Owner = when (activity) {
        null -> Owner.UNKNOWN
        is HomeActivity -> Owner.HOME
        is SettingsActivity -> Owner.SETTINGS
        is MainActivity -> Owner.DIAGNOSTICS
        else -> Owner.OTHER
    }

    private fun observe(block: () -> Unit) {
        if (synchronized(lock) { closed }) return
        try { block() } catch (_: Throwable) { synchronized(lock) { observerError = true } }
    }

    private fun accept(record: Record) = synchronized(lock) {
        if (!closed) {
            if (records.size == 64) { overflow = true; dropped = true }
            else records.add(record)
        }
    }

    private fun record(kind: Kind, owner: Owner, stage: Stage? = null, focused: Boolean? = null,
        action: Action? = null) = accept(Record(clock(), pid(), kind, owner, stage, focused, action))

    /** Called only inside an existing navigation main-thread barrier. */
    fun snapshotReached() = observe {
        if (!listening) { listening = true; monitor.addLifecycleCallback(listener) }
        val reached = Stage.values().filter { it != Stage.PRE_ON_CREATE && it != Stage.DESTROYED }
            .flatMap { monitor.getActivitiesInStage(it) }.distinct()
        for (activity in reached) {
            if (owner(activity) !in setOf(Owner.HOME, Owner.SETTINGS, Owner.DIAGNOSTICS)) continue
            val window = activity.window
            if (windows.none { it.window === window }) {
                if (windows.size == 3) { synchronized(lock) { observerError = true }; continue }
                val original = checkNotNull(window.callback)
                val wrapper = wrap(original, owner(activity))
                // Register ownership before installation, so partial installation is recoverable.
                windows.add(Installed(window, original, wrapper))
                setCallback(window, wrapper)
            }
            record(Kind.SNAPSHOT, owner(activity), monitor.getLifecycleStageOf(activity), activity.hasWindowFocus())
        }
    }

    internal fun wrap(delegate: Window.Callback, owner: Owner): Window.Callback = object : Window.Callback by delegate {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) observe {
                val action = when (event.action) {
                    KeyEvent.ACTION_DOWN -> Action.DOWN
                    KeyEvent.ACTION_UP -> Action.UP
                    KeyEvent.ACTION_MULTIPLE -> Action.MULTIPLE
                    else -> Action.OTHER
                }
                record(Kind.BACK_CALLBACK, owner, action = action)
            }
            return delegate.dispatchKeyEvent(event)
        }
        // Kotlin interface delegation omits Java default methods; forward both explicitly.
        override fun onPointerCaptureChanged(hasCapture: Boolean) {
            delegate.onPointerCaptureChanged(hasCapture)
        }
        override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>?, menu: Menu?, deviceId: Int) {
            delegate.onProvideKeyboardShortcuts(data, menu, deviceId)
        }
        override fun onWindowFocusChanged(hasFocus: Boolean) {
            observe { record(Kind.FOCUS, owner, focused = hasFocus) }
            delegate.onWindowFocusChanged(hasFocus)
        }
    }

    fun command(index: Int, status: CommandStatus) = observe {
        require(index in 1..2)
        val r = Record(clock(), pid(), if (status == CommandStatus.REQUESTED) Kind.COMMAND_BEGIN else Kind.COMMAND_END,
            Owner.UNKNOWN, command = index, commandStatus = status)
        synchronized(lock) {
            if (closed || commands == 4) { dropped = true; return@observe }
            commands++; pending++
        }
        val accepted = post(Runnable {
            synchronized(lock) { pending--; if (closed) return@Runnable; accept(r) }
        })
        if (!accepted) synchronized(lock) { pending--; dropped = true }
    }

    internal fun result(): String = synchronized(lock) {
        val rows = JSONArray()
        records.forEachIndexed { index, r ->
            rows.put(JSONObject().put("seq", index + 1).put("elapsedRealtimeMs", r.elapsed).put("testPid", r.pid)
                .put("kind", r.kind.name).put("activity", r.owner.name).put("stage", r.stage?.name ?: JSONObject.NULL)
                .put("resumed", r.stage?.let { it == Stage.RESUMED } ?: JSONObject.NULL)
                .put("focused", r.focused ?: JSONObject.NULL).put("backAction", r.action?.name ?: JSONObject.NULL)
                .put("command", r.command ?: JSONObject.NULL).put("commandStatus", r.commandStatus?.name ?: JSONObject.NULL))
        }
        JSONObject().put("schemaVersion", 1).put("status", if (overflow || dropped || observerError || cleanupError) "INCOMPLETE" else "COMPLETE")
            .put("overflow", overflow).put("dropped", dropped).put("observerError", observerError)
            .put("cleanupError", cleanupError).put("records", rows).toString()
    }

    /** Only after the body outcome; never used to drain command markers. */
    fun finish(primary: Throwable?, export: (String) -> Unit) {
        synchronized(lock) { if (closed) return; closed = true; if (pending != 0) dropped = true }
        var failure: Throwable? = null
        try {
            val done = CountDownLatch(1)
            val accepted = post(Runnable {
                try {
                    if (listening) {
                        try { monitor.removeLifecycleCallback(listener) }
                        catch (_: Throwable) { synchronized(lock) { cleanupError = true } }
                        finally { listening = false }
                    }
                    windows.forEach { installed ->
                        try {
                            if (installed.window.callback === installed.wrapper) setCallback(installed.window, installed.original)
                            else synchronized(lock) { cleanupError = true }
                        } catch (_: Throwable) { synchronized(lock) { cleanupError = true } }
                    }
                } catch (_: Throwable) { synchronized(lock) { cleanupError = true } }
                finally { windows.clear(); done.countDown() }
            })
            if (!accepted || !await(done)) synchronized(lock) { cleanupError = true }
        } catch (_: Throwable) { synchronized(lock) { cleanupError = true } }
        try { export(PREFIX + result()) } catch (error: Throwable) { failure = error }
        synchronized(lock) {
            if ((observerError || cleanupError) && failure == null) failure = AssertionError("Shell observation failed")
        }
        failure?.let { if (primary != null) primary.addSuppressed(it) else throw it }
    }

    companion object {
        const val PREFIX = "SHELL_BACK_OBSERVATION_V1 "
        internal const val EXPORT_PATH = "/sdcard/Download/samantha-ui/shell-back-observation-v1.txt"

        internal fun transportGuard(line: String) {
            require(line.toByteArray(Charsets.UTF_8).size <= 32768) { "Invalid observation export" }
            require(line.all { it.code in 32..126 && it != '\'' }) { "Invalid observation export" }
        }

        /** Only called by finish's sink, after the body outcome and cleanup attempt. */
        internal fun exportFile(line: String, shell: (String) -> String) {
            try {
                transportGuard(line)
                require(line.startsWith(PREFIX))
                val raw = line.removePrefix(PREFIX)
                val summary = JSONObject(raw)
                // Reject duplicate keys, alternate spellings, trailing data and noncompact input.
                require(summary.toString() == raw)
                validateSummary(summary)
            } catch (_: Exception) { throw AssertionError("Invalid observation export") }
            val command = "mkdir -p /sdcard/Download/samantha-ui && rm -f $EXPORT_PATH && " +
                "printf '%s' '$line' > $EXPORT_PATH && cat $EXPORT_PATH"
            val readback = try { shell(command) }
                catch (_: Exception) { throw AssertionError("Observation export failed") }
            check(readback == line && readback.toByteArray(Charsets.UTF_8).contentEquals(line.toByteArray(Charsets.UTF_8))) {
                "Observation export readback mismatch"
            }
        }

        private fun keys(value: JSONObject, expected: Set<String>) {
            require(value.keys().asSequence().toSet() == expected)
        }
        private fun integer(value: Any, min: Long, max: Long): Long {
            require(value is Int || value is Long)
            val number = (value as Number).toLong()
            require(number in min..max)
            return number
        }
        private fun validateSummary(summary: JSONObject) {
            keys(summary, setOf("schemaVersion", "status", "overflow", "dropped", "observerError", "cleanupError", "records"))
            integer(summary.get("schemaVersion"), 1, 1)
            val flags = listOf("overflow", "dropped", "observerError", "cleanupError").map {
                val value = summary.get(it); require(value is Boolean); value
            }
            require(!flags[0] || flags[1])
            require(summary.get("status") == if (flags.any { it }) "INCOMPLETE" else "COMPLETE")
            val rows = summary.get("records") as? JSONArray ?: error("Invalid schema")
            require(rows.length() <= 64)
            repeat(rows.length()) { index ->
                val row = rows.get(index) as? JSONObject ?: error("Invalid schema")
                keys(row, setOf("seq", "elapsedRealtimeMs", "testPid", "kind", "activity", "stage", "resumed", "focused", "backAction", "command", "commandStatus"))
                integer(row.get("seq"), (index + 1).toLong(), (index + 1).toLong())
                integer(row.get("elapsedRealtimeMs"), 0, Long.MAX_VALUE)
                integer(row.get("testPid"), 1, Int.MAX_VALUE.toLong())
                val kind = Kind.valueOf(row.get("kind") as String)
                Owner.valueOf(row.get("activity") as String)
                val lifecycle = kind == Kind.LIFECYCLE || kind == Kind.SNAPSHOT
                val stage = if (row.isNull("stage")) null else Stage.valueOf(row.get("stage") as String)
                require(lifecycle || stage == null)
                require(if (stage == null) row.isNull("resumed") else row.get("resumed") == (stage == Stage.RESUMED))
                if (kind == Kind.FOCUS || kind == Kind.SNAPSHOT) require(row.get("focused") is Boolean)
                else require(row.isNull("focused"))
                if (kind == Kind.BACK_CALLBACK) Action.valueOf(row.get("backAction") as String)
                else require(row.isNull("backAction"))
                if (kind == Kind.COMMAND_BEGIN || kind == Kind.COMMAND_END) {
                    require(row.get("activity") == "UNKNOWN")
                    integer(row.get("command"), 1, 2)
                    val status = CommandStatus.valueOf(row.get("commandStatus") as String)
                    require(if (kind == Kind.COMMAND_BEGIN) status == CommandStatus.REQUESTED
                        else status == CommandStatus.RETURNED || status == CommandStatus.THREW)
                } else require(row.isNull("command") && row.isNull("commandStatus"))
            }
        }
    }
}
