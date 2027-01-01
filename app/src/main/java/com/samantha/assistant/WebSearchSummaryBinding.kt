package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.samantha.core.SummarySourceData
import com.samantha.core.WebSearchSummaryParseResult
import com.samantha.core.WebSearchSummaryPolicy
import com.samantha.core.WebSearchSummaryPreparation
import com.samantha.core.WebSummaryPrompt

internal enum class WebSummaryIssue { STALE_SOURCE, ACCESS_LOST, CLEANUP_UNKNOWN, BUSY, MODEL_MISSING, INVALID_SOURCE, INPUT_LIMIT, ADMISSION_DENIED }

/** Transient main-owned review and final-only output. Model strings never become actions. */
internal class WebSearchSummaryBinding(
    private val activity: Activity,
    layout: LinearLayout,
    private val panel: WebSearchPanel,
    private val hasAccess: () -> Boolean,
    private val coordinator: LocalLlmCoordinator = LocalLlmCoordinator.get(activity.applicationContext),
) {
    private enum class Phase { IDLE, REVIEW, GENERATING, STOPPING, READY }
    private class Running(val context: Any, val uiContext: Any, var prompt: WebSummaryPrompt?) { var ticket: SummaryTicket? = null }
    private var phase = Phase.IDLE
    private var owner: Long? = null
    private var resumed = false
    private var focused = false
    private var generation = Any()
    private var uiContext = Any()
    private var selection: WebSearchPanel.SummarySelection? = null
    private var prepared: WebSummaryPrompt? = null
    private var running: Running? = null
    @Volatile private var access: SummaryAccess? = null
    private class Route(val headsets: List<FullSpeechHeadset>, val permission: Int) {
        fun same(other: Route) = headsets == other.headsets && permission == other.permission
    }
    private var route: Route? = null
    private var speech: FullSpeechControls? = null
    private val handler = Handler(Looper.getMainLooper())
    private val body = LinearLayout(activity).apply {
        id = R.id.web_summary_body
        orientation = LinearLayout.VERTICAL
        isSaveEnabled = false
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        visibility = View.GONE
    }
    private val message = text(R.id.web_summary_status, "").apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
    private val content = LinearLayout(activity).apply { id = R.id.web_summary_content; orientation = LinearLayout.VERTICAL; isSaveEnabled = false }
    private val speechBody = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; isSaveEnabled = false; visibility = View.GONE }
    private val monitor = object : Runnable {
        override fun run() {
            if (!resumed) return
            onSearchChanged()
            handler.postDelayed(this, 100)
        }
    }
    init {
        layout.addView(body)
        body.addView(message)
        if (panel.provider == WebSearchProvider.MWMBL) {
            MwmblSearchUi.add(activity, body, changed = true, canOpen = ::accessible)
        }
        body.addView(content); body.addView(speechBody)
        panel.installSummaryActions(::review, ::revokeLocally)
    }
    private fun main() = check(Looper.myLooper() === Looper.getMainLooper())
    private fun accessible(): Boolean = resumed && focused && hasAccess() && FullSpeechEnvironment.unlocked(activity)
    private fun cachedAllowed(): Boolean = access?.allowed() == true
    private fun routeAvailable(): Boolean = try {
        val current = Route(FullSpeechEnvironment.headsets(activity).toList(),
            FullSpeechEnvironment.permission(activity, Manifest.permission.BLUETOOTH_CONNECT))
        val prior = route
        if (prior == null) { route = current; true } else current.same(prior)
    } catch (_: RuntimeException) { false }
    private fun issue(value: WebSummaryIssue) {
        body.visibility = View.VISIBLE
        message.setText(when (value) {
            WebSummaryIssue.STALE_SOURCE -> R.string.web_summary_stale
            WebSummaryIssue.ACCESS_LOST -> R.string.web_summary_access
            WebSummaryIssue.CLEANUP_UNKNOWN -> R.string.web_summary_cleanup
            WebSummaryIssue.BUSY -> R.string.web_summary_busy
            WebSummaryIssue.MODEL_MISSING -> R.string.web_summary_model_missing
            WebSummaryIssue.INVALID_SOURCE -> R.string.web_summary_invalid_source
            WebSummaryIssue.INPUT_LIMIT -> R.string.web_summary_input_limit
            WebSummaryIssue.ADMISSION_DENIED -> R.string.web_summary_admission
        })
    }
    /** New-request priority only. An unrelated job never decides this request's final. */
    private fun preflight(value: WebSearchPanel.SummarySelection?): WebSummaryIssue? {
        val current = if (value == null) panel.summaryViewCurrent() else panel.summaryIdentityCurrent(value)
        if (!current) return WebSummaryIssue.STALE_SOURCE
        if (!accessible() || !routeAvailable()) return WebSummaryIssue.ACCESS_LOST
        if (InferenceRuntime.isQuarantined() || AudioRuntime.ownership.snapshot.quarantined) return WebSummaryIssue.CLEANUP_UNKNOWN
        val snapshot = coordinator.snapshot()
        if (snapshot.busy || panel.busy || AudioRuntime.isBusy() || InferenceRuntime.isBusy() ||
            DictationCoordinator.isBusy() || AudioDiagnosticService.snapshot.running || VoiceMemoryActions.isWorkerBusy()) return WebSummaryIssue.BUSY
        if (!snapshot.installed) return WebSummaryIssue.MODEL_MISSING
        return null
    }
    private inline fun guarded(action: () -> Unit) {
        try { action() } catch (_: SourceAuthorityException) {
            revokeLocally()
            phase = Phase.IDLE
            issue(WebSummaryIssue.CLEANUP_UNKNOWN)
        }
    }
    fun review() {
        main()
        if (FullSpeechConfirmation.blocksUserActions(activity)) return
        guarded {
            uiContext = Any()
            revokeLocally()
            panel.clearSummarySelection()
            route = null
            preflight(null)?.let { issue(it); return@guarded }
            val ordinals = panel.defaultSummaryOrdinals()
            if (ordinals.isEmpty()) { issue(WebSummaryIssue.INVALID_SOURCE); return@guarded }
            val captured = panel.captureSummarySelection(ordinals)
            if (captured == null) { issue(WebSummaryIssue.STALE_SOURCE); return@guarded }
            val result = WebSearchSummaryPolicy.prepare(captured.query, captured.items.map { SummarySourceData(it.ordinal, it.title, it.excerpt) })
            if (result is WebSearchSummaryPreparation.Rejected) {
                panel.clearSummarySelection()
                issue(if (result.error == WebSearchSummaryPolicy.InputError.INPUT_LIMIT) WebSummaryIssue.INPUT_LIMIT else WebSummaryIssue.INVALID_SOURCE)
                return@guarded
            }
            selection = captured
            access = SummaryAccess.issueForBinding(captured.authority)
            prepared = (result as WebSearchSummaryPreparation.Prepared).prompt
            phase = Phase.REVIEW
            body.visibility = View.VISIBLE
            message.setText(R.string.web_summary_review)
            content.addView(text(R.id.web_summary_query, captured.query.value))
            for (item in captured.items) {
                content.addView(text(View.NO_ID, activity.getString(R.string.web_summary_source_number, item.ordinal)))
                content.addView(text(View.NO_ID, item.title))
                content.addView(text(View.NO_ID, item.excerpt))
                if (item.shortened) content.addView(text(View.NO_ID, activity.getString(R.string.web_summary_shortened)))
            }
            val expected = generation
            content.addView(button(R.id.web_summary_generate, R.string.web_summary_generate) { if (generation === expected && phase == Phase.REVIEW) generate(captured) })
            content.addView(button(R.id.web_summary_cancel, R.string.web_summary_cancel) { clear() })
        }
    }
    private fun generate(captured: WebSearchPanel.SummarySelection) = guarded {
        preflight(captured)?.let { issue(it); return@guarded }
        val prompt = prepared ?: run { issue(WebSummaryIssue.INVALID_SOURCE); return@guarded }
        val authorization = access ?: run { issue(WebSummaryIssue.ACCESS_LOST); return@guarded }
        val subscriber = owner ?: run { issue(WebSummaryIssue.ACCESS_LOST); return@guarded }
        val request = Running(generation, uiContext, prompt)
        when (val admission = coordinator.summarize(subscriber, prompt, authorization, { ticket, event -> receive(request, ticket, event) })) {
            is SummaryAdmission.Rejected -> issue(when (admission.reason) {
                SummaryRejection.ACCESS_LOST, SummaryRejection.NO_OWNER -> WebSummaryIssue.ACCESS_LOST
                SummaryRejection.INVALID_PROMPT -> WebSummaryIssue.INVALID_SOURCE
                SummaryRejection.ADMISSION_DENIED -> WebSummaryIssue.ADMISSION_DENIED
            })
            is SummaryAdmission.Accepted -> {
                request.ticket = admission.ticket
                running = request
                prepared = null
                phase = Phase.GENERATING
                clearViews(content)
                message.setText(R.string.web_summary_generating)
                content.addView(button(R.id.web_summary_stop, R.string.web_summary_stop) { clear() })
            }
        }
    }
    private fun receive(request: Running, ticket: SummaryTicket, event: SummaryEvent) {
        main()
        if (running !== request || request.ticket !== ticket) return
        // A fresh review owns its UI even while the old ticket's settled delivery is queued.
        if (request.uiContext !== uiContext) {
            if (event is SummaryEvent.Finished) { running = null; request.prompt = null }
            return
        }
        when (event) {
            SummaryEvent.WithdrawalRequested -> {
                clear()
                phase = Phase.STOPPING
                body.visibility = if (resumed) View.VISIBLE else View.GONE
                message.setText(R.string.web_summary_stopping)
            }
            is SummaryEvent.Finished -> {
                running = null
                val prompt = request.prompt
                request.prompt = null
                val captured = selection
                val current = request.context === generation && prompt != null && captured != null && cachedAllowed() && accessible()
                if (!current) {
                    phase = Phase.IDLE
                    if (resumed && body.visibility == View.VISIBLE) message.setText(terminalMessage(event.terminal))
                    clearViews(content)
                    return
                }
                guarded {
                    if (!panel.isCurrentSummary(captured!!)) { clear(); return@guarded }
                    when (val terminal = event.terminal) {
                        is SummaryTerminal.Generated -> showParsed(captured, WebSearchSummaryPolicy.parseFinal(prompt!!, terminal.finalText))
                        else -> {
                            phase = Phase.IDLE
                            clearViews(content)
                            message.setText(terminalMessage(terminal))
                        }
                    }
                }
            }
        }
    }
    private fun terminalMessage(terminal: SummaryTerminal): Int = when (terminal) {
        SummaryTerminal.CleanupUnknown -> R.string.web_summary_cleanup
        SummaryTerminal.OutputLimit -> R.string.web_summary_output_limit
        SummaryTerminal.GenerationLimit -> R.string.web_summary_generation_limit
        SummaryTerminal.ResourceLimit -> R.string.web_summary_resource_limit
        SummaryTerminal.EngineFailure -> R.string.web_summary_engine_error
        SummaryTerminal.Withdrawn, SummaryTerminal.Cancelled, is SummaryTerminal.Generated -> R.string.web_summary_cancelled
    }
    private fun showParsed(captured: WebSearchPanel.SummarySelection, result: WebSearchSummaryParseResult) {
        clearViews(content)
        if (!panel.isCurrentSummary(captured) || !accessible() || !routeAvailable() || !cachedAllowed()) { clear(); return }
        when (result) {
            WebSearchSummaryParseResult.Insufficient -> { phase = Phase.IDLE; message.setText(R.string.web_summary_insufficient) }
            is WebSearchSummaryParseResult.Rejected -> {
                phase = Phase.IDLE
                message.setText(if (result.error == WebSearchSummaryPolicy.OutputError.OUTPUT_LIMIT) R.string.web_summary_output_limit else R.string.web_summary_invalid_output)
            }
            is WebSearchSummaryParseResult.Ready -> {
                phase = Phase.READY
                message.setText(R.string.web_summary_heading)
                content.addView(text(View.NO_ID, activity.getString(R.string.web_summary_notice)))
                for (claim in result.claims) {
                    content.addView(text(R.id.web_summary_claim, claim.text))
                    content.addView(text(View.NO_ID, activity.getString(R.string.web_summary_attribution, claim.sources.joinToString(", "))))
                    for (ordinal in claim.sources) content.addView(button(View.NO_ID, R.string.web_summary_open_source,
                        activity.getString(R.string.web_summary_source_number, ordinal)) {
                        guarded {
                            if (selection === captured && accessible() && routeAvailable() && panel.isCurrentSummary(captured)) panel.openSummarySource(captured, ordinal)
                            else clear()
                        }
                    })
                }
                content.addView(button(R.id.web_summary_clear, R.string.web_summary_clear) { clear() })
                if (speech == null) speech = FullSpeechControls(activity, speechBody, "web-search-summary",
                    cachedSourceAccess = ::cachedAllowed, additionalAccess = ::cachedAllowed).also {
                    if (resumed) it.onResume()
                    it.onFocusChanged(focused)
                }
                if (panel.isCurrentSummary(captured) && accessible() && routeAvailable() && cachedAllowed()) {
                    speechBody.visibility = View.VISIBLE
                    speech?.offer(generation, WebSearchSummaryPolicy.spokenText(result))
                }
            }
        }
    }
    /** Called within a source sweep: only local state, own ticket cancellation and offer clear. */
    private fun revokeLocally() {
        access?.revoke(); access = null
        selection = null; prepared = null; generation = Any()
        speech?.clear(); speechBody.visibility = View.GONE
        clearViews(content)
        running?.let { request ->
            request.prompt = null
            val ticket = request.ticket
            val subscriber = owner
            if (ticket != null && subscriber != null) coordinator.cancelSummary(subscriber, ticket)
        }
        phase = if (running != null) Phase.STOPPING else Phase.IDLE
        if (running != null && resumed) message.setText(R.string.web_summary_stopping)
        else { message.text = ""; body.visibility = View.GONE }
    }
    fun clear() { main(); revokeLocally(); guarded { panel.clearSummarySelection() } }
    fun back(): Boolean {
        main()
        if (phase !in setOf(Phase.REVIEW, Phase.READY, Phase.GENERATING)) return false
        clear()
        return true
    }
    fun onSearchChanged() {
        main()
        if (selection == null) return
        guarded { if (!accessible() || !routeAvailable() || !panel.isCurrentSummary(selection!!)) clear() }
    }
    fun onResume() {
        main(); resumed = true; focused = activity.hasWindowFocus(); route = null
        if (owner == null) owner = coordinator.subscribe { _, _ -> }
        speech?.onResume(); speech?.onFocusChanged(focused)
        handler.removeCallbacks(monitor); handler.post(monitor)
    }
    fun onPause() {
        main(); resumed = false; focused = false; handler.removeCallbacks(monitor)
        clear(); speech?.onPause()
        owner?.let(coordinator::unsubscribe); owner = null; running = null; phase = Phase.IDLE
    }
    fun onFocusChanged(value: Boolean) { main(); focused = value; if (!value) clear(); speech?.onFocusChanged(value) }
    private fun text(viewId: Int, value: String) = UiStyle.text(TextView(activity).apply {
        id = viewId; text = value; isSaveEnabled = false; autoLinkMask = 0
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    })
    private fun button(viewId: Int, label: Int, description: String? = null, action: () -> Unit) = Button(activity).apply {
        id = viewId; setText(label); isSaveEnabled = false; isAllCaps = false
        if (description != null) contentDescription = description
        UiStyle.button(this)
        setOnClickListener { if (isShown && isEnabled && resumed && focused && !FullSpeechConfirmation.blocksUserActions(activity)) action() }
    }
    private fun clearViews(view: ViewGroup) {
        fun clear(child: View) {
            if (child is TextView) child.text = ""
            if (child is Button) child.setOnClickListener(null)
            if (child is ViewGroup) for (index in 0 until child.childCount) clear(child.getChildAt(index))
        }
        clear(view); view.removeAllViews()
    }
}
