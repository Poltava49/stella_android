package com.samantha.assistant

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual logger/ZIP only; synthetic typed facts never issue resource authority. */
@RunWith(AndroidJUnit4::class)
class DeviceDiagnosticsBackendIndependentTest {
    private class Clock(var now: Long = 1000L) {
        var calls = 0
        var failure: Throwable? = null
        fun read(): Long { calls++; failure?.let { throw it }; return now }
    }
    private fun logger(clock: Clock = Clock(), build: DiagnosticBuildInfo =
        DiagnosticBuildInfo("1.0", 1L, 33, "Synthetic device")) = DeviceDiagnostics(build, clock::read)
    private fun stage(code: DiagnosticCode = DiagnosticCode.READY) = DeviceDiagnosticEvent.Stage(
        DiagnosticArea.CAPTURE, DiagnosticStage.CAPTURING, code, DiagnosticFlag.YES)
    private fun entries(snapshot: DeviceDiagnosticSnapshot): Map<String, ByteArray> {
        val output = ByteArrayOutputStream()
        writeDiagnosticZip(snapshot, output)
        assertTrue("Whole ZIP includes overhead", output.size() <= 1048576)
        val result = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(output.toByteArray())).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                assertFalse(entry.isDirectory); assertNull(entry.comment); assertNull(entry.extra)
                assertFalse("No duplicate ZIP entries", result.containsKey(entry.name))
                result[entry.name] = zip.readBytes()
                zip.closeEntry()
            }
        }
        assertEquals(setOf("manifest.json", "events.jsonl"), result.keys)
        for (bytes in result.values) Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
        return result
    }
    private fun lines(snapshot: DeviceDiagnosticSnapshot): List<JSONObject> =
        checkNotNull(entries(snapshot)["events.jsonl"]).toString(Charsets.UTF_8)
            .lineSequence().filter { it.isNotBlank() }.map(::JSONObject).toList()
    private fun canonical(snapshot: DeviceDiagnosticSnapshot): Map<String, String> =
        entries(snapshot).mapValues { it.value.toString(Charsets.UTF_8) }

    @Test fun offAndStoppedRecordNeverReadClockOrStoreEvents() {
        val clock = Clock(); val subject = logger(clock)
        clock.failure = AssertionError("OFF clock cannot be called")
        subject.record(stage())
        assertEquals(0, clock.calls); assertFalse(subject.state().recording)
        assertEquals(0, subject.state().eventCount)
        clock.failure = null; subject.start(); subject.record(stage()); subject.stop()
        val calls = clock.calls; val state = subject.state()
        clock.failure = AssertionError("STOPPED clock cannot be called")
        subject.record(stage(DiagnosticCode.UNKNOWN))
        assertEquals(calls, clock.calls); assertEquals(state.eventCount, subject.state().eventCount)
        assertEquals(state.droppedCount, subject.state().droppedCount)
    }

    @Test fun actualStartStopClearAndRepeatSemanticsDoNotResetActiveSession() {
        val subject = logger(); subject.start(); subject.record(stage())
        subject.start(); assertEquals(1, subject.state().eventCount)
        subject.stop(); subject.stop(); assertFalse(subject.state().recording)
        assertEquals(1, subject.state().eventCount)
        subject.start(); assertTrue(subject.state().recording)
        assertEquals(0, subject.state().eventCount); assertEquals(0L, subject.state().droppedCount)
        subject.record(stage()); subject.clear()
        assertFalse(subject.state().recording); assertEquals(0, subject.state().eventCount)
        assertEquals(0, lines(subject.snapshot()).size)
    }

    @Test fun realTypedFiveVariantsRoundTripAsJsonWithoutMessagesOrAttachments() {
        val subject = logger(); subject.start()
        subject.record(DeviceDiagnosticEvent.Context(DiagnosticFlag.YES, DiagnosticFlag.NO,
            DiagnosticFlag.UNKNOWN, DiagnosticFlag.NO))
        subject.record(DeviceDiagnosticEvent.Catalog(DiagnosticArea.TTS, DiagnosticRead.DENIED, emptyList()))
        subject.record(DeviceDiagnosticEvent.Gate(DiagnosticArea.SEARCH, DiagnosticGate.SEARCH_SETTLED,
            DiagnosticFlag.UNKNOWN))
        subject.record(DeviceDiagnosticEvent.Stage(DiagnosticArea.SEARCH, DiagnosticStage.SEARCHING,
            DiagnosticCode.RATE_LIMITED, DiagnosticFlag.YES))
        subject.record(DeviceDiagnosticEvent.Download(DiagnosticStage.DOWNLOADING, 0L, null, 429,
            DiagnosticFailure.HTTP))
        subject.stop()
        assertEquals(5, subject.state().eventCount); assertEquals(0L, subject.state().droppedCount)
        val decoded = lines(subject.snapshot()); assertEquals(5, decoded.size)
        val expected = listOf(
            setOf("microphone", "bluetooth", "notifications", "locked"),
            setOf("area", "read", "devices"), setOf("area", "gate", "allowed"),
            setOf("area", "stage", "code", "busy"),
            setOf("stage", "receivedBytes", "totalBytes", "httpStatus", "failure"))
        val common = setOf("sequence", "elapsedMs", "type")
        decoded.forEachIndexed { index, row ->
            assertEquals(expected[index] + common, row.keys().asSequence().toSet())
            assertEquals((index + 1).toLong(), row.getLong("sequence"))
            assertEquals(0L, row.getLong("elapsedMs"))
        }
        assertEquals("DENIED", decoded[1].getString("read"))
        assertEquals(0, decoded[1].getJSONArray("devices").length())
        assertTrue(decoded[4].isNull("totalBytes"))
        val manifest = JSONObject(checkNotNull(canonical(subject.snapshot())["manifest.json"]))
        assertEquals(setOf("schemaVersion", "build", "recording", "elapsedMs", "eventCount", "droppedCount", "truncated"),
            manifest.keys().asSequence().toSet())
        assertEquals(setOf("appVersionName", "appVersionCode", "sdk", "deviceModel"),
            manifest.getJSONObject("build").keys().asSequence().toSet())
        assertEquals(1, manifest.getInt("schemaVersion")); assertFalse(manifest.getBoolean("recording"))
        assertEquals(5, manifest.getInt("eventCount"))
        val all = decoded.joinToString("\n")
        for (expected in listOf("DENIED", "SEARCH_SETTLED", "SEARCHING", "RATE_LIMITED", "HTTP"))
            assertTrue("Closed typed literal $expected", all.contains(expected))
        for (forbidden in listOf("Throwable", "stackTrace", "uri", "transcript", "noteText", "apiKey"))
            assertFalse(all.contains(forbidden))
    }

    @Test fun countCapEvictsOldestAndRetainsLatestWithoutUnboundedQueue() {
        val subject = logger(); subject.start()
        repeat(256) { subject.record(stage()) }
        assertEquals(256, subject.state().eventCount); assertEquals(0L, subject.state().droppedCount)
        subject.record(stage(DiagnosticCode.DEVICE_LOST)); subject.stop()
        assertEquals(256, subject.state().eventCount); assertEquals(1L, subject.state().droppedCount)
        val decoded = lines(subject.snapshot()); assertEquals(256, decoded.size)
        assertTrue(decoded.last().toString().contains("DEVICE_LOST"))
    }

    @Test fun mutableCatalogIsCopiedAndSnapshotsSurviveClearAndNewSessions() {
        val clock = Clock(); val subject = logger(clock)
        val devices = mutableListOf(DiagnosticDevice(7, DiagnosticFamily.USB_HEADSET, true, false))
        subject.start(); subject.record(DeviceDiagnosticEvent.Catalog(DiagnosticArea.CAPTURE,
            DiagnosticRead.SUCCESS, devices))
        devices.clear(); devices.add(DiagnosticDevice(99, DiagnosticFamily.BUILTIN, false, true))
        subject.stop(); val snapshot = subject.snapshot(); val before = canonical(snapshot)
        assertTrue(checkNotNull(before["events.jsonl"]).contains("USB_HEADSET"))
        assertFalse(checkNotNull(before["events.jsonl"]).contains("BUILTIN"))
        subject.clear(); clock.now = 2000L; subject.start(); subject.record(stage())
        assertEquals(before, canonical(snapshot))
    }

    @Test fun catalog64LimitAndBytePressureStayBoundedWithoutHeapClaim() {
        for (count in listOf(63, 64, 65)) {
            val subject = logger(); subject.start()
            subject.record(DeviceDiagnosticEvent.Catalog(DiagnosticArea.WAKE, DiagnosticRead.SUCCESS,
                List(count) { DiagnosticDevice(it, DiagnosticFamily.OTHER, true, true) }))
            subject.stop(); assertEquals(1, subject.state().eventCount)
            if (count <= 64) assertEquals(0L, subject.state().droppedCount)
            else assertTrue(subject.state().droppedCount > 0)
            val data = lines(subject.snapshot()).single().toString()
            if (count == 65) assertFalse("65th id is truncated", data.contains("\"id\":64"))
        }
        val subject = logger(); subject.start()
        val large = DeviceDiagnosticEvent.Catalog(DiagnosticArea.CAPTURE, DiagnosticRead.SUCCESS,
            List(64) { DiagnosticDevice(Int.MIN_VALUE + it, DiagnosticFamily.WIRED_HEADSET, true, true) })
        repeat(256) { subject.record(large) }; subject.stop()
        assertTrue(subject.state().eventCount <= 256)
        assertTrue("Byte budget evicts before count budget", subject.state().droppedCount > 0)
        val events = checkNotNull(entries(subject.snapshot())["events.jsonl"])
        assertTrue(events.size <= 262144)
        for (line in events.toString(Charsets.UTF_8).lineSequence().filter { it.isNotEmpty() })
            assertTrue(line.toByteArray(Charsets.UTF_8).size <= 8192)
        // Exact ring records+index reservation is independently source-audited; ZIP length is not heap proof.
    }

    @Test fun invalidDownloadNumbersAreRejectedWholeAndUnknownTotalsRemainNull() {
        val invalid = listOf(
            DeviceDiagnosticEvent.Download(DiagnosticStage.DOWNLOADING, -1, null, null, DiagnosticFailure.NONE),
            DeviceDiagnosticEvent.Download(DiagnosticStage.DOWNLOADING, 0, -1, null, DiagnosticFailure.NONE),
            DeviceDiagnosticEvent.Download(DiagnosticStage.DOWNLOADING, 0, null, 99, DiagnosticFailure.NONE),
            DeviceDiagnosticEvent.Download(DiagnosticStage.DOWNLOADING, 0, null, 600, DiagnosticFailure.NONE))
        val subject = logger(); subject.start(); invalid.forEach(subject::record)
        assertEquals(0, subject.state().eventCount); assertEquals(4L, subject.state().droppedCount)
        for (status in listOf<Int?>(null, 100, 599)) subject.record(DeviceDiagnosticEvent.Download(
            DiagnosticStage.DOWNLOADING, Long.MAX_VALUE, null, status, DiagnosticFailure.NONE))
        subject.stop(); assertEquals(3, subject.state().eventCount)
        for (line in lines(subject.snapshot())) assertTrue(line.toString().contains("null"))
    }

    @Test fun clockRollbackAndFailureDropEventsWithoutEscapingIntoProductFlow() {
        val clock = Clock(); val subject = logger(clock); subject.start(); subject.record(stage())
        clock.now = 999; subject.record(stage()); assertEquals(1, subject.state().eventCount)
        assertEquals(1L, subject.state().droppedCount)
        clock.now = 1001; clock.failure = IOException("PRIVATE_clock_failure")
        subject.record(stage()); assertEquals(1, subject.state().eventCount)
        assertEquals(2L, subject.state().droppedCount)
        clock.failure = null; subject.stop()
        assertFalse(canonical(subject.snapshot()).values.joinToString().contains("PRIVATE_clock_failure"))
    }

    @Test fun metadataUtf8BoundariesAndInvalidNumbersNeverExportBrokenStrings() {
        fun manifest(build: DiagnosticBuildInfo): String {
            val subject = logger(build = build)
            subject.start(); subject.record(stage()); subject.stop()
            return checkNotNull(entries(subject.snapshot())["manifest.json"]).toString(Charsets.UTF_8)
        }
        for (size in listOf(63, 64, 65)) {
            val raw = manifest(DiagnosticBuildInfo("a".repeat(size), 0L, 1, "M"))
            assertTrue(raw.contains("a".repeat(minOf(size, 64))))
            assertFalse(raw.contains("a".repeat(65)))
        }
        for (size in listOf(127, 128, 129)) {
            val raw = manifest(DiagnosticBuildInfo("V", 1L, 33, "b".repeat(size)))
            assertTrue(raw.contains("b".repeat(minOf(size, 128))))
            assertFalse(raw.contains("b".repeat(129)))
        }
        val multibyte = manifest(DiagnosticBuildInfo("я".repeat(31) + "😀", -1L, 0,
            "я".repeat(63) + "😀"))
        assertTrue(multibyte.contains("я".repeat(31)))
        assertTrue(multibyte.contains("я".repeat(63)))
        assertFalse(multibyte.contains("😀"))
        assertFalse(multibyte.contains("\uFFFD"))
        assertTrue(multibyte.contains("null"))
        val malformed = manifest(DiagnosticBuildInfo("\ud800", null, null, "\udc00"))
        assertTrue(malformed.contains("UNKNOWN")); assertFalse(malformed.contains("\uFFFD"))
        val controls = manifest(DiagnosticBuildInfo("V\u0000X", 0L, 1, "M\u0001Y"))
        assertFalse(controls.contains("\\u0000")); assertFalse(controls.contains("\\u0001"))
    }

    @Test fun closedEnumsRoundTripWithoutPromotingUnknownToReady() {
        val subject = logger(); subject.start()
        for (flag in DiagnosticFlag.entries) subject.record(DeviceDiagnosticEvent.Context(flag, flag, flag, flag))
        for (read in DiagnosticRead.entries) subject.record(DeviceDiagnosticEvent.Catalog(
            DiagnosticArea.WAKE, read, emptyList()))
        for (gate in DiagnosticGate.entries) subject.record(DeviceDiagnosticEvent.Gate(
            DiagnosticArea.CAPTURE, gate, DiagnosticFlag.UNKNOWN))
        for (code in DiagnosticCode.entries) subject.record(stage(code))
        for (stage in DiagnosticStage.entries) subject.record(DeviceDiagnosticEvent.Stage(
            DiagnosticArea.TTS, stage, DiagnosticCode.UNKNOWN, DiagnosticFlag.UNKNOWN))
        for (failure in DiagnosticFailure.entries) subject.record(DeviceDiagnosticEvent.Download(
            DiagnosticStage.UNKNOWN, 0L, null, null, failure))
        subject.record(DeviceDiagnosticEvent.Catalog(DiagnosticArea.CAPTURE, DiagnosticRead.SUCCESS,
            DiagnosticFamily.entries.mapIndexed { index, family -> DiagnosticDevice(index, family, true, false) }))
        subject.stop()
        val raw = checkNotNull(canonical(subject.snapshot())["events.jsonl"])
        for (value in DiagnosticCode.entries) assertTrue(raw.contains(value.name))
        for (value in DiagnosticGate.entries) assertTrue(raw.contains(value.name))
        for (value in DiagnosticFamily.entries) assertTrue(raw.contains(value.name))
        assertEquals(0L, subject.state().droppedCount)
    }

    @Test fun zipHelperFinishesTwoEntriesWithoutClosingCallerOutput() {
        val subject = logger(); subject.start(); subject.record(stage()); subject.stop()
        val bytes = ByteArrayOutputStream(); var closes = 0
        val output = object : OutputStream() {
            override fun write(value: Int) = bytes.write(value)
            override fun write(value: ByteArray, offset: Int, length: Int) = bytes.write(value, offset, length)
            override fun close() { closes++; bytes.close() }
        }
        writeDiagnosticZip(subject.snapshot(), output)
        assertEquals(0, closes)
        assertTrue(bytes.size() > 0); assertTrue(bytes.size() <= 1048576)
        output.close(); assertEquals(1, closes)
        assertEquals(setOf("manifest.json", "events.jsonl"), entries(subject.snapshot()).keys)
    }

    @Test(timeout = 10000) fun heldActualZipWriteDoesNotHoldLoggerOrCloseCallerStream() {
        val subject = logger(); subject.start(); subject.record(stage()); subject.stop()
        val snapshot = subject.snapshot(); subject.start()
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val first = AtomicBoolean(); val bytes = ByteArrayOutputStream(); var closes = 0
        val output = object : OutputStream() {
            override fun write(value: Int) {
                if (first.compareAndSet(false, true)) {
                    entered.countDown(); assertTrue(release.await(3, TimeUnit.SECONDS))
                }
                bytes.write(value)
            }
            override fun close() { closes++ }
        }
        val exporter = Executors.newSingleThreadExecutor()
        val producer = Executors.newSingleThreadExecutor()
        try {
            val export = exporter.submit { writeDiagnosticZip(snapshot, output) }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            producer.submit { subject.record(stage(DiagnosticCode.DEVICE_LOST)) }.get(1, TimeUnit.SECONDS)
            assertEquals(1, subject.state().eventCount)
            assertEquals(0, closes)
            release.countDown(); export.get(2, TimeUnit.SECONDS)
            assertEquals(0, closes); assertTrue(bytes.size() > 0)
        } finally {
            release.countDown(); exporter.shutdownNow(); producer.shutdownNow()
            assertTrue(exporter.awaitTermination(2, TimeUnit.SECONDS))
            assertTrue(producer.awaitTermination(2, TimeUnit.SECONDS))
        }
        // This proves snapshot/producer separation, not the separate SAF owner's cancel settlement.
    }

    @Test fun zipWriteFailureIsNotReportedAsSuccessfulArchiveAndDoesNotCloseForeignOutput() {
        val subject = logger(); subject.start(); subject.record(stage()); subject.stop()
        val failure = IOException("PRIVATE_write_failure"); var closes = 0
        val output = object : OutputStream() {
            override fun write(value: Int) { throw failure }
            override fun close() { closes++ }
        }
        assertSame(failure, assertThrows(IOException::class.java) { writeDiagnosticZip(subject.snapshot(), output) })
        assertEquals(0, closes)
        assertFalse(canonical(subject.snapshot()).values.joinToString().contains("PRIVATE_write_failure"))
    }
}
