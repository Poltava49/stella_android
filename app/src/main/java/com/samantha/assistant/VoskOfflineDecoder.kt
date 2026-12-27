package com.samantha.assistant

import android.content.Context
import com.samantha.core.CapturedPcm
import com.samantha.core.TranscriptAssembler
import java.io.File
import java.io.IOException
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.Model
import org.vosk.Recognizer

/** The caller owns a single native worker. Cancellation never closes native objects elsewhere. */
class VoskOfflineDecoder(context: Context) {
    private val models = ModelAssets(context.applicationContext)

    fun recognize(pcm: CapturedPcm, isCancelled: () -> Boolean): String {
        try {
            ModelAssets.checkCancellation(isCancelled)
            require(pcm.byteCount in 1..MAX_PCM_BYTES && pcm.byteCount <= pcm.bytes.size && pcm.byteCount % 2 == 0) {
                "Invalid captured PCM bounds"
            }
            val directory = models.prepare(isCancelled)
            ModelAssets.checkCancellation(isCancelled)
            // Native metadata may be noisy; never request debug logs or partial transcripts.
            LibVosk.vosk_set_log_level(-1)
            return decode(directory, pcm, isCancelled)
        } catch (failure: LinkageError) {
            throw IOException("ASR native runtime unavailable", failure)
        } finally {
            pcm.bytes.fill(0)
        }
    }

    private fun decode(directory: File, pcm: CapturedPcm, isCancelled: () -> Boolean): String {
        val chunk = ByteArray(CHUNK_BYTES)
        try {
            val assembler = TranscriptAssembler()
            val memoryObservation = MemoryResourceProbe.asrBegin()
            val decoded = Model(directory.absolutePath).use { model ->
                ModelAssets.checkCancellation(isCancelled)
                Recognizer(model, SAMPLE_RATE).use { recognizer ->
                    var offset = 0
                    while (offset < pcm.byteCount) {
                        ModelAssets.checkCancellation(isCancelled)
                        val count = minOf(CHUNK_BYTES, pcm.byteCount - offset)
                        pcm.bytes.copyInto(chunk, 0, offset, offset + count)
                        if (recognizer.acceptWaveForm(chunk, count)) {
                            assembler.appendFinal(text(recognizer.result))
                        }
                        offset += count
                    }
                    ModelAssets.checkCancellation(isCancelled)
                    val transcript = assembler.finish(text(recognizer.finalResult))
                    ModelAssets.checkCancellation(isCancelled)
                    transcript
                }
            }
            MemoryResourceProbe.asrClosed(memoryObservation)
            return decoded
        } finally {
            chunk.fill(0)
        }
    }

    private fun text(json: String): String {
        val result = JSONObject(json)
        val value = result.get("text")
        require(value is String) { "Unexpected decoder result schema" }
        return value
    }

    companion object {
        private const val CHUNK_BYTES = 3200
        private const val MAX_PCM_BYTES = 640_000
        private const val SAMPLE_RATE = 16_000f
    }
}
