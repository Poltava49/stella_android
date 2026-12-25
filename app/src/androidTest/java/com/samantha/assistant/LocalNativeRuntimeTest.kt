package com.samantha.assistant

import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.LocalAnswerPolicy
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual JNI, fixed licensed fixtures. Qwen is pushed by CI, never packaged in an APK. */
@RunWith(AndroidJUnit4::class)
class LocalNativeRuntimeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test(timeout = 120_000)
    fun tinyModelDecodesAndReopensWithActualNativeResources() {
        val file = tiny()
        val native = NativeLlm()
        repeat(2) {
            val handle = native.create()
            assertTrue(handle != 0L)
            try {
                assertTrue(native.load(handle, file.absolutePath))
                var answer = ""
                var calls = 0
                val result = native.generate(handle, "Once upon a time".toByteArray(), 32,
                    object : NativeLlm.Callback {
                        override fun onBytes(bytes: ByteArray) {
                            answer = LocalAnswerPolicy.utf8Prefix(bytes)
                            calls++
                        }
                    })
                assertTrue("Actual decode must finish or reach its bounded token budget", result == 0 || result == 1)
                assertTrue("Actual JNI must emit text", calls > 0 && answer.isNotBlank())
                assertFalse(answer.contains('\uFFFD'))
            } finally { native.close(handle) }
        }
    }

    @Test(timeout = 120_000)
    fun invalidModelCancelledLoadAndInvalidBudgetFailWithoutLeakingHandles() {
        val native = NativeLlm()
        val invalid = File(context.cacheDir, "invalid.gguf").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val first = native.create()
        try { assertFalse(native.load(first, invalid.absolutePath)) } finally { native.close(first) }
        val cancelled = native.create()
        try {
            native.cancel(cancelled)
            assertFalse(native.load(cancelled, tiny().absolutePath))
        } finally { native.close(cancelled) }
        // A cancellation from the previous job cannot poison a new native job.
        val next = native.create()
        try {
            assertTrue(native.load(next, tiny().absolutePath))
            // JNI deliberately converts Java callback exceptions into error code 4.
            // Count outside that exception boundary so an unwanted callback cannot pass as rejection.
            var unexpectedCallbacks = 0
            val callback = object : NativeLlm.Callback { override fun onBytes(bytes: ByteArray) { unexpectedCallbacks++ } }
            assertEquals(4, native.generate(next, byteArrayOf(65), 0, callback))
            assertEquals("Rejected requests must emit no output", 0, unexpectedCallbacks)
            assertEquals(4, native.generate(next, byteArrayOf(65), 257, callback))
            assertEquals("Rejected requests must emit no output", 0, unexpectedCallbacks)
            assertEquals(4, native.generate(next, byteArrayOf(0xFF.toByte()), 32, callback))
            assertEquals("Rejected requests must emit no output", 0, unexpectedCallbacks)
            assertEquals(3, native.generate(next, "Once ".repeat(3000).toByteArray(), 32, callback))
            assertEquals("Rejected requests must emit no output", 0, unexpectedCallbacks)
            native.cancel(next)
            assertEquals(2, native.generate(next, byteArrayOf(65), 32, callback))
            assertEquals("Rejected requests must emit no output", 0, unexpectedCallbacks)
        } finally { native.close(next) }
        native.cancel(next)
        native.close(next)
    }

    @Test(timeout = 120_000)
    fun cancellationDuringRealDecodeStopsThenAllowsReload() {
        val native = NativeLlm()
        val handle = native.create()
        var calls = 0
        try {
            assertTrue(native.load(handle, tiny().absolutePath))
            val result = native.generate(handle, "Once upon a time".toByteArray(), 256,
                object : NativeLlm.Callback {
                    override fun onBytes(bytes: ByteArray) { calls++; native.cancel(handle) }
                })
            assertTrue(calls > 0)
            assertEquals(2, result)
        } finally { native.close(handle) }
        val fresh = native.create()
        try { assertTrue(native.load(fresh, tiny().absolutePath)) } finally { native.close(fresh) }
    }

    @Test(timeout = 300_000)
    fun productionQwenPassesItsAllowlistAndGeneratesActualNonThinkingAnswer() {
        val store = LocalModelStore(File(context.noBackupFilesDir, "qwen-real-ci"))
        val pipe = instrumentation.uiAutomation.executeShellCommand("cat /data/local/tmp/samantha-qwen-ci.gguf")
        ParcelFileDescriptor.AutoCloseInputStream(pipe).use { input ->
            store.install(input, LocalModelStore.PRODUCTION.size) { false }
        }
        store.verify { false }
        val native = NativeLlm()
        val handle = native.create()
        try {
            assertTrue("The exact supported Qwen3 GGUF must load through Android JNI", native.load(handle, store.modelFile.absolutePath))
            var answer = ""
            var calls = 0
            val result = native.generate(handle, LocalAnswerPolicy.prompt("Сколько будет 2 + 2? Ответь кратко."), 32,
                object : NativeLlm.Callback {
                    override fun onBytes(bytes: ByteArray) {
                        answer = LocalAnswerPolicy.utf8Prefix(bytes)
                        calls++
                    }
                })
            assertTrue("Qwen must complete a bounded decode", result == 0 || result == 1)
            assertTrue("Qwen smoke requires a real nonempty decoded answer", calls > 0 && answer.isNotBlank())
            assertFalse(answer.contains('\uFFFD'))
            assertFalse("Closed thinking prefix must produce visible answer text", answer.contains("<think>"))
        } finally { native.close(handle); store.delete() }
    }

    private fun tiny(): File = File(context.cacheDir, "tiny-ci.gguf").apply {
        instrumentation.context.assets.open("stories260K.gguf").use { input -> outputStream().use { input.copyTo(it) } }
    }
}
