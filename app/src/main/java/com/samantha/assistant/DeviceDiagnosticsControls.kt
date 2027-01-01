package com.samantha.assistant

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

internal class DeviceDiagnosticsControls(private val activity: Activity, content: LinearLayout, restoredState: Bundle? = null) {
    private val app = activity.application as SamanthaApplication
    private val logger get() = app.deviceDiagnostics
    private val exporter get() = app.deviceDiagnosticExporter
    private var request: DeviceDiagnosticExportRequest? = null
    private var pendingCode: Int? = null
    private var disposed = false
    private val handler = Handler(Looper.getMainLooper())
    private val status = UiStyle.text(TextView(activity).apply { id = R.id.diagnostics_status })
    private val start: Button
    private val stop: Button
    private val clear: Button
    private val export: Button
    private val cancel: Button
    private val update = object : Runnable { override fun run() { render(); handler.postDelayed(this, 250) } }
    init {
        restoreFloor(restoredState?.getInt(STATE_NEXT, FIRST_CODE) ?: FIRST_CODE)
        content.addView(UiStyle.heading(TextView(activity).apply { setText(R.string.diagnostics_title) }))
        content.addView(UiStyle.text(TextView(activity).apply { setText(R.string.diagnostics_privacy) }))
        content.addView(status)
        fun button(id: Int, title: Int, action: () -> Unit): Button = UiStyle.button(Button(activity).apply {
            this.id = id; setText(title); setOnClickListener { if (!disposed) { action(); render() } }
        }).also { content.addView(it) }
        start = button(R.id.diagnostics_start, R.string.diagnostics_start) { if (!exporter.state().busy) logger.start() }
        stop = button(R.id.diagnostics_stop, R.string.diagnostics_stop) { logger.stop() }
        clear = button(R.id.diagnostics_clear, R.string.diagnostics_clear) { if (!exporter.state().busy) logger.clear() }
        export = button(R.id.diagnostics_export, R.string.diagnostics_export) {
            val code = allocateCode()
            val own = if (code != null) exporter.prepare(logger.snapshot()) else null
            if (own != null) {
                request = own
                pendingCode = code
                try {
                    activity.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE); type = "application/zip"
                        putExtra(Intent.EXTRA_TITLE, "samantha-diagnostics.zip")
                    }, requireNotNull(code))
                } catch (_: ActivityNotFoundException) { exporter.cancel(own); request = null; pendingCode = null }
                catch (_: SecurityException) { exporter.cancel(own); request = null; pendingCode = null }
            }
        }
        cancel = button(R.id.diagnostics_cancel, R.string.diagnostics_cancel) { request?.let { exporter.cancel(it) }; pendingCode = null }
        render()
    }
    fun resume() { handler.removeCallbacks(update); handler.post(update) }
    fun pause() { handler.removeCallbacks(update) }
    fun dispose() { disposed = true; pause(); request?.let { exporter.cancel(it) }; request = null; pendingCode = null }
    fun saveState(state: Bundle) { state.putInt(STATE_NEXT, nextFloor()) }
    fun result(requestCode: Int, resultCode: Int, data: Intent?) {
        if (disposed || requestCode != pendingCode) return
        // Consume this Android delivery address before invoking the retained owner.
        pendingCode = null
        val own = request ?: return
        val uri = data?.data
        if (resultCode == Activity.RESULT_OK && uri != null) exporter.begin(own, uri) else { exporter.cancel(own); request = null; pendingCode = null }
        render()
    }
    private fun render() {
        val state = logger.state(); val save = exporter.state()
        status.text = activity.getString(R.string.diagnostics_state, activity.getString(if (state.recording) R.string.diagnostics_recording else R.string.diagnostics_stopped), state.eventCount, state.droppedCount) + "\n" + activity.getString(when (save.status) {
            DiagnosticExportStatus.IDLE -> R.string.diagnostics_export_idle
            DiagnosticExportStatus.PICKING -> R.string.diagnostics_picking
            DiagnosticExportStatus.WRITING -> R.string.diagnostics_writing
            DiagnosticExportStatus.INCOMPLETE -> R.string.diagnostics_incomplete
            DiagnosticExportStatus.SAVED -> R.string.diagnostics_saved
            DiagnosticExportStatus.FAILED -> R.string.diagnostics_failed
            DiagnosticExportStatus.CANCELLED -> R.string.diagnostics_cancelled
        })
        start.isEnabled = !save.busy && !state.recording
        stop.isEnabled = state.recording
        clear.isEnabled = !save.busy
        export.isEnabled = !save.busy && !state.recording && state.eventCount > 0 && nextFloor() <= LAST_CODE
        cancel.isEnabled = save.busy && request != null
    }
    private companion object {
        const val STATE_NEXT = "diagnostics.nextSafRequest"
        const val FIRST_CODE = 12201
        const val LAST_CODE = 65535
        private var next = FIRST_CODE
        @Synchronized fun allocateCode(): Int? = if (next <= LAST_CODE) next++ else null
        @Synchronized fun nextFloor(): Int = next
        @Synchronized fun restoreFloor(value: Int) {
            // Never reuse an issued address. Only the numeric floor survives recreation;
            // the old request/snapshot/URI is deliberately never restored.
            next = maxOf(next, value.coerceIn(FIRST_CODE, LAST_CODE + 1))
        }
    }
}
