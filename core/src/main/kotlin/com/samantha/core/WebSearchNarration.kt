package com.samantha.core

import java.net.URI
import java.util.Locale

enum class WebSearchNarrationError { INVALID_SOURCE, INVALID_TEXT, TEXT_LIMIT }

sealed interface WebSearchNarrationPreparation {
    class Ready(val text: String) : WebSearchNarrationPreparation {
        override fun toString(): String = "WebSearchNarrationPreparation.Ready(redacted)"
    }

    class Rejected(val error: WebSearchNarrationError) : WebSearchNarrationPreparation {
        override fun toString(): String = "WebSearchNarrationPreparation.Rejected($error)"
    }
}

/** A literal excerpt of untrusted source text; preparation grants no speech authority. */
object WebSearchNarration {
    const val MAX_UTF16_UNITS = 2048
    const val MAX_UTF8_BYTES = 8192

    fun prepare(ordinal: Int, result: WebSearchResult): WebSearchNarrationPreparation {
        val safe = WebSearchUri.validate(result.url)
        if (ordinal !in 1..5 || safe == null || safe.ascii != result.url) {
            return WebSearchNarrationPreparation.Rejected(WebSearchNarrationError.INVALID_SOURCE)
        }
        if (!validText(result.title) || (result.description != null && !validText(result.description))) {
            return WebSearchNarrationPreparation.Rejected(WebSearchNarrationError.INVALID_TEXT)
        }
        val host = URI(safe.ascii).host.lowercase(Locale.ROOT)
        val body = result.description ?: "Описание не предоставлено."
        val text = "Фрагмент источника $ordinal. $host. ${result.title}. $body"
        // Current result field limits make these defensive caps unreachable (1579 units/4196 bytes).
        if (text.length > MAX_UTF16_UNITS || text.toByteArray(Charsets.UTF_8).size > MAX_UTF8_BYTES) {
            return WebSearchNarrationPreparation.Rejected(WebSearchNarrationError.TEXT_LIMIT)
        }
        return WebSearchNarrationPreparation.Ready(text)
    }

    private fun validText(text: String): Boolean {
        if (text.isBlank()) return false
        var index = 0
        while (index < text.length) {
            val char = text[index]
            if (Character.getType(char) == Character.CONTROL.toInt()) return false
            if (char.isHighSurrogate()) {
                if (index + 1 >= text.length || !text[index + 1].isLowSurrogate()) return false
                index++
            } else if (char.isLowSurrogate()) return false
            index++
        }
        return true
    }
}
