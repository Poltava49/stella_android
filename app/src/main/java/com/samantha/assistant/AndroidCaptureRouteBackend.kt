package com.samantha.assistant

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.os.Handler
import android.os.Looper
import java.util.Collections

internal class AndroidCaptureBackendFactory : CaptureBackendFactory {
    override fun create(context: Context, worker: Handler): CaptureRouteBackend =
        AndroidCaptureRouteBackend(context.applicationContext, worker)
}

/** Platform handles are local to this instance and are only touched by its worker. */
internal class AndroidCaptureRouteBackend(
    private val context: Context,
    private val worker: Handler,
) : CaptureRouteBackend {
    private val audio: AudioManager
        get() = context.getSystemService(AudioManager::class.java)
    private var focus: AudioFocusRequest? = null
    private var devicesCallback: AudioDeviceCallback? = null
    private var communicationListener: AudioManager.OnCommunicationDeviceChangedListener? = null

    private fun checkWorker() {
        check(Looper.myLooper() === worker.looper) { "Capture backend requires its worker" }
    }

    override fun communicationOutputs(): List<CapturePort> {
        checkWorker()
        return captureSnapshot(audio.availableCommunicationDevices.map(::capturePort))
    }

    override fun communicationOutput(): CapturePort? {
        checkWorker()
        return audio.communicationDevice?.let(::capturePort)
    }

    override fun activeConfigurations(): List<CaptureConfiguration> {
        checkWorker()
        return captureSnapshot(audio.activeRecordingConfigurations.map(::captureConfiguration))
    }

    override fun mode(): Int {
        checkWorker()
        return audio.mode
    }

    override fun setMode(mode: Int) {
        checkWorker()
        audio.mode = mode
    }

    override fun requestFocus(onChange: (Int) -> Unit): Boolean {
        checkWorker()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener({ change ->
                checkWorker()
                onChange(change)
            }, worker).build()
        // Publish before the platform call, including a potentially partial failure.
        focus = request
        return audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    override fun abandonFocus(): Boolean {
        checkWorker()
        val request = focus ?: return true
        val result = audio.abandonAudioFocusRequest(request)
        focus = null
        return result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    override fun registerDevices(onRemoved: (List<Int>) -> Unit) {
        checkWorker()
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
                checkWorker()
                onRemoved(captureSnapshot(removed.map { it.id }))
            }
        }
        devicesCallback = callback
        audio.registerAudioDeviceCallback(callback, worker)
    }

    override fun unregisterDevices() {
        checkWorker()
        val callback = devicesCallback ?: return
        audio.unregisterAudioDeviceCallback(callback)
        devicesCallback = null
    }

    override fun registerCommunication(onChanged: (CapturePort?) -> Unit) {
        checkWorker()
        val listener = AudioManager.OnCommunicationDeviceChangedListener { device ->
            checkWorker()
            onChanged(device?.let(::capturePort))
        }
        communicationListener = listener
        audio.addOnCommunicationDeviceChangedListener({ command -> worker.post(command) }, listener)
    }

    override fun unregisterCommunication() {
        checkWorker()
        val listener = communicationListener ?: return
        audio.removeOnCommunicationDeviceChangedListener(listener)
        communicationListener = null
    }

    override fun selectOutput(output: CapturePort): Boolean {
        checkWorker()
        val current = audio.availableCommunicationDevices.firstOrNull { it.id == output.id } ?: return false
        return audio.setCommunicationDevice(current)
    }

    override fun clearOutput() {
        checkWorker()
        audio.clearCommunicationDevice()
    }

    override fun minimumBufferBytes(): Int {
        checkWorker()
        return AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    }

    override fun reserveRecorder(): CaptureRecorder {
        checkWorker()
        return OwnedCaptureRecorder(worker, AndroidRecorderDriver(worker))
    }
}

internal fun capturePort(device: AudioDeviceInfo): CapturePort = CapturePort(
    device.id, device.type, device.isSource, device.isSink, device.address, device.productName.toString(),
)

internal fun captureConfiguration(configuration: AudioRecordingConfiguration): CaptureConfiguration =
    CaptureConfiguration(configuration.clientAudioSessionId,
        configuration.audioDevice?.let(::capturePort), configuration.isClientSilenced)

private fun <T> captureSnapshot(values: List<T>): List<T> =
    Collections.unmodifiableList(ArrayList(values))
