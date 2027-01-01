package com.samantha.assistant

import java.io.OutputStream
import java.util.ArrayDeque
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal enum class DiagnosticFlag { YES, NO, UNKNOWN }
internal enum class DiagnosticArea { CAPTURE, TTS, WAKE, DOWNLOAD, SEARCH }
internal enum class DiagnosticFamily { SCO, BLE_HEADSET, WIRED_HEADSET, USB_HEADSET, A2DP, BUILTIN, OTHER }
internal enum class DiagnosticGate { LIFECYCLE, PERMISSIONS, UNLOCKED, SELECTED_ROUTE, DIAGNOSTIC_IDLE, MEMORY_IDLE, SEARCH_SETTLED, AUDIO_IDLE, INFERENCE_IDLE, AUDIO_CLEAN, INFERENCE_CLEAN, CONFIRMATION_CLEAR }
internal enum class DiagnosticStage { IDLE, CATALOG, CONNECTING, CAPTURING, RELEASING, DECODING, AWAITING_CONFIRMATION, SPEAKING, DOWNLOADING, SEARCHING, SETTLED, CANCELLED, FAILED, UNKNOWN }
internal enum class DiagnosticCode { NONE, READY, NO_DEVICE, DEVICE_LOST, ACCESS_DENIED, LOCKED, BUSY, QUARANTINED, ROUTE_REJECTED, SILENCED, TIMEOUT, USER_STOP, IO_ERROR, SECURITY_ERROR, INVALID_DATA, CLEANUP_UNKNOWN, RATE_LIMITED, PROVIDER_UNAVAILABLE, REQUEST_REJECTED, UNKNOWN }
internal enum class DiagnosticRead { SUCCESS, DENIED, FAILED, UNKNOWN }
internal enum class DiagnosticFailure { NONE, IO, SECURITY, TIMEOUT, HTTP, INVALID_DATA, OTHER }
internal data class DiagnosticDevice(val id: Int, val family: DiagnosticFamily, val isSource: Boolean, val isSink: Boolean)
internal sealed interface DeviceDiagnosticEvent {
    data class Context(val microphone: DiagnosticFlag, val bluetooth: DiagnosticFlag, val notifications: DiagnosticFlag, val locked: DiagnosticFlag) : DeviceDiagnosticEvent
    data class Catalog(val area: DiagnosticArea, val read: DiagnosticRead, val devices: List<DiagnosticDevice>) : DeviceDiagnosticEvent
    data class Gate(val area: DiagnosticArea, val gate: DiagnosticGate, val allowed: DiagnosticFlag) : DeviceDiagnosticEvent
    data class Stage(val area: DiagnosticArea, val stage: DiagnosticStage, val code: DiagnosticCode, val busy: DiagnosticFlag) : DeviceDiagnosticEvent
    data class Download(val stage: DiagnosticStage, val receivedBytes: Long, val totalBytes: Long?, val httpStatus: Int?, val failure: DiagnosticFailure) : DeviceDiagnosticEvent
}
internal data class DiagnosticBuildInfo(val appVersionName: String, val appVersionCode: Long?, val sdk: Int?, val deviceModel: String)
internal data class DeviceDiagnosticState(val recording: Boolean, val eventCount: Int, val droppedCount: Long)
internal sealed interface DeviceDiagnosticSnapshot {
    val recording: Boolean
    val eventCount: Int
    val droppedCount: Long
    val elapsedMs: Long
    val truncated: Boolean
}
internal interface DeviceDiagnosticSink { fun record(event: DeviceDiagnosticEvent) }
private class FixedDiagnosticSnapshot(
    val build: DiagnosticBuildInfo,
    override val recording: Boolean,
    override val droppedCount: Long,
    override val elapsedMs: Long,
    val rows: List<ByteArray>,
) : DeviceDiagnosticSnapshot {
    override val eventCount get() = rows.size
    override val truncated get() = droppedCount > 0
}
private fun cleanMetadata(value: String, limit: Int): String {
    val result = StringBuilder()
    var bytes = 0
    var i = 0
    while (i < value.length) {
        val first = value[i]
        if (Character.isSurrogate(first) && !(Character.isHighSurrogate(first) && i + 1 < value.length && Character.isLowSurrogate(value[i + 1]))) return "UNKNOWN"
        val cp = Character.codePointAt(value, i)
        i += Character.charCount(cp)
        if (Character.isISOControl(cp)) continue
        val text = String(Character.toChars(cp))
        val count = text.toByteArray(Charsets.UTF_8).size
        if (bytes + count > limit) break
        result.append(text); bytes += count
    }
    return result.toString()
}
private fun quoted(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

/** No platform/resource calls. All recording failures are confined to this observational sink. */
internal class DeviceDiagnostics(build: DiagnosticBuildInfo, private val monotonicMillis: () -> Long) : DeviceDiagnosticSink {
    private val lock = Any()
    private val buildInfo = DiagnosticBuildInfo(cleanMetadata(build.appVersionName, 64), build.appVersionCode?.takeIf { it >= 0 }, build.sdk?.takeIf { it > 0 }, cleanMetadata(build.deviceModel, 128))
    private val rows = ArrayDeque<ByteArray>()
    private var bytes = 0
    private var recording = false
    private var dropped = 0L
    private var sequence = 0L
    private var origin: Long? = null
    private var last = 0L
    private fun drop(count: Long = 1) { dropped = if (Long.MAX_VALUE - dropped < count) Long.MAX_VALUE else dropped + count }
    fun start() = synchronized(lock) {
        if (!recording) {
            rows.clear(); bytes = 0; dropped = 0; sequence = 0; recording = true
            origin = try { monotonicMillis().takeIf { it >= 0 } } catch (_: Throwable) { null }
            last = origin ?: 0
        }
    }
    fun stop() = synchronized(lock) {
        if (recording) {
            try { val now = monotonicMillis(); if (origin != null && now >= last) last = now } catch (_: Throwable) { }
            recording = false
        }
    }
    fun clear() = synchronized(lock) { recording = false; rows.clear(); bytes = 0; dropped = 0; sequence = 0; origin = null; last = 0 }
    fun state(): DeviceDiagnosticState = synchronized(lock) { DeviceDiagnosticState(recording, rows.size, dropped) }
    fun snapshot(): DeviceDiagnosticSnapshot = synchronized(lock) {
        FixedDiagnosticSnapshot(buildInfo, recording, dropped, origin?.let { last - it } ?: 0, rows.map { it.clone() })
    }
    override fun record(event: DeviceDiagnosticEvent) {
        synchronized(lock) {
            if (!recording) return
            try {
                val start = origin ?: run { drop(); return }
                val now = monotonicMillis()
                if (now < last || sequence == Long.MAX_VALUE) { drop(); return }
                val payload = when (event) {
                    is DeviceDiagnosticEvent.Context -> "\"type\":\"Context\",\"microphone\":\"${event.microphone.name}\",\"bluetooth\":\"${event.bluetooth.name}\",\"notifications\":\"${event.notifications.name}\",\"locked\":\"${event.locked.name}\""
                    is DeviceDiagnosticEvent.Catalog -> {
                        val count = event.devices.size
                        val devices = event.devices.take(64).map { "{\"id\":${it.id},\"family\":\"${it.family.name}\",\"isSource\":${it.isSource},\"isSink\":${it.isSink}}" }.joinToString(",")
                        if (count > 64) drop((count - 64).toLong())
                        "\"type\":\"Catalog\",\"area\":\"${event.area.name}\",\"read\":\"${event.read.name}\",\"devices\":[$devices]"
                    }
                    is DeviceDiagnosticEvent.Gate -> "\"type\":\"Gate\",\"area\":\"${event.area.name}\",\"gate\":\"${event.gate.name}\",\"allowed\":\"${event.allowed.name}\""
                    is DeviceDiagnosticEvent.Stage -> "\"type\":\"Stage\",\"area\":\"${event.area.name}\",\"stage\":\"${event.stage.name}\",\"code\":\"${event.code.name}\",\"busy\":\"${event.busy.name}\""
                    is DeviceDiagnosticEvent.Download -> {
                        if (event.receivedBytes < 0 || event.totalBytes?.let { it < 0 } == true || event.httpStatus?.let { it !in 100..599 } == true) { drop(); return }
                        "\"type\":\"Download\",\"stage\":\"${event.stage.name}\",\"receivedBytes\":${event.receivedBytes},\"totalBytes\":${event.totalBytes},\"httpStatus\":${event.httpStatus},\"failure\":\"${event.failure.name}\""
                    }
                }
                val encoded = "{\"sequence\":${sequence + 1},\"elapsedMs\":${now - start},$payload}\n".toByteArray(Charsets.UTF_8)
                if (encoded.size > 8192) { drop(); return }
                // Reserve sixteen bytes for EACH possible index, not just occupied records.
                while (rows.size >= 256 || bytes + encoded.size > 262144 - 256 * 16) {
                    bytes -= rows.removeFirst().size; drop()
                }
                rows.addLast(encoded); bytes += encoded.size; sequence++; last = now
            } catch (_: Throwable) { drop() }
        }
    }
}
private class DiagnosticZip(output: OutputStream) : ZipOutputStream(output) {
    fun dispose() { def.end() }
}
internal fun writeDiagnosticZip(snapshot: DeviceDiagnosticSnapshot, output: OutputStream) {
    require(snapshot is FixedDiagnosticSnapshot) { "Unknown snapshot issuer" }
    var count = 0L
    val bounded = object : OutputStream() {
        override fun write(value: Int) { if (count >= 1048576) throw java.io.IOException("Diagnostic ZIP bound"); output.write(value); count++ }
        override fun write(data: ByteArray, offset: Int, length: Int) {
            if (length < 0 || count + length > 1048576) throw java.io.IOException("Diagnostic ZIP bound")
            output.write(data, offset, length); count += length
        }
    }
    val b = snapshot.build
    val manifest = "{\"schemaVersion\":1,\"build\":{\"appVersionName\":${quoted(b.appVersionName)},\"appVersionCode\":${b.appVersionCode},\"sdk\":${b.sdk},\"deviceModel\":${quoted(b.deviceModel)}},\"recording\":${snapshot.recording},\"elapsedMs\":${snapshot.elapsedMs},\"eventCount\":${snapshot.eventCount},\"droppedCount\":${snapshot.droppedCount},\"truncated\":${snapshot.truncated}}\n"
    val zip = DiagnosticZip(bounded)
    try {
        fun entry(name: String, write: () -> Unit) {
            val entry = ZipEntry(name).apply { time = 315532800000L; extra = null; comment = null }
            zip.putNextEntry(entry); write(); zip.closeEntry()
        }
        entry("manifest.json") { zip.write(manifest.toByteArray(Charsets.UTF_8)) }
        entry("events.jsonl") { snapshot.rows.forEach { zip.write(it) } }
        zip.finish()
    } finally { zip.dispose() }
}
