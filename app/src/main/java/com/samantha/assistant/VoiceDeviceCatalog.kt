package com.samantha.assistant

import android.app.Activity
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
