package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var devices: Spinner
    private lateinit var start: Button
    private var available = emptyList<AudioDeviceInfo>()
    private val permissions = arrayOf(
        Manifest.permission.RECORD_AUDIO,
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.POST_NOTIFICATIONS,
    )
    private val update = object : Runnable {
        override fun run() {
            val snapshot = AudioDiagnosticService.snapshot
            status.text = if (hasPermissions()) getString(R.string.capture_status, snapshot.message, snapshot.level, snapshot.route)
                else getString(R.string.permissions_required)
            start.isEnabled = !snapshot.running && available.isNotEmpty() && hasPermissions()
            devices.isEnabled = !snapshot.running
            handler.postDelayed(this, 250)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = UiStyle.dp(this@MainActivity, 16)
            setPadding(padding, padding, padding, padding)
        }
        UiStyle.card(layout)
        layout.addView(UiStyle.heading(TextView(this).apply { setText(R.string.interface_diagnostics_title) }))
        layout.addView(TextView(this).apply {
            setText(R.string.audio_intro)
            UiStyle.text(this)
        })
        layout.addView(Button(this).apply {
            id = R.id.open_memory_button
            setText(R.string.memory_title)
            UiStyle.button(this)
            setOnClickListener { startActivity(Intent(this@MainActivity, MemoryActivity::class.java)) }
        })
        layout.addView(Button(this).apply {
            id = R.id.open_voice_button
            setText(R.string.voice_title)
            UiStyle.button(this)
            setOnClickListener { startActivity(Intent(this@MainActivity, VoiceInputActivity::class.java)) }
        })
        layout.addView(Button(this).apply {
            id = R.id.open_wake_button
            setText(R.string.wake_entry_title)
            UiStyle.button(this)
            setOnClickListener { startActivity(Intent(this@MainActivity, WakeListeningActivity::class.java)) }
        })
        status = UiStyle.text(TextView(this).apply { id = R.id.status_text }, 14f, Palette.MUTED)
        devices = Spinner(this).apply {
            minimumHeight = UiStyle.dp(context, 48)
            minimumWidth = UiStyle.dp(context, 48)
            contentDescription = getString(R.string.interface_headset_selector)
        }
        layout.addView(status)
        layout.addView(devices)
        layout.addView(Button(this).apply {
            id = R.id.refresh_devices_button
            setText(R.string.refresh_devices)
            UiStyle.button(this)
            setOnClickListener {
                if (hasPermissions()) refreshDevices() else requestPermissions(permissions, 1)
            }
        })
        start = Button(this).apply {
            id = R.id.start_capture_button
            setText(R.string.start_capture)
            UiStyle.button(this, primary = true)
            setOnClickListener {
                val selected = available.getOrNull(devices.selectedItemPosition)
                if (hasPermissions() && selected != null) {
                    startForegroundService(Intent(this@MainActivity, AudioDiagnosticService::class.java)
                        .putExtra(AudioDiagnosticService.DEVICE_ID, selected.id))
                }
            }
        }
        layout.addView(start)
        layout.addView(Button(this).apply {
            id = R.id.stop_capture_button
            setText(R.string.stop_capture)
            UiStyle.button(this)
            val serviceIntent = Intent(this@MainActivity, AudioDiagnosticService::class.java)
            setOnClickListener { stopService(serviceIntent) }
        })
        UiStyle.install(this, layout)
    }

    private fun hasPermissions() = permissions.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun refreshDevices() {
        available = if (hasPermissions()) {
            getSystemService(AudioManager::class.java).availableCommunicationDevices.filter { isHeadset(it) }
        } else emptyList()
        devices.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            available.map { getString(R.string.device_label, it.productName, it.id) })
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshDevices()
        if (!hasPermissions()) status.text = getString(R.string.permissions_required)
    }

    override fun onResume() {
        super.onResume()
        refreshDevices()
        handler.post(update)
    }

    override fun onPause() {
        handler.removeCallbacks(update)
        super.onPause()
    }
}

internal fun isHeadset(device: AudioDeviceInfo): Boolean = device.type in setOf(
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_WIRED_HEADSET,
    AudioDeviceInfo.TYPE_USB_HEADSET,
)
