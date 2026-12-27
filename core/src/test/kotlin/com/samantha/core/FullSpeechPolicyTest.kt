package com.samantha.core

import org.junit.Assert.*
import org.junit.Test

class FullSpeechPolicyTest {
    private fun plan(text: String) = (FullSpeechPolicy.prepare(text) as FullSpeechPreparation.Ready).plan
    private fun rejected(text: String, error: FullSpeechError) =
        assertEquals(FullSpeechPreparation.Rejected(error), FullSpeechPolicy.prepare(text))

    @Test fun preservesExactSourceAndNoteLength() {
        val text = "  Запомни\n" + "я".repeat(4000) + " \n"
        assertEquals(text, plan(text).chunks.joinToString(""))
    }

    @Test fun splitsAt512WithoutBreakingSurrogates() {
        for (size in listOf(511, 512, 513)) {
            val text = "x".repeat(size)
            val result = plan(text).chunks
            assertEquals(text, result.joinToString(""))
            assertTrue(result.all { it.isNotEmpty() && it.length <= 512 })
        }
        val text = "x".repeat(511) + "\uD83D\uDE00" + "z"
        assertEquals(listOf("x".repeat(511), "\uD83D\uDE00z"), plan(text).chunks)
    }

    @Test fun appliesBothWholeTextCapsAndChunkCap() {
        assertEquals(128, plan("x".repeat(65536)).chunks.size)
        assertEquals(64, plan("я".repeat(32768)).chunks.size)
        rejected("x".repeat(65537), FullSpeechError.TEXT_LIMIT)
        rejected("я".repeat(32769), FullSpeechError.TEXT_LIMIT)
        assertEquals(65536, plan("\uD83D\uDE00".repeat(16384)).chunks.joinToString("").toByteArray().size)
    }

    @Test fun rejectsBlankAndMalformedUtf16() {
        for (text in listOf("", " \n\t", "\uD800", "\uDC00", "a\uD800b", "x".repeat(511) + "\uD800")) {
            rejected(text, FullSpeechError.INVALID_TEXT)
        }
    }

    @Test fun planIsImmutableAndLogsRedactBothTextAndId() {
        val source = "PRIVATE-記録"
        val value = plan(source)
        try {
            (value.chunks as MutableList<String>).add("injected")
            fail("Plan must reject mutation")
        } catch (_: UnsupportedOperationException) {
            assertEquals(listOf(source), value.chunks)
        }
        assertFalse(value.toString().contains(source))
        assertFalse(FullSpeechPreparation.Ready(value).toString().contains(source))
        assertFalse(FullSpeechRequest(source, source).toString().contains(source))
        assertTrue(FullSpeechPlan::class.java.declaredConstructors.none { java.lang.reflect.Modifier.isPublic(it.modifiers) && it.parameterCount == 1 })
    }
}
