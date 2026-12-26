package com.samantha.core

import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Collections

enum class FullSpeechError {
    INVALID_TEXT, TEXT_LIMIT, INIT_ERROR, VOICE_UNAVAILABLE, INIT_TIMEOUT,
    ROUTE_REJECTED, ROUTE_TIMEOUT, ROUTE_LOST, FOCUS_LOST, ACCESS_LOST,
    ENGINE_LIMIT, ENGINE_ERROR, CHUNK_TIMEOUT, TOTAL_TIMEOUT, CLEANUP_ERROR,
}

sealed interface FullSpeechPreparation {
    data class Ready(val plan: FullSpeechPlan) : FullSpeechPreparation
    data class Rejected(val error: FullSpeechError) : FullSpeechPreparation
}

/** A validated, immutable text plan. Logging a plan never exposes its contents. */
class FullSpeechPlan private constructor(chunks: List<String>) {
    val chunks: List<String> = Collections.unmodifiableList(ArrayList(chunks))

    override fun toString(): String = "FullSpeechPlan(redacted)"

    internal companion object {
        fun prepare(text: String): FullSpeechPreparation {
            if (text.isBlank()) return FullSpeechPreparation.Rejected(FullSpeechError.INVALID_TEXT)
            if (text.length > FullSpeechPolicy.MAX_UTF16_UNITS) {
                return FullSpeechPreparation.Rejected(FullSpeechError.TEXT_LIMIT)
            }
            val bytes = try {
                Charsets.UTF_8.newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(text)).remaining()
            } catch (_: CharacterCodingException) {
                return FullSpeechPreparation.Rejected(FullSpeechError.INVALID_TEXT)
            }
            if (bytes > FullSpeechPolicy.MAX_UTF8_BYTES) {
                return FullSpeechPreparation.Rejected(FullSpeechError.TEXT_LIMIT)
            }
            val chunks = ArrayList<String>()
            var start = 0
            while (start < text.length) {
                var end = minOf(start + FullSpeechPolicy.MAX_CHUNK_UNITS, text.length)
                if (end < text.length && text[end - 1].isHighSurrogate()) end--
                chunks.add(text.substring(start, end))
                if (chunks.size > FullSpeechPolicy.MAX_CHUNKS) {
                    return FullSpeechPreparation.Rejected(FullSpeechError.TEXT_LIMIT)
                }
                start = end
            }
            return FullSpeechPreparation.Ready(FullSpeechPlan(chunks))
        }
    }
}

object FullSpeechPolicy {
    const val MAX_UTF16_UNITS = 65536
    const val MAX_UTF8_BYTES = 65536
    const val MAX_CHUNK_UNITS = 512
    const val MAX_CHUNKS = 128

    fun prepare(text: String): FullSpeechPreparation = FullSpeechPlan.prepare(text)
}

data class FullSpeechRequest(val text: String, val utteranceId: String) {
    override fun toString(): String = "FullSpeechRequest(redacted)"
}

data class FullSpeechSnapshot(
    val phase: SpeechPhase,
    val error: FullSpeechError?,
    val chunkIndex: Int,
    val chunkCount: Int,
)
