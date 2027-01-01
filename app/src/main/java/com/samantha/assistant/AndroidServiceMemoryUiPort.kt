package com.samantha.assistant

import android.app.Activity
import android.os.Looper
import android.os.Handler
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.samantha.core.FullSpeechSession
import com.samantha.core.MemoryCommandResult
import com.samantha.core.MemoryNote
import java.util.IdentityHashMap

/** Transient views in an already-visible actual host. Never launches any Activity. */
internal class AndroidServiceMemoryUiPort(private val adapter: AndroidServiceMemoryAdapter,
    private val observer: ServiceMemoryObserver) : ServiceMemoryUiPort {
    private class Host(val activity: Activity, val layout: LinearLayout) {
        @Volatile var live = true
        var controls: FullSpeechControls? = null
    }
    private class Ui(val registration: ServiceVoiceRegistration, val request: ServiceMemoryRequest, val host: Host) {
        @Volatile var executed = false
        @Volatile var result: ServiceMemoryResult? = null
        @Volatile var selected: Selection? = null
        @Volatile var live = true
    }
    private class Selection(val ui: Ui, val result: ServiceMemoryResult, val note: MemoryNote) : ServiceMemorySelection
    private class Action(val ui: Ui, val decision: ServiceMemoryUiDecision, val selected: Selection?) : ServiceMemoryUiAction
    private class ActionRead(override val decision: ServiceMemoryUiDecision,
        override val selection: ServiceMemorySelection?) : ServiceMemoryUiRead
    private class Output(override val session: FullSpeechSession,
        override val cleanup: FullSpeechCleanupResult) : ServiceVoiceOutputResult
    private class ReadCleanup(override val output: ServiceVoiceOutputResult?,
        override val cleanup: ServiceVoiceIoSettlement) : ServiceMemoryReadCleanup
    private class Read(val registration: ServiceVoiceRegistration, val selection: Selection,
        val access: ServiceMemoryReadAccess, val controls: FullSpeechControls) {
        @Volatile var live = true
        var startAttempted = false
        var terminal = false
        var dismissed = false
        var returned = false
        var session: FullSpeechSession? = null
        var pending: FullSpeechSession? = null
        var recovered: FullSpeechCleanupResult? = null
        var notified = false
        var taken = false
    }
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var host: Host? = null
    private val refresh = object : Runnable {
        override fun run() {
            val h = host ?: return
            if (!h.live) return
            val stale = synchronized(lock) { ui.values.filter { it.host === h && it.live &&
                it.result?.let { result -> !adapter.ownsResult(result) } == true } }
            stale.forEach { record ->
                emit(record, ServiceMemoryUiDecision.CANCEL)
                record.live = false; record.selected = null
                record.host.controls?.onPause(); record.host.layout.removeAllViews()
            }
            main.postDelayed(this, 100L)
        }
    }
    private val lock = Any()
    private val ui = IdentityHashMap<ServiceVoiceRegistration, Ui>()
    private val actions = IdentityHashMap<ServiceMemoryUiAction, Action>()
    private val reads = IdentityHashMap<ServiceVoiceRegistration, Read>()
    internal fun isAttachedTo(activity: Activity): Boolean = host?.let { it.activity === activity && it.live } == true
    internal fun attachVisible(activity: Activity, layout: LinearLayout) {
        check(Looper.myLooper() === Looper.getMainLooper())
        val old = host
        if (old?.activity === activity && old.layout === layout && old.live) return
        if (old != null) detachVisible(old.activity)
        layout.isSaveEnabled = false
        layout.importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        host = Host(activity, layout)
        main.removeCallbacks(refresh); main.post(refresh)
    }
    internal fun detachVisible(activity: Activity) {
        val h = host?.takeIf { it.activity === activity } ?: return
        h.live = false
        main.removeCallbacks(refresh)
        val registrations = synchronized(lock) { ui.values.filter { it.host === h }.map { it.registration } +
            reads.values.filter { it.selection.ui.host === h }.map { it.registration } }
        registrations.forEach(::stop)
        h.layout.removeAllViews(); h.controls?.onPause(); host = null
    }
    internal fun back(activity: Activity): Boolean {
        val record = synchronized(lock) { ui.values.firstOrNull { it.host.activity === activity && current(it) } } ?: return false
        emit(record, ServiceMemoryUiDecision.CANCEL)
        return true
    }
    internal fun focusChanged(activity: Activity, focused: Boolean) {
        host?.takeIf { it.activity === activity }?.controls?.onFocusChanged(focused)
    }
    private fun current(record: Ui): Boolean = record.live && record.host === host && record.host.live &&
        !record.host.activity.isFinishing && !record.host.activity.isDestroyed
    override fun present(registration: ServiceVoiceRegistration, request: ServiceMemoryRequest) {
        check(Looper.myLooper() === Looper.getMainLooper())
        val h = host ?: return
        val argument = request.readArgument() ?: return
        val record = Ui(registration, request, h)
        if (!synchronized(lock) { if (ui.containsKey(registration)) false else { ui[registration] = record; true } }) return
        if (!current(record)) return
        h.activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        h.layout.removeAllViews()
        h.layout.addView(UiStyle.text(TextView(h.activity).apply {
            id = R.id.voice_command_argument; text = argument; isSaveEnabled = false
        }, 18f))
        h.layout.addView(button(record, if (request.operation == ServiceMemoryOperation.SAVE)
            R.string.voice_command_save else R.string.voice_command_search) {
            if (!record.executed) emit(record, ServiceMemoryUiDecision.EXECUTE)
        }.apply { id = R.id.voice_command_confirm })
        h.layout.addView(button(record, R.string.memory_cancel) { emit(record, ServiceMemoryUiDecision.CANCEL) })
    }
    private fun button(record: Ui, label: Int, action: () -> Unit) = UiStyle.button(Button(record.host.activity).apply {
        setText(label); isSaveEnabled = false; isAllCaps = false
        setOnClickListener { if (current(record) && !FullSpeechConfirmation.blocksUserActions(record.host.activity)) action() }
    })
    private fun emit(record: Ui, decision: ServiceMemoryUiDecision, selected: Selection? = null) {
        if (!current(record) || record.request.readArgument() == null) return
        val action = Action(record, decision, selected)
        synchronized(lock) { actions[action] = action }
        observer.uiAction(record.registration, action)
    }
    override fun takeAction(registration: ServiceVoiceRegistration, action: ServiceMemoryUiAction): ServiceMemoryUiRead? = synchronized(lock) {
        val own = actions[action] ?: return null
        val record = ui[registration] ?: return null
        if (own !== action || own.ui !== record || !current(record)) return null
        if (own.decision == ServiceMemoryUiDecision.EXECUTE) {
            if (record.executed || record.result != null) return null
            record.executed = true
        }
        if (own.decision == ServiceMemoryUiDecision.SELECT_NOTE &&
            (own.selected == null || record.selected !== own.selected || record.result !== own.selected.result)) return null
        actions.remove(action)
        ActionRead(own.decision, own.selected)
    }
    override fun showResult(registration: ServiceVoiceRegistration, result: ServiceMemoryResult) {
        check(Looper.myLooper() === Looper.getMainLooper())
        val record = synchronized(lock) { ui[registration] } ?: return
        if (!current(record) || !record.executed || !adapter.ownsResult(result) || record.request.readArgument() == null || !adapter.ownsResult(result)) return
        record.host.controls?.onPause()
        record.selected = null; record.result = result
        val layout = record.host.layout
        layout.removeAllViews()
        when (val actual = result.result) {
            is MemoryCommandResult.Results -> actual.notes.forEach { note ->
                layout.addView(UiStyle.button(Button(record.host.activity).apply {
                    text = note.text; isSaveEnabled = false; isAllCaps = false
                    setOnClickListener {
                        if (current(record) && record.result === result && adapter.ownsResult(result) &&
                            !FullSpeechConfirmation.blocksUserActions(record.host.activity)) {
                            record.host.controls?.clear()
                            val selection = Selection(record, result, note.copy())
                            record.selected = selection
                            emit(record, ServiceMemoryUiDecision.SELECT_NOTE, selection)
                        }
                    }
                }))
            }
            else -> layout.addView(UiStyle.text(TextView(record.host.activity).apply {
                isSaveEnabled = false
                setText(when (actual) {
                    MemoryCommandResult.Saved -> R.string.voice_command_saved
                    MemoryCommandResult.Unknown -> R.string.voice_command_unknown
                    else -> R.string.memory_storage_error
                })
            }))
        }
        layout.addView(button(record, R.string.memory_cancel) { emit(record, ServiceMemoryUiDecision.CANCEL) })
    }
    override fun readSelection(registration: ServiceVoiceRegistration): ServiceMemorySelection? = synchronized(lock) {
        val record = ui[registration] ?: return null
        record.selected?.takeIf { current(record) && record.result === it.result && adapter.ownsResult(it.result) }
    }
    override fun offerRead(registration: ServiceVoiceRegistration, selection: ServiceMemorySelection, access: ServiceMemoryReadAccess) {
        check(Looper.myLooper() === Looper.getMainLooper())
        val own = selection as? Selection ?: return
        val record = synchronized(lock) { ui[own.ui.registration]?.takeIf { it === own.ui && it.selected === own } } ?: return
        if (!current(record) || readSelection(record.registration) !== own || !access.isCurrent() || access.mode.registration !== registration) return
        val controls = FullSpeechControls(record.host.activity, record.host.layout, "memory",
            cachedSourceAccess = { current(record) && record.selected === own && record.result === own.result && adapter.ownsResult(own.result) },
            additionalAccess = { access.isCurrent() })
        val read = Read(registration, own, access, controls)
        if (!synchronized(lock) { if (reads.containsKey(registration)) false else { reads[registration] = read; true } }) return
        record.host.controls = controls
        val binding = ReadBinding(read)
        controls.onResume()
        controls.offerMemory(binding, own, own.note.text)
    }
    private inner class ReadBinding(private val read: Read) : ServiceMemoryReadBinding {
        private val registration get() = read.registration
        private val own get() = read.selection
        private val record get() = own.ui
        private val access get() = read.access
        private val controls get() = read.controls
        override fun dismissed() { this@AndroidServiceMemoryUiPort.dismissed(read) }
        override fun confirmed(consent: ServiceMemoryReadConsent) {
            if (read.terminal || read.startAttempted || !read.live || !current(record) || readSelection(record.registration) !== own || !access.isCurrent()) return
            var session: FullSpeechSession? = null
            try {
                synchronized(lock) { read.startAttempted = true }
                session = controls.startMemoryRead(consent, object : FullSpeechCommitHook {
                    override fun beforeSpeak(session: FullSpeechSession, chunk: String, utteranceId: String): Boolean =
                        synchronized(lock) { read.returned && read.session === session && reads[registration] === read && read.live } &&
                            readSelection(record.registration) === own && access.isCurrent() && access.beforeSpeak(session, chunk, utteranceId)
                }, FullSpeechCleanupObserver { actual -> arrived(read, actual) }, access.mode)
            } finally {
                val pending = synchronized(lock) { read.returned = true; read.session = session; read.pending.also { read.pending = null } }
                if (pending != null) arrived(read, pending)
                if (session == null && synchronized(lock) { !read.notified && read.pending == null }) {
                    synchronized(lock) { read.terminal = true; read.live = false; read.notified = true }
                    observer.readSettled(registration)
                }
            }
            if (!read.live && session != null) controls.coordinator.cancel(session.token)
        }
    }

    private fun dismissed(read: Read) {
        val notify = synchronized(lock) {
            if (reads[read.registration] !== read || read.terminal || read.taken) false
            else {
                read.dismissed = true; read.live = false
                if (!read.startAttempted) { read.terminal = true; read.notified = true; true } else false
            }
        }
        if (notify) observer.readSettled(read.registration)
    }
    private fun arrived(read: Read, session: FullSpeechSession) {
        val recover = synchronized(lock) { read.returned && read.session == null && !read.notified }
        if (recover) {
            val result = read.controls.coordinator.takeCleanupResult(session) ?: return
            synchronized(lock) { if (read.session == null) { read.session = session; read.recovered = result } }
        }
        val notify = synchronized(lock) {
            if (reads[read.registration] !== read || read.notified) false
            else if (!read.returned) { if (read.pending == null) read.pending = session; false }
            else if (read.session === session) { read.terminal = true; read.notified = true; true } else false
        }
        if (notify) observer.readSettled(read.registration)
    }
    override fun readMode(registration: ServiceVoiceRegistration): ServiceVoiceOutputModeObservation? {
        val read = synchronized(lock) { reads[registration]?.takeIf { it.returned && it.live && !it.taken && !it.notified } } ?: return null
        val session = synchronized(lock) { read.session } ?: return null
        val mode = read.controls.coordinator.readServiceMode(session) ?: return null
        return mode.takeIf { it.session === session && it.registration === registration && it.selection === read.access.mode.selection }
    }
    override fun takeReadCleanup(registration: ServiceVoiceRegistration): ServiceMemoryReadCleanup? {
        val read = synchronized(lock) { reads[registration]?.takeIf { it.notified && !it.taken && it.terminal } } ?: return null
        val session = synchronized(lock) { read.session }
        val actualCleared = session == null && !FullSpeechConfirmation.blocksUserActions(read.selection.ui.host.activity) &&
            read.controls.coordinator.currentToken == null
        if (session == null) return synchronized(lock) {
            if (reads[registration] !== read || read.taken) return null
            read.taken = true
            val known = !read.startAttempted && read.dismissed && actualCleared
            if (known) reads.remove(registration)
            ReadCleanup(null, if (known) ServiceVoiceIoSettlement.SETTLED else ServiceVoiceIoSettlement.UNKNOWN)
        }
        val actual = read.recovered ?: read.controls.coordinator.takeCleanupResult(session) ?: return null
        return synchronized(lock) {
            if (reads[registration] !== read || read.taken || read.session !== session) return null
            read.taken = true
            if (actual.known) reads.remove(registration)
            ReadCleanup(Output(session, actual), if (actual.known) ServiceVoiceIoSettlement.SETTLED else ServiceVoiceIoSettlement.UNKNOWN)
        }
    }
    override fun stop(registration: ServiceVoiceRegistration) {
        val pair = synchronized(lock) {
            ui[registration]?.let { it.live = false; it.selected = null }
            actions.entries.removeAll { it.value.ui.registration === registration }
            reads[registration]?.also { it.live = false }
        }
        pair?.controls?.onPause()
        if (pair != null && !pair.startAttempted) dismissed(pair)
        ui[registration]?.host?.let { it.controls?.onPause(); it.layout.removeAllViews() }
        synchronized(lock) { ui.remove(registration) }
    }
}
