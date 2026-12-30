package com.samantha.core

import org.junit.Assert.*
import org.junit.Test

class SelectedRouteAuthorTest {
    private val input = RoutePort(20, RouteRole.INPUT, RouteFamily.SCO)
    private val output = RoutePort(10, RouteRole.OUTPUT, RouteFamily.BLE_HEADSET)
    private val ports = RouteEnumeration(listOf(input), listOf(output))
    private fun selected(authority: RouteSelectionAuthority): RouteSelection {
        val owner = checkNotNull(authority.openOwner())
        val epoch = checkNotNull(authority.enumerate(owner, ports))
        return (authority.select(owner, epoch, 20, 10) as RouteSelectionResult.Selected).selection
    }
    private fun observation(selection: RouteSelection) = RouteObservation(
        selection, selection.epoch, 100, 101, ports, true, true, false, output, input, input,
    )
    private fun assertVerdict(status: RouteStatus, reason: RouteReason, selection: RouteSelection,
        observation: RouteObservation, now: Long = 1099) {
        assertEquals(RouteVerdict(status, reason, PhysicalPairing.UNKNOWN), SelectedRouteVerifier.verify(selection, observation, now))
    }

    @Test fun copiedEnumerationCannotBeChangedByCallerOrMutableCast() {
        val inputs = mutableListOf(input)
        val outputs = mutableListOf(output)
        val snapshot = RouteEnumeration(inputs, outputs)
        inputs.clear(); outputs.clear()
        assertEquals(listOf(input), snapshot.inputs)
        assertEquals(listOf(output), snapshot.outputs)
        try {
            (snapshot.inputs as MutableList<RoutePort>).clear()
            fail("Snapshot mutation must be rejected")
        } catch (_: UnsupportedOperationException) { }
        assertEquals(listOf(input), snapshot.inputs)
    }

    @Test fun staleAndForeignOperationsDoNotRevokeCurrentButOwnFailureDoes() {
        val authority = RouteSelectionAuthority()
        val original = selected(authority)
        val foreign = selected(RouteSelectionAuthority())
        assertEquals(RouteSelectionResult.Rejected(SelectionReason.STALE_OWNER), authority.select(foreign.owner, original.epoch, 20, 10))
        assertNull(authority.enumerate(foreign.owner, ports))
        assertFalse(authority.revoke(foreign))
        assertFalse(authority.closeOwner(foreign.owner))
        assertTrue(authority.isCurrent(original))
        assertEquals(RouteSelectionResult.Rejected(SelectionReason.STALE_EPOCH), authority.select(original.owner, foreign.epoch, 20, 10))
        assertTrue(authority.isCurrent(original))
        assertEquals(RouteSelectionResult.Rejected(SelectionReason.PORT_UNAVAILABLE), authority.select(original.owner, original.epoch, 99, 10))
        assertFalse(authority.isCurrent(original))
        val replacement = (authority.select(original.owner, original.epoch, 20, 10) as RouteSelectionResult.Selected).selection
        assertNotSame(original, replacement)
        assertEquals(2L, replacement.generation)
        assertTrue(authority.revoke(replacement))
        assertFalse(authority.revoke(replacement))
        assertTrue(authority.closeOwner(original.owner))
        assertFalse(authority.closeOwner(original.owner))
        assertEquals(3L, selected(authority).generation)
    }

