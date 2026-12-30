package com.samantha.core

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

/** P95 authority/snapshot/helper fixtures. MAX authority and allocation OOM require source proof. */
class RouteAuthorityIndependentTest {
    private val input = RoutePort(20, RouteRole.INPUT, RouteFamily.SCO)
    private val output = RoutePort(10, RouteRole.OUTPUT, RouteFamily.BLE_HEADSET)
    private fun ports() = RouteEnumeration(listOf(input), listOf(output))
    private fun selected(a: RouteSelectionAuthority, o: RouteOwner, e: RouteEpoch,
        inputId: Int = 20, outputId: Int = 10): RouteSelection =
        (a.select(o, e, inputId, outputId) as RouteSelectionResult.Selected).selection
    private fun rejected(a: RouteSelectionAuthority, o: RouteOwner, e: RouteEpoch,
        reason: SelectionReason, inputId: Int = 20, outputId: Int = 10) {
        assertEquals(RouteSelectionResult.Rejected(reason), a.select(o, e, inputId, outputId))
    }

    @Test fun newOwnerAndEveryEnumerationRevokeOldOpaqueChain() {
        val a = RouteSelectionAuthority()
        val o1 = checkNotNull(a.openOwner())
        val e1 = checkNotNull(a.enumerate(o1, ports()))
        val s1 = selected(a, o1, e1)
        assertTrue(a.isCurrent(s1))
        val e2 = checkNotNull(a.enumerate(o1, ports()))
        assertNotSame(e1, e2)
        assertFalse(a.isCurrent(s1))
        rejected(a, o1, e1, SelectionReason.STALE_EPOCH)
        val s2 = selected(a, o1, e2)
        val o2 = checkNotNull(a.openOwner())
        assertNotSame(o1, o2)
        assertFalse(a.isCurrent(s2))
        assertNull(a.enumerate(o1, ports()))
        rejected(a, o1, e2, SelectionReason.STALE_OWNER)
        val e3 = checkNotNull(a.enumerate(o2, ports()))
        val s3 = selected(a, o2, e3)
        assertSame(o2, s3.owner)
        assertSame(e3, s3.epoch)
        assertTrue(a.isCurrent(s3))
        rejected(a, o2, e2, SelectionReason.STALE_EPOCH)
        assertTrue(a.isCurrent(s3))
    }

    @Test fun foreignAndClosedReferencesCannotMutateCurrentAuthority() {
        val a = RouteSelectionAuthority()
        val b = RouteSelectionAuthority()
        val o = checkNotNull(a.openOwner())
        val e = checkNotNull(a.enumerate(o, ports()))
        val s = selected(a, o, e)
        val bo = checkNotNull(b.openOwner())
        val be = checkNotNull(b.enumerate(bo, ports()))
        val bs = selected(b, bo, be)
        assertEquals(s.generation, bs.generation)
        assertFalse(a.isCurrent(bs))
        assertFalse(b.isCurrent(s))
        assertFalse(a.revoke(bs))
        assertFalse(a.closeOwner(bo))
        assertNull(a.enumerate(bo, ports()))
        rejected(a, bo, be, SelectionReason.STALE_OWNER, 999, 999)
        rejected(a, o, be, SelectionReason.STALE_EPOCH, 999, 999)
        assertTrue(a.isCurrent(s))
        assertTrue(b.isCurrent(bs))
        assertTrue(b.closeOwner(bo))
        assertNull(b.enumerate(bo, ports()))
        assertNull(a.enumerate(bo, ports()))
        assertTrue(a.isCurrent(s))
    }

