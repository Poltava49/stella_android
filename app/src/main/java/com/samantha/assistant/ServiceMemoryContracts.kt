package com.samantha.assistant

import com.samantha.core.FullSpeechSession
import com.samantha.core.MemoryCommandResult
import com.samantha.core.MemoryEffectGuard

// Declarations do not issue authority. Concrete implementations belong privately to their actual
// cycle/UI/storage owners, whose addressed readers must verify retained reference associations.
internal enum class ServiceMemoryOperation { SAVE, SEARCH }
internal sealed interface ServiceMemoryRequest {
    val operation: ServiceMemoryOperation
    fun readArgument(): String?
}
internal sealed interface ServiceMemoryAccess : MemoryEffectGuard
internal sealed interface ServiceMemoryUiAction
internal sealed interface ServiceMemorySelection
internal sealed interface ServiceMemoryCompletion
internal sealed interface ServiceMemoryResult {
    val result: MemoryCommandResult?
    val cleanup: ServiceVoiceIoSettlement
}
internal enum class ServiceMemoryUiDecision { EXECUTE, SELECT_NOTE, CANCEL }
internal sealed interface ServiceMemoryUiRead {
    val decision: ServiceMemoryUiDecision
    val selection: ServiceMemorySelection?
}
internal sealed interface ServiceMemoryReadConsent
internal sealed interface ServiceMemoryReadBinding {
    fun confirmed(consent: ServiceMemoryReadConsent)
    fun dismissed()
}

/** Notification only: actual addressed readers retain all cleanup and result authority. */
internal interface ServiceMemoryObserver {
    fun uiAction(registration: ServiceVoiceRegistration, action: ServiceMemoryUiAction)
    fun memorySettled(registration: ServiceVoiceRegistration, completion: ServiceMemoryCompletion)
    fun readSettled(registration: ServiceVoiceRegistration)
}

/** Only the private current cycle implementation may bind actual mode/selection and speak guards. */
internal sealed interface ServiceMemoryReadAccess {
    val mode: ServiceVoiceOutputModeBinding
    fun isCurrent(): Boolean
    fun beforeSpeak(session: FullSpeechSession, chunk: String, utteranceId: String): Boolean
}

internal sealed interface ServiceMemoryReadCleanup {
    val output: ServiceVoiceOutputResult?
    val cleanup: ServiceVoiceIoSettlement
}
internal interface ServiceMemoryUiPort {
    fun present(registration: ServiceVoiceRegistration, request: ServiceMemoryRequest)
    fun takeAction(registration: ServiceVoiceRegistration, action: ServiceMemoryUiAction): ServiceMemoryUiRead?
    fun showResult(registration: ServiceVoiceRegistration, result: ServiceMemoryResult)
    fun readSelection(registration: ServiceVoiceRegistration): ServiceMemorySelection?
    fun offerRead(
        registration: ServiceVoiceRegistration,
        selection: ServiceMemorySelection,
        access: ServiceMemoryReadAccess,
    )
    fun readMode(registration: ServiceVoiceRegistration): ServiceVoiceOutputModeObservation?
    fun takeReadCleanup(registration: ServiceVoiceRegistration): ServiceMemoryReadCleanup?
    fun stop(registration: ServiceVoiceRegistration)
}

internal interface ServiceMemoryAdapter {
    fun start(registration: ServiceVoiceRegistration, request: ServiceMemoryRequest, access: ServiceMemoryAccess)
    fun takeOutcome(registration: ServiceVoiceRegistration, completion: ServiceMemoryCompletion): ServiceMemoryResult?
    fun stop(registration: ServiceVoiceRegistration)
}
