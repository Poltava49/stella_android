package com.samantha.assistant

import android.app.Activity
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/** An untrusted assist request may open only a fresh, stopped foreground voice screen. */
class AssistEntryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            val action = intent?.action
            // Do not retain, inspect or forward the caller's context, extras, URI or grants.
            setIntent(Intent())
            if (action != Intent.ACTION_ASSIST) return

            val keyguard = getSystemService(KeyguardManager::class.java)
            if (keyguard.isDeviceLocked || keyguard.isKeyguardLocked) {
                explain(R.string.assist_entry_locked)
                return
            }
            if (AudioRuntime.ownership.snapshot.quarantined) {
                explain(R.string.speech_cleanup_error)
                return
            }
            if (AudioRuntime.isBusy() || AudioDiagnosticService.snapshot.running || DictationCoordinator.isBusy()) {
                explain(R.string.assist_entry_busy)
                return
            }

            // Reset the app's navigation task even when a legacy Voice was its root.
            val home = Intent(this, HomeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            val voice = Intent(this, VoiceInputActivity::class.java)
            try {
                startActivities(arrayOf(home, voice))
            } catch (_: ActivityNotFoundException) {
                explain(R.string.assist_entry_launch_failed)
            } catch (_: SecurityException) {
                explain(R.string.assist_entry_launch_failed)
            }
        } finally {
            // Theme.NoDisplay requires synchronous completion before onResume.
            finish()
        }
    }

    private fun explain(message: Int) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}
