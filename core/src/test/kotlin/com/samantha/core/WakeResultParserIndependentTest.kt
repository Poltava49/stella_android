package com.samantha.core

import java.lang.reflect.Modifier
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import com.samantha.core.WakeResultParser.Parsed
import com.samantha.core.WakeResultParser.Reason
import com.samantha.core.WakeResultParser.Rejected
import com.samantha.core.WakeResultParser.Result

/** P84v1.0 fixed independent oracles. No production constants or implementation consulted. */
class WakeResultParserIndependentTest {
    private fun textJson(rawContent: String) = "{\"text\":\"$rawContent\"}"
    private fun parsed(json: String, text: String) =
        assertEquals(Parsed(text), WakeResultParser.parse(json))
    private fun rejected(json: String, reason: Reason = Reason.INVALID_JSON) =
        assertEquals(Rejected(reason), WakeResultParser.parse(json))
    private fun zeroes(count: Int) = List(count) { "0" }.joinToString(",")
    private fun arrayRoot(count: Int) = "{\"text\":\"\",\"x\":[" + zeroes(count) + "]}"
    private fun nestedArrays(count: Int) = "[".repeat(count) + "0" + "]".repeat(count)
    private fun nestedObjects(count: Int) = "{\"k\":".repeat(count) + "0" + "}".repeat(count)
    private fun mixedContainers(count: Int): String {
        val opens = (0 until count).map { if (it % 2 == 0) "[" else "{\"k\":" }
        val closes = (0 until count).reversed().map { if (it % 2 == 0) "]" else "}" }
        return opens.joinToString("") + "0" + closes.joinToString("")
    }

    @Test fun f01ExactApiAndClosedResultsWithIndependentSequentialCalls() {
        assertEquals(
            setOf("INVALID_JSON", "INVALID_UNICODE", "LIMIT_EXCEEDED", "MISSING_TEXT", "INVALID_TEXT_TYPE"),
            Reason.values().map { it.name }.toSet(),
        )
        assertSame(WakeResultParser, WakeResultParser::class.java.getField("INSTANCE").get(null))
        val parse = WakeResultParser::class.java.getDeclaredMethod("parse", String::class.java)
        assertEquals(Result::class.java, parse.returnType)
        for ((type, name) in listOf(Parsed::class.java to "text", Rejected::class.java to "reason")) {
            assertEquals(
                listOf(name),
                type.declaredFields.filter { !it.isSynthetic && !Modifier.isStatic(it.modifiers) }.map { it.name },
            )
        }
        repeat(3) {
            parsed(textJson(" СамАнТа "), " СамАнТа ")
            rejected("!")
            rejected("{}", Reason.MISSING_TEXT)
            rejected("{\"text\":null}", Reason.INVALID_TEXT_TYPE)
            parsed(textJson(""), "")
        }
    }

    @Test fun f02ExactExtractionEscapesAndNoNormalization() {
        for (text in listOf("", " ", "саманта", " СамАнТа ", "é", "e\u0301")) parsed(textJson(text), text)
        parsed("{\"\\u0074ext\":\"a\"}", "a")
        parsed("{\"text\":\"z\",\"x\":[true,false,null,{},[],{\"n\":1e9999}]}", "z")
        parsed("{\"x\":[true,false,null,{},[],{\"n\":1e9999}],\"text\":\"z\"}", "z")
        parsed(textJson("\\\\\\\"\\/\\b\\f\\n\\r\\t"), "\\\"/\b\u000c\n\r\t")
        parsed(textJson("\\u00e9"), "é")
        parsed(textJson("\\u0065\\u0301"), "e\u0301")
        assertNotEquals(WakeResultParser.parse(textJson("é")), WakeResultParser.parse(textJson("e\u0301")))
    }

