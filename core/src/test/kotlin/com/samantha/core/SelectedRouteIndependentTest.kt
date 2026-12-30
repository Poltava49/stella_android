package com.samantha.core

import org.junit.Assert.*
import org.junit.Test

/** Literal S85/P95 oracles, independent of production implementation. Part A only. */
class SelectedRouteIndependentTest {
    private val input = RoutePort(20, RouteRole.INPUT, RouteFamily.SCO)
    private val output = RoutePort(10, RouteRole.OUTPUT, RouteFamily.BLE_HEADSET)
    private fun ports() = RouteEnumeration(listOf(input), listOf(output))
    private class Fixture(
        val authority: RouteSelectionAuthority,
        val owner: RouteOwner,
        val epoch: RouteEpoch,
        val selection: RouteSelection,
        val observation: RouteObservation,
    )
    private fun fixture(
        selectedInput: RoutePort = input,
        selectedOutput: RoutePort = output,
        enumeration: RouteEnumeration = RouteEnumeration(listOf(selectedInput), listOf(selectedOutput)),
    ): Fixture {
        val authority = RouteSelectionAuthority()
        val owner = checkNotNull(authority.openOwner())
        val epoch = checkNotNull(authority.enumerate(owner, enumeration))
        val selection = (authority.select(owner, epoch, selectedInput.id, selectedOutput.id)
            as RouteSelectionResult.Selected).selection
        return Fixture(authority, owner, epoch, selection, RouteObservation(
            selection, epoch, 100, 101, enumeration, true, true, false,
            selectedOutput, selectedInput, selectedInput,
        ))
    }
    private fun verdict(
        f: Fixture,
        observation: RouteObservation = f.observation,
        status: RouteStatus = RouteStatus.REPORTED_ROUTE_CONSISTENT,
        reason: RouteReason = RouteReason.NONE,
        now: Long = 1099,
    ) {
        assertEquals(RouteVerdict(status, reason, PhysicalPairing.UNKNOWN),
            SelectedRouteVerifier.verify(f.selection, observation, now))
    }
    private fun unknown(f: Fixture, observation: RouteObservation, reason: RouteReason) =
        verdict(f, observation, RouteStatus.UNKNOWN, reason)
    private fun mismatch(f: Fixture, observation: RouteObservation, reason: RouteReason) =
        verdict(f, observation, RouteStatus.MISMATCH, reason)

    @Test fun allTwelveRowsHaveLiteralThreeFieldVerdicts() {
        val f = fixture()
        val b = f.observation
        unknown(f, b.copy(selection = null), RouteReason.IDENTITY)
        unknown(f, b.copy(beginMs = -1), RouteReason.TIME)
        unknown(f, b.copy(ports = null), RouteReason.ENUMERATION)
        unknown(f, b.copy(recording = null), RouteReason.RECORDING_UNKNOWN)
        mismatch(f, b.copy(recording = false), RouteReason.NOT_RECORDING)
        unknown(f, b.copy(ownConfiguration = null), RouteReason.CONFIGURATION_UNKNOWN)
        mismatch(f, b.copy(ownConfiguration = false), RouteReason.NOT_OWN_CONFIGURATION)
        unknown(f, b.copy(silenced = null), RouteReason.SILENCING_UNKNOWN)
        mismatch(f, b.copy(silenced = true), RouteReason.SILENCED)
        unknown(f, b.copy(routedInput = null), RouteReason.ROUTE_UNKNOWN)
        mismatch(f, b.copy(communicationOutput = output.copy(role = RouteRole.INPUT)),
            RouteReason.FORBIDDEN_PORT)
        mismatch(f, b.copy(communicationOutput = output.copy(id = 11)), RouteReason.OUTPUT_CHANGED)
        mismatch(f, b.copy(configurationInput = input.copy(id = 21)), RouteReason.INPUT_DISAGREEMENT)
        mismatch(f, b.copy(routedInput = input.copy(id = 21), configurationInput = input.copy(id = 21)),
            RouteReason.INPUT_CHANGED)
        verdict(f)
    }

