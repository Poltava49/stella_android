package com.samantha.assistant

import android.net.Uri
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.Executor
import java.util.concurrent.Executors

internal enum class DiagnosticExportStatus { IDLE, PICKING, WRITING, INCOMPLETE, SAVED, FAILED, CANCELLED }
internal data class DeviceDiagnosticExportState(val busy: Boolean, val status: DiagnosticExportStatus)
internal sealed interface DeviceDiagnosticExportRequest

/** One retained owner. Cancellation never invents completion of blocked provider IO. */
internal class DeviceDiagnosticExporter(
    private val openOutput: (Uri) -> OutputStream?,
    private val worker: Executor = Executors.newSingleThreadExecutor(),
    private val closer: Executor = Executors.newSingleThreadExecutor(),
) {
    private class Job(val snapshot: DeviceDiagnosticSnapshot) : DeviceDiagnosticExportRequest {
        var started = false
        var revoked = false
        var cancelCloseScheduled = false
        var stream: OutputStream? = null
        var closing = false
        var closed = false
        var done = false
        var writeFailure: Throwable? = null
        var closeFailure: Throwable? = null
        var cancellationDispatchFailure: Throwable? = null
    }
    private val lock = Any()
    private var current: Job? = null
    private var status = DiagnosticExportStatus.IDLE
    fun state(): DeviceDiagnosticExportState = synchronized(lock) { DeviceDiagnosticExportState(current != null, status) }
    fun prepare(snapshot: DeviceDiagnosticSnapshot): DeviceDiagnosticExportRequest? = synchronized(lock) {
        if (current != null || snapshot.recording || snapshot.eventCount == 0) null
        else Job(snapshot).also { current = it; status = DiagnosticExportStatus.PICKING }
    }
    fun begin(request: DeviceDiagnosticExportRequest, uri: Uri) {
        val job = synchronized(lock) {
            val own = current ?: return
            if (own !== request || own.started || own.revoked) return
            own.started = true; status = DiagnosticExportStatus.WRITING; own
        }
        try { worker.execute { write(job, uri) } }
        catch (failure: Throwable) { synchronized(lock) { job.writeFailure = failure; job.done = true; job.closed = true; settle(job) } }
    }
    fun cancel(request: DeviceDiagnosticExportRequest) {
        val job = synchronized(lock) {
            val own = current ?: return
            if (own !== request) return
            own.revoked = true
            if (!own.started) { current = null; status = DiagnosticExportStatus.CANCELLED; return }
            status = DiagnosticExportStatus.INCOMPLETE
            if (own.cancelCloseScheduled) return
            own.cancelCloseScheduled = true
            own
        }
        // A separate retained closer can interrupt a blocked write. It has no retry.
        try { closer.execute { close(job) } } catch (failure: Throwable) { synchronized(lock) { job.cancellationDispatchFailure = failure } }
    }
    private fun allowed(job: Job) = synchronized(lock) { current === job && !job.revoked }
    private fun write(job: Job, uri: Uri) {
        try {
            if (!allowed(job)) throw IOException()
            val stream = openOutput(uri) ?: throw IOException()
            synchronized(lock) { job.stream = stream }
            val guarded = object : OutputStream() {
                override fun write(value: Int) { if (!allowed(job)) throw IOException(); stream.write(value); if (!allowed(job)) throw IOException() }
                override fun write(data: ByteArray, offset: Int, length: Int) { if (!allowed(job)) throw IOException(); stream.write(data, offset, length); if (!allowed(job)) throw IOException() }
            }
            if (!allowed(job)) throw IOException()
            writeDiagnosticZip(job.snapshot, guarded)
        } catch (failure: Throwable) { synchronized(lock) { job.writeFailure = failure } }
        finally {
            close(job)
            synchronized(lock) {
                job.done = true
                if (job.stream == null) job.closed = true
                settle(job)
            }
        }
    }
    private fun close(job: Job) {
        val stream = synchronized(lock) {
            if (job.closing || job.closed) return
            val own = job.stream ?: return
            job.closing = true; own
        }
        try { stream.close() } catch (failure: Throwable) { synchronized(lock) { job.closeFailure = failure } }
        finally { synchronized(lock) { job.closed = true; settle(job) } }
    }
    private fun settle(job: Job) {
        if (current === job && job.done && job.closed) {
            current = null
            status = when { job.revoked -> DiagnosticExportStatus.CANCELLED; job.writeFailure != null || job.closeFailure != null || job.cancellationDispatchFailure != null -> DiagnosticExportStatus.FAILED; else -> DiagnosticExportStatus.SAVED }
        }
    }
}
