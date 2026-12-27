package com.samantha.assistant

import android.app.ActivityManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Debug
import android.os.Process
import android.os.SystemClock
import java.io.FileInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal enum class MemoryProbeStage {
    SUITE_START, TARGET_START, ASR_BEGIN, ASR_CLOSED, REVIEW_READY,
    QWEN_LOAD_BEGIN, QWEN_LOAD_END, GENERATE_BEGIN, APP_TRIM, GENERATE_END,
    WORKER_CLOSED, TARGET_END, SUITE_END, ACTIVITY_TRIM,
    CONTROLLED_PRESSURE_BEGIN, CONTROLLED_PRESSURE_END,
}
internal enum class MemoryProbeProvenance { BOUNDARY, CALLBACK_UNKNOWN, CONTROLLED_TEST }
internal enum class MemoryProbeStatus { MARKED, OK, PARTIAL, UNAVAILABLE, ERROR, LIMIT }
internal data class MemoryProbeMetrics(
    val rss: Long?, val pss: Long?, val native: Long?, val java: Long?,
    val available: Long?, val total: Long?, val threshold: Long?, val low: Boolean?,
) {
    fun sanitized() = MemoryProbeMetrics(rss.nonnegative(), pss.nonnegative(), native.nonnegative(),
        java.nonnegative(), available.nonnegative(), total.nonnegative(), threshold.nonnegative(), low)
    fun status(): MemoryProbeStatus {
        val present = listOf(rss, pss, native, java, available, total, threshold, low).count { it != null }
        return when (present) { 0 -> MemoryProbeStatus.UNAVAILABLE; 8 -> MemoryProbeStatus.OK; else -> MemoryProbeStatus.PARTIAL }
    }
    companion object { val EMPTY = MemoryProbeMetrics(null, null, null, null, null, null, null, null) }
}
private fun Long?.nonnegative(): Long? = this?.takeIf { it >= 0 }
internal interface MemoryProbeClock { fun mono(): Long; fun wall(): Long }
internal fun interface MemoryProbeProvider { fun sample(): MemoryProbeMetrics }
internal data class MemoryProbeRecord(
    val pid: Int, val gen: Int, val seq: Int, val mono: Long, val wall: Long,
    val stage: MemoryProbeStage, val provenance: MemoryProbeProvenance, val trim: Int?,
    val request: Int?, val start: Long?, val end: Long?, val metrics: MemoryProbeMetrics?,
    val status: MemoryProbeStatus, val dropped: Int,
)
internal data class MemoryProbeSnapshot(val pid: Int, val records: List<MemoryProbeRecord>, val dropped: Int, val truncated: Boolean)
private class MemoryProbeSlot {
    val ready = AtomicBoolean(false)
    var pid = 0; var gen = 0; var seq = 0; var mono = 0L; var wall = 0L
    var stage = MemoryProbeStage.SUITE_START
    var provenance = MemoryProbeProvenance.BOUNDARY
    var trim: Int? = null; var request: Int? = null; var start: Long? = null; var end: Long? = null
    var metrics: MemoryProbeMetrics? = null; var status = MemoryProbeStatus.MARKED; var dropped = 0
    fun copy() = MemoryProbeRecord(pid, gen, seq, mono, wall, stage, provenance, trim,
        request, start, end, metrics, status, dropped)
}
private class MemoryProbeRequest {
    var marker = 0
    @Volatile var start: Long? = null
    val limited = AtomicBoolean(false)
}

