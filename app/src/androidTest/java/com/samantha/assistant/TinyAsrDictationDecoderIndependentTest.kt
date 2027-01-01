package com.samantha.assistant

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.samantha.core.CapturedPcm
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Controlled S106 decoder boundary. No installer, JNI, model, or global coordinator overrides. */
@RunWith(AndroidJUnit4::class)
class TinyAsrDictationDecoderIndependentTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun constructorsAreLazyAndModelPathsArePassedWithoutFallback() {
        val f = Fixture()
        assertTrue(f.calls.order.isEmpty())
        val pcm = backing(2, 12)
        assertEquals("", f.decode(pcm, 2))
        assertEquals(listOf("prepare", "load", "new", "push", "finish", "sessionFree", "modelsFree"), f.calls.order)
        assertEquals(f.asr, f.calls.loadedAsr)
        assertEquals(f.vad, f.calls.loadedVad)
        f.assertWiped(pcm)
    }

    @Test
    fun exactOffsetsCountsAndOriginalBackingAreUsedIncludingShortFinalBlock() {
        val f = Fixture()
        val pcm = backing(6402, 23)
        assertEquals("", f.decode(pcm, 6402))
        assertEquals(listOf(0 to 3200, 3200 to 3200, 6400 to 2), f.calls.pushes)
        assertTrue(f.calls.pcmReferences.all { it === pcm })
        assertEquals(1, f.calls.order.count { it == "finish" })
        f.assertWiped(pcm)
    }

    @Test
    fun maximumTwentySecondInputUsesExactlyTwoHundredBoundedPushes() {
        val f = Fixture()
        val pcm = backing(640000, 18)
        assertEquals("", f.decode(pcm, 640000))
        assertEquals(List(200) { it * 3200 to 3200 }, f.calls.pushes)
        assertTrue(f.calls.pcmReferences.all { it === pcm })
        assertEquals(1, f.calls.order.count { it == "finish" })
        f.assertWiped(pcm)
    }

    @Test
    fun invalidPcmFailsBeforePreparationAndStillWipesWholeBacking() {
        for ((size, count) in listOf(8 to 0, 8 to 1, 8 to -2, 8 to 10, 640004 to 640002, 8 to Int.MAX_VALUE)) {
            val f = Fixture()
            val pcm = ByteArray(size) { 0x5a }
            failure { f.decode(pcm, count) }
            assertTrue(f.calls.order.isEmpty())
            f.assertWiped(pcm)
        }
    }

    @Test
    fun committedCasePunctuationJoinAndWeakFinishProduceManualDraft() {
        val f = Fixture()
        f.calls.pushWire = batch(
            commit(word("ПрИвЕт"), word(",", true)),
            """{"type":"partial","open":[${word("не включать")}],"tail":[]}""",
            eou("0.9"),
        )
        f.calls.finishWire = batch(commit(word("Мир!")), eou("0.5"))
        val pcm = backing(2)
        assertEquals("ПрИвЕт, Мир!", f.decode(pcm, 2))
        assertEquals(1, f.calls.order.count { it == "finish" })
        f.assertWiped(pcm)
    }

    @Test
    fun emptyPartialAndEndpointOnlyProduceEmptyDraftAndNoCrossInvocationText() {
        val f = Fixture()
        f.calls.pushWire = batch(commit(word("Первый")))
        val first = backing(2)
        assertEquals("Первый", f.decode(first, 2))
        f.assertWiped(first)
        f.calls.pushWire = batch("""{"type":"partial","open":[],"tail":[]}""", commit(), eou("0.9"))
        f.calls.finishWire = batch(eou("0.1"))
        val second = backing(2)
        assertEquals("", f.decode(second, 2))
        f.assertWiped(second)
        assertEquals(2, f.calls.order.count { it == "finish" })
        assertEquals(2, f.calls.order.count { it == "sessionFree" })
        assertEquals(2, f.calls.order.count { it == "modelsFree" })
    }

    @Test
    fun malformedLaterPushEventAbortsEntireDraftWithoutFinishOrRepair() {
        val f = Fixture()
        f.calls.pushWire = batch(commit(word("саманта")), eou("0.9"), """{"type":"replace","words":[]}""")
        val pcm = backing(2)
        failure { f.decode(pcm, 2) }
        assertEquals(listOf("prepare", "load", "new", "push", "sessionFree", "modelsFree"), f.calls.order)
        f.assertWiped(pcm)
    }

    @Test
    fun malformedFinishCannotReturnEarlierCommittedPrefix() {
        val f = Fixture()
        f.calls.pushWire = batch(commit(word("Сохранённый префикс")))
        f.calls.finishWire = batch(commit(word("новый")), """{"type":"partial","open":[],"tail":null}""")
        val pcm = backing(2)
        failure { f.decode(pcm, 2) }
        assertEquals(listOf("prepare", "load", "new", "push", "finish", "sessionFree", "modelsFree"), f.calls.order)
        f.assertWiped(pcm)
    }

    @Test
    fun finalTranscriptLimitIsInclusiveAcrossPushAndFinishWithoutTruncation() {
        val exact = Fixture()
        exact.calls.pushWire = batch(commit(word("a".repeat(2048))))
        exact.calls.finishWire = batch(commit(word("b".repeat(2047))))
        val first = backing(2)
        assertEquals("a".repeat(2048) + " " + "b".repeat(2047), exact.decode(first, 2))
        exact.assertWiped(first)
        // DICTATION has an aggregate UTF16 limit; WAKE's endpoint UTF8 limit
        // must not be added here. Each returned batch remains <=4096 UTF8.
        val unicode = Fixture()
        unicode.calls.pushWire = batch(commit(word("я".repeat(1500))))
        unicode.calls.finishWire = batch(commit(word("ю".repeat(1500))))
        val unicodePcm = backing(2)
        assertEquals("я".repeat(1500) + " " + "ю".repeat(1500), unicode.decode(unicodePcm, 2))
        unicode.assertWiped(unicodePcm)
        val overflow = Fixture()
        overflow.calls.pushWire = batch(commit(word("a".repeat(2048))))
        overflow.calls.finishWire = batch(commit(word("b".repeat(2048))))
        val second = backing(2)
        failure { overflow.decode(second, 2) }
        assertEquals(1, overflow.calls.order.count { it == "finish" })
        overflow.assertWiped(second)
    }

    @Test
    fun decodedBatchUtf8OverflowAfterEarlierTextCannotProduceDraft() {
        val f = Fixture()
        f.calls.pushWire = batch(commit(word("раньше")), """{"type":"partial","open":[],"tail":[${word("я".repeat(2049))}]}""")
        val pcm = backing(2)
        failure { f.decode(pcm, 2) }
        assertFalse(f.calls.order.contains("finish"))
        f.assertWiped(pcm)
    }

    @Test
    fun alreadyCancelledInputDoesNotPrepareOrCallNativeAndIsFullyWiped() {
        val f = Fixture()
        f.cancelled = true
        val pcm = backing(2)
        failure { f.decode(pcm, 2) }
        assertTrue(f.calls.order.isEmpty())
        f.assertWiped(pcm)
    }

    @Test
    fun cancellationAfterEveryAcquisitionUseAndCleanupBoundaryDeniesDraft() {
        val expected = mapOf(
            "prepare" to listOf("prepare"),
            "load" to listOf("prepare", "load", "modelsFree"),
            "new" to listOf("prepare", "load", "new", "sessionFree", "modelsFree"),
            "push" to listOf("prepare", "load", "new", "push", "sessionFree", "modelsFree"),
            "finish" to listOf("prepare", "load", "new", "push", "finish", "sessionFree", "modelsFree"),
            "sessionFree" to listOf("prepare", "load", "new", "push", "finish", "sessionFree", "modelsFree"),
            "modelsFree" to listOf("prepare", "load", "new", "push", "finish", "sessionFree", "modelsFree"),
        )
        for ((boundary, trace) in expected) {
            val f = Fixture()
            f.cancelAfter = boundary
            f.calls.pushWire = batch(commit(word("Нельзя публиковать")))
            f.calls.finishWire = batch(commit(word("тоже нельзя")))
            val pcm = backing(2)
            failure { f.decode(pcm, 2) }
            assertEquals("Cancellation boundary $boundary", trace, f.calls.order)
            f.assertWiped(pcm)
        }
    }

    @Test
    fun preparationAndNativeConstructionFailuresRetainOriginalAndOnlyReturnedHandlesClose() {
        for (stage in listOf("prepare", "load", "new")) {
            for (original in listOf<Throwable>(IllegalStateException("controlled"), QuietError("controlled Error"))) {
                val f = Fixture()
                f.calls.failures[stage] = original
                val pcm = backing(2)
                assertSame(original, failure { f.decode(pcm, 2) })
                val expected = when (stage) {
                    "prepare" -> listOf("prepare")
                    "load" -> listOf("prepare", "load")
                    else -> listOf("prepare", "load", "new", "modelsFree")
                }
                assertEquals(expected, f.calls.order)
                f.assertWiped(pcm)
            }
        }
    }

    @Test
    fun operationErrorWinsAndBothCloseAttemptsOccurExactlyOnce() {
        val f = Fixture()
        val operation = QuietError("controlled operation")
        f.calls.failures["push"] = operation
        f.calls.failures["sessionFree"] = QuietError("controlled session free")
        f.calls.failures["modelsFree"] = QuietError("controlled models free")
        val pcm = backing(2)
        assertSame(operation, failure { f.decode(pcm, 2) })
        assertEquals(listOf("prepare", "load", "new", "push", "sessionFree", "modelsFree"), f.calls.order)
        assertTrue(operation.suppressed.isEmpty())
        f.assertWiped(pcm)
    }

    @Test
    fun originalFinishAndCleanupErrorPriorityIsFixedWithoutRetry() {
        for (errorSlot in listOf("finish", "sessionFree", "modelsFree")) {
            val f = Fixture()
            val finish = if (errorSlot == "finish") QuietError("finish") else QuietFailure("finish")
            val session = if (errorSlot == "sessionFree") QuietError("session") else QuietFailure("session")
            val models = if (errorSlot == "modelsFree") QuietError("models") else QuietFailure("models")
            f.calls.failures["finish"] = finish
            f.calls.failures["sessionFree"] = session
            f.calls.failures["modelsFree"] = models
            val expected: Throwable = when (errorSlot) {
                "finish" -> finish
                "sessionFree" -> session
                else -> models
            }
            val pcm = backing(2)
            assertSame(expected, failure { f.decode(pcm, 2) })
            assertEquals(listOf("prepare", "load", "new", "push", "finish", "sessionFree", "modelsFree"), f.calls.order)
            assertTrue(expected.suppressed.isEmpty())
            f.assertWiped(pcm)
        }
    }

    @Test
    fun cleanupFailureAloneDeniesOtherwiseValidDraftAndPreservesOrdinaryPriority() {
        val f = Fixture()
        f.calls.pushWire = batch(commit(word("Готовый текст")))
        val session = QuietFailure("session")
        val models = QuietFailure("models")
        f.calls.failures["sessionFree"] = session
        f.calls.failures["modelsFree"] = models
        val pcm = backing(2)
        assertSame(session, failure { f.decode(pcm, 2) })
        assertEquals(listOf("prepare", "load", "new", "push", "finish", "sessionFree", "modelsFree"), f.calls.order)
        f.assertWiped(pcm)
    }

    @Test
    fun cancellationCallbackFailureAlsoWipesOwnedEventsAndAttemptsBothCloses() {
        val f = Fixture()
        val original = QuietError("controlled admission callback")
        f.callbackFailureAfter = "push" to original
        val pcm = backing(2)
        assertSame(original, failure { f.decode(pcm, 2) })
        assertEquals(listOf("prepare", "load", "new", "push", "sessionFree", "modelsFree"), f.calls.order)
        f.assertWiped(pcm)
    }

    private inner class Fixture {
        val calls = FakeCalls()
        val asr = File("/verified-pair/asr.tzf")
        val vad = File("/verified-pair/vad.onnx")
        var cancelled = false
        var cancelAfter: String? = null
        var callbackFailureAfter: Pair<String, Throwable>? = null
        private val cancel: () -> Boolean = {
            callbackFailureAfter?.let { (boundary, original) ->
                if (calls.order.contains(boundary)) throw original
            }
            cancelled
        }
        val decoder = TinyAsrDictationDecoder(calls) { _, _ ->
            calls.record("prepare")
            calls.after("prepare")
            TinyAsrModelFiles(asr, vad)
        }
        init { calls.after = { boundary -> if (cancelAfter == boundary) cancelled = true } }
        fun decode(bytes: ByteArray, byteCount: Int): String = decoder.recognize(context, CapturedPcm(bytes, byteCount), cancel)
        fun assertWiped(bytes: ByteArray) {
            assertTrue("Whole PCM backing, including unused tail", bytes.all { it == 0.toByte() })
            calls.events.forEach { event -> assertTrue("Every owned event return", event.all { it == 0.toByte() }) }
        }
    }

    private class FakeCalls : TinyAsrCalls {
        val order = mutableListOf<String>()
        val pushes = mutableListOf<Pair<Int, Int>>()
        val pcmReferences = mutableListOf<ByteArray>()
        val events = mutableListOf<ByteArray>()
        val failures = mutableMapOf<String, Throwable>()
        var after: (String) -> Unit = {}
        var pushWire = "[]"
        var finishWire = "[]"
        var loadedAsr: File? = null
        var loadedVad: File? = null
        private var models: TinyAsrCalls.Models? = null
        private var session: TinyAsrCalls.Session? = null
        private val owner = Thread.currentThread()
        fun record(stage: String) {
            assertSame("Decoder must remain on caller worker", owner, Thread.currentThread())
            assertTrue("Event bytes must be wiped before another FFI boundary", events.all { bytes -> bytes.all { it == 0.toByte() } })
            order += stage
            failures[stage]?.let { throw it }
        }
        override fun load(asr: File, vad: File): TinyAsrCalls.Models {
            record("load"); loadedAsr = asr; loadedVad = vad
            val result = object : TinyAsrCalls.Models {}
            models = result; after("load"); return result
        }
        override fun newSession(models: TinyAsrCalls.Models): TinyAsrCalls.Session {
            assertSame(this.models, models); record("new")
            val result = object : TinyAsrCalls.Session {}
            session = result; after("new"); return result
        }
        override fun push(session: TinyAsrCalls.Session, pcm: ByteArray, offset: Int, byteCount: Int): ByteArray {
            assertSame(this.session, session); record("push")
            assertTrue(pushes.size < 200)
            assertTrue(byteCount in 2..3200 && byteCount % 2 == 0)
            assertTrue(offset >= 0 && offset <= pcm.size - byteCount)
            assertEquals(0x5a.toByte(), pcm[offset])
            assertEquals(0x5a.toByte(), pcm[offset + byteCount - 1])
            pushes += offset to byteCount; pcmReferences += pcm
            return pushWire.toByteArray(Charsets.UTF_8).also { events += it; after("push") }
        }
        override fun finish(session: TinyAsrCalls.Session): ByteArray {
            assertSame(this.session, session); record("finish")
            return finishWire.toByteArray(Charsets.UTF_8).also { events += it; after("finish") }
        }
        override fun closeSession(session: TinyAsrCalls.Session) {
            assertSame(this.session, session); record("sessionFree"); after("sessionFree")
        }
        override fun closeModels(models: TinyAsrCalls.Models) {
            assertSame(this.models, models); record("modelsFree"); after("modelsFree")
        }
    }

    private class QuietFailure(message: String) : RuntimeException(message, null, false, false)
    private class QuietError(message: String) : Error(message, null, false, false)
    private fun backing(count: Int, extra: Int = 6) = ByteArray(count + extra) { 0x5a }
    private fun word(text: String, join: Boolean = false) = """{"text":"$text","start":0,"end":1,"join":$join}"""
    private fun commit(vararg words: String) = """{"type":"commit","words":[${words.joinToString(",")}]}"""
    private fun eou(p: String) = """{"type":"eou","at":2.5,"p":$p}"""
    private fun batch(vararg events: String) = events.joinToString(",", "[", "]")
    private fun failure(action: () -> Unit): Throwable {
        try { action() } catch (original: Throwable) { return original }
        throw AssertionError("Expected no draft after failure or cancellation")
    }
}
