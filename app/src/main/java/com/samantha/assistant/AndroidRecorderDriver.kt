package com.samantha.assistant

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import java.nio.ByteOrder

/** Raw platform handle ledger; ownership and settlement belong to OwnedCaptureRecorder. */
internal class AndroidRecorderDriver(private val worker: Handler) : RecorderDriver, Pcm16ByteReader {
    private var recorder: AudioRecord? = null

    private fun checkWorker() {
        check(Looper.myLooper() === worker.looper) { "Recorder driver requires its worker" }
    }

    // The delegate checks runtime permission before acquisition; its SecurityException path
    // handles revocation during construction. Lint cannot follow that instance-port boundary.
    @SuppressLint("MissingPermission")
    override fun construct(bufferBytes: Int) {
        checkWorker()
        // Store build's raw result immediately, before returning or allocating any wrapper.
        recorder = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(16000)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(bufferBytes).build()
    }

    override fun hasHandle(): Boolean {
        checkWorker()
        return recorder != null
    }

    override fun initialized(): Boolean {
        checkWorker()
        return checkNotNull(recorder).state == AudioRecord.STATE_INITIALIZED
    }

    override fun sessionId(): Int {
        checkWorker()
        return checkNotNull(recorder).audioSessionId
    }

    override fun recording(): Boolean {
        checkWorker()
        return checkNotNull(recorder).recordingState == AudioRecord.RECORDSTATE_RECORDING
    }

    override fun start() {
        checkWorker()
        checkNotNull(recorder).startRecording()
    }

    override fun read(destination: ShortArray, offset: Int, count: Int): Int {
        checkWorker()
        return checkNotNull(recorder).read(destination, offset, count, AudioRecord.READ_NON_BLOCKING)
    }

    override fun readPcm16(destination: ByteArray, offset: Int, count: Int): Int {
        checkWorker()
        val own = checkNotNull(recorder)
        require(count in 0..3200 && count % 2 == 0 && offset >= 0 && offset % 2 == 0 &&
            offset <= destination.size && count <= destination.size - offset) { "Invalid PCM16 byte range" }
        if (count == 0) return 0
        check(ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN) { "PCM16 requires little-endian bytes" }
        return own.read(destination, offset, count, AudioRecord.READ_NON_BLOCKING)
    }

    override fun routedInput(): CapturePort? {
        checkWorker()
        return checkNotNull(recorder).routedDevice?.let(::capturePort)
    }

    override fun ownConfiguration(): CaptureConfiguration? {
        checkWorker()
        return checkNotNull(recorder).activeRecordingConfiguration?.let(::captureConfiguration)
    }

    override fun stop() {
        checkWorker()
        checkNotNull(recorder).stop()
    }

    override fun release() {
        checkWorker()
        checkNotNull(recorder).release()
        recorder = null
    }
}
