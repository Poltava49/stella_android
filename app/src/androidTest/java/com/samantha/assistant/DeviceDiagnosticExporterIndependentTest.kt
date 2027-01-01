package com.samantha.assistant

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipInputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual export owner, actual issued snapshot; fake only document IO and explicit executors. */
@RunWith(AndroidJUnit4::class)
class DeviceDiagnosticExporterIndependentTest {
    private val uri = Uri.parse("content://synthetic.diagnostics/document/one")
    private val direct = Executor { it.run() }
    private class Queued : Executor {
        val jobs = ArrayDeque<Runnable>()
        var submissions = 0
        override fun execute(command: Runnable) { submissions++; jobs.addLast(command) }
        fun runNext() = jobs.removeFirst().run()
    }
    private fun logger(): DeviceDiagnostics = DeviceDiagnostics(DiagnosticBuildInfo("synthetic", 1, 33, "fixture")) { 1000L }
    private fun stoppedSnapshot(): DeviceDiagnosticSnapshot = logger().let {
        it.start(); it.record(DeviceDiagnosticEvent.Stage(DiagnosticArea.WAKE, DiagnosticStage.SETTLED,
            DiagnosticCode.UNKNOWN, DiagnosticFlag.NO)); it.stop(); it.snapshot()
    }
    private fun archiveEvents(bytes: ByteArray): String {
        var events: String? = null
        val names = mutableListOf<String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                names.add(entry.name)
                val data = zip.readBytes()
                if (entry.name == "events.jsonl") events = data.toString(Charsets.UTF_8)
            }
        }
        assertEquals(listOf("manifest.json", "events.jsonl"), names)
        return checkNotNull(events)
    }

    @Test fun onlyStoppedNonemptySnapshotPreparesAndCancelBeforeBeginDoesNoIo() {
        var opens = 0; val worker = Queued(); val closer = Queued()
        val owner = DeviceDiagnosticExporter({ opens++; ByteArrayOutputStream() }, worker, closer)
        val log = logger()
        assertNull(owner.prepare(log.snapshot()))
        log.start(); log.record(DeviceDiagnosticEvent.Context(DiagnosticFlag.UNKNOWN,
            DiagnosticFlag.UNKNOWN, DiagnosticFlag.UNKNOWN, DiagnosticFlag.UNKNOWN))
        assertNull(owner.prepare(log.snapshot()))
        log.stop(); val request = checkNotNull(owner.prepare(log.snapshot()))
        assertTrue(owner.state().busy); assertEquals(DiagnosticExportStatus.PICKING, owner.state().status)
        assertNull(owner.prepare(log.snapshot()))
        owner.cancel(request); owner.cancel(request); owner.begin(request, uri)
        assertFalse(owner.state().busy); assertEquals(DiagnosticExportStatus.CANCELLED, owner.state().status)
        assertEquals(0, opens); assertEquals(0, worker.submissions); assertEquals(0, closer.submissions)
    }

    @Test fun staleActualRequestCannotConsumeOrCancelNewPendingSnapshot() {
        var opens = 0
        val owner = DeviceDiagnosticExporter({ opens++; ByteArrayOutputStream() }, direct, direct)
        val old = checkNotNull(owner.prepare(stoppedSnapshot())); owner.cancel(old)
        val current = checkNotNull(owner.prepare(stoppedSnapshot()))
        owner.begin(old, uri); owner.cancel(old)
        assertEquals(0, opens); assertTrue(owner.state().busy)
        assertEquals(DiagnosticExportStatus.PICKING, owner.state().status)
        owner.begin(current, uri)
        assertEquals(1, opens); assertEquals(DiagnosticExportStatus.SAVED, owner.state().status)
        owner.begin(current, uri); assertEquals(1, opens)
    }

    @Test fun successWaitsForActualCloseAndWritesExactRetainedSnapshotOnce() {
        val bytes = ByteArrayOutputStream(); var opens = 0; var closes = 0
        lateinit var owner: DeviceDiagnosticExporter
        val output = object : OutputStream() {
            override fun write(value: Int) = bytes.write(value)
            override fun write(value: ByteArray, offset: Int, length: Int) = bytes.write(value, offset, length)
            override fun close() {
                assertTrue(owner.state().busy)
                assertEquals(DiagnosticExportStatus.WRITING, owner.state().status)
                closes++
            }
        }
        owner = DeviceDiagnosticExporter({ actual -> assertEquals(uri, actual); opens++; output }, direct, direct)
        val log = logger(); log.start(); log.record(DeviceDiagnosticEvent.Gate(DiagnosticArea.WAKE,
            DiagnosticGate.AUDIO_CLEAN, DiagnosticFlag.UNKNOWN)); log.stop()
        val request = checkNotNull(owner.prepare(log.snapshot()))
        log.clear(); log.start(); log.record(DeviceDiagnosticEvent.Stage(DiagnosticArea.SEARCH,
            DiagnosticStage.SEARCHING, DiagnosticCode.RATE_LIMITED, DiagnosticFlag.YES))
        owner.begin(request, uri); owner.begin(request, uri)
        assertEquals(1, opens); assertEquals(1, closes); assertFalse(owner.state().busy)
        assertEquals(DiagnosticExportStatus.SAVED, owner.state().status)
        val actual = archiveEvents(bytes.toByteArray())
        assertTrue(actual.contains("AUDIO_CLEAN")); assertFalse(actual.contains("RATE_LIMITED"))
    }

    @Test fun openNullDeniedWriteAndCloseErrorsNeverBecomeSavedOrTriggerRetry() {
        for (mode in listOf("null", "open", "write", "close")) {
            var opens = 0; var closes = 0
            val owner = DeviceDiagnosticExporter({
                opens++
                if (mode == "open") throw SecurityException("PRIVATE_provider_denied")
                if (mode == "null") null else object : OutputStream() {
                    override fun write(value: Int) { if (mode == "write") throw IOException("PRIVATE_write") }
                    override fun close() { closes++; if (mode == "close") throw IOException("PRIVATE_close") }
                }
            }, direct, direct)
            val request = checkNotNull(owner.prepare(stoppedSnapshot()))
            owner.begin(request, uri); owner.begin(request, uri)
            assertEquals(1, opens); assertEquals(if (mode == "null" || mode == "open") 0 else 1, closes)
            assertFalse(owner.state().busy); assertEquals(mode, DiagnosticExportStatus.FAILED, owner.state().status)
        }
        // Exact primary/close references are source-audited in private fixed slots, not fabricated by a test getter.
    }

    @Test fun failureAtActualZipEndOfCentralDirectoryCannotPublishSaved() {
        var centralDirectory = false; var finishReached = false; var closes = 0; var window = 0
        val failure = IOException("PRIVATE_zip_finish_failure")
        val owner = DeviceDiagnosticExporter({ object : OutputStream() {
            override fun write(value: Int) {
                window = (window shl 8) or (value and 255)
                if (window == 0x504b0102) centralDirectory = true
                if (centralDirectory && window == 0x504b0506) {
                    finishReached = true; throw failure
                }
            }
            override fun close() { closes++ }
        } }, direct, direct)
        val request = checkNotNull(owner.prepare(stoppedSnapshot())); owner.begin(request, uri)
        assertTrue("Actual central directory was written", centralDirectory)
        assertTrue("Actual ZIP finish reached EOCD", finishReached)
        assertEquals(1, closes); assertFalse(owner.state().busy)
        assertEquals(DiagnosticExportStatus.FAILED, owner.state().status)
    }

    @Test fun cancelQueuedWorkerSuppressesOpenAndRepeatedCancelSchedulesAtMostOneCloser() {
        val worker = Queued(); val closer = Queued(); var opens = 0
        val owner = DeviceDiagnosticExporter({ opens++; ByteArrayOutputStream() }, worker, closer)
        val request = checkNotNull(owner.prepare(stoppedSnapshot())); owner.begin(request, uri)
        owner.cancel(request); owner.cancel(request); owner.cancel(request)
        assertTrue(owner.state().busy); assertEquals(DiagnosticExportStatus.INCOMPLETE, owner.state().status)
        assertEquals(1, worker.submissions); assertEquals(1, closer.submissions)
        assertNull(owner.prepare(stoppedSnapshot()))
        closer.runNext(); assertTrue(owner.state().busy) // A callback with no worker exit is not settlement.
        worker.runNext()
        assertEquals(0, opens); assertFalse(owner.state().busy)
        assertEquals(DiagnosticExportStatus.CANCELLED, owner.state().status)
    }

    @Test(timeout = 10000) fun heldOpenCancelledBeforeStreamReturnClosesActualLateStreamWithoutWriting() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val writes = AtomicInteger(); val closes = AtomicInteger()
        val worker = Executors.newSingleThreadExecutor()
        try {
            val owner = DeviceDiagnosticExporter({
                entered.countDown(); assertTrue(release.await(3, TimeUnit.SECONDS))
                object : OutputStream() {
                    override fun write(value: Int) { writes.incrementAndGet() }
                    override fun close() { closes.incrementAndGet() }
                }
            }, worker, direct)
            val request = checkNotNull(owner.prepare(stoppedSnapshot())); owner.begin(request, uri)
            assertTrue(entered.await(2, TimeUnit.SECONDS)); owner.cancel(request)
            assertTrue(owner.state().busy); assertEquals(0, writes.get()); assertEquals(0, closes.get())
            assertNull(owner.prepare(stoppedSnapshot()))
            release.countDown(); worker.shutdown(); assertTrue(worker.awaitTermination(2, TimeUnit.SECONDS))
            assertEquals(0, writes.get()); assertEquals(1, closes.get()); assertFalse(owner.state().busy)
            assertEquals(DiagnosticExportStatus.CANCELLED, owner.state().status)
        } finally { release.countDown(); worker.shutdownNow(); assertTrue(worker.awaitTermination(2, TimeUnit.SECONDS)) }
    }

    @Test(timeout = 10000) fun closeCompletionAloneDoesNotSettleAStillHeldWriteOrAllowNextExport() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val writes = AtomicInteger(); val closes = AtomicInteger()
        val worker = Executors.newSingleThreadExecutor()
        try {
            val owner = DeviceDiagnosticExporter({ object : OutputStream() {
                override fun write(value: Int) {
                    writes.incrementAndGet(); entered.countDown()
                    assertTrue(release.await(3, TimeUnit.SECONDS))
                }
                override fun close() { closes.incrementAndGet() }
            } }, worker, direct)
            val request = checkNotNull(owner.prepare(stoppedSnapshot())); owner.begin(request, uri)
            assertTrue(entered.await(2, TimeUnit.SECONDS)); owner.cancel(request); owner.cancel(request)
            assertEquals(1, closes.get()); assertTrue(owner.state().busy)
            assertEquals(DiagnosticExportStatus.INCOMPLETE, owner.state().status)
            assertNull(owner.prepare(stoppedSnapshot()))
            release.countDown(); worker.shutdown(); assertTrue(worker.awaitTermination(2, TimeUnit.SECONDS))
            assertEquals(1, writes.get()); assertEquals(1, closes.get()); assertFalse(owner.state().busy)
            assertEquals(DiagnosticExportStatus.CANCELLED, owner.state().status)
        } finally { release.countDown(); worker.shutdownNow(); assertTrue(worker.awaitTermination(2, TimeUnit.SECONDS)) }
    }

    @Test(timeout = 10000) fun completedZipCannotPublishSavedWhileActualCloseIsHeld() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val closes = AtomicInteger(); val worker = Executors.newSingleThreadExecutor()
        try {
            val owner = DeviceDiagnosticExporter({ object : OutputStream() {
                override fun write(value: Int) { }
                override fun close() {
                    closes.incrementAndGet(); entered.countDown()
                    assertTrue(release.await(3, TimeUnit.SECONDS))
                }
            } }, worker, direct)
            val request = checkNotNull(owner.prepare(stoppedSnapshot())); owner.begin(request, uri)
            assertTrue(entered.await(2, TimeUnit.SECONDS)); owner.cancel(request)
            assertEquals(1, closes.get()); assertTrue(owner.state().busy)
            assertEquals(DiagnosticExportStatus.INCOMPLETE, owner.state().status)
            assertNull(owner.prepare(stoppedSnapshot()))
            release.countDown(); worker.shutdown(); assertTrue(worker.awaitTermination(2, TimeUnit.SECONDS))
            assertEquals(1, closes.get()); assertFalse(owner.state().busy)
            assertEquals(DiagnosticExportStatus.CANCELLED, owner.state().status)
        } finally { release.countDown(); worker.shutdownNow(); assertTrue(worker.awaitTermination(2, TimeUnit.SECONDS)) }
    }
}
