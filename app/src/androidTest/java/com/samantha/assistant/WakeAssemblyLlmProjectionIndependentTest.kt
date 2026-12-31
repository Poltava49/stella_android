package com.samantha.assistant

import android.app.Application
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.LocalAnswerPolicy
import com.samantha.core.ProcessQuarantinePhase
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Normal API only. Sticky cases require a fresh instrumentation process per method.
 * Silence proves private text suppression, NOT receipt close/ack or physical String erasure.
 * Exact receipt retirement and refused shared-main post remain source-only observations.
 */
@RunWith(AndroidJUnit4::class)
class WakeAssemblyLlmProjectionIndependentTest {
    @Test(timeout = 30000)
    fun queuedPrivateOutputSettledBeforeRequestIsDiscardedAtRequestedAndCommitted() {
        Fixture().use { fixture ->
            val owner = fixture.subscribe()
            drainMain()
            MainHold().use { hold ->
                assertTrue(fixture.coordinator.answer(owner, "queued"))
                fixture.coordinator.workerBarrierForTests()
                assertFalse(fixture.coordinator.snapshot().busy)
                assertEquals(1, fixture.engine.closes.get())
                assertEquals(1, fixture.engine.callbacks.get())
                assertEquals(0, fixture.texts.size)
                assertNull(InferenceRuntime.ownership.snapshot.kind)
                RuntimeAdmission.authority.requestQuarantineUnknown()
                assertEquals(ProcessQuarantinePhase.REQUESTED, RuntimeAdmission.authority.snapshot.phase)
                fixture.assertDenied(owner)
                assertEquals(1, fixture.engine.closes.get())
                hold.releaseAndAwait()
            }
            RuntimePublicationLane.requested(RuntimeAdmission.authority)
            drainMain()
            assertEquals(ProcessQuarantinePhase.COMMITTED, RuntimeAdmission.authority.snapshot.phase)
            assertEquals(0, fixture.texts.size)
            fixture.assertDenied(owner)
            assertEquals(1, fixture.engine.closes.get())
            assertEquals(1, fixture.factories.get())
            assertEquals(0, fixture.sourceCalls.get())
        }
    }

    @Test(timeout = 30000)
    fun completedQueuedOutputMatchedCancelClearsPrivateTextButForeignCancelDoesNot() {
        Fixture().use { fixture ->
            val owner = fixture.subscribe()
            val foreign = fixture.subscribe()
            drainMain()
            MainHold().use { hold ->
                fixture.answerAndSettle(owner)
                fixture.coordinator.cancel(foreign)
                hold.releaseAndAwait()
            }
            drainMain()
            assertEquals(listOf(TEXT), fixture.texts.toList())
            fixture.texts.clear()
            MainHold().use { hold ->
                fixture.answerAndSettle(owner)
                fixture.coordinator.cancel(owner)
                hold.releaseAndAwait()
            }
            drainMain()
            assertTrue(fixture.texts.isEmpty())
            MainHold().use { hold ->
                fixture.answerAndSettle(owner)
                fixture.coordinator.cancel()
                hold.releaseAndAwait()
            }
            drainMain()
            assertTrue(fixture.texts.isEmpty())
            assertEquals(3, fixture.engine.closes.get())
            assertEquals(ProcessQuarantinePhase.CLEAR, RuntimeAdmission.authority.snapshot.phase)
        }
    }

    @Test(timeout = 30000)
    fun completedQueuedOutputUnsubscribeDiscardsWithoutTouchingOtherOwner() {
        Fixture().use { fixture ->
            val owner = fixture.subscribe()
            val foreign = fixture.subscribe()
            drainMain()
            MainHold().use { hold ->
                fixture.answerAndSettle(owner)
                fixture.unsubscribe(owner)
                fixture.subscribe() // A recreated subscriber must not inherit the removed owner's text.
                hold.releaseAndAwait()
            }
            drainMain()
            assertTrue(fixture.texts.isEmpty())
            assertEquals(1, fixture.engine.closes.get())
            assertTrue(fixture.coordinator.answer(foreign, "still valid"))
            fixture.coordinator.workerBarrierForTests()
            drainMain()
            assertEquals(listOf(TEXT), fixture.texts.toList())
            assertEquals(2, fixture.engine.closes.get())
            assertFalse(fixture.coordinator.snapshot().busy)
        }
    }

    @Test(timeout = 30000)
    fun rejectedSameOwnerRequestPreservesQueuedAnswerAndAcceptedDeleteRetiresIt() {
        Fixture().use { fixture ->
            val owner = fixture.subscribe()
            drainMain()
            MainHold().use { hold ->
                fixture.answerAndSettle(owner)
                assertFalse(fixture.coordinator.answer(owner, "reject"))
                assertEquals(1, fixture.factories.get())
                hold.releaseAndAwait()
            }
            drainMain()
            assertEquals(listOf(TEXT), fixture.texts.toList())
            fixture.texts.clear()
            MainHold().use { hold ->
                fixture.answerAndSettle(owner)
                assertTrue(fixture.coordinator.delete(owner))
                fixture.coordinator.workerBarrierForTests()
                assertFalse(fixture.coordinator.snapshot().installed)
                assertFalse(fixture.coordinator.snapshot().busy)
                hold.releaseAndAwait()
            }
            drainMain()
            assertTrue(fixture.texts.isEmpty())
            assertEquals(2, fixture.engine.closes.get())
            assertEquals(2, fixture.factories.get())
        }
    }

