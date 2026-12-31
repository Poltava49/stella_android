package com.samantha.assistant

import android.os.Handler
import android.os.HandlerThread
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.samantha.core.InferenceKind
import com.samantha.core.InferenceOwnership
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** S106/P106 controlled FFI boundary only; no JNI, models, audio, or global owners. */
@RunWith(AndroidJUnit4::class)
class TinyAsrWakeDriverIndependentTest {
    private val canonical = """{"text":"саманта"}"""
    private val neutral = """{"text":""}"""

    @Test
    fun literalPairPathsRateOffsetCountAndPcmOwnershipArePreserved() {
        val f = Fixture()
        assertEquals(listOf("load", "new"), f.calls.order)
        assertEquals(File(f.directory, "asr.tzf"), f.calls.asr)
        assertEquals(File(f.directory, "vad.onnx"), f.calls.vad)
        val pcm = ByteArray(3202) { (it % 127 + 1).toByte() }
        val before = pcm.copyOf()
        f.calls.enqueue("[]")
        assertFalse(f.driver.accept(f.session, pcm, 3200))
        assertSame(pcm, f.calls.pcm)
        assertEquals(0, f.calls.offset)
        assertEquals(3200, f.calls.count)
        assertArrayEquals(before, pcm)
        assertEquals(neutral, f.driver.result(f.session))
        f.close()
        assertEquals(listOf("load", "new", "push", "sessionFree", "modelsFree"), f.calls.order)
        assertEquals(0, f.calls.finishes)
    }

    @Test
    fun invalidBoundsAndSampleRatesDoNotReachCalls() {
        for (rate in listOf(0f, 8000f, 16001f, Float.NaN, Float.POSITIVE_INFINITY)) {
            val calls = FakeCalls()
            val driver = TinyAsrWakeDriver(calls)
            val model = driver.createModel(File("/verified-pair"))
            denied { driver.createRecognizer(model, rate) }
            assertEquals(listOf("load"), calls.order)
            driver.closeModel(model)
        }
        val invalidInputs = listOf(
            ByteArray(3202) to Int.MIN_VALUE, ByteArray(3202) to -2,
            ByteArray(3202) to 0, ByteArray(3202) to 1, ByteArray(3202) to 3,
            ByteArray(3202) to 3201, ByteArray(3202) to 3202,
            ByteArray(3202) to Int.MAX_VALUE, ByteArray(2) to 4,
        )
        for ((pcm, count) in invalidInputs) {
            val f = Fixture()
            denied { f.driver.accept(f.session, pcm, count) }
            denied { f.driver.result(f.session) }
            assertEquals(listOf("load", "new"), f.calls.order)
            f.close()
        }
        // Valid lower boundary is a separate live session, never recovery after failure.
        val valid = Fixture()
        assertFalse(valid.push("[]"))
        assertEquals(2, valid.calls.count)
        assertEquals(neutral, valid.driver.result(valid.session))
        valid.assertWiped()
        valid.close()
    }

    @Test
    fun foreignOpaqueHandlesAndOtherIssuerAreRejectedBeforeFfi() {
        val a = Fixture()
        val b = Fixture()
        val before = a.calls.order.toList()
        denied { a.driver.createRecognizer(b.model, 16000f) }
        denied { a.driver.createRecognizer(object : WakeNativeDriver.ModelHandle {}, 16000f) }
        denied { a.driver.accept(b.session, byteArrayOf(1, 2), 2) }
        denied { a.driver.result(b.session) }
        denied { a.driver.closeRecognizer(b.session) }
        denied { a.driver.closeModel(b.model) }
        denied { a.driver.closeRecognizer(object : WakeNativeDriver.RecognizerHandle {}) }
        assertEquals(before, a.calls.order)
        a.close()
        b.close()
    }

    @Test
    fun everyHandleMethodRequiresCreatingThreadEvenAfterClose() {
        val f = Fixture()
        val before = f.calls.order.toList()
        wrongThread { f.driver.createRecognizer(f.model, 16000f) }
        wrongThread { f.driver.accept(f.session, byteArrayOf(1, 2), 2) }
        wrongThread { f.driver.result(f.session) }
        wrongThread { f.driver.closeRecognizer(f.session) }
        wrongThread { f.driver.closeModel(f.model) }
        assertEquals(before, f.calls.order)
        f.close()
        wrongThread { f.driver.closeRecognizer(f.session) }
        wrongThread { f.driver.closeModel(f.model) }
        assertEquals(before + listOf("sessionFree", "modelsFree"), f.calls.order)
    }

