package com.samantha.assistant

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import java.io.StringReader
import org.json.JSONObject

/** Serialization and logging exist only in the instrumentation APK. */
internal object MemoryResourceProbeAssertions {
    private const val TAG = "SamanthaMemoryProbe"
    private val fields = setOf("v", "pid", "gen", "seq", "mono_ms", "wall_ms", "event", "stage", "provenance", "trim",
        "request_seq", "sample_start_ms", "sample_end_ms", "metrics", "status", "dropped")
    private val metricFields = setOf("rss_kib", "pss_kib", "native_alloc_bytes", "java_used_bytes", "os_avail_bytes",
        "os_total_bytes", "os_threshold_bytes", "os_low_memory")
    private val footerFields = setOf("v", "pid", "records", "dropped", "truncated")
    fun arm(context: Context, gen: Int) {
        try {
            val target = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
            if (context.applicationContext !== target) return
            if (MemoryResourceProbe.arm(target, gen)) {
                MemoryResourceProbe.boundary(MemoryProbeStage.SUITE_START)
                MemoryResourceProbe.boundary(MemoryProbeStage.TARGET_START)
            }
        } catch (_: Throwable) { /* Failed arming does not own another scope. */ }
    }
    fun reviewReady() { try { MemoryResourceProbe.reviewReady() } catch (_: Throwable) { /* Evidence remains incomplete. */ } }
    fun finishAndEmit(export: (MemoryProbeSnapshot) -> Unit = ::emit) {
        val epoch = MemoryResourceProbe.captureEpoch()
        if (epoch == 0L) return
        try {
            MemoryResourceProbe.boundary(MemoryProbeStage.TARGET_END, epoch)
            MemoryResourceProbe.boundary(MemoryProbeStage.SUITE_END, epoch)
            MemoryResourceProbe.finish(epoch)?.let(export)
        } catch (_: Throwable) { /* Never replace the original product outcome or print exception payload. */ }
        finally { MemoryResourceProbe.disarm(epoch) }
    }
    fun serialize(record: MemoryProbeRecord): String {
        val json = JSONObject()
        json.put("v", 1); json.put("pid", record.pid); json.put("gen", record.gen); json.put("seq", record.seq)
        json.put("mono_ms", record.mono); json.put("wall_ms", record.wall)
        json.put("event", if (record.request == null) "MARKER" else "SAMPLE")
        json.put("stage", record.stage.name); json.put("provenance", record.provenance.name)
        json.put("trim", record.trim ?: JSONObject.NULL); json.put("request_seq", record.request ?: JSONObject.NULL)
        json.put("sample_start_ms", record.start ?: JSONObject.NULL); json.put("sample_end_ms", record.end ?: JSONObject.NULL)
        val metrics = record.metrics
        json.put("metrics", if (metrics == null) JSONObject.NULL else JSONObject().apply {
            put("rss_kib", metrics.rss ?: JSONObject.NULL); put("pss_kib", metrics.pss ?: JSONObject.NULL)
            put("native_alloc_bytes", metrics.native ?: JSONObject.NULL); put("java_used_bytes", metrics.java ?: JSONObject.NULL)
            put("os_avail_bytes", metrics.available ?: JSONObject.NULL); put("os_total_bytes", metrics.total ?: JSONObject.NULL)
            put("os_threshold_bytes", metrics.threshold ?: JSONObject.NULL); put("os_low_memory", metrics.low ?: JSONObject.NULL)
        })
        json.put("status", record.status.name); json.put("dropped", record.dropped)
        return (json.toString() + "\n").also { validateRecord(it) }
    }
    private fun parse(line: String): Map<String, Any?> {
        require(line.endsWith("\n") && !line.dropLast(1).contains('\n'))
        fun readObject(reader: JsonReader): Map<String, Any?> {
            val result = LinkedHashMap<String, Any?>()
            reader.beginObject()
            while (reader.hasNext()) {
                val name = reader.nextName()
                require(!result.containsKey(name))
                result[name] = when (reader.peek()) {
                    JsonToken.NULL -> { reader.nextNull(); null }
                    JsonToken.BOOLEAN -> reader.nextBoolean()
                    JsonToken.STRING -> reader.nextString()
                    JsonToken.NUMBER -> { val value = reader.nextString(); require(value.matches(Regex("[0-9]+"))); value.toLong() }
                    JsonToken.BEGIN_OBJECT -> readObject(reader)
                    else -> error("Invalid diagnostic field")
                }
            }
            reader.endObject()
            return result
        }
        return JsonReader(StringReader(line)).use { reader ->
            val result = readObject(reader)
            require(reader.peek() == JsonToken.END_DOCUMENT)
            result
        }
    }
    private fun number(data: Map<String, Any?>, key: String, min: Long = 0, max: Long = Long.MAX_VALUE, nullable: Boolean = false) {
        val value = data[key]
        if (nullable && value == null) return
        require(value is Long && value in min..max)
    }
    fun validateRecord(line: String): Map<String, Any?> {
        require(line.toByteArray(Charsets.UTF_8).size <= 2048)
        val data = parse(line); require(data.keys == fields)
        number(data, "v", 1, 1); number(data, "pid", 1, Int.MAX_VALUE.toLong())
        number(data, "gen", 0, Int.MAX_VALUE.toLong()); number(data, "seq", 1, 64)
        number(data, "mono_ms"); number(data, "wall_ms"); number(data, "dropped", 0, Int.MAX_VALUE.toLong())
        number(data, "trim", 0, 100, true)
        require(MemoryProbeStage.values().any { it.name == data["stage"] })
        require(MemoryProbeProvenance.values().any { it.name == data["provenance"] })
        val stage = data["stage"]
        if (stage == "SUITE_START" || stage == "SUITE_END") require(data["gen"] == 0L) else require((data["gen"] as Long) > 0)
        val pressure = stage in setOf("APP_TRIM", "ACTIVITY_TRIM", "CONTROLLED_PRESSURE_BEGIN", "CONTROLLED_PRESSURE_END")
        if (!pressure) require(data["trim"] == null)
        val expectedProvenance = when (stage) {
            "APP_TRIM", "ACTIVITY_TRIM" -> "CALLBACK_UNKNOWN"
            "CONTROLLED_PRESSURE_BEGIN", "CONTROLLED_PRESSURE_END" -> "CONTROLLED_TEST"
            else -> "BOUNDARY"
        }
        require(data["provenance"] == expectedProvenance)
        when (data["event"]) {
            "MARKER" -> {
                require(data["status"] == "MARKED" || data["status"] == "LIMIT")
                require(data["metrics"] == null && data["request_seq"] == null && data["sample_start_ms"] == null && data["sample_end_ms"] == null)
            }
            "SAMPLE" -> {
                require(stage !in setOf("ACTIVITY_TRIM", "CONTROLLED_PRESSURE_BEGIN", "CONTROLLED_PRESSURE_END"))
                number(data, "request_seq", 1, 64)
                @Suppress("UNCHECKED_CAST") val metrics = data["metrics"] as? Map<String, Any?> ?: error("Missing metrics")
                require(metrics.keys == metricFields)
                for (field in metricFields - "os_low_memory") number(metrics, field, nullable = true)
                require(metrics["os_low_memory"] == null || metrics["os_low_memory"] is Boolean)
                val present = metrics.values.count { it != null }
                when (data["status"]) {
                    "OK" -> require(present == 8)
                    "PARTIAL" -> require(present in 1..7)
                    "UNAVAILABLE", "ERROR" -> require(present == 0)
                    "LIMIT" -> require(present == 0)
                    else -> error("Invalid sample status")
                }
                if (data["status"] == "LIMIT") {
                    number(data, "sample_start_ms", nullable = true)
                    require(data["sample_end_ms"] == null)
                    val start = data["sample_start_ms"] as Long?
                    if (start != null) require(start <= (data["mono_ms"] as Long))
                } else {
                    number(data, "sample_start_ms"); number(data, "sample_end_ms")
                    require((data["sample_start_ms"] as Long) <= (data["sample_end_ms"] as Long) &&
                        (data["sample_end_ms"] as Long) <= (data["mono_ms"] as Long))
                }
            }
            else -> error("Invalid event")
        }
        return data
    }
    fun validateCorrelation(records: List<Map<String, Any?>>) {
        val previous = HashMap<Long, Map<String, Any?>>()
        var mono = 0L; var pid: Long? = null; var generation: Long? = null; var dropped = 0L
        records.forEachIndexed { index, record ->
            require(record["seq"] == index.toLong() + 1)
            if (pid == null) pid = record["pid"] as Long
            require(pid == record["pid"] && (record["mono_ms"] as Long) >= mono)
            mono = record["mono_ms"] as Long
            val gen = record["gen"] as Long
            if (gen > 0) { if (generation == null) generation = gen; require(generation == gen) }
            require((record["dropped"] as Long) >= dropped); dropped = record["dropped"] as Long
            if (record["event"] == "SAMPLE") {
                val marker = previous[record["request_seq"]] ?: error("Orphan sample")
                require(marker["event"] == "MARKER" && marker["pid"] == record["pid"] &&
                    marker["gen"] == record["gen"] && marker["stage"] == record["stage"] &&
                    marker["trim"] == record["trim"] && marker["provenance"] == record["provenance"])
                val start = record["sample_start_ms"] as Long?
                if (start != null) require((marker["mono_ms"] as Long) <= start)
            }
            previous[record["seq"] as Long] = record
        }
    }
    fun validateFooter(line: String): Map<String, Any?> {
        require(line.toByteArray(Charsets.UTF_8).size <= 128)
        val footer = parse(line); require(footer.keys == footerFields)
        number(footer, "v", 1, 1); number(footer, "pid", 1, Int.MAX_VALUE.toLong())
        number(footer, "records", 0, 64); number(footer, "dropped", 0, Int.MAX_VALUE.toLong())
        require(footer["truncated"] is Boolean)
        if ((footer["dropped"] as Long) > 0) require(footer["truncated"] == true)
        return footer
    }
    /** Prefix admission is shared by real export and exact byte-limit fixtures. */
    fun boundedLines(lines: List<String>, pid: Int, dropped: Int, truncated: Boolean): List<String> {
        val accepted = ArrayList<String>(64); var bytes = 0
        for (line in lines) {
            val size = line.toByteArray(Charsets.UTF_8).size
            if (accepted.size == 64 || size > 2048 || bytes + size + 128 > 131072) break
            validateRecord(line); accepted.add(line); bytes += size
        }
        val records = accepted.map(::validateRecord)
        validateCorrelation(records)
        require(records.all { it["pid"] == pid.toLong() && (it["dropped"] as Long) <= dropped.toLong() })
        val lost = lines.size - accepted.size
        val totalDropped = (dropped.toLong() + lost).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val footer = JSONObject().apply {
            put("v", 1); put("pid", pid); put("records", accepted.size); put("dropped", totalDropped)
            put("truncated", truncated || lost > 0 || totalDropped > 0)
        }.toString()
        require(footer.length < 128)
        // Fixed reservation makes the total wire budget exact, including the final LF.
        accepted.add(footer.padEnd(127, ' ') + "\n")
        require(accepted.sumOf { it.toByteArray(Charsets.UTF_8).size } <= 131072)
        validateFooter(accepted.last())
        return accepted
    }
    fun lines(snapshot: MemoryProbeSnapshot): List<String> = boundedLines(snapshot.records.map(::serialize),
        snapshot.pid, snapshot.dropped, snapshot.truncated)
    fun emit(snapshot: MemoryProbeSnapshot) {
        for (line in lines(snapshot)) Log.i(TAG, line.removeSuffix("\n"))
    }
}
