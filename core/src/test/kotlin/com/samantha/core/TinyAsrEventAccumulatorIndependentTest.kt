package com.samantha.core

import org.junit.Assert.*
import org.junit.Test

/** Wire vectors use the actual parser and accumulator. No native/model or publication authority. */
class TinyAsrEventAccumulatorIndependentTest {
    private fun wake() = TinyAsrEventAccumulator(TinyAsrEventAccumulator.Mode.WAKE)
    private fun dictation() = TinyAsrEventAccumulator(TinyAsrEventAccumulator.Mode.DICTATION)
    private fun word(text: String, join: Boolean = false): String =
        "{\"text\":\"${text.replace("\\", "\\\\").replace("\"", "\\\"")}\",\"start\":0,\"end\":1,\"join\":$join}"
    private fun commit(vararg words: String) = "{\"type\":\"commit\",\"words\":[${words.joinToString(",")}] }"
    private fun partial(open: String = "", tail: String = "") =
        "{\"type\":\"partial\",\"open\":[$open],\"tail\":[$tail]}"
    private fun eou(probability: String = "1") = "{\"type\":\"eou\",\"at\":1,\"p\":$probability}"
    private fun batch(vararg events: String) = "[${events.joinToString(",")}]"
    private fun apply(a: TinyAsrEventAccumulator, wire: String, finish: Boolean = false): TinyAsrEventAccumulator.Applied {
        val bytes = wire.toByteArray(Charsets.UTF_8)
        val result = if (finish) a.finish(bytes) else a.push(bytes)
        assertArrayEquals("The whole owned wire array is wiped", ByteArray(bytes.size), bytes)
        assertTrue("Expected Applied, got $result", result is TinyAsrEventAccumulator.Applied)
        return result as TinyAsrEventAccumulator.Applied
    }
    private fun flags(result: TinyAsrEventAccumulator.Applied, endpoint: Boolean, candidate: Boolean) {
        assertEquals(endpoint, result.completedEndpoint)
        assertEquals(candidate, result.exactCandidate)
    }
    private fun reject(a: TinyAsrEventAccumulator, wire: String, finish: Boolean = false) {
        val bytes = wire.toByteArray(Charsets.UTF_8)
        val result = if (finish) a.finish(bytes) else a.push(bytes)
        assertArrayEquals(ByteArray(bytes.size), bytes)
        assertTrue("Expected terminal Rejected, got $result", result is TinyAsrEventAccumulator.Rejected)
        assertEquals("", a.committedText())
    }

    @Test fun commitsDoNotEndpointAndPartialsCannotCreateOrReplaceCommittedText() {
        val a = wake()
        flags(apply(a, batch(partial(word("саманта"), word("саманта")))), false, false)
        assertEquals("", a.committedText())
        flags(apply(a, batch(commit(word("СамАнТа")))), false, false)
        assertEquals("СамАнТа", a.committedText())
        flags(apply(a, batch(partial(word("другое"), word("слово")))), false, false)
        assertEquals("СамАнТа", a.committedText())
        flags(apply(a, batch(eou())), true, true)
        assertEquals("", a.committedText())
        a.close()
    }

    @Test fun weakEouDoesNotResetKeywordOrPublishAndThresholdIsStrict() {
        for (weak in listOf("0", "0.5")) {
            val a = wake()
            flags(apply(a, batch(commit(word("саманта")), eou(weak))), false, false)
            assertEquals("саманта", a.committedText())
            flags(apply(a, batch(eou("0.5000001"))), true, true)
            a.close()
            val b = wake()
            flags(apply(b, batch(commit(word("саманта")), eou(weak))), false, false)
            flags(apply(b, batch(commit(word("пожалуйста")), eou())), true, false)
            b.close()
        }
    }

    @Test fun exactSingleCommittedWordAllowsOnlyFourApprovedSpellingsAfterTrimAndCase() {
        for (text in listOf("саманта", " СамАнТа ", "саманта.", "саманта!", "саманта?")) {
            val a = wake()
            flags(apply(a, batch(commit(word(text)), eou())), true, true)
            assertEquals("", a.committedText())
            a.close()
        }
    }

    @Test fun ellipsisFuzzySubstringTranslationAndOtherPunctuationAreNonmatches() {
        for (text in listOf("", "саманта...", "саманта…", "саманта,", "саманта!!", "саманта?!",
            "саманто", "суперсаманта", "саманта пожалуйста", "Samantha", "саманта .")) {
            val a = wake()
            flags(apply(a, batch(commit(word(text)), eou())), true, false)
            a.close()
        }
    }

    @Test fun emptyCommittedEntriesCountAsWordsEvenWhenJoinAddsNoDisplayText() {
        for (words in listOf(
            arrayOf(word("саманта"), word("", true)),
            arrayOf(word(""), word("саманта", true)),
            arrayOf(word("са"), word("манта", true)),
            arrayOf(word("саманта"), word("саманта", true)))) {
            val a = wake()
            flags(apply(a, batch(commit(*words), eou())), true, false)
            a.close()
        }
        val empty = wake()
        flags(apply(empty, batch(commit(), partial(), eou())), true, false)
        empty.close()
    }

    @Test fun dictationPreservesCasePunctuationJoinEmptyPartsAndEventOrderAcrossPushes() {
        val a = dictation()
        flags(apply(a, batch(commit(word("Привет"), word("", false), word(",", true)),
            partial(word("НЕ"), word("ВКЛЮЧАТЬ")), eou())), false, false)
        flags(apply(a, batch(commit(word("Саманта"), word("!", true)), eou("0.5"))), false, false)
        assertEquals("Привет, Саманта!", a.committedText())
        apply(a, batch(commit(word("Готово"))), finish = true)
        assertEquals("Привет, Саманта! Готово", a.committedText())
        a.close()
    }

    @Test fun finiteNonmonotonicAlignmentAcrossWordsDoesNotInventTimestampOrderingGuard() {
        val a = dictation()
        val later = "{\"text\":\"Сначала\",\"start\":9,\"end\":10}"
        val earlier = "{\"text\":\"потом\",\"start\":0,\"end\":1}"
        apply(a, batch(commit(later, earlier)))
        assertEquals("Сначала потом", a.committedText())
        a.close()
    }

    @Test fun everyStrongEndpointIsProcessedAndOneCandidateSurvivesEitherOrder() {
        val sequences = listOf(
            batch(commit(word("нет")), eou(), commit(word("саманта")), eou()),
            batch(commit(word("саманта")), eou(), commit(word("нет")), eou()),
            batch(commit(word("саманта")), eou(), commit(word("саманта!")), eou()))
        for (wire in sequences) {
            val a = wake()
            flags(apply(a, wire), true, true)
            assertEquals("", a.committedText())
            flags(apply(a, "[]"), false, false)
            flags(apply(a, batch(eou())), true, false)
            a.close()
        }
    }

    @Test fun unfinishedCommittedTailSurvivesCompletedEndpointButFlagsDoNotCarryOver() {
        val a = wake()
        flags(apply(a, batch(commit(word("нет")), eou(), commit(word("саманта")),
            partial(word("посторонний"), word("tail")))), true, false)
        assertEquals("саманта", a.committedText())
        flags(apply(a, "[]"), false, false)
        flags(apply(a, batch(eou())), true, true)
        flags(apply(a, "[]"), false, false)
        a.close()
    }

    @Test fun candidateEarlierInBatchCannotHideLaterMalformedUnknownOrReplaceEvent() {
        for (bad in listOf("{\"type\":\"partial\",\"open\":[],\"tail\":null}",
            "{\"type\":\"unknown\"}", "{\"type\":\"replace\",\"words\":[]}")) {
            val a = wake()
            reject(a, batch(commit(word("саманта")), eou(), bad))
            reject(a, batch(commit(word("саманта")), eou()))
        }
    }

    @Test fun candidateEarlierInValidWireCannotHideLaterAccumulatedSeparatorOverflow() {
        val a = wake()
        // 256 total words; decoded word text4094UTF8, but the post-endpoint phrase needs254 spaces.
        val tail = Array(255) { word("a".repeat(16)) }
        reject(a, batch(commit(word("саманта")), eou(), commit(*tail)))
        reject(a, batch(eou()))
    }

    @Test fun wakeAsciiExactly4096AcceptedAndPrefixPlusNewCommitOverflowIsTerminal() {
        val a = wake()
        apply(a, batch(commit(word("a".repeat(2048)))))
        apply(a, batch(commit(word("b".repeat(2048), true))))
        assertEquals("a".repeat(2048) + "b".repeat(2048), a.committedText())
        reject(a, batch(commit(word("x", true))))
        reject(a, batch(commit(word("саманта")), eou()))
    }

    @Test fun wakeUtf8BudgetIsIndependentOfShorterUtf16TextLength() {
        val a = wake()
        apply(a, batch(commit(word("я".repeat(1024)))))
        apply(a, batch(commit(word("я".repeat(1024), true))))
        assertEquals("я".repeat(2048), a.committedText())
        reject(a, batch(commit(word("я", true))))
        reject(a, "[]")
    }

    @Test fun dictationExactly4096Utf16AcrossBatchesAcceptedAnd4097CannotTruncateOrRetry() {
        val a = dictation()
        apply(a, batch(commit(word("a".repeat(2048)))))
        apply(a, batch(commit(word("b".repeat(2048), true))))
        assertEquals("a".repeat(2048) + "b".repeat(2048), a.committedText())
        reject(a, batch(commit(word("x", true))))
        reject(a, "[]", finish = true)
    }

    @Test fun dictationSupplementaryScalarsCountTwoUtf16UnitsAndPermitMoreThan4096TranscriptUtf8() {
        val a = dictation()
        val part = "\uD83D\uDE00".repeat(1024)
        apply(a, batch(commit(word(part))))
        apply(a, batch(commit(word(part, true))))
        assertEquals(part + part, a.committedText())
        assertEquals(4096, a.committedText().length)
        apply(a, "[]", finish = true)
        assertEquals(part + part, a.committedText())
        reject(a, "[]")
    }

    @Test fun separatorsCountTowardDictationUtf16Budget() {
        val a = dictation()
        apply(a, batch(commit(word("a".repeat(2048)))))
        apply(a, batch(commit(word("b".repeat(2047)))))
        assertEquals("a".repeat(2048) + " " + "b".repeat(2047), a.committedText())
        reject(a, batch(commit(word("x"))))
    }

    @Test fun finishCannotCreateWakeEndpointEvenWithStrongEouAndCommittedKeyword() {
        for (prefix in listOf(false, true)) {
            val a = wake()
            if (prefix) apply(a, batch(commit(word("саманта"))))
            val ending = if (prefix) batch(eou()) else batch(commit(word("саманта")), eou())
            flags(apply(a, ending, finish = true), false, false)
            reject(a, batch(eou()))
            reject(a, ending, finish = true)
        }
    }

    @Test fun dictationWeakFinishKeepsFinalCommitsAsOneShotManualDraft() {
        val a = dictation()
        apply(a, batch(commit(word("Сохрани")), partial(word("не"), word("публиковать"))))
        flags(apply(a, batch(commit(word("заметку")), eou("0.25")), finish = true), false, false)
        assertEquals("Сохрани заметку", a.committedText())
        reject(a, batch(commit(word("повтор"))), finish = true)
        reject(a, batch(commit(word("late"))))
    }

    @Test fun emptyFinishIsNoSpeechAndMalformedFinishClearsEarlierCommittedDraft() {
        val empty = dictation()
        apply(empty, batch(partial(word("саманта")), eou("0.5")), finish = true)
        assertEquals("", empty.committedText())
        empty.close()
        val a = dictation()
        apply(a, batch(commit(word("До ошибки"))))
        reject(a, "[{\"type\":\"partial\",\"open\":[],\"tail\":false}]", finish = true)
        reject(a, "[]", finish = true)
    }

    @Test fun malformedLaterPushClearsPriorPrefixAndNeverResumes() {
        val a = dictation()
        apply(a, batch(commit(word("Ранее"))))
        reject(a, "[{\"type\":\"eou\",\"at\":1,\"p\":1.1}]")
        reject(a, batch(commit(word("позже"))))
    }

    @Test fun closeIsTerminalIdempotentAndLateArraysAreWipedWithoutStaleCandidate() {
        val a = wake()
        flags(apply(a, batch(commit(word("саманта")), eou(), commit(word("новое")))), true, true)
        a.close(); a.close()
        assertEquals("", a.committedText())
        reject(a, batch(commit(word("саманта")), eou()))
        reject(a, batch(commit(word("саманта")), eou()), finish = true)
    }
}
