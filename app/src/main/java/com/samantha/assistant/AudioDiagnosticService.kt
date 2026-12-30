package com.samantha.assistant

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import com.samantha.core.CaptureRequestDispatcher
import com.samantha.core.CaptureDispatch
import com.samantha.core.AudioSession
import com.samantha.core.AudioKind
import com.samantha.core.OwnerAllocation
import com.samantha.core.DictationError
import com.samantha.core.DictationSession
import java.util.concurrent.atomic.AtomicInteger

/** All mutable audio resources belong to the worker looper. */
class AudioDiagnosticService : Service() {
    data class Snapshot(val message: String, val running: Boolean = false, val level: Int = 0, val route: String = "")
    companion object {
        const val DEVICE_ID = "device_id"
        const val DICTATION_TOKEN = "dictation_token"
        private const val OWNER_TOKEN = "owner_token"
        private val ownership = AudioRuntime.ownership
        @Volatile private var activeInstance: AudioDiagnosticService? = null
        fun cancelDictation(token: Long) {
            val instance = activeInstance ?: return
            audioHandler.post {
                if (!instance.state.destroyed && instance.state.voice?.token == token) instance.delegate.finish("Диктовка отменена")
            }
        }
        fun finishDictation(token: Long) {
            val instance = activeInstance ?: return
            audioHandler.post {
                if (!instance.state.destroyed && instance.state.voice?.token == token) {
                    instance.state.voice?.finishCapture(token)
                    instance.delegate.finishVoiceCapture()
                }
            }
        }
        private const val STOP = "com.samantha.assistant.STOP"
        // Every instance uses one queue: old cleanup precedes a replacement start.
        private val audioHandler = AudioRuntime.handler
        private val notificationIds = AtomicInteger(1)
        @Volatile var snapshot = Snapshot("Остановлено")
            private set
    }

