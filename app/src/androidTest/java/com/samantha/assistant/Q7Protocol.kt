package com.samantha.assistant

import com.samantha.core.LocalAnswerPolicy
import com.samantha.core.SummarySourceData
import com.samantha.core.WebSearchQuery
import com.samantha.core.WebSearchSummaryPolicy
import com.samantha.core.WebSearchSummaryPreparation
import com.samantha.core.WebSummaryPrompt
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest

/** Synthetic-only closed records. Never serializes exception text or intermediate model bytes. */
internal object Q7Protocol {
    const val INPUT_SHA = "57a9ad332a8931bfa1b1130a26310c3a686a9106b2b6b3a02433d4eee5f69b39"
    const val MODEL_SHA = "d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5"
    const val MODEL_BYTES = 1282439264L
    const val MODEL_REVISION = "daeb8e2d528a760970442092f6bf1e55c3b659eb"
    const val NATIVE_REVISION = "6db905fd7330a1684474c418282effaf8f418a6a"
    class Fixture(val id: String, val query: WebSearchQuery, val sources: List<SummarySourceData>, val prompt: WebSummaryPrompt) {
        override fun toString() = "Q7Fixture"
    }
    fun hash(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    fun hash(input: InputStream): String = input.use {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(65536)
        while (true) { val count = it.read(buffer); if (count < 0) break; if (count > 0) digest.update(buffer, 0, count) }
        digest.digest().joinToString("") { "%02x".format(it) }
    }
    private fun keys(value: JSONObject, expected: Set<String>) = check(value.keys().asSequence().toSet() == expected)
    fun fixtures(raw: ByteArray): List<Fixture> {
        // Exact asset digest pins the entire duplicate-free approved JSON before JSONObject parsing.
        check(hash(raw) == INPUT_SHA)
        val root = JSONObject(raw.toString(Charsets.UTF_8)); keys(root, setOf("schema_version", "fixtures"))
        check(root.get("schema_version") == 1)
        val array = root.getJSONArray("fixtures"); check(array.length() == 7)
        return (0 until 7).map { index ->
            val entry = array.getJSONObject(index); keys(entry, setOf("id", "query", "sources"))
            val id = "Q%02d".format(index + 1); check(entry.getString("id") == id)
            val queryText = entry.getString("query"); val query = checkNotNull(WebSearchQuery.validate(queryText)); check(query.value == queryText)
            val sourcesJson = entry.getJSONArray("sources")
            val sources = (0 until sourcesJson.length()).map { position ->
                val source = sourcesJson.getJSONObject(position); keys(source, setOf("ordinal", "title", "excerpt"))
                val ordinal = source.getInt("ordinal"); check(source.getString("title") == "Источник $ordinal")
                SummarySourceData(ordinal, source.getString("title"), source.getString("excerpt"))
            }
            val prepared = WebSearchSummaryPolicy.prepare(query, sources) as WebSearchSummaryPreparation.Prepared
            Fixture(id, query, sources.toList(), prepared.prompt)
        }
    }
    fun promptPins(fixtures: List<Fixture>): JSONArray = JSONArray().apply {
        fixtures.forEach { fixture ->
            val wrapped = LocalAnswerPolicy.prompt(fixture.prompt.question)
            try {
                put(JSONObject().put("id", fixture.id)
                    .put("canonical_question_sha256", hash(fixture.prompt.question.toByteArray(Charsets.UTF_8)))
                    .put("wrapped_prompt_sha256", hash(wrapped)))
            } finally { wrapped.fill(0) }
        }
    }
    fun initialResults(): JSONArray = JSONArray().apply {
        for (index in 1..7) put(JSONObject().put("id", "Q%02d".format(index)).put("phase", "NOT_RUN").put("attempt", 0)
            .put("elapsed_ms", JSONObject.NULL).put("terminal", JSONObject.NULL).put("raw_final", JSONObject.NULL)
            .put("raw_final_sha256", JSONObject.NULL).put("parse", JSONObject.NULL).put("cleanup", "NOT_STARTED").put("error_code", JSONObject.NULL))
    }
    class Artifacts(parent: File, val id: String) {
        val directory: File
        private var sequence = 0
        init {
            check(id.matches(Regex("[0-9a-f]{32}")))
            check(parent.isDirectory || parent.mkdirs())
            directory = File(parent, id)
            check(directory.mkdir()) { "Run already exists" }
        }
        fun checkpoint(run: JSONObject): ByteArray {
            val raw = (run.toString() + "\n").toByteArray(Charsets.UTF_8)
            val archive = File(directory, "checkpoint-%03d.json".format(sequence++))
            check(archive.createNewFile())
            FileOutputStream(archive).use { it.write(raw); it.fd.sync() }
            val temporary = File(directory, "run.pending")
            check(temporary.createNewFile())
            FileOutputStream(temporary).use { it.write(raw); it.fd.sync() }
            check(temporary.renameTo(File(directory, "run.json")))
            return raw
        }
        fun start() { check(File(directory, "START").createNewFile()) { "Run already started" } }
    }
}
