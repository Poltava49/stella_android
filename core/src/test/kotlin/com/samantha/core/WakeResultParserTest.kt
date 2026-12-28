package com.samantha.core

import com.samantha.core.WakeResultParser.Parsed
import com.samantha.core.WakeResultParser.Reason
import com.samantha.core.WakeResultParser.Rejected
import org.junit.Assert.assertEquals
import org.junit.Test

class WakeResultParserTest {
    @Test fun preservesDecodedRootTextWithoutNormalization() {
        assertEquals(Parsed(" СамАнТа "), parse("""{"text":" СамАнТа ","x":[true,false,null,{},[],{"n":1e9999}]}"""))
        assertEquals(Parsed("a"), parse("""{"\u0074ext":"a"}"""))
        assertEquals(Parsed(""), parse("""{"text":""}"""))
        assertEquals(Parsed("é"), parse("""{"text":"é"}"""))
        assertEquals(Parsed("e\u0301"), parse("""{"text":"e\u0301"}"""))
    }

    @Test fun decodesSimpleEscapesAndSupplementaryScalars() {
        assertEquals(Parsed("\\\"/\b\u000C\n\r\t"), parse("""{"text":"\\\"\/\b\f\n\r\t"}"""))
        assertEquals(Parsed("\uD83D\uDE00"), parse("""{"text":"\uD83D\uDE00"}"""))
        assertEquals(Parsed("\uD800\uDC00\uDBFF\uDFFF"), parse("""{"text":"\uD800\uDC00\uDBFF\uDFFF"}"""))
        assertEquals(Parsed("\uFFFF\uFEFF"), parse("""{"text":"\uFFFF\uFEFF"}"""))
    }

    @Test fun rejectsDuplicateDecodedNamesAtEveryDepth() {
        for (json in listOf(
            """{"text":"a","\u0074ext":"b"}""",
            """{"text":"","x":{"a":0,"\u0061":1}}""",
            """{"text":"","x":[{"":1,"":2}]}""",
            """{"text":{"a":0,"a":1}}""",
        )) reject(Reason.INVALID_JSON, json)
        assertEquals(Parsed("ok"), parse("""{"text":"ok","x":[{"a":0},{"a":1}],"A":0,"a":1}"""))
    }

    @Test fun defersMissingAndWrongTypeUntilWholeJsonIsValid() {
        reject(Reason.MISSING_TEXT, "{}")
        reject(Reason.MISSING_TEXT, """{"x":{"text":"nested"}}""")
        for (value in listOf("null", "false", "true", "0", "[]", "{}")) {
            reject(Reason.INVALID_TEXT_TYPE, """{"text":$value}""")
        }
        reject(Reason.INVALID_JSON, """{"text":1}x""")
        reject(Reason.INVALID_JSON, """{"text":1,"x":[}""")
        reject(Reason.INVALID_UNICODE, """{"text":1,"x":"\uDC00"}""")
    }

    @Test fun enforcesExactUtf8SourceBudgetIncludingTextualEscapes() {
        assertEquals(Parsed("a".repeat(4085)), parse(text("a".repeat(4085))))
        reject(Reason.LIMIT_EXCEEDED, text("a".repeat(4086)))
        assertEquals(Parsed("я".repeat(2042) + "a"), parse(text("я".repeat(2042) + "a")))
        reject(Reason.LIMIT_EXCEEDED, text("я".repeat(2043)))
        val emoji = "\uD83D\uDE00".repeat(1021)
        assertEquals(Parsed(emoji + "a"), parse(text(emoji + "a")))
        reject(Reason.LIMIT_EXCEEDED, text(emoji + "aa"))
        assertEquals(Parsed("a".repeat(685)), parse(text("\\u0061".repeat(680) + "aaaaa")))
        reject(Reason.LIMIT_EXCEEDED, text("\\u0061".repeat(680) + "aaaaaa"))
    }

    @Test fun stopsPreflightAtFirstInvalidScalarOrOverflow() {
        reject(Reason.INVALID_UNICODE, "\uD800" + "a".repeat(100_000))
        reject(Reason.LIMIT_EXCEEDED, "a".repeat(4097) + "\uD800")
        reject(Reason.INVALID_UNICODE, "a".repeat(4095) + "\uD800")
        reject(Reason.LIMIT_EXCEEDED, "a".repeat(4095) + "\uD800\uDC00")
        reject(Reason.INVALID_UNICODE, "!\uDC00")
        reject(Reason.INVALID_UNICODE, text("\uD800a"))
        reject(Reason.INVALID_JSON, " ".repeat(4096))
        reject(Reason.LIMIT_EXCEEDED, " ".repeat(4097))
    }

