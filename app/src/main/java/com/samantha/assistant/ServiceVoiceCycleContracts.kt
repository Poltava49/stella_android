package com.samantha.assistant

import android.app.Activity
import com.samantha.core.DictationSession
import com.samantha.core.RouteEnumeration
import com.samantha.core.RouteSelection
import com.samantha.core.WebSearchController

/** Opaque provenance only. Actual implementations belong privately to their owning coordinator
 * or adapter. The owner's retained object association, never the interface, grants an effect.
 */
internal sealed interface ServiceVoiceSession
internal sealed interface ServiceVoiceTurn
internal sealed interface ServiceVoiceRegistration
internal sealed interface ServiceVoiceQuery {
    val utf8Sha256: String
    val utf8Length: Int
    fun readText(): String?
}
internal sealed interface ServiceVoiceResult {
    val utf8Sha256: String
    val utf8Length: Int
    fun readText(): String?
}
internal sealed interface ServiceVoiceEffectPermit
internal sealed interface ServiceVoiceCaptureAccess {
    fun permits(session: DictationSession, owner: Long): Boolean
}

/** Declaration boundary for #108's actual one-shot delivery; no result/cleanup implementation here. */
internal sealed interface DictationServiceOutcome

internal enum class ServiceVoiceEffect { QUERY_PREVIEW, SEARCH_SEND, RESULT_SPEECH }
internal enum class ServiceVoiceCapture { COMMAND, PREVIEW_CONFIRM, SEND_CONFIRM, SPEAK_CONFIRM }
internal enum class ServiceVoiceStop {
    UI, NOTIFICATION, CALL, HEADSET, PRIVACY, PERMISSION, FOCUS, ROUTE, ADMISSION,
    MEMORY, TASK_REMOVED, DESTROYED, DEADLINE,
}
internal enum class ServiceVoicePrompt { ASK_PREVIEW, ASK_SEND, ASK_SPEAK, NEUTRAL_ERROR }

/** Redacted status only; no session, permit, transcript, query, result or cleanup capability. */
internal data class ServiceVoiceCycleSnapshot(
    val phase: String,
    val reason: ServiceVoiceStop?,
    val busy: Boolean,
)

internal interface ServiceVoiceServiceHost : WakeServiceHost, CaptureHost {
    /** Add playback to the same actual foreground host; failure stops its cycle. */
    fun addMediaPlaybackType()
}

/** Declared source leaves. Constructors/factories may not start service, capture, native, HTTP or TTS. */
internal data class ServiceVoiceCyclePorts(
    val clock: () -> Long,
    val platform: ServiceVoicePlatformPort,
    val wake: WakeAssemblyPorts,
    val captureBackend: CaptureBackendFactory,
    val capture: ServiceVoiceCaptureAdapter,
    val wakeNative: WakeNativeDriver,
    val dictationFactory: DictationObservedDecoderFactory,
    val dictationSupervisor: DictationNativeSupervisor,
    val search: ServiceVoiceSearchAdapter,
    val speech: ServiceVoiceSpeechAdapter,
    val memory: ServiceMemoryAdapter,
    val memoryUi: ServiceMemoryUiPort,
)

/** Called once only after the coordinator creates its private issuer/association ledger.
 * Reentrant callbacks encounter no current registration and have no authority.
 */
internal fun interface ServiceVoiceCyclePortsFactory {
    fun create(
        commit: ServiceVoiceEffectCommitGate,
        observer: ServiceVoicePhaseObserver,
    ): ServiceVoiceCyclePorts
}

/** Read-only new-mode binding; its private production implementation belongs to the cycle owner. */
internal sealed interface ServiceVoiceWakeBinding {
    val registration: ServiceVoiceRegistration?
    val observer: ServiceVoicePhaseObserver
}