/** Fixed slots are allocated only by an explicit instrumentation arm. */
internal class MemoryProbeSession(
    val epoch: Long, val pid: Int, val gen: Int, private val clock: MemoryProbeClock,
    private val provider: MemoryProbeProvider, initialRequests: Int = 0, initialDropped: Int = 0,
    private val requestAdmissionForTests: (() -> Unit)? = null,
) {
    private val slots = Array(64) { MemoryProbeSlot() }
    private val requests = Array(16) { MemoryProbeRequest() }
    private val writing = AtomicBoolean(false)
    private val stopped = AtomicBoolean(false)
    private val frozen = AtomicBoolean(false)
    private val dropped = AtomicInteger(initialDropped)
    private val requestAdmissions = AtomicInteger(0)
    private val requestCount = AtomicInteger(initialRequests)
    private val stages = AtomicInteger(0)
    private val active = AtomicInteger(0)
    private val pending = AtomicInteger(0)
    private val wake = Semaphore(0)
    private val changed = Semaphore(0)
    private val exited = CountDownLatch(1)
    @Volatile private var count = 0
    private val worker = Thread({ runWorker() }, "MemoryResourceWorker").apply { isDaemon = true }
    fun startWorker() = worker.start()
    private fun drop() { dropped.updateAndGet { if (it == Int.MAX_VALUE) it else it + 1 } }
    fun matches(token: Long): Boolean = token > 0 && token.ushr(8) == epoch && (token and 255) in 1L..64L
    private fun token(seq: Int): Long = (epoch shl 8) or seq.toLong()
    fun marker(stage: MemoryProbeStage, trim: Int? = null,
        provenance: MemoryProbeProvenance = MemoryProbeProvenance.BOUNDARY, sample: Boolean = false): Long {
        val seq = append(stage, provenance, trim?.takeIf { it in 0..100 }, null, null, null, null, MemoryProbeStatus.MARKED)
        if (seq == 0) return 0
        val result = token(seq)
        if (sample) request(result)
        return result
    }
    private fun append(stage: MemoryProbeStage, provenance: MemoryProbeProvenance, trim: Int?,
        request: Int?, start: Long?, end: Long?, metrics: MemoryProbeMetrics?, status: MemoryProbeStatus): Int {
        if (frozen.get()) return 0
        // A callback never waits for a producer or the sampling worker.
        if (!writing.compareAndSet(false, true)) { drop(); return 0 }
        try {
            if (frozen.get()) return 0
            if (count == slots.size) { drop(); return 0 }
            val mono = clock.mono(); val wall = clock.wall()
            if (mono < 0 || wall < 0 || (count > 0 && mono < slots[count - 1].mono)) { drop(); return 0 }
            if (request != null) {
                val marker = slots[request - 1]
                if (start != null && start < marker.mono || end != null && (start == null || end < start || end > mono)) { drop(); return 0 }
            }
            if (frozen.get()) return 0
            val slot = slots[count]
            slot.pid = pid
            slot.gen = if (stage == MemoryProbeStage.SUITE_START || stage == MemoryProbeStage.SUITE_END) 0 else gen
            slot.seq = count + 1; slot.mono = mono; slot.wall = wall; slot.stage = stage
            slot.provenance = provenance; slot.trim = trim; slot.request = request
            slot.start = start; slot.end = end; slot.metrics = metrics; slot.status = status; slot.dropped = dropped.get()
            count++
            slot.ready.set(true)
            return slot.seq
        } catch (_: Throwable) { drop(); return 0 }
        finally { writing.set(false); changed.release() }
    }
    fun request(token: Long) {
        var admitted = false
        repeat(4) {
            if (!admitted) {
                val state = requestAdmissions.get()
                if (state < 0) return
                if (state == Int.MAX_VALUE) { drop(); return }
                admitted = requestAdmissions.compareAndSet(state, state + 1)
            }
        }
        if (!admitted) { drop(); return }
        try {
        if (!matches(token)) return
        if (frozen.get() || stopped.get()) { drop(); return }
        requestAdmissionForTests?.invoke()
        val seq = (token and 255).toInt()
        val marker = slots[seq - 1]
        if (!marker.ready.get() || marker.request != null) return
        when (marker.stage) {
            MemoryProbeStage.ACTIVITY_TRIM, MemoryProbeStage.CONTROLLED_PRESSURE_BEGIN,
            MemoryProbeStage.CONTROLLED_PRESSURE_END, MemoryProbeStage.SUITE_START, MemoryProbeStage.SUITE_END,
            MemoryProbeStage.TARGET_START, MemoryProbeStage.TARGET_END -> return
            else -> Unit
        }
        val bit = 1 shl marker.stage.ordinal
        var acquired = false
        repeat(4) {
            if (!acquired) {
                val old = stages.get()
                if (old and bit != 0) return
                acquired = stages.compareAndSet(old, old or bit)
            }
        }
        if (!acquired) { drop(); return }
        val index = requestCount.getAndUpdate { if (it < 16) it + 1 else it }
        if (index >= requests.size) { drop(); limitMarker(seq, null); return }
        val entry = requests[index]; entry.marker = seq; entry.start = null
        if (frozen.get() || stopped.get()) { drop(); return }
        if (active.compareAndSet(0, index + 1) || pending.compareAndSet(0, index + 1)) wake.release()
        else { entry.limited.set(true); drop(); limitMarker(seq, null) }
        } finally { requestAdmissions.decrementAndGet(); changed.release() }
    }
    private fun limitMarker(seq: Int, start: Long?) {
        val marker = slots[seq - 1]
        append(marker.stage, marker.provenance, marker.trim, seq, start, null, MemoryProbeMetrics.EMPTY, MemoryProbeStatus.LIMIT)
    }
    private fun runWorker() {
        try {
            while (!stopped.get()) {
                wake.acquire()
                if (stopped.get()) break
                val index = active.get()
                if (index == 0) continue
                val entry = requests[index - 1]
                try {
                    val marker = slots[entry.marker - 1]
                    val begin = clock.mono()
                    entry.start = begin
                    var status = MemoryProbeStatus.ERROR
                    val metrics = try { provider.sample().sanitized().also { status = it.status() } }
                        catch (_: Throwable) { status = MemoryProbeStatus.ERROR; MemoryProbeMetrics.EMPTY }
                    val end = clock.mono()
                    if (!frozen.get() && !entry.limited.get()) {
                        if (begin < marker.mono || end < begin) drop()
                        else append(marker.stage, marker.provenance, marker.trim, marker.seq, begin, end, metrics, status)
                    }
                } catch (_: Throwable) { if (!frozen.get()) { drop(); limitMarker(entry.marker, entry.start) } }
                finally {
                    active.compareAndSet(index, 0)
                    val next = pending.getAndSet(0)
                    if (next != 0 && !active.compareAndSet(0, next)) {
                        if (!pending.compareAndSet(0, next)) {
                            val lost = requests[next - 1]
                            if (lost.limited.compareAndSet(false, true)) { drop(); limitMarker(lost.marker, lost.start) }
                        }
                    }
                    changed.release()
                    if (active.get() != 0) wake.release()
                }
            }
        } catch (_: InterruptedException) { /* Stop only: no product work is interrupted. */ }
        finally { exited.countDown(); changed.release() }
    }
    fun awaitIdle(timeoutMillis: Long): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis.coerceIn(0, 1000))
        while (active.get() != 0 || pending.get() != 0) {
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0 || !changed.tryAcquire(remaining, TimeUnit.NANOSECONDS)) return false
        }
        return true
    }
    fun hasExited(): Boolean = exited.count == 0L && !writing.get() && (requestAdmissions.get() and Int.MAX_VALUE) == 0
    fun awaitExited(timeoutMillis: Long): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis.coerceIn(0, 1000))
        if (!exited.await(timeoutMillis.coerceIn(0, 1000), TimeUnit.MILLISECONDS)) return false
        while (writing.get() || (requestAdmissions.get() and Int.MAX_VALUE) != 0) {
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0 || !changed.tryAcquire(remaining, TimeUnit.NANOSECONDS)) return false
        }
        return true
    }
    fun stop() { requestAdmissions.getAndUpdate { it or Int.MIN_VALUE }; stopped.set(true); frozen.set(true); wake.release() }
    fun recordsForTests(): List<MemoryProbeRecord> {
        val copied = ArrayList<MemoryProbeRecord>(64)
        for (index in 0 until count.coerceAtMost(64)) {
            if (!slots[index].ready.get()) break
            copied.add(slots[index].copy())
        }
        return copied.toList()
    }
    fun finish(): MemoryProbeSnapshot {
        val idle = try { awaitIdle(1000) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); false }
        val admissionsAtFreeze = requestAdmissions.getAndUpdate { it or Int.MIN_VALUE }
        stopped.set(true)
        val idleAtFreeze = idle && active.get() == 0 && pending.get() == 0
        if (!idleAtFreeze) {
            for (index in intArrayOf(active.get(), pending.get())) if (index != 0) {
                val entry = requests[index - 1]
                if (entry.limited.compareAndSet(false, true)) { drop(); limitMarker(entry.marker, entry.start) }
            }
        }
        frozen.set(true)
        val producerInFlight = writing.get() || (admissionsAtFreeze and Int.MAX_VALUE) != 0
        wake.release()
        val copied = ArrayList<MemoryProbeRecord>(64)
        for (index in 0 until count.coerceAtMost(64)) {
            if (!slots[index].ready.get()) break
            copied.add(slots[index].copy())
        }
        val sampledRequests = copied.mapNotNull { it.request }.distinct().size
        val unaccountedRequest = sampledRequests < requestCount.get().coerceAtMost(16)
        val incomplete = !idleAtFreeze || producerInFlight || unaccountedRequest || copied.size != count || dropped.get() > 0
        return MemoryProbeSnapshot(pid, copied.toList(), dropped.get(), incomplete)
    }
}

