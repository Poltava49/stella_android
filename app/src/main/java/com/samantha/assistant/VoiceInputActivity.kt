package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import com.samantha.core.CommandParser
import com.samantha.core.CommandIntent
import com.samantha.core.DictationError
import com.samantha.core.DictationPhase
import com.samantha.core.DictationProposal
import com.samantha.core.DictationSession
import com.samantha.core.StopCause

class VoiceInputActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var active = false
    @Volatile private var session: DictationSession? = null
    private lateinit var memoryActions: VoiceMemoryActions
    private var available = emptyList<AudioDeviceInfo>()
    private lateinit var devices: Spinner
    private lateinit var status: TextView
    private lateinit var transcript: TextView
    private lateinit var intentLabel: TextView
    private lateinit var start: Button
    private lateinit var finish: Button
    private lateinit var cancel: Button
    // Instance dependency permits deterministic denial tests without killing the instrumentation UID.
    @Volatile internal var permissionReader: (String) -> Int = { checkSelfPermission(it) }
    @Volatile internal var speechFactory: () -> SpeechDriver = { AndroidSpeechDriver(applicationContext, AudioRuntime.handler) }
    @Volatile internal var speechHeadsetReader: () -> Int? = {
        available.getOrNull(devices.selectedItemPosition)?.id
    }
    private val permissions = arrayOf(Manifest.permission.RECORD_AUDIO,
        Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
    private val update = object : Runnable {
        override fun run() {
            if (!active) return
            if (!unlocked() || !hasPermissions()) cancelAndClear()
            val current = session
            current?.tick()
            val phase = current?.snapshot?.phase
            if (phase == DictationPhase.FAILED) {
                DictationCoordinator.discard(current)
                AudioDiagnosticService.cancelDictation(current.token)
            }
            if (phase == DictationPhase.CANCELLED || phase == DictationPhase.FAILED) {
                transcript.text = ""
                intentLabel.text = ""
                memoryActions.clear()
            }
            start.isEnabled = hasPermissions() && unlocked() && available.isNotEmpty() &&
                !AudioDiagnosticService.snapshot.running && !DictationCoordinator.isBusy() &&
                !VoiceMemoryActions.isWorkerBusy() && !AudioRuntime.isBusy()
            devices.isEnabled = !DictationCoordinator.isBusy() && !AudioRuntime.isBusy()
            finish.isEnabled = phase == DictationPhase.CAPTURING
            cancel.isEnabled = current != null
            status.setText(when {
                AudioRuntime.ownership.snapshot.quarantined -> R.string.speech_cleanup_error
                !unlocked() -> R.string.voice_locked
                !hasPermissions() -> R.string.permissions_required
                current == null && (DictationCoordinator.isBusy() || AudioRuntime.isBusy()) -> R.string.voice_busy
                current == null && available.isEmpty() -> R.string.voice_no_headset
                current == null -> R.string.voice_ready
                phase == DictationPhase.CONNECTING -> R.string.voice_connecting
                phase == DictationPhase.CAPTURING -> R.string.voice_speak
                phase == DictationPhase.WAITING_FOR_RELEASE -> R.string.voice_releasing
                phase == DictationPhase.DECODING -> R.string.voice_decoding
                phase == DictationPhase.COMPLETED -> if (current.snapshot.stopCause == StopCause.LIMIT)
                    R.string.voice_review_limit else R.string.voice_review
                phase == DictationPhase.CANCELLED -> R.string.voice_cancelled
                else -> voiceError(current.snapshot.error)
            })
            memoryActions.refreshSpeechControls()
            handler.postDelayed(this, 100)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (20 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
        }
        UiStyle.card(layout)
        layout.addView(UiStyle.heading(TextView(this).apply { setText(R.string.voice_title) }))
        layout.addView(UiStyle.text(TextView(this).apply { setText(R.string.voice_intro) }))
        status = UiStyle.text(TextView(this).apply { id = R.id.voice_status; isSaveEnabled = false }, 14f, Palette.MUTED)
        layout.addView(status)
        devices = Spinner(this).apply {
            id = R.id.voice_devices
            minimumHeight = UiStyle.dp(context, 48)
            minimumWidth = UiStyle.dp(context, 48)
            contentDescription = getString(R.string.interface_headset_selector)
        }
        layout.addView(devices)
        layout.addView(Button(this).apply {
            id = R.id.voice_refresh_button
            setText(R.string.refresh_devices)
            isAllCaps = false
            setOnClickListener { if (hasPermissions()) refreshDevices() else requestPermissions(permissions, 2) }
            UiStyle.button(this)
        })
        start = Button(this).apply {
            id = R.id.voice_start_button
            setText(R.string.voice_start)
            isAllCaps = false
            setOnClickListener { begin() }
            UiStyle.button(this, primary = true)
        }
        finish = Button(this).apply {
            id = R.id.voice_finish_button
            setText(R.string.voice_finish)
            isAllCaps = false
            setOnClickListener { session?.let { AudioDiagnosticService.finishDictation(it.token) } }
            UiStyle.button(this)
        }
        cancel = Button(this).apply {
            id = R.id.voice_cancel_button
            setText(R.string.memory_cancel)
            isAllCaps = false
            setOnClickListener { cancelAndClear() }
            UiStyle.button(this)
        }
        layout.addView(start)
        layout.addView(finish)
        layout.addView(cancel)
        transcript = UiStyle.text(TextView(this).apply { id = R.id.voice_transcript; isSaveEnabled = false }, 18f)
        intentLabel = UiStyle.text(TextView(this).apply { id = R.id.voice_intent; isSaveEnabled = false })
        layout.addView(transcript)
        layout.addView(intentLabel)
        memoryActions = VoiceMemoryActions(this, layout, ::authorized,
            { speechHeadsetReader() }, { speechFactory() })
        UiStyle.install(this, layout)
    }

    private fun begin() {
        if (!active || !hasPermissions() || !unlocked() || AudioDiagnosticService.snapshot.running ||
            VoiceMemoryActions.isWorkerBusy() || AudioRuntime.isBusy()) return
        val selected = available.getOrNull(devices.selectedItemPosition) ?: return
        cancelAndClear()
        val next = DictationCoordinator.reserve { owner, proposal -> showProposal(owner, proposal) } ?: return
        bindSession(next)
        try {
            startForegroundService(Intent(this, AudioDiagnosticService::class.java)
                .putExtra(AudioDiagnosticService.DEVICE_ID, selected.id)
                .putExtra(AudioDiagnosticService.DICTATION_TOKEN, next.token))
        } catch (_: IllegalStateException) {
            next.fail(next.token, DictationError.CAPTURE_ERROR)
            DictationCoordinator.discard(next)
        } catch (_: SecurityException) {
            next.fail(next.token, DictationError.CAPTURE_ERROR)
            DictationCoordinator.discard(next)
        }
    }

    /** The same binding is used by capture and by instrumentation of completed core sessions. */
    internal fun bindSession(owner: DictationSession) {
        cancelAndClear()
        session = owner
    }

    private fun authorized(owner: DictationSession): Boolean = active && session === owner &&
        owner.canPresent(owner.token) && unlocked() && hasPermissions()

    internal fun showProposal(owner: DictationSession, proposal: DictationProposal) {
        if (!authorized(owner)) {
            if (session === owner) cancelAndClear()
            return
        }
        if (memoryActions.hasPresented(owner)) return
        val parsed = CommandParser.parse(proposal.text)
        if (parsed == CommandIntent.Stop) {
            cancelAndClear()
            return
        }
        transcript.text = proposal.text
        intentLabel.setText(when (parsed) {
            is CommandIntent.SaveNote -> R.string.voice_intent_note
            is CommandIntent.SearchMemory -> R.string.voice_intent_memory
            is CommandIntent.SearchWeb -> R.string.voice_intent_web
            CommandIntent.Stop -> R.string.voice_intent_stop
            CommandIntent.Unknown -> R.string.voice_intent_unknown
            is CommandIntent.Invalid -> R.string.voice_intent_invalid
        })
        memoryActions.present(owner, proposal.text)
    }

    private fun cancelAndClear() {
        session?.let { DictationCoordinator.cancel(it) }
        session = null
        memoryActions.clear()
        transcript.text = ""
        intentLabel.text = ""
    }

    private fun hasPermissions() = permissions.all { permissionReader(it) == PackageManager.PERMISSION_GRANTED }
    private fun unlocked() = !getSystemService(KeyguardManager::class.java).isDeviceLocked

    private fun refreshDevices() {
        available = if (hasPermissions()) getSystemService(AudioManager::class.java)
            .availableCommunicationDevices.filter(::isHeadset) else emptyList()
        devices.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            available.map { getString(R.string.device_label, it.productName, it.id) })
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshDevices()
    }

    override fun onStart() {
        super.onStart()
        active = true
        refreshDevices()
        handler.post(update)
    }

    override fun onStop() {
        active = false
        handler.removeCallbacks(update)
        cancelAndClear()
        super.onStop()
    }

    private fun voiceError(error: DictationError?): Int = when (error) {
        DictationError.ROUTE_TIMEOUT, DictationError.ROUTE_LOST -> R.string.voice_route_error
        DictationError.EMPTY_AUDIO, DictationError.NO_SPEECH -> R.string.voice_no_speech
        DictationError.DECODE_TIMEOUT -> R.string.voice_timeout
        DictationError.BUSY -> R.string.voice_busy
        DictationError.TRANSCRIPT_LIMIT -> R.string.voice_transcript_limit
        else -> R.string.voice_error
    }
}