    @Test fun f03RawUnicodeScalarsSurrogatesAndPreflightBeforeGrammar() {
        for (text in listOf("\u007f", "\u0080", "\u07ff", "\u0800", "\ud7ff", "\ue000", "\uffff",
            "\ud800\udc00", "\udbff\udfff", "\ufdd0", "\ufeff")) parsed(textJson(text), text)
        for (bad in listOf("\ud800", "\udc00", "\ud800a", "\ud800\ud800", "\udc00\ud800")) {
            rejected(textJson(bad), Reason.INVALID_UNICODE)
            rejected(bad + "{}", Reason.INVALID_UNICODE)
            rejected("{}" + bad, Reason.INVALID_UNICODE)
            rejected("!prefix" + bad, Reason.INVALID_UNICODE)
        }
    }

    @Test fun f04LiteralUtf8ByteBoundariesWithoutProductionConstants() {
        parsed(textJson("a".repeat(4085)), "a".repeat(4085))
        rejected(textJson("a".repeat(4086)), Reason.LIMIT_EXCEEDED)
        parsed(textJson("я".repeat(2042) + "a"), "я".repeat(2042) + "a")
        rejected(textJson("я".repeat(2043)), Reason.LIMIT_EXCEEDED)
        val emoji = "\ud83d\ude00"
        parsed(textJson(emoji.repeat(1021) + "a"), emoji.repeat(1021) + "a")
        rejected(textJson(emoji.repeat(1021) + "aa"), Reason.LIMIT_EXCEEDED)
        parsed(textJson("\u0800".repeat(1361) + "aa"), "\u0800".repeat(1361) + "aa")
        rejected(textJson("\u0800".repeat(1361) + "aaa"), Reason.LIMIT_EXCEEDED)
        parsed(textJson("\\u0061".repeat(680) + "aaaaa"), "a".repeat(685))
        rejected(textJson("\\u0061".repeat(680) + "aaaaaa"), Reason.LIMIT_EXCEEDED)
        rejected(" ".repeat(4096))
        rejected(" ".repeat(4097), Reason.LIMIT_EXCEEDED)
        rejected(" ".repeat(4095) + emoji, Reason.LIMIT_EXCEEDED)
    }

    @Test fun f05AsciiNumberGrammarWithoutNumericConversion() {
        val valid = listOf("0", "-0", "1", "-1", "10", "0.0", "-0.01", "1e9", "1E+9", "1e-9", "1e9999", "-1.2E-9999")
        for (number in valid) {
            parsed("{\"text\":\"ok\",\"x\":$number}", "ok")
            parsed("{\"x\":[ $number , $number ],\"text\":\"ok\"}", "ok")
            parsed("{\"x\":$number \t\r\n,\"text\":\"ok\"}", "ok")
        }
        for (number in listOf("+1", "01", "-01", ".1", "1.", "1e", "1e+", "--1", "NaN", "Infinity", "-Infinity", "truex", "nullx")) {
            rejected("{\"text\":\"ok\",\"x\":$number}")
        }
        for (digit in listOf("\u0661", "\uff11")) {
            for (number in listOf(digit, "1$digit", "-$digit", "1.$digit", "1e$digit", "1e+$digit")) {
                rejected("{\"text\":\"ok\",\"x\":$number}")
            }
            parsed(textJson(digit), digit)
        }
    }

    @Test fun f06EveryWhitespaceControlAndMalformedRootOrDelimiter() {
        for (ws in listOf(" ", "\t", "\n", "\r", " \t\n\r")) {
            parsed(ws + "{" + ws + "\"text\"" + ws + ":" + ws + "\"a\"" + ws + "}" + ws, "a")
            parsed("{\"text\":\"a\",\"x\":[" + ws + "0" + ws + "," + ws + "1" + ws + "]}" + ws, "a")
        }
        for (code in 0..31) rejected(textJson(code.toChar().toString()))
        for (ws in listOf("\u00a0", "\u000b", "\u000c", "\u2028")) {
            rejected(ws + textJson("a"))
            rejected(textJson("a") + ws)
            rejected("{\"text\"$ws:\"a\"}")
        }
        parsed(textJson("\u00a0\u2028"), "\u00a0\u2028")
        rejected("\ufeff" + textJson("a"))
        val invalid = listOf("", " \t\r\n", "[]", "\"a\"", "0", "true", "null", "/*x*/{}", "//x\n{}",
            "{text:\"a\"}", "{'text':'a'}", "{\"text\" \"a\"}", "{\"text\":\"a\" \"x\":0}",
            "{\"text\":\"a\",,\"x\":0}", "{\"text\":\"a\",}", "{\"text\":\"a\",\"x\":[0,]}",
            "{\"text\":\"a\",\"x\":[,0]}", "{\"text\":\"a\",\"x\":[0,,1]}", "{\"text\":\"a\"]",
            "{\"text\":\"a", "{\"text\":\"a\"", "{\"text\":\"a\",\"x\":[", "{}{}", "{\"text\":\"a\"}x")
        for (json in invalid) rejected(json)
    }

