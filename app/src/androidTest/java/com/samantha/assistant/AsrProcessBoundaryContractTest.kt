package com.samantha.assistant

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Controlled vectors only; no service, decoder or native calls. */
@RunWith(AndroidJUnit4::class)
class AsrProcessBoundaryContractTest {
    @Test fun exactClassifierAndInvalidPrecedence() {
        fun vector(expected: String, vararg text: String) {
            assertEquals(expected, AsrProcessBoundaryEvidence.classify(text.toList(), true))
            assertEquals("INVALID", AsrProcessBoundaryEvidence.classify(text.toList(), false))
        }
        vector("PROCESS_BOUNDARY_EFFECT_OBSERVED", "а","б","а","а")
        vector("INCONCLUSIVE", "а","а","а","а")
        for (text in listOf(listOf("а","б","б","б"),listOf("а","а","б","б"),listOf("а","б","а","б"),listOf("а","б","б","а"),listOf("а","б","б","в"),listOf("а","а","а","б"))) vector("RESET_SUFFICIENCY_REJECTED", *text.toTypedArray())
        vector("PROCESS_BOUNDARY_EFFECT_OBSERVED", "й","и\u0306","й","й")
        vector("PROCESS_BOUNDARY_EFFECT_OBSERVED", " а ","а"," а "," а ")
        assertEquals("INVALID", AsrProcessBoundaryEvidence.classify(listOf("а","б"), true))
    }
    @Test fun sanityAndDeadlineBoundaries() {
        assertTrue(AsrProcessBoundaryEvidence.sane("а".repeat(4096)))
        for (text in listOf("", " ", "latin", "а".repeat(4097), "а\uD800")) assertFalse(AsrProcessBoundaryEvidence.sane(text))
        assertEquals(1L, AsrProcessBoundaryEvidence.waitBudget(109999, 5000, false))
        assertEquals(1L, AsrProcessBoundaryEvidence.waitBudget(119999, 5000, true))
        assertThrows(IllegalArgumentException::class.java) { AsrProcessBoundaryEvidence.waitBudget(110000, 5000, false) }
        assertThrows(IllegalArgumentException::class.java) { AsrProcessBoundaryEvidence.waitBudget(120000, 5000, true) }
    }
    @Test fun fullEncodedLineAndTerminalReserveLimits() {
        val lines = ArrayList<String>(); val trace = AsrProcessBoundaryEvidence { lines.add(it) }
        fun data(text: String) = mapOf("label" to "P", "index" to 1, "started" to 2, "returned" to 2, "completed" to 2, "text" to text, "sha" to AsrProcessBoundaryEvidence.sha(text), "pcmWiped" to true)
        trace.emit("decode", data("а"))
        val pad = 3500 - AsrProcessBoundaryEvidence.utf8(lines.single()).size
        trace.emit("decode", data("а" + "x".repeat(pad)))
        assertEquals(3500, AsrProcessBoundaryEvidence.utf8(lines.last()).size)
        assertThrows(IllegalArgumentException::class.java) { trace.emit("decode", data("а" + "x".repeat(pad + 1))) }
        assertEquals(2, lines.size)
        assertThrows(IllegalArgumentException::class.java) { trace.emit("decode", data("а") + ("extra" to 1)) }
        val reserve = AsrProcessBoundaryEvidence { }
        val error = mapOf("label" to null, "stage" to "gates", "category" to "other")
        repeat(29) { reserve.emit("error", error) }
        assertThrows(IllegalArgumentException::class.java) { reserve.emit("error", error) }
        repeat(3) { reserve.emit("error", error, true) }
        assertThrows(IllegalArgumentException::class.java) { reserve.emit("error", error, true) }
    }
}