    @Test fun repeatSelectionIsFreshRevokeAndCloseAreOneShotAndReplayIsInert() {
        val a = RouteSelectionAuthority()
        val o = checkNotNull(a.openOwner())
        val e = checkNotNull(a.enumerate(o, ports()))
        val s1 = selected(a, o, e)
        val s2 = selected(a, o, e)
        assertNotSame(s1, s2)
        assertEquals(1L, s1.generation)
        assertEquals(2L, s2.generation)
        assertFalse(a.isCurrent(s1))
        assertFalse(a.revoke(s1))
        assertTrue(a.isCurrent(s2))
        assertTrue(a.revoke(s2))
        assertFalse(a.revoke(s2))
        val s3 = selected(a, o, e)
        assertEquals(3L, s3.generation)
        assertTrue(a.closeOwner(o))
        assertFalse(a.closeOwner(o))
        assertFalse(a.revoke(s3))
        assertFalse(a.isCurrent(s3))
        rejected(a, o, e, SelectionReason.STALE_OWNER)
        val o2 = checkNotNull(a.openOwner())
        val e2 = checkNotNull(a.enumerate(o2, ports()))
        val s4 = selected(a, o2, e2)
        assertEquals(4L, s4.generation)
        assertFalse(a.closeOwner(o))
        assertFalse(a.revoke(s2))
        rejected(a, o, e, SelectionReason.STALE_OWNER)
        assertTrue(a.isCurrent(s4))
    }

    @Test fun currentRejectionRevokesButDoesNotSpendGenerationOrCloseEpoch() {
        val a = RouteSelectionAuthority()
        val o = checkNotNull(a.openOwner())
        val e = checkNotNull(a.enumerate(o, RouteEnumeration(
            listOf(input, input.copy(id = 21, family = RouteFamily.OTHER)), listOf(output))))
        val s1 = selected(a, o, e)
        rejected(a, o, e, SelectionReason.UNSUPPORTED_PORT, 21, 10)
        assertFalse(a.isCurrent(s1))
        val s2 = selected(a, o, e)
        assertEquals(2L, s2.generation)
        rejected(a, o, e, SelectionReason.PORT_UNAVAILABLE, 99, 10)
        assertFalse(a.isCurrent(s2))
        val s3 = selected(a, o, e)
        rejected(a, o, e, SelectionReason.PORT_UNAVAILABLE, 21, 99)
        assertFalse(a.isCurrent(s3))
        val s4 = selected(a, o, e)
        assertEquals(4L, s4.generation)
        rejected(a, o, e, SelectionReason.PORT_UNAVAILABLE, 20, 99)
        assertFalse(a.isCurrent(s4))
        assertEquals(5L, selected(a, o, e).generation)
    }

    @Test fun invalidEnumerationStillIssuesFreshEpochAndPriorityIsLiteral() {
        val invalidEnumerations = listOf(
            RouteEnumeration(listOf(input, input), listOf(output)),
            RouteEnumeration(listOf(input, input.copy(family = RouteFamily.OTHER)), listOf(output)),
            RouteEnumeration(listOf(input), listOf(output, output)),
            RouteEnumeration(listOf(input), listOf(output, output.copy(family = RouteFamily.OTHER))),
            RouteEnumeration(listOf(input.copy(role = RouteRole.OUTPUT)), listOf(output)),
            RouteEnumeration(listOf(input), listOf(output.copy(role = RouteRole.INPUT))),
            RouteEnumeration(listOf(input) + (1000..1127).map { input.copy(id = it) }, listOf(output)),
            RouteEnumeration(listOf(input), listOf(output) + (2000..2127).map { output.copy(id = it) }),
        )
        for (invalid in invalidEnumerations) {
            val a = RouteSelectionAuthority()
            val o = checkNotNull(a.openOwner())
            val oldEpoch = checkNotNull(a.enumerate(o, ports()))
            val s = selected(a, o, oldEpoch)
            val e = checkNotNull(a.enumerate(o, invalid))
            assertNotSame(oldEpoch, e)
            assertFalse(a.isCurrent(s))
            rejected(a, o, e, SelectionReason.INVALID_ENUMERATION, 999, 999)
            rejected(a, o, oldEpoch, SelectionReason.STALE_EPOCH, 999, 999)
            val foreignOwner = checkNotNull(RouteSelectionAuthority().openOwner())
            rejected(a, foreignOwner, oldEpoch, SelectionReason.STALE_OWNER, 999, 999)
        }
    }

