package com.samantha.assistant

import android.app.Activity
import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import java.util.Collections
import java.util.IdentityHashMap

/** Display facts only; the capture owner independently resolves and confirms the selected ID. */
internal data class VoiceDeviceFact(
    val id: Int,
    val type: Int,
    val isSink: Boolean,
    val productName: String,
)

internal fun VoiceDeviceFact.isCaptureCandidate(): Boolean = isSink && type in setOf(
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET,
)

internal fun VoiceDeviceFact.displayLabel(context: Context): String {
    val family = when (type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> R.string.voice_device_sco
        AudioDeviceInfo.TYPE_BLE_HEADSET -> R.string.voice_device_ble
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> R.string.voice_device_wired
        AudioDeviceInfo.TYPE_USB_HEADSET -> R.string.voice_device_usb
        else -> R.string.voice_device_other
    }
    val name = productName.trim().ifEmpty { context.getString(R.string.voice_device_unnamed) }
    return context.getString(R.string.voice_device_label, name, context.getString(family), id)
}

internal interface VoiceDeviceCatalog {
    fun snapshot(): List<VoiceDeviceFact>
    fun register(listener: () -> Unit)
    fun unregister(listener: () -> Unit)
}

/** Main-thread catalog. Events are only signals to query a new complete platform snapshot. */
internal class AndroidVoiceDeviceCatalog(
    private val activity: Activity,
    private val mainHandler: Handler,
) : VoiceDeviceCatalog {
    private val audio: AudioManager get() = activity.getSystemService(AudioManager::class.java)
    private val callbacks = IdentityHashMap<() -> Unit, AudioDeviceCallback>()

    override fun snapshot(): List<VoiceDeviceFact> = Collections.unmodifiableList(
        audio.availableCommunicationDevices.map {
            VoiceDeviceFact(it.id, it.type, it.isSink, it.productName.toString())
        },
    )

    override fun register(listener: () -> Unit) {
        check(!callbacks.containsKey(listener)) { "Catalog listener is already registered" }
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
                if (callbacks[listener] === this) listener()
            }
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
                if (callbacks[listener] === this) listener()
            }
        }
        // Retain before registration, so the owner can unregister even a partial failure.
        callbacks[listener] = callback
        audio.registerAudioDeviceCallback(callback, mainHandler)
    }

    override fun unregister(listener: () -> Unit) {
        // Retire before the platform call; a queued old callback cannot act after re-entry.
        val callback = callbacks.remove(listener) ?: return
        audio.unregisterAudioDeviceCallback(callback)
    }
}