    @Test fun firstRuleWinsOverCombinedLaterFailures() {
        val f = fixture()
        val b = f.observation
        // Each fixture retains the first failure and compatible failures from later rows.
        val tail = b.copy(recording = false, ownConfiguration = false, silenced = true,
            communicationOutput = output.copy(id = 11, family = RouteFamily.OTHER),
            routedInput = input.copy(id = 21), configurationInput = input.copy(id = 22))
        unknown(f, tail.copy(selection = null, beginMs = -1, ports = null), RouteReason.IDENTITY)
        unknown(f, tail.copy(beginMs = -1, ports = null), RouteReason.TIME)
        unknown(f, tail.copy(ports = null), RouteReason.ENUMERATION)
        mismatch(f, tail, RouteReason.NOT_RECORDING)
        mismatch(f, tail.copy(recording = true), RouteReason.NOT_OWN_CONFIGURATION)
        mismatch(f, tail.copy(recording = true, ownConfiguration = true), RouteReason.SILENCED)
        unknown(f, b.copy(configurationInput = null,
            communicationOutput = output.copy(id = 11, role = RouteRole.INPUT, family = RouteFamily.OTHER)),
            RouteReason.ROUTE_UNKNOWN)
        mismatch(f, b.copy(communicationOutput = output.copy(id = 11, family = RouteFamily.OTHER),
            routedInput = input.copy(id = 21), configurationInput = input.copy(id = 22)),
            RouteReason.FORBIDDEN_PORT)
        mismatch(f, b.copy(communicationOutput = output.copy(id = 11), routedInput = input.copy(id = 21),
            configurationInput = input.copy(id = 22)), RouteReason.OUTPUT_CHANGED)
        mismatch(f, b.copy(routedInput = input.copy(id = 21), configurationInput = input.copy(id = 22)),
            RouteReason.INPUT_DISAGREEMENT)
        mismatch(f, b.copy(routedInput = input.copy(id = 21), configurationInput = input.copy(id = 21)),
            RouteReason.INPUT_CHANGED)
        // Unknown variants also precede later definite mismatches.
        unknown(f, tail.copy(recording = null), RouteReason.RECORDING_UNKNOWN)
        unknown(f, tail.copy(recording = true, ownConfiguration = null), RouteReason.CONFIGURATION_UNKNOWN)
        unknown(f, tail.copy(recording = true, ownConfiguration = true, silenced = null),
            RouteReason.SILENCING_UNKNOWN)
    }

    @Test fun everyEarlierRuleWinsEveryCompatibleLaterRule() {
        val f = fixture()
        class Row(val status: RouteStatus, val reason: RouteReason,
            val apply: (RouteObservation) -> RouteObservation)
        val rows = listOf(
            Row(RouteStatus.UNKNOWN, RouteReason.IDENTITY) { it.copy(selection = null) },
            Row(RouteStatus.UNKNOWN, RouteReason.TIME) { it.copy(beginMs = -1) },
            Row(RouteStatus.UNKNOWN, RouteReason.ENUMERATION) { it.copy(ports = null) },
            Row(RouteStatus.MISMATCH, RouteReason.NOT_RECORDING) { it.copy(recording = false) },
            Row(RouteStatus.MISMATCH, RouteReason.NOT_OWN_CONFIGURATION) { it.copy(ownConfiguration = false) },
            Row(RouteStatus.MISMATCH, RouteReason.SILENCED) { it.copy(silenced = true) },
            Row(RouteStatus.UNKNOWN, RouteReason.ROUTE_UNKNOWN) { it.copy(configurationInput = null) },
            Row(RouteStatus.MISMATCH, RouteReason.FORBIDDEN_PORT) {
                it.copy(communicationOutput = output.copy(id = 11, family = RouteFamily.OTHER))
            },
            Row(RouteStatus.MISMATCH, RouteReason.OUTPUT_CHANGED) {
                it.copy(communicationOutput = output.copy(id = 11))
            },
            Row(RouteStatus.MISMATCH, RouteReason.INPUT_DISAGREEMENT) {
                it.copy(configurationInput = input.copy(id = 22))
            },
            Row(RouteStatus.MISMATCH, RouteReason.INPUT_CHANGED) {
                it.copy(routedInput = input.copy(id = 21), configurationInput = input.copy(id = 21))
            },
        )
        for (earlier in rows.indices) for (later in earlier + 1 until rows.size) {
            val row = rows[earlier]
            verdict(f, row.apply(rows[later].apply(f.observation)), row.status, row.reason)
        }
    }