    @Test fun empty128And129AndDirectionEqualityHaveIndependentLiteralOutcomes() {
        val a = RouteSelectionAuthority()
        val o = checkNotNull(a.openOwner())
        for (empty in listOf(RouteEnumeration(emptyList(), emptyList()),
            RouteEnumeration(emptyList(), listOf(output)), RouteEnumeration(listOf(input), emptyList()))) {
            val e = checkNotNull(a.enumerate(o, empty))
            rejected(a, o, e, SelectionReason.PORT_UNAVAILABLE)
        }
        val inputs = listOf(input) + (1000..1126).map { input.copy(id = it) }
        val outputs = listOf(output) + (2000..2126).map { output.copy(id = it) }
        for (enumeration in listOf(RouteEnumeration(inputs, outputs),
            RouteEnumeration(inputs.reversed(), outputs.reversed()))) {
            val e = checkNotNull(a.enumerate(o, enumeration))
            assertTrue(a.isCurrent(selected(a, o, e)))
        }
        for (enumeration in listOf(
            RouteEnumeration(inputs + input.copy(id = 9999), outputs),
            RouteEnumeration(listOf(input.copy(id = 9999)) + inputs.reversed(), outputs),
            RouteEnumeration(inputs, outputs + output.copy(id = 9999)),
            RouteEnumeration(inputs, listOf(output.copy(id = 9999)) + outputs.reversed()),
        )) {
            val e = checkNotNull(a.enumerate(o, enumeration))
            rejected(a, o, e, SelectionReason.INVALID_ENUMERATION)
        }
        for (id in listOf(Int.MIN_VALUE, -1, 0, Int.MAX_VALUE)) {
            val e = checkNotNull(a.enumerate(o, RouteEnumeration(
                listOf(input.copy(id = id)), listOf(output.copy(id = id)))))
            assertTrue(a.isCurrent(selected(a, o, e, id, id)))
        }
    }

    @Test fun otherNonselectedPortIsAllowedButEitherSelectedOtherIsRejected() {
        val a = RouteSelectionAuthority()
        val o = checkNotNull(a.openOwner())
        val e = checkNotNull(a.enumerate(o, RouteEnumeration(
            listOf(input, input.copy(id = 21, family = RouteFamily.OTHER)),
            listOf(output, output.copy(id = 11, family = RouteFamily.OTHER)))))
        assertTrue(a.isCurrent(selected(a, o, e)))
        rejected(a, o, e, SelectionReason.UNSUPPORTED_PORT, 21, 10)
        rejected(a, o, e, SelectionReason.UNSUPPORTED_PORT, 20, 11)
        rejected(a, o, e, SelectionReason.UNSUPPORTED_PORT, 21, 11)
        rejected(a, o, e, SelectionReason.PORT_UNAVAILABLE, 21, 99)
        rejected(a, o, e, SelectionReason.PORT_UNAVAILABLE, 99, 11)
    }

    @Test fun snapshotsOwnBothListsAndCannotBeChangedByJvmMutationSurfaces() {
        val sourceInputs = mutableListOf(input)
        val sourceOutputs = mutableListOf(output)
        val enumeration = RouteEnumeration(sourceInputs, sourceOutputs)
        sourceInputs.clear()
        sourceInputs.add(input.copy(id = 99))
        sourceOutputs[0] = output.copy(id = 99)
        sourceOutputs.add(output.copy(id = 100))
        assertEquals(listOf(input), enumeration.inputs)
        assertEquals(listOf(output), enumeration.outputs)
        assertNotSame(sourceInputs, enumeration.inputs)
        assertNotSame(sourceOutputs, enumeration.outputs)
        for ((snapshot, original) in listOf(enumeration.inputs to input, enumeration.outputs to output)) {
            val replacement = original.copy(id = 999)
            tryMutation { (snapshot as MutableList<RoutePort>).add(replacement) }
            tryMutation { (snapshot as MutableList<RoutePort>)[0] = replacement }
            tryMutation { (snapshot as MutableList<RoutePort>).removeAt(0) }
            tryMutation { (snapshot as MutableList<RoutePort>).clear() }
            tryMutation {
                val iterator = (snapshot as MutableList<RoutePort>).iterator()
                iterator.next()
                iterator.remove()
            }
            // java.util.Collections writes through the JVM List.set path.
            tryMutation { java.util.Collections.fill(snapshot as MutableList<RoutePort>, replacement) }
            assertEquals(listOf(original), snapshot)
        }
        val a = RouteSelectionAuthority()
        val o = checkNotNull(a.openOwner())
        val e = checkNotNull(a.enumerate(o, enumeration))
        assertTrue(a.isCurrent(selected(a, o, e)))
    }
    private fun tryMutation(action: () -> Unit) {
        try {
            action()
            fail("Immutable snapshot accepted a mutator")
        } catch (_: UnsupportedOperationException) {
            // Required immutable wrapper may reject the JVM operation.
        } catch (_: ClassCastException) {
            // Rejection may happen at the Kotlin mutable interface boundary.
        }
    }

