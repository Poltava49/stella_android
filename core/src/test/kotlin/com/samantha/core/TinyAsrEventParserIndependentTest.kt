package com.samantha.core

import com.samantha.core.TinyAsrEventParser.Event
import com.samantha.core.TinyAsrEventParser.Word
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Independent S106/P106 wire fixtures. No native calls or implementation-derived oracle. */
class TinyAsrEventParserIndependentTest {
    @Test
    fun emptyArraysAreValidAndOwnedBytesAreWiped() {
        parsed("[]", emptyList())
        parsed("""[{"type":"commit","words":[]}]""", listOf(Event.Commit(emptyList())))
        parsed(
            """[{"type":"partial","open":[],"tail":[]}]""",
            listOf(Event.Partial(emptyList(), emptyList())),
        )
    }

    @Test
    fun preservesEventWordOrderTextAndExplicitJoin() {
        parsed(
            """[{"words":[{"end":1.0,"text":" СамАнТа! ","start":0},{"text":"мир","start":1,"end":2,"join":true}],"type":"commit"},{"type":"partial","tail":[{"text":"хвост","start":3,"end":4,"join":false}],"open":[{"text":"открыт","start":2,"end":3}]},{"p":0.6,"at":2.5,"type":"eou"}]""",
            listOf(
                Event.Commit(listOf(Word(" СамАнТа! ", 0.0, 1.0, false), Word("мир", 1.0, 2.0, true))),
                Event.Partial(listOf(Word("открыт", 2.0, 3.0, false)), listOf(Word("хвост", 3.0, 4.0, false))),
                Event.Eou(2.5, 0.6),
            ),
        )
    }

    @Test
    fun finiteTimestampsHaveNoInventedProbabilityOrNonnegativeRestriction() {
        parsed("""[{"type":"eou","at":2.5,"p":1},{"type":"eou","at":-3,"p":0}]""",
            listOf(Event.Eou(2.5, 1.0), Event.Eou(-3.0, 0.0)))
        parsed(commit(word("", "-2", "-1")), listOf(Event.Commit(listOf(Word("", -2.0, -1.0, false)))))
        for (probability in listOf("-0.01", "1.0001", "1e309", "null", "true", "\"0.5\"")) {
            rejected("""[{"type":"eou","at":2.5,"p":$probability}]""")
        }
        rejected("""[{"type":"eou","at":1e309,"p":0.6}]""")
        rejected(commit(word("a", "2", "1")))
        rejected(commit(word("a", "-1e309", "1")))
        rejected(commit(word("a", "0", "1e309")))
    }

    @Test
    fun exactRootEventAndWordSchemasRejectUnknownMissingAndWrongFields() {
        val invalid = listOf(
            "", "{}", "null", "true", "0", "\"text\"", "[null]", "[[]]", "[1]",
            """[{"type":"replace","words":[]}]""",
            """[{"type":"COMMIT","words":[]}]""", """[{"words":[]}]""",
            """[{"type":"commit"}]""", """[{"type":"commit","words":[],"extra":0}]""",
            """[{"type":"commit","words":null}]""", """[{"type":"commit","words":{}}]""",
            """[{"type":"commit","words":""}]""", """[{"type":"commit","words":[null]}]""",
            """[{"type":"commit","words":[{"start":0,"end":1}]}]""",
            """[{"type":"commit","words":[{"text":"x","end":1}]}]""",
            """[{"type":"commit","words":[{"text":"x","start":0}]}]""",
            """[{"type":"commit","words":[{"text":7,"start":0,"end":1}]}]""",
            """[{"type":"commit","words":[{"text":"x","start":"0","end":1}]}]""",
            """[{"type":"commit","words":[{"text":"x","start":0,"end":1,"extra":false}]}]""",
            """[{"type":"eou","at":1}]""", """[{"type":"eou","p":0.6}]""",
            """[{"type":"eou","at":1,"p":0.6,"words":[]}]""",
        )
        invalid.forEach(::rejected)
        listOf("null", "0", "\"true\"", "[]", "{}").forEach {
            rejected(commit("""{"text":"x","start":0,"end":1,"join":$it}"""))
        }
    }

