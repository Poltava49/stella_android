package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Read-only app summaries. Configuration changes require an explicit system-settings action. */
class SettingsActivity : Activity() {
    private lateinit var diagnosticControls: DeviceDiagnosticsControls
    private lateinit var microphone: TextView
    private lateinit var bluetooth: TextView
    private lateinit var notifications: TextView
    private lateinit var headset: TextView
    private lateinit var assistantRole: TextView
    private var dialog: AlertDialog? = null
    private lateinit var webStatus: TextView
    private var stopWebStatus: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = UiStyle.dp(context, 24)
            setPadding(padding, padding, padding, padding)
        }
        content.addView(UiStyle.heading(TextView(this).apply {
            id = R.id.shell_settings_title
            setText(R.string.shell_settings_title)
        }, onCoral = true))
        val access = card(content, R.string.shell_access_title)
        microphone = status(access, R.id.shell_permission_microphone)
        bluetooth = status(access, R.id.shell_permission_bluetooth)
        notifications = status(access, R.id.shell_permission_notifications)
        headset = status(access, R.id.shell_headset_status)
        action(access, R.id.shell_app_settings_button, R.string.shell_app_settings) {
            openSystem(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
        val assistant = card(content, R.string.assistant_title)
        assistantRole = status(assistant, R.id.assistant_status)
        assistant.addView(UiStyle.text(TextView(this).apply { setText(R.string.assistant_info) }))
        action(assistant, R.id.assistant_select_button, R.string.assistant_select) {
            openSystem(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
        }
        val voice = card(content, R.string.shell_voice_title)
        voice.addView(UiStyle.text(TextView(this).apply { setText(R.string.shell_local_voice_info) }))
        action(voice, R.id.shell_android_settings_button, R.string.shell_android_settings) {
            openSystem(Intent(Settings.ACTION_SETTINGS))
        }
        val keylessSearch = WebSearchCoordinator.get(this).provider == WebSearchProvider.MWMBL
        val search = card(content, if (keylessSearch) R.string.web_mwmbl_settings_title else R.string.web_settings_title)
        webStatus = status(search, R.id.web_key_status)
        action(search, R.id.web_settings_search, if (keylessSearch) R.string.web_mwmbl_settings else R.string.web_settings) {
            startActivity(Intent(this, WebSearchSettingsActivity::class.java))
        }
        val tools = card(content, R.string.shell_tools_title)
        tools.addView(UiStyle.text(TextView(this).apply { setText(R.string.shell_diagnostics_info) }))
        action(tools, R.id.shell_diagnostics_button, R.string.shell_diagnostics) {
            startActivity(Intent(this, MainActivity::class.java))
        }
        diagnosticControls = DeviceDiagnosticsControls(this, tools, savedInstanceState)
        val about = card(content, R.string.shell_design_title)
        about.addView(UiStyle.text(TextView(this).apply { setText(R.string.shell_design_credit) }))
        action(about, R.id.shell_license_button, R.string.shell_license) {
            val notice = listOf(
                "OS1 interface" to R.raw.os1_license,
                "llama.cpp" to R.raw.llama_license,
                "Qwen3" to R.raw.qwen_license,
            ).joinToString("\n\n") { (name, resource) ->
                name + "\n\n" + resources.openRawResource(resource).bufferedReader(Charsets.UTF_8).use { it.readText() }
            }
            dialog?.dismiss()
            dialog = AlertDialog.Builder(this)
                .setTitle(R.string.shell_license)
                .setMessage(notice)
                .setPositiveButton(R.string.shell_close, null)
                .show()
        }
        UiStyle.install(this, content, Destination.SETTINGS)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        diagnosticControls.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        diagnosticControls.result(requestCode, resultCode, data)
    }

    private fun card(content: LinearLayout, title: Int): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = UiStyle.dp(context, 16)
            }
        }
        UiStyle.card(card)
        card.addView(UiStyle.heading(TextView(this).apply { setText(title) }))
        content.addView(card)
        return card
    }

    private fun status(card: LinearLayout, viewId: Int): TextView =
        UiStyle.text(TextView(this).apply {
            id = viewId
            setPadding(0, UiStyle.dp(context, 8), 0, UiStyle.dp(context, 8))
        }).also { card.addView(it) }

    private fun action(card: LinearLayout, viewId: Int, title: Int, action: () -> Unit) {
        card.addView(UiStyle.button(Button(this).apply {
            id = viewId
            setText(title)
            setOnClickListener { action() }
        }))
    }

    private fun openSystem(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            unavailable()
        } catch (_: SecurityException) {
            unavailable()
        }
    }

    private fun unavailable() {
        dialog?.dismiss()
        dialog = AlertDialog.Builder(this)
            .setMessage(R.string.shell_settings_unavailable)
            .setPositiveButton(R.string.shell_close, null)
            .show()
    }

    private fun permission(label: Int, name: String): String = getString(R.string.shell_permission_state,
        getString(label), getString(if (ShellStatus.granted(this, name))
            R.string.shell_permission_allowed else R.string.shell_permission_denied))

    override fun onResume() {
        super.onResume()
        diagnosticControls.resume()
        val web = WebSearchCoordinator.get(this)
        stopWebStatus = web.observeStatus { value ->
            webStatus.setText(when {
                value.error != null -> if (web.provider == WebSearchProvider.MWMBL) mwmblErrorResource(value.error) else R.string.web_error_credential_storage_error
                value.busy -> R.string.web_loading
                value.configured -> if (web.provider == WebSearchProvider.MWMBL) R.string.web_mwmbl_configured else R.string.web_configured
                else -> R.string.web_not_configured
            })
        }
        microphone.text = permission(R.string.shell_microphone, Manifest.permission.RECORD_AUDIO)
        bluetooth.text = permission(R.string.shell_bluetooth, Manifest.permission.BLUETOOTH_CONNECT)
        notifications.text = permission(R.string.shell_notifications, Manifest.permission.POST_NOTIFICATIONS)
        headset.setText(ShellStatus.headset(this))
        assistantRole.setText(assistantStatus())
    }

    private fun assistantStatus(): Int = try {
        val roles = getSystemService(RoleManager::class.java)
        when {
            roles == null || !roles.isRoleAvailable(RoleManager.ROLE_ASSISTANT) -> R.string.assistant_role_unavailable
            roles.isRoleHeld(RoleManager.ROLE_ASSISTANT) -> R.string.assistant_role_held
            else -> R.string.assistant_role_not_held
        }
    } catch (_: SecurityException) {
        R.string.assistant_role_unknown
    }

    override fun onPause() {
        stopWebStatus?.invoke()
        stopWebStatus = null
        diagnosticControls.pause()
        super.onPause()
    }

    override fun onDestroy() {
        diagnosticControls.dispose()
        super.onDestroy()
    }

    override fun onStop() {
        dialog?.dismiss()
        dialog = null
        super.onStop()
    }
}
