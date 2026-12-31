package com.samantha.assistant

import android.media.AudioDeviceInfo
import android.media.AudioManager
import com.samantha.core.AudioKind
import com.samantha.core.RouteEnumeration
import com.samantha.core.RouteFamily
import com.samantha.core.RouteObservation
import com.samantha.core.RoutePort
import com.samantha.core.RouteRole
import com.samantha.core.RouteSelection
import com.samantha.core.RouteStatus
import com.samantha.core.SelectedRouteVerifier
import com.samantha.core.UseCompletion

/** Observed software ownership only. This never begins/finishes use or grants an external effect. */
internal object ServiceVoiceCommunicationModeClassifier {
    fun classify(rawMode: Int?, current: ServiceVoiceOwnModeContext?,
        ports: RouteEnumeration?, finalNowMs: Long): ServiceVoiceModeClassification {
        if (rawMode == AudioManager.MODE_IN_CALL || rawMode == AudioManager.MODE_RINGTONE)
            return ServiceVoiceModeClassification.KNOWN_CALL
        if (finalNowMs < 0) return ServiceVoiceModeClassification.UNKNOWN
        if (rawMode == AudioManager.MODE_NORMAL) return ServiceVoiceModeClassification.NORMAL
        if (rawMode != AudioManager.MODE_IN_COMMUNICATION) return ServiceVoiceModeClassification.UNKNOWN
        val c = current ?: return ServiceVoiceModeClassification.UNKNOWN
        return try { classifyOwn(c, ports, finalNowMs) }
        catch (_: RuntimeException) { ServiceVoiceModeClassification.UNKNOWN }
        // Errors retain identity for the actual owner's bookkeeping/rethrow path.
    }

    private fun classifyOwn(c: ServiceVoiceOwnModeContext, ports: RouteEnumeration?, now: Long): ServiceVoiceModeClassification {
        val o = c.observation
        val actualPorts = ports ?: return ServiceVoiceModeClassification.UNKNOWN
        if (o.registration !== c.registration || o.selection !== c.selection || o.owner <= 0 || o.lost ||
            c.cycleDeadlineMs < 0 || c.phaseDeadlineMs < 0 || now >= c.cycleDeadlineMs || now >= c.phaseDeadlineMs ||
            !catalog(c.selection, actualPorts) || !bindings(c, o)) return ServiceVoiceModeClassification.UNKNOWN
        if (o.stage in setOf(ServiceVoiceModeStage.NOT_STARTED, ServiceVoiceModeStage.REVOKED,
                ServiceVoiceModeStage.STOPPING, ServiceVoiceModeStage.CLOSED)) return ServiceVoiceModeClassification.UNKNOWN
        val kind = when (o) {
            is ServiceVoiceCaptureModeObservation -> {
                if (o.reservation.owner != o.owner) return ServiceVoiceModeClassification.UNKNOWN
                AudioKind.DICTATION
            }
            is ServiceVoiceOutputModeObservation -> {
                if (o.session.token != o.owner) return ServiceVoiceModeClassification.UNKNOWN
                AudioKind.SPEECH
            }
        }
        val owner = AudioRuntime.ownership.snapshot
        if (owner.owner != o.owner || owner.kind != kind || owner.quarantined) return ServiceVoiceModeClassification.UNKNOWN
        if (o.stage != ServiceVoiceModeStage.CONFIRMED) {
            if (!setup(o, now)) return ServiceVoiceModeClassification.UNKNOWN
            return if (bindings(c, o)) ServiceVoiceModeClassification.OWN_SETUP else ServiceVoiceModeClassification.UNKNOWN
        }
        if (!settledMode(o) || !settledFocus(o)) return ServiceVoiceModeClassification.UNKNOWN
        val confirmed = when (o) {
            is ServiceVoiceCaptureModeObservation -> capture(c.selection, o, actualPorts, now)
            is ServiceVoiceOutputModeObservation -> output(c.selection, o, now)
        }
        return if (confirmed && bindings(c, o)) ServiceVoiceModeClassification.OWN_CONFIRMED
            else ServiceVoiceModeClassification.UNKNOWN
    }

