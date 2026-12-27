package com.samantha.assistant

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

class WebSearchSettingsActivity : Activity() {
    private var injected: WebSearchCoordinator? = null
    private val coordinator get() = injected ?: WebSearchCoordinator.get(applicationContext)
    private var unsubscribe: (() -> Unit)? = null
    private lateinit var key: EditText
    private lateinit var status: TextView
    private lateinit var save: Button
    private lateinit var delete: Button
    private lateinit var confirmation: LinearLayout
    private var resumed = false
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(null)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        UiStyle.card(body)
        body.addView(UiStyle.heading(TextView(this).apply { setText(R.string.web_settings_title) }))
        status = UiStyle.text(TextView(this).apply { id = R.id.web_key_status; isSaveEnabled = false })
        body.addView(status)
        key = EditText(this).apply {
            id = R.id.web_key; setHint(R.string.web_key_hint)
            WebSearchActivity.privateField(this)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            transformationMethod = PasswordTransformationMethod.getInstance()
            UiStyle.field(this)
        }
        body.addView(key)
        save = button(R.id.web_save_key, R.string.web_save_key) {
            val chars = CharArray(key.length()) { key.text[it] }
            key.text.clear(); confirmation.visibility = View.GONE
            coordinator.replaceKey(chars)
        }
        body.addView(save)
        delete = button(R.id.web_delete_key, R.string.web_delete_key) { key.text.clear(); confirmation.visibility = View.VISIBLE }
        body.addView(delete)
        confirmation = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; isSaveEnabled = false }
        confirmation.addView(UiStyle.text(TextView(this).apply { setText(R.string.web_delete_warning); isSaveEnabled = false }))
        confirmation.addView(button(R.id.web_confirm_delete, R.string.web_confirm_delete) {
            confirmation.visibility = View.GONE; coordinator.deleteKey()
        })
        confirmation.addView(button(R.id.web_cancel, R.string.web_cancel) { confirmation.visibility = View.GONE })
        body.addView(confirmation)
        UiStyle.install(this, body)
    }
    override fun onResume() { super.onResume(); resumed = true; connect() }
    private fun connect() {
        unsubscribe = coordinator.observeStatus { value ->
            status.text = when {
                value.error != null -> getString(webErrorResource(value.error))
                value.busy -> getString(R.string.web_loading)
                value.configured -> getString(R.string.web_configured)
                else -> getString(R.string.web_not_configured)
            }
            save.isEnabled = !value.busy && value.error != com.samantha.core.WebSearchController.Code.RestartRequired
            key.isEnabled = save.isEnabled
            delete.isEnabled = save.isEnabled && value.configured
        }
    }
    override fun onPause() {
        resumed = false; unsubscribe?.invoke(); unsubscribe = null
        key.text.clear(); confirmation.visibility = View.GONE
        super.onPause()
    }
    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.clear() }
    internal fun bindForTest(value: WebSearchCoordinator) {
        unsubscribe?.invoke(); unsubscribe = null
        key.text.clear(); confirmation.visibility = View.GONE; injected = value
        if (resumed) connect()
    }
    private fun button(viewId: Int, label: Int, action: () -> Unit) = Button(this).apply {
        id = viewId; setText(label); isSaveEnabled = false; UiStyle.button(this)
        setOnClickListener { if (resumed && isEnabled) action() }
    }
}
