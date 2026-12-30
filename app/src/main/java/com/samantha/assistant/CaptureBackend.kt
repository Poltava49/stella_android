package com.samantha.assistant

import android.content.Context
import android.os.Handler
import com.samantha.core.AudioOwnership
import com.samantha.core.CapturedPcm
import com.samantha.core.DictationError
import com.samantha.core.DictationSession
import com.samantha.core.UseAttempt
import com.samantha.core.UseCompletion
import java.util.concurrent.atomic.AtomicBoolean

/** Immutable forwarding boundary; it never creates or replaces ownership authority. */
internal interface CaptureOwnership {
    fun canExecute(owner: Long): Boolean
    fun beginUse(owner: Long): UseAttempt?
    fun finishUse(attempt: UseAttempt): UseCompletion
    fun completeCleanup(owner: Long, success: Boolean): Boolean
}

internal class AudioCaptureOwnership(private val ownership: AudioOwnership) : CaptureOwnership {
    override fun canExecute(owner: Long): Boolean = ownership.canExecute(owner)
    override fun beginUse(owner: Long): UseAttempt? = ownership.beginUse(owner)
    override fun finishUse(attempt: UseAttempt): UseCompletion = ownership.finishUse(attempt)
    override fun completeCleanup(owner: Long, success: Boolean): Boolean = ownership.completeCleanup(owner, success)
}

internal data class CapturePort(
    val id: Int,
    val type: Int,
    val source: Boolean,
    val sink: Boolean,
    val address: String,
    val label: String,
)

internal data class CaptureConfiguration(
    val sessionId: Int,
    val input: CapturePort?,
    val silenced: Boolean,
)

internal enum class CaptureRelease { CONFIRMED, UNKNOWN }

internal interface Pcm16ByteReader {
    fun readPcm16(destination: ByteArray, offset: Int, count: Int): Int
}

internal interface CaptureRecorder {
    fun construct(bufferBytes: Int)
    fun initialized(): Boolean
    fun sessionId(): Int
    fun recording(): Boolean
    fun start()
    fun read(destination: ShortArray, offset: Int, count: Int): Int
    fun routedInput(): CapturePort?
    fun ownConfiguration(): CaptureConfiguration?
    fun release(): CaptureRelease
}

internal interface RecorderDriver {
    fun construct(bufferBytes: Int)
    fun hasHandle(): Boolean
    fun initialized(): Boolean
    fun sessionId(): Int
    fun recording(): Boolean
    fun start()
    fun read(destination: ShortArray, offset: Int, count: Int): Int
    fun routedInput(): CapturePort?
    fun ownConfiguration(): CaptureConfiguration?
    fun stop()
    fun release()
}

internal interface CaptureRouteBackend {
    fun communicationOutputs(): List<CapturePort>
    fun communicationOutput(): CapturePort?
    fun activeConfigurations(): List<CaptureConfiguration>
    fun mode(): Int
    fun setMode(mode: Int)
    fun requestFocus(onChange: (Int) -> Unit): Boolean
    fun abandonFocus(): Boolean
    fun registerDevices(onRemoved: (List<Int>) -> Unit)
    fun unregisterDevices()
    fun registerCommunication(onChanged: (CapturePort?) -> Unit)
    fun unregisterCommunication()
    fun selectOutput(output: CapturePort): Boolean
    fun clearOutput()
    fun minimumBufferBytes(): Int
    fun reserveRecorder(): CaptureRecorder
}

internal interface CaptureBackendFactory {
    fun create(context: Context, worker: Handler): CaptureRouteBackend
}

internal interface CaptureWakeLock {
    fun acquire(timeoutMillis: Long)
    fun isHeld(): Boolean
    fun release()
}

/** One object shared by the framework service and its worker delegate. */
internal class CaptureState {
    @Volatile var destroyed: Boolean = false
    @Volatile var handedOff: Boolean = false
    @Volatile var voice: DictationSession? = null
    @Volatile var captureQueued: Boolean = false
    val captureAcknowledged = AtomicBoolean(false)
    @Volatile var captureResourcesAcquired: Boolean = false

    /** The service may acknowledge rejected destruction work before delegate creation. */
    fun acknowledgeCaptureCleanup(owner: Long?, success: Boolean, coordinator: CaptureCoordinator) {
        val own = owner ?: return
        val dictation = voice ?: return
        if (!captureQueued) return
        if (!captureAcknowledged.compareAndSet(false, true)) return
        coordinator.captureCleanupComplete(dictation.token, own, success)
    }
}

internal interface CaptureHost {
    fun permissionsGranted(): Boolean
    fun locked(): Boolean
    fun newWakeLock(): CaptureWakeLock
    fun publish(snapshot: AudioDiagnosticService.Snapshot)
    fun snapshotRunning(): Boolean
    fun stopForegroundAndSelf()
    fun stopSelf()
}

internal interface CaptureCoordinator {
    fun find(token: Long): DictationSession?
    fun reject(token: Long, error: DictationError)
    fun discard(session: DictationSession)
    fun captureCleanupComplete(token: Long, owner: Long, success: Boolean): Boolean
    fun decode(context: Context, session: DictationSession, pcm: CapturedPcm)
}
