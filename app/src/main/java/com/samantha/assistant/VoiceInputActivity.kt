package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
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
import com.samantha.core.WakeInvocationPolicy

class VoiceInputActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val webBack = OnBackInvokedCallback { onBackPressed() }
    @Volatile private var active = false
    @Volatile private var session: DictationSession? = null
    private var memoryActions: VoiceMemoryActions? = null
    private var questionActions: VoiceQuestionActions? = null
    private var questionMode = false
    private var resumed = false
    private var webPresented = false
    private var actionsGeneration = Any()
    private lateinit var heading: TextView
    private lateinit var introduction: TextView
    private lateinit var routeMemory: Button
    private lateinit var routeQuestion: Button
    private lateinit var routeStatus: TextView
    private lateinit var serviceMemoryLayout: LinearLayout
    private lateinit var actionsContainer: LinearLayout
    private val traceContext = VoiceAdmissionTrace.capture()
    private val traceHost: Int? = traceContext?.let { System.identityHashCode(this) }
    private var available = emptyList<VoiceDeviceFact>()
    internal var deviceCatalogFactory: (VoiceInputActivity) -> VoiceDeviceCatalog = {
        AndroidVoiceDeviceCatalog(it, handler)
    }
    private val deviceCatalog by lazy { deviceCatalogFactory(this) }
    private lateinit var devices: Spinner
    private lateinit var status: TextView
    private lateinit var transcript: TextView
    private lateinit var intentLabel: TextView
    private lateinit var start: Button
    private lateinit var finish: Button
    private lateinit var cancel: Button
    // Instance dependency permits deterministic denial tests without killing the instrumentation UID.
    @Volatile internal var permissionReader: (String) -> Int = { checkSelfPermission(it) }
    internal var searchCoordinatorFactory: () -> WebSearchCoordinator = { WebSearchCoordinator.get(applicationContext) }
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
                !VoiceMemoryActions.isWorkerBusy() && !AudioRuntime.isBusy() && !InferenceRuntime.isBusy() && searchSettled()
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
            renderRouteAvailability()
            handler.postDelayed(this, 100)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        questionMode = intent.getBooleanExtra(EXTRA_LOCAL_QUESTION, false)
        // This host can enter either private route without recreation.
        super.onCreate(null)
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, webBack)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isSaveEnabled = false
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            val padding = (20 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
        }
        UiStyle.card(layout)
        heading = UiStyle.heading(TextView(this).apply { isSaveEnabled = false })
        introduction = UiStyle.text(TextView(this).apply { isSaveEnabled = false })
        layout.addView(heading)
        layout.addView(introduction)
        routeMemory = routeButton(R.id.voice_route_memory, false)
        routeQuestion = routeButton(R.id.voice_route_question, true)
        layout.addView(routeMemory)
        layout.addView(routeQuestion)
        routeStatus = UiStyle.text(TextView(this).apply {
            id = R.id.voice_route_status
            isSaveEnabled = false
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
        }, 14f, Palette.MUTED)
        layout.addView(routeStatus)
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
            setText(R.string.voice_route_stop)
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
        actionsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isSaveEnabled = false
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        layout.addView(actionsContainer)
        installSelectedActions()
        serviceMemoryLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; isSaveEnabled = false }
        layout.addView(serviceMemoryLayout)
        UiStyle.install(this, layout)
    }

    private fun routeButton(viewId: Int, question: Boolean) = UiStyle.button(Button(this).apply {
        id = viewId
        isSaveEnabled = false
        minimumHeight = UiStyle.dp(context, 48)
        minimumWidth = UiStyle.dp(context, 48)
        setOnClickListener { selectRoute(question) }
    })

    private fun searchSettled(): Boolean = try {
        val view = searchCoordinatorFactory().state()
        !view.busy && view.state !== com.samantha.core.WebSearchController.State.RestartRequired
    } catch (_: SourceAuthorityException) { false }

    private fun canSelectRoute(): Boolean = active && unlocked() && searchSettled() &&
        !FullSpeechConfirmation.blocksUserActions(this) &&
        !DictationCoordinator.isBusy() && !AudioDiagnosticService.snapshot.running &&
        !VoiceMemoryActions.isWorkerBusy() && !AudioRuntime.isBusy() && !InferenceRuntime.isBusy() &&
        !AudioRuntime.ownership.snapshot.quarantined && !InferenceRuntime.isQuarantined()

    private fun selectRoute(question: Boolean) {
        // A held View can invoke this handler even when its enabled state is stale.
        if (question == questionMode || !canSelectRoute()) return
        cancelAndClear(VoiceAdmissionReason.USER_CANCEL)
        memoryActions?.onPause()
        questionActions?.onPause()
        questionActions?.stop()
        questionActions = null
        memoryActions = null
        actionsContainer.removeAllViews()
        questionMode = question
        installSelectedActions()
        if (active) questionActions?.start()
        if (resumed) { questionActions?.onResume(); memoryActions?.onResume() }
        questionActions?.onFocusChanged(hasWindowFocus())
        memoryActions?.onFocusChanged(hasWindowFocus())
    }

    private fun installSelectedActions() {
        val generation = Any()
        actionsGeneration = generation
        heading.setText(if (questionMode) R.string.voice_question_title else R.string.voice_title)
        introduction.setText(if (questionMode) R.string.voice_question_intro else R.string.voice_intro)
        transcript.visibility = if (questionMode) android.view.View.GONE else android.view.View.VISIBLE
        intentLabel.visibility = transcript.visibility
        if (questionMode) {
            questionActions = VoiceQuestionActions(this, actionsContainer,
                { owner -> actionsGeneration === generation && authorized(owner) }) { reason ->
                // Detached action Views must not cancel a later route's session.
                if (actionsGeneration === generation) cancelAndClear(reason)
            }
        } else {
            memoryActions = VoiceMemoryActions(this, actionsContainer,
                { owner -> actionsGeneration === generation && authorized(owner) },
                { speechHeadsetReader() }, { speechFactory() },
                { owner -> actionsGeneration === generation && session === owner && owner.canPresent(owner.token) },
                { actionsGeneration === generation && active && resumed && hasWindowFocus() && unlocked() && hasPermissions() }, searchCoordinatorFactory())
        }
        renderRouteAvailability()
    }

    private fun renderRouteAvailability() {
        val selectable = canSelectRoute()
        fun render(button: Button, question: Boolean, label: Int) {
            val selected = question == questionMode
            button.isSelected = selected
            button.isEnabled = selected || selectable
            val text = if (selected) getString(R.string.voice_route_selected, getString(label)) else getString(label)
            if (button.text.toString() != text) button.text = text
        }
        render(routeMemory, false, R.string.voice_route_memory_label)
        render(routeQuestion, true, R.string.voice_route_question_label)
        val reason = when {
            !active -> R.string.voice_route_inactive
            !unlocked() -> R.string.voice_locked
            InferenceRuntime.isQuarantined() -> R.string.inference_cleanup_error
            AudioRuntime.ownership.snapshot.quarantined -> R.string.speech_cleanup_error
            FullSpeechConfirmation.blocksUserActions(this) -> R.string.voice_route_confirmation
            !selectable -> R.string.voice_route_busy
            else -> R.string.voice_route_ready
        }
        val description = getString(R.string.voice_route_description,
            getString(if (questionMode) R.string.voice_route_question_label else R.string.voice_route_memory_label),
            getString(reason))
        if (routeStatus.text.toString() != description) routeStatus.text = description
    }

    private fun begin() = beginCapture { available.getOrNull(devices.selectedItemPosition)?.id }

    internal fun beginFromWake(invocation: WakeInvocationPolicy.Invocation) {
        (application as SamanthaApplication).wakeCoordinator.invocationBridge.authorizeBegin(invocation, this) { selection ->
            beginCapture { selection.output.id }
        }
    }

    private fun beginCapture(selectedOutputId: () -> Int?) {
        memoryActions?.clearSearch()
        if (!searchSettled()) return
        if (!active || !hasPermissions() || !unlocked() || AudioDiagnosticService.snapshot.running ||
            VoiceMemoryActions.isWorkerBusy() || AudioRuntime.isBusy() || InferenceRuntime.isBusy()) return
        val outputId = selectedOutputId() ?: return
        cancelAndClear(VoiceAdmissionReason.BEGIN_CAPTURE)
        val next = DictationCoordinator.reserve(observation = traceContext, traceHost = traceHost) { owner, proposal -> showProposal(owner, proposal) } ?: return
        bindSession(next)
        try {
            startForegroundService(Intent(this, AudioDiagnosticService::class.java)
                .putExtra(AudioDiagnosticService.DEVICE_ID, outputId)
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
        // New web presentation additionally requires actual foreground authority.
        if (parsed is CommandIntent.SearchWeb && (!resumed || !hasWindowFocus())) return
        webPresented = parsed is CommandIntent.SearchWeb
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
        // Web-derived authority closes synchronously before cancellation can queue owner cleanup.
        memoryActions?.clear()
        session?.let { DictationCoordinator.cancel(it, traceReason = reason) }
        session = null
        if (wasCurrent) {
            VoiceAdmissionTrace.mark(traceContext, VoiceAdmissionEvent.UI_CLEAR, VoiceAdmissionOrigin.ACTIVITY,
                stage = VoiceAdmissionStage.EXIT, reason = reason, host = traceHost,
                current = true, permissions = permissions, unlocked = unlocked)
        }
        questionActions?.clear(reason)
        transcript.text = ""
        intentLabel.text = ""
        webPresented = false
    }

    private fun hasPermissions() = permissions.all { permissionReader(it) == PackageManager.PERMISSION_GRANTED }
    private fun unlocked() = !getSystemService(KeyguardManager::class.java).isDeviceLocked

    private fun refreshDevices() {
        available = if (hasPermissions()) deviceCatalog.snapshot().filter { it.type in setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET,
        ) } else emptyList()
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

    private fun acknowledgeWakeTarget() {
        val lookup = intent.getLongExtra("com.samantha.assistant.wake.LOOKUP_ID", -1)
        if (lookup > 0 && resumed && hasWindowFocus()) {
            (application as SamanthaApplication).wakeCoordinator.invocationBridge.targetResumed(lookup, this)
        }
    }

    private fun retireWakeTarget() {
        if (intent.getLongExtra("com.samantha.assistant.wake.LOOKUP_ID", -1) > 0) {
            (application as SamanthaApplication).wakeCoordinator.invocationBridge.targetLost(this)
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        (application as SamanthaApplication).attachServiceMemoryUi(this, serviceMemoryLayout)
        questionActions?.onResume()
        memoryActions?.onResume()
        acknowledgeWakeTarget()
    }
    override fun onPause() {
        (application as SamanthaApplication).detachServiceMemoryUi(this)
        retireWakeTarget()
        resumed = false
        if (webPresented) { transcript.text = ""; intentLabel.text = ""; webPresented = false }
        memoryActions?.onPause(); questionActions?.onPause(); super.onPause()
    }
    override fun onStop() {
        active = false
        handler.removeCallbacks(update)
        cancelAndClear(VoiceAdmissionReason.ACTIVITY_STOP)
        questionActions?.stop()
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) acknowledgeWakeTarget() else retireWakeTarget()
        (application as SamanthaApplication).serviceMemoryFocus(this, hasFocus)
        questionActions?.onFocusChanged(hasFocus)
        memoryActions?.onFocusChanged(hasFocus)
        if (!hasFocus && webPresented) { transcript.text = ""; intentLabel.text = ""; webPresented = false }
        if (!hasFocus && !unlocked() && ::transcript.isInitialized) cancelAndClear(VoiceAdmissionReason.LOCKED_FOCUS)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (FullSpeechConfirmation.blocksUserActions(this)) return
        if ((application as SamanthaApplication).serviceMemoryBack(this)) return
        if (memoryActions?.searchBack() == true) return
        super.onBackPressed()
    }

    override fun onDestroy() {
        onBackInvokedDispatcher.unregisterOnBackInvokedCallback(webBack)
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        // Neither route nor private review/answer/consent survives recreation.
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