    private fun bindings(c: ServiceVoiceOwnModeContext, o: ServiceVoiceModeObservation): Boolean {
        if (!c.isCurrent() || !c.selections.isCurrent(c.selection) || o.lost || RuntimeAdmission.isQuarantined()) return false
        val state = AudioRuntime.ownership.snapshot
        val kind = when (o) {
            is ServiceVoiceCaptureModeObservation -> AudioKind.DICTATION
            is ServiceVoiceOutputModeObservation -> AudioKind.SPEECH
        }
        return state.owner == o.owner && state.kind == kind && !state.quarantined &&
            AudioRuntime.ownership.canExecute(o.owner) && !RuntimeAdmission.isQuarantined()
    }

    private fun settledMode(o: ServiceVoiceModeObservation): Boolean = o.modeSetConfirmed &&
        o.modeUse != null && o.modeCompletion == UseCompletion.CURRENT
    private fun settledFocus(o: ServiceVoiceModeObservation): Boolean = o.focusGranted &&
        o.focusUse != null && o.focusCompletion == UseCompletion.CURRENT

    private fun setup(o: ServiceVoiceModeObservation, now: Long): Boolean {
        if (o.setupStartMs < 0 || o.setupStartMs > now || o.setupDeadlineMs <= o.setupStartMs || now >= o.setupDeadlineMs ||
            o.setupStartMs > Long.MAX_VALUE - 5000 || o.setupDeadlineMs > o.setupStartMs + 5000) return false
        val modeActive = o.activeUse != null && o.activeUse === o.modeUse && o.modeCompletion == null
        return when (o) {
            is ServiceVoiceCaptureModeObservation -> when (o.stage) {
                ServiceVoiceModeStage.MODE_SETTING -> modeActive
                ServiceVoiceModeStage.MODE_CONFIRMED -> settledMode(o)
                ServiceVoiceModeStage.FOCUS_REQUESTING -> settledMode(o) && o.activeUse != null &&
                    o.activeUse === o.focusUse && o.focusCompletion == null
                ServiceVoiceModeStage.ROUTE_PROBING -> settledMode(o) && settledFocus(o)
                else -> false
            }
            is ServiceVoiceOutputModeObservation -> when (o.stage) {
                ServiceVoiceModeStage.MODE_SETTING -> modeActive && o.focusGranted && o.focusUse === o.modeUse
                ServiceVoiceModeStage.MODE_CONFIRMED, ServiceVoiceModeStage.ROUTE_PROBING -> settledMode(o) && settledFocus(o)
                else -> false
            }
        }
    }

    private fun fresh(begin: Long, end: Long, now: Long): Boolean =
        begin >= 0 && end >= begin && now >= end && now - begin <= 1000

    private fun capture(selection: RouteSelection, o: ServiceVoiceCaptureModeObservation,
        ports: RouteEnumeration, now: Long): Boolean {
        val r = o.report ?: return false
        val configuration = r.ownConfiguration ?: return false
        if (!fresh(r.beginMs, r.endMs, now) || !r.recording || r.sessionId <= 0 ||
            configuration.sessionId != r.sessionId || configuration.silenced ||
            r.activeConfigurations.singleOrNull { it.sessionId == r.sessionId } != configuration) return false
        val route = RouteObservation(selection, selection.epoch, r.beginMs, r.endMs, ports,
            r.recording, true, configuration.silenced, r.communicationOutput?.route(RouteRole.OUTPUT),
            r.routedInput?.route(RouteRole.INPUT), configuration.input?.route(RouteRole.INPUT))
        return SelectedRouteVerifier.verify(selection, route, now).status == RouteStatus.REPORTED_ROUTE_CONSISTENT
    }

    private fun output(selection: RouteSelection, o: ServiceVoiceOutputModeObservation, now: Long): Boolean {
        val r = o.report ?: return false
        return fresh(r.beginMs, r.endMs, now) && catalog(selection, r.ports) &&
            r.communicationOutput == selection.output && r.routeMatches
    }

    private fun catalog(selection: RouteSelection, ports: RouteEnumeration): Boolean {
        // Core's enumeration validator is module-private. Check the same bounded raw shape here;
        // this reads immutable data and does not issue/revalidate a selection capability.
        fun direction(values: List<RoutePort>, role: RouteRole): Boolean = values.size <= 128 &&
            values.all { it.role == role } && values.map { it.id }.toSet().size == values.size
        return direction(ports.inputs, RouteRole.INPUT) && direction(ports.outputs, RouteRole.OUTPUT) &&
            selection.input.family != RouteFamily.OTHER && selection.output.family != RouteFamily.OTHER &&
            ports.inputs.contains(selection.input) && ports.outputs.contains(selection.output)
    }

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
