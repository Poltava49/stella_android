package com.samantha.core

/** A validated draft, never permission to send a request. */
class WebSearchQuery private constructor(val value: String) {
    override fun toString(): String = "WebSearchQuery"

    companion object {
        fun validate(input: String): WebSearchQuery? {
            val value = input.trim { it.isWhitespace() }
            if (value.length !in 1..256) return null
            var index = 0
            var words = 0
            var inWord = false
            while (index < value.length) {
                val char = value[index]
                if (Character.getType(char) == Character.CONTROL.toInt()) return null
                if (char.isHighSurrogate()) {
                    if (index + 1 >= value.length || !value[index + 1].isLowSurrogate()) return null
                    index++
                } else if (char.isLowSurrogate()) return null
                if (char.isWhitespace()) {
                    inWord = false
                } else if (!inWord) {
                    words++
                    if (words > 75) return null
                    inWord = true
                }
                index++
            }
            if (value.toByteArray(Charsets.UTF_8).size > 1024) return null
            return WebSearchQuery(value)
        }
    }
}
