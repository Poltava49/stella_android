package com.samantha.assistant

import com.samantha.core.DictationPhase
import android.os.Process
import android.os.SystemClock
import java.util.Collections

internal data class VoiceAdmissionTraceRecord(
    val v: Int,
    val gen: Int,
    val seq: Int,
    val ms: Long,
    val pid: Int,
    val host: Int?,
    val event: VoiceAdmissionEvent,
    val origin: VoiceAdmissionOrigin,
    val stage: VoiceAdmissionStage?,
    val reason: VoiceAdmissionReason?,
    val trim: Int?,
    val phase: DictationPhase?,
    val status: LocalLlmCoordinator.Status?,
    val result: VoiceAdmissionResult?,
    val current: Boolean?,
    val submitted: Boolean?,
    val cancelled: Boolean?,
    val permissions: Boolean?,
    val unlocked: Boolean?,
    val dropped: Int,
    val first_cancel_seq: Int?
)

internal data class VoiceAdmissionTraceSnapshot(
    val records: List<VoiceAdmissionTraceRecord>, val complete: Boolean,
    val dropped: Int, val terminal: Boolean,
)
private class VoiceAdmissionTraceSlot {
    var v: Int = 1
    var gen: Int = 0
    var seq: Int = 0
    var ms: Long = 0L
    var pid: Int = 0
    var host: Int? = null
    var event: VoiceAdmissionEvent = VoiceAdmissionEvent.ARM
    var origin: VoiceAdmissionOrigin = VoiceAdmissionOrigin.TEST
    var stage: VoiceAdmissionStage? = null
    var reason: VoiceAdmissionReason? = null
    var trim: Int? = null
    var phase: DictationPhase? = null
    var status: LocalLlmCoordinator.Status? = null
    var result: VoiceAdmissionResult? = null
    var current: Boolean? = null
    var submitted: Boolean? = null
    var cancelled: Boolean? = null
    var permissions: Boolean? = null
    var unlocked: Boolean? = null
    var dropped: Int = 0
    var first_cancel_seq: Int? = null
    fun copy() = VoiceAdmissionTraceRecord(v, gen, seq, ms, pid, host, event, origin, stage, reason, trim, phase, status, result, current, submitted, cancelled, permissions, unlocked, dropped, first_cancel_seq)
}

