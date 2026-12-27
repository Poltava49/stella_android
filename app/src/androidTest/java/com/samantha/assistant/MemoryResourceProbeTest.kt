package com.samantha.assistant

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryResourceProbeTest {
    private class Clock : MemoryProbeClock {
        val reads = AtomicInteger()
        private val time = AtomicLong(1)
        override fun mono(): Long { reads.incrementAndGet(); return time.getAndIncrement() }
        override fun wall(): Long { reads.incrementAndGet(); return 1_000_000 + time.get() }
    }
    private val metrics = MemoryProbeMetrics(101, 202, 303, 404, 505, 606, 707, false)
    private fun arm(provider: MemoryProbeProvider = MemoryProbeProvider { metrics }, clock: Clock = Clock(),
        gen: Int = 1, pid: Int = 123, requests: Int = 0, dropped: Int = 0) {
        assertTrue(MemoryResourceProbe.awaitRetirementForTests())
        assertTrue(MemoryResourceProbe.armForTests(provider, clock, gen, pid, requests, dropped))
    }
    private fun rejected(action: () -> Unit) {
        var failed = false
        try { action() } catch (_: Exception) { failed = true }
        assertTrue("Invalid diagnostic data must be rejected", failed)
    }
    private fun parsed(snapshot: MemoryProbeSnapshot) = snapshot.records.map {
        MemoryResourceProbeAssertions.validateRecord(MemoryResourceProbeAssertions.serialize(it))
    }
    private fun oneSample(): MemoryProbeSnapshot {
        arm()
        MemoryResourceProbe.asrBegin()
        assertTrue(MemoryResourceProbe.awaitIdleForTests())
        return checkNotNull(MemoryResourceProbe.finish())
    }
    private fun padded(line: String, bytes: Int): String {
        val body = line.removeSuffix("\n")
        require(body.length + 1 <= bytes)
        return body.padEnd(bytes - 1, ' ') + "\n"
    }

    @Test fun offFacadeDoesNotReadOrStartWorker() {
        val clock = Clock(); val calls = AtomicInteger()
        arm(MemoryProbeProvider { calls.incrementAndGet(); metrics }, clock)
        MemoryResourceProbe.disarm()
        val reads = clock.reads.get(); val starts = MemoryResourceProbe.workerStartsForTests()
        assertEquals(0L, MemoryResourceProbe.asrBegin()); MemoryResourceProbe.asrClosed(1)
        assertEquals(0L, MemoryResourceProbe.qwenLoadBegin()); MemoryResourceProbe.qwenLoadEnd(1)
        assertEquals(0L, MemoryResourceProbe.generateBegin()); MemoryResourceProbe.generateEnd(1)
        MemoryResourceProbe.workerClosed(1)
        assertEquals(0L, MemoryResourceProbe.applicationTrim(10)); MemoryResourceProbe.afterApplicationTrim(1)
        MemoryResourceProbe.activityTrim(10)
        assertEquals(0L, MemoryResourceProbe.controlledPressureBegin(10)); MemoryResourceProbe.controlledPressureEnd(1, 10)
        MemoryResourceProbe.reviewReady()
        assertNull(MemoryResourceProbe.finish())
        assertEquals(reads, clock.reads.get()); assertEquals(starts, MemoryResourceProbe.workerStartsForTests())
        assertEquals(0, calls.get())
    }

    @Test fun closedSchemaRejectsInvalidMetricStates() {
        val snapshot = oneSample(); val marker = MemoryResourceProbeAssertions.serialize(snapshot.records.first())
        val sample = MemoryResourceProbeAssertions.serialize(snapshot.records.last())
        assertEquals(16, MemoryResourceProbeAssertions.validateRecord(marker).size)
        val bad = JSONObject(sample).put("unexpected", 1).toString() + "\n"
        rejected { MemoryResourceProbeAssertions.validateRecord(bad) }
        rejected { MemoryResourceProbeAssertions.validateRecord(marker.replaceFirst("\"v\":1", "\"v\":1,\"v\":1")) }
        rejected { MemoryResourceProbeAssertions.validateRecord(JSONObject(sample).put("pid", true).toString() + "\n") }
        rejected { MemoryResourceProbeAssertions.validateRecord(JSONObject(sample).put("status", "PARTIAL").toString() + "\n") }
        rejected { MemoryResourceProbeAssertions.validateRecord(JSONObject(marker).put("metrics", JSONObject()).toString() + "\n") }
        rejected { MemoryResourceProbeAssertions.validateRecord(JSONObject(marker).put("provenance", "CONTROLLED_TEST").toString() + "\n") }
        val wrongMetrics = JSONObject(sample)
        wrongMetrics.getJSONObject("metrics").put("rss_kib", -1)
        rejected { MemoryResourceProbeAssertions.validateRecord(wrongMetrics.toString() + "\n") }
        val wrongBoolean = JSONObject(sample)
        wrongBoolean.getJSONObject("metrics").put("os_low_memory", 0)
        rejected { MemoryResourceProbeAssertions.validateRecord(wrongBoolean.toString() + "\n") }
        val footer = MemoryResourceProbeAssertions.lines(snapshot).last()
        assertEquals(5, MemoryResourceProbeAssertions.validateFooter(footer).size)
        rejected { MemoryResourceProbeAssertions.validateFooter(footer.replaceFirst("\"v\":1", "\"v\":1,\"v\":1")) }
        arm(MemoryProbeProvider { throw IllegalStateException("synthetic private failure") })
        try {
            MemoryResourceProbe.asrBegin(); assertTrue(MemoryResourceProbe.awaitIdleForTests())
            val failed = checkNotNull(MemoryResourceProbe.finish())
            assertEquals(MemoryProbeStatus.ERROR, failed.records.last().status)
            assertFalse(MemoryResourceProbeAssertions.lines(failed).joinToString("").contains("synthetic private"))
        } finally { MemoryResourceProbe.disarm() }
        arm(MemoryProbeProvider { MemoryProbeMetrics(-1, 2, null, null, null, null, null, null) })
        try {
            MemoryResourceProbe.asrBegin(); assertTrue(MemoryResourceProbe.awaitIdleForTests())
            val partial = checkNotNull(MemoryResourceProbe.finish())
            assertEquals(MemoryProbeStatus.PARTIAL, partial.records.last().status)
            assertNull(partial.records.last().metrics?.rss)
            parsed(partial)
        } finally { MemoryResourceProbe.disarm() }
    }

    @Test fun procRssReaderHonorsExactBoundsAndUnits() {
        fun rss(text: String): Long? { val bytes = text.toByteArray(); return AndroidMemoryProbeProvider.parseRss(bytes, bytes.size) }
        assertEquals(123L, rss("Name: ignored\nVmRSS:\t123 kB\n"))
        assertNull(rss("VmRSS: 1 kB\nVmRSS: 2 kB\n")); assertNull(rss("VmRSS: -1 kB\n"))
        assertNull(rss("VmRSS: +1 kB\n")); assertNull(rss("VmRSS: 1 MB\n"))
        assertNull(rss("VmRSS: 9223372036854775808 kB\n")); assertNull(rss("Name: missing\n"))
        val row128 = "VmRSS:" + " ".repeat(118) + "1 kB"
        assertEquals(128, row128.length); assertEquals(1L, rss(row128 + "\n")); assertNull(rss(row128 + " \n"))
        val full = ("VmRSS: 123 kB\n" + "x".repeat(16384 - 14)).toByteArray()
        assertEquals(16384, full.size); assertEquals(123L, AndroidMemoryProbeProvider.parseRss(full, full.size))
        val over = full + byteArrayOf(120)
        assertNull(AndroidMemoryProbeProvider.parseRss(over, over.size))
        assertNull(AndroidMemoryProbeProvider.parseRss(full, full.size + 1))
    }

    @Test fun correlationRejectsCrossProcessGenerationAndStage() {
        val source = parsed(oneSample())
        MemoryResourceProbeAssertions.validateCorrelation(source)
        for ((key, value) in listOf("pid" to 456L, "gen" to 2L, "stage" to "GENERATE_END", "request_seq" to 64L,
                "sample_start_ms" to 0L)) {
            val changed = source.last().toMutableMap().apply { put(key, value) }
            rejected { MemoryResourceProbeAssertions.validateCorrelation(listOf(source.first(), changed)) }
        }
        rejected { MemoryResourceProbeAssertions.validateCorrelation(listOf(source.last())) }
        val invalidEnd = JSONObject(MemoryResourceProbeAssertions.serialize(oneSample().records.last())).put("sample_end_ms", Long.MAX_VALUE)
        rejected { MemoryResourceProbeAssertions.validateRecord(invalidEnd.toString() + "\n") }
    }

    @Test fun requestQueueAndRepeatedTrimRemainBounded() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1); val calls = AtomicInteger()
        arm(MemoryProbeProvider { calls.incrementAndGet(); entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); metrics })
        try {
            val trim = MemoryResourceProbe.applicationTrim(10)
            MemoryResourceProbe.afterApplicationTrim(trim); assertTrue(entered.await(5, TimeUnit.SECONDS))
            repeat(20) { MemoryResourceProbe.afterApplicationTrim(trim) }
            MemoryResourceProbe.qwenLoadBegin(); MemoryResourceProbe.generateBegin()
            release.countDown(); assertTrue(MemoryResourceProbe.awaitIdleForTests())
            val snapshot = checkNotNull(MemoryResourceProbe.finish())
            assertTrue(snapshot.truncated); assertTrue(snapshot.dropped > 0)
            assertTrue(snapshot.records.any { it.status == MemoryProbeStatus.LIMIT })
            assertTrue(calls.get() <= 2); MemoryResourceProbeAssertions.lines(snapshot)
        } finally { release.countDown(); MemoryResourceProbe.disarm() }
        val quotaCalls = AtomicInteger()
        arm(MemoryProbeProvider { quotaCalls.incrementAndGet(); metrics }, requests = 15)
        try {
            MemoryResourceProbe.asrBegin(); assertTrue(MemoryResourceProbe.awaitIdleForTests())
            MemoryResourceProbe.qwenLoadBegin()
            val snapshot = checkNotNull(MemoryResourceProbe.finish())
            assertEquals(1, quotaCalls.get()); assertTrue(snapshot.truncated)
            assertTrue(snapshot.records.any { it.status == MemoryProbeStatus.LIMIT })
        } finally { MemoryResourceProbe.disarm() }
    }

    @Test fun recordsFooterAndByteBudgetsRemainTruthful() {
        arm()
        repeat(64) { assertTrue(MemoryResourceProbe.controlledPressureBegin(10) != 0L) }
        val snapshot = checkNotNull(MemoryResourceProbe.finish())
        assertEquals(64, snapshot.records.size); assertFalse(snapshot.truncated)
        val source = snapshot.records.map(MemoryResourceProbeAssertions::serialize)
        for (size in listOf(2047, 2048)) {
            val lines = MemoryResourceProbeAssertions.boundedLines(listOf(padded(source.first(), size)), snapshot.pid, 0, false)
            assertEquals(1L, MemoryResourceProbeAssertions.validateFooter(lines.last())["records"])
        }
        val rejected = MemoryResourceProbeAssertions.boundedLines(listOf(padded(source.first(), 2049)), snapshot.pid, 0, false)
        assertEquals(0L, MemoryResourceProbeAssertions.validateFooter(rejected.last())["records"])
        for (last in listOf(1919, 1920)) {
            val lines = MemoryResourceProbeAssertions.boundedLines(source.mapIndexed { index, line -> padded(line, if (index == 63) last else 2048) }, snapshot.pid, 0, false)
            assertEquals(129024 + last + 128, lines.sumOf { it.toByteArray().size })
            assertEquals(false, MemoryResourceProbeAssertions.validateFooter(lines.last())["truncated"])
        }
        val over = MemoryResourceProbeAssertions.boundedLines(source.mapIndexed { index, line -> padded(line, if (index == 63) 1921 else 2048) }, snapshot.pid, 0, false)
        assertEquals(63L, MemoryResourceProbeAssertions.validateFooter(over.last())["records"])
        assertEquals(true, MemoryResourceProbeAssertions.validateFooter(over.last())["truncated"])
        arm(dropped = Int.MAX_VALUE - 1)
        repeat(66) { MemoryResourceProbe.controlledPressureBegin(null) }
        val capped = checkNotNull(MemoryResourceProbe.finish())
        assertEquals(64, capped.records.size); assertEquals(Int.MAX_VALUE, capped.dropped)
        assertEquals(true, MemoryResourceProbeAssertions.validateFooter(MemoryResourceProbeAssertions.lines(capped).last())["truncated"])
    }

    @Test fun lateBlockedSampleCannotMutateFinalSnapshot() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1); val returned = CountDownLatch(1)
        arm(MemoryProbeProvider { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); returned.countDown(); metrics })
        try {
            val oldToken = MemoryResourceProbe.asrBegin(); assertTrue(entered.await(5, TimeUnit.SECONDS))
            val frozen = checkNotNull(MemoryResourceProbe.finish())
            assertTrue(frozen.truncated)
            assertTrue(frozen.records.any { it.status == MemoryProbeStatus.LIMIT && it.end == null })
            val before = MemoryResourceProbeAssertions.lines(frozen)
            val starts = MemoryResourceProbe.workerStartsForTests()
            assertFalse(MemoryResourceProbe.armForTests(MemoryProbeProvider { metrics }, Clock(), gen = 2))
            assertEquals(starts, MemoryResourceProbe.workerStartsForTests())
            release.countDown(); assertTrue(returned.await(5, TimeUnit.SECONDS))
            assertTrue(MemoryResourceProbe.awaitRetirementForTests())
            arm(gen = 2)
            MemoryResourceProbe.asrClosed(oldToken)
            assertEquals(before, MemoryResourceProbeAssertions.lines(frozen))
            assertTrue(MemoryResourceProbe.recordsForTests().isEmpty())
        } finally { release.countDown(); MemoryResourceProbe.disarm() }
        assertTrue(MemoryResourceProbe.awaitRetirementForTests())
        val admissionEntered = CountDownLatch(1); val admissionRelease = CountDownLatch(1)
        val producerDone = CountDownLatch(1); val sampleCalls = AtomicInteger()
        assertTrue(MemoryResourceProbe.armForTests(MemoryProbeProvider { sampleCalls.incrementAndGet(); metrics }, Clock(),
            requestAdmissionForTests = { admissionEntered.countDown(); check(admissionRelease.await(5, TimeUnit.SECONDS)) }))
        val trimToken = MemoryResourceProbe.applicationTrim(10)
        val producer = Thread { try { MemoryResourceProbe.afterApplicationTrim(trimToken) } finally { producerDone.countDown() } }
        try {
            producer.start(); assertTrue(admissionEntered.await(5, TimeUnit.SECONDS))
            val snapshot = checkNotNull(MemoryResourceProbe.finish())
            assertTrue(snapshot.truncated)
            val before = MemoryResourceProbeAssertions.lines(snapshot)
            assertFalse(MemoryResourceProbe.armForTests(MemoryProbeProvider { metrics }, Clock()))
            admissionRelease.countDown(); assertTrue(producerDone.await(5, TimeUnit.SECONDS))
            assertTrue(MemoryResourceProbe.awaitRetirementForTests())
            assertEquals(0, sampleCalls.get())
            assertEquals(before, MemoryResourceProbeAssertions.lines(snapshot))
        } finally { admissionRelease.countDown(); producer.join(1000); MemoryResourceProbe.disarm() }
    }

    @Test fun diagnosticFailuresPreserveOriginalOutcomeAndDisarm() {
        arm(); val original = AssertionError("synthetic original")
        var observed: Throwable? = null
        try { try { throw original } finally {
            MemoryResourceProbeAssertions.finishAndEmit { throw IllegalStateException("synthetic export secret") }
        } } catch (failure: Throwable) { observed = failure }
        assertSame(original, observed); assertNull(MemoryResourceProbe.finish())
        arm(); MemoryResourceProbeAssertions.finishAndEmit { throw IllegalStateException("synthetic export secret") }
        assertNull(MemoryResourceProbe.finish())
    }

    @Test fun privateProviderPayloadNeverEscapesClosedExport() {
        val privateText = "synthetic_private_prompt_and_note"
        val source = "VmRSS: $privateText kB\n".toByteArray()
        arm(MemoryProbeProvider { metrics.copy(rss = AndroidMemoryProbeProvider.parseRss(source, source.size)) })
        try {
            MemoryResourceProbe.asrBegin(); assertTrue(MemoryResourceProbe.awaitIdleForTests())
            val snapshot = checkNotNull(MemoryResourceProbe.finish())
            assertEquals(MemoryProbeStatus.PARTIAL, snapshot.records.last().status)
            assertFalse(MemoryResourceProbeAssertions.lines(snapshot).joinToString("").contains(privateText))
            assertNull(snapshot.records.last().metrics?.rss)
        } finally { MemoryResourceProbe.disarm() }
    }

    @Test fun lifecycleMarkersFollowActualCloseBoundaries() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bytes = byteArrayOf(1, 2, 3)
        val directory = File(context.noBackupFilesDir, "memory-probe-controlled-model")
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val store = LocalModelStore(directory, LocalModelStore.Spec(3, hash))
        store.install(bytes.inputStream(), null) { false }
        val sampled = CountDownLatch(1); val sampleRelease = CountDownLatch(1)
        val generated = CountDownLatch(1); val generationRelease = CountDownLatch(1)
        val closing = CountDownLatch(1); val closeRelease = CountDownLatch(1)
        val closed = java.util.concurrent.atomic.AtomicBoolean(false)
        val engine = object : LocalLlmCoordinator.Engine {
            override fun create() = 9L
            override fun load(handle: Long, path: String) = true
            override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
                generated.countDown(); check(generationRelease.await(5, TimeUnit.SECONDS)); return 0
            }
            override fun cancel(handle: Long) = Unit
            override fun close(handle: Long) { closing.countDown(); check(closeRelease.await(5, TimeUnit.SECONDS)); closed.set(true) }
        }
        val coordinator = LocalLlmCoordinator(context.applicationContext as Application, store, { engine })
        val owner = coordinator.subscribe { _, _ -> }
        arm(MemoryProbeProvider { sampled.countDown(); check(sampleRelease.await(5, TimeUnit.SECONDS)); metrics })
        try {
            // Actual coordinator hooks execute around the controlled Engine; no fabricated lifecycle record.
            assertTrue(coordinator.answer(owner, "Привет")); assertTrue(generated.await(5, TimeUnit.SECONDS))
            assertTrue(sampled.await(5, TimeUnit.SECONDS))
            generationRelease.countDown(); assertTrue(closing.await(5, TimeUnit.SECONDS))
            assertFalse(closed.get())
            assertFalse(MemoryResourceProbe.recordsForTests().any { it.stage == MemoryProbeStage.WORKER_CLOSED })
            closeRelease.countDown(); coordinator.workerBarrierForTests()
            assertTrue(closed.get())
            assertTrue(MemoryResourceProbe.recordsForTests().any { it.stage == MemoryProbeStage.WORKER_CLOSED })
            sampleRelease.countDown(); assertTrue(MemoryResourceProbe.awaitIdleForTests())
            val snapshot = checkNotNull(MemoryResourceProbe.finish())
            val markers = snapshot.records.filter { it.request == null }.map { it.stage }
            assertTrue(markers.indexOf(MemoryProbeStage.GENERATE_END) < markers.indexOf(MemoryProbeStage.WORKER_CLOSED))
        } finally {
            sampleRelease.countDown(); generationRelease.countDown(); closeRelease.countDown()
            MemoryResourceProbe.disarm(); coordinator.unsubscribe(owner); coordinator.shutdownForTests(); store.delete()
        }
    }

    @Test fun controlledMarkersNeverImplyOsProvenance() {
        arm()
        try {
            val controlled = MemoryResourceProbe.controlledPressureBegin(10)
            val callback = MemoryResourceProbe.applicationTrim(10)
            MemoryResourceProbe.controlledPressureEnd(controlled, 10)
            MemoryResourceProbe.afterApplicationTrim(callback)
            assertTrue(MemoryResourceProbe.awaitIdleForTests())
            val snapshot = checkNotNull(MemoryResourceProbe.finish())
            assertTrue(snapshot.records.any { it.provenance == MemoryProbeProvenance.CONTROLLED_TEST })
            assertTrue(snapshot.records.filter { it.stage == MemoryProbeStage.APP_TRIM }.all { it.provenance == MemoryProbeProvenance.CALLBACK_UNKNOWN })
        } finally { MemoryResourceProbe.disarm() }
        arm()
        val token = MemoryResourceProbe.applicationTrim(257)
        MemoryResourceProbe.afterApplicationTrim(token); assertTrue(MemoryResourceProbe.awaitIdleForTests())
        val unknown = checkNotNull(MemoryResourceProbe.finish())
        assertTrue(unknown.records.all { it.trim == null && it.provenance == MemoryProbeProvenance.CALLBACK_UNKNOWN })
        parsed(unknown)
    }

    @Test fun processBoundariesDoNotInventSuiteRetention() {
        arm(pid = 123)
        MemoryResourceProbe.boundary(MemoryProbeStage.SUITE_START)
        val token = MemoryResourceProbe.asrBegin(); assertTrue(MemoryResourceProbe.awaitIdleForTests())
        MemoryResourceProbe.boundary(MemoryProbeStage.SUITE_END)
        val first = checkNotNull(MemoryResourceProbe.finish())
        assertEquals(0, first.records.first().gen); assertEquals(0, first.records.last().gen)
        arm(gen = 2, pid = 456)
        MemoryResourceProbe.asrClosed(token)
        MemoryResourceProbe.boundary(MemoryProbeStage.SUITE_START)
        val second = checkNotNull(MemoryResourceProbe.finish())
        assertEquals(1, second.records.size)
        val merged = parsed(first) + parsed(second).map { it.toMutableMap().apply { put("seq", first.records.size.toLong() + 1) } }
        rejected { MemoryResourceProbeAssertions.validateCorrelation(merged) }
        // A process boundary is recorded, never classified as cross-process resource retention.
    }
}
