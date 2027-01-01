package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.view.View
import android.widget.AdapterView
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import com.samantha.core.RouteFamily
import com.samantha.core.RoutePort
import com.samantha.core.RouteRole
import com.samantha.core.RouteEnumeration
import com.samantha.core.RouteSelection
import com.samantha.core.RouteSelectionResult
import com.samantha.core.WakeServiceSessionPolicy

/** Session consent is transient. Only the process coordinator issues route selections. */
class WakeListeningActivity : Activity() {
    private val coordinator get() = (application as SamanthaApplication).wakeCoordinator
    private val cycle get() = (application as SamanthaApplication).serviceVoiceCycleCoordinator
    private lateinit var memoryLayout: LinearLayout
    private lateinit var serviceMode: CheckBox
    private var serviceSession: ServiceVoiceSession? = null
    private var confirmedServiceMode = false
    private val main = Handler(Looper.getMainLooper())
    private lateinit var input: Spinner
    private lateinit var output: Spinner
    private lateinit var status: TextView
    private lateinit var start: Button
    private lateinit var stop: Button
    private lateinit var refresh: Button
    private var inputs: List<RoutePort> = emptyList()
    private var outputs: List<RoutePort> = emptyList()
    private var inputChoice: RoutePort? = null
    private var outputChoice: RoutePort? = null
    private var inputAdapter: ArrayAdapter<String>? = null
    private var outputAdapter: ArrayAdapter<String>? = null
    private var routesDirty = true
    private var catalogValid = false
    private var routeRevision = Any()
    private var deviceCallback: AudioDeviceCallback? = null
    private var callbackAudioManager: AudioManager? = null
    private var callbackActive = false
    private var consent: AlertDialog? = null
    private var confirmedSelection: RouteSelection? = null
    private var resumed = false
    private var admissionMessage: Int? = null
    private val update = object : Runnable {
        override fun run() {
            if (!resumed) return
            render()
            main.postDelayed(this, 250)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(null) // Display choices and modal consent are transient across recreation.
        val content = layoutInflater.inflate(R.layout.wake_listening,
            findViewById<android.view.ViewGroup>(android.R.id.content), false)
        input = content.findViewById(R.id.wake_input)
        output = content.findViewById(R.id.wake_output)
        input.isSaveEnabled = false
        output.isSaveEnabled = false
        status = content.findViewById(R.id.wake_status)
        start = content.findViewById(R.id.wake_start)
        stop = content.findViewById(R.id.wake_stop)
        refresh = content.findViewById(R.id.wake_refresh)
        serviceMode = CheckBox(this).apply {
            setText(R.string.service_voice_mode)
            isChecked = intent?.getBooleanExtra(WakeListeningService.MODE_SERVICE, false) == true
        }
        content.findViewById<LinearLayout>(R.id.wake_card).addView(serviceMode, 1)
        val providerNotice = if (WebSearchCoordinator.get(applicationContext).provider == WebSearchProvider.MWMBL) {
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                isSaveEnabled = false
                visibility = if (serviceMode.isChecked) android.view.View.VISIBLE else android.view.View.GONE
                MwmblSearchUi.add(this@WakeListeningActivity, this, changed = true,
                    canOpen = { resumed && hasWindowFocus() && !cycle.snapshot().busy })
                content.findViewById<LinearLayout>(R.id.wake_card).addView(this)
            }
        } else null
        serviceMode.setOnCheckedChangeListener { _, _ ->
            providerNotice?.visibility = if (serviceMode.isChecked) android.view.View.VISIBLE else android.view.View.GONE
            refreshRoutes()
        }
        UiStyle.heading(content.findViewById(R.id.wake_title), onCoral = true)
        UiStyle.card(content.findViewById(R.id.wake_card))
        listOf(R.id.wake_explanation, R.id.wake_input_label, R.id.wake_output_label,
            R.id.wake_status).forEach { UiStyle.text(content.findViewById(it)) }
        UiStyle.button(start, primary = true)
        UiStyle.button(stop)
        UiStyle.button(refresh)
        val permissions = content.findViewById<Button>(R.id.wake_permissions)
        UiStyle.button(permissions)
        permissions.setOnClickListener {
            if (if (serviceMode.isChecked) !cycle.snapshot().busy else
                coordinator.snapshot().phase == WakeServiceSessionPolicy.Phase.OFF) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS), 104)
            }
        }
        refresh.setOnClickListener { refreshRoutes() }
        start.setOnClickListener { askConsent() }
        stop.setOnClickListener { stopCurrent() }
        memoryLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; isSaveEnabled = false }
        content.findViewById<LinearLayout>(R.id.wake_card).addView(memoryLayout)
        UiStyle.install(this, content)
        refreshRoutes()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        registerRouteCallback()
        refreshRoutes()
        cycle.attachMemoryUi(this, memoryLayout)
        main.post(update)
    }

    override fun onPause() {
        resumed = false
        unregisterRouteCallback()
        invalidateConsent()
        cycle.detachMemoryUi(this)
        main.removeCallbacks(update)
        super.onPause()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (consent?.isShowing == true) {
            invalidateConsent()
            return
        }
        if (cycle.memoryBack(this)) return
        stopCurrent()
        super.onBackPressed()
    }

    override fun onDestroy() {
        resumed = false
        unregisterRouteCallback()
        invalidateConsent()
        main.removeCallbacks(update)
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 104) refreshRoutes()
    }

    private fun registerRouteCallback() {
        unregisterRouteCallback()
        if (deviceCallback != null) return // Preserve an unconfirmed cleanup pair; UI admission is unchanged.
        val audio = getSystemService(AudioManager::class.java) ?: return
        val callback = object : AudioDeviceCallback() {
            private fun changed() {
                if (resumed && callbackActive && deviceCallback === this) refreshRoutes()
            }
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = changed()
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = changed()
        }
        deviceCallback = callback
        callbackAudioManager = audio
        try {
            audio.registerAudioDeviceCallback(callback, main)
            callbackActive = true
        } catch (_: RuntimeException) {
            // Registration may have taken effect before throwing. Retain the exact pair for cleanup.
            unregisterRouteCallback()
        }
    }

    private fun unregisterRouteCallback() {
        val callback = deviceCallback
        val audio = callbackAudioManager
        // Deactivate queued delivery before external cleanup; retain identity until it returns.
        callbackActive = false
        if (callback != null && audio != null) try {
            audio.unregisterAudioDeviceCallback(callback)
            if (deviceCallback === callback && callbackAudioManager === audio) {
                deviceCallback = null
                callbackAudioManager = null
            }
        } catch (_: RuntimeException) { /* Still inactive; pause/destroy may retry this exact cleanup pair. */ }
    }

    private fun invalidateConsent() {
        confirmedSelection = null
        val dialog = consent
        consent = null
        dialog?.dismiss()
    }

    private fun catalogIdle(): Boolean = if (serviceMode.isChecked) {
        val snapshot = cycle.snapshot()
        !snapshot.busy && snapshot.phase == "OFF"
    } else coordinator.snapshot().phase == WakeServiceSessionPolicy.Phase.OFF

    private fun refreshRoutes() {
        routesDirty = true
        routeRevision = Any()
        invalidateConsent()
        render()
    }

    private inline fun recordWakeDiagnostic(action: (DeviceDiagnosticSink) -> Unit) {
        try {
            val sink = (application as? SamanthaApplication)?.activeDeviceDiagnosticSink() ?: return
            action(sink)
        } catch (_: Throwable) { /* Observations cannot change route selection or lifecycle. */ }
    }

    private fun validCatalog(routes: RouteEnumeration): Boolean {
        fun direction(ports: List<RoutePort>, role: RouteRole): Boolean {
            if (ports.size > 128) return false
            val ids = HashSet<Int>()
            return ports.all { it.role == role && ids.add(it.id) }
        }
        return direction(routes.inputs, RouteRole.INPUT) && direction(routes.outputs, RouteRole.OUTPUT)
    }

    private fun refreshIfIdle() {
        if (!routesDirty || !resumed || !catalogIdle()) return
        invalidateConsent()
        admissionMessage = null
        val routes = if (serviceMode.isChecked) cycle.routes() else coordinator.routes()
        // Validate the entire raw enumeration before hiding unsupported rows.
        catalogValid = validCatalog(routes)
        recordWakeDiagnostic { sink ->
            sink.record(DeviceDiagnosticEvent.Stage(DiagnosticArea.WAKE, DiagnosticStage.CATALOG,
                if (catalogValid) DiagnosticCode.NONE else DiagnosticCode.ROUTE_REJECTED, DiagnosticFlag.NO))
        }
        inputs = if (catalogValid) routes.inputs.filter { it.family != RouteFamily.OTHER } else emptyList()
        outputs = if (catalogValid) routes.outputs.filter { it.family != RouteFamily.OTHER } else emptyList()
        inputChoice = inputChoice?.let { choice -> inputs.singleOrNull { it == choice } }
        outputChoice = outputChoice?.let { choice -> outputs.singleOrNull { it == choice } }
        routesDirty = false
        bindPorts(input, inputs, inputChoice, true)
        bindPorts(output, outputs, outputChoice, false)
    }

    private fun bindPorts(spinner: Spinner, ports: List<RoutePort>, choice: RoutePort?, isInput: Boolean) {
        val revision = routeRevision
        val labels = listOf(getString(if (isInput) R.string.wake_choose_input else R.string.wake_choose_output)) + ports.map {
            getString(R.string.wake_port, getString(when (it.family) {
                RouteFamily.SCO -> R.string.wake_family_sco
                RouteFamily.BLE_HEADSET -> R.string.wake_family_ble
                RouteFamily.WIRED_HEADSET -> R.string.wake_family_wired
                RouteFamily.USB_HEADSET -> R.string.wake_family_usb
                RouteFamily.OTHER -> R.string.wake_family_other
            }), it.id)
        }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        spinner.onItemSelectedListener = null
        if (isInput) inputAdapter = adapter else outputAdapter = adapter
        spinner.adapter = adapter
        spinner.setSelection(choice?.let { ports.indexOf(it) + 1 } ?: 0, false)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            private fun current(): Boolean = resumed && !routesDirty && catalogIdle() &&
                routeRevision === revision && spinner.adapter === adapter &&
                ports === (if (isInput) inputs else outputs)
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!current() || position != spinner.selectedItemPosition) return
                val selected: RoutePort? = if (position == 0) null else { ports.getOrNull(position - 1) ?: return }
                if (selected == (if (isInput) inputChoice else outputChoice)) return
                if (isInput) inputChoice = selected else outputChoice = selected
                invalidateConsent()
                admissionMessage = null
                render()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {
                if (!current() || spinner.selectedItemPosition != AdapterView.INVALID_POSITION) return
                if (isInput) inputChoice = null else outputChoice = null
                invalidateConsent()
                render()
            }
        }
    }

    private fun selectedPorts(): Pair<RoutePort, RoutePort>? {
        if (!catalogValid || routesDirty || input.adapter !== inputAdapter || output.adapter !== outputAdapter) return null
        val selectedInput = inputChoice ?: return null
        val selectedOutput = outputChoice ?: return null
        if (input.selectedItemPosition <= 0 || output.selectedItemPosition <= 0 ||
            inputs.getOrNull(input.selectedItemPosition - 1) != selectedInput ||
            outputs.getOrNull(output.selectedItemPosition - 1) != selectedOutput) return null
        return selectedInput to selectedOutput
    }

    private fun idleRouteMessage(): Int = when {
        !catalogValid -> R.string.wake_catalog_unavailable
        inputs.isEmpty() || outputs.isEmpty() -> R.string.wake_no_headset
        selectedPorts() == null -> R.string.wake_choose_routes
        else -> R.string.wake_off
    }

    private fun askConsent() {
        if (!resumed || !hasWindowFocus() || consent != null) return
        val service = serviceMode.isChecked
        if (service) {
            if (cycle.snapshot().busy) return
            WakeListeningService.ensureNotificationChannel(this)
        } else if (coordinator.snapshot().phase != WakeServiceSessionPolicy.Phase.OFF) return
        refreshIfIdle()
        val selectedPair = selectedPorts()
        if (selectedPair == null) {
            admissionMessage = idleRouteMessage()
            render()
            return
        }
        val revision = routeRevision
        val selected = if (service) cycle.select(selectedPair.first.id, selectedPair.second.id)
            else coordinator.select(selectedPair.first.id, selectedPair.second.id)
        recordWakeDiagnostic { sink -> sink.record(DeviceDiagnosticEvent.Gate(DiagnosticArea.WAKE,
            DiagnosticGate.SELECTED_ROUTE, if (selected is RouteSelectionResult.Selected) DiagnosticFlag.YES else DiagnosticFlag.NO)) }
        if (selected !is RouteSelectionResult.Selected) {
            admissionMessage = R.string.wake_route_unavailable
            render()
            return
        }
        val builder = AlertDialog.Builder(this)
            .setTitle(if (service) R.string.service_voice_consent_title else R.string.wake_consent_title)
            .setMessage(if (service) {
                val base = getString(R.string.service_voice_consent)
                if (WebSearchCoordinator.get(applicationContext).provider == WebSearchProvider.MWMBL)
                    base + "\n\n" + getString(R.string.web_mwmbl_service_consent) else base
            } else getString(R.string.wake_consent))
        consent = builder
            .setNegativeButton(R.string.wake_cancel, null)
            .setPositiveButton(R.string.wake_enable) { dialog, _ ->
                // A modal dialog still owns focus here. Submit only after our own focus returns.
                if (consent === dialog && routeRevision === revision && resumed && serviceMode.isChecked == service &&
                    selectedPorts() == selectedPair) {
                    confirmedServiceMode = service
                    confirmedSelection = selected.selection
                }
            }
            .create().also { dialog ->
                dialog.setOnDismissListener {
                    if (consent === dialog && routeRevision === revision) {
                        consent = null
                        submitConfirmedSelection()
                    }
                }
                dialog.show()
            }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (::memoryLayout.isInitialized) cycle.memoryFocusChanged(this, hasFocus)
        if (hasFocus) submitConfirmedSelection()
    }

    private fun submitConfirmedSelection() {
        if (!resumed || !hasWindowFocus() || consent != null) return
        val selection = confirmedSelection ?: return
        confirmedSelection = null // Exactly one attempt; denied admission never retries on focus events.
        if (confirmedServiceMode) {
            if (!serviceMode.isChecked) return
            serviceSession = cycle.startFromVisibleUi(this, selection)
            admissionMessage = if (serviceSession != null) R.string.wake_requesting else R.string.wake_denied
            recordWakeDiagnostic { sink -> sink.record(DeviceDiagnosticEvent.Stage(DiagnosticArea.WAKE,
                if (serviceSession != null) DiagnosticStage.CONNECTING else DiagnosticStage.FAILED,
                if (serviceSession != null) DiagnosticCode.NONE else DiagnosticCode.REQUEST_REJECTED, DiagnosticFlag.UNKNOWN)) }
            render()
            return
        }
        val result = coordinator.enableFromVisibleUi(selection, consentAccepted = true)
        recordWakeDiagnostic { sink -> sink.record(DeviceDiagnosticEvent.Stage(DiagnosticArea.WAKE,
            if (result == WakeEnableResult.REQUESTED) DiagnosticStage.CONNECTING else DiagnosticStage.FAILED,
            when (result) {
                WakeEnableResult.REQUESTED -> DiagnosticCode.NONE
                WakeEnableResult.DENIED -> DiagnosticCode.REQUEST_REJECTED
                WakeEnableResult.BUSY -> DiagnosticCode.BUSY
            }, if (result == WakeEnableResult.BUSY) DiagnosticFlag.YES else DiagnosticFlag.UNKNOWN)) }
        admissionMessage = when (result) {
            WakeEnableResult.REQUESTED -> R.string.wake_requesting
            WakeEnableResult.DENIED -> R.string.wake_denied
            WakeEnableResult.BUSY -> R.string.wake_busy
        }
        render()
    }

    private fun stopCurrent() {
        invalidateConsent()
        if (serviceMode.isChecked) {
            cycle.stopFromVisibleUi(this)
        } else coordinator.snapshot().generation?.let { coordinator.stopFromUi(it) }
        render()
    }

    private fun render() {
        refreshIfIdle()
        start.setText(if (serviceMode.isChecked) R.string.service_voice_start else R.string.wake_enable)
        stop.setText(if (serviceMode.isChecked) R.string.service_voice_stop else R.string.wake_stop)
        if (serviceMode.isChecked) {
            val snapshot = cycle.snapshot()
            val idle = !snapshot.busy && snapshot.phase == "OFF"
            serviceMode.isEnabled = !snapshot.busy
            input.isEnabled = idle
            output.isEnabled = idle
            refresh.isEnabled = idle
            start.isEnabled = idle && selectedPorts() != null
            stop.isEnabled = snapshot.busy
            if (snapshot.busy) admissionMessage = null
            if (!snapshot.busy) serviceSession = null
            status.setText(admissionMessage ?: when {
                snapshot.phase == "ERROR" -> R.string.wake_unknown
                snapshot.busy -> R.string.service_voice_mode
                else -> idleRouteMessage()
            })
            return
        }
        val snapshot = coordinator.snapshot()
        serviceMode.isEnabled = snapshot.phase == WakeServiceSessionPolicy.Phase.OFF
        val idle = snapshot.phase == WakeServiceSessionPolicy.Phase.OFF
        input.isEnabled = idle
        output.isEnabled = idle
        refresh.isEnabled = idle
        start.isEnabled = idle && selectedPorts() != null
        stop.isEnabled = snapshot.generation != null
        if (!idle) admissionMessage = null
        val message = admissionMessage ?: when (snapshot.phase) {
            WakeServiceSessionPolicy.Phase.OFF -> idleRouteMessage()
            WakeServiceSessionPolicy.Phase.STARTING -> R.string.wake_starting
            WakeServiceSessionPolicy.Phase.LISTENING -> R.string.wake_listening
            WakeServiceSessionPolicy.Phase.STOPPING -> R.string.wake_stopping
            WakeServiceSessionPolicy.Phase.ERROR -> when (snapshot.reason) {
                WakeServiceSessionPolicy.Reason.PERMISSION -> R.string.wake_missing_permissions
                WakeServiceSessionPolicy.Reason.NOTIFICATIONS -> R.string.wake_missing_notifications
                WakeServiceSessionPolicy.Reason.HEADSET -> R.string.wake_route_unavailable
                WakeServiceSessionPolicy.Reason.BUSY -> R.string.wake_busy
                WakeServiceSessionPolicy.Reason.CALL -> R.string.wake_call
                WakeServiceSessionPolicy.Reason.AUDIO_INTERRUPTED -> R.string.wake_interrupted
                WakeServiceSessionPolicy.Reason.START_CONTEXT_LOST -> R.string.wake_context_lost
                WakeServiceSessionPolicy.Reason.TIMEOUT -> R.string.wake_timeout
                WakeServiceSessionPolicy.Reason.CLEANUP_UNKNOWN,
                WakeServiceSessionPolicy.Reason.QUARANTINED -> R.string.wake_unknown
                else -> R.string.wake_error
            }
        }
        status.setText(message)
    }
}
