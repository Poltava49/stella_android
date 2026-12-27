package com.samantha.core

import org.junit.Assert.*
import org.junit.Test

class TranscriptAssemblerTest {
    @Test
    fun joinsEveryFinalSegmentAndTailInOrderWithoutChangingInnerText() {
        val assembler = TranscriptAssembler()
        assembler.appendFinal("  Запомни  ")
        assembler.appendFinal("\nКлючи В  верхнем\tящике,\n ")
        assembler.appendFinal(" \t\n")
        assertEquals("Запомни Ключи В  верхнем\tящике, завтра!", assembler.finish(" завтра! "))
    }

    @Test
    fun handlesEmptySegmentsAndEmptyFinalTail() {
        val empty = TranscriptAssembler()
        empty.appendFinal("")
        assertEquals("", empty.finish(" \t\n"))
        val assembler = TranscriptAssembler()
        assembler.appendFinal("Стоп")
        assertEquals("Стоп", assembler.finish(""))
    }

    @Test
    fun exactLimitCountsJoinSpacesAndUtf16Units() {
        val one = TranscriptAssembler()
        assertEquals("я".repeat(4096), one.finish("я".repeat(4096)))
        val parts = TranscriptAssembler()
        parts.appendFinal("я".repeat(4094))
        assertEquals("я".repeat(4094) + " я", parts.finish("я"))
        val supplementary = "\uD83D\uDD11".repeat(2048)
        assertEquals(supplementary, TranscriptAssembler().finish(supplementary))
    }

    @Test
    fun excessivePartOrJoinFailsAndCannotBeRetriedAsShortenedTranscript() {
        assertThrows(TranscriptLimitException::class.java) { TranscriptAssembler().finish("я".repeat(4097)) }
        val parts = TranscriptAssembler()
        parts.appendFinal("я".repeat(4096))
        assertThrows(TranscriptLimitException::class.java) { parts.appendFinal("я") }
        assertThrows(TranscriptLimitException::class.java) { parts.finish("") }
    }

    @Test
    fun finishAndAppendCannotBeRepeatedAfterFinalization() {
        val assembler = TranscriptAssembler()
        assertEquals("Стоп", assembler.finish("Стоп"))
        assertThrows(IllegalStateException::class.java) { assembler.finish("Стоп") }
        assertThrows(IllegalStateException::class.java) { assembler.appendFinal("другое") }
    }

    @Test
    fun assembledTranscriptIsPassedToParserWithoutReinterpretingNestedText() {
        val assembler = TranscriptAssembler()
        assembler.appendFinal("Моя память")
        val text = assembler.finish("Найди в интернете Ключи")
        assertEquals(CommandIntent.SearchMemory("Найди в интернете Ключи"), CommandParser.parse(text))
    }
}