    @Test
    fun multipleRecognizersHaveIndependentLifecycleAndCloseAttemptsAreConsumed() {
        val f = Fixture()
        val second = f.driver.createRecognizer(f.model, 16000f)
        assertEquals(listOf("load", "new", "new"), f.calls.order)
        assertTrue(f.push(batch(commit("саманта"), eou())))
        f.calls.enqueue("[]")
        assertFalse(f.driver.accept(second, byteArrayOf(1, 2), 2))
        assertEquals(neutral, f.driver.result(second))
        assertEquals(canonical, f.driver.result(f.session))
        f.driver.closeRecognizer(f.session)
        f.driver.closeRecognizer(f.session)
        f.calls.enqueue("[]")
        assertFalse(f.driver.accept(second, byteArrayOf(1, 2), 2))
        assertEquals(neutral, f.driver.result(second))
        f.driver.closeRecognizer(second)
        f.driver.closeRecognizer(second)
        f.driver.closeModel(f.model)
        f.driver.closeModel(f.model)
        denied { f.driver.accept(f.session, byteArrayOf(1, 2), 2) }
        denied { f.driver.result(second) }
        denied { f.driver.createRecognizer(f.model, 16000f) }
        assertEquals(listOf("load", "new", "new", "push", "push", "sessionFree", "push", "sessionFree", "modelsFree"), f.calls.order)
        f.assertWiped()
    }

    @Test
    fun fourExactFormsPlusCaseAndTrimYieldOneShotCanonicalResult() {
        for (text in listOf("саманта", "саманта.", "саманта!", "саманта?", " СамАнТа ")) {
            val f = Fixture()
            assertEquals(neutral, f.driver.result(f.session))
            assertTrue(f.push(batch(commit(text), eou())))
            assertEquals(canonical, f.driver.result(f.session))
            assertEquals(neutral, f.driver.result(f.session))
            f.assertWiped()
            f.close()
        }
    }

    @Test
    fun partialEmptyJoinedAndMultipleWordsNeverFabricateCandidate() {
        val negatives = listOf(
            batch("""{"type":"partial","open":[${word("саманта")}],"tail":[]}""", eou()),
            batch("""{"type":"commit","words":[]}""", eou()),
            batch(commit(""), eou()),
            batch("""{"type":"commit","words":[${word("сам")},${word("анта", true)}]}""", eou()),
            batch("""{"type":"commit","words":[${word("")},${word("саманта")}]}""", eou()),
            batch(commit("саманта,"), eou()), batch(commit("саманта саманта"), eou()),
            batch(commit("привет"), eou()),
        )
        for (json in negatives) {
            val f = Fixture()
            assertTrue(f.push(json))
            assertEquals(neutral, f.driver.result(f.session))
            f.assertWiped()
            f.close()
        }
    }

    @Test
    fun commitOnlyAndWeakEndpointKeepUtteranceWithoutCreatingPendingMatch() {
        val f = Fixture()
        assertFalse(f.push(batch(commit("саманта"))))
        assertEquals(neutral, f.driver.result(f.session))
        assertFalse(f.push(batch(eou("0.5"))))
        assertEquals(neutral, f.driver.result(f.session))
        assertTrue(f.push(batch(eou("0.5001"))))
        assertEquals(canonical, f.driver.result(f.session))
        f.assertWiped()
        f.close()
    }

    @Test
    fun wholeBatchProcessesMultipleEndpointsAndRetainsOnlyCurrentPushFlags() {
        val f = Fixture()
        assertTrue(f.push(batch(commit("саманта"), eou(), commit("другое"), eou(), commit("хвост"))))
        assertEquals(canonical, f.driver.result(f.session))
        assertTrue(f.push(batch(eou())))
        assertEquals(neutral, f.driver.result(f.session))
        assertTrue(f.push(batch(commit("саманта"), eou())))
        // A new push clears an unread exact candidate; there is no result queue.
        assertFalse(f.push("[]"))
        assertEquals(neutral, f.driver.result(f.session))
        f.assertWiped()
        f.close()
    }

