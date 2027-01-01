package com.samantha.core

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Collections

/** Strict bounded wire validation; events do not grant publication or recording. */
object TinyAsrEventParser {
    data class Word(val text: String, val start: Double, val end: Double, val join: Boolean = false)
    sealed interface Event {
        data class Commit(val words: List<Word>) : Event
        data class Partial(val open: List<Word>, val tail: List<Word>) : Event
        data class Eou(val at: Double, val p: Double) : Event
    }
    sealed interface Result
    data class Parsed(val events: List<Event>) : Result
    data class Rejected(val reason: Reason) : Result
    enum class Reason { INVALID_UTF8, INVALID_JSON, INVALID_UNICODE, INVALID_SCHEMA, INVALID_NUMBER, LIMIT_EXCEEDED }

    /** Ownership of the whole mutable input transfers here, including on an exceptional outcome. */
    fun parseAndWipe(bytes: ByteArray): Result = try {
        if (bytes.size > 16384) Rejected(Reason.LIMIT_EXCEEDED)
        else {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            val json = decoder.decode(ByteBuffer.wrap(bytes)).toString()
            Parsed(Parser(json).parse())
        }
    } catch (failure: ParseFailure) {
        Rejected(failure.reason)
    } catch (_: CharacterCodingException) {
        Rejected(Reason.INVALID_UTF8)
    } finally { bytes.fill(0) }

    private class ParseFailure(val reason: Reason) : RuntimeException(null, null, false, false)
    private sealed interface Value
    private data class Obj(val members: Map<String, Value>) : Value
    private data class Arr(val values: List<Value>) : Value
    private data class Text(val value: String) : Value
    private data class Number(val value: Double) : Value
    private data class Bool(val value: Boolean) : Value
    private object Null : Value

    private class Parser(private val json: String) {
        private var index = 0
        private var tokens = 0
        private var words = 0
        private var textBytes = 0

        fun parse(): List<Event> {
            val root = value(0) as? Arr ?: fail(Reason.INVALID_SCHEMA)
            whitespace()
            if (index != json.length) fail(Reason.INVALID_JSON)
            if (root.values.size > 64) fail(Reason.LIMIT_EXCEEDED)
            // Every event is validated before any event list leaves this call.
            return immutable(root.values.map(::event))
        }

        private fun event(value: Value): Event {
            val fields = (value as? Obj)?.members ?: fail(Reason.INVALID_SCHEMA)
            val type = (fields["type"] as? Text)?.value ?: fail(Reason.INVALID_SCHEMA)
            return when (type) {
                "commit" -> {
                    exact(fields, setOf("type", "words"))
                    Event.Commit(wordArray(fields["words"]))
                }
                "partial" -> {
                    exact(fields, setOf("type", "open", "tail"))
                    Event.Partial(wordArray(fields["open"]), wordArray(fields["tail"]))
                }
                "eou" -> {
                    exact(fields, setOf("type", "at", "p"))
                    val at = numberField(fields["at"])
                    val p = numberField(fields["p"])
                    if (p < 0.0 || p > 1.0) fail(Reason.INVALID_NUMBER)
                    Event.Eou(at, p)
                }
                else -> fail(Reason.INVALID_SCHEMA)
            }
        }

        private fun wordArray(value: Value?): List<Word> {
            val array = (value as? Arr)?.values ?: fail(Reason.INVALID_SCHEMA)
            return immutable(array.map { element ->
                if (words == 256) fail(Reason.LIMIT_EXCEEDED)
                words++
                val fields = (element as? Obj)?.members ?: fail(Reason.INVALID_SCHEMA)
                val required = setOf("text", "start", "end")
                if (fields.keys != required && fields.keys != required + "join") fail(Reason.INVALID_SCHEMA)
                val text = (fields["text"] as? Text)?.value ?: fail(Reason.INVALID_SCHEMA)
                val start = numberField(fields["start"])
                val end = numberField(fields["end"])
                if (start > end) fail(Reason.INVALID_NUMBER)
                val join = if (fields.containsKey("join"))
                    (fields["join"] as? Bool)?.value ?: fail(Reason.INVALID_SCHEMA) else false
                countText(text)
                Word(text, start, end, join)
            })
        }

        private fun countText(text: String) {
            var position = 0
            while (position < text.length) {
                val scalar = Character.codePointAt(text, position)
                val width = when {
                    scalar <= 0x7f -> 1
                    scalar <= 0x7ff -> 2
                    scalar <= 0xffff -> 3
                    else -> 4
                }
                if (textBytes > 4096 - width) fail(Reason.LIMIT_EXCEEDED)
                textBytes += width
                position += Character.charCount(scalar)
            }
        }

        private fun exact(fields: Map<String, Value>, keys: Set<String>) {
            if (fields.keys != keys) fail(Reason.INVALID_SCHEMA)
        }
        private fun numberField(value: Value?): Double =
            (value as? Number)?.value ?: fail(Reason.INVALID_SCHEMA)

        private fun value(parentDepth: Int): Value {
            whitespace()
            // A token is one JSON value node; member names/punctuation are not extra tokens.
            // Containers count as nodes, and the root array has depth one.
            token()
            return when (peek()) {
                '{' -> obj(parentDepth + 1)
                '[' -> array(parentDepth + 1)
                '"' -> Text(string())
                't' -> { literal("true"); Bool(true) }
                'f' -> { literal("false"); Bool(false) }
                'n' -> { literal("null"); Null }
                '-', in '0'..'9' -> number()
                else -> fail(Reason.INVALID_JSON)
            }
        }

