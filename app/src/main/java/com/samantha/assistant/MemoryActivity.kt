package com.samantha.assistant

import android.app.Activity
import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.samantha.core.MemoryAccessGate
import com.samantha.core.MemoryError
import com.samantha.core.MemoryException
import com.samantha.core.MemoryNote
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import java.util.concurrent.Executors

/** Text entry is deliberately independent of microphone and Bluetooth permissions. */
class MemoryActivity : Activity() {
    private lateinit var input: EditText
    private lateinit var query: EditText
    private lateinit var results: LinearLayout
    private lateinit var status: TextView
    private val controls = mutableListOf<Button>()
    private val repository by lazy { AndroidMemoryStorage(applicationContext).repository() }
    private var active = false
    private val gate = MemoryAccessGate()
    private var pending: MemoryNote? = null
    private var dialog: AlertDialog? = null
    internal lateinit var fullSpeechControls: FullSpeechControls

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Debug permits CI screenshots containing synthetic notes only.
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (20 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
        }
        UiStyle.card(layout)
        layout.addView(TextView(this).apply {
            setText(R.string.memory_title)
            UiStyle.heading(this)
        })
        layout.addView(UiStyle.text(TextView(this).apply { setText(R.string.memory_intro) }))
        input = privateInput(R.id.memory_input, R.string.memory_note_hint, false)
        layout.addView(input)
        layout.addView(button(R.id.memory_save_button, R.string.memory_save) {
            val text = input.text.toString()
            val note = pending?.takeIf { it.text == text }
                ?: MemoryNote(UUID.randomUUID().toString(), System.currentTimeMillis(), text).also { pending = it }
            hideKeyboard()
            execute(R.string.memory_saved, { repository.save(note) }) {
                input.text.clear()
                pending = null
            }
        })
        layout.addView(button(R.id.memory_cancel_button, R.string.memory_cancel) {
            input.text.clear()
            pending = null
            hideKeyboard()
        })
        query = privateInput(R.id.memory_query, R.string.memory_query_hint, true)
        layout.addView(query)
        layout.addView(button(R.id.memory_search_button, R.string.memory_search) {
            hideKeyboard()
            refreshNotes()
        })
        status = TextView(this).apply {
            id = R.id.memory_status
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
            UiStyle.text(this, 14f, Palette.MUTED)
        }
        layout.addView(status)
        results = LinearLayout(this).apply {
            id = R.id.memory_results
            orientation = LinearLayout.VERTICAL
        }
        layout.addView(results)
        fullSpeechControls = FullSpeechControls(this, layout, "memory")
        UiStyle.install(this, layout, Destination.MEMORY)
    }

    private fun privateInput(viewId: Int, hintId: Int, single: Boolean) = EditText(this).apply {
        id = viewId
        setHint(hintId)
        isSaveEnabled = false
        importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setSingleLine(single)
        if (!single) maxLines = 4
        UiStyle.field(this)
    }

    private fun button(viewId: Int, label: Int, action: () -> Unit) = Button(this).apply {
        id = viewId
        setText(label)
        isAllCaps = false
        setOnClickListener {
            if (!FullSpeechConfirmation.blocksUserActions(this@MemoryActivity)) {
                if (unlocked()) action() else showLocked()
            }
        }
        UiStyle.button(this, primary = viewId == R.id.memory_save_button)
        controls.add(this)
    }

    private fun unlocked() = !getSystemService(KeyguardManager::class.java).isDeviceLocked

    private fun showLocked() {
        gate.leave()
        clearScreen()
        status.setText(R.string.memory_locked)
        setBusy(true)
    }

    private fun setBusy(busy: Boolean) {
        controls.forEach { it.isEnabled = !busy }
        input.isEnabled = !busy
        query.isEnabled = !busy
    }

    internal fun refreshNotes() {
        check(android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
        execute(R.string.memory_count)
    }

    /** Each callback belongs to one visible generation, never a later activity session. */
    private fun execute(message: Int, change: (() -> Unit)? = null, onSuccess: () -> Unit = {}) {
        if (!active || !unlocked()) {
            showLocked()
            return
        }
        fullSpeechControls.clear()
        val request = gate.enter(unlocked()) ?: return showLocked()
        val search = query.text.toString()
        setBusy(true)
        results.removeAllViews()
        status.setText(R.string.memory_busy)
        worker.execute work@{
            if (!gate.accepts(request, unlocked())) return@work
            var notes: List<MemoryNote>? = null
            var failure: Exception? = null
            try {
                if (!unlocked()) throw MemoryLockedException()
                // Validate the query and readable state before any mutation.
                val before = repository.search(search)
                notes = if (change == null) before else {
                    change()
                    repository.search(search)
                }
            } catch (error: Exception) {
                failure = error
            }
            runOnUiThread {
                if (!active) return@runOnUiThread
                if (!gate.accepts(request, unlocked())) {
                    if (!unlocked()) showLocked()
                    return@runOnUiThread
                }
                if (!unlocked() || failure is MemoryLockedException) {
                    showLocked()
                    return@runOnUiThread
                }
                setBusy(false)
                val error = failure
                if (error != null) {
                    status.setText(errorMessage(error))
                } else {
                    val confirmed = checkNotNull(notes)
                    onSuccess()
                    render(confirmed)
                    status.text = getString(message, confirmed.size)
                }
            }
        }
    }

    private fun errorMessage(error: Exception): Int = when ((error as? MemoryException)?.reason) {
        MemoryError.INVALID_TEXT -> R.string.memory_invalid_text
        MemoryError.INVALID_QUERY -> R.string.memory_invalid_query
        MemoryError.LIMIT -> R.string.memory_limit
        MemoryError.CONFLICT -> R.string.memory_conflict
        MemoryError.UNKNOWN -> R.string.memory_unknown
        else -> R.string.memory_storage_error
    }

    private fun render(notes: List<MemoryNote>) {
        results.removeAllViews()
        notes.forEachIndexed { index, note ->
            results.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val spacing = (12 * resources.displayMetrics.density).toInt()
                setPadding(0, spacing, 0, spacing)
                UiStyle.card(this)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = spacing }
                addView(TextView(this@MemoryActivity).apply {
                    text = note.text
                    textSize = 18f
                    isSaveEnabled = false
                    UiStyle.text(this, 18f)
                })
                addView(TextView(this@MemoryActivity).apply {
                    text = DateFormat.getDateTimeInstance().format(Date(note.createdAtEpochMillis))
                    UiStyle.text(this, 14f, Palette.MUTED)
                })
                addView(Button(this@MemoryActivity).apply {
                    id = R.id.full_speech_note_read
                    setText(R.string.full_speech_note_select)
                    isAllCaps = false
                    UiStyle.button(this)
                    contentDescription = getString(R.string.full_speech_note_description, index + 1)
                    setOnClickListener { if (!FullSpeechConfirmation.blocksUserActions(this@MemoryActivity) && active && unlocked()) fullSpeechControls.offer(note, note.text) }
                })
                addView(Button(this@MemoryActivity).apply {
                    setText(R.string.memory_delete)
                    isAllCaps = false
                    UiStyle.button(this)
                    contentDescription = getString(R.string.memory_delete_description, (index + 1).toString())
                    setOnClickListener {
                        if (FullSpeechConfirmation.blocksUserActions(this@MemoryActivity)) return@setOnClickListener
                        if (!unlocked()) {
                            showLocked()
                        } else {
                            fullSpeechControls.clear()
                            dialog = AlertDialog.Builder(this@MemoryActivity)
                                .setMessage(R.string.memory_delete_question)
                                .setNegativeButton(R.string.memory_cancel, null)
                                .setPositiveButton(R.string.memory_delete) { _, _ ->
                                    execute(R.string.memory_deleted, { repository.delete(note.id) })
                                }.show().also { confirmation ->
                                    confirmation.setOnDismissListener { fullSpeechControls.clear() }
                                }
                        }
                    }
                })
            })
        }
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
        input.clearFocus()
        query.clearFocus()
    }

    private fun clearScreen() {
        fullSpeechControls.clear()
        input.text.clear()
        query.text.clear()
        results.removeAllViews()
        status.text = ""
        pending = null
        dialog?.dismiss()
        dialog = null
    }

    override fun onStart() {
        super.onStart()
        active = true
        refreshNotes()
    }

    override fun onResume() { super.onResume(); fullSpeechControls.onResume() }
    override fun onPause() { fullSpeechControls.onPause(); super.onPause() }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (::fullSpeechControls.isInitialized) fullSpeechControls.onFocusChanged(hasFocus)
    }

    override fun onStop() {
        active = false
        gate.leave()
        clearScreen()
        super.onStop()
    }

    private class MemoryLockedException : Exception()

    companion object {
        private val worker = Executors.newSingleThreadExecutor()
    }
}