/** API33 sources; only the diagnostic worker calls this adapter. */
internal class AndroidMemoryProbeProvider(context: Context) : MemoryProbeProvider {
    private val manager = context.getSystemService(ActivityManager::class.java)
    private val process = Debug.MemoryInfo()
    private val system = ActivityManager.MemoryInfo()
    private val proc = ByteArray(16385)
    override fun sample(): MemoryProbeMetrics {
        val rss = safe { FileInputStream("/proc/self/status").use { input ->
            val count = input.readNBytes(proc, 0, proc.size)
            parseRss(proc, count)
        } }
        val pss = safe { Debug.getMemoryInfo(process); process.totalPss.toLong() }
        val native = safe { Debug.getNativeHeapAllocatedSize() }
        val java = safe { val runtime = Runtime.getRuntime(); val total = runtime.totalMemory(); val free = runtime.freeMemory()
            if (total >= 0 && free in 0..total) total - free else null }
        val available = safe { val service = manager ?: return@safe false; service.getMemoryInfo(system); true }
        return MemoryProbeMetrics(rss, pss, native, java,
            if (available == true) system.availMem else null,
            if (available == true) system.totalMem else null,
            if (available == true) system.threshold else null,
            if (available == true) system.lowMemory else null).sanitized()
    }
    private fun <T> safe(read: () -> T): T? = try { read() } catch (_: Throwable) { null }
    companion object {
        fun parseRss(bytes: ByteArray, count: Int): Long? {
            if (count !in 0..16384 || count > bytes.size) return null
            var start = 0; var result: Long? = null; var found = false
            while (start < count) {
                var end = start
                while (end < count && bytes[end] != 10.toByte()) end++
                if (end - start >= 6 && bytes[start] == 86.toByte() && bytes[start + 1] == 109.toByte() &&
                    bytes[start + 2] == 82.toByte() && bytes[start + 3] == 83.toByte() && bytes[start + 4] == 83.toByte() && bytes[start + 5] == 58.toByte()) {
                    if (found || end - start > 128) return null
                    found = true
                    var at = start + 6
                    fun space(): Boolean = at < end && (bytes[at] == 32.toByte() || bytes[at] == 9.toByte())
                    while (space()) at++
                    val first = at; var value = 0L
                    while (at < end && bytes[at].toInt() in 48..57) {
                        val digit = bytes[at].toInt() - 48
                        if (value > (Long.MAX_VALUE - digit) / 10) return null
                        value = value * 10 + digit; at++
                    }
                    if (at == first || !space()) return null
                    while (space()) at++
                    if (at + 2 > end || bytes[at] != 107.toByte() || bytes[at + 1] != 66.toByte()) return null
                    at += 2
                    while (space()) at++
                    if (at != end) return null
                    result = value
                }
                start = end + 1
            }
            return result
        }
    }
}

