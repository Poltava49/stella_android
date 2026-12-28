package com.samantha.assistant

import android.util.JsonReader
import android.util.JsonToken
import com.samantha.core.WebSearchController.Outcome
import com.samantha.core.WebSearchController.Code
import com.samantha.core.WebSearchResult
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

internal class WebSearchResponseParser {
    private class Limit : Exception()
    private class Invalid : Exception()
    private data class Obj(val fields: Map<String, Any?>)
    private object Primitive
    fun parse(bytes: ByteArray, check: () -> Unit = {}): Outcome {
        if (bytes.size > 1048576) return Outcome.Failure(Code.ResponseLimit)
        try {
            val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
            var quoted = false; var escaped = false; var unicodeDigits = 0
            for ((index, c) in text.withIndex()) {
                if (index % 4096 == 0) check()
                if (quoted) {
                    if (c.code < 0x20) throw Invalid()
                    if (unicodeDigits > 0) {
                        if (c !in '0'..'9' && c !in 'a'..'f' && c !in 'A'..'F') throw Invalid()
                        unicodeDigits--
                    } else if (escaped) {
                        when (c) {
                            '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> Unit
                            'u' -> unicodeDigits = 4
                            else -> throw Invalid()
                        }
                        escaped = false
                    } else if (c == '\\') escaped = true else if (c == '"') quoted = false
                } else if (c == '"') quoted = true
            }
            if (quoted || escaped || unicodeDigits != 0) throw Invalid()
            var tokens = 0
            fun token() { check(); if (++tokens > 4096) throw Limit() }
            fun string(value: String): String {
                if (value.length > 16384) throw Limit()
                var i = 0
                while (i < value.length) {
                    val c = value[i++]
                    if (c.isHighSurrogate()) { if (i == value.length || !value[i++].isLowSurrogate()) throw Invalid() }
                    else if (c.isLowSurrogate()) throw Invalid()
                }
                return value
            }
            val reader = JsonReader(StringReader(text)).apply { isLenient = false }
            fun read(depth: Int, context: String): Any? {
                token()
                return when (reader.peek()) {
                    JsonToken.BEGIN_OBJECT -> {
                        if (depth > 32) throw Limit()
                        reader.beginObject(); val fields = linkedMapOf<String, Any?>()
                        val known = when (context) { "root" -> setOf("type", "web"); "web" -> setOf("results"); "item" -> setOf("title", "url", "description"); else -> emptySet() }
                        while (reader.hasNext()) {
                            token(); val name = string(reader.nextName())
                            if (name in known && fields.containsKey(name)) throw Invalid()
                            val next = if (context == "root" && name == "web") "web" else if (context == "web" && name == "results") "results" else "unknown"
                            fields[name] = read(depth + 1, next)
                        }
                        token(); reader.endObject(); Obj(fields)
                    }
                    JsonToken.BEGIN_ARRAY -> {
                        if (depth > 32) throw Limit()
                        reader.beginArray(); val values = mutableListOf<Any?>()
                        while (reader.hasNext()) {
                            if (context == "results" && values.size == 20) throw Limit()
                            values.add(read(depth + 1, if (context == "results") "item" else "unknown"))
                        }
                        token(); reader.endArray(); values
                    }
                    JsonToken.STRING -> string(reader.nextString())
                    JsonToken.NULL -> { reader.nextNull(); null }
                    JsonToken.BOOLEAN -> { reader.nextBoolean(); Primitive }
                    JsonToken.NUMBER -> {
                        val number = reader.nextString()
                        if (!number.matches(Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?"))) throw Invalid()
                        Primitive
                    }
                    else -> throw Invalid()
                }
            }
            val root = read(1, "root") as? Obj ?: throw Invalid()
            if (reader.peek() != JsonToken.END_DOCUMENT || root.fields["type"] != "search") throw Invalid()
            check()
            val web = root.fields["web"] ?: return Outcome.Empty
            if (web !is Obj) throw Invalid()
            val raw = web.fields["results"] ?: return Outcome.Empty
            if (raw !is List<*>) throw Invalid()
            if (raw.isEmpty()) return Outcome.Empty
            val results = mutableListOf<WebSearchResult>(); val seen = hashSetOf<String>(); var skipped = 0
            for (item in raw) {
                check()
                val fields = (item as? Obj)?.fields
                val title = fields?.get("title") as? String; val url = fields?.get("url") as? String
                val description = fields?.get("description")
                val valid = if (title != null && url != null && (description == null || description is String)) WebSearchResult.validate(title, url, description as? String) else null
                if (valid == null || !seen.add(valid.url)) skipped++ else if (results.size < 5) results.add(valid)
            }
            return if (results.isEmpty()) Outcome.NoSafe else Outcome.Success(results, skipped)
        } catch (_: Limit) { return Outcome.Failure(Code.ResponseLimit) }
        catch (_: Invalid) { return Outcome.Failure(Code.InvalidResponse) }
        catch (_: java.nio.charset.CharacterCodingException) { return Outcome.Failure(Code.InvalidResponse) }
        catch (_: android.util.MalformedJsonException) { return Outcome.Failure(Code.InvalidResponse) }
        catch (_: IllegalStateException) { return Outcome.Failure(Code.InvalidResponse) }
        catch (_: java.io.EOFException) { return Outcome.Failure(Code.InvalidResponse) }
    }
}