    private class CopyFailure : RuntimeException()
    private class ThrowingList(private val failSize: Boolean) : AbstractList<RoutePort>() {
        override val size: Int get() = if (failSize) throw CopyFailure() else 1
        override fun get(index: Int): RoutePort = throw CopyFailure()
    }
    @Test fun copyErrorsPropagateWithoutChangingExistingAuthorityOrCounter() {
        val a = RouteSelectionAuthority()
        val o = checkNotNull(a.openOwner())
        val e = checkNotNull(a.enumerate(o, ports()))
        val s = selected(a, o, e)
        for (bad in listOf(ThrowingList(true), ThrowingList(false))) {
            for (badInput in listOf(true, false)) {
                try {
                    if (badInput) RouteEnumeration(bad, listOf(output))
                    else RouteEnumeration(listOf(input), bad)
                    fail("Caller copy exception was swallowed")
                } catch (_: CopyFailure) {
                    // Constructor failure is not a partial publication or successful empty list.
                }
                assertTrue(a.isCurrent(s))
            }
        }
        assertEquals(2L, selected(a, o, e).generation)
    }

    @Test fun callerReadsOccurOnlyDuringCopyAndOutsideAuthorityMonitor() {
        val a = RouteSelectionAuthority()
        val o = checkNotNull(a.openOwner())
        val e = checkNotNull(a.enumerate(o, ports()))
        val s = selected(a, o, e)
        val worker = Executors.newSingleThreadExecutor()
        var copyingFinished = false
        var reads = 0
        val source = object : AbstractList<RoutePort>() {
            private fun observe() {
                check(!copyingFinished) { "Authority re-read caller collection" }
                reads++
                // A different thread must be able to acquire the leaf monitor during caller code.
                assertTrue(worker.submit(Callable { a.isCurrent(s) }).get(2, TimeUnit.SECONDS))
            }
            override val size: Int get() { observe(); return 1 }
            override fun get(index: Int): RoutePort { observe(); return input }
        }
        try {
            val enumeration = RouteEnumeration(source, listOf(output))
            assertTrue(reads > 0)
            copyingFinished = true
            val readsAtCopy = reads
            val newEpoch = checkNotNull(a.enumerate(o, enumeration))
            val newSelection = selected(a, o, newEpoch)
            assertFalse(a.isCurrent(s))
            assertTrue(a.isCurrent(newSelection))
            assertTrue(a.revoke(newSelection))
            assertTrue(a.closeOwner(o))
            assertEquals(readsAtCopy, reads)
        } finally {
            worker.shutdownNow()
            assertTrue(worker.awaitTermination(2, TimeUnit.SECONDS))
        }
    }

    @Test fun productionGenerationHelperHasAllFiniteBoundaryOracles() {
        assertNull(nextRouteGeneration(Long.MIN_VALUE))
        assertNull(nextRouteGeneration(-1))
        assertEquals(1L, nextRouteGeneration(0))
        assertEquals(2L, nextRouteGeneration(1))
        assertEquals(Long.MAX_VALUE - 1, nextRouteGeneration(Long.MAX_VALUE - 2))
        assertEquals(Long.MAX_VALUE, nextRouteGeneration(Long.MAX_VALUE - 1))
        assertNull(nextRouteGeneration(Long.MAX_VALUE))
    }
}