    @Test fun f07SimpleEscapesAndEveryAsciiHexPositionIncludingNames() {
        for ((escape, decoded) in listOf("\\\"" to "\"", "\\\\" to "\\", "\\/" to "/", "\\b" to "\b",
            "\\f" to "\u000c", "\\n" to "\n", "\\r" to "\r", "\\t" to "\t")) {
            parsed(textJson(escape), decoded)
            parsed("{\"text\":\"ok\",\"x\":{\"$escape\":0}}", "ok")
        }
        for (position in 0..3) {
            for (digit in "0123456789abcdefABCDEF") {
                val hex = "0000".toCharArray().also { it[position] = digit }.concatToString()
                val escape = "\\u$hex"
                parsed(textJson(escape), hex.toInt(16).toChar().toString())
                parsed("{\"text\":\"ok\",\"x\":{\"$escape\":0}}", "ok")
            }
            for (digit in listOf('\u0661', '\uff11')) {
                val hex = "0000".toCharArray().also { it[position] = digit }.concatToString()
                rejected(textJson("\\u$hex"))
                rejected("{\"text\":\"ok\",\"x\":{\"\\u$hex\":0}}")
            }
        }
    }

    @Test fun f07EscapedSurrogatePairsAndExactMalformedSecondEscapePrecedence() {
        for ((escape, text) in listOf("\\uD83D\\uDE00" to "\ud83d\ude00", "\\uD800\\uDC00" to "\ud800\udc00",
            "\\uDBFF\\uDFFF" to "\udbff\udfff")) {
            parsed(textJson(escape), text)
            parsed("{\"text\":\"ok\",\"x\":{\"$escape\":0}}", "ok")
        }
        val unicodeErrors = listOf("\\uDC00", "\\uDFFF", "\\uD800", "\\uD800x", "\\uD800\\q",
            "\\uD800\\u0061", "\\uD800\\uD800", "\\uD800\\uFFFF")
        val jsonErrors = listOf("\\q", "\\U0000", "\\x00", "\\uZZZZ", "\\uD800\\uZZZZ")
        for (escape in unicodeErrors) {
            rejected(textJson(escape), Reason.INVALID_UNICODE)
            rejected("{\"text\":\"ok\",\"x\":{\"$escape\":0}}", Reason.INVALID_UNICODE)
        }
        for (escape in jsonErrors) {
            rejected(textJson(escape))
            rejected("{\"text\":\"ok\",\"x\":{\"$escape\":0}}")
        }
        rejected("{\"text\":\"\\uD800", Reason.INVALID_UNICODE)
        rejected("{\"text\":\"\\")
        for (hex in listOf("", "1", "12", "123")) {
            for (prefix in listOf("{\"text\":\"", "{\"text\":\"ok\",\"x\":{\"")) {
                rejected(prefix + "\\u" + hex)
                rejected(prefix + "\\uD800\\u" + hex)
            }
        }
    }

