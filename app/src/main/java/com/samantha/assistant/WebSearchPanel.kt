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
        body.addView(button(R.id.web_settings, R.string.web_settings) {
            activity.startActivity(Intent(activity, WebSearchSettingsActivity::class.java))
        })
    }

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
        query.text.clear()
        clearResults()
        selected.text = ""
        selected.visibility = View.GONE
        status.text = ""
        renderedState = null
    }

    private fun detachAndClear() {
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
        if (source != null && (state !== renderedState || view.busy)) retireSource()
        renderedState = state
        renderedBusy = view.busy
        clearResults()
        if (state === Core.State.RestartRequired) query.text.clear()
        val editing = state is Core.State.Draft || state is Core.State.Error || state === Core.State.Cancelled || state is Core.State.EmptyResults
        query.visibility = if (editing) View.VISIBLE else View.GONE
        review.visibility = if (editing) View.VISIBLE else View.GONE
        review.isEnabled = !view.busy && state !== Core.State.RestartRequired
        query.isEnabled = !view.busy
        status.text = when (state) {
            is Core.State.Draft -> if (view.busy) activity.getString(R.string.web_loading) else ""
            is Core.State.Review -> activity.getString(R.string.web_provider_consent)
            is Core.State.Searching -> activity.getString(R.string.web_searching)
            is Core.State.Stopping -> activity.getString(R.string.web_stopping)
            Core.State.Cancelled -> activity.getString(R.string.web_cancelled)
            Core.State.RestartRequired -> activity.getString(R.string.web_restart_required)
            is Core.State.Error -> activity.getString(webErrorResource(state.code))
            is Core.State.EmptyResults -> activity.getString(if (state.reason == Core.EmptyReason.Empty) R.string.web_empty else R.string.web_no_safe)
            is Core.State.Results -> activity.getString(R.string.web_skipped, state.skipped)
        }
        when (state) {
            is Core.State.Review -> {
                results.addView(plain(R.id.web_review_query, state.query.value))
                results.addView(stateButton(R.id.web_confirm, R.string.web_confirm, state) { owner -> coordinator.confirm(owner) })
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
                    results.addView(stateButton(View.NO_ID, R.string.web_open_source, state) { owner -> openSource(owner, item) })
                    if (onReadSource != null) results.addView(stateButton(View.NO_ID, R.string.web_read_source, state) { owner ->
                        selectSource(owner, state, item, index + 1)
                    })
                }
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
