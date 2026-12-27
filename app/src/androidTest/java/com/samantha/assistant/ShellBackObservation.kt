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

        /** JSON whitespace keeps a single logical export below each physical log-line limit. */
        internal fun render(line: String): String {
            require(line.startsWith(PREFIX))
            val rendered = PREFIX + JSONObject(line.removePrefix(PREFIX)).toString(2)
            check(rendered.lineSequence().all { it.toByteArray(Charsets.UTF_8).size < 4096 }) {
                "Shell observation line exceeds export bound"
            }
            return rendered
        }
    }
}
