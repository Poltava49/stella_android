package com.samantha.assistant

import android.app.Activity
import android.content.Intent
import android.graphics.Rect
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.samantha.core.CommandParser
import com.samantha.core.CommandIntent
import com.samantha.core.DictationSession
import com.samantha.core.MemoryCommandResult
import com.samantha.core.MemoryCommandSession
import com.samantha.core.MemoryError
import com.samantha.core.SpeechMessage
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/** Per-screen review; only the explicit button can claim a bounded process-wide job. */
internal class VoiceMemoryActions(
    private val activity: Activity,
    layout: LinearLayout,
    private val authorized: (DictationSession) -> Boolean,
    selectedHeadsetId: () -> Int?,
    speechFactory: () -> SpeechDriver,
    searchIdentity: (DictationSession) -> Boolean = authorized,
    searchAccess: () -> Boolean = { activity.hasWindowFocus() },
    searchCoordinator: WebSearchCoordinator = WebSearchCoordinator.get(activity.applicationContext),
) {
    private val repository by lazy { AndroidMemoryStorage(activity.applicationContext).repository() }
    private val argument = TextView(activity).apply {
        id = R.id.voice_command_argument
        isSaveEnabled = false
        textSize = 18f
    }
    private val status = TextView(activity).apply {
        id = R.id.voice_command_status
        isSaveEnabled = false
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val confirm = Button(activity).apply {
        id = R.id.voice_command_confirm
        isAllCaps = false
        setOnClickListener { execute() }
    }
    private val results = LinearLayout(activity).apply {
        id = R.id.voice_command_results
        orientation = LinearLayout.VERTICAL
        isSaveEnabled = false
    }
    private val openMemory = Button(activity).apply {
        id = R.id.voice_open_memory_button
        setText(R.string.memory_title)
        isAllCaps = false
        setOnClickListener {
            if (FullSpeechConfirmation.blocksUserActions(activity)) return@setOnClickListener
            val source = owner
            if (source != null && authorized(source)) {
                activity.startActivity(Intent(activity, MemoryActivity::class.java))
            } else clear()
        }
    }
    private var owner: DictationSession? = null
    private var presentedOwner: DictationSession? = null
    private var command: MemoryCommandSession? = null
    private val search = VoiceSearchActions(activity, layout, searchIdentity, searchAccess, searchCoordinator)
    private val speech: SpeechControls

    init {
        UiStyle.text(argument, 18f)
        UiStyle.text(status, 14f, Palette.MUTED)
        UiStyle.button(confirm, primary = true)
        UiStyle.button(openMemory)
        layout.addView(argument)
        layout.addView(status)
        layout.addView(confirm)
        layout.addView(results)
        layout.addView(openMemory)
        speech = SpeechControls(activity, layout, authorized, selectedHeadsetId, speechFactory)
        clear()
    }

    fun present(source: DictationSession, finalText: String) {
        if (presentedOwner === source || !authorized(source)) return
        clear()
        presentedOwner = source
        if (CommandParser.parse(finalText) is CommandIntent.SearchWeb) {
            search.present(source, finalText)
            return
        }
        owner = source
        // The text is parsed again; no model-provided intent grants execution rights.
        val next = MemoryCommandSession(finalText, repository,
            { UUID.randomUUID().toString() }, System::currentTimeMillis)
        command = next
        when (val intent = next.intent) {
            is CommandIntent.SaveNote -> {
                argument.text = intent.text
                status.setText(R.string.voice_command_review_note)
                confirm.setText(R.string.voice_command_save)
                confirm.visibility = View.VISIBLE
                confirm.isEnabled = true
            }
            is CommandIntent.SearchMemory -> {
                argument.text = if (intent.query.isEmpty()) activity.getString(R.string.voice_command_all) else intent.query
                status.setText(R.string.voice_command_review_search)
                confirm.setText(R.string.voice_command_search)
                confirm.visibility = View.VISIBLE
                confirm.isEnabled = true
            }
            is CommandIntent.SearchWeb -> status.setText(R.string.voice_command_web_unavailable)
            CommandIntent.Unknown -> status.setText(R.string.voice_intent_unknown)
            is CommandIntent.Invalid -> status.setText(R.string.voice_intent_invalid)
            CommandIntent.Stop -> clear()
        }
        val target = if (confirm.visibility == View.VISIBLE) confirm else status
        target.post {
            if (owner === source && authorized(source)) reveal(target)
        }
    }

    fun hasPresented(source: DictationSession): Boolean = presentedOwner === source || search.hasPresented(source)

    fun refreshSpeechControls() { speech.refresh(); search.refresh() }
    fun onResume() = search.onResume()
    fun onPause() = search.onPause()
    fun onFocusChanged(value: Boolean) = search.onFocusChanged(value)
    fun clearSearch() = search.clear()
    fun searchBack() = search.back()

    fun clear() {
        search.clear()
        speech.clear()
        command?.cancel()
        command = null
        owner = null
        argument.text = ""
        status.text = ""
        confirm.visibility = View.GONE
        confirm.isEnabled = false
        openMemory.visibility = View.GONE
        results.removeAllViews()
        // Keep the source identity consumed until a genuinely different session is bound.
    }

    private fun execute() {
        if (FullSpeechConfirmation.blocksUserActions(activity)) return
        val source = owner ?: return
        val next = command ?: return
        if (!authorized(source)) return clear()
        if (!busy.compareAndSet(false, true)) {
            status.setText(R.string.voice_command_busy)
            return
        }
        if (!next.request()) {
            busy.set(false)
            return
        }
        confirm.isEnabled = false
        status.setText(R.string.memory_busy)
        try {
            worker.execute {
                val outcome = try {
                    next.run { authorized(source) }
                } finally {
                    busy.set(false)
                }
                activity.runOnUiThread {
                    if (command !== next) return@runOnUiThread
                    if (!authorized(source) || !next.canPresent()) return@runOnUiThread clear()
                    render(outcome)
                }
            }
        } catch (_: RejectedExecutionException) {
            busy.set(false)
            next.cancel()
            confirm.visibility = View.GONE
            status.setText(R.string.memory_storage_error)
        }
    }

    private fun render(outcome: MemoryCommandResult?) {
        confirm.visibility = View.GONE
        when (outcome) {
            MemoryCommandResult.Saved -> {
                status.setText(R.string.voice_command_saved)
                owner?.let { speech.setOffer(it, SpeechMessage.Saved) }
            }
            is MemoryCommandResult.Results -> {
                status.text = activity.getString(R.string.voice_command_count, outcome.notes.size)
                owner?.let { speech.setOffer(it, SpeechMessage.SearchCount(outcome.notes.size)) }
                results.removeAllViews()
                outcome.notes.forEach { note ->
                    results.addView(TextView(activity).apply {
                        text = note.text
                        textSize = 18f
                        isSaveEnabled = false
                        val spacing = (12 * resources.displayMetrics.density).toInt()
                        setPadding(0, spacing, 0, spacing)
                        UiStyle.card(this)
                        UiStyle.text(this, 18f)
                    })
                }
            }
            MemoryCommandResult.Unknown -> {
                status.setText(R.string.voice_command_unknown)
                openMemory.visibility = View.VISIBLE
            }
            is MemoryCommandResult.Failure -> status.setText(when (outcome.error) {
                MemoryError.INVALID_TEXT -> R.string.memory_invalid_text
                MemoryError.INVALID_QUERY -> R.string.memory_invalid_query
                MemoryError.LIMIT -> R.string.memory_limit
                MemoryError.CONFLICT -> R.string.memory_conflict
                else -> R.string.memory_storage_error
            })
            null -> clear()
        }
        status.post {
            if (command?.canPresent() == true && owner?.let(authorized) == true) reveal(status)
        }
    }

    private fun reveal(view: View) {
        view.requestRectangleOnScreen(Rect(0, 0, view.width, view.height), true)
    }

    companion object {
        // Busy covers both queued and running work and survives destruction of its UI owner.
        private val busy = AtomicBoolean()
        private val worker = Executors.newSingleThreadExecutor()
        fun isWorkerBusy(): Boolean = busy.get()
    }
}