    @Test
    fun malformedTailAfterCandidateRejectsAtomicallyWipesEventsAndClosesAccumulator() {
        val f = Fixture()
        val pcm = byteArrayOf(5, 6)
        val wire = f.calls.enqueue(batch(commit("саманта"), eou(), """{"type":"replace","words":[]}"""))
        failure { f.driver.accept(f.session, pcm, 2) }
        assertTrue(wire.all { it == 0.toByte() })
        assertArrayEquals(byteArrayOf(5, 6), pcm)
        denied { f.driver.result(f.session) }
        // S106 failure logically revokes this session. Native handles stay outer-owned.
        assertEquals(listOf("load", "new", "push"), f.calls.order)
        denied { f.push(batch(commit("саманта"), eou())) }
        denied { f.driver.result(f.session) }
        assertEquals(listOf("load", "new", "push"), f.calls.order)
        f.assertWiped()
        f.close()
    }

    @Test
    fun decodedBatchOverflowAfterCandidateAbortsWithoutPublishing() {
        val f = Fixture()
        val oversizedPartial = """{"type":"partial","open":[],"tail":[${word("x".repeat(4097))}]}"""
        failure { f.push(batch(commit("саманта"), eou(), oversizedPartial)) }
        denied { f.driver.result(f.session) }
        denied { f.push("[]") }
        assertEquals(listOf("load", "new", "push"), f.calls.order)
        f.assertWiped()
        f.close()
    }

    @Test
    fun accumulatedUtf8AndUtf16BudgetsFailAcrossIndividuallyValidPushes() {
        for (part in listOf("x".repeat(2048), "я".repeat(1024), "😀".repeat(512))) {
            val f = Fixture()
            assertFalse(f.push(batch(commit(part))))
            failure { f.push(batch(commit(part))) } // separator makes total >4096 UTF8
            denied { f.driver.result(f.session) }
            denied { f.push("[]") }
            assertEquals(listOf("load", "new", "push", "push"), f.calls.order)
            f.assertWiped()
            f.close()
        }
    }

    @Test
    fun constructorAndPushThrowablesPreserveOriginalIdentityAndNoHiddenFreeOrFinish() {
        for (original in listOf<Throwable>(IllegalStateException("controlled"), AssertionError("controlled Error"))) {
            val calls = FakeCalls()
            val driver = TinyAsrWakeDriver(calls)
            calls.loadFailure = original
            assertSame(original, failure { driver.createModel(File("/verified-pair")) })
            assertEquals(listOf("load"), calls.order)
            calls.loadFailure = null
            val model = driver.createModel(File("/verified-pair"))
            calls.newFailure = original
            assertSame(original, failure { driver.createRecognizer(model, 16000f) })
            calls.newFailure = null
            val session = driver.createRecognizer(model, 16000f)
            calls.pushFailure = original
            val pcm = byteArrayOf(4, 5)
            assertSame(original, failure { driver.accept(session, pcm, 2) })
            assertArrayEquals(byteArrayOf(4, 5), pcm)
            denied { driver.result(session) }
            val failedOrder = calls.order.toList()
            denied { driver.accept(session, pcm, 2) }
            assertEquals(failedOrder, calls.order)
            assertFalse(calls.order.contains("sessionFree"))
            assertFalse(calls.order.contains("modelsFree"))
            driver.closeRecognizer(session)
            driver.closeModel(model)
            assertEquals(0, calls.finishes)
        }
    }

    @Test
    fun throwingCloseConsumesSlotsAndStillPermitsModelCloseAttemptOnce() {
        val f = Fixture()
        val sessionFailure = AssertionError("controlled session free")
        val modelFailure = IllegalStateException("controlled models free")
        f.calls.sessionCloseFailure = sessionFailure
        f.calls.modelsCloseFailure = modelFailure
        assertSame(sessionFailure, failure { f.driver.closeRecognizer(f.session) })
        assertSame(modelFailure, failure { f.driver.closeModel(f.model) })
        f.driver.closeRecognizer(f.session)
        f.driver.closeModel(f.model)
        denied { f.driver.accept(f.session, byteArrayOf(1, 2), 2) }
        assertEquals(listOf("load", "new", "sessionFree", "modelsFree"), f.calls.order)
        assertEquals(0, f.calls.finishes)
    }

