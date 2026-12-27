package com.samantha.assistant

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.samantha.core.WebSearchController as Core
import com.samantha.core.WebSearchResult

/** A manual, transient search screen. No voice, history or background request restoration. */
class WebSearchActivity : Activity() {
    private var injected: WebSearchCoordinator? = null
    private val coordinator get() = injected ?: WebSearchCoordinator.get(applicationContext)
    private var session: WebSearchCoordinator.Session? = null
    private lateinit var query: EditText
    private lateinit var body: LinearLayout
    private lateinit var status: TextView
    private lateinit var review: Button
    private lateinit var results: LinearLayout
    private var resumed = false
    private var renderedState: Core.State? = null
    private var renderedBusy = false
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(null)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        UiStyle.card(body)
        body.addView(UiStyle.heading(TextView(this).apply { setText(R.string.web_title) }))
        query = EditText(this).apply {
            id = R.id.web_query
            setHint(R.string.web_query_hint)
            privateField(this)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            minLines = 2
            UiStyle.field(this)
        }
        body.addView(query)
        review = button(R.id.web_review, R.string.web_review) {
            session?.let { coordinator.edit(it, query.text.toString()); coordinator.review(it) }
        }
        body.addView(review)
        status = plain(R.id.web_status, "").apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        body.addView(status)
        results = LinearLayout(this).apply {
            id = R.id.web_results; orientation = LinearLayout.VERTICAL; isSaveEnabled = false
        }
        body.addView(results)
        body.addView(button(R.id.web_settings, R.string.web_settings) {
            startActivity(Intent(this, WebSearchSettingsActivity::class.java))
        })
        UiStyle.install(this, body)
    }
    override fun onResume() { super.onResume(); resumed = true; connect() }
    private fun connect() { if (session == null) session = coordinator.attach(::render) }
    override fun onPause() {
        resumed = false
        session?.let { coordinator.detach(it) }; session = null
        query.text.clear(); results.removeAllViews(); status.text = ""; renderedState = null
        super.onPause()
    }
    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.clear() }
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        val state = coordinator.state().state
        if (state is Core.State.Review) startOver() else super.onBackPressed()
    }
    /** Instrumentation-only binding; the production process singleton is never replaced. */
    internal fun bindForTest(value: WebSearchCoordinator) {
        check(android.os.Looper.myLooper() === android.os.Looper.getMainLooper())
        session?.let { coordinator.detach(it) }; session = null
        query.text.clear(); results.removeAllViews(); renderedState = null; injected = value
        if (resumed) connect()
    }
    private fun startOver() {
        session?.let { coordinator.detach(it) }; session = null
        query.text.clear(); results.removeAllViews()
        if (resumed) connect()
    }
    private fun render(view: WebSearchCoordinator.ViewState) {
        val state = view.state
        if (renderedState === state && renderedBusy == view.busy) return
        renderedState = state; renderedBusy = view.busy
        results.removeAllViews()
        val editing = state is Core.State.Draft || state is Core.State.Error || state === Core.State.Cancelled || state is Core.State.EmptyResults
        query.visibility = if (editing) View.VISIBLE else View.GONE
        review.visibility = if (editing) View.VISIBLE else View.GONE
        review.isEnabled = !view.busy && state !== Core.State.RestartRequired
        query.isEnabled = !view.busy
        status.text = when (state) {
            is Core.State.Draft -> if (view.busy) getString(R.string.web_loading) else ""
            is Core.State.Review -> getString(R.string.web_provider_consent)
            is Core.State.Searching -> getString(R.string.web_searching)
            is Core.State.Stopping -> getString(R.string.web_stopping)
            Core.State.Cancelled -> getString(R.string.web_cancelled)
            Core.State.RestartRequired -> getString(R.string.web_restart_required)
            is Core.State.Error -> getString(webErrorResource(state.code))
            is Core.State.EmptyResults -> getString(if (state.reason == Core.EmptyReason.Empty) R.string.web_empty else R.string.web_no_safe)
            is Core.State.Results -> getString(R.string.web_skipped, state.skipped)
        }
        when (state) {
            is Core.State.Review -> {
                results.addView(plain(R.id.web_review_query, state.query.value))
                results.addView(button(R.id.web_confirm, R.string.web_confirm) { session?.let { coordinator.confirm(it) } })
                results.addView(button(R.id.web_edit, R.string.web_edit) {
                    query.setText(state.query.value)
                    session?.let { coordinator.edit(it, state.query.value) }
                })
                results.addView(button(R.id.web_cancel, R.string.web_cancel) { query.text.clear(); session?.let { coordinator.cancel(it) } })
            }
            is Core.State.Searching, is Core.State.Stopping -> {
                query.text.clear()
                results.addView(button(R.id.web_cancel, R.string.web_cancel) { session?.let { coordinator.cancel(it) } })
            }
            is Core.State.Results -> {
                query.text.clear()
                state.items.forEach { item ->
                    results.addView(plain(View.NO_ID, item.title))
                    item.description?.let { results.addView(plain(View.NO_ID, it)) }
                    results.addView(plain(View.NO_ID, item.url))
                    results.addView(button(View.NO_ID, R.string.web_open_source) { openSource(item) })
                }
                results.addView(button(R.id.web_new_query, R.string.web_new_query, ::startOver))
            }
            is Core.State.Error, is Core.State.EmptyResults, Core.State.Cancelled ->
                results.addView(button(R.id.web_new_query, R.string.web_new_query, ::startOver))
            else -> Unit
        }
    }
    private fun openSource(item: WebSearchResult) {
        val owner = session ?: return
        val safe = coordinator.sourceUri(owner, item) ?: return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safe)).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) { status.setText(R.string.web_error_browser_unavailable)
        } catch (_: SecurityException) { status.setText(R.string.web_error_browser_unavailable) }
    }
    private fun plain(viewId: Int, value: String) = UiStyle.text(TextView(this).apply {
        id = viewId; text = value; isSaveEnabled = false; autoLinkMask = 0
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    })
    private fun button(viewId: Int, label: Int, action: () -> Unit) = Button(this).apply {
        id = viewId; setText(label); isSaveEnabled = false; UiStyle.button(this)
        setOnClickListener { if (resumed) action() }
    }
    companion object {
        internal fun privateField(field: EditText) {
            field.isSaveEnabled = false; field.isSaveFromParentEnabled = false
            field.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            field.imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }
    }
}

internal fun webErrorResource(code: Core.Code): Int = when (code) {
    Core.Code.InvalidQuery -> R.string.web_error_invalid_query
    Core.Code.SetupRequired -> R.string.web_error_setup_required
    Core.Code.CredentialStorageError -> R.string.web_error_credential_storage_error
    Core.Code.AuthenticationFailed -> R.string.web_error_authentication_failed
    Core.Code.RateLimited -> R.string.web_error_rate_limited
    Core.Code.ProviderUnavailable -> R.string.web_error_provider_unavailable
    Core.Code.RequestRejected -> R.string.web_error_request_rejected
    Core.Code.RedirectRejected -> R.string.web_error_redirect_rejected
    Core.Code.NetworkError -> R.string.web_error_network_error
    Core.Code.TlsError -> R.string.web_error_tls_error
    Core.Code.Timeout -> R.string.web_error_timeout
    Core.Code.ResponseLimit -> R.string.web_error_response_limit
    Core.Code.InvalidResponse -> R.string.web_error_invalid_response
    Core.Code.BrowserUnavailable -> R.string.web_error_browser_unavailable
    Core.Code.Busy -> R.string.web_error_busy
    Core.Code.RestartRequired -> R.string.web_error_restart_required
}
