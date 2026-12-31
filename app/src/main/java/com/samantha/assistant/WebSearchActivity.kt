package com.samantha.assistant

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.samantha.core.WebSearchController as Core

/** A manual, transient search screen. No voice, history or background request restoration. */
class WebSearchActivity : Activity() {
    private var injected: WebSearchCoordinator? = null
    private val coordinator get() = injected ?: WebSearchCoordinator.get(applicationContext)
    private lateinit var panel: WebSearchPanel
    private var summary: WebSearchSummaryBinding? = null
    private lateinit var body: LinearLayout
    private var resumed = false
    private var resumeEntry: LinearLayout? = null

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
    private fun createPanel(): WebSearchPanel {
        val created = WebSearchPanel(this, body, coordinator, { resumed }, { summary?.onSearchChanged() }, null)
        summary = WebSearchSummaryBinding(this, body, created, { resumed && hasWindowFocus() })
        return created
    }
    override fun onResume() {
        super.onResume()
        resumed = true
        panel.onResume()
        summary?.onResume()
        openManualDraft()
    }
    override fun onPause() {
        resumed = false
        clearResumeEntry()
        summary?.onPause()
        panel.onPause()
        super.onPause()
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        summary?.onFocusChanged(hasFocus)
    }
    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.clear() }
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (FullSpeechConfirmation.blocksUserActions(this)) return
        if (summary?.back() == true) return
        try {
            if (coordinator.state().state is Core.State.Review) openManualDraft() else super.onBackPressed()
        } catch (_: SourceAuthorityException) {
            panel.cancelAndClear()
        }
    }
    /** Instrumentation-only binding; the production process singleton is never replaced. */
    internal fun bindForTest(value: WebSearchCoordinator) {
        check(android.os.Looper.myLooper() === android.os.Looper.getMainLooper())
        summary?.onPause()
        summary = null
        panel.onPause()
        clearResumeEntry()
        body.removeViews(1, body.childCount - 1)
        injected = value
        panel = createPanel()
        if (resumed) {
            panel.onResume()
            summary?.onResume()
            openManualDraft()
        }
    }
    private fun openManualDraft() {
        clearResumeEntry()
        if (panel.openDraft("")) return
        // Busy cleanup cannot queue a session/import. Keep a fresh, explicit way back to Draft.
        if (!resumed || findViewById<View>(R.id.web_panel).visibility == View.VISIBLE) return
        val entry = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isSaveEnabled = false
        }
        entry.addView(UiStyle.text(TextView(this).apply {
            id = R.id.web_resume_status
            setText(R.string.web_resume_wait)
            isSaveEnabled = false
        }))
        entry.addView(Button(this).apply {
            id = R.id.web_resume_query
            setText(R.string.web_new_query)
            isSaveEnabled = false
            UiStyle.button(this)
            setOnClickListener {
                if (resumed && resumeEntry === entry && isShown &&
                    !FullSpeechConfirmation.blocksUserActions(this@WebSearchActivity)) openManualDraft()
            }
        })
        resumeEntry = entry
        body.addView(entry)
    }
    private fun clearResumeEntry() {
        val entry = resumeEntry
        resumeEntry = null
        if (entry != null) {
            for (index in 0 until entry.childCount) entry.getChildAt(index).setOnClickListener(null)
            body.removeView(entry)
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
