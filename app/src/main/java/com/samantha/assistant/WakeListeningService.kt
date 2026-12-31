package com.samantha.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.IBinder

/** Intents contain lookup identifiers only; the coordinator owns admission and host identity. */
internal class WakeListeningService : Service(), WakeServiceHost {
    internal companion object {
        const val REQUEST_ID = "com.samantha.assistant.wake.REQUEST_ID"
        const val STOP_ID = "com.samantha.assistant.wake.STOP_ID"
        const val ACTION_STOP = "com.samantha.assistant.wake.STOP"
        private const val CHANNEL = "wake_listening"
        private const val NOTIFICATION_ID = 104000001
    }
    private val coordinator get() = (application as SamanthaApplication).wakeCoordinator

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.wake_notification_channel),
                NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            coordinator.serviceStop(intent.getLongExtra(STOP_ID, -1), this)
        } else {
            coordinator.serviceStarted(intent?.getLongExtra(REQUEST_ID, -1) ?: -1, this)
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun promote(stopId: Long) {
        val stopIntent = Intent(this, WakeListeningService::class.java)
            .setAction(ACTION_STOP)
            // Distinct lookup identities keep a retired PendingIntent bound to its old generation.
            .setData(Uri.Builder().scheme("samantha-wake").authority("stop")
                .appendPath(stopId.toString()).build())
            .putExtra(STOP_ID, stopId)
        val stop = PendingIntent.getService(this, 0, stopIntent, PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, WakeListeningActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(getString(R.string.wake_notification_title))
            .setContentText(getString(R.string.wake_notification_text))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.wake_stop), stop).build())
            .build()
        startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
    }

    override fun stopForegroundAndSelf() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        try {
            coordinator.serviceDestroyed(this)
        } finally {
            super.onDestroy()
        }
    }
}
