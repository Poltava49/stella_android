package com.samantha.assistant

import android.app.Activity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.samantha.core.CommandIntent
import com.samantha.core.CommandParser
import com.samantha.core.DictationSession
import com.samantha.core.WebSearchQuery
import com.samantha.core.WebSearchController as Core

internal enum class VoiceSearchImportError { STALE_SOURCE, ACCESS_LOST, CLEANUP_UNKNOWN, BUSY, INVALID_QUERY }
internal sealed interface VoiceSearchImportResult {
    class Imported : VoiceSearchImportResult { override fun toString() = "VoiceSearchImportResult.Imported" }
    class Rejected(val error: VoiceSearchImportError) : VoiceSearchImportResult {
        override fun toString() = "VoiceSearchImportResult.Rejected($error)"
    }
}

/** A MEMORY subbranch, with no executor, persisted query or implicit execution permission. */
internal class VoiceSearchActions(
    private val activity: Activity,
    layout: LinearLayout,
    private val isCurrent: (DictationSession) -> Boolean,
    private val hasAccess: () -> Boolean,
    private val coordinator: WebSearchCoordinator = WebSearchCoordinator.get(activity.applicationContext),
) {
    private var owner: DictationSession? = null
    private var presented: DictationSession? = null
    private var query: String? = null
    private var consumed = false
    private var resumed = false
    private var focused = false
    private val body = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        isSaveEnabled = false
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        visibility = View.GONE
    }
    private val argument = UiStyle.text(TextView(activity).apply { id = R.id.voice_search_argument; isSaveEnabled = false })
    private val status = UiStyle.text(TextView(activity).apply { id = R.id.voice_search_status; isSaveEnabled = false })
    private val import = Button(activity).apply {
        id = R.id.voice_search_import
        setText(R.string.voice_search_import)
        isSaveEnabled = false
        setOnClickListener { importCurrent() }
        UiStyle.button(this, primary = true)
    }
    private val panel: WebSearchPanel
    private lateinit var binding: WebSearchSpeechBinding
    private lateinit var summary: WebSearchSummaryBinding
    init {
        layout.addView(body)
        body.addView(argument); body.addView(status); body.addView(import)
        panel = WebSearchPanel(activity, body, coordinator, ::accessible,
            {
                if (::binding.isInitialized) binding.onSearchChanged()
                if (::summary.isInitialized) summary.onSearchChanged()
            },
            { source -> binding.select(source)?.let { status.setText(R.string.voice_search_source_rejected) } },
            { if (::binding.isInitialized) binding.onSourceRevoked() })
        binding = WebSearchSpeechBinding(activity, body, panel)
        summary = WebSearchSummaryBinding(activity, body, panel, ::accessible)
    }
    val busy: Boolean get() = panel.busy
    fun hasPresented(source: DictationSession) = presented === source
    private fun accessible(): Boolean = resumed && focused && hasAccess() && owner?.let(isCurrent) == true
    fun present(source: DictationSession, finalText: String) {
        if (presented === source || !isCurrent(source) || !resumed || !focused || !hasAccess()) return
        clear()
        presented = source
        val parsed = CommandParser.parse(finalText) as? CommandIntent.SearchWeb ?: return
        owner = source
        query = parsed.query
        consumed = false
        body.visibility = View.VISIBLE
        argument.text = parsed.query
        import.visibility = View.VISIBLE
        status.setText(R.string.voice_search_prepare)
    }
    fun importCurrent(): VoiceSearchImportResult {
        fun reject(error: VoiceSearchImportError): VoiceSearchImportResult {
            if (!FullSpeechConfirmation.blocksUserActions(activity))
                status.text = activity.getString(R.string.voice_search_import_rejected, error.name)
            return VoiceSearchImportResult.Rejected(error)
        }
        val source = owner
        if (source == null || consumed || !isCurrent(source)) return reject(VoiceSearchImportError.STALE_SOURCE)
        if (!accessible() || FullSpeechConfirmation.blocksUserActions(activity)) return reject(VoiceSearchImportError.ACCESS_LOST)
        val state = try { coordinator.state() } catch (_: SourceAuthorityException) {
            return reject(VoiceSearchImportError.CLEANUP_UNKNOWN)
        }
        if (AudioRuntime.ownership.snapshot.quarantined || InferenceRuntime.isQuarantined() ||
            state.state === Core.State.RestartRequired) return reject(VoiceSearchImportError.CLEANUP_UNKNOWN)
        if (state.busy || DictationCoordinator.isBusy() || AudioDiagnosticService.snapshot.running ||
            AudioRuntime.isBusy() || InferenceRuntime.isBusy() || VoiceMemoryActions.isWorkerBusy()) return reject(VoiceSearchImportError.BUSY)
        val value = query ?: return reject(VoiceSearchImportError.INVALID_QUERY)
        val validated = WebSearchQuery.validate(value) ?: return reject(VoiceSearchImportError.INVALID_QUERY)
        // Consume before copying; a refused openDraft has not copied the argument at all.
        consumed = true
        if (!panel.openDraft(validated.value)) {
            if (owner !== source || !isCurrent(source)) return reject(VoiceSearchImportError.STALE_SOURCE)
            consumed = false
            if (!accessible()) return reject(VoiceSearchImportError.ACCESS_LOST)
            val failedState = try { coordinator.state() } catch (_: SourceAuthorityException) {
                return reject(VoiceSearchImportError.CLEANUP_UNKNOWN)
            }
            if (failedState.state === Core.State.RestartRequired || AudioRuntime.ownership.snapshot.quarantined ||
                InferenceRuntime.isQuarantined()) return reject(VoiceSearchImportError.CLEANUP_UNKNOWN)
            return reject(VoiceSearchImportError.BUSY)
        }
        query = null
        argument.text = ""
        import.visibility = View.GONE
        status.text = ""
        return VoiceSearchImportResult.Imported()
    }
    fun onResume() { resumed = true; focused = activity.hasWindowFocus(); panel.onResume(); binding.onResume(); binding.onFocusChanged(focused); summary.onResume(); summary.onFocusChanged(focused) }
    fun onPause() { resumed = false; focused = false; clear(); summary.onPause(); binding.onPause(); panel.onPause() }
    fun onFocusChanged(value: Boolean) { focused = value; if (!value) clear(); binding.onFocusChanged(value); summary.onFocusChanged(value) }
    fun refresh() { if (owner != null && !accessible()) clear(); binding.onSearchChanged(); summary.onSearchChanged() }
    fun clear() {
        summary.clear()
        binding.clear()
        panel.cancelAndClear()
        owner = null; query = null; consumed = true
        argument.text = ""; status.text = ""; import.visibility = View.GONE; body.visibility = View.GONE
    }
    fun back(): Boolean {
        if (body.visibility != View.VISIBLE) return false
        if (FullSpeechConfirmation.blocksUserActions(activity)) return true
        if (summary.back()) return true
        return try {
            if (coordinator.state().state is Core.State.Review) { panel.openDraft(""); true } else false
        } catch (_: SourceAuthorityException) { clear(); false }
    }
}
