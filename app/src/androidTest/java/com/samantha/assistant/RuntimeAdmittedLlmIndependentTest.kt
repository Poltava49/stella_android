package com.samantha.assistant

import android.app.Application
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.ProcessQuarantinePhase
import com.samantha.core.SpeechMessage
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Sticky global request: select this ONE test alone in a fresh instrumentation process.
 * Default Orchestrator isolation is required for a suite. No native engine or real model is used.
 */
@RunWith(AndroidJUnit4::class)
class RuntimeAdmittedLlmIndependentTest {
    private fun await(value: CountDownLatch) = check(value.await(5, TimeUnit.SECONDS))

    @Test fun admittedGenerateLateReturnClosesOwnHandleAndCannotPublishAfterGlobalRequest() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val mainEntered = CountDownLatch(1)
        val mainRelease = CountDownLatch(1)
        val mainDone = CountDownLatch(1)
        val mainFailure = AtomicReference<Throwable?>()
        val factories = AtomicInteger()
        val loads = AtomicInteger()
        val generations = AtomicInteger()
        val closes = AtomicInteger()
        val texts = AtomicInteger()
        val sources = AtomicInteger()
        var mainPosted = false
        var coordinator: LocalLlmCoordinator? = null
        var owner: Long? = null
        var directory: java.io.File? = null
        var primary: Throwable? = null
        try {
            assertEquals(ProcessQuarantinePhase.CLEAR, RuntimeAdmission.authority.snapshot.phase)
            assertFalse(InferenceRuntime.isBusy())
            assertFalse(AudioRuntime.isBusy())
            val gate = InferenceRuntime.ownership
            val app = instrumentation.targetContext.applicationContext as Application
            val dir = Files.createTempDirectory(app.cacheDir.toPath(), "runtime86-admitted-").toFile()
            directory = dir
            val model = byteArrayOf(21, 22, 23)
            val hash = MessageDigest.getInstance("SHA-256").digest(model).joinToString("") { "%02x".format(it) }
            val store = LocalModelStore(dir, LocalModelStore.Spec(3, hash))
            store.install(model.inputStream(), 3L) { false }
            val engine = object : LocalLlmCoordinator.Engine {
                override fun create() = 86L
                override fun load(handle: Long, path: String): Boolean {
                    assertEquals(86L, handle); loads.incrementAndGet(); return true
                }
                override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
                    assertEquals(86L, handle)
                    generations.incrementAndGet(); entered.countDown()
                    await(release)
                    callback("Late synthetic output".toByteArray())
                    return 0
                }
                override fun cancel(handle: Long) { assertEquals(86L, handle) }
                override fun close(handle: Long) { assertEquals(86L, handle); closes.incrementAndGet() }
            }
            val c = LocalLlmCoordinator(app, store,
                engineFactory = { factories.incrementAndGet(); engine },
                source = { sources.incrementAndGet(); error("Denied import cannot open source") })
            coordinator = c
            val subscriber = c.subscribe { _, text -> if (text != null) texts.incrementAndGet() }
            owner = subscriber
            instrumentation.runOnMainSync { }
            check(Handler(Looper.getMainLooper()).post {
                mainEntered.countDown()
                try { await(mainRelease) } catch (failure: Throwable) { mainFailure.set(failure) }
                finally { mainDone.countDown() }
            })
            mainPosted = true
            await(mainEntered)
            assertTrue(c.answer(subscriber, "Синтетический вопрос"))
            await(entered) // Actual use(current) already admitted generate, not merely its queued job.
            assertTrue(c.snapshot().busy)
            assertTrue(gate.snapshot.busy)
            RuntimeAdmission.authority.requestQuarantineUnknown()
            assertEquals(ProcessQuarantinePhase.REQUESTED, RuntimeAdmission.authority.snapshot.phase)
            assertTrue(gate.snapshot.busy)
            assertEquals(0, closes.get())
            assertFalse(c.answer(subscriber, "Новый вопрос"))
            assertFalse(c.install(subscriber, Uri.parse("content://synthetic/runtime86-denied")))
            assertFalse(c.delete(subscriber))
            assertNull(SpeechCoordinator({ error("Denied speech factory") }).start(SpeechMessage.Saved, 73) { true })
            assertNull(FullSpeechCoordinator({ error("Denied full speech factory") }).start("Синтетический текст.", 73) { true })
            assertNull(DictationCoordinator.reserve { _, _ -> error("Denied decoder callback") })
            release.countDown()
            c.workerBarrierForTests()
            assertFalse(c.snapshot().busy)
            assertNull(gate.snapshot.kind)
            assertTrue(gate.snapshot.quarantined)
            assertTrue(gate.snapshot.busy)
            assertEquals(1, factories.get())
            assertEquals(1, loads.get())
            assertEquals(1, generations.get())
            assertEquals(1, closes.get())
            assertEquals(0, sources.get())
            assertEquals(0, texts.get())
            assertEquals(1L, mainDone.count)
            assertEquals(ProcessQuarantinePhase.REQUESTED, RuntimeAdmission.authority.snapshot.phase)
            mainRelease.countDown(); await(mainDone)
            mainFailure.get()?.let { throw it }
            RuntimePublicationLane.requested(RuntimeAdmission.authority)
            instrumentation.runOnMainSync { }
            assertEquals(ProcessQuarantinePhase.COMMITTED, RuntimeAdmission.authority.snapshot.phase)
            assertFalse(c.snapshot().busy)
            assertNull(gate.snapshot.kind)
            assertTrue(gate.snapshot.quarantined)
            assertTrue(gate.snapshot.busy)
            assertEquals(0, texts.get())
            assertFalse(c.answer(subscriber, "После commit"))
            assertEquals(1, closes.get())
        } catch (failure: Throwable) {
            primary = failure; throw failure
        } finally {
            var cleanupFailure: Throwable? = null
            fun attempt(action: () -> Unit) {
                try { action() } catch (failure: Throwable) {
                    val original = primary ?: cleanupFailure
                    if (original == null) cleanupFailure = failure
                    else if (original !== failure) original.addSuppressed(failure)
                }
            }
            release.countDown(); mainRelease.countDown()
            attempt { if (mainPosted) { await(mainDone); mainFailure.get()?.let { throw it } } }
            attempt { owner?.let { coordinator?.unsubscribe(it) } }
            var shutdownConfirmed = coordinator == null
            attempt { coordinator?.shutdownForTests(); shutdownConfirmed = true }
            attempt {
                check(shutdownConfirmed) { "Retain directory: physical shutdown unconfirmed" }
                directory?.let { check(it.deleteRecursively()) }
            }
            if (primary == null) cleanupFailure?.let { throw it }
            // Never reset the process latch, counter, authority, or cached inference facade.
        }
    }
}
