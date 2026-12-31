package com.samantha.assistant

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.IBinder
import android.os.PowerManager

/** Intents contain lookup identifiers only; the coordinator owns admission and host identity. */
internal class WakeListeningService : Service(), ServiceVoiceServiceHost {
    internal companion object {
        const val REQUEST_ID = "com.samantha.assistant.wake.REQUEST_ID"
        const val STOP_ID = "com.samantha.assistant.wake.STOP_ID"
        const val ACTION_STOP = "com.samantha.assistant.wake.STOP"
        const val MODE_SERVICE = "samanta.service_voice_cycle"
        internal const val CHANNEL = "wake_listening"
        private const val NOTIFICATION_ID = 104000001

        internal fun ensureNotificationChannel(context: Context) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.wake_notification_channel),
                    NotificationManager.IMPORTANCE_LOW))
        }
    }
    private val coordinator get() = (application as SamanthaApplication).wakeCoordinator
    private val cycle get() = (application as SamanthaApplication).serviceVoiceCycleCoordinator
    private var serviceMode: Boolean? = null
    private var cycleLookup: Long? = null
    private var foregroundNotification: Notification? = null
    private var playbackAdded = false
    @Volatile private var captureSnapshot: AudioDiagnosticService.Snapshot? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val routedMode = intent?.getBooleanExtra(MODE_SERVICE, false) == true
        val firstDispatch = serviceMode == null
        if (firstDispatch) serviceMode = routedMode
        if (routedMode != serviceMode) return START_NOT_STICKY
        if (serviceMode == true) {
            if (intent?.action == ACTION_STOP) {
                cycle.serviceStop(intent.getLongExtra(STOP_ID, -1), this)
                // A stale notification can create a fresh, unaccepted incarnation. It owns no
                // cycle host; stopping this instance cannot stop a different retained host.
                if (firstDispatch) stopSelf()
            } else {
                val lookup = intent?.getLongExtra(REQUEST_ID, -1) ?: -1
                if (cycleLookup == null) cycleLookup = lookup
                cycle.serviceStarted(lookup, this)
            }
        } else if (intent?.action == ACTION_STOP) {
            coordinator.serviceStop(intent.getLongExtra(STOP_ID, -1), this)
        } else {
            coordinator.serviceStarted(intent?.getLongExtra(REQUEST_ID, -1) ?: -1, this)
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun promote(stopId: Long) {
        val addressedStop = if (serviceMode == true) checkNotNull(cycleLookup).also {
            check(it > 0) { "Missing accepted cycle lookup" }
        } else stopId
        val stopIntent = Intent(this, WakeListeningService::class.java)
            .setAction(ACTION_STOP)
            // Distinct lookup identities keep a retired PendingIntent bound to its old generation.
            .setData(Uri.Builder().scheme("samantha-wake").authority(
                if (serviceMode == true) "service-stop" else "stop")
                .appendPath(addressedStop.toString()).build())
            .putExtra(STOP_ID, addressedStop)
        if (serviceMode == true) stopIntent.putExtra(MODE_SERVICE, true)
        val stop = PendingIntent.getService(this, 0, stopIntent, PendingIntent.FLAG_IMMUTABLE)
        val openIntent = Intent(this, WakeListeningActivity::class.java)
        if (serviceMode == true) openIntent.putExtra(MODE_SERVICE, true)
            .setData(Uri.Builder().scheme("samantha-wake").authority("service-open").build())
        val open = PendingIntent.getActivity(this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(getString(R.string.wake_notification_title))
            .setContentText(getString(R.string.wake_notification_text))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.wake_stop), stop).build())
            .build()
        startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        foregroundNotification = notification
    }

    override fun addMediaPlaybackType() {
        check(serviceMode == true) { "Playback type requires the same service cycle host" }
        if (playbackAdded) return
        val notification = checkNotNull(foregroundNotification) { "Microphone host was not promoted" }
        startForeground(NOTIFICATION_ID, notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        playbackAdded = true
    }

    override fun permissionsGranted(): Boolean = listOf(Manifest.permission.RECORD_AUDIO,
        Manifest.permission.BLUETOOTH_CONNECT).all {
        checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }

    override fun locked(): Boolean {
        val keyguard = getSystemService(KeyguardManager::class.java) ?: return true
        return keyguard.isDeviceLocked || keyguard.isKeyguardLocked
    }

    override fun newWakeLock(): CaptureWakeLock {
        val lock = checkNotNull(getSystemService(PowerManager::class.java)).newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK, "samantha:service-voice-capture")
        return object : CaptureWakeLock {
            override fun acquire(timeoutMillis: Long) { lock.acquire(timeoutMillis) }
            override fun isHeld(): Boolean = lock.isHeld
            override fun release() { lock.release() }
        }
    }

    override fun publish(snapshot: AudioDiagnosticService.Snapshot) { captureSnapshot = snapshot }
    override fun snapshotRunning(): Boolean = captureSnapshot?.running == true

    override fun stopForegroundAndSelf() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        foregroundNotification = null
        playbackAdded = false
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        try {
            if (serviceMode == true) cycle.serviceDestroyed(this)
        } finally { super.onTaskRemoved(rootIntent) }
    }

    override fun onDestroy() {
        try {
            if (serviceMode == true) cycle.serviceDestroyed(this)
            else coordinator.serviceDestroyed(this)
        } finally {
            super.onDestroy()
        }
    }
}
