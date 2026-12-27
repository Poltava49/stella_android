package com.samantha.assistant

import com.samantha.core.DictationPhase

@Suppress("UNUSED_PARAMETER")
internal object VoiceAdmissionTrace {
    fun capture(): VoiceAdmissionTraceContext? = null
    fun mark(context: VoiceAdmissionTraceContext?, event: VoiceAdmissionEvent, origin: VoiceAdmissionOrigin, stage: VoiceAdmissionStage? = null, reason: VoiceAdmissionReason? = null, host: Int? = null, trim: Int? = null, phase: DictationPhase? = null, status: LocalLlmCoordinator.Status? = null, result: VoiceAdmissionResult? = null, current: Boolean? = null, submitted: Boolean? = null, cancelled: Boolean? = null, permissions: Boolean? = null, unlocked: Boolean? = null) = Unit
}