    private val handler = audioHandler
    private val notificationId = notificationIds.getAndIncrement()
    private class CaptureOwner(val owner: Long) {
        val dispatcher = CaptureRequestDispatcher(owner)
    }
    private val captureOwner = (AudioRuntime.nextOwner() as? OwnerAllocation.Granted)?.let { CaptureOwner(it.owner) }
    private val state = CaptureState()
    private val coordinator: CaptureCoordinator = object : CaptureCoordinator {
        override fun find(token: Long) = DictationCoordinator.find(token)
        override fun reject(token: Long, error: DictationError) = DictationCoordinator.reject(token, error)
        override fun discard(session: DictationSession) = DictationCoordinator.discard(session)
        override fun captureCleanupComplete(token: Long, owner: Long, success: Boolean) =
            DictationCoordinator.captureCleanupComplete(token, owner, success)
        override fun decode(context: android.content.Context, session: DictationSession,
            pcm: com.samantha.core.CapturedPcm) = DictationCoordinator.decode(context, session, pcm)
    }
    private lateinit var delegate: CaptureDelegate
    private val session = AudioSession(SystemClock::elapsedRealtime)

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        delegate = CaptureDelegate(applicationContext, handler,
            (application as SamanthaApplication).captureBackendFactory, captureOwner?.owner,
            AudioCaptureOwnership(ownership), session, state, coordinator, object : CaptureHost {
                override fun permissionsGranted() = listOf(Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
                    .all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
                override fun locked() = getSystemService(KeyguardManager::class.java).isDeviceLocked
                override fun newWakeLock(): CaptureWakeLock {
                    val lock = getSystemService(PowerManager::class.java).newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK, "samantha:audio-diagnostic")
                    return object : CaptureWakeLock {
                        override fun acquire(timeoutMillis: Long) = lock.acquire(timeoutMillis)
                        override fun isHeld() = lock.isHeld
                        override fun release() = lock.release()
                    }
                }
                override fun publish(snapshot: Snapshot) { Companion.snapshot = snapshot }
                override fun snapshotRunning() = snapshot.running
                override fun stopForegroundAndSelf() {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    this@AudioDiagnosticService.stopSelf()
                }
                override fun stopSelf() { this@AudioDiagnosticService.stopSelf() }
            })
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("audio", "Проверка микрофона", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val token = intent.getLongExtra(DICTATION_TOKEN, -1).takeIf { it >= 0 }
        val granted = captureOwner
        if (granted == null) {
            if (intent.action != STOP && token != null) DictationCoordinator.reject(token, DictationError.CAPTURE_ERROR)
            snapshot = Snapshot("Саманте нужен перезапуск после ошибки ресурсов")
            stopSelf()
            return START_NOT_STICKY
        }
        val ownerToken = granted.owner
        if (intent.action != STOP && ownership.authority.snapshot.quarantined) {
            if (token != null) DictationCoordinator.reject(token, DictationError.CAPTURE_ERROR)
            snapshot = Snapshot("Саманте нужен перезапуск после ошибки ресурсов")
            stopSelf()
            return START_NOT_STICKY
        }
        val dispatcher = granted.dispatcher
        if (intent.action == STOP) {
            val owner = intent.getLongExtra(OWNER_TOKEN, -1)
            if (token != null) DictationCoordinator.cancelOwner(owner, token)
            if (dispatcher.matchesStop(owner, token)) {
                state.voice?.let { it.cancel(it.token); DictationCoordinator.discard(it) }
                handler.post { if (!state.destroyed) delegate.finish("Остановлено") }
            } else if (!dispatcher.hasAccepted) stopSelf()
            return START_NOT_STICKY
        }
        val request = token?.let { DictationCoordinator.find(it) }
        if (token != null && request == null) {
            if (!dispatcher.hasAccepted) stopSelf()
            return START_NOT_STICKY
        }
        val id = intent.getIntExtra(DEVICE_ID, -1)
        try {
            val decision = dispatcher.request(token, promoteForeground = {
                state.voice = request
                if (request != null) DictationCoordinator.associateOwner(request, ownerToken)
                val stopIntent = PendingIntent.getService(this, notificationId,
                    Intent(this, javaClass).setAction(STOP)
                        .putExtra(OWNER_TOKEN, ownerToken)
                        .apply { if (token != null) putExtra(DICTATION_TOKEN, token) },
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                val notification = Notification.Builder(this, "audio")
                    .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                    .setContentTitle(if (request == null) "Саманта · проверка микрофона" else "Саманта · голосовой ввод")
                    .setContentText("Захват только в памяти. Остановить можно здесь.")
                    .setOngoing(true)
                    .addAction(Notification.Action.Builder(null, "Остановить", stopIntent).build())
                    .build()
                // Foreground promotion must not wait behind any old native audio cleanup.
                startForeground(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            }, enqueueCapture = enqueue@ {
                if (request != null) {
                    if (!DictationCoordinator.captureEnqueued(request, ownerToken)) {
                        stopSelf()
                        return@enqueue
                    }
                    state.captureQueued = true
                }
                val posted = handler.post {
                    if (state.destroyed) {
                        if (token != null) DictationCoordinator.reject(token, DictationError.CAPTURE_ERROR)
                        delegate.acknowledgeCaptureCleanup(true)
                        return@post
                    }
                    // A queued request may be cancelled before the audio looper sees it.
                    if (request != null && DictationCoordinator.find(request.token) !== request) {
                        delegate.acknowledgeCaptureCleanup(true)
                        stopSelf()
                        return@post
                    }
                    val kind = if (request == null) AudioKind.DIAGNOSTIC else AudioKind.DICTATION
                    if (!ownership.acquire(ownerToken, kind)) {
                        if (token != null) DictationCoordinator.reject(token, DictationError.BUSY)
                        delegate.acknowledgeCaptureCleanup(true)
                        stopSelf()
                        return@post
                    }
                    if (request != null) state.captureResourcesAcquired = true
                    if (request != null && (DictationCoordinator.find(request.token) !== request ||
                            getSystemService(KeyguardManager::class.java).isDeviceLocked)) {
                        delegate.finish("Диктовка отменена")
                        return@post
                    }
                    delegate.start(id)
                }
                if (!posted) {
                    if (token != null) DictationCoordinator.reject(token, DictationError.CAPTURE_ERROR)
                    delegate.acknowledgeCaptureCleanup(true)
                    stopSelf()
                }
            })
            if (decision == CaptureDispatch.BUSY && token != null) {
                DictationCoordinator.reject(token, DictationError.BUSY)
            }
        } catch (_: SecurityException) {
            if (token != null) DictationCoordinator.reject(token, DictationError.CAPTURE_ERROR)
            if (!state.captureResourcesAcquired) delegate.acknowledgeCaptureCleanup(true)
            stopSelf()
        } catch (_: IllegalStateException) {
            if (token != null) DictationCoordinator.reject(token, DictationError.CAPTURE_ERROR)
            if (!state.captureResourcesAcquired) delegate.acknowledgeCaptureCleanup(true)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        state.destroyed = true
        if (activeInstance === this) activeInstance = null
        if (captureOwner == null) {
            delegate.clearSamples()
            super.onDestroy()
            return
        }
        if (!state.handedOff) state.voice?.let { DictationCoordinator.cancel(it) }
        val posted = handler.post {
            delegate.cleanupAndAcknowledge()
            delegate.stopSessionAndPublishStoppedIfRunning()
        }
        // A rejected queue cannot prove cleanup, including acquire-to-flag publication races.
        if (!posted) state.acknowledgeCaptureCleanup(captureOwner?.owner, false, coordinator)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
