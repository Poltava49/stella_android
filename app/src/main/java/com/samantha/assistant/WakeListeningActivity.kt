package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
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
        super.onCreate(savedInstanceState)
        val content = layoutInflater.inflate(R.layout.wake_listening,
            findViewById<android.view.ViewGroup>(android.R.id.content), false)
        input = content.findViewById(R.id.wake_input)
        output = content.findViewById(R.id.wake_output)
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
            confirmedSelection = null
            consent?.dismiss()
            consent = null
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
        cycle.attachMemoryUi(this, memoryLayout)
        main.post(update)
    }

    override fun onPause() {
        cycle.detachMemoryUi(this)
        resumed = false
        confirmedSelection = null
        main.removeCallbacks(update)
        consent?.dismiss()
        consent = null
        super.onPause()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (consent?.isShowing == true) {
            consent?.dismiss()
            consent = null
            return
        }
        if (cycle.memoryBack(this)) return
        stopCurrent()
        super.onBackPressed()
    }

    private fun refreshRoutes() {
        if (serviceMode.isChecked) {
            if (cycle.snapshot().busy) return
        } else if (coordinator.snapshot().phase != WakeServiceSessionPolicy.Phase.OFF) return
        admissionMessage = null
        val routes = if (serviceMode.isChecked) cycle.routes() else coordinator.routes()
        inputs = routes.inputs
        outputs = routes.outputs
        fun labels(ports: List<RoutePort>) = ports.map {
            getString(R.string.wake_port, getString(when (it.family) {
                RouteFamily.SCO -> R.string.wake_family_sco
                RouteFamily.BLE_HEADSET -> R.string.wake_family_ble
                RouteFamily.WIRED_HEADSET -> R.string.wake_family_wired
                RouteFamily.USB_HEADSET -> R.string.wake_family_usb
                RouteFamily.OTHER -> R.string.wake_family_other
            }), it.id)
        }
        input.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels(inputs))
        output.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels(outputs))
        render()
    }

    private fun askConsent() {
        if (!resumed || !hasWindowFocus() || consent != null) return
        val service = serviceMode.isChecked
        if (service) {
            if (cycle.snapshot().busy) return
            WakeListeningService.ensureNotificationChannel(this)
        } else if (coordinator.snapshot().phase != WakeServiceSessionPolicy.Phase.OFF) return
        val inputPort = inputs.getOrNull(input.selectedItemPosition)
        val outputPort = outputs.getOrNull(output.selectedItemPosition)
        if (inputPort == null || outputPort == null) {
            admissionMessage = R.string.wake_no_headset
            render()
            return
        }
        val selected = if (service) cycle.select(inputPort.id, outputPort.id)
            else coordinator.select(inputPort.id, outputPort.id)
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
            .setPositiveButton(R.string.wake_enable) { _, _ ->
                // A modal dialog still owns focus here. Submit only after our own focus returns.
                if (resumed && serviceMode.isChecked == service) {
                    confirmedServiceMode = service
                    confirmedSelection = selected.selection
                }
            }
            .create().also { dialog ->
                dialog.setOnDismissListener {
                    consent = null
                    submitConfirmedSelection()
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
            render()
            return
        }
        val result = coordinator.enableFromVisibleUi(selection, consentAccepted = true)
        admissionMessage = when (result) {
            WakeEnableResult.REQUESTED -> R.string.wake_requesting
            WakeEnableResult.DENIED -> R.string.wake_denied
            WakeEnableResult.BUSY -> R.string.wake_busy
        }
        render()
    }

    private fun stopCurrent() {
        confirmedSelection = null
        consent?.dismiss()
        consent = null
        if (serviceMode.isChecked) {
            cycle.stopFromVisibleUi(this)
        } else coordinator.snapshot().generation?.let { coordinator.stopFromUi(it) }
        render()
    }

    private fun render() {
        start.setText(if (serviceMode.isChecked) R.string.service_voice_start else R.string.wake_enable)
        stop.setText(if (serviceMode.isChecked) R.string.service_voice_stop else R.string.wake_stop)
        if (serviceMode.isChecked) {
            val snapshot = cycle.snapshot()
            val idle = !snapshot.busy && snapshot.phase == "OFF"
            serviceMode.isEnabled = !snapshot.busy
            input.isEnabled = idle
            output.isEnabled = idle
            refresh.isEnabled = idle
            start.isEnabled = idle && inputs.isNotEmpty() && outputs.isNotEmpty()
            stop.isEnabled = snapshot.busy
            if (snapshot.busy) admissionMessage = null
            if (!snapshot.busy) serviceSession = null
            status.setText(admissionMessage ?: when {
                snapshot.phase == "ERROR" -> R.string.wake_unknown
                snapshot.busy -> R.string.service_voice_mode
                inputs.isEmpty() || outputs.isEmpty() -> R.string.wake_no_headset
                else -> R.string.wake_off
            })
            return
        }
        val snapshot = coordinator.snapshot()
        serviceMode.isEnabled = snapshot.phase == WakeServiceSessionPolicy.Phase.OFF
        val idle = snapshot.phase == WakeServiceSessionPolicy.Phase.OFF
        input.isEnabled = idle
        output.isEnabled = idle
        refresh.isEnabled = idle
        start.isEnabled = idle && inputs.isNotEmpty() && outputs.isNotEmpty()
        stop.isEnabled = snapshot.generation != null
        if (!idle) admissionMessage = null
        val message = admissionMessage ?: when (snapshot.phase) {
            WakeServiceSessionPolicy.Phase.OFF -> if (inputs.isEmpty() || outputs.isEmpty())
                R.string.wake_no_headset else R.string.wake_off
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
