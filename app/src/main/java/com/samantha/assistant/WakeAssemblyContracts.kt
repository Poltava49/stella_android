package com.samantha.assistant

import android.os.Handler
import com.samantha.core.RouteEnumeration
import com.samantha.core.RouteSelection
import com.samantha.core.RouteSelectionAuthority
import com.samantha.core.RouteObservation
import com.samantha.core.UseAttempt
import com.samantha.core.WakeServiceSessionPolicy
import java.io.File

internal data class WakeAccessFacts(
    val observedAtMs: Long,
    val foreground: WakeServiceSessionPolicy.Foreground,
    val lock: WakeServiceSessionPolicy.Lock,
    val screen: WakeServiceSessionPolicy.Screen,
    val permissions: WakeServiceSessionPolicy.Permissions,
    val notifications: WakeServiceSessionPolicy.Notifications,
    val interruption: WakeServiceSessionPolicy.Interruption,
)
internal interface WakePlatformPort {
    fun accessFacts(): WakeAccessFacts
    fun routes(): RouteEnumeration
    fun startService(requestId: Long)
}
internal interface WakeServiceHost {
    fun promote(stopId: Long)
    fun stopForegroundAndSelf()
}
internal interface WakeModelPort { fun prepare(isCancelled: () -> Boolean): File }
internal interface WakeNavigationPort { fun openVoiceInput(lookupId: Long) }
internal data class WakeLanes(
    val main: Handler, val control: Handler,
    val audio: Handler, val decoder: Handler,
)
internal data class WakeAssemblyPorts(
    val clock: () -> Long,
    val platform: WakePlatformPort,
    val model: WakeModelPort,
    val capture: CaptureBackendFactory,
    val native: WakeNativeDriver,
    val navigation: WakeNavigationPort,
)
internal enum class WakeEnableResult { REQUESTED, DENIED, BUSY }

internal enum class WakeOwnModeStage {
    MODE_SETTING, MODE_CONFIRMED, FOCUS_REQUESTING, CAPTURE_STARTING,
    PROBING, CONFIRMED, FAILED, STOPPING,
}
internal data class WakeOwnCommunicationObservation(
    val generation: Long, val owner: Long,
    val identity: StreamIdentity, val fence: StreamFence,
    val selection: RouteSelection, val stage: WakeOwnModeStage,
    val modeSetConfirmed: Boolean, val focusGranted: Boolean,
    val inFlight: UseAttempt?, val capture: WakeCaptureAdapter.Observation?,
)
internal data class WakeOwnModeContext(
    val generation: Long, val owner: Long,
    val identity: StreamIdentity, val fence: StreamFence,
    val selection: RouteSelection, val selections: RouteSelectionAuthority,
    val phase: WakeServiceSessionPolicy.Phase, val deadlineMs: Long,
    val observation: WakeOwnCommunicationObservation?,
    val routeObservation: RouteObservation?,
)
internal enum class WakeModeClassification {
    NORMAL, OWN_STARTING, OWN_CONFIRMED, KNOWN_CALL, UNKNOWN,
}
internal data class WakeModeAccessFacts(val access: WakeAccessFacts, val mode: WakeModeClassification)
internal interface WakeOwnModePlatformPort : WakePlatformPort {
    fun accessFacts(current: WakeOwnModeContext?): WakeModeAccessFacts
}