    @Test fun f08DuplicateDecodedNamesEveryObjectAndNonNormalization() {
        val emoji = "\ud83d\ude00"
        for (json in listOf("{\"text\":\"a\",\"\\u0074ext\":\"b\"}", "{\"text\":\"\",\"x\":{\"a\":0,\"\\u0061\":1}}",
            "{\"text\":\"ok\",\"x\":[{\"a\":0,\"\\u0061\":1}]}",
            "{\"text\":\"ok\",\"x\":{\"$emoji\":0,\"\\uD83D\\uDE00\":1}}", "{\"text\":\"ok\",\"\":0,\"\":1}")) rejected(json)
        parsed("{\"text\":\"ok\",\"x\":{\"é\":0,\"é\":1,\"a\":2,\"A\":3}}", "ok")
        parsed("{\"text\":\"ok\",\"x\":[{\"a\":0},{\"a\":1}]}", "ok")
        rejected("{\"Text\":\"a\"}", Reason.MISSING_TEXT)
        parsed("{\"text\":\"a\",\"Text\":\"b\"}", "a")
        // Duplicate comparison follows full NAME decode and precedes parsing its value.
        rejected("{\"text\":\"ok\",\"a\":0,\"a\":\"\\uDC00\"}")
        rejected("{\"text\":\"ok\",\"a\":0,\"a\\uDC00\":0}", Reason.INVALID_UNICODE)
        rejected("{\"text\":\"ok\",\"a\":0,\"a\\q\":0}")
    }

    @Test fun f09Exactly512TokensAnd513VersusMalformedBodyAndSeparator() {
        parsed(arrayRoot(505), "")
        rejected(arrayRoot(506), Reason.LIMIT_EXCEEDED)
        val prefix = "{\"text\":\"\",\"x\":[" + zeroes(507)
        rejected(prefix + ",\"\\q\"]}", Reason.LIMIT_EXCEEDED)
        rejected(prefix + "\"\\q\"]}")
        rejected(prefix + "]}", Reason.LIMIT_EXCEEDED)
        rejected(prefix + ":0]}")
        for (primitive in listOf("true", "false", "null", "\"s\"", "1e9999")) {
            parsed("{\"text\":\"\",\"x\":[" + zeroes(504) + ",$primitive]}", "")
        }
        for (container in listOf("[]", "{}")) {
            parsed("{\"text\":\"\",\"x\":[" + zeroes(503) + ",$container]}", "")
        }
        rejected("{\"text\":\"\",\"x\":[" + zeroes(506) + "],\"\\q\":0}", Reason.LIMIT_EXCEEDED)
        rejected("{\"text\":\"\",\"x\":[" + zeroes(505) + "],\"n\":\"\\q\"}", Reason.LIMIT_EXCEEDED)
    }

    @Test fun f10RootDepthOneWithArraysObjectsMixedPathsAndSiblings() {
        for (nested in listOf(::nestedArrays, ::nestedObjects, ::mixedContainers)) {
            parsed("{\"text\":\"\",\"x\":" + nested(15) + "}", "")
            rejected("{\"text\":\"\",\"x\":" + nested(16) + "}", Reason.LIMIT_EXCEEDED)
            parsed("{\"text\":\"\",\"x\":" + nested(15) + ",\"y\":" + nested(15) + "}", "")
        }
        rejected("{\"text\":\"\",\"x\":" + "[".repeat(16) + "\"\\q\"", Reason.LIMIT_EXCEEDED)
    }

    @Test fun f11FirstFailureRawPreflightAndDeferredSemanticErrors() {
        rejected("\ud800" + "a".repeat(5000), Reason.INVALID_UNICODE)
        rejected("a".repeat(4097) + "\ud800", Reason.LIMIT_EXCEEDED)
        rejected("a".repeat(4095) + "\ud800", Reason.INVALID_UNICODE)
        rejected("!not JSON\ud800", Reason.INVALID_UNICODE)
        rejected("{\"text\":1,\"x\":[}")
        rejected("{\"text\":1}x")
        rejected("{\"text\":1,\"x\":" + nestedArrays(16) + "}", Reason.LIMIT_EXCEEDED)
        rejected("{\"text\":1,\"x\":\"\\uDC00\"}", Reason.INVALID_UNICODE)
        rejected("{\"x\":{\"a\":0,\"a\":1}}")
        // Without text: BEGIN/END root2 + NAME1 + BEGIN/END array2 +508 primitives =513.
        rejected("{\"x\":[" + zeroes(508) + "]}", Reason.LIMIT_EXCEEDED)
        rejected("{\"x\":\"\ud800\"}", Reason.INVALID_UNICODE)
    }

