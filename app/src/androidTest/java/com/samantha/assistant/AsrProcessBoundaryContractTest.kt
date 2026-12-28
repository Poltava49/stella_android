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
    @Test fun serviceAdmissionPureVectorsAndRetirement() {
        fun request(op: Int = 1, uid: Int = 123, reply: Boolean = true, arg1: Int = 0,
            arg2: Int = 0, obj: Boolean = false, empty: Boolean = true) =
            AsrProcessBoundaryProtocol.requestStatus(op, uid, 123, reply, arg1, arg2, obj, empty)
        assertEquals(0, request()); assertEquals(2, request(uid = -1)); assertEquals(2, request(uid = 124))
        for (op in listOf(0, 5, Int.MAX_VALUE)) assertEquals(1, request(op = op))
        assertEquals(1, request(reply = false)); assertEquals(1, request(arg1 = 1))
        assertEquals(1, request(arg2 = 1)); assertEquals(1, request(obj = true)); assertEquals(1, request(empty = false))
        assertTrue(AsrProcessBoundaryProtocol.withinParcelLimit(65536))
        assertFalse(AsrProcessBoundaryProtocol.withinParcelLimit(65537))
        assertFalse(AsrProcessBoundaryProtocol.withinParcelLimit(-1))
        val admission = AsrProcessBoundaryAdmission()
        assertFalse(admission.canDecode()); assertEquals(1, admission.admitMode(1))
        assertEquals(0, admission.admitMode(2)); assertEquals(3, admission.admitMode(3))
        assertTrue(admission.beginDecodeEntry()); admission.enteredDecode()
        assertTrue(admission.retire()); assertFalse(admission.retire())
        admission.complete(true); assertEquals("CLOSING", admission.state)
        assertFalse(admission.canDecode()); assertFalse(admission.beginDecodeEntry())
        assertEquals(4, admission.admitMode(2))
        for (success in listOf(true, false)) {
            val complete = AsrProcessBoundaryAdmission()
            assertEquals(0, complete.admitMode(3)); complete.complete(success)
            assertEquals(if (success) "COMPLETE" else "FAILED", complete.state)
            assertEquals(4, complete.admitMode(2)); assertFalse(complete.canDecode())
        }
    }
}
