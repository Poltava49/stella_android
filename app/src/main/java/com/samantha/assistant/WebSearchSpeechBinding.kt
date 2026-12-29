package com.samantha.assistant

import android.app.Activity
import android.widget.LinearLayout
import com.samantha.core.WebSearchNarration
import com.samantha.core.WebSearchNarrationError
import com.samantha.core.WebSearchNarrationPreparation

/** Main validates identity; the audio worker reads only this cache and the monotonic lease. */
internal class WebSearchSpeechBinding(activity: Activity, layout: LinearLayout, private val panel: WebSearchPanel) {
    @Volatile private var access = false
    @Volatile private var authority: WebSearchCoordinator.SourceAuthority? = null
    private var selected: WebSearchPanel.Source? = null
    private var resumed = false
    private var focused = false
    private val sourceAccess = { access && authority?.isValid == true }
    private val controls = FullSpeechControls(activity, layout, "web-search-result",
        cachedSourceAccess = sourceAccess, additionalAccess = sourceAccess)

    fun select(source: WebSearchPanel.Source): WebSearchNarrationError? {
        onSourceRevoked()
        if (!resumed || !focused || !panel.isCurrent(source)) return WebSearchNarrationError.INVALID_SOURCE
        return when (val prepared = WebSearchNarration.prepare(source.ordinal, source.item)) {
            is WebSearchNarrationPreparation.Rejected -> prepared.error
            is WebSearchNarrationPreparation.Ready -> {
                selected = source
                authority = source.authority
                access = true
                controls.offer(source.generation, prepared.text)
                null
            }
        }
    }
    fun onSourceRevoked() {
        access = false
        authority = null
        selected = null
        controls.clear()
    }
    fun onSearchChanged() {
        val current = selected ?: return
        if (!resumed || !focused || !panel.isCurrent(current)) onSourceRevoked()
    }
    fun onResume() { resumed = true; controls.onResume() }
    fun onPause() { resumed = false; focused = false; onSourceRevoked(); controls.onPause() }
    fun onFocusChanged(value: Boolean) {
        focused = value
        if (!value) onSourceRevoked()
        controls.onFocusChanged(value)
    }
    fun clear() = onSourceRevoked()
}
