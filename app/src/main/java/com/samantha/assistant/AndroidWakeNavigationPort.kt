package com.samantha.assistant

import android.content.Context
import android.content.Intent

internal class AndroidWakeNavigationPort(context: Context) : WakeNavigationPort {
    private val application = context.applicationContext
    override fun openVoiceInput(lookupId: Long) {
        require(lookupId > 0) { "Invalid wake lookup" }
        application.startActivity(Intent(application, VoiceInputActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(EXTRA_LOOKUP_ID, lookupId))
    }
    companion object {
        internal const val EXTRA_LOOKUP_ID = "com.samantha.assistant.wake.LOOKUP_ID"
    }
}
