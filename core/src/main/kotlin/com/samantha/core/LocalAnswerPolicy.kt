package com.samantha.core

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction

/** Text-only model policy. No tools, note access or persistent conversation. */
object LocalAnswerPolicy {
    const val MAX_TOKENS = 256
    const val DEADLINE_MILLIS = 120_000L
    const val MAX_RESPONSE_BYTES = 65_536

    fun prompt(question: String): ByteArray {
        val text = question.trim()
        require(text.isNotEmpty() && text.codePointCount(0, text.length) <= 2048) {
            "Question length is outside the supported range"
        }
        require(!text.contains("<|") && !text.contains("|>")) { "Reserved prompt marker" }
        val encoder = Charsets.UTF_8.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        val encoded = encoder.encode(CharBuffer.wrap(text))
        require(encoded.remaining() <= 8192) { "Question exceeds byte limit" }
        return ("<|im_start|>system\nYou are Samantha, a helpful assistant. Answer in the user's language." +
            "<|im_end|>\n<|im_start|>user\n" + text +
            "<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n").toByteArray(Charsets.UTF_8)
    }

    /** Keep a split trailing code point pending; reject malformed interior bytes. */
    fun utf8Prefix(bytes: ByteArray): String {
        require(bytes.size <= MAX_RESPONSE_BYTES) { "Response exceeds byte limit" }
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        val output = CharBuffer.allocate(bytes.size)
        val result = decoder.decode(ByteBuffer.wrap(bytes), output, false)
        if (result.isError) result.throwException()
        output.flip()
        return output.toString()
    }
}