    @Test
    fun actualOuterFacadeRetainsOriginalOperationAndBothCloseFailuresWithoutRetry() = onWorker { handler ->
        val calls = FakeCalls()
        val identity = StreamIdentity.issue()
        val fence = StreamFence.issue(identity)
        val inference = InferenceOwnership()
        val lease = checkNotNull(inference.acquire(InferenceKind.VOICE_ACTIVATION))
        val checks = object : WakeStreamChecks {
            override fun captureAdmission(identity: StreamIdentity) = StreamCaptureAdmission.CURRENT
            override fun permits(identity: StreamIdentity, boundary: StreamBoundary) = true
        }
        val observations = OwnedStreamObservations(identity, fence, handler)
        val guard = OwnedWakeStreamGuard(identity, fence, inference, lease, checks)
        val engine = OwnedWakeStreamFactory(identity, fence, TinyAsrWakeDriver(calls), guard, observations, checks).reserve(handler)
        engine.construct(File("/verified-pair"))
        val op = IllegalStateException("controlled push")
        val session = AssertionError("controlled session free")
        val models = IllegalArgumentException("controlled models free")
        calls.pushFailure = op
        calls.sessionCloseFailure = session
        calls.modelsCloseFailure = models
        assertSame(session, failure { engine.accept(byteArrayOf(1, 2), 2) }) // existing Error-primary rule
        val snapshot = observations.snapshot()
        assertSame(op, snapshot.operationFailure)
        assertSame(session, snapshot.recognizerCloseFailure)
        assertSame(models, snapshot.modelCloseFailure)
        assertEquals(StreamRelease.UNKNOWN, snapshot.release)
        assertTrue(fence.revoked)
        engine.close()
        assertEquals(listOf("load", "new", "push", "sessionFree", "modelsFree"), calls.order)
        assertEquals(0, calls.finishes)
        assertFalse(inference.complete(lease, false))
        assertTrue(inference.snapshot.quarantined)
    }

    @Test
    fun actualOuterFacadeClosesRetainedModelAfterRecognizerConstructionFailure() = onWorker { handler ->
        val calls = FakeCalls()
        val identity = StreamIdentity.issue()
        val fence = StreamFence.issue(identity)
        val inference = InferenceOwnership()
        val lease = checkNotNull(inference.acquire(InferenceKind.VOICE_ACTIVATION))
        val checks = object : WakeStreamChecks {
            override fun captureAdmission(identity: StreamIdentity) = StreamCaptureAdmission.CURRENT
            override fun permits(identity: StreamIdentity, boundary: StreamBoundary) = true
        }
        val observations = OwnedStreamObservations(identity, fence, handler)
        val guard = OwnedWakeStreamGuard(identity, fence, inference, lease, checks)
        val engine = OwnedWakeStreamFactory(identity, fence, TinyAsrWakeDriver(calls), guard, observations, checks).reserve(handler)
        val construction = IllegalArgumentException("controlled newSession")
        val close = IllegalStateException("controlled models free")
        calls.newFailure = construction
        calls.modelsCloseFailure = close
        assertSame(construction, failure { engine.construct(File("/verified-pair")) })
        val snapshot = observations.snapshot()
        assertSame(construction, snapshot.operationFailure)
        assertNull(snapshot.recognizerCloseFailure)
        assertSame(close, snapshot.modelCloseFailure)
        assertEquals(StreamRelease.UNKNOWN, snapshot.release)
        engine.close()
        assertEquals(listOf("load", "new", "modelsFree"), calls.order)
        assertEquals(0, calls.finishes)
        assertFalse(inference.complete(lease, false))
    }

