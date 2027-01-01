package com.samantha.assistant

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

internal class DeviceDiagnosticsControls(private val activity: Activity, content: LinearLayout) {
    private val app = activity.application as SamanthaApplication
    private val logger get() = app.deviceDiagnostics
    private val exporter get() = app.deviceDiagnosticExporter
    private var request: DeviceDiagnosticExportRequest? = null
    private val handler = Handler(Looper.getMainLooper())
    private val status = UiStyle.text(TextView(activity).apply { id = R.id.diagnostics_status })
    private val start: Button
    private val stop: Button
    private val clear: Button
    private val export: Button
    private val cancel: Button
    private val update = object : Runnable { override fun run() { render(); handler.postDelayed(this, 250) } }
    init {
        content.addView(UiStyle.heading(TextView(activity).apply { setText(R.string.diagnostics_title) }))
        content.addView(UiStyle.text(TextView(activity).apply { setText(R.string.diagnostics_privacy) }))
        content.addView(status)
        fun button(id: Int, title: Int, action: () -> Unit): Button = UiStyle.button(Button(activity).apply {
            this.id = id; setText(title); setOnClickListener { action(); render() }
        }).also { content.addView(it) }
        start = button(R.id.diagnostics_start, R.string.diagnostics_start) { if (!exporter.state().busy) logger.start() }
        stop = button(R.id.diagnostics_stop, R.string.diagnostics_stop) { logger.stop() }
        clear = button(R.id.diagnostics_clear, R.string.diagnostics_clear) { if (!exporter.state().busy) logger.clear() }
        export = button(R.id.diagnostics_export, R.string.diagnostics_export) {
            val own = exporter.prepare(logger.snapshot())
            if (own != null) {
                request = own
                try {
                    activity.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE); type = "application/zip"
                        putExtra(Intent.EXTRA_TITLE, "samantha-diagnostics.zip")
                    }, REQUEST)
                } catch (_: ActivityNotFoundException) { exporter.cancel(own); request = null }
                catch (_: SecurityException) { exporter.cancel(own); request = null }
            }
        }
        cancel = button(R.id.diagnostics_cancel, R.string.diagnostics_cancel) { request?.let { exporter.cancel(it) } }
        render()
    }
    fun resume() { handler.removeCallbacks(update); handler.post(update) }
    fun pause() { handler.removeCallbacks(update) }
    fun dispose() { pause(); request?.let { exporter.cancel(it) }; request = null }
    fun result(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQUEST) return
        val own = request ?: return
        val uri = data?.data
        if (resultCode == Activity.RESULT_OK && uri != null) exporter.begin(own, uri) else { exporter.cancel(own); request = null }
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
        export.isEnabled = !save.busy && !state.recording && state.eventCount > 0
        cancel.isEnabled = save.busy && request != null
    }
    private companion object { const val REQUEST = 12201 }
}
