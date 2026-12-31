package com.samantha.assistant

import android.app.Application
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.CapturedPcm
import com.samantha.core.DictationError
import com.samantha.core.DictationSession
import com.samantha.core.InferenceKind
import com.samantha.core.LocalAnswerPolicy
import com.samantha.core.OwnerAllocation
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InferenceAdmissionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val bytes = byteArrayOf(1, 2, 3)
    private val unusedEngine = object : LocalLlmCoordinator.Engine {
        override fun create(): Long = error("No inference expected")
        override fun load(handle: Long, path: String): Boolean = error("No inference expected")
        override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int = error("No inference expected")
        override fun cancel(handle: Long) = Unit
        override fun close(handle: Long) = Unit
    }
    private fun coordinator(
        engine: LocalLlmCoordinator.Engine = unusedEngine,
        source: ((Uri) -> Pair<java.io.InputStream, Long?>)? = null,
        promptBuilder: (String) -> ByteArray = LocalAnswerPolicy::prompt,
    ): LocalLlmCoordinator {
        val dir = File(context.noBackupFilesDir, "inference-admission-test").apply { deleteRecursively(); mkdirs() }
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val store = LocalModelStore(dir, LocalModelStore.Spec(bytes.size.toLong(), sha))
        store.install(bytes.inputStream(), null) { false }
        return if (source == null) LocalLlmCoordinator(context.applicationContext as Application, store, { engine }, promptBuilder = promptBuilder)
        else LocalLlmCoordinator(context.applicationContext as Application, store, { engine }, source = source, promptBuilder = promptBuilder)
    }
    private fun reserve() = checkNotNull(DictationCoordinator.reserve { _, _ -> error("No proposal expected") })
    private fun pcm(session: DictationSession): CapturedPcm {
        check(session.confirmRoute(session.token))
        check(session.append(session.token, shortArrayOf(12, -23), 2))
        check(session.finishCapture(session.token))
        return checkNotNull(session.captureReleased(session.token, true))
    }
    private fun awaitIdle(coordinator: LocalLlmCoordinator) {
        val finished = CountDownLatch(1)
        val observer = coordinator.subscribe { state, _ ->
            if (!state.busy && state.status != LocalLlmCoordinator.Status.IDLE) finished.countDown()
        }
        try { assertTrue(finished.await(5, TimeUnit.SECONDS)) }
        finally { coordinator.unsubscribe(observer) }
    }

    @Test fun existingAudioOwnershipRejectsLlmWithoutAcquiringInferenceLease() {
        val coordinator = coordinator()
        val observer = coordinator.subscribe { _, _ -> }
        val audioOwner = (AudioRuntime.nextOwner() as? OwnerAllocation.Granted)?.owner ?: error("Unexpected Denied in audio owner test fixture")
        check(AudioRuntime.ownership.acquire(audioOwner, com.samantha.core.AudioKind.DIAGNOSTIC))
        try {
            assertFalse(coordinator.answer(observer, "Привет"))
            assertFalse(coordinator.delete(observer))
            assertFalse(InferenceRuntime.isBusy())
            assertTrue(AudioRuntime.ownership.owns(audioOwner))
        } finally {
            AudioRuntime.ownership.completeCleanup(audioOwner, true)
            coordinator.unsubscribe(observer); coordinator.shutdownForTests()
        }
    }

    @Test fun cancelBeforeQueueReleasesAdmissionAndAssociationAloneDoesNotPinIt() {
        val session = reserve()
        try {
            DictationCoordinator.associateOwner(session, 100)
            assertTrue(InferenceRuntime.isBusy())
            DictationCoordinator.cancel(session)
            assertFalse(DictationCoordinator.captureEnqueued(session, 100))
            assertFalse(InferenceRuntime.isBusy())
            assertFalse(DictationCoordinator.captureCleanupComplete(session.token, 100, true))
            val lease = checkNotNull(InferenceRuntime.ownership.acquire(InferenceKind.LLM))
            assertTrue(InferenceRuntime.ownership.complete(lease, true))
        } finally { DictationCoordinator.cancel(session) }
    }

    @Test fun queuedCancelWaitsForMatchingCleanupBeforeAnyLlmOperation() {
        val coordinator = coordinator()
        val observer = coordinator.subscribe { _, _ -> }
        val session = reserve()
        try {
            assertTrue(DictationCoordinator.captureEnqueued(session, 101))
            DictationCoordinator.cancel(session)
            assertTrue(DictationCoordinator.isBusy())
            assertTrue(InferenceRuntime.isBusy())
            assertFalse(coordinator.answer(observer, "Привет"))
            assertFalse(coordinator.install(observer, Uri.parse("content://synthetic/model")))
            assertFalse(coordinator.delete(observer))
            assertFalse(DictationCoordinator.captureCleanupComplete(session.token + 1, 101, true))
            assertFalse(DictationCoordinator.captureCleanupComplete(session.token, 102, true))
            assertTrue(InferenceRuntime.isBusy())
            assertTrue(DictationCoordinator.captureCleanupComplete(session.token, 101, true))
            assertFalse(InferenceRuntime.isBusy())
            assertFalse(DictationCoordinator.captureCleanupComplete(session.token, 101, false))
            assertFalse(InferenceRuntime.isQuarantined())
            assertTrue(coordinator.delete(observer))
            awaitIdle(coordinator)
        } finally {
            DictationCoordinator.cancel(session)
            DictationCoordinator.captureCleanupComplete(session.token, 101, true)
            coordinator.unsubscribe(observer)
            coordinator.shutdownForTests()
        }
    }

    @Test fun successfulCaptureAckRetainsLeaseForDecodeAndCancelledDecodeWaitsForFinally() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val old = DictationCoordinator.decoder
        val session = reserve()
        val coordinator = coordinator()
        val observer = coordinator.subscribe { _, _ -> }
        DictationCoordinator.decoder = object : DictationCoordinator.Decoder, DictationObservedDecoderFactory {
            private val invocationOrdinals = AtomicInteger()
            private val before = CopyOnWriteArrayList<Pair<Int, DictationNativeSnapshot>>()
            private val after = CopyOnWriteArrayList<Pair<Int, DictationNativeSnapshot>>()
        override fun recognize(context: android.content.Context, pcm: com.samantha.core.CapturedPcm,
            cancelled: () -> Boolean): String = run {
            entered.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            "Привет"
        }
        override fun create(port: DictationNativeOperationPort): DictationCoordinator.Decoder {
            val source = this // This exact scoped source-audited body; not an arbitrary delegate.
            return DictationCoordinator.Decoder { context, pcm, cancelled ->
                val ordinal = invocationOrdinals.incrementAndGet()
                before.add(ordinal to port.snapshot())
                var primary: Throwable? = null
                try { source.recognize(context, pcm, cancelled) }
                catch (failure: Throwable) { primary = failure; throw failure }
                finally {
                    try { after.add(ordinal to port.snapshot()) }
                    catch (failure: Throwable) {
                        val original = primary
                        if (original == null) throw failure
                        if (original !== failure) try { original.addSuppressed(failure) }
                        catch (_: Throwable) { /* Observation must not replace the original body failure. */ }
                    }
                }
            }
        }
        }
        try {
            assertTrue(DictationCoordinator.captureEnqueued(session, 103))
            val capture = pcm(session)
            assertTrue(DictationCoordinator.captureCleanupComplete(session.token, 103, true))
            assertTrue(InferenceRuntime.isBusy())
            DictationCoordinator.decode(context, session, capture)
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                val memoryPressure = MemoryResourceProbe.controlledPressureBegin(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
                (context.applicationContext as SamanthaApplication).onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
                MemoryResourceProbe.controlledPressureEnd(memoryPressure, android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
            }
            assertFalse(session.canPresent(session.token))
            assertTrue(InferenceRuntime.isBusy())
            assertFalse(coordinator.delete(observer))
            release.countDown()
            DictationCoordinator.workerBarrierForTests()
            assertTrue(capture.bytes.all { it == 0.toByte() })
            assertFalse(InferenceRuntime.isBusy())
            instrumentation.waitForIdleSync()
        } finally {
            release.countDown()
            DictationCoordinator.workerBarrierForTests()
            DictationCoordinator.decoder = old
            DictationCoordinator.cancel(session)
            DictationCoordinator.captureCleanupComplete(session.token, 103, true)
            coordinator.unsubscribe(observer)
            coordinator.shutdownForTests()
        }
    }

    @Test fun rejectedQueuedCaptureReleasesOnlyItsLeaseAndCleanupFailureIsSticky() {
        val session = reserve()
        try {
            assertTrue(DictationCoordinator.captureEnqueued(session, 104))
            DictationCoordinator.reject(session.token, DictationError.BUSY)
            assertTrue(InferenceRuntime.isBusy())
            assertTrue(DictationCoordinator.captureCleanupComplete(session.token, 104, true))
            assertFalse(InferenceRuntime.isBusy())
            val failed = reserve()
            assertTrue(DictationCoordinator.captureEnqueued(failed, 105))
            DictationCoordinator.cancel(failed)
            assertTrue(DictationCoordinator.captureCleanupComplete(failed.token, 105, false))
            assertTrue(InferenceRuntime.isQuarantined())
            assertFalse(DictationCoordinator.captureCleanupComplete(failed.token, 105, true))
            assertNull(DictationCoordinator.reserve { _, _ -> error("Quarantined") })
            assertNull(InferenceRuntime.ownership.acquire(InferenceKind.LLM))
        } finally {
            DictationCoordinator.cancelActive()
            InferenceRuntime.resetForTests()
        }
    }

    @Test fun blockedLlmLoadAndCloseKeepAdmissionUntilCloseActuallyFinishes() {
        val loading = CountDownLatch(1)
        val loadRelease = CountDownLatch(1)
        val closing = CountDownLatch(1)
        val closeRelease = CountDownLatch(1)
        val generations = AtomicInteger()
        val engine = object : LocalLlmCoordinator.Engine {
            override fun create() = 17L
            override fun load(handle: Long, path: String): Boolean {
                loading.countDown(); check(loadRelease.await(10, TimeUnit.SECONDS)); return true
            }
            override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
                generations.incrementAndGet(); return 0
            }
            override fun cancel(handle: Long) = Unit
            override fun close(handle: Long) { closing.countDown(); check(closeRelease.await(10, TimeUnit.SECONDS)) }
        }
        val coordinator = coordinator(engine)
        val owner = coordinator.subscribe { _, _ -> }
        try {
            assertTrue(coordinator.answer(owner, "Привет"))
            assertTrue(loading.await(5, TimeUnit.SECONDS))
            coordinator.cancel(owner)
            assertNull(DictationCoordinator.reserve { _, _ -> error("LLM still loading") })
            loadRelease.countDown()
            assertTrue(closing.await(5, TimeUnit.SECONDS))
            assertTrue(InferenceRuntime.isBusy())
            assertFalse(coordinator.delete(owner))
            assertNull(DictationCoordinator.reserve { _, _ -> error("LLM still closing") })
            closeRelease.countDown()
            awaitIdle(coordinator)
            assertEquals(0, generations.get())
            assertFalse(InferenceRuntime.isBusy())
        } finally {
            loadRelease.countDown(); closeRelease.countDown()
            coordinator.unsubscribe(owner); coordinator.shutdownForTests()
        }
    }

    @Test fun nativeCloseFailureQuarantinesAdmissionEvenAfterWorkerReturns() {
        val engine = object : LocalLlmCoordinator.Engine {
            override fun create() = 18L
            override fun load(handle: Long, path: String) = true
            override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit) = 0
            override fun cancel(handle: Long) = Unit
            override fun close(handle: Long) { throw IllegalStateException("synthetic native close") }
        }
        val coordinator = coordinator(engine)
        val owner = coordinator.subscribe { _, _ -> }
        try {
            assertTrue(coordinator.answer(owner, "Привет"))
            coordinator.workerBarrierForTests()
            awaitIdle(coordinator)
            assertEquals(LocalLlmCoordinator.Status.ERROR, coordinator.snapshot().status)
            assertTrue(InferenceRuntime.isQuarantined())
            assertFalse(coordinator.delete(owner))
            assertNull(DictationCoordinator.reserve { _, _ -> error("Native cleanup is uncertain") })
        } finally {
            coordinator.unsubscribe(owner); coordinator.shutdownForTests()
            InferenceRuntime.resetForTests()
        }
    }

    @Test fun committedImportWaitsForAsynchronousCloseAndCloseExceptionsKeepInstalled() {
        for (failure in listOf(IOException("synthetic close"), IllegalStateException("synthetic close"))) {
            val closing = CountDownLatch(1)
            val closeRelease = CountDownLatch(1)
            val closes = AtomicInteger()
            val input = object : java.io.ByteArrayInputStream(bytes) {
                override fun close() {
                    closes.incrementAndGet()
                    closing.countDown()
                    check(closeRelease.await(10, TimeUnit.SECONDS))
                    throw failure
                }
            }
            val coordinator = coordinator(source = { input to bytes.size.toLong() })
            val owner = coordinator.subscribe { _, _ -> }
            try {
                assertTrue(coordinator.install(owner, Uri.parse("content://synthetic/model")))
                assertTrue(closing.await(5, TimeUnit.SECONDS))
                coordinator.workerBarrierForTests()
                assertTrue(coordinator.snapshot().busy)
                assertTrue(InferenceRuntime.isBusy())
                assertFalse(coordinator.answer(owner, "Привет"))
                assertFalse(coordinator.install(owner, Uri.parse("content://synthetic/model")))
                assertFalse(coordinator.delete(owner))
                assertNull(DictationCoordinator.reserve { _, _ -> error("Provider still closing") })
                closeRelease.countDown()
                awaitIdle(coordinator)
                assertEquals(LocalLlmCoordinator.Status.INSTALLED, coordinator.snapshot().status)
                assertTrue(coordinator.snapshot().installed)
                assertEquals(1, closes.get())
                assertFalse(InferenceRuntime.isBusy())
                assertFalse(InferenceRuntime.isQuarantined())
            } finally { closeRelease.countDown(); coordinator.unsubscribe(owner); coordinator.shutdownForTests() }
        }
    }

    @Test fun pressureDuringPromptPreparationInvalidatesPendingRequestButAllowsNewExplicitAsk() {
        val preparing = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val accepted = java.util.concurrent.atomic.AtomicBoolean(true)
        val engine = object : LocalLlmCoordinator.Engine {
            override fun create() = 19L
            override fun load(handle: Long, path: String) = true
            override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit) = 0
            override fun cancel(handle: Long) = Unit
            override fun close(handle: Long) = Unit
        }
        val coordinator = coordinator(engine, promptBuilder = { text ->
            if (calls.incrementAndGet() == 1) {
                preparing.countDown()
                check(release.await(10, TimeUnit.SECONDS))
            }
            LocalAnswerPolicy.prompt(text)
        })
        LocalLlmCoordinator.setForTests(coordinator)
        val owner = coordinator.subscribe { _, _ -> }
        val requester = Thread { accepted.set(coordinator.answer(owner, "Привет")) }
        try {
            requester.start()
            assertTrue(preparing.await(5, TimeUnit.SECONDS))
            assertFalse(coordinator.snapshot().busy)
            instrumentation.runOnMainSync {
                val memoryPressure = MemoryResourceProbe.controlledPressureBegin(null)
                (context.applicationContext as SamanthaApplication).onLowMemory()
                MemoryResourceProbe.controlledPressureEnd(memoryPressure, null)
            }
            release.countDown()
            requester.join(5000)
            assertFalse(requester.isAlive)
            assertFalse(accepted.get())
            assertFalse(InferenceRuntime.isBusy())
            assertTrue(coordinator.answer(owner, "Новый вопрос"))
            awaitIdle(coordinator)
            assertEquals(LocalLlmCoordinator.Status.DONE, coordinator.snapshot().status)
        } finally {
            release.countDown(); requester.join(5000)
            coordinator.unsubscribe(owner); LocalLlmCoordinator.setForTests(null); coordinator.shutdownForTests()
        }
    }

    @Test fun applicationPressureInvalidatesCompletedReviewWithoutStartingLlm() {
        val ready = CountDownLatch(1)
        val old = DictationCoordinator.decoder
        DictationCoordinator.decoder = object : DictationCoordinator.Decoder, DictationObservedDecoderFactory {
            private val invocationOrdinals = AtomicInteger()
            private val before = CopyOnWriteArrayList<Pair<Int, DictationNativeSnapshot>>()
            private val after = CopyOnWriteArrayList<Pair<Int, DictationNativeSnapshot>>()
        override fun recognize(context: android.content.Context, pcm: com.samantha.core.CapturedPcm,
            cancelled: () -> Boolean): String = run { "Привет"
        }
        override fun create(port: DictationNativeOperationPort): DictationCoordinator.Decoder {
            val source = this // This exact scoped source-audited body; not an arbitrary delegate.
            return DictationCoordinator.Decoder { context, pcm, cancelled ->
                val ordinal = invocationOrdinals.incrementAndGet()
                before.add(ordinal to port.snapshot())
                var primary: Throwable? = null
                try { source.recognize(context, pcm, cancelled) }
                catch (failure: Throwable) { primary = failure; throw failure }
                finally {
                    try { after.add(ordinal to port.snapshot()) }
                    catch (failure: Throwable) {
                        val original = primary
                        if (original == null) throw failure
                        if (original !== failure) try { original.addSuppressed(failure) }
                        catch (_: Throwable) { /* Observation must not replace the original body failure. */ }
                    }
                }
            }
        }
        }
        val session = checkNotNull(DictationCoordinator.reserve { _, _ -> ready.countDown() })
        try {
            DictationCoordinator.decode(context, session, pcm(session))
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            assertTrue(session.canPresent(session.token))
            assertFalse(InferenceRuntime.isBusy())
            instrumentation.runOnMainSync {
                val memoryPressure = MemoryResourceProbe.controlledPressureBegin(null)
                (context.applicationContext as SamanthaApplication).onLowMemory()
                MemoryResourceProbe.controlledPressureEnd(memoryPressure, null)
            }
            assertFalse(session.canPresent(session.token))
            assertFalse(InferenceRuntime.isBusy())
        } finally {
            DictationCoordinator.workerBarrierForTests()
            DictationCoordinator.decoder = old
            DictationCoordinator.cancel(session)
        }
    }
}