    @Test
    fun partialRequiresBothWordArraysAndValidatesBothBranches() {
        listOf(
            """[{"type":"partial","open":[]}]""",
            """[{"type":"partial","tail":[]}]""",
            """[{"type":"partial","open":null,"tail":[]}]""",
            """[{"type":"partial","open":[],"tail":{}}]""",
            """[{"type":"partial","open":"","tail":[]}]""",
            """[{"type":"partial","open":[{"text":"x","start":2,"end":1}],"tail":[]}]""",
            """[{"type":"partial","open":[],"tail":[{"text":"x","start":0,"end":1,"join":null}]}]""",
        ).forEach(::rejected)
    }

    @Test
    fun duplicateDecodedKeysAreRejectedAtBothObjectLevels() {
        listOf(
            """[{"type":"commit","type":"commit","words":[]}]""",
            """[{"type":"commit","t\u0079pe":"commit","words":[]}]""",
            """[{"type":"commit","words":[],"words":[]}]""",
            commit("""{"text":"a","te\u0078t":"b","start":0,"end":1}"""),
            commit("""{"text":"a","start":0,"start":0,"end":1}"""),
            """[{"type":"partial","open":[],"tail":[],"tail":[]}]""",
            """[{"type":"eou","at":1,"p":0.5,"p":0.6}]""",
        ).forEach(::rejected)
    }

    @Test
    fun strictJsonRejectsTrailingTokensBadNumbersEscapesAndControlCharacters() {
        listOf(
            "[] true", "[][]", "[,]", "[", "[{}", "[{},]", "//comment\n[]",
            """[{"type":"eou","at":01,"p":0.5}]""",
            """[{"type":"eou","at":1.,"p":0.5}]""",
            """[{"type":"eou","at":1e,"p":0.5}]""",
            """[{"type":"eou","at":NaN,"p":0.5}]""",
            """[{"type":"eou","at":Infinity,"p":0.5}]""",
            commit("""{"text":"\q","start":0,"end":1}"""),
            commit("{\"text\":\"a\nb\",\"start\":0,\"end\":1}"),
        ).forEach(::rejected)
    }

    @Test
    fun supplementaryUnicodeAndEscapesAreDecodedWithoutTextNormalization() {
        val text = "я😀\n\t\"\\/"
        parsed(commit("""{"text":"\u044f\uD83D\uDE00\n\t\"\\\/","start":0,"end":1}"""),
            listOf(Event.Commit(listOf(Word(text, 0.0, 1.0, false)))))
        parsed(commit(word("😀")), listOf(Event.Commit(listOf(Word("😀", 0.0, 1.0, false)))))
        listOf("\\uD800", "\\uDC00", "\\uD800x", "\\uD800\\u0041").forEach {
            rejected(commit("""{"text":"$it","start":0,"end":1}"""))
        }
    }

    @Test
    fun malformedUtf8AnywhereRejectsWholeBatchAndWipesEveryByte() {
        val prefix = "[{\"type\":\"commit\",\"words\":[{\"text\":\"".toByteArray(Charsets.UTF_8)
        val suffix = "\",\"start\":0,\"end\":1}]}]".toByteArray(Charsets.UTF_8)
        val invalid = listOf(
            byteArrayOf(0xc0.toByte(), 0xaf.toByte()), byteArrayOf(0x80.toByte()),
            byteArrayOf(0xed.toByte(), 0xa0.toByte(), 0x80.toByte()),
            byteArrayOf(0xf4.toByte(), 0x90.toByte(), 0x80.toByte(), 0x80.toByte()),
            byteArrayOf(0xe2.toByte(), 0x82.toByte()),
        )
        invalid.forEach { rejected(prefix + it + suffix) }
        rejected("[]".toByteArray() + byteArrayOf(0x80.toByte()))
    }

    @Test
    fun inputByteLimitIsInclusiveAndIncludesJsonWhitespace() {
        parsed("[]" + " ".repeat(16_382), emptyList())
        rejected("[]" + " ".repeat(16_383))
        rejected(ByteArray(16_385) { 0x20 })
    }

    @Test
    fun eventCountLimitIncludesNeutralEvents() {
        val one = """{"type":"eou","at":2.5,"p":0.5}"""
        parsed(List(64) { one }.joinToString(",", "[", "]"), List(64) { Event.Eou(2.5, 0.5) })
        rejected(List(65) { one }.joinToString(",", "[", "]"))
    }

