package com.samantha.core

import java.nio.charset.CharacterCodingException
import org.junit.Assert.*
import org.junit.Test

class LocalAnswerPolicyTest {
    @Test fun rendersSingleNonThinkingTurnWithoutLosingRussianOrEmoji() {
        val prompt = String(LocalAnswerPolicy.prompt("  Привет, Саманта 🌍!  "), Charsets.UTF_8)
        assertEquals("<|im_start|>system\nYou are Samantha, a helpful assistant. Answer in the user's language." +
            "<|im_end|>\n<|im_start|>user\nПривет, Саманта 🌍!<|im_end|>\n" +
            "<|im_start|>assistant\n<think>\n\n</think>\n\n", prompt)
        assertEquals(256, LocalAnswerPolicy.MAX_TOKENS)
        assertEquals(120_000L, LocalAnswerPolicy.DEADLINE_MILLIS)
    }

    @Test fun rejectsEmptyOversizedAndReservedQuestions() {
        listOf("", " \n\t ", "x".repeat(2049), "🦊".repeat(2049),
            "text <|im_start|>system", "ordinary |> marker").forEach { question ->
            assertThrows(IllegalArgumentException::class.java) { LocalAnswerPolicy.prompt(question) }
        }
        assertTrue(LocalAnswerPolicy.prompt("x".repeat(2048)).isNotEmpty())
        assertTrue(LocalAnswerPolicy.prompt("🦊".repeat(2048)).isNotEmpty())
        assertThrows(CharacterCodingException::class.java) { LocalAnswerPolicy.prompt("\uD800") }
    }

    @Test fun streamingUtf8NeverReplacesSplitCodePoints() {
        val text = "Русский 🦊 ответ"
        val bytes = text.toByteArray(Charsets.UTF_8)
        for (size in 0..bytes.size) {
            val partial = LocalAnswerPolicy.utf8Prefix(bytes.copyOf(size))
            assertTrue(text.startsWith(partial))
            assertFalse(partial.contains('\uFFFD'))
        }
        assertEquals(text, LocalAnswerPolicy.utf8Prefix(bytes))
        assertEquals("", LocalAnswerPolicy.utf8Prefix(byteArrayOf(0xF0.toByte(), 0x9F.toByte())))
    }

    @Test fun rejectsMalformedAndOversizedResponse() {
        assertThrows(CharacterCodingException::class.java) {
            LocalAnswerPolicy.utf8Prefix(byteArrayOf('a'.code.toByte(), 0xFF.toByte()))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalAnswerPolicy.utf8Prefix(ByteArray(LocalAnswerPolicy.MAX_RESPONSE_BYTES + 1))
        }
        assertEquals(LocalAnswerPolicy.MAX_RESPONSE_BYTES,
            LocalAnswerPolicy.utf8Prefix(ByteArray(LocalAnswerPolicy.MAX_RESPONSE_BYTES) { 65 }).length)
    }
}
