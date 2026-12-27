package com.samantha.assistant

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.CapturedPcm
import com.samantha.core.TranscriptAssembler
import com.samantha.core.TranscriptLimitException
import java.io.Closeable
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.zip.ZipFile
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.vosk.LibVosk
import org.vosk.Model
import org.vosk.Recognizer

/** Temporary public API mirror; does not execute the private production decoder. */
@RunWith(AndroidJUnit4::class)
class VoskPublicBoundaryProbeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private var stage = "gates"
    private var pcmWiped = true
    private var chunkWiped = true
    private fun valid(ok: Boolean) { check(ok) { "Invalid public boundary" } }
    private fun stop() { if (Thread.currentThread().isInterrupted) throw CancellationException() }
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun sha(text: String) = hash(text.toByteArray(Charsets.UTF_8))
    private fun json(kind: String, vararg fields: Pair<String, Any?>): JSONObject = JSONObject().put("kind", kind).apply {
        fields.forEach { (key, value) -> put(key, value ?: JSONObject.NULL) }
    }
    private fun bounded(text: String) { valid(text.toByteArray(Charsets.UTF_8).size <= 1024) }
    private fun schema(o: JSONObject) {
        fun keys(value: JSONObject, expected: String) = valid(value.keys().asSequence().toSet() == expected.split(' ').toSet())
        val kind = o.get("kind"); require(kind is String)
        val fields = when (kind) {
            "header" -> "kind runtime aarSha nativeSha modelArchiveSha sourceConfigSha derivedConfigSha fixtureSha pcmSha sdk abis chunkBytes maxPairs maxDecodes timeoutMs maxRecords maxBytes jsonLimit textLimit"
            "accept" -> "kind pair side chunk offset count accepted"
            "result", "final" -> "kind pair side chunk consumed raw rawSha text textSha"
            "assembled" -> "kind pair side text sha"
            "pair" -> "kind pair equal firstObservable firstText"
            "error" -> "kind stage category"
            "summary" -> "kind status pairsCompleted decodesCompleted limits"
            "cleanup" -> "kind pcmWiped chunkWiped ownedDirsRemoved"
            else -> error("Schema")
        }
        keys(o, fields)
        val ints = setOf("pair", "chunk", "offset", "count", "consumed", "sdk", "chunkBytes", "maxPairs", "maxDecodes", "timeoutMs", "maxRecords", "maxBytes", "jsonLimit", "textLimit", "pairsCompleted", "decodesCompleted")
        val bools = setOf("accepted", "equal", "pcmWiped", "chunkWiped", "ownedDirsRemoved")
        for (key in fields.split(' ')) {
            val value = o.get(key)
            when {
                key in ints -> require(value is Int)
                key in bools -> require(value is Boolean)
                key == "abis" -> valid(value is JSONArray && value.length() == 1 && value.get(0) == "x86_64")
                key == "firstObservable" || key == "firstText" -> if (value !== JSONObject.NULL) {
                    require(value is JSONObject); keys(value, "phase chunk consumed")
                    require(value.get("chunk") is Int && value.get("consumed") is Int && value.get("phase") is String)
                    valid(value.getString("phase") in if (key == "firstText") listOf("result", "final") else listOf("accept", "result", "final"))
                }
                else -> require(value is String)
            }
        }
        if (o.has("pair")) valid(o.getInt("pair") in 1..8)
        if (o.has("side")) valid(o.getString("side") in listOf("first", "second"))
        for (key in listOf("raw", "text")) if (o.has(key)) bounded(o.getString(key))
        for (key in fields.split(' ').filter { it.endsWith("Sha") || it == "sha" }) valid(o.getString(key).matches(Regex("[0-9a-f]{64}")))
        if (kind == "error") {
            valid(o.getString("stage") in listOf("gates", "assets", "model", "recognizer", "accept", "result", "final", "assemble", "trace", "compare", "emit", "cleanup"))
            valid(o.getString("category") in listOf("UnsatisfiedLinkError", "ExceptionInInitializerError", "NumberFormatException", "SecurityException", "CancellationException", "TranscriptLimitException", "IllegalStateException", "IllegalArgumentException", "IOException", "JSONException", "Other"))
        }
        if (kind == "summary") valid(o.getString("status") in listOf("DIVERGENCE_OBSERVED", "INCONCLUSIVE", "INVALID") && o.getString("limits") == "Public API only; observer effect; cause UNKNOWN")
    }
    private fun tagged(pass: Pass, pair: Int, side: String): Pass = Pass(pass.events.map { JSONObject(it.toString()).put("pair", pair).put("side", side) }, pass.assembled)
    private inner class Sink(private val output: (String) -> Unit) {
        var records = 0
        var bytes = 0
        fun add(record: JSONObject, terminal: Boolean = false) {
            schema(record)
            val line = "SAMANTHA_PUBLIC_BOUNDARY $record"
            val size = line.toByteArray(Charsets.UTF_8).size + 1
            check(size - 1 < 3500 && records + 1 <= if (terminal) 2400 else 2396)
            check(bytes + size <= if (terminal) 8388608 else 8372224)
            records++; bytes += size; output(line)
        }
    }
    private interface Api : Closeable {
        fun accept(bytes: ByteArray, count: Int): Boolean
        fun result(): String
        fun finalResult(): String
    }
    private data class Pass(val events: List<JSONObject>, val assembled: String)
    private fun returned(kind: String, pair: Int, side: String, chunk: Int, consumed: Int, raw: String): JSONObject {
        bounded(raw)
        val text = JSONObject(raw).get("text")
        require(text is String)
        bounded(text)
        return json(kind, "pair" to pair, "side" to side, "chunk" to chunk, "consumed" to consumed,
            "raw" to raw, "text" to text)
    }
    private fun loop(pcm: CapturedPcm, pair: Int, side: String, factory: () -> Api,
        cancel: () -> Unit = { stop() }, events: MutableList<JSONObject> = mutableListOf()): Pass {
        val chunk = ByteArray(3200)
        val assembler = TranscriptAssembler()
        pcmWiped = false; chunkWiped = false
        try {
            cancel()
            factory().use { api ->
                var offset = 0
                while (offset < pcm.byteCount) {
                    stage = "accept"; cancel()
                    val count = minOf(3200, pcm.byteCount - offset)
                    pcm.bytes.copyInto(chunk, 0, offset, offset + count)
                    val accepted = api.accept(chunk, count)
                    events.add(json("accept", "pair" to pair, "side" to side, "chunk" to offset / 3200,
                        "offset" to offset, "count" to count, "accepted" to accepted))
                    if (accepted) {
                        stage = "result"
                        val event = returned("result", pair, side, offset / 3200, offset + count, api.result())
                        events.add(event); stage = "assemble"; assembler.appendFinal(event.getString("text"))
                    }
                    offset += count
                }
                stage = "final"; cancel()
                val event = returned("final", pair, side, 71, pcm.byteCount, api.finalResult())
                events.add(event); stage = "assemble"
                val text = assembler.finish(event.getString("text")); bounded(text); cancel()
                events.add(json("assembled", "pair" to pair, "side" to side, "text" to text))
                return Pass(events.toList(), text)
            }
        } finally {
            pcm.bytes.fill(0); chunk.fill(0)
            pcmWiped = pcm.bytes.all { it == 0.toByte() }; chunkWiped = chunk.all { it == 0.toByte() }
            valid(pcmWiped && chunkWiped)
            // Api.use has completed (including close) before these hashes, on every path.
            finishHashes(events)
        }
    }
    private fun finishHashes(events: List<JSONObject>) {
        for (event in events) when (event.getString("kind")) {
            "result", "final" -> event.put("rawSha", sha(event.getString("raw"))).put("textSha", sha(event.getString("text")))
            "assembled" -> event.put("sha", sha(event.getString("text")))
        }
    }
    private fun <T> own(pcm: CapturedPcm, body: (CapturedPcm) -> T): T {
        pcmWiped = false
        try { return body(pcm) } finally {
            pcm.bytes.fill(0)
            pcmWiped = pcm.bytes.all { it == 0.toByte() }
            valid(pcmWiped)
        }
    }
    private fun validate(pass: Pass, pair: Int = pass.events.first().getInt("pair"), side: String = pass.events.first().getString("side")) {
        for (event in pass.events) {
            schema(event)
            valid(event.getInt("pair") == pair && event.getString("side") == side)
        }
        val replay = TranscriptAssembler()
        var index = 0
        for (chunk in 0..70) {
            val a = pass.events[index++]
            valid(a.getString("kind") == "accept" && a.getInt("chunk") == chunk && a.getInt("offset") == chunk * 3200)
            val count = minOf(3200, 226560 - chunk * 3200); valid(a.getInt("count") == count)
            if (a.getBoolean("accepted")) {
                val r = pass.events[index++]
                validateReturn(r, "result", chunk, chunk * 3200 + count)
                replay.appendFinal(r.getString("text"))
            }
        }
        val f = pass.events[index++]; validateReturn(f, "final", 71, 226560)
        val assembled = pass.events[index++]
        valid(index == pass.events.size && assembled.getString("kind") == "assembled")
        val text = replay.finish(f.getString("text"))
        bounded(text)
        valid(text == pass.assembled && assembled.getString("text") == text && assembled.getString("sha") == sha(text))
    }
    private fun validateReturn(r: JSONObject, kind: String, chunk: Int, consumed: Int) {
        valid(r.getString("kind") == kind && r.getInt("chunk") == chunk && r.getInt("consumed") == consumed)
        val raw = r.getString("raw"); val text = r.getString("text"); bounded(raw); bounded(text)
        valid(JSONObject(raw).get("text") == text && r.getString("rawSha") == sha(raw) && r.getString("textSha") == sha(text))
    }
    private fun compare(first: Pass, second: Pass, pair: Int): JSONObject {
        validate(first, pair, "first"); validate(second, pair, "second")
        var observable: JSONObject? = null
        var text: JSONObject? = null
        fun at(phase: String, chunk: Int, consumed: Int) = JSONObject().put("phase", phase).put("chunk", chunk).put("consumed", consumed)
        for (chunk in 0..71) {
            val left = first.events.filter { it.optInt("chunk", -1) == chunk }
            val right = second.events.filter { it.optInt("chunk", -1) == chunk }
            if (chunk < 71 && left[0].getBoolean("accepted") != right[0].getBoolean("accepted") && observable == null)
                observable = at("accept", chunk, minOf(226560, (chunk + 1) * 3200))
            val l = left.firstOrNull { it.getString("kind") in listOf("result", "final") }
            val r = right.firstOrNull { it.getString("kind") in listOf("result", "final") }
            if (l != null && r != null) {
                if (l.getString("raw") != r.getString("raw") && observable == null) observable = at(l.getString("kind"), chunk, l.getInt("consumed"))
                if (l.getString("text") != r.getString("text") && text == null) text = at(l.getString("kind"), chunk, l.getInt("consumed"))
            }
        }
        return json("pair", "pair" to pair, "equal" to (first.assembled == second.assembled), "firstObservable" to observable, "firstText" to text)
    }
    private fun runPairs(next: (Int, String) -> Pass, paired: (JSONObject) -> Unit): String {
        for (pair in 1..8) {
            val first = next(pair, "first"); val second = next(pair, "second")
            stage = "compare"; val result = compare(first, second, pair); paired(result)
            if (!result.getBoolean("equal")) return "DIVERGENCE_OBSERVED"
        }
        return "INCONCLUSIVE"
    }
    private fun retain(previous: Pair<String, String>?, at: String, t: Throwable) = previous ?: (at to category(t))
    private fun category(t: Throwable): String = when (t) {
        is UnsatisfiedLinkError -> "UnsatisfiedLinkError"
        is ExceptionInInitializerError -> "ExceptionInInitializerError"
        is NumberFormatException -> "NumberFormatException"
        is SecurityException -> "SecurityException"
        is CancellationException -> "CancellationException"
        is TranscriptLimitException -> "TranscriptLimitException"
        is IllegalStateException -> "IllegalStateException"
        is IllegalArgumentException -> "IllegalArgumentException"
        is java.io.IOException -> "IOException"
        is org.json.JSONException -> "JSONException"
        else -> "Other"
    }
    private fun synthetics() {
        fun rejected(action: () -> Unit) { var failed = false; try { action() } catch (_: Throwable) { failed = true }; valid(failed) }
        class Fake(val branch: Int = 0, val extraBranch: Int = -1, val raw: String = "{\"text\":\" x \"}", val fail: String = "") : Api {
            var factories = 0; var accepts = 0; var results = 0; var finals = 0; var closes = 0
            override fun accept(bytes: ByteArray, count: Int): Boolean { check(closes == 0); if (fail == "accept") error("fake"); valid(count == if (accepts == 70) 2560 else 3200); val index = accepts++; return index == branch || index == extraBranch }
            override fun result(): String { check(closes == 0); results++; if (fail == "result") error("fake"); return raw }
            override fun finalResult(): String { check(closes == 0); finals++; if (fail == "final") error("fake"); return "{\"text\":\" end\"}" }
            override fun close() { closes++; valid(closes == 1); if (fail == "close") error("fake") }
        }
        fun run(api: Fake, cancel: () -> Unit = {}) = loop(CapturedPcm(ByteArray(226560) { 7 }, 226560), 1, "first", { api.factories++; api }, cancel)
        val earlyPcm = CapturedPcm(ByteArray(226560) { 7 }, 226560)
        var factories = 0
        val earlyCancel: () -> Unit = { throw CancellationException() }
        rejected { own(earlyPcm) { pcm -> earlyCancel(); loop(pcm, 1, "first", { factories++; Fake() }) } }
        valid(factories == 0 && pcmWiped && earlyPcm.bytes.all { it == 0.toByte() })
        fun compareFake(first: Pass, second: Pass, pair: Int) = compare(tagged(first, pair, "first"), tagged(second, pair, "second"), pair)
        val api = Fake(); val a = run(api); valid(api.accepts == 71 && api.results == 1 && api.finals == 1 && api.closes == 1)
        valid(compareFake(a, run(Fake()), 1).getBoolean("equal"))
        val rawOnly = compareFake(a, run(Fake(raw = "{ \"text\" : \" x \" }")), 1)
        valid(rawOnly.getBoolean("equal") && !rawOnly.isNull("firstObservable") && rawOnly.isNull("firstText"))
        val earlyRaw = a.events.map { JSONObject(it.toString()) }
        val raw = "{ \"text\": \" x \" }"
        earlyRaw[1].put("raw", raw).put("rawSha", sha(raw))
        valid(compareFake(a, Pass(earlyRaw, a.assembled), 1).getJSONObject("firstObservable").getInt("chunk") == 0)
        val shifted = compareFake(a, run(Fake(branch = 1)), 1)
        valid(shifted.getJSONObject("firstObservable").getString("phase") == "accept" && shifted.isNull("firstText"))
        valid(!compareFake(a, run(Fake(raw = "{\"text\":\"y\"}")), 1).getBoolean("equal"))
        for (failure in listOf("accept", "result", "final", "close")) { val f = Fake(fail = failure); rejected { run(f) }; valid(f.closes == 1 && pcmWiped && chunkWiped) }
        for (tick in listOf(1, 2, 72, 73, 74)) { var checks = 0; val f = Fake(); rejected { run(f) { if (++checks == tick) throw CancellationException() } }; valid(pcmWiped && chunkWiped && f.factories == if (tick == 1) 0 else 1); valid(f.closes == if (tick == 1) 0 else 1); valid(f.finals == if (tick == 74) 1 else 0) }
        for (raw in listOf("bad", "{}", "{\"text\":1}")) rejected { run(Fake(raw = raw)) }
        rejected { validate(Pass(a.events.drop(1), a.assembled)) }
        rejected { validate(Pass(a.events + a.events.last(), a.assembled)) }
        rejected { validate(Pass(a.events.reversed(), a.assembled)) }
        rejected { validate(Pass(a.events, "forged")) }
        for (field in listOf("offset", "count")) {
            val copy = a.events.map { JSONObject(it.toString()) }; copy[0].put(field, -1); rejected { validate(Pass(copy, a.assembled)) }
        }
        for (field in listOf("rawSha", "textSha", "text")) {
            val copy = a.events.map { JSONObject(it.toString()) }; copy[1].put(field, "forged"); rejected { validate(Pass(copy, a.assembled)) }
        }
        for ((key, value) in listOf("pair" to 2, "side" to "second", "accepted" to "true", "chunk" to "0", "offset" to 0.0, "extra" to 1)) {
            val copy = a.events.map { JSONObject(it.toString()) }; copy[0].put(key, value)
            rejected { validate(Pass(copy, a.assembled), 1, "first") }
        }
        val sequenceA = run(Fake(extraBranch = 2))
        val sequenceB = run(Fake(extraBranch = 3, raw = "{ \"text\": \" x \" }"))
        val chronological = compareFake(sequenceA, sequenceB, 1)
        valid(chronological.getJSONObject("firstObservable").getString("phase") == "result" && chronological.getJSONObject("firstObservable").getInt("chunk") == 0)
        var rawCalls = 0; var rawPairs = 0
        val rawStatus = runPairs({ pair, side -> rawCalls++; tagged(if (side == "first") a else run(Fake(raw = "{ \"text\":\" x \"}")), pair, side) }, { rawPairs++ })
        valid(rawStatus == "INCONCLUSIVE" && rawCalls == 16 && rawPairs == 8)
        var invalidCalls = 0; var invalidPairs = 0
        val invalidStatus = try { runPairs({ _, _ -> invalidCalls++; error("fake") }, { invalidPairs++ }) } catch (_: IllegalStateException) { "INVALID" }
        valid(invalidStatus == "INVALID" && invalidCalls == 1 && invalidPairs == 0)
        val factoryPcm = CapturedPcm(ByteArray(226560) { 7 }, 226560)
        var attempts = 0
        rejected { loop(factoryPcm, 1, "first", { attempts++; error("factory") }) }
        valid(attempts == 1 && pcmWiped && chunkWiped && factoryPcm.bytes.all { it == 0.toByte() })
        rejected { api.result() }; valid(api.closes == 1 && api.results == 1)
        val secondaryClose = Fake(fail = "close"); var primaryTicks = 0
        var caughtCategory = ""
        try { run(secondaryClose) { if (++primaryTicks == 2) throw CancellationException() } } catch (t: Throwable) { caughtCategory = category(t) }
        valid(caughtCategory == "CancellationException" && secondaryClose.closes == 1 && pcmWiped && chunkWiped)
        val primary = retain(null, "accept", CancellationException())
        valid(retain(primary, "cleanup", IllegalStateException()) == primary)
        bounded("я".repeat(512)); rejected { bounded("я".repeat(513)) }
        bounded("x".repeat(1024)); rejected { bounded("x".repeat(1025)) }
        val fakeLines = mutableListOf<String>(); val sink = Sink { fakeLines.add(it) }
        sink.add(json("assembled", "pair" to 1, "side" to "first", "text" to "\"".repeat(1024), "sha" to sha("\"".repeat(1024))))
        rejected { sink.add(json("error", "stage" to "trace", "category" to "x".repeat(3500))) }
        val cap = Sink {}; repeat(2396) { cap.add(json("error", "stage" to "trace", "category" to "Other")) }; rejected { cap.add(json("error", "stage" to "trace", "category" to "Other")) }; repeat(4) { cap.add(json("error", "stage" to "trace", "category" to "Other"), true) }; rejected { cap.add(json("error", "stage" to "trace", "category" to "Other"), true) }
        val byteCap = Sink {}; byteCap.bytes = 8372224
        rejected { byteCap.add(json("error", "stage" to "trace", "category" to "Other")) }; byteCap.add(json("error", "stage" to "trace", "category" to "Other"), true)
        for (mismatchAt in listOf(1, 8, 9)) {
            var calls = 0; var completed = 0
            val other = run(Fake(raw = "{\"text\":\"different\"}"))
            val outcome = runPairs({ pair, side -> calls++; tagged(if (pair == mismatchAt && side == "second") other else a, pair, side) }, { completed++ })
            valid(completed == minOf(mismatchAt, 8) && calls == completed * 2)
            valid(outcome == if (mismatchAt == 9) "INCONCLUSIVE" else "DIVERGENCE_OBSERVED")
        }
        valid(category(NumberFormatException()) == "NumberFormatException")
        valid(category(TranscriptLimitException()) == "TranscriptLimitException")
        valid(category(CancellationException()) == "CancellationException")
        val real = TranscriptAssembler(); real.appendFinal(" "); real.appendFinal(" a  b "); valid(real.finish(" c ") == "a  b c")
        valid(TranscriptAssembler().finish("x".repeat(4096)).length == 4096)
        rejected { TranscriptAssembler().finish("x".repeat(4097)) }
        println("SAMANTHA_PUBLIC_BOUNDARY_GUARDS verified")
    }

    @Test(timeout = 300000)
    fun boundedPublicBoundary() {
        val sink = Sink { println(it) }
        var owned: File? = null
        var failure: Pair<String, String>? = null
        var pairs = 0; var decodes = 0; var status = "INCONCLUSIVE"
        var pending = mutableListOf<JSONObject>()
        try {
            synthetics(); stage = "gates"; stop()
            valid(Build.VERSION.SDK_INT == 33 && Build.SUPPORTED_ABIS.contentEquals(arrayOf("x86_64")))
            val nativeSha = ZipFile(context.applicationInfo.sourceDir).use { apk -> apk.getInputStream(checkNotNull(apk.getEntry("lib/x86_64/libvosk.so"))).use { hash(it.readBytes()) } }
            valid(nativeSha == SO)
            val wav = instrumentation.context.assets.open("asr-fixture.wav").use { it.readBytes() }; valid(hash(wav) == WAV)
            fun fixture(): CapturedPcm = VoskOfflineDecoderTest::class.java.getDeclaredMethod("fixture").apply { isAccessible = true }.invoke(VoskOfflineDecoderTest()) as CapturedPcm
            val pcmSha = own(fixture()) { hash(it.bytes) }
            stage = "assets"
            val manifest = JSONObject(context.assets.open("model-manifest.json").use { it.readBytes().toString(Charsets.UTF_8) })
            valid(manifest.getString("archiveSha256") == ModelAssets.MODEL_SHA)
            val entries = manifest.getJSONArray("files"); valid(entries.length() == 14)
            val source = ModelAssets(context).prepare { Thread.currentThread().isInterrupted }
            val conf = File(source, CONF).readBytes(); valid(hash(conf) == SOURCE)
            val derived = conf + "--dither=0\n".toByteArray(Charsets.US_ASCII); valid(hash(derived) == DERIVED)
            val dir = File(context.cacheDir, "boundary-${UUID.randomUUID()}"); owned = dir; valid(dir.mkdir())
            repeat(14) { i ->
                stop(); val e = entries.getJSONObject(i); val path = e.getString("path")
                valid(path.isNotEmpty() && !path.startsWith('/') && path.split('/').none { it in listOf("", ".", "..") })
                val input = File(source, path); valid(input.length() == e.getLong("size") && hash(input.readBytes()) == e.getString("sha256"))
                val output = File(dir, path); valid(output.parentFile!!.isDirectory || output.parentFile!!.mkdirs()); input.copyTo(output)
                if (path == CONF) output.writeBytes(derived)
                valid(hash(output.readBytes()) == if (path == CONF) DERIVED else e.getString("sha256"))
            }
            sink.add(json("header", "runtime" to "com.alphacephei:vosk-android:0.3.75@aar", "aarSha" to AAR,
                "nativeSha" to nativeSha, "modelArchiveSha" to ModelAssets.MODEL_SHA, "sourceConfigSha" to SOURCE, "derivedConfigSha" to DERIVED,
                "fixtureSha" to WAV, "pcmSha" to pcmSha, "sdk" to 33, "abis" to JSONArray(listOf("x86_64")),
                "chunkBytes" to 3200, "maxPairs" to 8, "maxDecodes" to 16, "timeoutMs" to 300000,
                "maxRecords" to 2400, "maxBytes" to 8388608, "jsonLimit" to 1024, "textLimit" to 1024))
            LibVosk.vosk_set_log_level(-1)
            status = runPairs({ pair, side ->
                    pending = mutableListOf()
                    own(fixture()) { pcm ->
                    valid(pcm.byteCount == 226560 && hash(pcm.bytes) == pcmSha)
                    stage = "model"; stop()
                    val observation = MemoryResourceProbe.asrBegin()
                    val pass = loop(pcm, pair, side, {
                        stage = "model"
                        val model = Model(dir.absolutePath)
                        try {
                            stop(); stage = "recognizer"; val recognizer = Recognizer(model, 16000f)
                            object : Api {
                                override fun accept(bytes: ByteArray, count: Int) = recognizer.acceptWaveForm(bytes, count)
                                override fun result() = recognizer.result
                                override fun finalResult() = recognizer.finalResult
                                override fun close() { try { recognizer.close() } finally { model.close() } }
                            }
                        } catch (t: Throwable) { model.close(); throw t }
                    }, events = pending)
                    MemoryResourceProbe.asrClosed(observation)
                    decodes++; stage = "trace"; validate(pass, pair, side)
                    stage = "emit"; while (pending.isNotEmpty()) { sink.add(pending[0]); pending.removeAt(0) }
                    pass
                    }
            }, { result -> sink.add(result); pairs++ })
        } catch (t: Throwable) {
            failure = retain(failure, stage, t); status = "INVALID"
            try { while (pending.isNotEmpty()) { sink.add(pending[0]); pending.removeAt(0) } } catch (_: Throwable) { /* terminal reserve remains */ }
        } finally {
            val removed = try { owned?.let { it.deleteRecursively() && !it.exists() } ?: true } catch (_: Throwable) { false }
            if (!removed) { failure = retain(failure, "cleanup", RuntimeException()); status = "INVALID" }
            failure?.let { sink.add(json("error", "stage" to it.first, "category" to it.second), true) }
            sink.add(json("summary", "status" to status, "pairsCompleted" to pairs, "decodesCompleted" to decodes,
                "limits" to "Public API only; observer effect; cause UNKNOWN"), true)
            sink.add(json("cleanup", "pcmWiped" to pcmWiped, "chunkWiped" to chunkWiped, "ownedDirsRemoved" to removed), true)
        }
        if (failure != null) throw AssertionError("INVALID public boundary ${failure!!.first}:${failure!!.second}")
    }
    companion object {
        private const val CONF = "conf/mfcc.conf"
        private const val SO = "139c42691fae9f5a65c390c0a1311fac1fc9119be662469f32e1af6cefbe496f"
        private const val AAR = "ab2f8b91ac8051561aa325546b35fed9a68b36b8121bac5c6fb927525c4adfad"
        private const val SOURCE = "1e2228006d01d805ad1c267fee9f79709ca87ac51bd82b0e3f5c69ba543f0fc4"
        private const val DERIVED = "0fae68884a6bd62a86d0be65a7fd6e266de9262ea2ffb395e8a4561d8bf33ec0"
        private const val WAV = "d6e768803b3bc3afcb08326677f3bb872c9beeed29af40d3579bcc14e74484f8"
    }
}