    @Test(timeout = 30000)
    fun admittedImportCloseHeldAcrossRequestedAndCommittedKeepsOwnLeaseUntilCloseReturns() {
        Fixture().use { fixture ->
            val owner = fixture.subscribe()
            val closeEntered = CountDownLatch(1)
            val closeRelease = CountDownLatch(1)
            val closeReturned = CountDownLatch(1)
            val closes = AtomicInteger()
            fixture.source = {
                object : ByteArrayInputStream(MODEL) {
                    override fun close() {
                        closes.incrementAndGet()
                        closeEntered.countDown()
                        await(closeRelease)
                        closeReturned.countDown()
                    }
                } to MODEL.size.toLong()
            }
            try {
                assertTrue(fixture.coordinator.install(owner, URI))
                await(closeEntered)
                fixture.coordinator.workerBarrierForTests()
                assertTrue(fixture.coordinator.snapshot().busy)
                assertTrue(InferenceRuntime.ownership.snapshot.busy)
                assertTrue(fixture.coordinator.snapshot().installed)
                RuntimeAdmission.authority.requestQuarantineUnknown()
                assertEquals(ProcessQuarantinePhase.REQUESTED, RuntimeAdmission.authority.snapshot.phase)
                fixture.coordinator.cancel(owner)
                fixture.assertDenied(owner)
                assertEquals(1, closes.get())
                assertEquals(1L, closeReturned.count)
                assertTrue(fixture.coordinator.snapshot().busy)
                RuntimePublicationLane.requested(RuntimeAdmission.authority)
                drainMain()
                assertEquals(ProcessQuarantinePhase.COMMITTED, RuntimeAdmission.authority.snapshot.phase)
                fixture.coordinator.cancel(owner)
                fixture.assertDenied(owner)
                assertTrue(fixture.coordinator.snapshot().busy)
                assertNotNull(InferenceRuntime.ownership.snapshot.kind)
                closeRelease.countDown()
                await(closeReturned)
                awaitIdle(fixture.coordinator)
                assertEquals(1, closes.get())
                assertEquals(1, fixture.sourceCalls.get())
                assertEquals(0, fixture.factories.get())
                assertNull(InferenceRuntime.ownership.snapshot.kind)
                assertTrue(InferenceRuntime.ownership.snapshot.quarantined)
                assertTrue(fixture.coordinator.snapshot().installed)
            } finally { closeRelease.countDown() }
        }
    }

    @Test(timeout = 30000)
    fun throwingAdvisoryCancelStillClosesOwnHandleAfterRequestedAndCommitted() {
        val generateRelease = CountDownLatch(1)
        val engine = FakeEngine().apply {
            generateAction = { await(generateRelease) }
            cancelAction = { count ->
                if (count == 1) throw IllegalStateException("synthetic advisory cancellation")
                throw UnsatisfiedLinkError("synthetic missing cancellation symbol")
            }
        }
        Fixture(engine).use { fixture ->
            val owner = fixture.subscribe()
            try {
                assertTrue(fixture.coordinator.answer(owner, "held"))
                await(engine.generateEntered)
                RuntimeAdmission.authority.requestQuarantineUnknown()
                assertEquals(ProcessQuarantinePhase.REQUESTED, RuntimeAdmission.authority.snapshot.phase)
                fixture.coordinator.cancel(owner)
                assertEquals(1, engine.cancels.get())
                assertEquals(0, engine.closes.get())
                assertTrue(fixture.coordinator.snapshot().busy)
                RuntimePublicationLane.requested(RuntimeAdmission.authority)
                drainMain()
                assertEquals(ProcessQuarantinePhase.COMMITTED, RuntimeAdmission.authority.snapshot.phase)
                fixture.coordinator.cancel(owner)
                assertEquals(2, engine.cancels.get())
                assertEquals(0, engine.closes.get())
                fixture.assertDenied(owner)
                assertTrue(fixture.coordinator.snapshot().busy)
                generateRelease.countDown()
                fixture.coordinator.workerBarrierForTests()
                drainMain()
                assertEquals(1, engine.closes.get())
                assertFalse(fixture.coordinator.snapshot().busy)
                assertNull(InferenceRuntime.ownership.snapshot.kind)
                assertTrue(InferenceRuntime.ownership.snapshot.quarantined)
                assertTrue(fixture.texts.isEmpty())
                assertEquals(1, fixture.factories.get())
            } finally { generateRelease.countDown() }
        }
    }

