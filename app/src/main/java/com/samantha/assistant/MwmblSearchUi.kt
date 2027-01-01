package com.samantha.assistant

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Static provider attribution only. Links never contain a query, source token or private payload. */
internal object MwmblSearchUi {
    fun add(activity: Activity, layout: LinearLayout, changed: Boolean = false, canOpen: () -> Boolean) {
        fun text(resource: Int) = layout.addView(UiStyle.text(TextView(activity).apply {
            setText(resource); isSaveEnabled = false; autoLinkMask = 0
        }))
        text(R.string.web_mwmbl_attribution)
        if (changed) text(R.string.web_mwmbl_changed)
        fun link(resource: Int, url: String) {
            layout.addView(UiStyle.button(Button(activity).apply {
                setText(resource); isSaveEnabled = false; isAllCaps = false
                setOnClickListener {
                    if (!isShown || !isEnabled || !canOpen() || FullSpeechConfirmation.blocksUserActions(activity)) return@setOnClickListener
                    try { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)) }
                    catch (_: ActivityNotFoundException) { /* No fallback or automatic network operation. */ }
                    catch (_: SecurityException) { /* Keep the same screen when no permitted browser exists. */ }
                }
            }))
        }
        link(R.string.web_mwmbl_provider, "https://mwmbl.org/")
        link(R.string.web_mwmbl_terms, "https://developer.mwmbl.org/terms/")
        link(R.string.web_mwmbl_license, "https://creativecommons.org/licenses/by-nc-sa/4.0/")
    }
}

internal fun mwmblErrorResource(code: com.samantha.core.WebSearchController.Code): Int = when (code) {
    com.samantha.core.WebSearchController.Code.RateLimited -> R.string.web_mwmbl_rate_limited
    com.samantha.core.WebSearchController.Code.ProviderUnavailable -> R.string.web_mwmbl_unavailable
    com.samantha.core.WebSearchController.Code.RequestRejected,
    com.samantha.core.WebSearchController.Code.AuthenticationFailed,
    com.samantha.core.WebSearchController.Code.SetupRequired -> R.string.web_mwmbl_rejected
    com.samantha.core.WebSearchController.Code.NetworkError -> R.string.web_mwmbl_network
    com.samantha.core.WebSearchController.Code.TlsError -> R.string.web_mwmbl_tls
    com.samantha.core.WebSearchController.Code.InvalidResponse -> R.string.web_mwmbl_invalid
    else -> webErrorResource(code)
}