internal object VoiceAdmissionTrace {
    private val lock = Any()
    private var ordinal = 0
    private var active: VoiceAdmissionTraceContext? = null
    private var slots: Array<VoiceAdmissionTraceSlot>? = null
    private var ordinary = 0
    private var first: Int? = null
    private var sequence = 0
    private var lost = 0
    private var started = 0L
    private var process = 0
    private var target: Int? = null
    private var reviewed = false
    private var ended = false
    private fun drop() { if (!ended && lost < Int.MAX_VALUE) lost++ }
    fun capture(): VoiceAdmissionTraceContext? = synchronized(lock) { active }
    fun arm(case: VoiceAdmissionCase): VoiceAdmissionTraceContext? = synchronized(lock) {
        if (active != null || ordinal == Int.MAX_VALUE) return@synchronized null
        val allocated = Array(64) { VoiceAdmissionTraceSlot() }
        val context = VoiceAdmissionTraceContext(++ordinal)
        slots = allocated
        ordinary = 0; first = null; sequence = 0; lost = 0
        target = null; reviewed = false; ended = false
        started = SystemClock.elapsedRealtime(); process = Process.myPid()
        active = context
        append(0, VoiceAdmissionEvent.ARM, VoiceAdmissionOrigin.TEST)
        ordinary = 1
        context
    }
    private fun matches(context: VoiceAdmissionTraceContext): Boolean {
        if (context !== active) { if (active != null) drop(); return false }
        return true
    }
    private fun append(index: Int, event: VoiceAdmissionEvent, origin: VoiceAdmissionOrigin): VoiceAdmissionTraceSlot? {
        if (sequence == Int.MAX_VALUE) { drop(); return null }
        val slot = slots?.get(index) ?: return null
        val now = SystemClock.elapsedRealtime()
        if (now < started) { drop(); return null }
        slot.gen = active?.gen ?: return null
        slot.seq = ++sequence; slot.ms = now - started; slot.pid = process
        slot.event = event; slot.origin = origin
        return slot
    }
    fun bindHost(context: VoiceAdmissionTraceContext, host: Int) {
        synchronized(lock) {
            if (!matches(context) || ended) return
            if (target != null) { if (target != host) drop(); return }
            target = host
            mark(context, VoiceAdmissionEvent.HOST_BOUND, VoiceAdmissionOrigin.TEST, host = host)
        }
    }
    fun mark(context: VoiceAdmissionTraceContext?, event: VoiceAdmissionEvent, origin: VoiceAdmissionOrigin, stage: VoiceAdmissionStage? = null, reason: VoiceAdmissionReason? = null, host: Int? = null, trim: Int? = null, phase: DictationPhase? = null, status: LocalLlmCoordinator.Status? = null, result: VoiceAdmissionResult? = null, current: Boolean? = null, submitted: Boolean? = null, cancelled: Boolean? = null, permissions: Boolean? = null, unlocked: Boolean? = null) {
        if (context == null) return
        try {
            synchronized(lock) {
                if (!matches(context) || ended) return
                if (trim != null && (trim !in 0..1000 || event != VoiceAdmissionEvent.CALLBACK || (reason != VoiceAdmissionReason.APP_TRIM && reason != VoiceAdmissionReason.ACTIVITY_TRIM))) { drop(); return }
                if (event == VoiceAdmissionEvent.TERMINAL || event == VoiceAdmissionEvent.ARM) { drop(); return }
                if (event == VoiceAdmissionEvent.REVIEW_READY) {
                    if (target == null || host != target) drop() else reviewed = true
                }
                val eligible = reviewed && first == null && current == true && host != null && host == target && (event == VoiceAdmissionEvent.CANCEL || event == VoiceAdmissionEvent.UI_CLEAR)
                val index = if (eligible) 62 else ordinary
                if (!eligible && ordinary >= 62) { drop(); return }
                val slot = append(index, event, origin) ?: return
                slot.stage = stage
                slot.reason = reason
                slot.host = host
                slot.trim = trim
                slot.phase = phase
                slot.status = status
                slot.result = result
                slot.current = current
                slot.submitted = submitted
                slot.cancelled = cancelled
                slot.permissions = permissions
                slot.unlocked = unlocked

                if (eligible) first = slot.seq else ordinary++
            }
        } catch (_: RuntimeException) { synchronized(lock) { if (active != null) drop() } }
    }
    private fun detached(): VoiceAdmissionTraceSnapshot {
        val records = ArrayList<VoiceAdmissionTraceRecord>(64)
        val buffer = slots
        if (buffer != null) {
            for (i in 0 until ordinary) records.add(buffer[i].copy())
            if (first != null) records.add(buffer[62].copy())
            if (ended) records.add(buffer[63].copy())
        }
        records.sortBy { it.seq }
        return VoiceAdmissionTraceSnapshot(Collections.unmodifiableList(records), lost == 0 && target != null && reviewed, lost, ended)
    }
    fun snapshot(context: VoiceAdmissionTraceContext): VoiceAdmissionTraceSnapshot = synchronized(lock) {
        if (!matches(context)) return@synchronized VoiceAdmissionTraceSnapshot(emptyList(), false, lost, false)
        detached()
    }
    fun finish(context: VoiceAdmissionTraceContext, result: VoiceAdmissionResult): VoiceAdmissionTraceSnapshot = synchronized(lock) {
        if (!matches(context)) return@synchronized VoiceAdmissionTraceSnapshot(emptyList(), false, lost, false)
        if (!ended) {
            val slot = append(63, VoiceAdmissionEvent.TERMINAL, VoiceAdmissionOrigin.TEST)
            if (slot != null) {
                slot.host = target; slot.dropped = lost; slot.first_cancel_seq = first
                slot.result = if (lost != 0 || target == null || !reviewed) VoiceAdmissionResult.UNKNOWN else result
                ended = true
            } else drop()
        }
        detached()
    }
    fun disarm(context: VoiceAdmissionTraceContext) {
        synchronized(lock) { if (context === active) { active = null; slots = null; target = null; first = null } }
    }
}
