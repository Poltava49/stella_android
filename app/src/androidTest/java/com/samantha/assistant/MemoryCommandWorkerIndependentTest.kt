package com.samantha.assistant

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual process worker's slot/finally only; not a fabricated service completion receipt. */
@RunWith(AndroidJUnit4::class)
class MemoryCommandWorkerIndependentTest {
    @Test(timeout = 10000) fun heldActualWorkerRefusesSecondDispatchUntilActualFinallyRelease() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1); val finished = CountDownLatch(1)
        val taskReturns = AtomicBoolean(); val afterSawBusy = AtomicBoolean(true)
        val afterCalls = AtomicInteger(); val foreignTask = AtomicInteger(); val foreignAfter = AtomicInteger()
        assertFalse(MemoryCommandWorker.isBusy())
        try {
            assertTrue(MemoryCommandWorker.enqueueIfIdle(Runnable {
                entered.countDown(); check(release.await(3, TimeUnit.SECONDS)); taskReturns.set(true)
            }, {
                afterSawBusy.set(MemoryCommandWorker.isBusy()); afterCalls.incrementAndGet(); finished.countDown()
            }))
            assertTrue(entered.await(2, TimeUnit.SECONDS)); assertTrue(MemoryCommandWorker.isBusy())
            assertFalse(MemoryCommandWorker.enqueueIfIdle(Runnable { foreignTask.incrementAndGet() }, { foreignAfter.incrementAndGet() }))
            assertFalse(taskReturns.get()); assertEquals(0, afterCalls.get())
            assertEquals(0, foreignTask.get()); assertEquals(0, foreignAfter.get())
            release.countDown(); assertTrue(finished.await(2, TimeUnit.SECONDS))
            assertTrue(taskReturns.get()); assertFalse(afterSawBusy.get()); assertFalse(MemoryCommandWorker.isBusy())
            assertEquals(1, afterCalls.get()); assertEquals(0, foreignTask.get()); assertEquals(0, foreignAfter.get())
        } finally { release.countDown(); assertTrue(finished.await(3, TimeUnit.SECONDS)) }
    }

    @Test(timeout = 10000) fun afterReleaseCanClaimNextSlotWithoutRenewingOrReleasingOtherJob() {
        val firstAfter = CountDownLatch(1); val secondEntered = CountDownLatch(1)
        val secondRelease = CountDownLatch(1); val secondAfter = CountDownLatch(1)
        val admitted = AtomicBoolean(); val firstCalls = AtomicInteger(); val secondCalls = AtomicInteger()
        assertFalse(MemoryCommandWorker.isBusy())
        try {
            assertTrue(MemoryCommandWorker.enqueueIfIdle(Runnable {}, {
                firstCalls.incrementAndGet()
                admitted.set(MemoryCommandWorker.enqueueIfIdle(Runnable {
                    secondEntered.countDown(); check(secondRelease.await(3, TimeUnit.SECONDS))
                }, { secondCalls.incrementAndGet(); secondAfter.countDown() }))
                firstAfter.countDown()
            }))
            assertTrue(firstAfter.await(2, TimeUnit.SECONDS)); assertTrue(admitted.get())
            assertTrue(secondEntered.await(2, TimeUnit.SECONDS)); assertTrue(MemoryCommandWorker.isBusy())
            assertEquals(1, firstCalls.get()); assertEquals(0, secondCalls.get())
            secondRelease.countDown(); assertTrue(secondAfter.await(2, TimeUnit.SECONDS))
            assertFalse(MemoryCommandWorker.isBusy()); assertEquals(1, secondCalls.get())
        } finally { secondRelease.countDown(); assertTrue(secondAfter.await(3, TimeUnit.SECONDS)) }
    }
}
