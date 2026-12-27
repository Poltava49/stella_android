package com.samantha.assistant

import android.content.ComponentCallbacks2
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class VoiceAdmissionTraceTest {
    private fun observed(body: (VoiceAdmissionTraceContext) -> Unit) {
        val context = requireNotNull(VoiceAdmissionTrace.arm(VoiceAdmissionCase.RECORDER_CONTRACT_TEST))
        try { body(context) } finally { VoiceAdmissionTrace.disarm(context) }
    }
    private fun review(context: VoiceAdmissionTraceContext, host: Int = -7) {
        VoiceAdmissionTrace.bindHost(context, host)
        VoiceAdmissionTrace.mark(context, VoiceAdmissionEvent.REVIEW_READY, VoiceAdmissionOrigin.TEST, host = host)
    }
    private fun cancel(context: VoiceAdmissionTraceContext, reason: VoiceAdmissionReason? = null, host: Int? = -7, current: Boolean? = true) {
        VoiceAdmissionTrace.mark(context, VoiceAdmissionEvent.CANCEL, VoiceAdmissionOrigin.LLM, reason = reason, host = host, current = current)
    }
    @Test fun debugOffDoesNotRetainOrEmit() {
        assertNull(VoiceAdmissionTrace.capture()); VoiceAdmissionTrace.mark(null, VoiceAdmissionEvent.CANCEL, VoiceAdmissionOrigin.TEST); assertNull(VoiceAdmissionTrace.capture())
    }
    @Test fun schemaRoundTripRejectsNonClosedRecords() {
        observed { c ->
            review(c)
            val line = VoiceAdmissionTraceAssertions.serialize(VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.SUCCESS).records.last())
            val valid = VoiceAdmissionTraceAssertions.validate(line)
            assertEquals(21, valid.length())
            val invalid = mutableListOf(line.replace("{", "{\"v\":1,"),
                line.replace("{", "{\"extra\":1,"), line + "{}", line.dropLast(1))
            for ((key, value) in listOf("v" to true, "gen" to 0, "seq" to -1, "ms" to 1.5,
                "pid" to 0, "host" to 2147483648L, "event" to "PRIVATE_PROMPT",
                "origin" to "OTHER", "stage" to "OTHER", "reason" to "OTHER",
                "trim" to 1001, "phase" to "OTHER", "status" to "OTHER", "result" to "OTHER",
                "current" to 1, "permissions" to "false", "dropped" to -1, "first_cancel_seq" to 0)) {
                invalid.add(org.json.JSONObject(line).put(key, value).toString() + "\n")
            }
            for (key in valid.keys().asSequence().toList()) {
                val missing = org.json.JSONObject(line)
                missing.remove(key)
                invalid.add(missing.toString() + "\n")
            }
            for (bad in invalid) {
                try { VoiceAdmissionTraceAssertions.validate(bad); fail("Invalid record accepted") }
                catch (_: Exception) {}
            }
        }
    }
    @Test fun recordAndGenerationBudgetsRemainBounded() {
        observed { c -> review(c); repeat(80) { cancel(c, VoiceAdmissionReason.OWNER_UNSUBSCRIBE) }; val s = VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.SUCCESS); val worst = s.records.last().copy(gen = Int.MAX_VALUE, seq = Int.MAX_VALUE, ms = Long.MAX_VALUE, pid = Int.MAX_VALUE, host = Int.MIN_VALUE, event = VoiceAdmissionEvent.NATIVE_CREATE, origin = VoiceAdmissionOrigin.VOICE_ACTIONS, stage = VoiceAdmissionStage.HANDLE_PUBLISHED, reason = VoiceAdmissionReason.OWNER_UNSUBSCRIBE, trim = 1000, phase = com.samantha.core.DictationPhase.WAITING_FOR_RELEASE, status = LocalLlmCoordinator.Status.INSTALLED, result = VoiceAdmissionResult.CANCELLED, current = false, submitted = false, cancelled = false, permissions = false, unlocked = false, dropped = Int.MAX_VALUE, first_cancel_seq = Int.MAX_VALUE); assertTrue(VoiceAdmissionTraceAssertions.serialize(worst).toByteArray().size <= 512); val lines = s.records.map(VoiceAdmissionTraceAssertions::serialize); assertTrue(lines.all { it.toByteArray().size <= 512 }); assertTrue(lines.sumOf { it.toByteArray().size } <= 32768); assertTrue(c.gen > 0) }
    }
    @Test fun firstPostReviewCancelSurvivesOrdinaryOverflow() {
        observed { c -> review(c); repeat(70) { VoiceAdmissionTrace.mark(c, VoiceAdmissionEvent.WORKER, VoiceAdmissionOrigin.LLM) }; cancel(c, VoiceAdmissionReason.DEADLINE); cancel(c, VoiceAdmissionReason.USER_CANCEL); val s = VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.SUCCESS); assertEquals(64, s.records.size); assertTrue(s.dropped > 0); val first = s.records.single { it.seq == s.records.last().first_cancel_seq }; assertEquals(VoiceAdmissionReason.DEADLINE, first.reason); assertEquals(VoiceAdmissionResult.UNKNOWN, s.records.last().result) }
    }
    @Test fun startupAndEmptyOwnerClearAreNotFirstCancel() {
        for (event in listOf(VoiceAdmissionEvent.CANCEL, VoiceAdmissionEvent.UI_CLEAR)) {
            for (host in listOf<Int?>(null, 8, -7)) for (current in listOf<Boolean?>(null, false, true)) {
                observed { c ->
                    VoiceAdmissionTrace.mark(c, event, VoiceAdmissionOrigin.VOICE_ACTIONS,
                        host = -7, current = true)
                    review(c)
                    VoiceAdmissionTrace.mark(c, event, VoiceAdmissionOrigin.VOICE_ACTIONS,
                        host = host, current = current)
                    val snapshot = VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.SUCCESS)
                    val first = snapshot.records.last().first_cancel_seq
                    if (host == -7 && current == true) {
                        assertNotNull(first)
                        val marker = snapshot.records.single { it.seq == first }
                        assertEquals(event, marker.event)
                        assertNull(marker.reason)
                    } else assertNull(first)
                    VoiceAdmissionTrace.mark(c, event, VoiceAdmissionOrigin.VOICE_ACTIONS,
                        host = -7, current = true)
                    assertEquals(snapshot, VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.CANCELLED))
                }
            }
        }
    }
    @Test fun snapshotIsImmutableAndFinishIsIdempotent() {
        observed { c -> review(c); val before = VoiceAdmissionTrace.snapshot(c); cancel(c); val first = VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.FAILED); val second = VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.SUCCESS); assertEquals(first, second); assertEquals(3, before.records.size); assertFalse(before.terminal); assertEquals(1, first.records.count { it.event == VoiceAdmissionEvent.TERMINAL }) }
    }
    @Test fun rearmAndStaleGenerationCannotContaminate() {
        var old: VoiceAdmissionTraceContext? = null; observed { c -> old = c; assertNull(VoiceAdmissionTrace.arm(VoiceAdmissionCase.RECORDER_CONTRACT_TEST)) }; observed { c -> review(c); cancel(requireNotNull(old)); val s = VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.SUCCESS); assertEquals(1, s.dropped); assertEquals(VoiceAdmissionResult.UNKNOWN, s.records.last().result); assertFalse(s.records.any { it.gen == old?.gen }) }
    }
    @Test fun hostBindingAndUnknownFieldsStayHonest() {
        observed { c -> review(c, Int.MIN_VALUE); cancel(c, host = null); cancel(c, host = 4); val prefix = VoiceAdmissionTrace.snapshot(c); assertNull(prefix.records.last().permissions); assertNull(VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.SUCCESS).records.last().first_cancel_seq) }; observed { c -> VoiceAdmissionTrace.bindHost(c, 1); VoiceAdmissionTrace.bindHost(c, 2); assertFalse(VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.SUCCESS).complete) }
    }
    @Test fun concurrentMarksKeepBoundedOrdering() {
        observed { c -> review(c); val start = CountDownLatch(1); val done = CountDownLatch(2); val threads = (1..2).map { Thread { try { check(start.await(2, TimeUnit.SECONDS)); repeat(20) { VoiceAdmissionTrace.mark(c, VoiceAdmissionEvent.WORKER, VoiceAdmissionOrigin.LLM) } } finally { done.countDown() } }.apply { start() } }; start.countDown(); assertTrue(done.await(5, TimeUnit.SECONDS)); threads.forEach { it.join(1000); assertFalse(it.isAlive) }; val s = VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.SUCCESS); assertEquals(s.records.size, s.records.map { it.seq }.toSet().size); assertEquals(s.records.map { it.seq }.sorted(), s.records.map { it.seq }) }
    }
    @Test fun ownMemoryOriginsKeepExistingGuards() {
        observed { c -> val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as SamanthaApplication; app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW - 1); val records = VoiceAdmissionTrace.snapshot(c).records; assertTrue(records.any { it.origin == VoiceAdmissionOrigin.APPLICATION && it.trim == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW - 1 }); assertFalse(records.any { it.event == VoiceAdmissionEvent.CANCEL }) }
    }
    @Test fun admissionOutcomesDoNotCreateAuthority() {
        observed { c -> for (result in listOf(VoiceAdmissionResult.REJECTED, VoiceAdmissionResult.ACCEPTED)) VoiceAdmissionTrace.mark(c, VoiceAdmissionEvent.ADMISSION, VoiceAdmissionOrigin.LLM, result = result); val records = VoiceAdmissionTrace.snapshot(c).records; assertEquals(listOf(VoiceAdmissionResult.REJECTED, VoiceAdmissionResult.ACCEPTED), records.filter { it.event == VoiceAdmissionEvent.ADMISSION }.map { it.result }); assertFalse(records.any { it.event == VoiceAdmissionEvent.NATIVE_CREATE }) }
    }
    @Test fun workerMilestonesSeparateVerifyAndCreate() {
        observed { c -> for (event in listOf(VoiceAdmissionEvent.WORKER, VoiceAdmissionEvent.VERIFY, VoiceAdmissionEvent.FACTORY, VoiceAdmissionEvent.CREATE, VoiceAdmissionEvent.NATIVE_CREATE)) VoiceAdmissionTrace.mark(c, event, VoiceAdmissionOrigin.LLM, stage = VoiceAdmissionStage.ENTER); assertEquals(VoiceAdmissionEvent.NATIVE_CREATE, VoiceAdmissionTrace.snapshot(c).records.last().event) }
    }
    @Test fun firstCauseSequencesDoNotInventRootCause() {
        for (reason in listOf(VoiceAdmissionReason.APP_TRIM, VoiceAdmissionReason.AUTHORIZATION, VoiceAdmissionReason.DEADLINE, VoiceAdmissionReason.OWNER_CLEAR, null)) observed { c -> review(c); cancel(c, reason); cancel(c, VoiceAdmissionReason.USER_CANCEL); val s = VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.CANCELLED); assertEquals(reason, s.records.single { it.seq == s.records.last().first_cancel_seq }.reason) }
    }
    @Test fun passiveFacadeDoesNotCallProductOrObservers() {
        val methods = VoiceAdmissionTrace::class.java.declaredMethods.filter { it.name == "mark" }; assertTrue(methods.isNotEmpty()); assertTrue(methods.all { method -> method.parameterTypes.none { it == String::class.java || Throwable::class.java.isAssignableFrom(it) || it.name.startsWith("kotlin.jvm.functions") } }); observed { c -> repeat(10) { VoiceAdmissionTrace.mark(c, VoiceAdmissionEvent.SEND, VoiceAdmissionOrigin.VOICE_ACTIONS, result = VoiceAdmissionResult.REJECTED) }; assertFalse(VoiceAdmissionTrace.snapshot(c).records.any { it.event == VoiceAdmissionEvent.WORKER }) }
    }
    @Test fun diagnosticFailureKeepsOriginalFailureAndDisarms() {
        val original = AssertionError("PRIVATE_BODY_SENTINEL")
        val exportFailure = IllegalStateException("PRIVATE_EXPORT_SENTINEL")
        var caught: Throwable? = null
        try {
            observed { c ->
                try { throw original }
                finally {
                    VoiceAdmissionTraceAssertions.finishAndEmit(c, VoiceAdmissionResult.FAILED, original) {
                        assertEquals(VoiceAdmissionResult.UNKNOWN, it.records.last().result)
                        throw exportFailure
                    }
                }
            }
        } catch (failure: Throwable) { caught = failure }
        assertSame(original, caught)
        assertSame(exportFailure, original.suppressed.single())
        assertNull(VoiceAdmissionTrace.capture())
        caught = null
        try {
            observed { c ->
                review(c)
                VoiceAdmissionTraceAssertions.finishAndEmit(c, VoiceAdmissionResult.SUCCESS) { throw exportFailure }
            }
        } catch (failure: Throwable) { caught = failure }
        assertSame(exportFailure, caught)
        assertNull(VoiceAdmissionTrace.capture())
        var exports = 0
        observed { c ->
            review(c)
            VoiceAdmissionTraceAssertions.finishAndEmit(c, VoiceAdmissionResult.SUCCESS) {
                exports++
                assertEquals(1, it.records.count { record -> record.event == VoiceAdmissionEvent.TERMINAL })
                assertEquals(VoiceAdmissionResult.SUCCESS, it.records.last().result)
            }
        }
        assertEquals(1, exports)
        assertNull(VoiceAdmissionTrace.capture())
    }
    @Test fun closedSerializationKeepsPrivateSentinelsOut() {
        observed { c -> review(c); val sentinel = "PRIVATE_PROMPT_PCM_PATH_TOKEN"; val snapshot = VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.SUCCESS); assertFalse(snapshot.toString().contains(sentinel)); val lines = snapshot.records.map(VoiceAdmissionTraceAssertions::serialize); assertTrue(lines.none { it.contains(sentinel) }); assertTrue(lines.all { VoiceAdmissionTraceAssertions.validate(it).length() == 21 }) }
    }
}
