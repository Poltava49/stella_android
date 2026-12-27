package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Public entry point. Opening this screen never starts an audio session. */
class HomeActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private var visible = false
    private var lastStatus: Int? = null
    private val update = object : Runnable {
        override fun run() {
            if (!visible) return
            val next = ShellStatus.home(this@HomeActivity)
            if (next != lastStatus) {
                status.setText(next)
                lastStatus = next
            }
            handler.postDelayed(this, 1_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Short windows reserve their first viewport for actions rather than decoration.
        val compactHeight = resources.configuration.screenHeightDp < 480
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = UiStyle.dp(context, if (compactHeight) 16 else 24)
            setPadding(padding, padding, padding, padding)
        }
        val title = UiStyle.heading(TextView(this).apply {
            id = R.id.shell_home_title
            setText(R.string.app_name)
            textAlignment = android.view.View.TEXT_ALIGNMENT_CENTER
        }, onCoral = true)
        val presence = PresenceView(this).apply {
            id = R.id.shell_presence
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, UiStyle.dp(context, 128))
        }
        if (!compactHeight) {
            content.addView(title)
            content.addView(presence)
        }
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        UiStyle.card(panel)
        val greeting = UiStyle.heading(TextView(this).apply { setText(R.string.shell_home_greeting) })
        if (!compactHeight) panel.addView(greeting)
        status = UiStyle.text(TextView(this).apply {
            id = R.id.shell_home_status
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
            setPadding(0, 0, 0, UiStyle.dp(context, 16))
        }, color = Palette.MUTED)
        if (!compactHeight) panel.addView(status)
        panel.addView(UiStyle.button(Button(this).apply {
            id = R.id.shell_say_button
            setText(R.string.shell_say)
            setOnClickListener { startActivity(Intent(this@HomeActivity, VoiceInputActivity::class.java)) }
        }, primary = true))
        panel.addView(UiStyle.button(Button(this).apply {
            id = R.id.llm_open_button
            setText(R.string.llm_title)
            setOnClickListener { startActivity(Intent(this@HomeActivity, LocalAnswerActivity::class.java)) }
        }))
        panel.addView(UiStyle.button(Button(this).apply {
            id = R.id.web_home_search
            setText(R.string.web_title)
            setOnClickListener { startActivity(Intent(this@HomeActivity, WebSearchActivity::class.java)) }
        }))
        if (compactHeight) {
            panel.addView(greeting)
            panel.addView(status)
        }
        panel.addView(UiStyle.text(TextView(this).apply {
            setText(R.string.shell_manual_start)
            setPadding(0, UiStyle.dp(context, 12), 0, 0)
        }, color = Palette.MUTED))
        content.addView(panel)
        if (compactHeight) {
            content.addView(title)
            content.addView(presence)
        }
        UiStyle.install(this, content, Destination.HOME)
        // A recreated Home starts with its actions; portrait offsets do not fit a short window.
        findViewById<android.widget.ScrollView>(R.id.os1_scroll).isSaveEnabled = false
    }

    override fun onResume() {
        super.onResume()
        visible = true
        handler.post(update)
    }

    override fun onPause() {
        visible = false
        handler.removeCallbacks(update)
        super.onPause()
    }

    override fun onStop() {
        handler.removeCallbacks(update)
        super.onStop()
    }
}

/** Passive summaries only; native routing remains the existing voice screen's responsibility. */
internal object ShellStatus {
    fun granted(activity: Activity, permission: String): Boolean =
        activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun headset(activity: Activity): Int {
        if (!granted(activity, Manifest.permission.BLUETOOTH_CONNECT)) return R.string.shell_headset_access
        return try {
            if (activity.getSystemService(AudioManager::class.java).availableCommunicationDevices.any(::isHeadset))
                R.string.shell_headset_available else R.string.shell_headset_missing
        } catch (_: SecurityException) {
            R.string.shell_headset_access
        }
    }

    fun home(activity: Activity): Int = when {
        AudioRuntime.ownership.snapshot.quarantined -> R.string.speech_cleanup_error
        AudioRuntime.isBusy() || AudioDiagnosticService.snapshot.running || DictationCoordinator.isBusy() ->
            R.string.shell_audio_busy
        !granted(activity, Manifest.permission.RECORD_AUDIO) ||
            !granted(activity, Manifest.permission.BLUETOOTH_CONNECT) ||
            !granted(activity, Manifest.permission.POST_NOTIFICATIONS) -> R.string.shell_access_required
        else -> headset(activity)
    }
}
