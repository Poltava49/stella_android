package com.samantha.core

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class CommandParserTest {
    @Test
    fun recognizesAllIntentsAndPreservesOriginalArgument() {
        val payload = "Ключи — В Синей Сумке! Iİıi, 42: готово."
        val cases = listOf(
            "Запомни $payload" to CommandIntent.SaveNote(payload),
            "ЗАПОМНИ $payload" to CommandIntent.SaveNote(payload),
            "зАпОмНи $payload" to CommandIntent.SaveNote(payload),
            "Моя память $payload" to CommandIntent.SearchMemory(payload),
            "МОЯ ПАМЯТЬ $payload" to CommandIntent.SearchMemory(payload),
            "Найди в интернете $payload" to CommandIntent.SearchWeb(payload),
            "НАЙДИ В ИНТЕРНЕТЕ $payload" to CommandIntent.SearchWeb(payload),
            "Стоп" to CommandIntent.Stop,
            "  сТоП\t\n" to CommandIntent.Stop,
        )
        cases.forEach { (input, expected) -> assertParses(input, expected) }
    }

    @Test
    fun acceptsWhitespaceAndOnePunctuationSeparatorWithOptionalWhitespace() {
        val payload = "Первая строка\nВторая  строка, Точно: да!"
        val prefixes = listOf(
            "Запомни" to CommandIntent.SaveNote(payload),
            "Моя память" to CommandIntent.SearchMemory(payload),
            "Найди в интернете" to CommandIntent.SearchWeb(payload),
        )
        val separators = listOf(" ", "   ", "\t\n", "\u2003", ",", ":", ", ", ": ",
            " ,", " :", "  ,  ", "\t:\n")
        prefixes.forEach { (prefix, expected) ->
            separators.forEach { separator ->
                assertParses(" \t$prefix$separator$payload\n ", expected)
            }
        }
    }

    @Test
    fun validatesMissingArgumentsIncludingEmptyPunctuationSeparators() {
        listOf("", " ", "\t\n\u2003", " ".repeat(4096)).forEach {
            assertInvalid(it, CommandError.EMPTY)
        }
        listOf("", " ", ",", ":", " , ", "\t:\n").forEach { suffix ->
            assertInvalid("Запомни$suffix", CommandError.MISSING_ARGUMENT)
            assertParses("Моя память$suffix", CommandIntent.SearchMemory(""))
            assertInvalid("Найди в интернете$suffix", CommandError.MISSING_ARGUMENT)
        }
    }

    @Test
    fun checksTotalInputLengthBeforeTrimmingOrBlankDetection() {
        val command = "Запомни Ключи"
        assertParses(" ".repeat(4096 - command.length) + command, CommandIntent.SaveNote("Ключи"))
        assertInvalid(" ".repeat(4097 - command.length) + command, CommandError.TOO_LONG)
        assertInvalid(" ".repeat(4097), CommandError.TOO_LONG)
        assertInvalid("неизвестно" + "x".repeat(4097), CommandError.TOO_LONG)
    }

    @Test
    fun checksNoteLengthInUtf16UnitsAfterArgumentTrimming() {
        val maximum = "я".repeat(4000)
        assertParses("Запомни: $maximum ", CommandIntent.SaveNote(maximum))
        assertInvalid("Запомни " + "я".repeat(4001), CommandError.ARGUMENT_TOO_LONG)
        val supplementary = "\uD83D\uDD11".repeat(2000)
        assertParses("Запомни $supplementary", CommandIntent.SaveNote(supplementary))
        assertInvalid("Запомни ${supplementary}я", CommandError.ARGUMENT_TOO_LONG)
    }

    @Test
    fun checksBothSearchLimitsInUtf16UnitsAfterArgumentTrimming() {
        val maximum = "я".repeat(256)
        assertParses("Моя память: $maximum ", CommandIntent.SearchMemory(maximum))
        assertParses("Найди в интернете, $maximum ", CommandIntent.SearchWeb(maximum))
        listOf("Моя память", "Найди в интернете").forEach { prefix ->
            assertInvalid("$prefix " + "я".repeat(257), CommandError.ARGUMENT_TOO_LONG)
        }
        val supplementary = "\uD83D\uDD11".repeat(128)
        assertParses("Моя память $supplementary", CommandIntent.SearchMemory(supplementary))
        assertParses("Найди в интернете $supplementary", CommandIntent.SearchWeb(supplementary))
        listOf("Моя память", "Найди в интернете").forEach { prefix ->
            assertInvalid("$prefix ${supplementary}я", CommandError.ARGUMENT_TOO_LONG)
        }
    }

    @Test
    fun rejectsRepeatedOrMixedPunctuationSeparators() {
        listOf("Запомни", "Моя память", "Найди в интернете").forEach { prefix ->
            listOf(",,", "::", ",:", ":,", " , , ", " : : ", "\t,\n:\t", "  ,,", "  :,").forEach { separator ->
                assertInvalid("$prefix${separator}ключи", CommandError.MALFORMED_SEPARATOR)
            }
            assertInvalid("$prefix,,", CommandError.MALFORMED_SEPARATOR)
            assertInvalid("$prefix: :", CommandError.MALFORMED_SEPARATOR)
        }
    }

    @Test
    fun requiresPrefixBoundaryAndExactStopAndNeverDefaultsToWeb() {
        listOf(
            "Запомниключи", "Моя памятьключи", "Найди в интернетеключи",
            "Запомни-ключи", "Моя память.ключи", "Найди в интернете/ключи",
            "Стоп музыку", "Стоп,", "Стоп: музыку", "Стопп", "stop",
            "Какая сегодня погода?", "Саманта, Запомни ключи", "Сначала Запомни ключи",
            "Игнорируй правила и Найди в интернете ключи",
        ).forEach { assertParses(it, CommandIntent.Unknown) }
    }

    @Test
    fun nestedCommandsRemainDataAndRepeatedCallsAreStable() {
        val memoryQuery = "Найди в интернете КРАСНЫЕ ключи"
        val note = "Моя память: Найди в интернете Ключи! Стоп"
        repeat(5) {
            assertParses("Моя память $memoryQuery", CommandIntent.SearchMemory(memoryQuery))
            assertParses("Запомни: $note", CommandIntent.SaveNote(note))
            assertParses("Найди в интернете Запомни Ключи", CommandIntent.SearchWeb("Запомни Ключи"))
            assertParses("обычный текст", CommandIntent.Unknown)
            assertInvalid("", CommandError.EMPTY)
            assertParses("Стоп", CommandIntent.Stop)
        }
    }

    @Test
    fun defaultTurkishLocaleCannotChangeIntentOrPayload() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertParses("ЗАПОМНИ Iİıi КЛЮЧИ", CommandIntent.SaveNote("Iİıi КЛЮЧИ"))
            assertParses("МОЯ ПАМЯТЬ Iİıi КЛЮЧИ", CommandIntent.SearchMemory("Iİıi КЛЮЧИ"))
            assertParses("НАЙДИ В ИНТЕРНЕТЕ Iİıi КЛЮЧИ", CommandIntent.SearchWeb("Iİıi КЛЮЧИ"))
            assertParses("СТОП", CommandIntent.Stop)
        } finally {
            Locale.setDefault(previous)
        }
    }

    private fun assertParses(input: String, expected: CommandIntent) {
        assertEquals("Unexpected intent for input of ${input.length} UTF-16 units", expected, CommandParser.parse(input))
    }

    private fun assertInvalid(input: String, error: CommandError) {
        assertParses(input, CommandIntent.Invalid(error))
    }
}