/** Owner-issued observations only; their reference association, never a field, proves provenance. */
internal enum class ServiceVoiceLeaseSettlement { RELEASED, UNKNOWN }
internal sealed interface ServiceVoiceWakeResult {
    val keyword: String?
    val audioCleanup: WakeCaptureAdapter.Cleanup?
    val decoderCleanup: StreamCleanupReport?
    val audioLease: ServiceVoiceLeaseSettlement
    val inferenceLease: ServiceVoiceLeaseSettlement
}
internal enum class ServiceVoiceIoSettlement { SETTLED, UNKNOWN }
internal sealed interface WebSearchServiceResult {
    val session: WebSearchCoordinator.Session
    val request: WebSearchController.Request
    val state: WebSearchController.State
    val io: ServiceVoiceIoSettlement
}
internal sealed interface ServiceVoiceSearchResult {
    val session: WebSearchCoordinator.Session
    val request: WebSearchController.Request
    val text: String?
    /** Actual addressed IO + summary settlement; the enum alone grants no effect. */
    val cleanup: ServiceVoiceIoSettlement
}
internal sealed interface ServiceVoiceOutputResult {
    val session: com.samantha.core.FullSpeechSession
    val cleanup: FullSpeechCleanupResult
}

/** Notifications refer to already retained actual operations; notification is never cleanup proof. */
internal interface ServiceVoicePhaseObserver {
    fun wakeSettled(registration: ServiceVoiceRegistration)
    fun dictationSettled(registration: ServiceVoiceRegistration, outcome: DictationServiceOutcome)
    fun searchSettled(registration: ServiceVoiceRegistration)
    fun outputSettled(registration: ServiceVoiceRegistration)
    fun interrupted(registration: ServiceVoiceRegistration, reason: ServiceVoiceStop)
}

/** Consume at the bound actual connect/first-speak leaf after its final checks, never at enqueue. */
internal interface ServiceVoiceEffectCommitGate {
    fun consumeSearch(
        registration: ServiceVoiceRegistration,
        request: WebSearchController.Request,
        permit: ServiceVoiceEffectPermit,
    ): Boolean
    fun consumeSpeech(
        registration: ServiceVoiceRegistration,
        text: String,
        permit: ServiceVoiceEffectPermit,
    ): Boolean
}

/** Actual platform facts in production; controlled facts alone do not prove an Android lifecycle. */
internal interface ServiceVoicePlatformPort {
    fun observeVisible(activity: Activity): WakeAccessFacts
    fun routes(): RouteEnumeration
    fun startService(lookupId: Long)
    fun observeCurrent(): WakeModeAccessFacts
    fun observeServiceCurrent(context: ServiceVoiceOwnModeContext): ServiceVoiceModeAccessFacts
}

/** Interface boundary only. Private production adapter uses the existing capture/108 ownership. */
internal interface ServiceVoiceCaptureAdapter {
    fun readMode(registration: ServiceVoiceRegistration): ServiceVoiceCaptureModeObservation?
    fun reserve(
        registration: ServiceVoiceRegistration,
        mode: ServiceVoiceCapture,
        selection: RouteSelection,
        access: ServiceVoiceCaptureAccess,
        host: ServiceVoiceServiceHost,
    ): DictationServiceReservation?
    fun start(registration: ServiceVoiceRegistration)
    fun takeOutcome(
        registration: ServiceVoiceRegistration,
        outcome: DictationServiceOutcome,
    ): DictationServiceResult?
    fun stop(registration: ServiceVoiceRegistration)
}

/** Interface boundary only; no replacement transport, summary engine or default successful result. */
internal interface ServiceVoiceSearchAdapter {
    fun start(
        registration: ServiceVoiceRegistration,
        query: ServiceVoiceQuery,
        selection: RouteSelection,
        permit: ServiceVoiceEffectPermit,
    )
    fun takeOutcome(registration: ServiceVoiceRegistration): ServiceVoiceSearchResult?
    fun stop(registration: ServiceVoiceRegistration)
}

/** Output cleanup remains an actual addressed leaf receipt, not observer/onDone/Boolean evidence. */
internal interface ServiceVoiceSpeechAdapter {
    fun readMode(registration: ServiceVoiceRegistration): ServiceVoiceOutputModeObservation?
    fun prompt(
        registration: ServiceVoiceRegistration,
        prompt: ServiceVoicePrompt,
        selection: RouteSelection,
    )
    fun preview(
        registration: ServiceVoiceRegistration,
        query: ServiceVoiceQuery,
        permit: ServiceVoiceEffectPermit,
        selection: RouteSelection,
    )
    fun result(
        registration: ServiceVoiceRegistration,
        result: ServiceVoiceResult,
        permit: ServiceVoiceEffectPermit,
        selection: RouteSelection,
    )
    fun takeCleanup(registration: ServiceVoiceRegistration): ServiceVoiceOutputResult?
    fun stop(registration: ServiceVoiceRegistration)
}