    @Test fun verifierChecksLiteralTwelveRulesInOrder() {
        val selection = selected(RouteSelectionAuthority())
        val base = observation(selection)
        val u = RouteStatus.UNKNOWN
        val m = RouteStatus.MISMATCH
        val cases = listOf(
            base.copy(selection = null, beginMs = -1) to (u to RouteReason.IDENTITY),
            base.copy(beginMs = -1, ports = null) to (u to RouteReason.TIME),
            base.copy(ports = null, recording = false) to (u to RouteReason.ENUMERATION),
            base.copy(recording = null) to (u to RouteReason.RECORDING_UNKNOWN),
            base.copy(recording = false, ownConfiguration = false) to (m to RouteReason.NOT_RECORDING),
            base.copy(ownConfiguration = null) to (u to RouteReason.CONFIGURATION_UNKNOWN),
            base.copy(ownConfiguration = false, silenced = true) to (m to RouteReason.NOT_OWN_CONFIGURATION),
            base.copy(silenced = null) to (u to RouteReason.SILENCING_UNKNOWN),
            base.copy(silenced = true, routedInput = null) to (m to RouteReason.SILENCED),
            base.copy(configurationInput = null) to (u to RouteReason.ROUTE_UNKNOWN),
            base.copy(communicationOutput = output.copy(role = RouteRole.INPUT)) to (m to RouteReason.FORBIDDEN_PORT),
            base.copy(communicationOutput = output.copy(id = 11)) to (m to RouteReason.OUTPUT_CHANGED),
            base.copy(configurationInput = input.copy(id = 21)) to (m to RouteReason.INPUT_DISAGREEMENT),
            base.copy(routedInput = input.copy(id = 21), configurationInput = input.copy(id = 21)) to (m to RouteReason.INPUT_CHANGED),
            base to (RouteStatus.REPORTED_ROUTE_CONSISTENT to RouteReason.NONE),
        )
        cases.forEach { (observed, expected) -> assertVerdict(expected.first, expected.second, selection, observed) }
    }

    @Test fun verifierIsNotAuthorityAndSafeTimeBoundariesIncludeExactlyOneThousand() {
        val authority = RouteSelectionAuthority()
        val selection = selected(authority)
        val base = observation(selection)
        assertTrue(authority.revoke(selection))
        assertFalse(authority.isCurrent(selection))
        assertVerdict(RouteStatus.REPORTED_ROUTE_CONSISTENT, RouteReason.NONE, selection, base, 1100)
        assertVerdict(RouteStatus.UNKNOWN, RouteReason.TIME, selection, base, 1101)
        assertVerdict(RouteStatus.REPORTED_ROUTE_CONSISTENT, RouteReason.NONE, selection,
            base.copy(beginMs = Long.MAX_VALUE - 1000, endMs = Long.MAX_VALUE), Long.MAX_VALUE)
        assertVerdict(RouteStatus.UNKNOWN, RouteReason.TIME, selection,
            base.copy(beginMs = Long.MIN_VALUE, endMs = Long.MAX_VALUE), Long.MAX_VALUE)
        assertVerdict(RouteStatus.UNKNOWN, RouteReason.TIME, selection, base.copy(endMs = 99))
    }

    @Test fun boundsAndUnsupportedSelectionHaveLiteralPriority() {
        val authority = RouteSelectionAuthority()
        val owner = checkNotNull(authority.openOwner())
        val duplicate = RouteEnumeration(listOf(input, input), listOf(output))
        val invalidEpoch = checkNotNull(authority.enumerate(owner, duplicate))
        assertEquals(RouteSelectionResult.Rejected(SelectionReason.INVALID_ENUMERATION), authority.select(owner, invalidEpoch, 99, 99))
        val other = input.copy(family = RouteFamily.OTHER)
        val epoch = checkNotNull(authority.enumerate(owner, RouteEnumeration(listOf(other), listOf(output))))
        assertEquals(RouteSelectionResult.Rejected(SelectionReason.PORT_UNAVAILABLE), authority.select(owner, epoch, 20, 99))
        assertEquals(RouteSelectionResult.Rejected(SelectionReason.UNSUPPORTED_PORT), authority.select(owner, epoch, 20, 10))
        val many = RouteEnumeration((0..128).map { input.copy(id = it) }, listOf(output))
        val manyEpoch = checkNotNull(authority.enumerate(owner, many))
        assertEquals(RouteSelectionResult.Rejected(SelectionReason.INVALID_ENUMERATION), authority.select(owner, manyEpoch, 20, 10))
    }

    @Test fun productionGenerationHelperRejectsOverflowAndNegativeWithoutSeed() {
        assertNull(nextRouteGeneration(Long.MIN_VALUE))
        assertNull(nextRouteGeneration(-1))
        assertEquals(1L, nextRouteGeneration(0))
        assertEquals(2L, nextRouteGeneration(1))
        assertEquals(Long.MAX_VALUE - 1, nextRouteGeneration(Long.MAX_VALUE - 2))
        assertEquals(Long.MAX_VALUE, nextRouteGeneration(Long.MAX_VALUE - 1))
        assertNull(nextRouteGeneration(Long.MAX_VALUE))
    }
}
