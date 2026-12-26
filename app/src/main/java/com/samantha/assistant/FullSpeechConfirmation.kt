package com.samantha.assistant

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher

/** Same-window modal; detached objects retain current model state, never a saved model snapshot. */
internal class FullSpeechConfirmation(private val activity: Activity) {
    private class Child(val index: Int, val view: View, val params: ViewGroup.LayoutParams, val importance: Int)
    private class Attempt(var positive: (() -> Unit)?, var negative: (() -> Unit)?) {
        fun clear() { positive = null; negative = null }
    }
    private var root: LinearLayout? = null
    private var panel: ScrollView? = null
    private var children: List<Child> = emptyList()
    private var attempt: Attempt? = null
    private var back: OnBackInvokedCallback? = null
    val visible: Boolean get() = panel != null

    fun show(confirm: () -> Unit, cancel: () -> Unit) {
        if (visible) return
        val host = activity.findViewById<LinearLayout>(R.id.os1_root) ?: return
        activity.getSystemService(InputMethodManager::class.java)
            .hideSoftInputFromWindow(host.windowToken, 0)
        val currentAttempt = Attempt(confirm, cancel)
        attempt = currentAttempt; root = host
        children = (0 until host.childCount).map { index ->
            val view = host.getChildAt(index)
            Child(index, view, view.layoutParams, view.importantForAccessibility)
        }
        children.forEach { it.view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        host.removeAllViews()
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            UiStyle.card(this)
        }
        content.addView(UiStyle.heading(TextView(activity).apply {
            id = R.id.full_speech_consent_title
            setText(R.string.full_speech_consent_title)
            isFocusableInTouchMode = true
        }))
        content.addView(UiStyle.text(TextView(activity).apply {
            id = R.id.full_speech_consent_warning
            setText(R.string.full_speech_consent_message)
        }))
        fun action(idValue: Int, label: Int, accept: Boolean) = Button(activity).apply {
            id = idValue; setText(label); UiStyle.button(this, primary = accept)
            setOnClickListener {
                if (!visible || attempt !== currentAttempt) return@setOnClickListener
                val callback = if (accept) currentAttempt.positive else currentAttempt.negative
                // Consume before callbacks, including cached double clicks.
                attempt = null; currentAttempt.clear()
                callback?.invoke()
            }
        }
        content.addView(action(R.id.full_speech_consent_confirm, R.string.full_speech_read, true))
        content.addView(action(R.id.full_speech_consent_cancel, R.string.full_speech_cancel, false))
        val view = ScrollView(activity).apply {
            id = R.id.full_speech_consent_panel
            isSaveEnabled = false
            isFillViewport = true
            accessibilityPaneTitle = activity.getString(R.string.full_speech_consent_title)
            addView(content)
        }
        panel = view
        host.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val callback = OnBackInvokedCallback {
            if (attempt === currentAttempt) {
                val action = currentAttempt.negative
                attempt = null; currentAttempt.clear()
                action?.invoke()
            }
        }
        back = callback
        activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback)
        content.getChildAt(0).requestFocus()
    }

    fun close() {
        back?.let { activity.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
        back = null; attempt?.clear(); attempt = null
        val host = root
        val view = panel
        panel = null; root = null
        val retained = children; children = emptyList()
        if (host != null) {
            if (view?.parent === host) host.removeView(view)
            val current = activity.findViewById<View>(R.id.os1_root) === host && !activity.isDestroyed
            retained.forEach { child ->
                child.view.importantForAccessibility = child.importance
                if (current && child.view.parent == null) host.addView(child.view, child.index, child.params)
            }
            if (current) activity.findViewById<View>(R.id.full_speech_refresh)?.takeIf { it.isShown && it.isEnabled }?.requestFocus()
        }
        view?.removeAllViews()
    }

    companion object {
        fun blocksUserActions(activity: Activity): Boolean =
            activity.findViewById<View>(R.id.full_speech_consent_panel)?.isShown == true
    }
}