    private inner class Fixture {
        val calls = FakeCalls()
        val driver = TinyAsrWakeDriver(calls)
        val directory = File("/verified-pair/literal")
        val model = driver.createModel(directory)
        val session = driver.createRecognizer(model, 16000f)
        fun push(json: String): Boolean { calls.enqueue(json); return driver.accept(session, byteArrayOf(1, 2), 2) }
        fun assertWiped() { calls.returned.forEach { bytes -> assertTrue(bytes.all { it == 0.toByte() }) } }
        fun close() { driver.closeRecognizer(session); driver.closeModel(model); assertEquals(0, calls.finishes) }
    }

    private class FakeCalls : TinyAsrCalls {
        private val models = object : TinyAsrCalls.Models {}
        private val sessions = mutableListOf<TinyAsrCalls.Session>()
        val order = mutableListOf<String>()
        val returned = mutableListOf<ByteArray>()
        private val pending = ArrayDeque<ByteArray>()
        var asr: File? = null
        var vad: File? = null
        var pcm: ByteArray? = null
        var offset = -1
        var count = -1
        var finishes = 0
        var loadFailure: Throwable? = null
        var newFailure: Throwable? = null
        var pushFailure: Throwable? = null
        var sessionCloseFailure: Throwable? = null
        var modelsCloseFailure: Throwable? = null
        fun enqueue(json: String): ByteArray = json.toByteArray(Charsets.UTF_8).also { pending.addLast(it) }
        override fun load(asr: File, vad: File): TinyAsrCalls.Models {
            order += "load"; this.asr = asr; this.vad = vad
            loadFailure?.let { throw it }; return models
        }
        override fun newSession(models: TinyAsrCalls.Models): TinyAsrCalls.Session {
            assertSame(this.models, models); order += "new"
            newFailure?.let { throw it }
            return object : TinyAsrCalls.Session {}.also { sessions += it }
        }
        override fun push(session: TinyAsrCalls.Session, pcm: ByteArray, offset: Int, byteCount: Int): ByteArray {
            assertTrue(sessions.any { it === session }); order += "push"
            this.pcm = pcm; this.offset = offset; this.count = byteCount
            pushFailure?.let { throw it }
            check(pending.isNotEmpty()) { "Unexpected extra push" }
            return pending.removeFirst().also { returned += it }
        }
        override fun finish(session: TinyAsrCalls.Session): ByteArray {
            finishes++; throw AssertionError("Wake never calls finish")
        }
        override fun closeSession(session: TinyAsrCalls.Session) {
            assertTrue(sessions.any { it === session }); order += "sessionFree"; sessionCloseFailure?.let { throw it }
        }
        override fun closeModels(models: TinyAsrCalls.Models) {
            assertSame(this.models, models); order += "modelsFree"; modelsCloseFailure?.let { throw it }
        }
    }

    private fun word(text: String, join: Boolean = false) = """{"text":"$text","start":0,"end":1,"join":$join}"""
    private fun commit(text: String) = """{"type":"commit","words":[${word(text)}]}"""
    private fun eou(probability: String = "0.9") = """{"type":"eou","at":2.5,"p":$probability}"""
    private fun batch(vararg events: String) = events.joinToString(",", "[", "]")
    private fun failure(action: () -> Unit): Throwable {
        try { action() } catch (failure: Throwable) { return failure }
        throw AssertionError("Expected a closed failure")
    }
    private fun denied(action: () -> Unit) {
        val denied = failure(action)
        assertTrue("Expected invalid handle/lifecycle/range denial", denied is IllegalArgumentException || denied is IllegalStateException)
    }
    private fun wrongThread(action: () -> Unit) {
        val result = AtomicReference<Throwable?>()
        val thread = Thread { try { action() } catch (failure: Throwable) { result.set(failure) } }
        thread.start(); thread.join(2000)
        assertFalse("Controlled thread must settle", thread.isAlive)
        assertTrue(result.get() is IllegalArgumentException || result.get() is IllegalStateException)
    }
    private fun onWorker(action: (Handler) -> Unit) {
        val thread = HandlerThread("tinyasr-driver-independent")
        thread.start()
        try {
            val handler = Handler(thread.looper)
            val task = FutureTask<Unit> { action(handler) }
            assertTrue(handler.post(task))
            task.get(5, TimeUnit.SECONDS)
        } finally {
            thread.quitSafely(); thread.join(2000)
            assertFalse("Only our worker may be stopped", thread.isAlive)
        }
    }
}
