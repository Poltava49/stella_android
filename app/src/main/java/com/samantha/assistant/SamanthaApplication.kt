package com.samantha.assistant

import android.app.Application
import android.content.ComponentCallbacks2

class SamanthaApplication : Application() {
    override fun onTrimMemory(level: Int) {
        VoiceAdmissionTrace.mark(VoiceAdmissionTrace.capture(), VoiceAdmissionEvent.CALLBACK,
            VoiceAdmissionOrigin.APPLICATION, stage = VoiceAdmissionStage.ENTER,
            reason = VoiceAdmissionReason.APP_TRIM, trim = level)
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            DictationCoordinator.cancelActive()
            LocalLlmCoordinator.get(this).cancel()
        }
    }
    override fun onLowMemory() {
        VoiceAdmissionTrace.mark(VoiceAdmissionTrace.capture(), VoiceAdmissionEvent.CALLBACK,
            VoiceAdmissionOrigin.APPLICATION, stage = VoiceAdmissionStage.ENTER,
            reason = VoiceAdmissionReason.APP_LOW_MEMORY)
        super.onLowMemory()
        DictationCoordinator.cancelActive()
        LocalLlmCoordinator.get(this).cancel()
    }
}
