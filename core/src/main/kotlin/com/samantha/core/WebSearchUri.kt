package com.samantha.core

import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/** Syntax-only HTTPS filter. It performs no DNS or content checks. */
class WebSearchUri private constructor(val ascii: String) {
    override fun toString(): String = "WebSearchUri"

    companion object {
        fun validate(input: String): WebSearchUri? {
            if (input.any { Character.getType(it) == Character.CONTROL.toInt() }) return null
            // Reject malformed UTF-16 before URI.toASCIIString invokes its UTF-8 encoder.
            var index = 0
            while (index < input.length) {
                val char = input[index]
                if (char.isHighSurrogate()) {
                    if (index + 1 >= input.length || !input[index + 1].isLowSurrogate()) return null
                    index++
                } else if (char.isLowSurrogate()) return null
                index++
            }
            val uri = try { URI(input) } catch (_: URISyntaxException) { return null }
            if (!uri.isAbsolute || !uri.scheme.equals("https", ignoreCase = true)) return null
            if (uri.rawUserInfo != null || uri.port !in listOf(-1, 443)) return null
            val host = uri.host ?: return null
            if (host.length > 253 || host.any { it.code > 127 }) return null
            val labels = host.split('.')
            if (labels.size < 2 || labels.any { !validLabel(it) }) return null
            // Numeric dotted hosts are IP literals, not accepted DNS sources.
            if (labels.all { label -> label.all { it in '0'..'9' } }) return null
            val lower = host.lowercase(Locale.ROOT)
            if (listOf("localhost", "local", "internal").any { lower == it || lower.endsWith(".$it") }) return null
            // URI.port == -1 also covers an explicitly empty port, which is not an absent port.
            if (uri.rawAuthority.endsWith(':')) return null
            return WebSearchUri(uri.toASCIIString())
        }

        private fun validLabel(label: String): Boolean =
            label.length in 1..63 && label.first() != '-' && label.last() != '-' &&
                label.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }
    }
}
