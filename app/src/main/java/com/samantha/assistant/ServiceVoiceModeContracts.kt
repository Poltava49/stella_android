package com.samantha.assistant

import com.samantha.core.FullSpeechSession
import com.samantha.core.RouteEnumeration
import com.samantha.core.RouteSelection
import com.samantha.core.RouteSelectionAuthority
import com.samantha.core.RoutePort
import com.samantha.core.UseAttempt
import com.samantha.core.UseCompletion

/** Declaration boundary only. Private actual-owner ledgers, never these types, prove provenance. */
internal enum class ServiceVoiceModeStage {
    NOT_STARTED, MODE_SETTING, MODE_CONFIRMED, FOCUS_REQUESTING,
    ROUTE_PROBING, CONFIRMED, REVOKED, STOPPING, CLOSED,
}
internal sealed interface ServiceVoiceModeResource
internal sealed interface ServiceVoiceModeObservation {
    val registration: ServiceVoiceRegistration
    val resource: ServiceVoiceModeResource
    val selection: RouteSelection
    val owner: Long
    val stage: ServiceVoiceModeStage
    val setupStartMs: Long
    val setupDeadlineMs: Long
    val activeUse: UseAttempt?
    val modeUse: UseAttempt?
    val modeCompletion: UseCompletion?
    val modeSetConfirmed: Boolean
    val focusUse: UseAttempt?
    val focusCompletion: UseCompletion?
    val focusGranted: Boolean
    val lost: Boolean
}
internal sealed interface ServiceVoiceCaptureReport {
    val beginMs: Long
    val endMs: Long
    val recording: Boolean
    val sessionId: Int
    val ownConfiguration: CaptureConfiguration?
    val activeConfigurations: List<CaptureConfiguration>
    val routedInput: CapturePort?
    val communicationOutput: CapturePort?
}
internal sealed interface ServiceVoiceCaptureModeObservation : ServiceVoiceModeObservation {
    val reservation: DictationServiceReservation
    val report: ServiceVoiceCaptureReport?
}
internal sealed interface ServiceVoiceOutputReport {
    val beginMs: Long
    val endMs: Long
    val ports: RouteEnumeration
    val communicationOutput: RoutePort?
    val routeMatches: Boolean
}
internal sealed interface ServiceVoiceOutputModeObservation : ServiceVoiceModeObservation {
    val session: FullSpeechSession
    val report: ServiceVoiceOutputReport?
}
internal sealed interface ServiceVoiceCaptureModeBinding {
    val registration: ServiceVoiceRegistration
    val reservation: DictationServiceReservation
    val selection: RouteSelection
    val clock: () -> Long
}
internal sealed interface ServiceVoiceOutputModeBinding {
    val registration: ServiceVoiceRegistration
    val selection: RouteSelection
}
internal sealed interface FullSpeechModeOwner {
    val session: FullSpeechSession
    val binding: ServiceVoiceOutputModeBinding
    fun activeUse(): UseAttempt?
    fun nowMs(): Long
}
internal sealed interface FullSpeechDriverModeObservation {
    val stage: ServiceVoiceModeStage
    val modeUse: UseAttempt?
    val focusUse: UseAttempt?
    val focusGranted: Boolean
    val lost: Boolean
    val report: ServiceVoiceOutputReport?
}
internal interface FullSpeechModeDriver : FullSpeechCommitDriver {
    fun installServiceMode(owner: FullSpeechModeOwner)
    fun readServiceMode(): FullSpeechDriverModeObservation?
}
internal enum class ServiceVoiceModeClassification { NORMAL, OWN_SETUP, OWN_CONFIRMED, KNOWN_CALL, UNKNOWN }
internal sealed interface ServiceVoiceOwnModeContext {
    val registration: ServiceVoiceRegistration
    val selection: RouteSelection
    val selections: RouteSelectionAuthority
    val cycleDeadlineMs: Long
    val phaseDeadlineMs: Long
    val observation: ServiceVoiceModeObservation
    /** Private cycle owner rechecks its actual addressed leaf, never caller-supplied success. */
    fun isCurrent(): Boolean
}
internal data class ServiceVoiceModeAccessFacts(
    val access: WakeAccessFacts,
    val mode: ServiceVoiceModeClassification,
)
