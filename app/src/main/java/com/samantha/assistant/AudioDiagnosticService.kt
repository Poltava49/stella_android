package com.samantha.assistant

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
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
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import com.samantha.core.AudioSession
import com.samantha.core.pcmLevel
import java.util.concurrent.atomic.AtomicInteger

/** All mutable audio resources belong to the worker looper. */
class AudioDiagnosticService : Service() {
    data class Snapshot(val message: String, val running: Boolean = false, val level: Int = 0, val route: String = "")
    companion object {
        const val DEVICE_ID = "device_id"
        private const val STOP = "com.samantha.assistant.STOP"
        // Every instance uses one queue: old cleanup precedes a replacement start.
        private val audioWorker = HandlerThread("audio-diagnostic").apply { start() }
        private val audioHandler = Handler(audioWorker.looper)
        private val notificationIds = AtomicInteger(1)
        @Volatile var snapshot = Snapshot("Остановлено")
            private set
    }

    private val handler = audioHandler
    private val notificationId = notificationIds.getAndIncrement()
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
    private var serviceStartId = 0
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
                val selected = headset ?: return
                val active = recorder ?: return
                session.tick()
                if (session.state == AudioSession.State.Error) {
                    finish(session.error ?: "Истёк лимит")
                    return
                }
                val count = active.read(samples, 0, samples.size, AudioRecord.READ_NON_BLOCKING)
                if (count < 0) {
                    finish("Ошибка чтения микрофона")
                    return
                }
                val input = active.routedDevice
                val matches = input != null && input.isSource && input.type == selected.type &&
                    (selected.address.isEmpty() || input.address == selected.address)
                val output = audio.communicationDevice
                if (session.state == AudioSession.State.Capturing || (matches && output?.id == selected.id)) {
                    session.confirmRoute(output?.id, matches)
                }
                if (session.state == AudioSession.State.Error) {
                    finish("Маршрут гарнитуры потерян")
                    return
                }
                if (audio.activeRecordingConfigurations.any { it.clientAudioSessionId == active.audioSessionId && it.isClientSilenced }) {
                    finish("Android отключил микрофон для этой сессии")
                    return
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
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        audio = getSystemService(AudioManager::class.java)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("audio", "Проверка микрофона", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP || intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val stopIntent = PendingIntent.getService(this, notificationId, Intent(this, javaClass).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = Notification.Builder(this, "audio")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Саманта · проверка микрофона")
            .setContentText("Захват только в памяти. Остановить можно здесь.")
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Остановить", stopIntent).build())
            .build()
        try {
            startForeground(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (_: SecurityException) {
            handler.post { snapshot = Snapshot("Нет разрешения для службы микрофона") }
            stopSelf()
            return START_NOT_STICKY
        }
        val id = intent.getIntExtra(DEVICE_ID, -1)
        handler.post {
            if (destroyed) return@post
            serviceStartId = startId
            if (session.state != AudioSession.State.Connecting && session.state != AudioSession.State.Capturing) start(id)
        }
        return START_NOT_STICKY
    }

    private fun start(id: Int) {
        if (destroyed) return
        try {
            val granted = listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT)
                .all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
            val available = if (granted) audio.availableCommunicationDevices.filter(::isHeadset) else emptyList()
            session.start(granted, id, available.map { it.id }.toSet())
            if (session.state == AudioSession.State.Error) {
                finish("Нет разрешений или выбранная гарнитура недоступна")
                return
            }
            headset = available.first { it.id == id }
            snapshot = Snapshot("Подключение микрофона гарнитуры…", true)
            wakeLock = getSystemService(PowerManager::class.java).newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK, "samantha:audio-diagnostic").also { it.acquire(610_000L) }
            previousMode = audio.mode
            audio.mode = AudioManager.MODE_IN_COMMUNICATION
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setOnAudioFocusChangeListener({ change ->
                    if (change < 0) finish("Микрофон остановлен из-за другого аудиоприложения")
                }, handler).build()
            focus = request
            if (audio.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                finish("Аудиофокус занят")
                return
            }
            audio.registerAudioDeviceCallback(devicesCallback, handler)
            callbackRegistered = true
            audio.addOnCommunicationDeviceChangedListener({ command -> handler.post(command) }, communicationListener)
            communicationListenerRegistered = true
            if (!audio.setCommunicationDevice(headset!!)) {
                finish("Android отклонил выбор гарнитуры")
                return
            }
            val minimum = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (minimum <= 0) {
                finish("Формат микрофона не поддерживается")
                return
            }
            val capture = AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(16000).setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(maxOf(minimum, samples.size * 2)).build()
            recorder = capture
            if (capture.state != AudioRecord.STATE_INITIALIZED) {
                finish("Не удалось открыть микрофон")
                return
            }
            capture.startRecording()
            handler.post(poll)
        } catch (_: SecurityException) {
            finish("Нет доступа к микрофону или Bluetooth")
        } catch (_: IllegalArgumentException) {
            finish("Неподдерживаемые параметры аудио")
        } catch (_: IllegalStateException) {
            finish("Аудиоресурс недоступен")
        }
    }

    private fun cleanup() {
        handler.removeCallbacks(poll)
        val active = recorder
        recorder = null
        if (active != null) {
            try {
                if (active.recordingState == AudioRecord.RECORDSTATE_RECORDING) active.stop()
            } catch (_: IllegalStateException) {
                // A disconnected device may already have stopped the recorder.
            } finally {
                active.release()
            }
        }
        if (callbackRegistered) {
            audio.unregisterAudioDeviceCallback(devicesCallback)
            callbackRegistered = false
        }
        if (communicationListenerRegistered) {
            audio.removeOnCommunicationDeviceChangedListener(communicationListener)
            communicationListenerRegistered = false
        }
        try {
            if (headset != null) audio.clearCommunicationDevice()
            previousMode?.let { audio.mode = it }
            focus?.let { audio.abandonAudioFocusRequest(it) }
        } catch (_: SecurityException) {
            // Permissions can be revoked while capture is active; release still completes.
        }
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        previousMode = null
        focus = null
        headset = null
        samples.fill(0)
    }

    private fun finish(message: String) {
        if (destroyed) return
        session.fail(message)
        cleanup()
        snapshot = Snapshot(message)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(serviceStartId)
    }

    override fun onDestroy() {
        // Main-thread lifecycle order puts this cleanup before any new instance start.
        destroyed = true
        handler.post {
            cleanup()
            session.stop()
            if (snapshot.running) snapshot = Snapshot("Остановлено")
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
