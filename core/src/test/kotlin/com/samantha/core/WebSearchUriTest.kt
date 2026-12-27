package com.samantha.core

import org.junit.Assert.*
import org.junit.Test

class WebSearchUriTest {
    @Test fun preservesAsciiComponentsWithoutNormalization() {
        for (input in listOf("https://example.com", "HTTPS://Example.COM:443/A%2fb?q=X#Part", "https://xn--e1afmkfd.xn--p1ai/a", "https://a.b/a/../B?Q=x#F")) {
            assertEquals(input, WebSearchUri.validate(input)?.ascii)
        }
        assertEquals("https://example.com/%D0%BF%D1%83%D1%82%D1%8C?q=%D0%B4%D0%B0#%D1%8F", WebSearchUri.validate("https://example.com/путь?q=да#я")?.ascii)
    }

    @Test fun rejectsUnsafeSyntaxAndHostsWithoutDns() {
        val inputs = listOf("", "http://example.com", "javascript:alert(1)", "//example.com/a", "https:example.com", "https://u:p@example.com/", "https://example.com:444/", "https://example.com:/", "https://127.0.0.1/", "https://[::1]/", "https://localhost/", "https://a.localhost/", "https://a.local/", "https://a.internal/", "https://A.INTERNAL/", "https://пример.рф/", "https://a..b/", "https://example.com./", "https://-a.b/", "https://a-.b/", "https://a_b.com/", "https://example.com/%ZZ", "https://example.com/\n", "https://example.com/\u0000")
        for (input in inputs) assertNull(WebSearchUri.validate(input))
    }

    @Test fun enforcesDnsLabelAndTotalLengthBoundaries() {
        assertNotNull(WebSearchUri.validate("https://" + "a".repeat(63) + ".com"))
        assertNull(WebSearchUri.validate("https://" + "a".repeat(64) + ".com"))
        val prefix = List(3) { "a".repeat(63) }.joinToString(".") + "."
        val allowed = prefix + "b".repeat(61)
        assertEquals(253, allowed.length)
        assertNotNull(WebSearchUri.validate("https://$allowed"))
        assertNull(WebSearchUri.validate("https://" + prefix + "b".repeat(62)))
    }

    @Test fun privatePayloadIsNotDumpedAndFactoryCannotBeBypassed() {
        assertEquals("WebSearchUri", WebSearchUri.validate("https://example.com/PRIVATE_QUERY_SENTINEL_51").toString())
        assertTrue(WebSearchUri::class.java.declaredConstructors.none { !it.isSynthetic && java.lang.reflect.Modifier.isPublic(it.modifiers) })
    }

    @Test fun malformedUtf16InPathReturnsNull() {
        for (invalid in listOf("\uD800", "\uDC00", "\uDC00\uD800")) {
            assertNull(WebSearchUri.validate("https://example.com/a${invalid}b"))
        }
    }

    @Test fun malformedUtf16InQueryReturnsNull() {
        for (invalid in listOf("\uD800", "\uDC00", "\uDC00\uD800")) {
            assertNull(WebSearchUri.validate("https://example.com/?q=a${invalid}b"))
        }
    }

    @Test fun malformedUtf16InFragmentReturnsNull() {
        for (invalid in listOf("\uD800", "\uDC00", "\uDC00\uD800")) {
            assertNull(WebSearchUri.validate("https://example.com/#a${invalid}b"))
        }
    }

    @Test fun validSurrogatePairsPreserveExactAsciiAcrossComponents() {
        assertEquals(
            "https://example.com/%F0%9F%98%80?q=%F0%9F%98%80#%F0%9F%98%80",
            WebSearchUri.validate("https://example.com/😀?q=😀#😀")?.ascii,
        )
    }

}
