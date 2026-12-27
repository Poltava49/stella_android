package com.samantha.core

class TranscriptLimitException : IllegalArgumentException("ASR transcript exceeds the allowed length")

/** Collects final endpoint segments only; one decode worker owns each instance. */
class TranscriptAssembler {
    private val parts = mutableListOf<String>()
    private var length = 0
    private var finished = false
    private var failed = false

    fun appendFinal(text: String) {
        ensureOpen()
        val part = text.trim()
        if (part.isEmpty()) return
        val separator = if (length == 0) 0 else 1
        if (part.length > DictationSession.MAX_TRANSCRIPT_LENGTH - length - separator) {
            failed = true
            parts.clear()
            throw TranscriptLimitException()
        }
        parts.add(part)
        length += part.length + separator
    }

    fun finish(text: String): String {
        appendFinal(text)
        finished = true
        val transcript = parts.joinToString(" ")
        parts.clear()
        return transcript
    }

    private fun ensureOpen() {
        if (failed) throw TranscriptLimitException()
        check(!finished) { "ASR transcript has already been finalized" }
    }
}
