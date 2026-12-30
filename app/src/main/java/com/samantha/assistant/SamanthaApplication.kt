package com.samantha.assistant

import android.app.Application
import android.content.ComponentCallbacks2

class SamanthaApplication : Application() {
    internal val captureBackendFactory: CaptureBackendFactory = AndroidCaptureBackendFactory()

    override fun onTrimMemory(level: Int) {
        val memoryObservation = MemoryResourceProbe.applicationTrim(level)
        VoiceAdmissionTrace.mark(VoiceAdmissionTrace.capture(), VoiceAdmissionEvent.CALLBACK,
            VoiceAdmissionOrigin.APPLICATION, stage = VoiceAdmissionStage.ENTER,
            reason = VoiceAdmissionReason.APP_TRIM, trim = level)
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            DictationCoordinator.cancelActive(VoiceAdmissionReason.APP_TRIM)
            LocalLlmCoordinator.get(this).cancel(traceReason = VoiceAdmissionReason.APP_TRIM)
        }
        MemoryResourceProbe.afterApplicationTrim(memoryObservation)
    }
    override fun onLowMemory() {
        VoiceAdmissionTrace.mark(VoiceAdmissionTrace.capture(), VoiceAdmissionEvent.CALLBACK,
            VoiceAdmissionOrigin.APPLICATION, stage = VoiceAdmissionStage.ENTER,
            reason = VoiceAdmissionReason.APP_LOW_MEMORY)
        super.onLowMemory()
        DictationCoordinator.cancelActive(VoiceAdmissionReason.APP_LOW_MEMORY)
        LocalLlmCoordinator.get(this).cancel(traceReason = VoiceAdmissionReason.APP_LOW_MEMORY)
    }
}