    @Test fun snapshotAfterSelectionIgnoresSubsequentCallerMutations() {
        val sourceInputs = mutableListOf(input)
        val sourceOutputs = mutableListOf(output)
        val enumeration = RouteEnumeration(sourceInputs, sourceOutputs)
        val f = fixture(enumeration = enumeration)
        sourceInputs.clear()
        sourceOutputs[0] = output.copy(id = 999)
        sourceOutputs.add(output.copy(id = 1000))
        assertTrue(f.authority.isCurrent(f.selection))
        verdict(f)
    }

    @Test fun identityUsesOpaqueReferencesRatherThanEqualPortFields() {
        val f = fixture()
        val foreign = fixture()
        val b = f.observation
        unknown(f, b.copy(epoch = null), RouteReason.IDENTITY)
        unknown(f, b.copy(epoch = foreign.epoch), RouteReason.IDENTITY)
        unknown(f, b.copy(selection = foreign.selection), RouteReason.IDENTITY)
        val replacement = (f.authority.select(f.owner, f.epoch, 20, 10)
            as RouteSelectionResult.Selected).selection
        unknown(f, b.copy(selection = replacement), RouteReason.IDENTITY)
        val newerEpoch = checkNotNull(f.authority.enumerate(f.owner, ports()))
        unknown(f, b.copy(epoch = newerEpoch), RouteReason.IDENTITY)
        verdict(f, b.copy(communicationOutput = output.copy(), routedInput = input.copy(),
            configurationInput = input.copy()))
    }

    @Test fun pureVerifierDoesNotConsultRevocationOwnerOrEpochLiveness() {
        val f = fixture()
        verdict(f)
        assertTrue(f.authority.revoke(f.selection))
        assertFalse(f.authority.isCurrent(f.selection))
        verdict(f)
        checkNotNull(f.authority.enumerate(f.owner, ports()))
        verdict(f)
        assertTrue(f.authority.closeOwner(f.owner))
        repeat(3) { verdict(f) }
        assertFalse(f.authority.isCurrent(f.selection))
    }

    @Test fun literalTimeBoundariesAvoidOverflow() {
        val f = fixture()
        val max = Long.MAX_VALUE
        val rows = listOf(
            Triple(100L, 101L, 1099L) to RouteReason.NONE,
            Triple(100L, 101L, 1100L) to RouteReason.NONE,
            Triple(100L, 101L, 1101L) to RouteReason.TIME,
            Triple(0L, 0L, 0L) to RouteReason.NONE,
            Triple(-1L, 0L, 0L) to RouteReason.TIME,
            Triple(0L, -1L, 0L) to RouteReason.TIME,
            Triple(0L, 0L, -1L) to RouteReason.TIME,
            Triple(Long.MIN_VALUE, 0L, max) to RouteReason.TIME,
            Triple(2L, 1L, 2L) to RouteReason.TIME,
            Triple(0L, 2L, 1L) to RouteReason.TIME,
            Triple(max, max, max) to RouteReason.NONE,
            Triple(max - 1000, max, max) to RouteReason.NONE,
            Triple(max - 1001, max, max) to RouteReason.TIME,
            Triple(0L, max, max) to RouteReason.TIME,
        )
        for ((time, reason) in rows) {
            verdict(f, f.observation.copy(beginMs = time.first, endMs = time.second),
                if (reason == RouteReason.NONE) RouteStatus.REPORTED_ROUTE_CONSISTENT else RouteStatus.UNKNOWN,
                reason, time.third)
        }
    }

    @Test fun enumerationMalformedAndMissingSelectedFieldsFailBeforeRecording() {
        val f = fixture()
        val malformed = listOf(
            RouteEnumeration(emptyList(), listOf(output)),
            RouteEnumeration(listOf(input), emptyList()),
            RouteEnumeration(listOf(input.copy(family = RouteFamily.USB_HEADSET)), listOf(output)),
            RouteEnumeration(listOf(input), listOf(output.copy(family = RouteFamily.SCO))),
            RouteEnumeration(listOf(input.copy(role = RouteRole.OUTPUT)), listOf(output)),
            RouteEnumeration(listOf(input), listOf(output.copy(role = RouteRole.INPUT))),
            RouteEnumeration(listOf(input, input), listOf(output)),
            RouteEnumeration(listOf(input, input.copy(family = RouteFamily.OTHER)), listOf(output)),
            RouteEnumeration(listOf(input), listOf(output, output)),
        )
        for (enumeration in malformed) {
            unknown(f, f.observation.copy(ports = enumeration, recording = false), RouteReason.ENUMERATION)
        }
        unknown(f, f.observation.copy(ports = null), RouteReason.ENUMERATION)
    }

