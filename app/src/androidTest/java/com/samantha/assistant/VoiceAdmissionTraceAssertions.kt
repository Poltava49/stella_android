package com.samantha.assistant

import android.util.JsonReader
import android.util.JsonToken
import android.util.Log
import java.io.StringReader
import org.json.JSONObject

/** Export belongs only to the instrumentation APK. No production logger exists. */
internal object VoiceAdmissionTraceAssertions {
    private val fields = setOf("v", "gen", "seq", "ms", "pid", "host", "event", "origin", "stage", "reason", "trim", "phase", "status", "result", "current", "submitted", "cancelled", "permissions", "unlocked", "dropped", "first_cancel_seq")
    fun serialize(record: VoiceAdmissionTraceRecord): String {
        val json = JSONObject()
        json.put("v", record.v)
        json.put("gen", record.gen)
        json.put("seq", record.seq)
        json.put("ms", record.ms)
        json.put("pid", record.pid)
        json.put("host", record.host ?: JSONObject.NULL)
        json.put("event", record.event.name)
        json.put("origin", record.origin.name)
        json.put("stage", record.stage?.name ?: JSONObject.NULL)
        json.put("reason", record.reason?.name ?: JSONObject.NULL)
        json.put("trim", record.trim ?: JSONObject.NULL)
        json.put("phase", record.phase?.name ?: JSONObject.NULL)
        json.put("status", record.status?.name ?: JSONObject.NULL)
        json.put("result", record.result?.name ?: JSONObject.NULL)
        json.put("current", record.current ?: JSONObject.NULL)
        json.put("submitted", record.submitted ?: JSONObject.NULL)
        json.put("cancelled", record.cancelled ?: JSONObject.NULL)
        json.put("permissions", record.permissions ?: JSONObject.NULL)
        json.put("unlocked", record.unlocked ?: JSONObject.NULL)
        json.put("dropped", record.dropped)
        json.put("first_cancel_seq", record.first_cancel_seq ?: JSONObject.NULL)
        val line = json.toString() + "\n"
        require(line.toByteArray(Charsets.UTF_8).size <= 512)
        validate(line)
        return line
    }
    fun validate(line: String): JSONObject {
        require(line.endsWith("\n") && !line.dropLast(1).contains('\n'))
        val json = JSONObject()
        val seen = HashSet<String>()
        JsonReader(StringReader(line)).use { reader ->
            reader.beginObject()
            while (reader.hasNext()) {
                val name = reader.nextName()
                require(seen.add(name) && name in fields)
                when (reader.peek()) {
                    JsonToken.NULL -> { reader.nextNull(); json.put(name, JSONObject.NULL) }
                    JsonToken.BOOLEAN -> json.put(name, reader.nextBoolean())
                    JsonToken.STRING -> json.put(name, reader.nextString())
                    JsonToken.NUMBER -> {
                        val number = reader.nextString()
                        require(number.matches(Regex("-?[0-9]+")))
                        json.put(name, number.toLong())
                    }
                    else -> error("Nonprimitive trace field")
                }
            }
            reader.endObject()
            require(reader.peek() == JsonToken.END_DOCUMENT && seen == fields)
        }
        fun number(key: String, minimum: Long, maximum: Long, nullable: Boolean = false) {
            if (nullable && json.isNull(key)) return
            val value = json.get(key)
            require(value is Number && value.toLong() in minimum..maximum)
        }
        number("v", 1, 1); number("gen", 1, Int.MAX_VALUE.toLong())
        number("seq", 1, Int.MAX_VALUE.toLong()); number("ms", 0, Long.MAX_VALUE)
        number("pid", 1, Int.MAX_VALUE.toLong()); number("host", Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong(), true)
        number("trim", 0, 1000, true); number("dropped", 0, Int.MAX_VALUE.toLong())
        number("first_cancel_seq", 1, Int.MAX_VALUE.toLong(), true)
        for (key in listOf("current", "submitted", "cancelled", "permissions", "unlocked")) require(json.isNull(key) || json.get(key) is Boolean)
        require(VoiceAdmissionEvent.values().any { it.name == json.opt("event") })
        require(VoiceAdmissionOrigin.values().any { it.name == json.opt("origin") })
        require(json.isNull("stage") || VoiceAdmissionStage.values().any { it.name == json.opt("stage") })
        require(json.isNull("reason") || VoiceAdmissionReason.values().any { it.name == json.opt("reason") })
        require(json.isNull("phase") || com.samantha.core.DictationPhase.values().any { it.name == json.opt("phase") })
        require(json.isNull("status") || LocalLlmCoordinator.Status.values().any { it.name == json.opt("status") })
        require(json.isNull("result") || VoiceAdmissionResult.values().any { it.name == json.opt("result") })
        if (!json.isNull("trim")) {
            require(json.getString("event") == VoiceAdmissionEvent.CALLBACK.name)
            require((json.getString("origin") == VoiceAdmissionOrigin.APPLICATION.name &&
                json.opt("reason") == VoiceAdmissionReason.APP_TRIM.name) ||
                (json.getString("origin") == VoiceAdmissionOrigin.ACTIVITY.name &&
                json.opt("reason") == VoiceAdmissionReason.ACTIVITY_TRIM.name))
        }
        if (json.getString("event") != VoiceAdmissionEvent.TERMINAL.name) {
            require(json.getLong("dropped") == 0L && json.isNull("first_cancel_seq"))
        }
        if (!json.isNull("first_cancel_seq")) require(json.getLong("first_cancel_seq") < json.getLong("seq"))
        return json
    }
    /** Same test-finally path for the real scenario and controlled export failures. */
    fun finishAndEmit(context: VoiceAdmissionTraceContext, result: VoiceAdmissionResult,
        originalFailure: Throwable? = null, export: (VoiceAdmissionTraceSnapshot) -> Unit = ::emit) {
        try { export(VoiceAdmissionTrace.finish(context, result)) }
        catch (failure: Throwable) {
            if (originalFailure == null) throw failure
            if (failure !== originalFailure) originalFailure.addSuppressed(failure)
        }
    }
    fun emit(snapshot: VoiceAdmissionTraceSnapshot) {
        val lines = snapshot.records.map(::serialize)
        require(lines.sumOf { it.toByteArray(Charsets.UTF_8).size } <= 32768)
        for (line in lines) Log.i("SamanthaVoiceAdmission", line.removeSuffix("\n"))
    }
}
