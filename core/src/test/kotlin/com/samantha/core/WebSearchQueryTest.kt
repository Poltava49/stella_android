package com.samantha.core

import org.junit.Assert.*
import org.junit.Test

class WebSearchQueryTest {
    @Test fun trimsOnlyEdgesAndPreservesInternalWhitespace() {
        assertEquals("Саманта  поиск", WebSearchQuery.validate("  Саманта  поиск  ")?.value)
        assertEquals("поиск", WebSearchQuery.validate("\tпоиск\r\n")?.value)
        assertEquals("a", WebSearchQuery.validate("\u00A0a\u00A0")?.value)
        assertEquals("a\u2003b", WebSearchQuery.validate("a\u2003b")?.value)
    }

    @Test fun validatesInclusiveUtf16AndWordLimits() {
        for (size in listOf(1, 255, 256)) assertEquals("a".repeat(size), WebSearchQuery.validate("a".repeat(size))?.value)
        for (input in listOf("", " \t\n", "a".repeat(257))) assertNull(WebSearchQuery.validate(input))
        for (size in listOf(74, 75)) {
            val input = List(size) { "a" }.joinToString("  ")
            assertEquals(input, WebSearchQuery.validate(input)?.value)
        }
        assertNull(WebSearchQuery.validate(List(76) { "a" }.joinToString(" ")))
    }

    @Test fun rejectsControlsAndMalformedSurrogatesBeforeUtf8Encoding() {
        for (input in listOf("a\tb", "a\nb", "a\u0000b", "a\u007Fb", "\uD800", "a\uDC00b", "\uDC00\uD800", "a\uD800b")) {
            assertNull(WebSearchQuery.validate(input))
        }
        val emoji = "😀".repeat(128)
        assertEquals(256, emoji.length)
        assertEquals(512, emoji.toByteArray(Charsets.UTF_8).size)
        assertEquals(emoji, WebSearchQuery.validate(emoji)?.value)
        assertNull(WebSearchQuery.validate("😀".repeat(129)))
    }

    @Test fun privatePayloadIsNotDumpedAndFactoryCannotBeBypassed() {
        val input = "PRIVATE_QUERY_SENTINEL_51"
        assertEquals("WebSearchQuery", WebSearchQuery.validate(input).toString())
        assertTrue(WebSearchQuery::class.java.declaredConstructors.none { !it.isSynthetic && java.lang.reflect.Modifier.isPublic(it.modifiers) })
    }
}
