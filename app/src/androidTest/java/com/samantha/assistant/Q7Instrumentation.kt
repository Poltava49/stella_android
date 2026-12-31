package com.samantha.assistant

import android.app.ActivityManager
import android.app.Instrumentation
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import com.samantha.core.WebSearchSummaryParseResult
import com.samantha.core.WebSearchSummaryPolicy
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipFile

/** Explicit one-shot synthetic quality harness. Not discovered by the default JUnit runner. */
class Q7Instrumentation : Instrumentation() {
    private lateinit var arguments: Bundle
    private var entered = 0L
    private val collectionErrors = JSONArray()
    private fun remaining() = 1_200_000L - (SystemClock.elapsedRealtime() - entered)
    override fun onCreate(arguments: Bundle?) { this.arguments = checkNotNull(arguments); entered = SystemClock.elapsedRealtime(); start() }
    override fun onStart() {
        var run: JSONObject? = null
        var artifacts: Q7Protocol.Artifacts? = null
        var outcome = "STOPPED"
        try {
            val id = required("run_id", "[0-9a-f]{32}")
            artifacts = Q7Protocol.Artifacts(File(targetContext.noBackupFilesDir, "q7-runs"), id)
            val approval = File(artifacts.directory, "approval.txt"); check(!approval.exists())
            val fixtures = Q7Protocol.fixtures(context.assets.open("q7-inputs.json").use { it.readBytes() })
            val pendingPins = JSONObject()
            listOf("model_bytes", "model_sha256", "model_revision", "fixture_manifest_sha256", "source_revision", "source_manifest_sha256",
                "app_apk_sha256", "test_apk_sha256", "native_library_sha256", "native_source_revision", "device_fingerprint", "device_api",
                "device_abi", "device_ram_bytes", "top_k", "top_p", "temperature", "seed", "context", "batch", "max_tokens", "deadline_ms", "output_cap_bytes")
                .forEach { pendingPins.put(it, JSONObject.NULL) }
            pendingPins.put("prompts", Q7Protocol.promptPins(fixtures))
            run = JSONObject().put("schema_version", 1).put("run_id", id).put("state", "PREPARING")
                .put("pins", pendingPins).put("results", Q7Protocol.initialResults())
            artifacts.checkpoint(run)
            val modelDir = File(checkNotNull(arguments.getString("model_dir"))).canonicalFile
            check(modelDir.isDirectory && modelDir.parentFile == targetContext.noBackupFilesDir.canonicalFile)
            val model = File(modelDir, "qwen3.gguf")
            check(model.length() == Q7Protocol.MODEL_BYTES)
            val actualModelHash = Q7Protocol.hash(model.inputStream()); check(actualModelHash == Q7Protocol.MODEL_SHA)
            LocalModelStore(modelDir).verify { remaining() <= 0 }
            val appInfo = targetContext.applicationInfo
            val abi = Build.SUPPORTED_ABIS.first()
            val nativeHash = ZipFile(appInfo.sourceDir).use { zip ->
                Q7Protocol.hash(zip.getInputStream(checkNotNull(zip.getEntry("lib/$abi/libsamantha_llm.so"))))
            }
            val memory = ActivityManager.MemoryInfo()
            (targetContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
            val pins = JSONObject().put("model_bytes", model.length()).put("model_sha256", actualModelHash)
                .put("model_revision", Q7Protocol.MODEL_REVISION).put("fixture_manifest_sha256", Q7Protocol.INPUT_SHA)
                .put("source_revision", required("source_revision", "[0-9a-f]{40}"))
                .put("source_manifest_sha256", required("source_manifest_sha256", "[0-9a-f]{64}"))
                .put("app_apk_sha256", Q7Protocol.hash(File(appInfo.sourceDir).inputStream()))
                .put("test_apk_sha256", Q7Protocol.hash(File(context.applicationInfo.sourceDir).inputStream()))
                .put("native_library_sha256", nativeHash).put("native_source_revision", Q7Protocol.NATIVE_REVISION)
                .put("device_fingerprint", Build.FINGERPRINT).put("device_api", Build.VERSION.SDK_INT)
                .put("device_abi", abi).put("device_ram_bytes", memory.totalMem)
                .put("top_k", 20).put("top_p", 0.8).put("temperature", 0.7).put("seed", 42)
                .put("context", 2048).put("batch", 128).put("max_tokens", 256).put("deadline_ms", 120000)
                .put("output_cap_bytes", 4096).put("prompts", Q7Protocol.promptPins(fixtures))
            check(Build.FINGERPRINT.isNotEmpty() && memory.totalMem > 0)
            run.put("pins", pins)
            val frozen = artifacts.checkpoint(run)
            val approvedDigest = Q7Protocol.hash(frozen)
            while (!approval.exists()) { check(remaining() > 0); Thread.sleep(100) }
            check(approval.length() in 64..65)
            check(approval.readText(Charsets.US_ASCII).removeSuffix("\n") == approvedDigest)
            check(File(artifacts.directory, "run.json").readBytes().contentEquals(frozen))
            check(remaining() > 0)
            artifacts.start(); run.put("state", "RUNNING"); artifacts.checkpoint(run)
            for ((index, fixture) in fixtures.withIndex()) {
                check(remaining() > 0)
                if (!execute(fixture, modelDir, run.getJSONArray("results").getJSONObject(index), run, artifacts)) break
            }
            outcome = if ((0 until 7).all { run.getJSONArray("results").getJSONObject(it).getString("phase") == "SETTLED" }) "COMPLETED" else "STOPPED"
        } catch (_: Throwable) {
            // Synthetic redacted infrastructure classification; never write private exception text.
            collectionErrors.put(JSONObject().put("scope", "invocation").put("code", "INFRASTRUCTURE_FAILURE"))
            outcome = "STOPPED"
        } finally {
            try {
                if (run != null && artifacts != null) {
                    run.put("state", outcome)
                    val raw = artifacts.checkpoint(run)
                    val report = JSONObject().put("run_id", run.getString("run_id")).put("run_json_sha256", Q7Protocol.hash(raw))
                        .put("outer_elapsed_ms", SystemClock.elapsedRealtime() - entered).put("state", outcome)
                        .put("frozen_binaries", run.getJSONObject("pins")).put("errors", collectionErrors)
                        .put("checkpoint_count", artifacts.directory.listFiles()?.count { it.name.startsWith("checkpoint-") } ?: 0)
                    val file = File(artifacts.directory, "collection.json"); check(file.createNewFile())
                    file.writeText(report.toString() + "\n")
                }
            } finally { finish(if (outcome == "COMPLETED") 0 else 1, Bundle().apply { putString("q7_state", outcome) }) }
        }
    }
    private fun required(key: String, regex: String): String = checkNotNull(arguments.getString(key)).also { check(it.matches(Regex(regex))) }
    private fun <T> main(action: () -> T): T {
        val result = AtomicReference<T>(); val failure = AtomicReference<Throwable>()
        runOnMainSync { try { result.set(action()) } catch (caught: Throwable) { failure.set(caught) } }
        failure.get()?.let { throw it }; return result.get()
    }
    private fun execute(fixture: Q7Protocol.Fixture, modelDir: File, record: JSONObject, run: JSONObject, artifacts: Q7Protocol.Artifacts): Boolean {
        var source: Q7Sources? = null
        var local: LocalLlmCoordinator? = null
        var owner: Long? = null
        var ticket: SummaryTicket? = null
        var begun = 0L
        var primary: Throwable? = null
        var cleanupFailure: Throwable? = null
        var shutdown = false
        try {
            val currentSource = Q7Sources(this, fixture, ::remaining)
            source = currentSource
            currentSource.prepare(fixture.query.value)
            local = LocalLlmCoordinator(targetContext.applicationContext as android.app.Application, LocalModelStore(modelDir))
            val coordinator = local
            val currentOwner = coordinator.subscribe { _, text -> check(text == null) }
            owner = currentOwner
            val final = AtomicReference<SummaryTerminal>()
            val settled = CountDownLatch(1)
            begun = SystemClock.elapsedRealtime()
            record.put("phase", "RUNNING").put("attempt", 1)
            artifacts.checkpoint(run)
            val admission = main {
                check(currentSource.current())
                coordinator.summarize(currentOwner, fixture.prompt, currentSource.access, { _, event ->
                    if (event is SummaryEvent.Finished) { check(final.compareAndSet(null, event.terminal)); settled.countDown() }
                })
            }
            when (admission) {
                is SummaryAdmission.Rejected -> record.put("terminal", "REJECTED").put("error_code", "ADMISSION_REJECTED")
                is SummaryAdmission.Accepted -> {
                    ticket = admission.ticket
                    check(remaining() > 0 && settled.await(remaining().coerceAtLeast(1), TimeUnit.MILLISECONDS))
                    val terminal = checkNotNull(final.get())
                    val name = when (terminal) {
                        is SummaryTerminal.Generated -> "Generated"
                        SummaryTerminal.Cancelled -> "Cancelled"
                        SummaryTerminal.OutputLimit -> "OutputLimit"
                        SummaryTerminal.GenerationLimit -> "GenerationLimit"
                        SummaryTerminal.ResourceLimit -> "ResourceLimit"
                        SummaryTerminal.EngineFailure -> "EngineFailure"
                        SummaryTerminal.CleanupUnknown -> "CleanupUnknown"
                        SummaryTerminal.Withdrawn -> "Withdrawn"
                    }
                    record.put("terminal", name)
                    if (terminal is SummaryTerminal.Generated) {
                        main { check(currentSource.current()) }
                        val encoded = Charsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                            .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(terminal.finalText))
                        check(encoded.remaining() <= 4096)
                        val bytes = ByteArray(encoded.remaining()); encoded.get(bytes)
                        try { record.put("raw_final", terminal.finalText).put("raw_final_sha256", Q7Protocol.hash(bytes)) } finally { bytes.fill(0) }
                        when (val parsed = WebSearchSummaryPolicy.parseFinal(fixture.prompt, terminal.finalText)) {
                            is WebSearchSummaryParseResult.Ready -> record.put("parse", "READY")
                            WebSearchSummaryParseResult.Insufficient -> record.put("parse", "INSUFFICIENT_SOURCE_CONTENT")
                            is WebSearchSummaryParseResult.Rejected -> record.put("parse", parsed.error.name).put("error_code", parsed.error.name)
                        }
                    } else record.put("error_code", when (terminal) {
                        SummaryTerminal.Cancelled -> "CANCELLED"; SummaryTerminal.OutputLimit -> "OUTPUT_LIMIT"
                        SummaryTerminal.GenerationLimit -> "GENERATION_LIMIT"; SummaryTerminal.ResourceLimit -> "RESOURCE_LIMIT"
                        SummaryTerminal.EngineFailure -> "ENGINE_FAILURE"; SummaryTerminal.CleanupUnknown -> "CLEANUP_UNKNOWN"
                        else -> "WITHDRAWN"
                    })
                    check(terminal !== SummaryTerminal.CleanupUnknown)
                }
            }
        } catch (failure: Throwable) {
            primary = failure
            collectionErrors.put(JSONObject().put("scope", fixture.id).put("code", "INFRASTRUCTURE_FAILURE"))
        }
        finally {
            fun cleanup(action: () -> Unit) {
                try { action() } catch (failure: Throwable) {
                    collectionErrors.put(JSONObject().put("scope", fixture.id).put("code", "CLEANUP_FAILURE"))
                    val previous = primary ?: cleanupFailure
                    if (previous != null && previous !== failure) previous.addSuppressed(failure) else cleanupFailure = failure
                }
            }
            cleanup { local?.let { c -> owner?.let { o -> ticket?.let { c.cancelSummary(o, it) } } } }
            cleanup { local?.let { c -> owner?.let { c.unsubscribe(it) } } }
            cleanup { local?.shutdownForTests(); shutdown = true }
            cleanup { source?.detach() }
        }
        if (record.getInt("attempt") == 1) {
            record.put("elapsed_ms", (SystemClock.elapsedRealtime() - begun).coerceAtLeast(0))
            if (primary == null && cleanupFailure == null && shutdown) record.put("phase", "SETTLED").put("cleanup", "CONFIRMED")
            else {
                record.put("phase", "UNKNOWN").put("cleanup", "UNKNOWN")
                    .put("raw_final", JSONObject.NULL).put("raw_final_sha256", JSONObject.NULL).put("parse", JSONObject.NULL)
                if (record.isNull("error_code")) record.put("error_code", "INFRASTRUCTURE_FAILURE")
            }
        }
        val safe = primary == null && cleanupFailure == null && shutdown
        if (safe) artifacts.checkpoint(run)
        else run.put("state", "STOPPED") // Outer finally writes the single terminal checkpoint.
        return safe
    }
}
