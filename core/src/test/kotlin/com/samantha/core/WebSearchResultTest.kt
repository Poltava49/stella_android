package com.samantha.core

import org.junit.Assert.*
import org.junit.Test

class WebSearchResultTest {
    private val url = "https://example.com/"

    @Test fun validatesTitleBoundariesWithoutTrimmingOrRenderingHtml() {
        assertNull(WebSearchResult.validate("", url, null))
        for (size in listOf(1, 300)) assertEquals("a".repeat(size), WebSearchResult.validate("a".repeat(size), url, null)?.title)
        assertNull(WebSearchResult.validate("a".repeat(301), url, null))
        for (title in listOf(" ", "<b>Заголовок</b>", "a  b")) assertEquals(title, WebSearchResult.validate(title, url, null)?.title)
    }

    @Test fun validatesUrlCapAndRejectsUnsafeUrlsWithoutPartialResults() {
        // The literal prefix is 20 UTF-16 units.
        val prefix = "https://example.com/"
        assertEquals(20, prefix.length)
        val atLimit = prefix + "a".repeat(2028)
        assertEquals(2048, atLimit.length)
        assertEquals(atLimit, WebSearchResult.validate("title", atLimit, null)?.url)
        for (invalid in listOf(prefix + "a".repeat(2029), "", "http://example.com", "https://localhost")) {
            assertNull(WebSearchResult.validate("title", invalid, null))
        }
        assertNull(WebSearchResult.validate("", "unsafe", ""))
    }

    @Test fun preservesOptionalDescriptionAndItsBoundaries() {
        assertNull(WebSearchResult.validate("title", url, null)?.description)
        assertNotNull(WebSearchResult.validate("title", url, null))
        assertNull(WebSearchResult.validate("title", url, ""))
        for (text in listOf("a", "a".repeat(1000), " ", "<script>x</script>", "a  b")) {
            assertEquals(text, WebSearchResult.validate("title", url, text)?.description)
        }
        assertNull(WebSearchResult.validate("title", url, "a".repeat(1001)))
    }

    @Test fun privatePayloadIsNotDumpedAndFactoryCannotBeBypassed() {
        val secret = "PRIVATE_QUERY_SENTINEL_51"
        assertEquals("WebSearchResult", WebSearchResult.validate(secret, url + secret, secret).toString())
        assertTrue(WebSearchResult::class.java.declaredConstructors.none { !it.isSynthetic && java.lang.reflect.Modifier.isPublic(it.modifiers) })
    }

    @Test fun malformedUtf16UrlsReturnNullWithoutEscapingFactory() {
        for (invalid in listOf("\uD800", "\uDC00", "\uDC00\uD800")) {
            for (input in listOf("https://example.com/a${invalid}b", "https://example.com/?q=a${invalid}b", "https://example.com/#a${invalid}b")) {
                assertNull(WebSearchResult.validate("title", input, null))
            }
        }
    }

    @Test fun validEmojiUrlPropagatesExactAscii() {
        assertEquals(
            "https://example.com/%F0%9F%98%80?q=%F0%9F%98%80#%F0%9F%98%80",
            WebSearchResult.validate("title", "https://example.com/😀?q=😀#😀", null)?.url,
        )
    }

}
