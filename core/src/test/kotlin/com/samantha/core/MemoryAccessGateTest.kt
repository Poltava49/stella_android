package com.samantha.core

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class MemoryAccessGateTest {
    @Test fun inactiveAndLockedEntryDoNotAcceptResults() {
        val gate = MemoryAccessGate()
        assertFalse(gate.accepts(0, true))
        assertNull(gate.enter(false))
        assertFalse(gate.accepts(1, true))
        assertFalse(gate.accepts(1, false))
    }

    @Test fun unlockedEntryAcceptsOnlyItsTicketWhileUnlocked() {
        val gate = MemoryAccessGate()
        val ticket = gate.enter(true)!!
        assertTrue(gate.accepts(ticket, true))
        assertFalse(gate.accepts(ticket, false))
        assertFalse(gate.accepts(ticket - 1, true))
        assertFalse(gate.accepts(ticket + 1, true))
    }

    @Test fun leavingInvalidatesRequestAndIsIdempotent() {
        val gate = MemoryAccessGate()
        val ticket = gate.enter(true)!!
        gate.leave()
        assertFalse(gate.accepts(ticket, true))
        gate.leave()
        assertFalse(gate.accepts(ticket, true))
        val next = gate.enter(true)!!
        assertTrue(gate.accepts(next, true))
        assertFalse(gate.accepts(ticket, true))
    }

    @Test fun everyEntryInvalidatesPreviousRequestIncludingLockedEntry() {
        val gate = MemoryAccessGate()
        val first = gate.enter(true)!!
        val second = gate.enter(true)!!
        assertNotEquals(first, second)
        assertFalse(gate.accepts(first, true))
        assertTrue(gate.accepts(second, true))
        assertNull(gate.enter(false))
        assertFalse(gate.accepts(second, true))
        val third = gate.enter(true)!!
        assertFalse(gate.accepts(first, true))
        assertFalse(gate.accepts(second, true))
        assertTrue(gate.accepts(third, true))
    }

    @Test fun concurrentRequestsHaveDistinctTicketsAndOnlyLatestCanComplete() {
        val gate = MemoryAccessGate()
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val tasks = List(2) {
                executor.submit<Long> {
                    assertTrue(start.await(5, TimeUnit.SECONDS))
                    gate.enter(true)!!
                }
            }
            start.countDown()
            val tickets = tasks.map { it.get(10, TimeUnit.SECONDS) }
            assertEquals(2, tickets.toSet().size)
            assertEquals(1, tickets.count { gate.accepts(it, true) })
            assertTrue(gate.accepts(tickets.max(), true))
            gate.leave()
            assertTrue(tickets.none { gate.accepts(it, true) })
        } finally {
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        }
    }
}
