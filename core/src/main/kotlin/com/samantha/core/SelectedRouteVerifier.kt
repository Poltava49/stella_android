package com.samantha.core

data class RouteObservation(
    val selection: RouteSelection?, val epoch: RouteEpoch?,
    val beginMs: Long, val endMs: Long, val ports: RouteEnumeration?,
    val recording: Boolean?, val ownConfiguration: Boolean?, val silenced: Boolean?,
    val communicationOutput: RoutePort?, val routedInput: RoutePort?, val configurationInput: RoutePort?,
)
enum class RouteStatus { UNKNOWN, MISMATCH, REPORTED_ROUTE_CONSISTENT }
enum class PhysicalPairing { UNKNOWN }
enum class RouteReason {
    IDENTITY, TIME, ENUMERATION, RECORDING_UNKNOWN, NOT_RECORDING,
    CONFIGURATION_UNKNOWN, NOT_OWN_CONFIGURATION, SILENCING_UNKNOWN, SILENCED,
    ROUTE_UNKNOWN, FORBIDDEN_PORT, OUTPUT_CHANGED, INPUT_CHANGED, INPUT_DISAGREEMENT, NONE
}
data class RouteVerdict(val status: RouteStatus, val reason: RouteReason,
    val physicalPairing: PhysicalPairing = PhysicalPairing.UNKNOWN)

/** Pure reported consistency only: never reads authority liveness or a clock. */
object SelectedRouteVerifier {
    fun verify(expected: RouteSelection, observed: RouteObservation, nowMs: Long): RouteVerdict {
        fun unknown(reason: RouteReason) = RouteVerdict(RouteStatus.UNKNOWN, reason)
        fun mismatch(reason: RouteReason) = RouteVerdict(RouteStatus.MISMATCH, reason)
        if (observed.selection !== expected || observed.epoch !== expected.epoch) return unknown(RouteReason.IDENTITY)
        val begin = observed.beginMs
        val end = observed.endMs
        if (begin < 0 || end < 0 || nowMs < 0 || begin > end || end > nowMs) return unknown(RouteReason.TIME)
        // The ordering above proves this subtraction cannot overflow.
        if (nowMs - begin > 1000) return unknown(RouteReason.TIME)
        val ports = observed.ports
        if (ports == null || !ports.valid() || !ports.inputs.contains(expected.input) || !ports.outputs.contains(expected.output))
            return unknown(RouteReason.ENUMERATION)
        if (observed.recording == null) return unknown(RouteReason.RECORDING_UNKNOWN)
        if (!observed.recording) return mismatch(RouteReason.NOT_RECORDING)
        if (observed.ownConfiguration == null) return unknown(RouteReason.CONFIGURATION_UNKNOWN)
        if (!observed.ownConfiguration) return mismatch(RouteReason.NOT_OWN_CONFIGURATION)
        if (observed.silenced == null) return unknown(RouteReason.SILENCING_UNKNOWN)
        if (observed.silenced) return mismatch(RouteReason.SILENCED)
        val output = observed.communicationOutput
        val routed = observed.routedInput
        val configured = observed.configurationInput
        if (output == null || routed == null || configured == null) return unknown(RouteReason.ROUTE_UNKNOWN)
        if (output.role != RouteRole.OUTPUT || routed.role != RouteRole.INPUT || configured.role != RouteRole.INPUT ||
            output.family == RouteFamily.OTHER || routed.family == RouteFamily.OTHER || configured.family == RouteFamily.OTHER)
            return mismatch(RouteReason.FORBIDDEN_PORT)
        if (output != expected.output) return mismatch(RouteReason.OUTPUT_CHANGED)
        if (routed != configured) return mismatch(RouteReason.INPUT_DISAGREEMENT)
        if (routed != expected.input || configured != expected.input) return mismatch(RouteReason.INPUT_CHANGED)
        return RouteVerdict(RouteStatus.REPORTED_ROUTE_CONSISTENT, RouteReason.NONE)
    }
}
