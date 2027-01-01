package com.samantha.assistant

import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.CommandIntent
import com.samantha.core.CommandParser
import com.samantha.core.CapturedPcm
import com.samantha.core.InferenceKind
import com.samantha.core.UseCompletion
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/** S0.4/P0.3 real CPU JNI functional sample. Explicit separately granted selector only.
 * No prerecorded outputs, modelSource override, microphone, coordinator reset or retry.
 * Pending real installer/native packaging is a compile/runtime prerequisite, never a fake.
 */
@RunWith(AndroidJUnit4::class)
class TinyAsrNativeDictationThreeFixtureTest {
    @Test(timeout = 180000)
    fun fixedThreeHumanReferenceClipsUseActualNativeDecoderOnceEach() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val arguments = InstrumentationRegistry.getArguments()
        // A broad ordinary CI run cannot silently start a model. A skipped case is NOT_RUN.
        assumeTrue("Separate ROOT native grant required", arguments.getString("tinyAsrFunctional") == "fixed-three-v1")
        val runId = checkNotNull(arguments.getString("tinyAsrFunctionalRunId"))
        require(runId.matches(Regex("[a-z0-9][a-z0-9-]{0,63}")))
        val started = SystemClock.elapsedRealtime()
        val packetDeadline = started + 180000L
        val cache = instrumentation.targetContext.cacheDir.canonicalFile
        val parent = File(cache, "tinyasr-functional-results")
        check((parent.isDirectory || parent.mkdir()) && parent.canonicalFile == parent.absoluteFile) {
            "Invalid private evidence directory: ${parent.absolutePath}; canonical=${parent.canonicalPath}"
        }
        val evidence = File(parent, runId)
        check(evidence.canonicalFile == evidence.absoluteFile && evidence.mkdir()) { "Fresh evidence directory required" }
        val writer = PrivateEvidence(evidence)
        writer.write("packet-start.json", JSONObject().put("status", "PREFLIGHT")
            .put("runId", runId).put("startedElapsedMs", started)
            .put("packetDeadlineElapsedMs", packetDeadline).put("pid", android.os.Process.myPid())
            .put("scope", "PUBLIC_FIXED_FLEURS_NOT_USER_RECORDINGS"))
        val inputs = ArrayList<Input>()
        var worker: HandlerThread? = null
        var unknown = false
        var completed = 0
        var totalEdits = 0
        try {
            check(!RuntimeAdmission.isQuarantined() && !AudioRuntime.isBusy() && !InferenceRuntime.isBusy())
            // Validate ALL fixed inputs before any model/native acquisition, not after seeing outputs.
            for (fixture in TinyAsrFunctionalScorer.fixtures) {
                val asset = "tinyasr-functional/${fixture.id}.wav"
                val raw = instrumentation.context.assets.open(asset).use { stream ->
                    ByteArray(fixture.wavBytes).also { bytes ->
                        var offset = 0
                        while (offset < bytes.size) {
                            val count = stream.read(bytes, offset, bytes.size - offset)
                            check(count > 0) { "Missing fixed fixture bytes" }
                            offset += count
                        }
                        check(stream.read() == -1) { "Unexpected fixed fixture bytes" }
                    }
                }
                try {
                    check(digest(raw) == fixture.wavSha256) { "Fixed fixture SHA mismatch" }
                    canonicalWave(raw, fixture.samples)
                    inputs += Input(fixture, raw.copyOfRange(44, raw.size))
                } finally { raw.fill(0) }
            }
            check(inputs.size == 3 && inputs.sumOf { it.fixture.referenceWords } == 44)
            for (input in inputs) TinyAsrFunctionalScorer.checkedReference(input.fixture)
            check(SystemClock.elapsedRealtime() < packetDeadline)
            val ownedWorker = HandlerThread("106-actual-functional-native")
            worker = ownedWorker
            ownedWorker.start()
            val handler = Handler(ownedWorker.looper)
            // This constructor's production modelSource is the REAL verified bundled installer.
            val observed = ObservedNativeCalls(TinyAsrNativeBridge())
            val decoder = TinyAsrDictationDecoder(observed)
            for ((index, input) in inputs.withIndex()) {
                check(!unknown && SystemClock.elapsedRealtime() < packetDeadline)
                check(!RuntimeAdmission.isQuarantined() && !AudioRuntime.isBusy() && !InferenceRuntime.isBusy())
                val callsBefore = observed.snapshot()
                val pcmSha = digest(input.pcm)
                val done = CountDownLatch(1)
                val cancel = AtomicBoolean(false)
                val deadline = minOf(packetDeadline, SystemClock.elapsedRealtime() + 30000L)
                // The exclusive immutable receipt is fsynced BEFORE dispatch; consumed even if post fails.
                writer.write("attempt-${index + 1}-consumed.json", JSONObject()
                    .put("state", "CONSUMED_BEFORE_DISPATCH").put("ordinal", index + 1)
                    .put("recordingId", input.fixture.id).put("wavSha256", input.fixture.wavSha256)
                    .put("referenceSha256", input.fixture.referenceSha256)
                    .put("decodeDeadlineElapsedMs", deadline).put("attemptsMaximum", 3))
                val task = FutureTask {
                    val gate = InferenceRuntime.ownership
                    val lease = checkNotNull(gate.acquire(InferenceKind.DICTATION))
                    var use: com.samantha.core.UseAttempt? = null
                    var returned = false
                    var primary: Throwable? = null
                    val began = SystemClock.elapsedRealtime()
                    try {
                        use = checkNotNull(gate.beginUse(lease))
                        val text = decoder.recognize(instrumentation.targetContext,
                            CapturedPcm(input.pcm, input.pcm.size)) {
                            cancel.get() || SystemClock.elapsedRealtime() >= deadline ||
                                !gate.canExecute(lease)
                        }
                        returned = true
                        check(input.pcm.all { it == 0.toByte() }) { "PCM wipe missing" }
                        text to (SystemClock.elapsedRealtime() - began)
                    } catch (failure: Throwable) {
                        primary = failure
                        throw failure
                    } finally {
                        var cleanupFailure: Throwable? = null
                        try {
                            use?.let {
                                val completion = gate.finishUse(it)
                                if (returned) check(completion == UseCompletion.CURRENT)
                            }
                        } catch (failure: Throwable) { cleanupFailure = failure }
                        try {
                            // A failed decode cannot self-certify native cleanup.
                            val released = gate.complete(lease, returned && cleanupFailure == null)
                            if (returned) check(released) { "Inference cleanup unconfirmed" }
                        } catch (failure: Throwable) {
                            val previous = cleanupFailure
                            if (previous == null) cleanupFailure = failure
                            else if (previous !== failure) previous.addSuppressed(failure)
                        } finally { done.countDown() }
                        val original = primary
                        cleanupFailure?.let { cleanup ->
                            if (original == null) throw cleanup
                            if (original !== cleanup) original.addSuppressed(cleanup)
                        }
                    }
                }
                check(SystemClock.elapsedRealtime() < deadline) { "Budget expired before dispatch" }
                check(handler.post(task)) { "Owned worker rejected the sole attempt" }
                val outcome: Pair<String, Long>
                try {
                    val left = deadline - SystemClock.elapsedRealtime()
                    check(left > 0) { "Decode budget expired before wait" }
                    outcome = task.get(left, TimeUnit.MILLISECONDS)
                } catch (failure: Throwable) {
                    cancel.set(true)
                    RuntimeAdmission.requestQuarantineUnknown()
                    unknown = true
                    // At most the existing 5s cleanup grace, no interrupt/kill/Future.cancel/reset.
                    val grace = minOf(5000L, (packetDeadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
                    val settled = done.await(grace, TimeUnit.MILLISECONDS)
                    writer.write("attempt-${index + 1}-failure.json", JSONObject()
                        .put("status", "FAIL_OR_UNKNOWN_STOP_PACKET").put("recordingId", input.fixture.id)
                        .put("failureClass", failure.javaClass.name)
                        .put("causeClass", (failure as? ExecutionException)?.cause?.javaClass?.name ?: JSONObject.NULL)
                        .put("timeout", failure is TimeoutException).put("workerSettled", settled)
                        .put("primaryPrivateStack", failure.stackTraceToString().take(65536)))
                    throw AssertionError("Fixed native attempt failed; private evidence retained")
                }
                check(done.await(0, TimeUnit.MILLISECONDS)) { "Decoder cleanup not acknowledged" }
                check(input.pcm.all { it == 0.toByte() }) { "PCM wipe missing" }
                check(!InferenceRuntime.isBusy() && !RuntimeAdmission.isQuarantined())
                val counts = observed.delta(callsBefore)
                check(counts["loadAttempts"] == 1 && counts["loadReturns"] == 1 &&
                    counts["newAttempts"] == 1 && counts["newReturns"] == 1 &&
                    counts["finishAttempts"] == 1 && counts["finishReturns"] == 1 &&
                    counts["closeSessionAttempts"] == 1 && counts["closeSessionReturns"] == 1 &&
                    counts["closeModelsAttempts"] == 1 && counts["closeModelsReturns"] == 1 &&
                    counts["pushAttempts"] == (input.pcm.size + 3199) / 3200 &&
                    counts["pushReturns"] == counts["pushAttempts"] && counts["pcmBytes"] == input.pcm.size)
                val raw = outcome.first
                val score = TinyAsrFunctionalScorer.score(input.fixture, raw)
                // Additional successor oracles observe these SAME native attempts. Semantic
                // misses are recorded and asserted after all fixed clips, never retried.
                val commandUnknown = CommandParser.parse(raw) == CommandIntent.Unknown
                val wholePcmWiped = input.pcm.all { it == 0.toByte() }
                val noStoredAudio = noStoredAudio(instrumentation.targetContext)
                completed += 1
                totalEdits += score.edits
                writer.write("attempt-${index + 1}-result.json", JSONObject()
                    .put("status", "COMPLETE_KNOWN_CLEANUP").put("recordingId", input.fixture.id)
                    .put("rawReference", input.fixture.reference).put("rawTranscript", raw)
                    .put("rawExactEqual", raw == input.fixture.reference)
                    .put("referenceSha256", input.fixture.referenceSha256)
                    .put("sourcePcmSha256", pcmSha).put("actualBridgeBoundaryCounts", JSONObject(counts))
                    .put("transcriptSha256", digest(raw.toByteArray(Charsets.UTF_8)))
                    .put("referenceTokens", JSONArray(score.referenceTokens))
                    .put("transcriptTokens", JSONArray(score.transcriptTokens))
                    .put("edits", score.edits).put("referenceWords", input.fixture.referenceWords)
                    .put("boundedNonemptyRussian", score.validRussian).put("clipThresholdPassed", score.clipPassed)
                    .put("decodeAndCleanupElapsedMs", outcome.second)
                    .put("commandParserUnknown", commandUnknown)
                    .put("ownedPcmWholeWiped", wholePcmWiped)
                    .put("noStoredAudio", noStoredAudio))
                // A semantic quality miss still runs the remaining FIXED clips exactly once.
                // Transport/native/hung/cleanup failures above stop and never reopen the engine.
            }
            val clipScores = inputs.mapIndexed { index, _ ->
                // Read the immutable private result once, never ask the engine again.
                val result = JSONObject(File(evidence, "attempt-${index + 1}-result.json").readText())
                result.getBoolean("boundedNonemptyRussian") && result.getBoolean("clipThresholdPassed")
            }
            val successorScores = inputs.mapIndexed { index, _ ->
                val result = JSONObject(File(evidence, "attempt-${index + 1}-result.json").readText())
                result.getBoolean("boundedNonemptyRussian") && result.getBoolean("commandParserUnknown") &&
                    result.getBoolean("ownedPcmWholeWiped") && result.getBoolean("noStoredAudio")
            }
            ownedWorker.quitSafely()
            val stopBudget = minOf(5000L, (packetDeadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
            check(stopBudget > 0) { "No budget for owned worker cleanup" }
            ownedWorker.join(stopBudget)
            check(!ownedWorker.isAlive) { "Owned worker cleanup unconfirmed" }
            val pass = completed == 3 && clipScores.all { it } && totalEdits * 100 <= 44 * 20
            val successorPass = successorScores.all { it }
            writer.write("packet-result.json", JSONObject().put("status", if (pass && successorPass) "PASS" else "FAIL")
                .put("completed", completed).put("required", 3).put("edits", totalEdits)
                .put("referenceWords", 44).put("eachClipPercentMaximum", 35)
                .put("corpusPercentMaximum", 20).put("elapsedMs", SystemClock.elapsedRealtime() - started)
                .put("hardwareAcceptance", "OPEN").put("populationWERClaim", false)
                .put("successorPostconditionsPassed", successorPass))
            assertTrue("Fixed three-clip functional thresholds failed; private evidence retained", pass)
            assertTrue("Tiny successor Russian/Unknown/whole-PCM/no-audio postconditions failed",
                successorPass)
        } finally {
            // Never wipe a PCM array concurrently with an unknown in-flight JNI call.
            if (!unknown) inputs.forEach { it.pcm.fill(0) }
            worker?.quitSafely()
            val joinBudget = minOf(5000L, (packetDeadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
            // Thread.join(0) is unbounded, so never call it at an exhausted deadline.
            if (!unknown && joinBudget > 0) worker?.join(joinBudget)
            // Unknown still owns its executing array/lease; no false cleanup/recovery claim.
        }
    }

    /** Scoped storage oracle: capture extensions in app-private files/noBackup/cache only. */
    private fun noStoredAudio(context: android.content.Context): Boolean =
        listOf(context.filesDir, context.noBackupFilesDir, context.cacheDir).none { root ->
            root.walkTopDown().any { file -> file.isFile &&
                file.extension.lowercase(Locale.ROOT) in setOf("wav", "pcm", "raw") }
        }

    private data class Input(val fixture: TinyAsrFunctionalScorer.Fixture, val pcm: ByteArray)
    /** Observation-only decorator: every handle/bytearray/return is the actual bridge object.
     * Counters distinguish boundary attempts/returns; they do not invent native success on failure.
     */
    private class ObservedNativeCalls(private val actual: TinyAsrNativeBridge) : TinyAsrCalls {
        private val counts = LinkedHashMap<String, Int>()
        private fun add(key: String, count: Int = 1) { counts[key] = (counts[key] ?: 0) + count }
        fun snapshot(): Map<String, Int> = counts.toMap()
        fun delta(before: Map<String, Int>): Map<String, Int> = counts.mapValues { (key, value) ->
            value - (before[key] ?: 0)
        }
        override fun load(asr: File, vad: File): TinyAsrCalls.Models {
            add("loadAttempts")
            return actual.load(asr, vad).also { add("loadReturns") }
        }
        override fun newSession(models: TinyAsrCalls.Models): TinyAsrCalls.Session {
            add("newAttempts")
            return actual.newSession(models).also { add("newReturns") }
        }
        override fun push(session: TinyAsrCalls.Session, pcm: ByteArray, offset: Int, byteCount: Int): ByteArray {
            add("pushAttempts"); add("pcmBytes", byteCount)
            return actual.push(session, pcm, offset, byteCount).also {
                add("pushReturns"); add("eventBytes", it.size)
            }
        }
        override fun finish(session: TinyAsrCalls.Session): ByteArray {
            add("finishAttempts")
            return actual.finish(session).also { add("finishReturns"); add("eventBytes", it.size) }
        }
        override fun closeSession(session: TinyAsrCalls.Session) {
            add("closeSessionAttempts"); actual.closeSession(session); add("closeSessionReturns")
        }
        override fun closeModels(models: TinyAsrCalls.Models) {
            add("closeModelsAttempts"); actual.closeModels(models); add("closeModelsReturns")
        }
    }
    private class PrivateEvidence(private val directory: File) {
        fun write(name: String, value: JSONObject) {
            val file = File(directory, name)
            check(file.canonicalFile == file.absoluteFile && file.createNewFile())
            FileOutputStream(file).use { out ->
                out.write(value.toString().toByteArray(Charsets.UTF_8)); out.flush(); out.fd.sync()
            }
        }
    }
    private fun canonicalWave(raw: ByteArray, samples: Int) {
        fun text(offset: Int) = String(raw, offset, 4, Charsets.US_ASCII)
        fun uint(offset: Int, bytes: Int): Long {
            var value = 0L
            for (i in 0 until bytes) value = value or ((raw[offset + i].toLong() and 255L) shl (i * 8))
            return value
        }
        check(raw.size == 44 + samples * 2 && text(0) == "RIFF" && text(8) == "WAVE")
        check(uint(4, 4) == raw.size.toLong() - 8 && text(12) == "fmt " && uint(16, 4) == 16L)
        check(uint(20, 2) == 1L && uint(22, 2) == 1L && uint(24, 4) == 16000L)
        check(uint(28, 4) == 32000L && uint(32, 2) == 2L && uint(34, 2) == 16L)
        check(text(36) == "data" && uint(40, 4) == samples.toLong() * 2)
    }
    private fun digest(raw: ByteArray) = MessageDigest.getInstance("SHA-256").digest(raw)
        .joinToString("") { "%02x".format(it.toInt() and 255) }
}

/** Independent TEST oracle, never imports production ASR normalizers or predicted text. */
internal object TinyAsrFunctionalScorer {
    data class Fixture(val id: String, val samples: Int, val wavSha256: String,
        val reference: String, val referenceSha256: String, val referenceWords: Int,
        val expectedTokens: List<String>) {
        val wavBytes: Int get() = 44 + samples * 2
    }
    val fixtures = listOf(
        Fixture("2748271454336404184", 126720,
            "5ebf38df8fbe318e63a2aec0c0444aaadf55752ccd342310a8ac000e2fe7475c",
            "Растения производят кислород, которым дышит человек, и поглощают углекислый газ, который человек выдыхает.",
            "183e435a6a49131346c8ea88f82d45be4e6620f125b34f3e1020ec1f36caf3da", 13,
            "растения производят кислород которым дышит человек и поглощают углекислый газ который человек выдыхает".split(' ')),
        Fixture("14610734559188726108", 117120,
            "c9088ff53e36246953f333decf954a30ce334916045ad7e1c7301decb71463a0",
            "Целые 20 процентов воды, поступаемой из рек нашей планеты в океаны, текут из Амазонки.",
            "1dade9da1cca854f9ebf8738fd89afd8fc17fc7142cd0ed9638e168eca919bff", 14,
            "целые двадцать процентов воды поступаемой из рек нашей планеты в океаны текут из амазонки".split(' ')),
        Fixture("17803055845019276075", 136320,
            "ceff1a32e15dbacb3070554870438ccce5e075f88737cc5f1398762f7b95a280",
            "Древние культуры и племена начали оставлять их себе, чтобы иметь под рукой молоко, шерсть, мясо и шкуру.",
            "c90ec30752678b3b697e3cf56aa42f386b573c14a6151f646c2c49e3662ea430", 17,
            "древние культуры и племена начали оставлять их себе чтобы иметь под рукой молоко шерсть мясо и шкуру".split(' ')),
    )
    data class Score(val referenceTokens: List<String>, val transcriptTokens: List<String>,
        val edits: Int, val validRussian: Boolean, val clipPassed: Boolean)
    fun checkedReference(fixture: Fixture): List<String> {
        val hash = MessageDigest.getInstance("SHA-256").digest(fixture.reference.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        check(hash == fixture.referenceSha256)
        val tokens = normalize(fixture.reference)
        check(tokens == fixture.expectedTokens && tokens.size == fixture.referenceWords)
        return tokens
    }
    fun score(fixture: Fixture, transcript: String): Score {
        val reference = checkedReference(fixture)
        val valid = transcript.isNotBlank() && transcript.length <= 4096 && transcript.codePoints()
            .anyMatch { cp -> cp in 'А'.code..'я'.code || cp == 'Ё'.code || cp == 'ё'.code }
        val tokens = if (transcript.length <= 4096) normalize(transcript) else emptyList()
        val edits = distance(reference, tokens)
        return Score(reference, tokens, edits, valid, valid && edits * 100 <= reference.size * 35)
    }
    fun normalize(text: String): List<String> {
        val folded = Normalizer.normalize(text, Normalizer.Form.NFC).lowercase(Locale.ROOT)
        val numeric = whitespaceTokens(folded).map { token ->
            val cp = token.codePoints().toArray()
            var first = 0
            var end = cp.size
            while (first < end && punctuation(cp[first])) first++
            while (end > first && punctuation(cp[end - 1])) end--
            if (String(cp, first, end - first) == "20") {
                String(cp, 0, first) + "двадцать" + String(cp, end, cp.size - end)
            } else token
        }.joinToString(" ")
        val spaced = StringBuilder()
        numeric.codePoints().forEach { cp -> spaced.appendCodePoint(if (punctuation(cp)) 32 else cp) }
        return whitespaceTokens(spaced.toString())
    }
    private fun whitespaceTokens(text: String): List<String> {
        val tokens = ArrayList<String>()
        val word = StringBuilder()
        text.codePoints().forEach { cp ->
            if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) {
                if (word.isNotEmpty()) { tokens += word.toString(); word.setLength(0) }
            } else word.appendCodePoint(cp)
        }
        if (word.isNotEmpty()) tokens += word.toString()
        return tokens
    }
    private fun punctuation(cp: Int) = when (Character.getType(cp)) {
        Character.CONNECTOR_PUNCTUATION.toInt(), Character.DASH_PUNCTUATION.toInt(),
        Character.START_PUNCTUATION.toInt(), Character.END_PUNCTUATION.toInt(),
        Character.INITIAL_QUOTE_PUNCTUATION.toInt(), Character.FINAL_QUOTE_PUNCTUATION.toInt(),
        Character.OTHER_PUNCTUATION.toInt() -> true
        else -> false
    }
    fun distance(reference: List<String>, hypothesis: List<String>): Int {
        var previous = IntArray(hypothesis.size + 1) { it }
        for (i in reference.indices) {
            val current = IntArray(hypothesis.size + 1)
            current[0] = i + 1
            for (j in hypothesis.indices) current[j + 1] = minOf(current[j] + 1,
                previous[j + 1] + 1, previous[j] + if (reference[i] == hypothesis[j]) 0 else 1)
            previous = current
        }
        return previous[hypothesis.size]
    }
}