    @Test fun everyActualNullRoleAndOtherFamilyHasExactPriority() {
        val f = fixture()
        val b = f.observation
        for (observation in listOf(b.copy(communicationOutput = null), b.copy(routedInput = null),
            b.copy(configurationInput = null),
            b.copy(communicationOutput = null, routedInput = null, configurationInput = null))) {
            unknown(f, observation, RouteReason.ROUTE_UNKNOWN)
        }
        for (observation in listOf(
            b.copy(communicationOutput = output.copy(role = RouteRole.INPUT)),
            b.copy(routedInput = input.copy(role = RouteRole.OUTPUT)),
            b.copy(configurationInput = input.copy(role = RouteRole.OUTPUT)),
            b.copy(communicationOutput = output.copy(family = RouteFamily.OTHER)),
            b.copy(routedInput = input.copy(family = RouteFamily.OTHER)),
            b.copy(configurationInput = input.copy(family = RouteFamily.OTHER)),
            b.copy(routedInput = input.copy(role = RouteRole.OUTPUT),
                configurationInput = input.copy(role = RouteRole.OUTPUT)),
        )) mismatch(f, observation, RouteReason.FORBIDDEN_PORT)
    }

    @Test fun sameIdDifferentAllowedFamilyIsNotATypeWildcard() {
        val f = fixture()
        val b = f.observation
        mismatch(f, b.copy(communicationOutput = output.copy(family = RouteFamily.SCO)),
            RouteReason.OUTPUT_CHANGED)
        mismatch(f, b.copy(configurationInput = input.copy(family = RouteFamily.USB_HEADSET)),
            RouteReason.INPUT_DISAGREEMENT)
        mismatch(f, b.copy(routedInput = input.copy(family = RouteFamily.USB_HEADSET),
            configurationInput = input.copy(family = RouteFamily.USB_HEADSET)), RouteReason.INPUT_CHANGED)
    }

    @Test fun positiveDoesNotRequireEqualDirectionIdsOrFamiliesAndAcceptsAllIntIds() {
        val families = listOf(RouteFamily.SCO, RouteFamily.BLE_HEADSET,
            RouteFamily.WIRED_HEADSET, RouteFamily.USB_HEADSET)
        for (inputFamily in families) for (outputFamily in families) {
            val f = fixture(input.copy(family = inputFamily), output.copy(family = outputFamily))
            verdict(f)
        }
        for (id in listOf(Int.MIN_VALUE, -1, 0, Int.MAX_VALUE)) {
            val f = fixture(input.copy(id = id), output.copy(id = id))
            verdict(f)
        }
    }

    @Test fun sizes128And129InEitherDirectionNeverTruncateAndOrderIsIrrelevant() {
        val f = fixture()
        val inputs128 = listOf(input) + (1000..1126).map { input.copy(id = it) }
        val outputs128 = listOf(output) + (2000..2126).map { output.copy(id = it) }
        verdict(f, f.observation.copy(ports = RouteEnumeration(inputs128, outputs128)))
        verdict(f, f.observation.copy(ports = RouteEnumeration(inputs128.reversed(), outputs128.reversed())))
        for (inputs in listOf(inputs128 + input.copy(id = 9999),
            listOf(input.copy(id = 9999)) + inputs128.reversed())) {
            unknown(f, f.observation.copy(ports = RouteEnumeration(inputs, outputs128)), RouteReason.ENUMERATION)
        }
        for (outputs in listOf(outputs128 + output.copy(id = 9999),
            listOf(output.copy(id = 9999)) + outputs128.reversed())) {
            unknown(f, f.observation.copy(ports = RouteEnumeration(inputs128, outputs)), RouteReason.ENUMERATION)
        }
        verdict(f, f.observation.copy(ports = RouteEnumeration(
            listOf(input, input.copy(id = 21, family = RouteFamily.OTHER)), listOf(output))))
    }
}
