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
    private var memoryActions: VoiceMemoryActions? = null
    private var questionActions: VoiceQuestionActions? = null
    private var questionMode = false
    private val traceContext = VoiceAdmissionTrace.capture()
    private val traceHost: Int? = traceContext?.let { System.identityHashCode(this) }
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
            val accessUnlocked = unlocked()
            val accessPermissions = if (accessUnlocked) hasPermissions() else null
            if (!accessUnlocked || accessPermissions == false) {
                cancelAndClear(VoiceAdmissionReason.AUTHORIZATION, accessPermissions, accessUnlocked)
            }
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
                memoryActions?.clear()
                questionActions?.clear()
            }
            start.isEnabled = hasPermissions() && unlocked() && available.isNotEmpty() &&
                !AudioDiagnosticService.snapshot.running && !DictationCoordinator.isBusy() &&
                !VoiceMemoryActions.isWorkerBusy() && !AudioRuntime.isBusy() && !InferenceRuntime.isBusy()
            devices.isEnabled = !DictationCoordinator.isBusy() && !AudioRuntime.isBusy()
            finish.isEnabled = phase == DictationPhase.CAPTURING
            cancel.isEnabled = current != null
            status.setText(when {
                InferenceRuntime.isQuarantined() -> R.string.inference_cleanup_error
                AudioRuntime.ownership.snapshot.quarantined -> R.string.speech_cleanup_error
                !unlocked() -> R.string.voice_locked
                !hasPermissions() -> R.string.permissions_required
                current == null && (DictationCoordinator.isBusy() || AudioRuntime.isBusy() || InferenceRuntime.isBusy()) -> R.string.voice_busy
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
            memoryActions?.refreshSpeechControls()
            questionActions?.refresh()
            handler.postDelayed(this, 100)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        questionMode = intent.getBooleanExtra(EXTRA_LOCAL_QUESTION, false)
        super.onCreate(if (questionMode) null else savedInstanceState)
        if (questionMode || applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (questionMode) {
                isSaveEnabled = false
                importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            }
            val padding = (20 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
        }
        UiStyle.card(layout)
        layout.addView(UiStyle.heading(TextView(this).apply { setText(if (questionMode) R.string.voice_question_title else R.string.voice_title) }))
        layout.addView(UiStyle.text(TextView(this).apply { setText(if (questionMode) R.string.voice_question_intro else R.string.voice_intro) }))
        status = UiStyle.text(TextView(this).apply { id = R.id.voice_status; isSaveEnabled = false }, 14f, Palette.MUTED)
        layout.addView(status)
        devices = object : Spinner(this) {
            override fun performClick(): Boolean =
                if (FullSpeechConfirmation.blocksUserActions(this@VoiceInputActivity)) false else super.performClick()
        }.apply {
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
            setOnClickListener { if (FullSpeechConfirmation.blocksUserActions(this@VoiceInputActivity)) return@setOnClickListener
                if (hasPermissions()) refreshDevices() else requestPermissions(permissions, 2) }
            UiStyle.button(this)
        })
        start = Button(this).apply {
            id = R.id.voice_start_button
            setText(R.string.voice_start)
            isAllCaps = false
            setOnClickListener { if (!FullSpeechConfirmation.blocksUserActions(this@VoiceInputActivity)) begin() }
            UiStyle.button(this, primary = true)
        }
        finish = Button(this).apply {
            id = R.id.voice_finish_button
            setText(R.string.voice_finish)
            isAllCaps = false
            setOnClickListener { if (!FullSpeechConfirmation.blocksUserActions(this@VoiceInputActivity)) session?.let { AudioDiagnosticService.finishDictation(it.token) } }
            UiStyle.button(this)
        }
        cancel = Button(this).apply {
            id = R.id.voice_cancel_button
            setText(R.string.memory_cancel)
            isAllCaps = false
            setOnClickListener { if (!FullSpeechConfirmation.blocksUserActions(this@VoiceInputActivity)) cancelAndClear(VoiceAdmissionReason.USER_CANCEL) }
            UiStyle.button(this)
        }
        layout.addView(start)
        layout.addView(finish)
        layout.addView(cancel)
        transcript = UiStyle.text(TextView(this).apply { id = R.id.voice_transcript; isSaveEnabled = false }, 18f)
        intentLabel = UiStyle.text(TextView(this).apply { id = R.id.voice_intent; isSaveEnabled = false })
        layout.addView(transcript)
        layout.addView(intentLabel)
        if (questionMode) {
            transcript.visibility = android.view.View.GONE
            intentLabel.visibility = android.view.View.GONE
            questionActions = VoiceQuestionActions(this, layout, ::authorized) { reason -> cancelAndClear(reason) }
        } else {
            memoryActions = VoiceMemoryActions(this, layout, ::authorized,
                { speechHeadsetReader() }, { speechFactory() })
        }
        UiStyle.install(this, layout)
    }

    private fun begin() {
        if (!active || !hasPermissions() || !unlocked() || AudioDiagnosticService.snapshot.running ||
            VoiceMemoryActions.isWorkerBusy() || AudioRuntime.isBusy() || InferenceRuntime.isBusy()) return
        val selected = available.getOrNull(devices.selectedItemPosition) ?: return
        cancelAndClear(VoiceAdmissionReason.BEGIN_CAPTURE)
        val next = DictationCoordinator.reserve(observation = traceContext, traceHost = traceHost) { owner, proposal -> showProposal(owner, proposal) } ?: return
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
        cancelAndClear(VoiceAdmissionReason.BIND_SESSION)
        session = owner
    }

    private fun authorized(owner: DictationSession): Boolean = active && session === owner &&
        owner.canPresent(owner.token) && unlocked() && hasPermissions()

    internal fun showProposal(owner: DictationSession, proposal: DictationProposal) {
        if (!authorized(owner)) {
            if (session === owner) cancelAndClear(VoiceAdmissionReason.AUTHORIZATION)
            return
        }
        if (memoryActions?.hasPresented(owner) == true || questionActions?.hasPresented(owner) == true) return
        val parsed = CommandParser.parse(proposal.text)
        if (parsed == CommandIntent.Stop) {
            cancelAndClear(VoiceAdmissionReason.STOP_COMMAND)
            return
        }
        if (questionMode) {
            questionActions?.present(owner, proposal.text)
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
        memoryActions?.present(owner, proposal.text)
    }

    private fun cancelAndClear(reason: VoiceAdmissionReason = VoiceAdmissionReason.EXTERNAL_CANCEL,
        permissions: Boolean? = null, unlocked: Boolean? = null) {
        val wasCurrent = session != null
        session?.let { DictationCoordinator.cancel(it, traceReason = reason) }
        session = null
        if (wasCurrent) {
            VoiceAdmissionTrace.mark(traceContext, VoiceAdmissionEvent.UI_CLEAR, VoiceAdmissionOrigin.ACTIVITY,
                stage = VoiceAdmissionStage.EXIT, reason = reason, host = traceHost,
                current = true, permissions = permissions, unlocked = unlocked)
        }
        memoryActions?.clear()
        questionActions?.clear(reason)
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
        questionActions?.start()
        refreshDevices()
        handler.post(update)
    }

    override fun onResume() { super.onResume(); questionActions?.onResume() }
    override fun onPause() { questionActions?.onPause(); super.onPause() }
    override fun onStop() {
        active = false
        handler.removeCallbacks(update)
        cancelAndClear(VoiceAdmissionReason.ACTIVITY_STOP)
        questionActions?.stop()
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        questionActions?.onFocusChanged(hasFocus)
        if (questionMode && !hasFocus && !unlocked() && ::transcript.isInitialized) cancelAndClear(VoiceAdmissionReason.LOCKED_FOCUS)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (!questionMode) super.onSaveInstanceState(outState)
    }

    override fun onTrimMemory(level: Int) {
        MemoryResourceProbe.activityTrim(level)
        VoiceAdmissionTrace.mark(traceContext, VoiceAdmissionEvent.CALLBACK, VoiceAdmissionOrigin.ACTIVITY,
            stage = VoiceAdmissionStage.ENTER, reason = VoiceAdmissionReason.ACTIVITY_TRIM, host = traceHost, trim = level)
        super.onTrimMemory(level)
        if (questionMode && level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) cancelAndClear(VoiceAdmissionReason.ACTIVITY_TRIM)
    }

    override fun onLowMemory() {
        VoiceAdmissionTrace.mark(traceContext, VoiceAdmissionEvent.CALLBACK, VoiceAdmissionOrigin.ACTIVITY,
            stage = VoiceAdmissionStage.ENTER, reason = VoiceAdmissionReason.ACTIVITY_LOW_MEMORY, host = traceHost)
        super.onLowMemory()
        if (questionMode) cancelAndClear(VoiceAdmissionReason.ACTIVITY_LOW_MEMORY)
    }

    companion object {
        const val EXTRA_LOCAL_QUESTION = "com.samantha.assistant.LOCAL_QUESTION"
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
