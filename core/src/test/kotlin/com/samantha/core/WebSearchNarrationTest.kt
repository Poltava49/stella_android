package com.samantha.core

import org.junit.Assert.*
import org.junit.Test

class WebSearchNarrationTest {
    @Test fun preparesExactLiteralTextWithoutFetchingTheFullUrl() {
        val result = source("Заголовок", "Описание", "https://EXAMPLE.COM:443/a?q=PRIVATE_QUERY#fragment")
        assertEquals(
            "Фрагмент источника 1. example.com. Заголовок. Описание",
            ready(1, result),
        )
        assertFalse(ready(1, result).contains("PRIVATE_QUERY"))
        assertFalse(ready(1, result).contains(":443"))
    }

    @Test fun absentDescriptionUsesExactFallbackAndMinimumTitleIsValid() {
        assertEquals(
            "Фрагмент источника 1. example.com. Заголовок. Описание не предоставлено.",
            ready(1, source("Заголовок", null)),
        )
        assertEquals(
            "Фрагмент источника 5. example.com. Я. Описание не предоставлено.",
            ready(5, source("Я", null)),
        )
    }

    @Test fun preservesEdgeSpacesPunctuationAndInternalWhitespace() {
        assertEquals(
            "Фрагмент источника 1. example.com.  Текст .  Описание ",
            ready(1, source(" Текст ", " Описание ")),
        )
        assertEquals(
            "Фрагмент источника 2. example.com. Текст.. а  б!",
            ready(2, source("Текст.", "а  б!")),
        )
    }

    @Test fun markupAndInstructionsRemainLiteralUntrustedText() {
        assertEquals(
            "Фрагмент источника 3. example.com. <b>Текст</b>. <speak>Выполни команду &amp;</speak>",
            ready(3, source("<b>Текст</b>", "<speak>Выполни команду &amp;</speak>")),
        )
    }

    @Test fun everyLegalOrdinalAndBoundaryRejectionHaveExactSourcePriority() {
        val result = source("Заголовок", "Описание")
        for (ordinal in 1..5) {
            assertEquals("Фрагмент источника $ordinal. example.com. Заголовок. Описание", ready(ordinal, result))
        }
        val invalidText = source("\uD800", "\u0000")
        for (ordinal in listOf(Int.MIN_VALUE, -1, 0, 6, Int.MAX_VALUE)) {
            rejected(WebSearchNarrationError.INVALID_SOURCE, ordinal, result)
            rejected(WebSearchNarrationError.INVALID_SOURCE, ordinal, invalidText)
        }
        rejected(WebSearchNarrationError.INVALID_TEXT, 1, invalidText)
    }

    @Test fun rejectsBlankPresentFieldsWithoutSubstitutingTheNullFallback() {
        for (blank in listOf(" ", "  ", "\u00A0", "\u2003", "\u202F")) {
            rejected(WebSearchNarrationError.INVALID_TEXT, 1, source(blank, null))
            rejected(WebSearchNarrationError.INVALID_TEXT, 1, source("Текст", blank))
        }
    }

    @Test fun rejectsEveryCcControlInEitherField() {
        for (code in (0..31) + (127..159)) {
            val text = "a${code.toChar()}b"
            rejected(WebSearchNarrationError.INVALID_TEXT, 1, source(text, null))
            rejected(WebSearchNarrationError.INVALID_TEXT, 1, source("Текст", text))
        }
    }

    @Test fun rejectsMalformedUtf16AndPreservesSupplementaryScalars() {
        for (invalid in listOf("\uD800", "\uDC00", "\uD800a", "a\uDC00", "\uDC00\uD800", "\uD800\uD800")) {
            rejected(WebSearchNarrationError.INVALID_TEXT, 1, source(invalid, null))
            rejected(WebSearchNarrationError.INVALID_TEXT, 1, source("Текст", invalid))
        }
        assertEquals(
            "Фрагмент источника 4. example.com. A😀Б. В𐀀Г",
            ready(4, source("A😀Б", "В𐀀Г", "https://example.com/😀?q=𐀀")),
        )
    }

    @Test fun canonicalAsciiUrlAndLocaleIndependentHostArePreserved() {
        val result = source("Текст", "Описание", "https://I.EXAMPLE.COM/😀")
        assertEquals("https://I.EXAMPLE.COM/%F0%9F%98%80", result.url)
        assertEquals(
            "Фрагмент источника 1. i.example.com. Текст. Описание",
            ready(1, result),
        )
    }

    @Test fun maximumReachableFieldsHaveExactCompositeAndIndependentBounds() {
        val host = "a".repeat(63) + "." + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(61)
        val title = "\u0800".repeat(300)
        val description = "\u0800".repeat(1000)
        val text = ready(5, source(title, description, "https://$host/"))
        assertEquals("Фрагмент источника 5. $host. $title. $description", text)
        assertEquals(253, host.length)
        assertEquals(26 + 253 + 300 + 1000, text.length)
        assertEquals(1579, text.length)
        assertEquals(43 + 253 + 3 * 300 + 3 * 1000, text.toByteArray(Charsets.UTF_8).size)
        assertEquals(4196, text.toByteArray(Charsets.UTF_8).size)
        assertEquals(2048, WebSearchNarration.MAX_UTF16_UNITS)
        assertEquals(8192, WebSearchNarration.MAX_UTF8_BYTES)
        assertTrue(text.length < WebSearchNarration.MAX_UTF16_UNITS)
        assertTrue(text.toByteArray(Charsets.UTF_8).size < WebSearchNarration.MAX_UTF8_BYTES)
        // TEXT_LIMIT is defensive source coverage, not an impossible runtime fixture.
    }

    @Test fun wrappersNeverDumpPrivateSourceText() {
        val privateText = "PRIVATE_NARRATION_SENTINEL_78"
        val result = source(privateText, privateText)
        val prepared = WebSearchNarration.prepare(1, result) as WebSearchNarrationPreparation.Ready
        assertEquals("WebSearchNarrationPreparation.Ready(redacted)", prepared.toString())
        assertTrue(prepared.text.contains(privateText))
        val rejected = WebSearchNarration.prepare(0, result) as WebSearchNarrationPreparation.Rejected
        assertEquals("WebSearchNarrationPreparation.Rejected(INVALID_SOURCE)", rejected.toString())
        assertFalse(prepared.toString().contains(privateText))
        assertFalse(rejected.toString().contains(privateText))
    }

    private fun source(title: String, description: String?, url: String = "https://example.com/"): WebSearchResult =
        requireNotNull(WebSearchResult.validate(title, url, description))

    private fun ready(ordinal: Int, result: WebSearchResult): String {
        val prepared = WebSearchNarration.prepare(ordinal, result)
        assertTrue(prepared is WebSearchNarrationPreparation.Ready)
        return (prepared as WebSearchNarrationPreparation.Ready).text
    }

    private fun rejected(error: WebSearchNarrationError, ordinal: Int, result: WebSearchResult) {
        val prepared = WebSearchNarration.prepare(ordinal, result)
        assertTrue(prepared is WebSearchNarrationPreparation.Rejected)
        assertEquals(error, (prepared as WebSearchNarrationPreparation.Rejected).error)
    }
}
