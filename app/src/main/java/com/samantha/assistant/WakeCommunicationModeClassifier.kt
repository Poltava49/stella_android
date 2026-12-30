package com.samantha.assistant

import android.media.AudioDeviceInfo
import android.media.AudioManager
import com.samantha.core.AudioKind
import com.samantha.core.RoutePort
import com.samantha.core.RouteRole
import com.samantha.core.RouteFamily
import com.samantha.core.RouteStatus
import com.samantha.core.SelectedRouteVerifier
import com.samantha.core.WakeServiceSessionPolicy as Policy

/** Classifies one actual mode report. Classification alone never grants PCM or navigation. */
internal object WakeCommunicationModeClassifier {
    fun classify(mode: Int?, current: WakeOwnModeContext?, nowMs: Long): WakeModeClassification {
        if (mode == AudioManager.MODE_IN_CALL) return WakeModeClassification.KNOWN_CALL
        if (mode == AudioManager.MODE_NORMAL) return WakeModeClassification.NORMAL
        if (mode != AudioManager.MODE_IN_COMMUNICATION) return WakeModeClassification.UNKNOWN
        val c = current ?: return WakeModeClassification.UNKNOWN
        val o = c.observation ?: return WakeModeClassification.UNKNOWN
        if (nowMs < 0 || c.deadlineMs < 0 || nowMs >= c.deadlineMs || c.generation <= 0 || c.owner <= 0 ||
            c.generation != o.generation || c.owner != o.owner || c.identity !== o.identity ||
            c.fence !== o.fence || c.fence.identity !== c.identity || c.fence.revoked ||
            c.selection !== o.selection || !c.selections.isCurrent(c.selection) ||
            c.phase !in setOf(Policy.Phase.STARTING, Policy.Phase.LISTENING) || RuntimeAdmission.isQuarantined())
            return WakeModeClassification.UNKNOWN
        val ownership = AudioRuntime.ownership.snapshot
        if (ownership.owner != c.owner || ownership.kind != AudioKind.VOICE_ACTIVATION || ownership.quarantined ||
            !AudioRuntime.ownership.canExecute(c.owner)) return WakeModeClassification.UNKNOWN
        if (o.stage == WakeOwnModeStage.FAILED || o.stage == WakeOwnModeStage.STOPPING)
            return WakeModeClassification.UNKNOWN
        if (c.phase == Policy.Phase.STARTING) {
            val starting = when (o.stage) {
                WakeOwnModeStage.MODE_SETTING -> o.inFlight != null
                WakeOwnModeStage.MODE_CONFIRMED, WakeOwnModeStage.FOCUS_REQUESTING -> o.modeSetConfirmed
                WakeOwnModeStage.CAPTURE_STARTING, WakeOwnModeStage.PROBING -> o.modeSetConfirmed && o.focusGranted
                else -> false
            }
            if (starting) return if (currentBindings(c)) WakeModeClassification.OWN_STARTING
                else WakeModeClassification.UNKNOWN
        }
        if (o.stage != WakeOwnModeStage.CONFIRMED || !o.modeSetConfirmed || !o.focusGranted)
            return WakeModeClassification.UNKNOWN
        val capture = o.capture ?: return WakeModeClassification.UNKNOWN
        val config = capture.configuration ?: return WakeModeClassification.UNKNOWN
        if (!capture.recording || capture.sessionId <= 0 || config.sessionId != capture.sessionId || config.silenced ||
            capture.activeConfigurations.singleOrNull { it.sessionId == capture.sessionId } != config ||
            capture.beginMs < 0 || capture.endMs < capture.beginMs || capture.endMs > nowMs ||
            nowMs - capture.endMs > 1000) return WakeModeClassification.UNKNOWN
        val route = c.routeObservation ?: return WakeModeClassification.UNKNOWN
        if (route.selection !== c.selection || route.epoch !== c.selection.epoch ||
            route.beginMs > capture.beginMs || route.endMs < capture.endMs ||
            route.recording != capture.recording || route.ownConfiguration != true || route.silenced != config.silenced ||
            route.routedInput != capture.routedInput?.route(RouteRole.INPUT) ||
            route.configurationInput != config.input?.route(RouteRole.INPUT) ||
            route.communicationOutput != capture.communicationOutput?.route(RouteRole.OUTPUT))
            return WakeModeClassification.UNKNOWN
        if (SelectedRouteVerifier.verify(c.selection, route, nowMs).status != RouteStatus.REPORTED_ROUTE_CONSISTENT)
            return WakeModeClassification.UNKNOWN
        // A revocation racing the report reads cannot become an own-mode proof.
        return if (currentBindings(c)) WakeModeClassification.OWN_CONFIRMED else WakeModeClassification.UNKNOWN
    }

    private fun currentBindings(c: WakeOwnModeContext): Boolean = !c.fence.revoked &&
        c.selections.isCurrent(c.selection) && !RuntimeAdmission.isQuarantined() &&
        AudioRuntime.ownership.canExecute(c.owner)

    private fun CapturePort.route(role: RouteRole): RoutePort? {
        if ((role == RouteRole.INPUT && !source) || (role == RouteRole.OUTPUT && !sink)) return null
        return RoutePort(id, role, when (type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> RouteFamily.SCO
            AudioDeviceInfo.TYPE_BLE_HEADSET -> RouteFamily.BLE_HEADSET
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> RouteFamily.WIRED_HEADSET
            AudioDeviceInfo.TYPE_USB_HEADSET -> RouteFamily.USB_HEADSET
            else -> RouteFamily.OTHER
        })
    }
}