    private class Fixture(val engine: FakeEngine = FakeEngine()) : AutoCloseable {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        private val app = instrumentation.targetContext.applicationContext as Application
        private val directory = Files.createTempDirectory(app.cacheDir.toPath(), "assembly104-llm-").toFile()
        private val hash = MessageDigest.getInstance("SHA-256").digest(MODEL).joinToString("") { "%02x".format(it) }
        private val store = LocalModelStore(directory, LocalModelStore.Spec(MODEL.size.toLong(), hash))
        val factories = AtomicInteger()
        val sourceCalls = AtomicInteger()
        val texts = Collections.synchronizedList(mutableListOf<String>())
        private val owners = mutableListOf<Long>()
        var source: () -> Pair<InputStream, Long?> = { error("Unexpected model source") }
        val coordinator: LocalLlmCoordinator
        init {
            assertEquals(ProcessQuarantinePhase.CLEAR, RuntimeAdmission.authority.snapshot.phase)
            assertFalse(InferenceRuntime.isBusy())
            assertFalse(AudioRuntime.isBusy())
            store.install(MODEL.inputStream(), MODEL.size.toLong()) { false }
            coordinator = LocalLlmCoordinator(app, store,
                engineFactory = { factories.incrementAndGet(); engine },
                source = { sourceCalls.incrementAndGet(); source() },
                promptBuilder = { question ->
                    require(question != "reject") { "Synthetic invalid prompt" }
                    LocalAnswerPolicy.prompt(question)
                })
        }
        fun subscribe(): Long = coordinator.subscribe { _, text -> if (text != null) texts.add(text) }
            .also { owners.add(it) }
        fun unsubscribe(owner: Long) { coordinator.unsubscribe(owner); owners.remove(owner) }
        fun answerAndSettle(owner: Long) {
            assertTrue(coordinator.answer(owner, "synthetic"))
            coordinator.workerBarrierForTests()
            assertFalse(coordinator.snapshot().busy)
        }
        fun assertDenied(owner: Long) {
            val beforeFactories = factories.get()
            val beforeSources = sourceCalls.get()
            assertFalse(coordinator.answer(owner, "denied"))
            assertFalse(coordinator.install(owner, URI))
            assertFalse(coordinator.delete(owner))
            assertEquals(beforeFactories, factories.get())
            assertEquals(beforeSources, sourceCalls.get())
        }
        override fun close() {
            var failure: Throwable? = null
            fun attempt(action: () -> Unit) {
                try { action() } catch (error: Throwable) {
                    val original = failure
                    if (original == null) failure = error else if (original !== error) original.addSuppressed(error)
                }
            }
            owners.toList().forEach { owner -> attempt { coordinator.unsubscribe(owner) } }
            var stopped = false
            attempt { coordinator.shutdownForTests(); stopped = true }
            attempt { drainMain() }
            attempt { check(stopped) { "Retain directory: shutdown unconfirmed" }; check(directory.deleteRecursively()) }
            failure?.let { throw it }
        }
    }

    private class FakeEngine : LocalLlmCoordinator.Engine {
        val closes = AtomicInteger()
        val callbacks = AtomicInteger()
        val cancels = AtomicInteger()
        val generateEntered = CountDownLatch(1)
        var generateAction: () -> Unit = {}
        var cancelAction: (Int) -> Unit = {}
        override fun create() = 104L
        override fun load(handle: Long, path: String): Boolean { assertEquals(104L, handle); return true }
        override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
            assertEquals(104L, handle)
            generateEntered.countDown()
            generateAction()
            callbacks.incrementAndGet()
            callback(TEXT.toByteArray())
            return 0
        }
        override fun cancel(handle: Long) { assertEquals(104L, handle); cancelAction(cancels.incrementAndGet()) }
        override fun close(handle: Long) { assertEquals(104L, handle); closes.incrementAndGet() }
    }

    private class MainHold : AutoCloseable {
        private val entered = CountDownLatch(1)
        private val release = CountDownLatch(1)
        private val done = CountDownLatch(1)
        private val failure = AtomicReference<Throwable?>()
        init {
            check(Handler(Looper.getMainLooper()).post {
                entered.countDown()
                try { await(release) } catch (error: Throwable) { failure.set(error) }
                finally { done.countDown() }
            })
            await(entered)
        }
        fun releaseAndAwait() { release.countDown(); await(done); failure.get()?.let { throw it } }
        override fun close() = releaseAndAwait()
    }

    companion object {
        private val MODEL = byteArrayOf(21, 22, 23)
        private const val TEXT = "Синтетический ответ."
        private val URI = Uri.parse("content://synthetic/assembly104-model")
        private fun await(latch: CountDownLatch) = check(latch.await(5, TimeUnit.SECONDS)) { "Finite synthetic barrier timed out" }
        private fun drainMain() { InstrumentationRegistry.getInstrumentation().runOnMainSync { } }
        private fun awaitIdle(coordinator: LocalLlmCoordinator) {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (coordinator.snapshot().busy && System.nanoTime() < deadline) Thread.sleep(5)
            assertFalse("Own cleanup must settle", coordinator.snapshot().busy)
        }
    }
}