internal object MemoryResourceProbe {
    @Volatile private var active: MemoryProbeSession? = null
    private var epoch = 0L
    @Volatile private var retiring: MemoryProbeSession? = null
    @Volatile private var starts = 0
    fun arm(context: Context, gen: Int): Boolean {
        if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0 || gen <= 0) return false
        val clock = object : MemoryProbeClock {
            override fun mono() = SystemClock.elapsedRealtime()
            override fun wall() = System.currentTimeMillis()
        }
        return armForTests(AndroidMemoryProbeProvider(context.applicationContext), clock, gen, Process.myPid())
    }
    fun armForTests(provider: MemoryProbeProvider, clock: MemoryProbeClock, gen: Int = 1, pid: Int = 123,
        initialRequests: Int = 0, initialDropped: Int = 0,
        requestAdmissionForTests: (() -> Unit)? = null): Boolean = synchronized(this) {
        require(initialRequests in 0..16 && initialDropped >= 0)
        val old = retiring
        if (old != null && !old.hasExited()) return@synchronized false
        retiring = null
        if (active != null || gen <= 0 || pid <= 0 || epoch == Long.MAX_VALUE.ushr(8)) return@synchronized false
        val session = MemoryProbeSession(++epoch, pid, gen, clock, provider, initialRequests, initialDropped, requestAdmissionForTests)
        active = session
        try { session.startWorker(); starts++; true } catch (_: Throwable) { active = null; false }
    }
    private inline fun safelyToken(action: (MemoryProbeSession) -> Long): Long {
        val session = active ?: return 0
        return try { action(session) } catch (_: Throwable) { 0 }
    }
    private inline fun safely(action: (MemoryProbeSession) -> Unit) {
        val session = active ?: return
        try { action(session) } catch (_: Throwable) { /* Diagnostic failure never escapes a product hook. */ }
    }
    fun asrBegin(): Long = safelyToken { it.marker(MemoryProbeStage.ASR_BEGIN, sample = true) }
    fun asrClosed(token: Long) = safely { if (it.matches(token)) it.marker(MemoryProbeStage.ASR_CLOSED, sample = true) }
    fun qwenLoadBegin(): Long = safelyToken { it.marker(MemoryProbeStage.QWEN_LOAD_BEGIN, sample = true) }
    fun qwenLoadEnd(token: Long) = safely { if (it.matches(token)) it.marker(MemoryProbeStage.QWEN_LOAD_END, sample = true) }
    fun generateBegin(): Long = safelyToken { it.marker(MemoryProbeStage.GENERATE_BEGIN, sample = true) }
    fun generateEnd(token: Long) = safely { if (it.matches(token)) it.marker(MemoryProbeStage.GENERATE_END, sample = true) }
    fun workerClosed(token: Long) = safely { if (it.matches(token)) it.marker(MemoryProbeStage.WORKER_CLOSED, sample = true) }
    fun applicationTrim(level: Int): Long = safelyToken { it.marker(MemoryProbeStage.APP_TRIM, level, MemoryProbeProvenance.CALLBACK_UNKNOWN) }
    fun afterApplicationTrim(token: Long) = safely { if (it.matches(token)) it.request(token) }
    fun activityTrim(level: Int) = safely { it.marker(MemoryProbeStage.ACTIVITY_TRIM, level, MemoryProbeProvenance.CALLBACK_UNKNOWN) }
    fun controlledPressureBegin(trim: Int?): Long = safelyToken { it.marker(MemoryProbeStage.CONTROLLED_PRESSURE_BEGIN, trim, MemoryProbeProvenance.CONTROLLED_TEST) }
    fun controlledPressureEnd(token: Long, trim: Int?) = safely {
        if (it.matches(token)) it.marker(MemoryProbeStage.CONTROLLED_PRESSURE_END, trim, MemoryProbeProvenance.CONTROLLED_TEST)
    }
    fun boundary(stage: MemoryProbeStage, expectedEpoch: Long? = null) = safely {
        if (expectedEpoch == null || it.epoch == expectedEpoch) it.marker(stage)
    }
    fun reviewReady() = safely { it.marker(MemoryProbeStage.REVIEW_READY, sample = true) }
    fun captureEpoch(): Long = active?.epoch ?: 0
    fun workerStartsForTests(): Int = starts
    fun recordsForTests(): List<MemoryProbeRecord> = active?.recordsForTests() ?: emptyList()
    fun awaitIdleForTests(timeoutMillis: Long = 1000): Boolean = active?.awaitIdle(timeoutMillis) ?: true
    fun awaitRetirementForTests(timeoutMillis: Long = 1000): Boolean = retiring?.awaitExited(timeoutMillis) ?: true
    fun finish(expectedEpoch: Long? = null): MemoryProbeSnapshot? {
        val session = synchronized(this) {
            val current = active
            if (current == null || expectedEpoch != null && current.epoch != expectedEpoch) null
            else { active = null; retiring = current; current }
        } ?: return null
        return try { session.finish() } finally { session.stop() }
    }
    fun disarm(expectedEpoch: Long? = null) { try { finish(expectedEpoch) } catch (_: Throwable) { /* No product failure masking. */ } }
}
