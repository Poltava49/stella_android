package com.samantha.core

/** Bounded validation of an untrusted decoder result; this does not authorize an action. */
object WakeResultParser {
    sealed interface Result
    data class Parsed(val text: String) : Result
    data class Rejected(val reason: Reason) : Result
    enum class Reason { INVALID_JSON, INVALID_UNICODE, LIMIT_EXCEEDED, MISSING_TEXT, INVALID_TEXT_TYPE }

    fun parse(json: String): Result {
        preflight(json)?.let { return Rejected(it) }
        return try {
            Parser(json).parse()
        } catch (failure: ParseFailure) {
            Rejected(failure.reason)
        }
    }

    // No input-sized allocation precedes this scalar-by-scalar, early-stopping budget check.
    private fun preflight(json: String): Reason? {
        var index = 0
        var bytes = 0
        while (index < json.length) {
            val char = json[index]
            val width = when {
                char in '\uD800'..'\uDBFF' -> {
                    if (index + 1 >= json.length || json[index + 1] !in '\uDC00'..'\uDFFF') {
                        return Reason.INVALID_UNICODE
                    }
                    index++
                    4
                }
                char in '\uDC00'..'\uDFFF' -> return Reason.INVALID_UNICODE
                char <= '\u007F' -> 1
                char <= '\u07FF' -> 2
                else -> 3
            }
            bytes += width
            if (bytes > 4096) return Reason.LIMIT_EXCEEDED
            index++
        }
        return null
    }

    private class ParseFailure(val reason: Reason) : RuntimeException(null, null, false, false)

    private class Parser(private val json: String) {
        private var index = 0
        private var tokens = 0
        private var foundText = false
        private var text: String? = null

        fun parse(): Result {
            whitespace()
            if (peek() != '{') fail(Reason.INVALID_JSON)
            objectValue(1, root = true)
            whitespace()
            if (index != json.length) fail(Reason.INVALID_JSON)
            return when {
                !foundText -> Rejected(Reason.MISSING_TEXT)
                text == null -> Rejected(Reason.INVALID_TEXT_TYPE)
                else -> Parsed(text!!)
            }
        }

        private fun objectValue(depth: Int, root: Boolean = false) {
            open(depth)
            val names = HashSet<String>()
            whitespace()
            if (peek() == '}') {
                close()
                return
            }
            while (true) {
                if (peek() != '"') fail(Reason.INVALID_JSON)
                token()
                val name = string(retain = true)!!
                if (!names.add(name)) fail(Reason.INVALID_JSON)
                whitespace()
                expect(':')
                val capture = root && name == "text"
                if (capture) foundText = true
                val value = value(depth, capture)
                if (capture) text = value
                whitespace()
                when (peek()) {
                    '}' -> {
                        close()
                        return
                    }
                    ',' -> {
                        index++
                        whitespace()
                    }
                    else -> fail(Reason.INVALID_JSON)
                }
            }
        }

        private fun arrayValue(depth: Int) {
            open(depth)
            whitespace()
            if (peek() == ']') {
                close()
                return
            }
            while (true) {
                value(depth)
                whitespace()
                when (peek()) {
                    ']' -> {
                        close()
                        return
                    }
                    ',' -> index++
                    else -> fail(Reason.INVALID_JSON)
                }
            }
        }

        private fun value(depth: Int, retain: Boolean = false): String? {
            whitespace()
            when (peek()) {
                '{' -> objectValue(depth + 1)
                '[' -> arrayValue(depth + 1)
                '"' -> {
                    token()
                    return string(retain)
                }
                't' -> literal("true")
                'f' -> literal("false")
                'n' -> literal("null")
                '-', in '0'..'9' -> number()
                else -> fail(Reason.INVALID_JSON)
            }
            return null
        }

        private fun open(depth: Int) {
            token()
            if (depth > 16) fail(Reason.LIMIT_EXCEEDED)
            index++
        }

        private fun close() {
            token()
            index++
        }

        private fun token() {
            if (tokens == 512) fail(Reason.LIMIT_EXCEEDED)
            tokens++
        }

        private fun literal(expected: String) {
            token()
            for (char in expected) expect(char)
        }

        private fun number() {
            token()
            if (peek() == '-') index++
            when (peek()) {
                '0' -> index++
                in '1'..'9' -> digits()
                else -> fail(Reason.INVALID_JSON)
            }
            if (peek() == '.') {
                index++
                requireDigit()
                digits()
            }
            if (peek() == 'e' || peek() == 'E') {
                index++
                if (peek() == '+' || peek() == '-') index++
                requireDigit()
                digits()
            }
        }

        private fun requireDigit() {
            if (peek() !in '0'..'9') fail(Reason.INVALID_JSON)
        }

        private fun digits() {
            while (peek() in '0'..'9') index++
        }

        // Unknown string values are validated without retaining decoded content.
        private fun string(retain: Boolean): String? {
            index++ // Opening quote has already been accepted in its grammar position.
            val output = if (retain) StringBuilder() else null
            while (index < json.length) {
                val char = json[index++]
                when {
                    char == '"' -> return output?.toString()
                    char == '\\' -> escape(output)
                    char < '\u0020' -> fail(Reason.INVALID_JSON)
                    else -> output?.append(char)
                }
            }
            fail(Reason.INVALID_JSON)
        }

        private fun escape(output: StringBuilder?) {
            val char = peek() ?: fail(Reason.INVALID_JSON)
            index++
            when (char) {
                '"', '\\', '/' -> output?.append(char)
                'b' -> output?.append('\b')
                'f' -> output?.append('\u000C')
                'n' -> output?.append('\n')
                'r' -> output?.append('\r')
                't' -> output?.append('\t')
                'u' -> {
                    val first = hexUnit()
                    when (first) {
                        in '\uD800'..'\uDBFF' -> {
                            // A malformed second escape is syntax failure; a missing one is Unicode failure.
                            if (peek() != '\\' || index + 1 >= json.length || json[index + 1] != 'u') {
                                fail(Reason.INVALID_UNICODE)
                            }
                            index += 2
                            val second = hexUnit()
                            if (second !in '\uDC00'..'\uDFFF') fail(Reason.INVALID_UNICODE)
                            output?.append(first)?.append(second)
                        }
                        in '\uDC00'..'\uDFFF' -> fail(Reason.INVALID_UNICODE)
                        else -> output?.append(first)
                    }
                }
                else -> fail(Reason.INVALID_JSON)
            }
        }

        private fun hexUnit(): Char {
            var value = 0
            repeat(4) {
                val digit = when (val char = peek()) {
                    in '0'..'9' -> char!! - '0'
                    in 'a'..'f' -> char!! - 'a' + 10
                    in 'A'..'F' -> char!! - 'A' + 10
                    else -> fail(Reason.INVALID_JSON)
                }
                value = value * 16 + digit
                index++
            }
            return value.toChar()
        }

        private fun expect(char: Char) {
            if (peek() != char) fail(Reason.INVALID_JSON)
            index++
        }

        private fun whitespace() {
            while (peek() == ' ' || peek() == '\t' || peek() == '\n' || peek() == '\r') index++
        }

        private fun peek(): Char? = if (index < json.length) json[index] else null
        private fun fail(reason: Reason): Nothing = throw ParseFailure(reason)
    }
}
