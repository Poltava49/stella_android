package com.samantha.assistant

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.samantha.core.WebSearchController as Core

/** A manual, transient search screen. No voice, history or background request restoration. */
class WebSearchActivity : Activity() {
    private var injected: WebSearchCoordinator? = null
    private val coordinator get() = injected ?: WebSearchCoordinator.get(applicationContext)
    private lateinit var panel: WebSearchPanel
    private lateinit var body: LinearLayout
    private var resumed = false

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
        panel = createPanel()
        UiStyle.install(this, body)
    }
    private fun createPanel() = WebSearchPanel(this, body, coordinator, { resumed }, {}, null)
    override fun onResume() {
        super.onResume()
        resumed = true
        panel.onResume()
        panel.openDraft("")
    }
    override fun onPause() {
        resumed = false
        panel.onPause()
        super.onPause()
    }
    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.clear() }
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (FullSpeechConfirmation.blocksUserActions(this)) return
        try {
            if (coordinator.state().state is Core.State.Review) panel.openDraft("") else super.onBackPressed()
        } catch (_: SourceAuthorityException) {
            panel.cancelAndClear()
        }
    }
    /** Instrumentation-only binding; the production process singleton is never replaced. */
    internal fun bindForTest(value: WebSearchCoordinator) {
        check(android.os.Looper.myLooper() === android.os.Looper.getMainLooper())
        panel.onPause()
        body.removeViews(1, body.childCount - 1)
        injected = value
        panel = createPanel()
        if (resumed) {
            panel.onResume()
            panel.openDraft("")
        }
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
