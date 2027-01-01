package com.samantha.assistant

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.samantha.core.WebSearchController as Core
import com.samantha.core.WebSearchResult
import com.samantha.core.WebSearchQuery
import java.util.Collections

/** Transient search presentation shared by manual and voice hosts; never owns IO. */
internal class WebSearchPanel(
    private val activity: Activity,
    layout: LinearLayout,
    private val coordinator: WebSearchCoordinator,
    private val hasAccess: () -> Boolean,
    private val onChanged: (WebSearchCoordinator.ViewState) -> Unit,
    private val onReadSource: ((Source) -> Unit)?,
    private val onSourceRevoked: (() -> Unit)? = null,
) {
    class Source private constructor(
        val item: WebSearchResult,
        val ordinal: Int,
        val generation: Any,
        val authority: WebSearchCoordinator.SourceAuthority,
        private val panel: WebSearchPanel,
        private val session: WebSearchCoordinator.Session,
        private val results: Core.State.Results,
        private val revision: Long,
        private val uri: String,
    ) {
        internal fun matches(panel: WebSearchPanel, session: WebSearchCoordinator.Session?,
            results: Core.State?, revision: Long, generation: Any): Boolean =
            this.panel === panel && this.session === session && this.results === results &&
                this.revision == revision && this.generation === generation &&
                this.results.items.getOrNull(ordinal - 1) === item
        internal fun matchesUri(value: String): Boolean = uri == value
        override fun toString() = "WebSearchSource"
        companion object {
            internal fun issue(item: WebSearchResult, ordinal: Int, generation: Any,
                authority: WebSearchCoordinator.SourceAuthority, panel: WebSearchPanel,
                session: WebSearchCoordinator.Session, results: Core.State.Results,
                revision: Long, uri: String): Source =
                Source(item, ordinal, generation, authority, panel, session, results, revision, uri)
        }
    }

    class SummaryItem internal constructor(val ordinal: Int, val item: WebSearchResult,
        val title: String, val excerpt: String, internal val uri: String, val shortened: Boolean) {
        override fun toString() = "SummaryItem"
    }
    class SummarySelection private constructor(
        val query: WebSearchQuery, val generation: Any, val authority: WebSearchCoordinator.SourceAuthority,
        items: List<SummaryItem>, private val panel: WebSearchPanel,
        private val session: WebSearchCoordinator.Session, private val results: Core.State.Results,
        private val revision: Long,
    ) {
        val items: List<SummaryItem> = Collections.unmodifiableList(ArrayList(items))
        internal fun matches(panel: WebSearchPanel, session: WebSearchCoordinator.Session?, state: Core.State?,
            revision: Long, generation: Any, query: WebSearchQuery?): Boolean =
            this.panel === panel && this.session === session && results === state && this.revision == revision &&
                this.generation === generation && this.query === query &&
                items.all { results.items.getOrNull(it.ordinal - 1) === it.item }
        override fun toString() = "SummarySelection"
        companion object {
            internal fun issue(query: WebSearchQuery, generation: Any, authority: WebSearchCoordinator.SourceAuthority,
                items: List<SummaryItem>, panel: WebSearchPanel, session: WebSearchCoordinator.Session,
                results: Core.State.Results, revision: Long) =
                SummarySelection(query, generation, authority, items, panel, session, results, revision)
        }
    }
    private var summary: SummarySelection? = null
    private var summaryGeneration = Any()
    private var requestSummary: (() -> Unit)? = null
    private var summaryRevoked: (() -> Unit)? = null
    private var confirmedQuery: WebSearchQuery? = null
    private var confirmedSearch: Long? = null
    private var confirmedResults: Core.State.Results? = null

    fun installSummaryActions(request: () -> Unit, revoked: () -> Unit) {
        main()
        check(requestSummary == null)
        requestSummary = request
        summaryRevoked = revoked
    }

    /** Identity checks are separate from access so rejection priority remains explicit. */
    fun summaryViewCurrent(): Boolean {
        main()
        if (faulted || body.visibility != View.VISIBLE || session == null || confirmedQuery == null) return false
        val view = coordinator.state()
        return view.state === confirmedResults && view.state === renderedState && view.state is Core.State.Results
    }

    fun defaultSummaryOrdinals(): List<Int> {
        main()
        val state = renderedState as? Core.State.Results ?: return emptyList()
        return state.items.mapIndexedNotNull { index, item -> if (summaryPreview(item, index + 1) != null) index + 1 else null }.take(3)
    }

    fun captureSummarySelection(ordinals: List<Int>): SummarySelection? {
        main()
        retireSummary()
        if (!canAct() || !summaryViewCurrent() || ordinals.size !in 1..3 ||
            ordinals.any { it !in 1..5 } || ordinals.zipWithNext().any { it.first >= it.second }) return null
        val owner = session ?: return null
        val view = coordinator.state()
        val state = view.state as? Core.State.Results ?: return null
        val credentials = coordinator.settingsStatus()
        val queryValue = confirmedQuery ?: return null
        if (view.busy || credentials.busy || credentials.error != null || state !== renderedState || state !== confirmedResults) return null
        val items = ArrayList<SummaryItem>()
        for (ordinal in ordinals) {
            val item = state.items.getOrNull(ordinal - 1) ?: return null
            val preview = summaryPreview(item, ordinal) ?: return null
            val uri = coordinator.sourceUri(owner, item) ?: return null
            items.add(SummaryItem(ordinal, item, preview.title, preview.excerpt, uri, preview.shortened))
        }
        val lease = coordinator.registerSourceAuthority(owner, items.first().item, ::revokeSummaryLocally) ?: return null
        val captured = SummarySelection.issue(queryValue, summaryGeneration, lease, items, this, owner, state, credentials.revision)
        summary = captured
        var published = false
        try {
            if (!isCurrentSummary(captured)) return null
            published = true
            return captured
        } finally {
            if (!published) retireSummary()
        }
    }

    fun summaryIdentityCurrent(value: SummarySelection): Boolean {
        main()
        if (summary !== value || !value.authority.isValid || body.visibility != View.VISIBLE || faulted) return false
        val view = coordinator.state()
        val credentials = coordinator.settingsStatus()
        if (credentials.error != null || !value.matches(this, session, view.state, credentials.revision, summaryGeneration, confirmedQuery)) return false
        val owner = session ?: return false
        return value.items.all { coordinator.sourceUri(owner, it.item) == it.uri }
    }
    fun isCurrentSummary(value: SummarySelection): Boolean = hasCurrentAccess() && summaryIdentityCurrent(value)
    fun clearSummarySelection() { main(); retireSummary() }
    fun openSummarySource(value: SummarySelection, ordinal: Int) {
        main()
        if (!canAct() || !isCurrentSummary(value)) return
        val selected = value.items.firstOrNull { it.ordinal == ordinal } ?: return
        val owner = session ?: return
        openSource(owner, selected.item)
    }
    private fun revokeSummaryLocally() {
        val previous = summary
        summary = null
        summaryGeneration = Any()
        if (previous != null) summaryRevoked?.invoke()
    }
    private fun retireSummary() {
        val previous = summary
        revokeSummaryLocally()
        previous?.let { coordinator.unregisterSourceAuthority(it.authority) }
    }
    private fun clearConfirmedQuery() { confirmedQuery = null; confirmedSearch = null; confirmedResults = null }
    private fun summaryPreview(item: WebSearchResult, ordinal: Int): SummaryItem? {
        val description = item.description ?: return null
        if (!validSummaryOriginal(item.title) || !validSummaryOriginal(description)) return null
        fun prefix(value: String, limit: Int): String {
            var end = minOf(value.length, limit)
            if (end < value.length && end > 0 && value[end - 1].isHighSurrogate()) end--
            return value.substring(0, end)
        }
        return SummaryItem(ordinal, item, prefix(item.title, 96), prefix(description, 256), item.url,
            item.title.length > 96 || description.length > 256)
    }
    private fun validSummaryOriginal(value: String): Boolean {
        if (value.isBlank() || value.contains("<|") || value.contains("|>")) return false
        var index = 0
        while (index < value.length) {
            val char = value[index]
            if (Character.getType(char) == Character.CONTROL.toInt()) return false
            if (char.isHighSurrogate()) {
                if (index + 1 >= value.length || !value[index + 1].isLowSurrogate()) return false
                index++
            } else if (char.isLowSurrogate()) return false
            index++
        }
        return true
    }

    private val body = LinearLayout(activity).apply {
        id = R.id.web_panel
        orientation = LinearLayout.VERTICAL
        isSaveEnabled = false
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        visibility = View.GONE
    }
    private lateinit var query: EditText
    private lateinit var status: TextView
    private lateinit var results: LinearLayout
    private lateinit var selected: TextView
    private lateinit var review: Button
    private var session: WebSearchCoordinator.Session? = null
    private var source: Source? = null
    private var generation = Any()
    private var uiGeneration = Any()
    private var resumed = false
    private var connecting = false
    private var faulted = false
    private var renderedState: Core.State? = null
    private var renderedBusy = false

    init {
        buildFields()
        layout.addView(body)
    }

    private fun buildFields() {
        clearCallbacks(body)
        body.removeAllViews()
        query = EditText(activity).apply {
            id = R.id.web_query
            setHint(R.string.web_query_hint)
            WebSearchActivity.privateField(this)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            minLines = 2
            UiStyle.field(this)
        }
        status = plain(R.id.web_status, "").apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        results = LinearLayout(activity).apply {
            id = R.id.web_results
            orientation = LinearLayout.VERTICAL
            isSaveEnabled = false
        }
        selected = plain(R.id.web_selected_source, "").apply { visibility = View.GONE }
        if (provider == WebSearchProvider.MWMBL) {
            body.addView(plain(View.NO_ID, activity.getString(R.string.web_mwmbl_intro)))
            MwmblSearchUi.add(activity, body, canOpen = ::canAct)
        }
        body.addView(query)
        review = button(R.id.web_review, R.string.web_review) {
            session?.let { owner ->
                coordinator.edit(owner, query.text.toString())
                coordinator.review(owner)
            }
        }
        body.addView(review)
        body.addView(status)
        body.addView(selected)
        body.addView(results)
        body.addView(button(R.id.web_settings, if (provider == WebSearchProvider.MWMBL) R.string.web_mwmbl_settings else R.string.web_settings) {
            activity.startActivity(Intent(activity, WebSearchSettingsActivity::class.java))
        })
    }

    val provider: WebSearchProvider get() = coordinator.provider

    val busy: Boolean get() {
        main()
        return guarded(true) { coordinator.state().busy }
    }

    fun onResume() { main(); resumed = true }

    fun onPause() {
        main()
        resumed = false
        cancelAndClear()
    }

    fun openDraft(value: String): Boolean {
        main()
        if (!hasCurrentAccess() || FullSpeechConfirmation.blocksUserActions(activity)) return false
        return guarded(false) {
            if (coordinator.state().busy) return@guarded false
            detachAndClear()
            buildFields()
            body.visibility = View.VISIBLE
            connecting = true
            try { session = coordinator.attach(::render) } finally { connecting = false }
            val view = coordinator.state()
            render(view)
            if (view.state !is Core.State.Draft) return@guarded false
            query.setText(value)
            true
        }
    }

    fun cancelAndClear() {
        main()
        guarded(Unit) { detachAndClear() }
    }

    fun isCurrent(value: Source): Boolean {
        main()
        if (!hasCurrentAccess() || body.visibility != View.VISIBLE || source !== value || !value.authority.isValid) return false
        return guarded(false) {
            val view = coordinator.state()
            val credentials = coordinator.settingsStatus()
            if (view.busy || credentials.busy || credentials.error != null ||
                !value.matches(this, session, view.state, credentials.revision, generation)) return@guarded false
            val owner = session ?: return@guarded false
            val safe = coordinator.sourceUri(owner, value.item) ?: return@guarded false
            value.matchesUri(safe)
        }
    }

    private fun main() = check(Looper.myLooper() === Looper.getMainLooper())
    private fun hasCurrentAccess() = resumed && !faulted && hasAccess()
    private fun canAct() = hasCurrentAccess() && body.visibility == View.VISIBLE && !FullSpeechConfirmation.blocksUserActions(activity)

    /** Also used by the coordinator's sweep: no coordinator access is allowed here. */
    private fun revokeLocally() {
        val previous = source
        source = null
        generation = Any()
        selected.text = ""
        selected.visibility = View.GONE
        if (previous != null) onSourceRevoked?.invoke()
    }

    private fun retireSource() {
        val previous = source
        revokeLocally()
        previous?.let { coordinator.unregisterSourceAuthority(it.authority) }
    }

    private fun clearPrivateViews() {
        clearConfirmedQuery()
        query.text.clear()
        clearResults()
        selected.text = ""
        selected.visibility = View.GONE
        status.text = ""
        renderedState = null
    }

    private fun detachAndClear() {
        retireSummary()
        retireSource()
        uiGeneration = Any()
        val previous = session
        session = null
        connecting = false
        clearPrivateViews()
        clearCallbacks(body)
        body.visibility = View.GONE
        previous?.let { coordinator.detach(it) }
    }

    private fun failed() {
        // A typed failure is already unwound. Do not retry attach or obtain new authority.
        faulted = true
        uiGeneration = Any()
        revokeSummaryLocally()
        clearConfirmedQuery()
        revokeLocally()
        val previous = session
        session = null
        connecting = false
        clearPrivateViews()
        clearCallbacks(body)
        body.visibility = View.VISIBLE
        query.visibility = View.GONE
        review.visibility = View.GONE
        query.isEnabled = false
        review.isEnabled = false
        status.setText(R.string.web_restart_required)
        previous?.let {
            try { coordinator.detach(it) } catch (_: SourceAuthorityException) { /* Terminal local UI remains closed. */ }
        }
    }

    private inline fun <T> guarded(fallback: T, action: () -> T): T = try {
        action()
    } catch (_: SourceAuthorityException) {
        failed()
        fallback
    }

    private fun render(view: WebSearchCoordinator.ViewState) {
        if (!resumed || faulted || (!connecting && session == null)) return
        val state = view.state
        if (renderedState === state && renderedBusy == view.busy) return
        if (summary != null && (state !== renderedState || view.busy)) retireSummary()
        if (state is Core.State.Searching && confirmedQuery != null) {
            if (confirmedSearch == null) confirmedSearch = state.generation
            else if (confirmedSearch != state.generation) clearConfirmedQuery()
        }
        if (state is Core.State.Results) {
            if (confirmedSearch != null && (renderedState is Core.State.Searching || confirmedResults === state)) confirmedResults = state
            else clearConfirmedQuery()
        } else if (state !is Core.State.Searching && state !is Core.State.Stopping) clearConfirmedQuery()
        if (source != null && (state !== renderedState || view.busy)) retireSource()
        renderedState = state
        renderedBusy = view.busy
        if (state is Core.State.Review) recordSearchDiagnostic(
            { (activity.application as? SamanthaApplication)?.activeDeviceDiagnosticSink() }) {
            DeviceDiagnosticEvent.Stage(DiagnosticArea.SEARCH, DiagnosticStage.AWAITING_CONFIRMATION,
                DiagnosticCode.NONE, if (view.busy) DiagnosticFlag.YES else DiagnosticFlag.NO)
        }
        clearResults()
        if (state === Core.State.RestartRequired) query.text.clear()
        val editing = state is Core.State.Draft || state is Core.State.Error || state === Core.State.Cancelled || state is Core.State.EmptyResults
        query.visibility = if (editing) View.VISIBLE else View.GONE
        review.visibility = if (editing) View.VISIBLE else View.GONE
        review.isEnabled = !view.busy && state !== Core.State.RestartRequired
        query.isEnabled = !view.busy
        status.text = when (state) {
            is Core.State.Draft -> if (view.busy) activity.getString(R.string.web_loading) else ""
            is Core.State.Review -> activity.getString(if (provider == WebSearchProvider.MWMBL) R.string.web_mwmbl_consent else R.string.web_provider_consent)
            is Core.State.Searching -> activity.getString(R.string.web_searching)
            is Core.State.Stopping -> activity.getString(R.string.web_stopping)
            Core.State.Cancelled -> activity.getString(R.string.web_cancelled)
            Core.State.RestartRequired -> activity.getString(R.string.web_restart_required)
            is Core.State.Error -> activity.getString(if (provider == WebSearchProvider.MWMBL) mwmblErrorResource(state.code) else webErrorResource(state.code))
            is Core.State.EmptyResults -> activity.getString(if (state.reason == Core.EmptyReason.Empty) R.string.web_empty else R.string.web_no_safe)
            is Core.State.Results -> activity.getString(R.string.web_skipped, state.skipped)
        }
        when (state) {
            is Core.State.Review -> {
                results.addView(plain(R.id.web_review_query, state.query.value))
                results.addView(stateButton(R.id.web_confirm, R.string.web_confirm, state) { owner ->
                    confirmedQuery = state.query
                    coordinator.confirm(owner)
                })
                results.addView(stateButton(R.id.web_edit, R.string.web_edit, state) { owner ->
                    query.setText(state.query.value)
                    coordinator.edit(owner, state.query.value)
                })
                results.addView(stateButton(R.id.web_cancel, R.string.web_cancel, state) { owner ->
                    query.text.clear()
                    coordinator.cancel(owner)
                })
            }
            is Core.State.Searching, is Core.State.Stopping -> {
                query.text.clear()
                results.addView(stateButton(R.id.web_cancel, R.string.web_cancel, state) { owner -> coordinator.cancel(owner) })
            }
            is Core.State.Results -> {
                query.text.clear()
                state.items.forEachIndexed { index, item ->
                    results.addView(plain(View.NO_ID, item.title))
                    item.description?.let { results.addView(plain(View.NO_ID, it)) }
                    results.addView(plain(View.NO_ID, item.url))
                    if (requestSummary != null && summaryPreview(item, index + 1) == null)
                        results.addView(plain(View.NO_ID, activity.getString(R.string.web_summary_unavailable)))
                    results.addView(stateButton(View.NO_ID, R.string.web_open_source, state) { owner -> openSource(owner, item) })
                    if (onReadSource != null) results.addView(stateButton(View.NO_ID, R.string.web_read_source, state) { owner ->
                        selectSource(owner, state, item, index + 1)
                    })
                }
                if (requestSummary != null) results.addView(stateButton(R.id.web_summary_open, R.string.web_summary_open, state) { requestSummary?.invoke() })
                results.addView(stateButton(R.id.web_new_query, R.string.web_new_query, state) { openDraft("") })
            }
            is Core.State.Error, is Core.State.EmptyResults, Core.State.Cancelled ->
                results.addView(stateButton(R.id.web_new_query, R.string.web_new_query, state) { openDraft("") })
            else -> Unit
        }
        onChanged(view)
    }

    private fun selectSource(owner: WebSearchCoordinator.Session, state: Core.State.Results,
        item: WebSearchResult, ordinal: Int) {
        retireSummary()
        retireSource()
        val view = coordinator.state()
        val credentials = coordinator.settingsStatus()
        if (view.state !== state || view.busy || credentials.busy || credentials.error != null ||
            state.items.getOrNull(ordinal - 1) !== item) return
        val safe = coordinator.sourceUri(owner, item) ?: return
        val authority = coordinator.registerSourceAuthority(owner, item, ::revokeLocally) ?: return
        val next = Source.issue(item, ordinal, generation, authority, this, owner, state, credentials.revision, safe)
        source = next
        if (!isCurrent(next)) {
            retireSource()
            return
        }
        selected.text = activity.getString(R.string.web_selected_source, ordinal)
        selected.visibility = View.VISIBLE
        onReadSource?.invoke(next)
    }

    private fun openSource(owner: WebSearchCoordinator.Session, item: WebSearchResult) {
        val safe = coordinator.sourceUri(owner, item) ?: return
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safe)).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) { status.setText(R.string.web_error_browser_unavailable)
        } catch (_: SecurityException) { status.setText(R.string.web_error_browser_unavailable) }
    }

    private fun clearCallbacks(view: View) {
        if (view is Button) view.setOnClickListener(null)
        if (view is ViewGroup) for (index in 0 until view.childCount) clearCallbacks(view.getChildAt(index))
    }
    private fun clearResults() {
        fun clear(view: View) {
            if (view is TextView) view.text = ""
            if (view is Button) view.setOnClickListener(null)
            if (view is ViewGroup) for (index in 0 until view.childCount) clear(view.getChildAt(index))
        }
        clear(results)
        results.removeAllViews()
    }
    private fun plain(viewId: Int, value: String) = UiStyle.text(TextView(activity).apply {
        id = viewId
        text = value
        isSaveEnabled = false
        autoLinkMask = 0
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    })
    private fun button(viewId: Int, label: Int, action: () -> Unit) = Button(activity).apply {
        id = viewId
        setText(label)
        isSaveEnabled = false
        UiStyle.button(this)
        val expectedGeneration = uiGeneration
        setOnClickListener { if (uiGeneration === expectedGeneration && isShown && isEnabled && canAct()) guarded(Unit, action) }
    }
    private fun stateButton(viewId: Int, label: Int, expected: Core.State,
        action: (WebSearchCoordinator.Session) -> Unit): Button {
        val expectedGeneration = uiGeneration
        return button(viewId, label) {
            if (uiGeneration !== expectedGeneration || coordinator.state().state !== expected) return@button
            session?.let(action)
        }
    }
}