    @Test
    fun wordLimitIsSharedAcrossCommitOpenAndTailAndInclusive() {
        val w = word("")
        val prefix = List(128) { w }.joinToString(",")
        val open = List(64) { w }.joinToString(",")
        val tail = List(64) { w }.joinToString(",")
        val expected = Word("", 0.0, 1.0, false)
        val json = """[{"type":"commit","words":[$prefix]},{"type":"partial","open":[$open],"tail":[$tail]}]"""
        parsed(json, listOf(Event.Commit(List(128) { expected }), Event.Partial(List(64) { expected }, List(64) { expected })))
        rejected("""[{"type":"commit","words":[$prefix]},{"type":"partial","open":[$open],"tail":[$tail,$w]}]""")
        rejected(commit(List(257) { w }.joinToString(",")))
    }

    @Test
    fun decodedUtf8TextLimitIsInclusiveForAsciiCyrillicAndSupplementaryText() {
        listOf("a".repeat(4096), "я".repeat(2048), "😀".repeat(1024)).forEach { text ->
            parsed(commit(word(text)), listOf(Event.Commit(listOf(Word(text, 0.0, 1.0, false)))))
            rejected(commit(word(text + "a")))
        }
        // Escaped JSON is longer than decoded text; text budget counts decoded UTF8.
        val escaped = "\\u044f".repeat(683)
        parsed(commit("""{"text":"$escaped","start":0,"end":1}"""),
            listOf(Event.Commit(listOf(Word("я".repeat(683), 0.0, 1.0, false)))))
    }

    @Test
    fun textBudgetAggregatesAllEventsAndBothDiscardedPartialBranches() {
        val a = "a".repeat(2048)
        val b = "b".repeat(1024)
        val c = "c".repeat(1024)
        val json = """[{"type":"commit","words":[${word(a)}]},{"type":"partial","open":[${word(b)}],"tail":[${word(c)}]}]"""
        parsed(json, listOf(Event.Commit(listOf(Word(a, 0.0, 1.0, false))),
            Event.Partial(listOf(Word(b, 0.0, 1.0, false)), listOf(Word(c, 0.0, 1.0, false)))))
        rejected(json.replace(c, c + "x"))
        rejected(json.replace(b, b + "x"))
        rejected(json.replace(a, a + "x"))
    }

    @Test
    fun malformedLaterEventInvalidatesEarlierValidCandidateAndParserRecovers() {
        val candidate = """{"type":"commit","words":[${word("саманта")}]},{"type":"eou","at":1,"p":0.9}"""
        listOf(
            """{"type":"replace","words":[]}""",
            """{"type":"partial","open":[],"tail":[{"text":"bad","start":2,"end":1}]}""",
            """{"type":"eou","at":2,"p":1.1}""",
        ).forEach { rejected("[$candidate,$it]") }
        parsed("[$candidate]", listOf(Event.Commit(listOf(Word("саманта", 0.0, 1.0, false))), Event.Eou(1.0, 0.9)))
    }

    @Test
    fun malformedNestedOrManyValueShapesFailWithoutCreatingSchemaExceptions() {
        // Schema-valid nesting ends at word objects (depth4). These are rejection
        // fixtures, not a claim that depth8 or value-node2048 is independently reachable.
        for (depth in listOf(8, 9, 64)) rejected("[".repeat(depth) + "0" + "]".repeat(depth))
        rejected(List(2049) { "0" }.joinToString(",", "[", "]"))
    }

    @Test
    fun repeatedOwnedBufferAndFreshInputHaveNoSharedPoisonedState() {
        val owned = "[]".toByteArray()
        assertEquals(TinyAsrEventParser.Parsed(emptyList()), parse(owned))
        rejected(owned)
        parsed("[]", emptyList())
    }

    private fun word(text: String, start: String = "0", end: String = "1"): String =
        """{"text":"$text","start":$start,"end":$end}"""

    private fun commit(words: String): String = """[{"type":"commit","words":[$words]}]"""

    private fun parsed(json: String, events: List<Event>) {
        assertEquals(TinyAsrEventParser.Parsed(events), parse(json.toByteArray(Charsets.UTF_8)))
    }

    private fun rejected(json: String) = rejected(json.toByteArray(Charsets.UTF_8))

    private fun rejected(bytes: ByteArray) {
        assertTrue("Expected whole-batch rejection", parse(bytes) is TinyAsrEventParser.Rejected)
    }

    private fun parse(bytes: ByteArray): TinyAsrEventParser.Result = try {
        TinyAsrEventParser.parseAndWipe(bytes)
    } finally {
        assertTrue("All owned input bytes must be zero after every outcome", bytes.all { it == 0.toByte() })
    }
}