        private fun obj(depth: Int): Obj {
            depth(depth)
            expect('{')
            val fields = LinkedHashMap<String, Value>()
            whitespace()
            if (peek() == '}') { index++; return Obj(fields) }
            while (true) {
                if (peek() != '"') fail(Reason.INVALID_JSON)
                val key = string()
                if (fields.containsKey(key)) fail(Reason.INVALID_JSON)
                whitespace()
                expect(':')
                fields[key] = value(depth)
                whitespace()
                when (peek()) {
                    '}' -> { index++; return Obj(fields) }
                    ',' -> { index++; whitespace() }
                    else -> fail(Reason.INVALID_JSON)
                }
            }
        }

        private fun array(depth: Int): Arr {
            depth(depth)
            expect('[')
            val values = ArrayList<Value>()
            whitespace()
            if (peek() == ']') { index++; return Arr(values) }
            while (true) {
                values.add(value(depth))
                whitespace()
                when (peek()) {
                    ']' -> { index++; return Arr(values) }
                    ',' -> { index++; whitespace() }
                    else -> fail(Reason.INVALID_JSON)
                }
            }
        }

        private fun number(): Number {
            val begin = index
            if (peek() == '-') index++
            when (peek()) {
                '0' -> index++
                in '1'..'9' -> digits()
                else -> fail(Reason.INVALID_JSON)
            }
            if (peek() == '.') { index++; requireDigit(); digits() }
            if (peek() == 'e' || peek() == 'E') {
                index++
                if (peek() == '+' || peek() == '-') index++
                requireDigit(); digits()
            }
            val result = json.substring(begin, index).toDoubleOrNull() ?: fail(Reason.INVALID_NUMBER)
            if (!result.isFinite()) fail(Reason.INVALID_NUMBER)
            return Number(result)
        }

        private fun string(): String {
            expect('"')
            val output = StringBuilder()
            while (index < json.length) {
                val char = json[index++]
                when {
                    char == '"' -> return output.toString()
                    char == '\\' -> escape(output)
                    char < '\u0020' -> fail(Reason.INVALID_JSON)
                    char.isHighSurrogate() -> {
                        val low = peek() ?: fail(Reason.INVALID_UNICODE)
                        if (!low.isLowSurrogate()) fail(Reason.INVALID_UNICODE)
                        index++
                        output.append(char).append(low)
                    }
                    char.isLowSurrogate() -> fail(Reason.INVALID_UNICODE)
                    else -> output.append(char)
                }
            }
            fail(Reason.INVALID_JSON)
        }

        private fun escape(output: StringBuilder) {
            val char = peek() ?: fail(Reason.INVALID_JSON)
            index++
            when (char) {
                '"', '\\', '/' -> output.append(char)
                'b' -> output.append('\b')
                'f' -> output.append('\u000c')
                'n' -> output.append('\n')
                'r' -> output.append('\r')
                't' -> output.append('\t')
                'u' -> {
                    val first = hexChar()
                    when {
                        first.isHighSurrogate() -> {
                            if (peek() != '\\') fail(Reason.INVALID_UNICODE)
                            index++
                            if (peek() != 'u') fail(Reason.INVALID_UNICODE)
                            index++
                            val second = hexChar()
                            if (!second.isLowSurrogate()) fail(Reason.INVALID_UNICODE)
                            output.append(first).append(second)
                        }
                        first.isLowSurrogate() -> fail(Reason.INVALID_UNICODE)
                        else -> output.append(first)
                    }
                }
                else -> fail(Reason.INVALID_JSON)
            }
        }

        private fun hexChar(): Char {
            var result = 0
            repeat(4) {
                val char = peek() ?: fail(Reason.INVALID_JSON)
                val digit = when (char) {
                    in '0'..'9' -> char - '0'
                    in 'a'..'f' -> char - 'a' + 10
                    in 'A'..'F' -> char - 'A' + 10
                    else -> fail(Reason.INVALID_JSON)
                }
                index++
                result = result * 16 + digit
            }
            return result.toChar()
        }

        private fun literal(expected: String) { for (char in expected) expect(char) }
        private fun requireDigit() { if (peek() !in '0'..'9') fail(Reason.INVALID_JSON) }
        private fun digits() { while (peek() in '0'..'9') index++ }
        private fun whitespace() { while (peek() == ' ' || peek() == '\t' || peek() == '\n' || peek() == '\r') index++ }
        private fun peek(): Char? = json.getOrNull(index)
        private fun expect(char: Char) { if (peek() != char) fail(Reason.INVALID_JSON); index++ }
        private fun token() {
            if (tokens == 2048) fail(Reason.LIMIT_EXCEEDED)
            tokens++
        }
        private fun depth(depth: Int) { if (depth > 8) fail(Reason.LIMIT_EXCEEDED) }
        private fun fail(reason: Reason): Nothing = throw ParseFailure(reason)
        private fun <T> immutable(values: List<T>): List<T> = Collections.unmodifiableList(ArrayList(values))
    }
}
