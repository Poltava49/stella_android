package com.samantha.assistant

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.CapturedPcm
import com.samantha.core.CommandIntent
import com.samantha.core.CommandParser
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Public licensed speech fixture only. No microphone or external ASR service is used. */
@RunWith(AndroidJUnit4::class)
class VoskOfflineDecoderTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun bundledModelRecognizesRussianAndReopensWithoutStoringPcm() {
        val firstPcm = fixture()
        val first = VoskOfflineDecoder(context).recognize(firstPcm) { false }
        assertTrue("Actual decoder must return bounded Russian speech", first.isNotBlank() && first.length <= 4096 &&
            first.any { it in 'а'..'я' || it in 'А'..'Я' || it == 'ё' || it == 'Ё' })
        assertTrue("The transferred capture must be wiped", firstPcm.bytes.all { it == 0.toByte() })
        // This fixture is prose, not an authorized command, regardless of recognition spelling.
        assertEquals(CommandIntent.Unknown, CommandParser.parse(first))
        // Diagnostics contain only this fixed publisher-licensed fixture, never user dictation.
        println("Public ASR fixture result: $first")
        println("Public ASR fixture matches independent Python0.3.42 baseline: ${first == BASELINE}")
        val secondPcm = fixture()
        val second = VoskOfflineDecoder(context).recognize(secondPcm) { false }
        assertEquals("Independent native model instances should agree on fixed PCM", first, second)
        assertEquals(CommandParser.parse(first), CommandParser.parse(second))
        assertTrue(secondPcm.bytes.all { it == 0.toByte() })
        assertFalse("No capture file may be created in app filesDir", context.filesDir.walkTopDown().any {
            it.isFile && (it.extension in setOf("wav", "pcm", "raw"))
        })
        assertFalse("Only public model files belong in noBackupFilesDir", context.noBackupFilesDir.walkTopDown().any {
            it.isFile && (it.extension in setOf("wav", "pcm", "raw"))
        })
        assertTrue(File(context.noBackupFilesDir, "asr-model-ru-${ModelAssets.MODEL_SHA}/.ready").isFile)
    }

    @Test
    fun cancellationBeforeModelWorkWipesOwnedCapture() {
        val pcm = fixture()
        assertThrows(CancellationException::class.java) {
            VoskOfflineDecoder(context).recognize(pcm) { true }
        }
        assertTrue(pcm.bytes.all { it == 0.toByte() })
        assertFalse(File(context.noBackupFilesDir, "asr-model-ru-${ModelAssets.MODEL_SHA}").exists())
    }

    @Test
    fun cancellationDuringModelCopyDoesNotPublishPartialAssets() {
        var checks = 0
        assertThrows(CancellationException::class.java) {
            ModelAssets(context).prepare { ++checks > 16 }
        }
        assertFalse(File(context.noBackupFilesDir, "asr-model-ru-${ModelAssets.MODEL_SHA}").exists())
        assertFalse(File(context.noBackupFilesDir, ".asr-model-ru-${ModelAssets.MODEL_SHA}.tmp").exists())
        assertTrue(ModelAssets(context).prepare { false }.isDirectory)
    }

    @Test
    fun invalidPcmBoundsFailAndWipeTheWholeOwnedArray() {
        val pcm = CapturedPcm(byteArrayOf(1, 2, 3, 4), 3)
        assertThrows(IllegalArgumentException::class.java) {
            VoskOfflineDecoder(context).recognize(pcm) { false }
        }
        assertTrue(pcm.bytes.all { it == 0.toByte() })
    }

    private fun fixture(): CapturedPcm {
        val bytes = instrumentation.context.assets.open("asr-fixture.wav").use { it.readBytes() }
        val source = DataInputStream(ByteArrayInputStream(bytes))
        assertEquals("RIFF", String(source.readNBytes(4), Charsets.US_ASCII))
        val riffSize = littleInt(source.readNBytes(4))
        assertEquals(bytes.size - 8, riffSize)
        assertEquals("WAVE", String(source.readNBytes(4), Charsets.US_ASCII))
        var validatedFormat = false
        var pcm: ByteArray? = null
        while (source.available() > 0) {
            val id = String(source.readNBytes(4), Charsets.US_ASCII)
            val size = littleInt(source.readNBytes(4))
            assertTrue("WAV chunk must be bounded", size >= 0 && size <= source.available())
            val chunk = source.readNBytes(size)
            if (size % 2 != 0) assertEquals(0, source.readUnsignedByte())
            when (id) {
                "fmt " -> {
                    val format = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)
                    assertEquals(1, format.short.toInt())
                    assertEquals(1, format.short.toInt())
                    assertEquals(16000, format.int)
                    assertEquals(32000, format.int)
                    assertEquals(2, format.short.toInt())
                    assertEquals(16, format.short.toInt())
                    validatedFormat = true
                }
                "data" -> {
                    assertTrue("Only one data chunk is expected", pcm == null)
                    pcm = chunk
                }
            }
        }
        assertTrue("PCM16 mono 16kHz format must be verified", validatedFormat)
        val samples = checkNotNull(pcm)
        assertEquals(226560, samples.size)
        return CapturedPcm(samples, samples.size)
    }

    private fun littleInt(bytes: ByteArray): Int = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).int

    companion object {
        private const val BASELINE = "родион потапыч высчитывал каждый новый вершок углублении и давно определил про себя"
    }
}
