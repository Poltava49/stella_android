package com.samantha.assistant

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.InferenceOwnership
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LlmTerminalObserverTest {
    private fun state(status: LocalLlmCoordinator.Status, busy: Boolean = false) =
        LocalLlmCoordinator.State(busy, true, status)
    private val idle get() = state(LocalLlmCoordinator.Status.IDLE)
    private fun failure(body: () -> Unit): AssertionError {
        try { body() } catch (expected: AssertionError) { return expected }
        error("Expected terminal failure")
    }

    @Test fun initialQueuedIdleAndBusyNeverReplaceFastTerminal() {
        for (success in listOf(LocalLlmCoordinator.Status.DONE, LocalLlmCoordinator.Status.LIMIT)) {
            val observer = LlmTerminalObserver(now = { 0L })
            observer.observe(idle)
            observer.observe(state(LocalLlmCoordinator.Status.CANCELLED))
            observer.observe(state(LocalLlmCoordinator.Status.DONE))
            observer.arm(idle)
            observer.observe(idle)
            for (status in LocalLlmCoordinator.Status.values()) observer.observe(state(status, true))
            observer.observe(state(success))
            observer.observe(state(LocalLlmCoordinator.Status.ERROR))
            assertEquals(success, observer.awaitSuccess().status)
        }
        // No BUSY callback is required, even when all delivered states are already settled.
        val fast = LlmTerminalObserver(now = { 0L })
        fast.arm(idle)
        fast.observe(state(LocalLlmCoordinator.Status.DONE))
        assertEquals(LocalLlmCoordinator.Status.DONE, fast.awaitSuccess().status)
    }

    @Test fun armingRequiresFreshIdleAndCleanupRunsWithoutAnError() {
        for (initial in listOf(state(LocalLlmCoordinator.Status.DONE), state(LocalLlmCoordinator.Status.IDLE, true))) {
            try {
                LlmTerminalObserver().arm(initial)
                fail("Non-fresh coordinator must be rejected")
            } catch (_: IllegalStateException) { }
        }
        val observer = LlmTerminalObserver(now = { 0L })
        observer.arm(idle)
        try { observer.arm(idle); fail("Second arm must be rejected") }
        catch (_: IllegalStateException) { }
        val order = mutableListOf<String>()
        observer.finish(null, { order.add("trace_finish") }, { order.add("unsubscribe") })
        assertEquals(listOf("trace_finish", "unsubscribe"), order)
    }

    @Test fun everySettledFailureIsImmutableAndExplicit() {
        val excluded = setOf(LocalLlmCoordinator.Status.IDLE, LocalLlmCoordinator.Status.DONE, LocalLlmCoordinator.Status.LIMIT)
        for (status in LocalLlmCoordinator.Status.values().filter { it !in excluded }) {
            val observer = LlmTerminalObserver(now = { 0L })
            observer.arm(idle)
            observer.observe(state(status))
            observer.observe(state(LocalLlmCoordinator.Status.DONE))
            val error = failure { observer.awaitSuccess() }
            assertEquals("LLM terminal status=$status timeout=false", error.message)
        }
    }

    @Test fun deadlineIsInclusiveAndCloseGetsOnlyTheRemainder() {
        for (offset in listOf(119_999L, 120_000L, 120_001L)) {
            var clock = 700L
            val observer = LlmTerminalObserver(now = { clock })
            observer.arm(idle)
            clock += offset
            observer.observe(state(LocalLlmCoordinator.Status.DONE))
            assertEquals((120_000L - offset).coerceAtLeast(0L), observer.remainingMillis())
            if (offset < 120_000L) assertEquals(LocalLlmCoordinator.Status.DONE, observer.awaitSuccess().status)
            else assertTrue(failure { observer.awaitSuccess() }.message!!.contains("timeout=true"))
        }
        var clock = 0L
        val missing = LlmTerminalObserver(now = { clock })
        missing.arm(idle)
        missing.observe(idle)
        missing.observe(state(LocalLlmCoordinator.Status.STOPPING, true))
        clock = 120_000L
        assertTrue(failure { missing.awaitSuccess() }.message!!.contains("timeout=true"))
        missing.observe(state(LocalLlmCoordinator.Status.DONE))
        assertTrue(failure { missing.awaitSuccess() }.message!!.contains("timeout=true"))
    }

    // BEGIN deterministic timeout/terminal race regression (also runnable with JVM DTO stubs).
    @Test fun timeoutSnapshotPreservesConcurrentFirstTerminal() {
        for (status in listOf(LocalLlmCoordinator.Status.DONE, LocalLlmCoordinator.Status.CANCELLED)) {
            lateinit var observer: LlmTerminalObserver
            var delivered = false
            observer = LlmTerminalObserver(now = { 0L }, budgetMillis = 1L, beforeTimeoutSnapshot = {
                check(!delivered)
                delivered = true
                observer.observe(LocalLlmCoordinator.State(false, true, status))
            })
            observer.arm(LocalLlmCoordinator.State(false, true, LocalLlmCoordinator.Status.IDLE))
            var result: LlmTerminalObserver.Outcome? = null
            var rejection: AssertionError? = null
            try { result = observer.awaitSuccess() } catch (failure: AssertionError) { rejection = failure }
            check(delivered)
            if (status == LocalLlmCoordinator.Status.DONE) {
                check(rejection == null) { "First DONE replaced: ${rejection?.message}" }
                check(result?.status == status && !result.timedOut)
            } else {
                check(rejection?.message == "LLM terminal status=CANCELLED timeout=false") {
                    "First CANCELLED replaced: ${rejection?.message}"
                }
            }
        }
    }
    // END deterministic timeout/terminal race regression.

    @Test fun cleanupFollowsTraceAndPreservesPrimaryAndClosedGate() {
        for (primaryPresent in listOf(false, true)) for (exportFails in listOf(false, true)) {
            val observer = LlmTerminalObserver(now = { 0L })
            observer.arm(idle)
            observer.observe(state(LocalLlmCoordinator.Status.DONE))
            val order = mutableListOf<String>()
            val primary = if (primaryPresent) AssertionError("primary") else null
            val exportFailure = AssertionError("export")
            val cleanupFailure = AssertionError("cleanup")
            val execute = {
                observer.finish(primary, report = {
                    order.add("test_exit"); order.add("trace_finish")
                    if (exportFails) throw exportFailure
                }, unsubscribe = {
                    order.add("observer_unsubscribe")
                    observer.observe(state(LocalLlmCoordinator.Status.ERROR))
                    throw cleanupFailure
                })
            }
            if (primary == null) {
                val actual = failure(execute)
                assertSame(if (exportFails) exportFailure else cleanupFailure, actual)
                if (exportFails) assertArrayEquals(arrayOf(cleanupFailure), actual.suppressed)
            } else {
                execute()
                assertEquals(if (exportFails) 2 else 1, primary.suppressed.size)
                assertSame(cleanupFailure, primary.suppressed.last())
            }
            order.add("scenario_close")
            assertEquals(listOf("test_exit", "trace_finish", "observer_unsubscribe", "scenario_close"), order)
            assertEquals(LocalLlmCoordinator.Status.DONE, observer.awaitSuccess().status)
        }
        val closed = LlmTerminalObserver(now = { 0L }, budgetMillis = 1)
        closed.arm(idle)
        closed.finish(null, {}, {})
        closed.observe(state(LocalLlmCoordinator.Status.DONE))
        assertTrue(failure { closed.awaitSuccess() }.message!!.contains("timeout=true"))
    }

    @Test(timeout = 30_000) fun realQueuedPrecreateCancellationFailsObserverWithoutWaitingForClose() {
        verifyRealCoordinator(cancelBeforeCreate = true, closeFails = false)
    }

    @Test(timeout = 30_000) fun realCloseErrorRejectsSuccessEvenWhenCloseLatchWasReleased() {
        verifyRealCoordinator(cancelBeforeCreate = false, closeFails = true)
    }

    @Test(timeout = 30_000) fun realSuccessfulClosePrecedesSettledSuccess() {
        verifyRealCoordinator(cancelBeforeCreate = false, closeFails = false)
    }

    private fun verifyRealCoordinator(cancelBeforeCreate: Boolean, closeFails: Boolean) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as Application
        val dir = Files.createTempDirectory(app.cacheDir.toPath(), "terminal65-").toFile()
        val bytes = byteArrayOf(1, 2, 3)
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val store = LocalModelStore(dir, LocalModelStore.Spec(3, hash))
        store.modelFile.writeBytes(bytes)
        val factories = AtomicInteger(); val creates = AtomicInteger(); val generates = AtomicInteger(); val closes = AtomicInteger()
        val closed = CountDownLatch(1)
        val successfulCloses = AtomicInteger()
        val engine = object : LocalLlmCoordinator.Engine {
            override fun create(): Long { creates.incrementAndGet(); return 17L }
            override fun load(handle: Long, path: String) = true
            override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int { generates.incrementAndGet(); return 0 }
            override fun cancel(handle: Long) = Unit
            override fun close(handle: Long) {
                try {
                    closes.incrementAndGet()
                    if (closeFails) throw IllegalStateException("synthetic close failure")
                    successfulCloses.incrementAndGet()
                } finally { closed.countDown() }
            }
        }
        val coordinator = LocalLlmCoordinator(app, store, engineFactory = { factories.incrementAndGet(); engine }, inference = InferenceOwnership())
        val observer = LlmTerminalObserver(budgetMillis = 5_000L)
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val blockerFailure = AtomicReference<Throwable?>()
        var observerToken: Long? = null
        var owner: Long? = null
        try {
            val workerField = LocalLlmCoordinator::class.java.getDeclaredField("worker").apply { isAccessible = true }
            (workerField.get(coordinator) as ExecutorService).execute {
                try { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
                catch (error: Throwable) { blockerFailure.set(error) }
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                owner = coordinator.subscribe { _, _ -> }
                observerToken = coordinator.subscribe { value, _ -> observer.observe(value) }
                assertNotEquals(owner, observerToken)
                observer.arm(coordinator.snapshot())
                assertTrue(coordinator.answer(checkNotNull(owner), "Синтетический вопрос"))
                // Removing a distinct passive subscriber must not cancel the Voice owner job.
                val passive = coordinator.subscribe { _, _ -> }
                coordinator.unsubscribe(passive)
                assertTrue(coordinator.snapshot().busy)
                if (cancelBeforeCreate) coordinator.cancel(owner)
            }
            release.countDown()
            val expected = when {
                cancelBeforeCreate -> LocalLlmCoordinator.Status.CANCELLED
                closeFails -> LocalLlmCoordinator.Status.ERROR
                else -> LocalLlmCoordinator.Status.DONE
            }
            if (expected == LocalLlmCoordinator.Status.DONE) {
                assertEquals(expected, observer.awaitSuccess().status)
                assertEquals(0L, closed.count)
                assertEquals(1, successfulCloses.get())
            } else assertEquals("LLM terminal status=$expected timeout=false", failure { observer.awaitSuccess() }.message)
            coordinator.workerBarrierForTests()
            assertNull(blockerFailure.get())
            assertEquals(expected, coordinator.snapshot().status)
            assertFalse(coordinator.snapshot().busy)
            val sessions = if (cancelBeforeCreate) 0 else 1
            assertEquals(sessions, factories.get()); assertEquals(sessions, creates.get())
            assertEquals(sessions, generates.get()); assertEquals(sessions, closes.get())
            assertEquals(if (cancelBeforeCreate) 1L else 0L, closed.count)
            assertEquals(if (!cancelBeforeCreate && !closeFails) 1 else 0, successfulCloses.get())
        } finally {
            release.countDown()
            try { observer.finish(null, {}, { observerToken?.let(coordinator::unsubscribe) }) }
            finally {
                try { owner?.let(coordinator::unsubscribe); coordinator.shutdownForTests() }
                finally { dir.deleteRecursively() }
            }
        }
    }
}
