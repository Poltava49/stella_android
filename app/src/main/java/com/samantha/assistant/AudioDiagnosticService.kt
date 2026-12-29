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
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import com.samantha.core.CaptureRequestDispatcher
import com.samantha.core.CaptureDispatch
import com.samantha.core.AudioSession
import com.samantha.core.AudioKind
import com.samantha.core.UseCompletion
import com.samantha.core.OwnerAllocation
import com.samantha.core.DictationError
import com.samantha.core.DictationPhase
import com.samantha.core.DictationSession
import com.samantha.core.pcmLevel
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
                if (!instance.destroyed && instance.voice?.token == token) instance.finish("Диктовка отменена")
            }
        }
        fun finishDictation(token: Long) {
            val instance = activeInstance ?: return
            audioHandler.post {
                if (!instance.destroyed && instance.voice?.token == token) {
                    instance.voice?.finishCapture(token)
                    instance.finishVoiceCapture()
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
    @Volatile private var destroyed = false
    private lateinit var audio: AudioManager
    private val session = AudioSession(SystemClock::elapsedRealtime)
    private var recorder: AudioRecord? = null
    private var headset: AudioDeviceInfo? = null
    private var previousMode: Int? = null
    private var focus: AudioFocusRequest? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var callbackRegistered = false
    private var communicationListenerRegistered = false
    @Volatile private var handedOff = false
    @Volatile private var voice: DictationSession? = null
    @Volatile private var captureQueued = false
    @Volatile private var captureAcknowledged = false
    // Only the audio looper acquires resources; an ownership rejection has nothing of ours to release.
    @Volatile private var captureResourcesAcquired = false
    private val samples = ShortArray(1600)
    private val devicesCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
            if (!destroyed && removed.any { it.id == headset?.id }) finish("Гарнитура отключена")
        }
    }
    private val communicationListener = AudioManager.OnCommunicationDeviceChangedListener { device ->
        if (!destroyed && session.state == AudioSession.State.Capturing && device?.id != headset?.id) {
            finish("Аудиомаршрут изменился")
        }
    }
    private val poll = object : Runnable {
        override fun run() {
            if (destroyed) return
            try {
                if (captureOwner?.owner?.let { ownership.canExecute(it) } != true) {
                    finish("Аудиоресурс недоступен")
                    return
                }
                val dictation = voice
                if (dictation != null && (getSystemService(KeyguardManager::class.java).isDeviceLocked ||
                        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT,
                            Manifest.permission.POST_NOTIFICATIONS).any {
                                checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
                            } || DictationCoordinator.find(dictation.token) !== dictation)) {
                    finish("Диктовка отменена")
                    return
                }
                val selected = headset ?: return
                val active = recorder ?: return
                session.tick()
                if (session.state == AudioSession.State.Error) {
                    finish(session.error ?: "Истёк лимит")
                    return
                }
                val count = operation { active.read(samples, 0, samples.size, AudioRecord.READ_NON_BLOCKING) }
                if (count < 0) {
                    finish("Ошибка чтения микрофона")
                    return
                }
                val input = operation { active.routedDevice }
                val matches = input != null && input.isSource && input.type == selected.type &&
                    (selected.address.isEmpty() || input.address == selected.address)
                val output = operation { audio.communicationDevice }
                if (session.state == AudioSession.State.Capturing || (matches && output?.id == selected.id)) {
                    session.confirmRoute(output?.id, matches)
                }
                if (session.state == AudioSession.State.Error) {
                    finish("Маршрут гарнитуры потерян")
                    return
                }
                if (operation { audio.activeRecordingConfigurations.any { it.clientAudioSessionId == active.audioSessionId && it.isClientSilenced } }) {
                    finish("Android отключил микрофон для этой сессии")
                    return
                }
                if (dictation != null && session.state == AudioSession.State.Capturing) {
                    dictation.confirmRoute(dictation.token)
                    dictation.append(dictation.token, samples, count)
                    dictation.tick()
                    when (dictation.snapshot.phase) {
                        DictationPhase.WAITING_FOR_RELEASE -> {
                            finishVoiceCapture()
                            return
                        }
                        DictationPhase.FAILED, DictationPhase.CANCELLED -> {
                            finish("Диктовка остановлена")
                            return
                        }
                        else -> Unit
                    }
                }
                snapshot = if (session.state == AudioSession.State.Capturing) {
                    Snapshot("Микрофон гарнитуры активен", true, (pcmLevel(samples, count) * 100).toInt(),
                        "Вход ${input?.productName} · ${input?.id}; выход ${selected.productName} · ${selected.id}")
                } else Snapshot("Подключение микрофона гарнитуры…", true)
                samples.fill(0)
                handler.postDelayed(this, 100)
            } catch (_: SecurityException) {
                finish("Доступ к микрофону отозван")
            } catch (_: IllegalStateException) {
                finish("Аудиоустройство недоступно")
            } catch (error: Throwable) {
                try { cleanupAndAcknowledge() } catch (cleanup: Throwable) { if (cleanup !== error) error.addSuppressed(cleanup) }
                throw error
            } finally {
                samples.fill(0)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        audio = getSystemService(AudioManager::class.java)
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
                voice?.let { it.cancel(it.token); DictationCoordinator.discard(it) }
                handler.post { if (!destroyed) finish("Остановлено") }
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
                voice = request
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
                    captureQueued = true
                }
                val posted = handler.post {
                    if (destroyed) {
                        if (token != null) DictationCoordinator.reject(token, DictationError.CAPTURE_ERROR)
                        acknowledgeCaptureCleanup(true)
                        return@post
                    }
                    // A queued request may be cancelled before the audio looper sees it.
                    if (request != null && DictationCoordinator.find(request.token) !== request) {
                        acknowledgeCaptureCleanup(true)
                        stopSelf()
                        return@post
                    }
                    val kind = if (request == null) AudioKind.DIAGNOSTIC else AudioKind.DICTATION
                    if (!ownership.acquire(ownerToken, kind)) {
                        if (token != null) DictationCoordinator.reject(token, DictationError.BUSY)
                        acknowledgeCaptureCleanup(true)
                        stopSelf()
                        return@post
                    }
                    if (request != null) captureResourcesAcquired = true
                    if (request != null && (DictationCoordinator.find(request.token) !== request ||
                            getSystemService(KeyguardManager::class.java).isDeviceLocked)) {
                        finish("Диктовка отменена")
                        return@post
                    }
                    start(id)
                }
                if (!posted) {
                    if (token != null) DictationCoordinator.reject(token, DictationError.CAPTURE_ERROR)
                    acknowledgeCaptureCleanup(true)
                    stopSelf()
                }
            })
            if (decision == CaptureDispatch.BUSY && token != null) {
                DictationCoordinator.reject(token, DictationError.BUSY)
            }
        } catch (_: SecurityException) {
            if (token != null) DictationCoordinator.reject(token, DictationError.CAPTURE_ERROR)
            if (!captureResourcesAcquired) acknowledgeCaptureCleanup(true)
            stopSelf()
        } catch (_: IllegalStateException) {
            if (token != null) DictationCoordinator.reject(token, DictationError.CAPTURE_ERROR)
            if (!captureResourcesAcquired) acknowledgeCaptureCleanup(true)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    /** No action runs under the gate monitor; partial resources must enter the ledger here. */
    private fun <T> operation(action: () -> T): T {
        val owner = captureOwner?.owner ?: throw IllegalStateException("Audio owner unavailable")
        val attempt = ownership.beginUse(owner) ?: throw IllegalStateException("Audio admission denied")
        var primary: Throwable? = null
        try { return action() }
        catch (error: Throwable) { primary = error; throw error }
        finally {
            val completion = ownership.finishUse(attempt)
            if (primary == null && completion != UseCompletion.CURRENT) throw IllegalStateException("Audio admission revoked")
        }
    }

    private fun start(id: Int) {
        if (destroyed) return
        try {
            val granted = listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
                .all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
            val available = if (granted) operation { audio.availableCommunicationDevices.filter(::isHeadset) } else emptyList()
            session.start(granted, id, available.map { it.id }.toSet())
            if (session.state == AudioSession.State.Error) {
                finish("Нет разрешений или выбранная гарнитура недоступна")
                return
            }
            headset = available.first { it.id == id }
            snapshot = Snapshot("Подключение микрофона гарнитуры…", true)
            operation { wakeLock = getSystemService(PowerManager::class.java).newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK, "samantha:audio-diagnostic") }
            operation { checkNotNull(wakeLock).acquire(610_000L) }
            operation { previousMode = audio.mode }
            operation { audio.mode = AudioManager.MODE_IN_COMMUNICATION }
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setOnAudioFocusChangeListener({ change ->
                    if (change < 0 && recorder != null && !handedOff) finish("Микрофон остановлен из-за другого аудиоприложения")
                }, handler).build()
            focus = request
            if (operation { audio.requestAudioFocus(request) } != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                finish("Аудиофокус занят")
                return
            }
            operation {
                callbackRegistered = true
                audio.registerAudioDeviceCallback(devicesCallback, handler)
            }
            operation {
                communicationListenerRegistered = true
                audio.addOnCommunicationDeviceChangedListener({ command -> handler.post(command) }, communicationListener)
            }
            if (!operation { audio.setCommunicationDevice(headset!!) }) {
                finish("Android отклонил выбор гарнитуры")
                return
            }
            val minimum = operation { AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT) }
            if (minimum <= 0) {
                finish("Формат микрофона не поддерживается")
                return
            }
            operation { recorder = AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(16000).setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(maxOf(minimum, samples.size * 2)).build()
            }
            val capture = checkNotNull(recorder)
            if (operation { capture.state } != AudioRecord.STATE_INITIALIZED) {
                finish("Не удалось открыть микрофон")
                return
            }
            operation { capture.startRecording() }
            handler.post(poll)
        } catch (_: SecurityException) {
            finish("Нет доступа к микрофону или Bluetooth")
        } catch (_: IllegalArgumentException) {
            finish("Неподдерживаемые параметры аудио")
        } catch (_: IllegalStateException) {
            finish("Аудиоресурс недоступен")
        } catch (error: Throwable) {
            try { cleanupAndAcknowledge() } catch (cleanup: Throwable) { if (cleanup !== error) error.addSuppressed(cleanup) }
            throw error
        }
    }

    /** Attempt every release independently; ASR requires all steps to succeed. */
    private fun cleanup(): Boolean {
        val ownerToken = captureOwner?.owner ?: return false
        handler.removeCallbacks(poll)
        var released = true
        var fatal: Throwable? = null
        fun record(error: Throwable) {
            released = false
            if (error !is RuntimeException) {
                val first = fatal
                if (first == null) fatal = error else if (first !== error) first.addSuppressed(error)
            }
        }
        val active = recorder
        recorder = null
        if (active != null) {
            try {
                if (active.recordingState == AudioRecord.RECORDSTATE_RECORDING) active.stop()
            } catch (_: IllegalStateException) {
                // Disconnect may already have stopped capture. release remains mandatory.
            } catch (_: SecurityException) {
                // Permission revocation still requires release.
            } catch (error: Throwable) { record(error)
            } finally {
                try { active.release() } catch (error: Throwable) { record(error) }
            }
        }
        if (callbackRegistered) {
            try { audio.unregisterAudioDeviceCallback(devicesCallback) }
            catch (error: Throwable) { record(error) }
            callbackRegistered = false
        }
        if (communicationListenerRegistered) {
            try { audio.removeOnCommunicationDeviceChangedListener(communicationListener) }
            catch (error: Throwable) { record(error) }
            communicationListenerRegistered = false
        }
        if (headset != null) {
            try { audio.clearCommunicationDevice() } catch (error: Throwable) { record(error) }
        }
        previousMode?.let {
            try { audio.mode = it } catch (error: Throwable) { record(error) }
        }
        focus?.let {
            try {
                if (audio.abandonAudioFocusRequest(it) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) released = false
            } catch (error: Throwable) { record(error) }
        }
        wakeLock?.let {
            try { if (it.isHeld) it.release() } catch (error: Throwable) { record(error) }
        }
        wakeLock = null
        previousMode = null
        focus = null
        headset = null
        samples.fill(0)
        val completed = ownership.completeCleanup(ownerToken, released)
        fatal?.let { throw it }
        return completed
    }

    /** Idempotent and scoped: repeated onDestroy cleanup never changes a prior result. */
    private fun acknowledgeCaptureCleanup(success: Boolean) {
        val ownerToken = captureOwner?.owner ?: return
        val dictation = voice ?: return
        if (!captureQueued || captureAcknowledged) return
        captureAcknowledged = true
        DictationCoordinator.captureCleanupComplete(dictation.token, ownerToken, success)
    }

    private fun cleanupAndAcknowledge(): Boolean {
        var released = false
        var failure: Throwable? = null
        try {
            released = cleanup()
        } catch (error: Throwable) {
            failure = error
        }
        try {
            // An unconfirmed cleanup must still settle the addressed capture ledger as failed.
            acknowledgeCaptureCleanup(failure == null && (!captureResourcesAcquired || released))
        } catch (error: Throwable) {
            val primary = failure
            if (primary == null) failure = error else if (primary !== error) primary.addSuppressed(error)
        }
        failure?.let { throw it }
        return released
    }

    private fun finishVoiceCapture() {
        val dictation = voice ?: return
        if (dictation.snapshot.phase in setOf(DictationPhase.FAILED, DictationPhase.CANCELLED)) {
            finish("Диктовка остановлена")
            return
        }
        if (dictation.snapshot.phase != DictationPhase.WAITING_FOR_RELEASE) return
        val released = cleanupAndAcknowledge()
        session.stop()
        val pcm = dictation.captureReleased(dictation.token, released)
        snapshot = Snapshot(if (released) "Остановлено" else "Ошибка освобождения аудио")
        if (pcm != null) {
            handedOff = true
            DictationCoordinator.decode(applicationContext, dictation, pcm)
        } else DictationCoordinator.discard(dictation)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun finish(message: String) {
        if (destroyed) return
        voice?.let {
            if (it.snapshot.phase !in setOf(DictationPhase.FAILED, DictationPhase.CANCELLED)) {
                it.fail(it.token, DictationError.CAPTURE_ERROR)
            }
            DictationCoordinator.discard(it)
        }
        session.fail(message)
        cleanupAndAcknowledge()
        snapshot = Snapshot(message)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        destroyed = true
        if (activeInstance === this) activeInstance = null
        if (captureOwner == null) {
            samples.fill(0)
            super.onDestroy()
            return
        }
        if (!handedOff) voice?.let { DictationCoordinator.cancel(it) }
        val posted = handler.post {
            cleanupAndAcknowledge()
            session.stop()
            if (snapshot.running) snapshot = Snapshot("Остановлено")
        }
        // A rejected queue cannot prove cleanup, including acquire-to-flag publication races.
        if (!posted) acknowledgeCaptureCleanup(false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
