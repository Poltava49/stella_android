package com.samantha.assistant

import org.junit.Assert.*
import org.junit.Test

/** Pure frozen oracle vectors; no Context, installer, bridge, model or output-derived gold. */
class TinyAsrFunctionalScoringIndependentTest {
    @Test
    fun allHumanReferencesMatchFrozenHashesTokensAndDenominators() {
        assertEquals(listOf("2748271454336404184", "14610734559188726108", "17803055845019276075"),
            TinyAsrFunctionalScorer.fixtures.map { it.id })
        assertEquals(listOf(13, 14, 17), TinyAsrFunctionalScorer.fixtures.map {
            TinyAsrFunctionalScorer.checkedReference(it).size
        })
        assertEquals(44, TinyAsrFunctionalScorer.fixtures.sumOf { it.referenceWords })
        assertEquals(380160, TinyAsrFunctionalScorer.fixtures.sumOf { it.samples })
    }

    @Test
    fun onlyStandaloneTwentyIsConvertedBeforePunctuationWithNoSecondPass() {
        assertEquals(listOf("двадцать", "двадцать", "20", "0", "020", "20", "й", "20", "20"),
            TinyAsrFunctionalScorer.normalize("20, «20» 20.0 020 20-й 20/20"))
        assertEquals(listOf("двадцать", "двадцать", "21", "120", "２０"),
            TinyAsrFunctionalScorer.normalize("20\u00a0(20) 21 120 ２０"))
    }

    @Test
    fun nfcRootCaseUnicodePunctuationAndWhitespaceDoNotFoldDistinctWords() {
        assertEquals(listOf("й", "ёлка", "е", "ё", "слово", "другое"),
            TinyAsrFunctionalScorer.normalize("И\u0306\u00a0 ЁЛКА — е,ё\t«слово»\u2003другое"))
        assertEquals(listOf("①", "ﬁ", "е", "ё"), TinyAsrFunctionalScorer.normalize("① ﬁ е ё"))
    }

    @Test
    fun wordDistanceCountsInsertionsDeletionsSubstitutionsAndEmptyHypothesis() {
        val scorer = TinyAsrFunctionalScorer
        assertEquals(0, scorer.distance(listOf("а", "б"), listOf("а", "б")))
        assertEquals(1, scorer.distance(listOf("а", "б"), listOf("а", "в")))
        assertEquals(1, scorer.distance(listOf("а", "б"), listOf("а", "и", "б")))
        assertEquals(1, scorer.distance(listOf("а", "б"), listOf("б")))
        assertEquals(2, scorer.distance(listOf("а", "б"), emptyList()))
    }

    @Test
    fun exactIntegerClipBoundariesAreFourFourFiveWithoutRoundedPercent() {
        for ((fixture, maximum) in TinyAsrFunctionalScorer.fixtures.zip(listOf(4, 4, 5))) {
            fun altered(count: Int) = fixture.expectedTokens.mapIndexed { index, text ->
                if (index < count) "ошибка" else text
            }.joinToString(" ")
            val exact = TinyAsrFunctionalScorer.score(fixture, altered(maximum))
            assertEquals(maximum, exact.edits)
            assertTrue(exact.clipPassed)
            val excess = TinyAsrFunctionalScorer.score(fixture, altered(maximum + 1))
            assertEquals(maximum + 1, excess.edits)
            assertFalse(excess.clipPassed)
        }
        assertTrue(8 * 100 <= 44 * 20)
        assertFalse(9 * 100 <= 44 * 20)
    }

    @Test
    fun emptyOversizeAndNonRussianOutputNeverPassOrReduceDenominator() {
        val fixture = TinyAsrFunctionalScorer.fixtures.first()
        for (text in listOf("", "  ", "...", "hello", "і", "я".repeat(4097))) {
            val score = TinyAsrFunctionalScorer.score(fixture, text)
            assertEquals(13, score.referenceTokens.size)
            assertFalse(score.validRussian)
            assertFalse(score.clipPassed)
        }
        assertTrue(TinyAsrFunctionalScorer.score(fixture, "я").validRussian)
        assertFalse(TinyAsrFunctionalScorer.score(fixture, "я").clipPassed)
    }
}
