package com.samantha.assistant

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.InputStream
import android.net.Uri
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalLlmCoordinatorTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private fun coordinator(engine: LocalLlmCoordinator.Engine, deadline: Long = 120000, source: ((Uri) -> Pair<InputStream, Long?>)? = null): LocalLlmCoordinator {
        val bytes = byteArrayOf(1, 2, 3)
        val dir = File(context.noBackupFilesDir, "llm-coordinator-test").apply { deleteRecursively(); mkdirs() }
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val store = LocalModelStore(dir, LocalModelStore.Spec(3, sha))
        store.install(bytes.inputStream(), null) { false }
        return if (source == null) LocalLlmCoordinator(context.applicationContext as android.app.Application, store, { engine }, deadline)
        else LocalLlmCoordinator(context.applicationContext as android.app.Application, store, { engine }, deadline, source)
    }
    private class BlockedEngine(private val blockCreate: Boolean = false) : LocalLlmCoordinator.Engine {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val generated = AtomicInteger()
        val cancelled = AtomicInteger()
        val closeCount = AtomicInteger()
        override fun create(): Long { if (blockCreate) { entered.countDown(); check(release.await(10, TimeUnit.SECONDS)) }; return 9 }
        override fun load(handle: Long, path: String): Boolean { if (!blockCreate) { entered.countDown(); check(release.await(10, TimeUnit.SECONDS)) }; return true }
        override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int { generated.incrementAndGet(); callback("ответ".toByteArray()); return 0 }
        override fun cancel(handle: Long) { cancelled.incrementAndGet() }
        override fun close(handle: Long) { closeCount.incrementAndGet(); closed.countDown() }
    }
    @Test fun blockedLoadKeepsGlobalBusyUntilCleanupAndCannotGenerateAfterCancel() {
        val engine = BlockedEngine()
        val coordinator = coordinator(engine)
        val first = coordinator.subscribe { _, _ -> }
        val second = coordinator.subscribe { _, _ -> }
        try {
            assertTrue(coordinator.answer(first, "Привет"))
            assertTrue(engine.entered.await(5, TimeUnit.SECONDS))
            coordinator.cancel(first)
            assertTrue(coordinator.snapshot().busy)
            assertFalse(coordinator.answer(second, "Другой"))
            assertFalse(coordinator.delete(second))
            engine.release.countDown()
            assertTrue(engine.closed.await(5, TimeUnit.SECONDS))
            awaitIdle(coordinator)
            assertEquals(1, engine.closeCount.get())
            assertEquals(0, engine.generated.get())
            assertTrue(engine.cancelled.get() > 0)
        } finally { engine.release.countDown(); coordinator.unsubscribe(first); coordinator.unsubscribe(second); coordinator.shutdownForTests() }
    }
    @Test fun cancellationBeforeHandlePublicationReachesNativeAndDeadlineKeepsBusy() {
        val engine = BlockedEngine(true)
        val coordinator = coordinator(engine, 50)
        val owner = coordinator.subscribe { _, _ -> }
        try {
            assertTrue(coordinator.answer(owner, "Привет"))
            assertTrue(engine.entered.await(5, TimeUnit.SECONDS))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (coordinator.snapshot().status != LocalLlmCoordinator.Status.STOPPING && System.nanoTime() < deadline) Thread.sleep(10)
            assertEquals(LocalLlmCoordinator.Status.STOPPING, coordinator.snapshot().status)
            assertTrue(coordinator.snapshot().busy)
            engine.release.countDown()
            assertTrue(engine.closed.await(5, TimeUnit.SECONDS))
            awaitIdle(coordinator)
            assertEquals(1, engine.closeCount.get())
            assertEquals(0, engine.generated.get())
            assertTrue(engine.cancelled.get() > 0)
        } finally { engine.release.countDown(); coordinator.unsubscribe(owner); coordinator.shutdownForTests() }
    }
    @Test fun blockedImportRetainsBusyAfterStreamCloseUntilReadActuallyReturns() {
        val entered = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val release = CountDownLatch(1)
        val input = object : InputStream() {
            override fun read(): Int = -1
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                entered.countDown()
                check(release.await(10, TimeUnit.SECONDS))
                return -1
            }
            override fun close() { closed.countDown() }
        }
        val engine = BlockedEngine()
        val coordinator = coordinator(engine, source = { input to null })
        val first = coordinator.subscribe { _, _ -> }
        val second = coordinator.subscribe { _, _ -> }
        try {
            assertTrue(coordinator.install(first, Uri.parse("content://synthetic/model")))
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            coordinator.cancel()
            assertTrue(closed.await(5, TimeUnit.SECONDS))
            assertTrue(coordinator.snapshot().busy)
            assertFalse(coordinator.delete(second))
            release.countDown()
            awaitIdle(coordinator)
            assertTrue(coordinator.snapshot().installed)
        } finally { release.countDown(); coordinator.unsubscribe(first); coordinator.unsubscribe(second); coordinator.shutdownForTests() }
    }
    @Test fun applicationPressureCancelsSharedWorkerAndNewSubscriberNeverGetsOldText() {
        val engine = BlockedEngine()
        val coordinator = coordinator(engine)
        LocalLlmCoordinator.setForTests(coordinator)
        val old = coordinator.subscribe { _, _ -> }
        val newText = mutableListOf<String>()
        try {
            assertTrue(coordinator.answer(old, "Привет"))
            assertTrue(engine.entered.await(5, TimeUnit.SECONDS))
            val app = context.applicationContext as SamanthaApplication
            instrumentation.runOnMainSync {
                val memoryPressure = MemoryResourceProbe.controlledPressureBegin(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
                app.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
                MemoryResourceProbe.controlledPressureEnd(memoryPressure, android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
            }
            coordinator.unsubscribe(old)
            val fresh = coordinator.subscribe { _, text -> if (text != null) newText.add(text) }
            assertTrue(coordinator.snapshot().busy)
            engine.release.countDown()
            assertTrue(engine.closed.await(5, TimeUnit.SECONDS))
            awaitIdle(coordinator)
            instrumentation.waitForIdleSync()
            assertTrue(newText.isEmpty())
            assertEquals(1, engine.closeCount.get())
            assertEquals(0, engine.generated.get())
            coordinator.unsubscribe(fresh)
        } finally { engine.release.countDown(); coordinator.unsubscribe(old); LocalLlmCoordinator.setForTests(null); coordinator.shutdownForTests() }
    }
    @Test fun commitBeforeCancelRemainsInstalledWhileStreamCleanupIsBusy() {
        val closing = CountDownLatch(1)
        val release = CountDownLatch(1)
        val input = object : java.io.ByteArrayInputStream(byteArrayOf(1, 2, 3)) {
            override fun close() { closing.countDown(); check(release.await(10, TimeUnit.SECONDS)) }
        }
        val coordinator = coordinator(BlockedEngine(), source = { input to 3L })
        val owner = coordinator.subscribe { _, _ -> }
        try {
            assertTrue(coordinator.install(owner, Uri.parse("content://synthetic/model")))
            assertTrue(closing.await(5, TimeUnit.SECONDS))
            assertTrue(coordinator.snapshot().busy)
            coordinator.cancel()
            assertEquals(LocalLlmCoordinator.Status.BUSY, coordinator.snapshot().status)
            release.countDown()
            awaitIdle(coordinator)
            assertEquals(LocalLlmCoordinator.Status.INSTALLED, coordinator.snapshot().status)
            assertTrue(coordinator.snapshot().installed)
        } finally { release.countDown(); coordinator.unsubscribe(owner); coordinator.shutdownForTests() }
    }
    @Test fun cancelledSourceReturningLateIsClosedWithoutReadingAndKeepsPrevious() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val reads = AtomicInteger()
        val input = object : InputStream() {
            override fun read(): Int { reads.incrementAndGet(); return -1 }
            override fun close() { closed.countDown() }
        }
        val coordinator = coordinator(BlockedEngine(), source = {
            entered.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            input to null
        })
        val owner = coordinator.subscribe { _, _ -> }
        try {
            assertTrue(coordinator.install(owner, Uri.parse("content://synthetic/model")))
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            coordinator.cancel()
            assertTrue(coordinator.snapshot().busy)
            release.countDown()
            assertTrue(closed.await(5, TimeUnit.SECONDS))
            awaitIdle(coordinator)
            assertEquals(0, reads.get())
            assertEquals(LocalLlmCoordinator.Status.CANCELLED, coordinator.snapshot().status)
            assertTrue(coordinator.snapshot().installed)
        } finally { release.countDown(); coordinator.unsubscribe(owner); coordinator.shutdownForTests() }
    }
    @Test fun providerCloseFailuresAfterCommitReportInstalledAndModelVerifies() {
        listOf(java.io.IOException("synthetic close"), IllegalStateException("synthetic close")).forEach { failure ->
            val closes = AtomicInteger()
            val bytes = byteArrayOf(1, 2, 3)
            val input = object : java.io.ByteArrayInputStream(bytes) {
                override fun close() { closes.incrementAndGet(); throw failure }
            }
            val coordinator = coordinator(BlockedEngine(), source = { input to bytes.size.toLong() })
            val owner = coordinator.subscribe { _, _ -> }
            try {
                val file = File(context.noBackupFilesDir, "llm-coordinator-test/qwen3.gguf")
                assertTrue(file.setLastModified(1000L))
                assertTrue(coordinator.install(owner, Uri.parse("content://synthetic/model")))
                awaitIdle(coordinator)
                assertEquals(LocalLlmCoordinator.Status.INSTALLED, coordinator.snapshot().status)
                assertEquals(1, closes.get())
                assertTrue(file.lastModified() > 1000L)
                assertArrayEquals(bytes, file.readBytes())
                val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
                LocalModelStore(file.parentFile!!, LocalModelStore.Spec(bytes.size.toLong(), hash)).verify { false }
            } finally { coordinator.unsubscribe(owner); coordinator.shutdownForTests() }
        }
    }
    private fun awaitIdle(coordinator: LocalLlmCoordinator) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (coordinator.snapshot().busy && System.nanoTime() < deadline) Thread.sleep(10)
        assertFalse(coordinator.snapshot().busy)
    }
}