    @Test fun countsSemanticTokensAndChecksGrammarBeforeCharging() {
        assertEquals(Parsed(""), parse(array(505)))
        reject(Reason.LIMIT_EXCEEDED, array(506))
        val prefix = """{"text":"","x":[""" + List(507) { "0" }.joinToString(",")
        reject(Reason.LIMIT_EXCEEDED, prefix + """, "\q"]}""")
        reject(Reason.INVALID_JSON, prefix + """"\q"]}""")
        reject(Reason.LIMIT_EXCEEDED, prefix + "]}")
        reject(Reason.INVALID_JSON, prefix + ":0]}")
    }

    @Test fun boundsEachContainerPathAtDepthSixteen() {
        val prefix = """{"text":"","x":"""
        assertEquals(Parsed(""), parse(prefix + "[".repeat(15) + "0" + "]".repeat(15) + "}"))
        reject(Reason.LIMIT_EXCEEDED, prefix + "[".repeat(16) + "0" + "]".repeat(16) + "}")
        assertEquals(Parsed(""), parse(prefix + """{"k":""".repeat(15) + "0" + "}".repeat(16)))
        reject(Reason.LIMIT_EXCEEDED, prefix + """{"k":""".repeat(16) + "0" + "}".repeat(17))
    }

    @Test fun acceptsOnlyAsciiJsonNumberGrammarWithoutNumericConversion() {
        for (number in listOf("0", "-0", "10", "-1", "0.0", "-0.01", "1e9", "1E+9", "1e-9", "1e9999", "-1.2E-9999")) {
            assertEquals(Parsed("ok"), parse("""{"x":$number,"text":"ok"}"""))
        }
        for (number in listOf("+1", "01", "-01", ".1", "1.", "1e", "1e+", "--1", "NaN", "Infinity", "-Infinity", "١", "1١", "-١", "0.١", "1e١")) {
            reject(Reason.INVALID_JSON, """{"text":"ok","x":$number}""")
        }
    }

    @Test fun distinguishesEscapedUnicodeFromMalformedEscapeSyntax() {
        for (value in listOf("\\uD800", "\\uDC00", "\\uD800x", "\\uD800\\q", "\\uD800\\u0061")) {
            reject(Reason.INVALID_UNICODE, text(value))
        }
        for (value in listOf("\\q", "\\U0000", "\\x00", "\\uZZZZ", "\\uD800\\uZZZZ", "\\uD800\\u12", "\\u١000")) {
            reject(Reason.INVALID_JSON, text(value))
        }
        reject(Reason.INVALID_JSON, """{"text":"\uD800\u12""")
        reject(Reason.INVALID_UNICODE, """{"text":"\uD800""")
    }

    @Test fun acceptsOnlyJsonWhitespaceAndRejectsEveryRawControlInStrings() {
        assertEquals(Parsed("a"), parse(" \t\n\r { \t\"text\" \n: \r\"a\" } \t\n\r"))
        for (control in 0..31) reject(Reason.INVALID_JSON, text(control.toChar().toString()))
        for (char in listOf('\u00A0', '\u000B', '\u000C', '\u2028', '\uFEFF')) {
            reject(Reason.INVALID_JSON, char + text("a"))
        }
        assertEquals(Parsed("\u00A0\u2028"), parse(text("\u00A0\u2028")))
    }

    @Test fun rejectsInvalidRootsDelimitersTailsAndUnterminatedValues() {
        for (json in listOf("", " ", "[]", "\"a\"", "0", "true", "null", "/*x*/{}", "{'text':'a'}", "{text:0}",
            """{"text" "a"}""", """{"text":"a",}""", """{"text":"a","x":[0,]}""", """{"text":"a","x":[0,,1]}""",
            """{"text":"a"}{}""", """{"text":"a","x":truex}""", """{"text":"a","x":nullx}""",
            "{", """{"text":"a""", """{"text":"a","x":[""", """{"text":"a\""")) {
            reject(Reason.INVALID_JSON, json)
        }
    }

    private fun text(body: String) = "{\"text\":\"$body\"}"
    private fun array(size: Int) = """{"text":"","x":[""" + List(size) { "0" }.joinToString(",") + "]}"
    private fun parse(json: String) = WakeResultParser.parse(json)
    private fun reject(reason: Reason, json: String) = assertEquals(Rejected(reason), parse(json))
}