    @Test fun f12MissingAndEveryNonStringTypeOnlyAfterValidWholeRoot() {
        rejected("{}", Reason.MISSING_TEXT)
        rejected("{\"x\":{\"text\":\"nested\"}}", Reason.MISSING_TEXT)
        val values = listOf("null", "true", "false", "0", "[]", "{}")
        for (value in values) {
            rejected("{\"text\":$value}", Reason.INVALID_TEXT_TYPE)
            rejected("{\"text\":$value}x")
            rejected("{\"text\":$value,\"x\":[}")
        }
        for (first in values + "\"a\"") {
            for (second in values + "\"b\"") rejected("{\"text\":$first,\"text\":$second}")
        }
        rejected("{\"text\":{\"a\":1,\"a\":2}}")
        rejected("{\"text\":" + nestedArrays(16) + "}", Reason.LIMIT_EXCEEDED)
        parsed(textJson(""), "")
        parsed(textJson("\ud83d\ude00"), "\ud83d\ude00")
        rejected("{\"text\":\"ok\",\"x\":[}")
    }

    @Test fun f13PrecreatedMegabyteInputsAndRejectedPrivacy() {
        val suffix = "a".repeat(2 * 1024 * 1024)
        rejected("a".repeat(4097) + suffix, Reason.LIMIT_EXCEEDED)
        rejected("\ud800" + suffix, Reason.INVALID_UNICODE)
        val marker = "SYNTHETIC_SECRET_P84_NOT_USER_DATA"
        val result = WakeResultParser.parse("{\"text\":null,\"$marker\":0}")
        assertEquals(Rejected(Reason.INVALID_TEXT_TYPE), result)
        assertFalse(result.toString().contains(marker))
        parsed(textJson("after"), "after")
    }

    @Test fun f13FourControlledWorkersWith64ExactMixedCallsEach() {
        val cases: List<Pair<String, Result>> = listOf(
            textJson(" СамАнТа ") to Parsed(" СамАнТа "),
            textJson("\\uD83D\\uDE00") to Parsed("\ud83d\ude00"),
            "{}" to Rejected(Reason.MISSING_TEXT),
            "{\"text\":null}" to Rejected(Reason.INVALID_TEXT_TYPE),
            "{\"text\":\"\\q\"}" to Rejected(Reason.INVALID_JSON),
            "!\ud800" to Rejected(Reason.INVALID_UNICODE),
            textJson("a".repeat(4086)) to Rejected(Reason.LIMIT_EXCEEDED),
            arrayRoot(505) to Parsed(""),
        )
        val ready = CountDownLatch(4)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(4)
        try {
            val futures = (0 until 4).map { worker ->
                pool.submit<List<Result>> {
                    ready.countDown()
                    check(start.await(10, TimeUnit.SECONDS)) { "controlled start timed out" }
                    (0 until 64).map { index -> WakeResultParser.parse(cases[(index + worker) % cases.size].first) }
                }
            }
            assertTrue("all four workers ready", ready.await(10, TimeUnit.SECONDS))
            start.countDown()
            futures.forEachIndexed { worker, future ->
                val actual = future.get(30, TimeUnit.SECONDS)
                assertEquals(64, actual.size)
                actual.forEachIndexed { index, result ->
                    assertEquals("worker=$worker call=$index", cases[(index + worker) % cases.size].second, result)
                }
            }
        } finally {
            start.countDown()
            pool.shutdownNow()
            assertTrue("workers stopped", pool.awaitTermination(10, TimeUnit.SECONDS))
        }
    }
}
