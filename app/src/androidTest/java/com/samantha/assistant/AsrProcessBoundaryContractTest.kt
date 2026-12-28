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
    @Test fun oneExitAndAbsoluteDeathDeadlineSurviveCleanupReentry() {
        val retirement = AsrProcessBoundaryRetirement()
        var sends = 0
        if (retirement.claimExit()) sends++
        // Simulate ACK timeout; the finally path must not issue another EXIT.
        if (retirement.claimExit()) sends++
        assertEquals(1, sends)
        assertEquals(5000L, retirement.deathWait(100, 5000))
        assertEquals(1L, retirement.deathWait(5099, 5000))
        assertThrows(IllegalArgumentException::class.java) { retirement.deathWait(5100, 5000) }
        assertThrows(IllegalArgumentException::class.java) { retirement.deathWait(6000, 5000) }
    }
    @Test fun exactAggregateByteBoundsAndOverflowAreClosed() {
        assertTrue(AsrProcessBoundaryEvidence.admits(0, 57343, 1, false))
        assertFalse(AsrProcessBoundaryEvidence.admits(0, 57344, 1, false))
        assertTrue(AsrProcessBoundaryEvidence.admits(31, 65535, 1, true))
        assertFalse(AsrProcessBoundaryEvidence.admits(31, 65536, 1, true))
        assertFalse(AsrProcessBoundaryEvidence.admits(32, 0, 1, true))
        assertFalse(AsrProcessBoundaryEvidence.admits(0, Int.MAX_VALUE, 3500, true))
    }
    @Test fun independentReplyParserRejectsMissingExtraTypesCountsAndIdentity() {
        fun message(): android.os.Message = android.os.Message.obtain(null, 1).apply {
            data = android.os.Bundle().apply {
                putInt("v", 1); putInt("status", 0); putInt("pid", 123); putInt("uid", 456)
                putString("process", AsrProcessBoundaryEvidence.PROCESS); putString("state", "FRESH")
                putInt("started", 0); putInt("returned", 0); putInt("completed", 0)
                putStringArrayList("texts", arrayListOf()); putBooleanArray("pcmWiped", booleanArrayOf())
                for (key in listOf("fixtureSha","pcmSha","manifestSha","configSha")) putString(key, null)
            }
        }
        assertEquals(0, AsrProcessBoundaryEvidence.reply(message(), 1).started)
        val mutations: List<(android.os.Message) -> Unit> = listOf(
            { it.what = 2 }, { it.data.remove("v") }, { it.data.putInt("extra", 1) },
            { it.data.putString("v", "1") }, { it.data.putBoolean("pid", true) },
            { it.data.putInt("pid", 0) }, { it.data.putString("process", "wrong") },
            { it.data.putString("state", "UNKNOWN") }, { it.data.putInt("status", 10) },
            { it.data.putInt("returned", 1) }, { it.data.putInt("completed", 1) },
            { it.data.putBooleanArray("pcmWiped", booleanArrayOf(true)) },
            { it.data.putStringArrayList("texts", arrayListOf("а")) },
            { it.data.putString("pcmSha", "bad") }, { it.data.putString("process", "x".repeat(40000)) })
        for (mutate in mutations) assertThrows(IllegalArgumentException::class.java) {
            val input = message(); mutate(input); AsrProcessBoundaryEvidence.reply(input, 1)
        }
    }
    @Test fun actualControllerGateRejectsLateStatusAndFaultBetweenLives() {
        val gate = AsrProcessBoundaryControllerGate()
        var binds = 0; var sends = 0; var owner = 0
        gate.admit { binds++ }
        gate.admit { owner = 1; sends++ }
        gate.receiveReply({ owner }, 1) { true }
        gate.observe { owner = 0 }
        gate.receiveReply({ owner }, 1) { error("Unowned reply must not be queued") }
        assertEquals("reply", gate.get())
        assertThrows(IllegalStateException::class.java) { gate.admit { owner = 2; sends++ } }
        assertThrows(IllegalStateException::class.java) { gate.admit { binds++ } }
        assertEquals(1, binds); assertEquals(1, sends)
        gate.fail("generation"); assertEquals("reply", gate.get())
        gate.admit(cleanup = true) { sends++ }
        for (reason in listOf("generation", "disconnect", "binding", "early-death", "request")) {
            val failed = AsrProcessBoundaryControllerGate()
            failed.observe { failed.fail(reason) }
            assertThrows(IllegalStateException::class.java) { failed.admit { binds++ } }
            assertThrows(IllegalStateException::class.java) { failed.admit { sends++ } }
            assertEquals(reason, failed.get())
        }
        assertEquals(1, binds); assertEquals(2, sends)
    }
    @Test fun duplicateBusyTimeoutAndCleanupUseActualSharedPolicies() {
        for (owner in listOf(0, 2)) {
            val gate = AsrProcessBoundaryControllerGate()
            var queued = 0
            gate.receiveReply({ owner }, 1) { queued++; true }
            assertEquals(0, queued); assertEquals("reply", gate.get())
        }
        val duplicate = AsrProcessBoundaryControllerGate()
        duplicate.receiveReply({ 1 }, 1) { false }; assertEquals("reply", duplicate.get())
        val timeout = AsrProcessBoundaryControllerGate()
        timeout.fail("request") // Actual request catch handles timeout or BUSY status.
        var exits = 0; var unbinds = 0; var ordinarySends = 0
        val retirement = AsrProcessBoundaryRetirement()
        repeat(2) {
            if (retirement.claimExit()) timeout.admit(cleanup = true) { exits++ }
            timeout.observe { retirement.unbind(true) { unbinds++ } }
        }
        assertThrows(IllegalStateException::class.java) { timeout.admit { ordinarySends++ } }
        assertEquals(1, exits); assertEquals(1, unbinds); assertEquals(0, ordinarySends)
        assertTrue(retirement.unbindAttempted); assertTrue(retirement.unbound)
        val throwing = AsrProcessBoundaryRetirement(); var attempts = 0
        throwing.unbind(false) { error("Not bound") }; assertFalse(throwing.unbindAttempted)
        assertThrows(IllegalStateException::class.java) { throwing.unbind(true) { attempts++; error("Controlled unbind failure") } }
        assertTrue(throwing.unbindAttempted); assertFalse(throwing.unbound)
        throwing.unbind(true) { attempts++ }
        assertEquals(1, attempts); assertFalse(throwing.unbound)
    }
}
