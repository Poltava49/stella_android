package com.samantha.assistant

import android.app.Application
import android.app.Instrumentation
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

class TrimColdTestApplication : SamanthaApplication() {
    val assemblyCreates = AtomicInteger()
    internal override fun createWakeAssemblyPorts(): WakeAssemblyPorts {
        assemblyCreates.incrementAndGet(); error("Trim cannot lazily create wake")
    }
}

/** TV01 actual App→actual LLM effects; no copied classifier. Not six-cycle evidence. */
@RunWith(AndroidJUnit4::class)
class ApplicationTrimClassificationIndependentTest {
    private class HeldEngine : LocalLlmCoordinator.Engine {
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val generated = AtomicInteger(); val cancelled = AtomicInteger(); val closed = AtomicInteger()
        override fun create(): Long { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); return 81L }
        override fun load(handle: Long, path: String) = true
        override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
            generated.incrementAndGet(); callback("ответ".toByteArray()); return 0
        }
        override fun cancel(handle: Long) { cancelled.incrementAndGet() }
        override fun close(handle: Long) { closed.incrementAndGet() }
    }
    @Test fun twelveRawLevelsRouteActualCancelAndNeverCreateColdWakeComponent() {
        val cases = linkedMapOf(0 to false, 5 to false, 9 to false, 10 to true, 15 to true, 19 to true,
            20 to false, 39 to false, 40 to true, 60 to true, 80 to true, 100 to true)
        val i = InstrumentationRegistry.getInstrumentation(); val context = i.targetContext
        for ((level, stops) in cases) {
            assertFalse(AudioRuntime.isBusy()); assertFalse(InferenceRuntime.isBusy())
            val cold = Instrumentation.newApplication(TrimColdTestApplication::class.java, context) as TrimColdTestApplication
            val engine = HeldEngine()
            val dir = File(context.noBackupFilesDir, "trim-independent-${UUID.randomUUID()}")
            check(dir.mkdir())
            val bytes = byteArrayOf(1, 2, 3)
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            val store = LocalModelStore(dir, LocalModelStore.Spec(3L, hash))
            store.install(bytes.inputStream(), 3L) { false }
            val c = LocalLlmCoordinator(context.applicationContext as Application, store, { engine })
            val owner = c.subscribe { _, _ -> }; LocalLlmCoordinator.setForTests(c)
            try {
                assertTrue(c.answer(owner, "Вопрос")); assertTrue(engine.entered.await(5, TimeUnit.SECONDS))
                i.runOnMainSync { cold.onTrimMemory(level) }
                assertEquals("Raw level $level", 0, cold.assemblyCreates.get())
                assertTrue(c.snapshot().busy)
                assertEquals("Actual cancel for $level", if (stops) LocalLlmCoordinator.Status.STOPPING else LocalLlmCoordinator.Status.BUSY, c.snapshot().status)
                engine.release.countDown(); webEventually { !c.snapshot().busy }; i.waitForIdleSync()
                assertEquals("Actual generation for $level", if (stops) 0 else 1, engine.generated.get())
                assertEquals(1, engine.closed.get())
                if (stops) assertTrue(engine.cancelled.get() > 0) else assertEquals(0, engine.cancelled.get())
                assertEquals(0, cold.assemblyCreates.get())
            } finally {
                engine.release.countDown(); webEventually { !c.snapshot().busy }
                c.unsubscribe(owner); LocalLlmCoordinator.setForTests(null); c.shutdownForTests()
                check(dir.deleteRecursively())
            }
        }
    }
}
