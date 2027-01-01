package com.samantha.assistant

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import java.util.concurrent.Executor

/** Callback registration only; recorder, route and mode remain in the backend. */
internal interface CaptureCallbackPlatform {
    fun createFocusRequest(listener: AudioManager.OnAudioFocusChangeListener, worker: Handler): AudioFocusRequest
    fun requestFocus(request: AudioFocusRequest): Int
    fun abandonFocus(request: AudioFocusRequest): Int
    fun registerDevices(callback: AudioDeviceCallback, worker: Handler)
    fun unregisterDevices(callback: AudioDeviceCallback)
    fun registerCommunication(executor: Executor, listener: AudioManager.OnCommunicationDeviceChangedListener)
    fun unregisterCommunication(listener: AudioManager.OnCommunicationDeviceChangedListener)
}

/** Construction and focus-request creation never look up or acquire an audio service. */
internal class AndroidCaptureCallbackPlatform(context: Context) : CaptureCallbackPlatform {
    private val context = context.applicationContext
    private val audio: AudioManager
        get() = context.getSystemService(AudioManager::class.java)

    override fun createFocusRequest(listener: AudioManager.OnAudioFocusChangeListener, worker: Handler): AudioFocusRequest =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener(listener, worker).build()

    override fun requestFocus(request: AudioFocusRequest): Int = audio.requestAudioFocus(request)
    override fun abandonFocus(request: AudioFocusRequest): Int = audio.abandonAudioFocusRequest(request)
    override fun registerDevices(callback: AudioDeviceCallback, worker: Handler) =
        audio.registerAudioDeviceCallback(callback, worker)
    override fun unregisterDevices(callback: AudioDeviceCallback) = audio.unregisterAudioDeviceCallback(callback)
    override fun registerCommunication(executor: Executor, listener: AudioManager.OnCommunicationDeviceChangedListener) =
        audio.addOnCommunicationDeviceChangedListener(executor, listener)
    override fun unregisterCommunication(listener: AudioManager.OnCommunicationDeviceChangedListener) =
        audio.removeOnCommunicationDeviceChangedListener(listener)
}
