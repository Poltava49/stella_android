package com.samantha.assistant

import android.app.Activity
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import com.samantha.core.RouteEnumeration
import com.samantha.core.WakeServiceSessionPolicy as Policy

/** Install once in Application.onCreate before Activity callbacks. No listening is started here. */
internal class AndroidServiceVoicePlatformPort(context: Context) : ServiceVoicePlatformPort {
    private val application = context.applicationContext as Application
    private val wake = AndroidWakePlatformPort(application)
    private val monitor = Any()
    private val resumed = java.util.Collections.newSetFromMap(
        java.util.IdentityHashMap<Activity, Boolean>())

    init {
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) { synchronized(monitor) { resumed.add(activity) } }
            override fun onActivityPaused(activity: Activity) { synchronized(monitor) { resumed.remove(activity) } }
            override fun onActivityStopped(activity: Activity) { synchronized(monitor) { resumed.remove(activity) } }
            override fun onActivityDestroyed(activity: Activity) { synchronized(monitor) { resumed.remove(activity) } }
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        })
    }

    override fun observeVisible(activity: Activity): WakeAccessFacts {
        if (activity.application !== application || !synchronized(monitor) { activity in resumed }) {
            return WakeAccessFacts(-1, Policy.Foreground.OTHER, Policy.Lock.LOCKED,
                Policy.Screen.OFF, Policy.Permissions.MISSING, Policy.Notifications.MISSING,
                Policy.Interruption.AUDIO_INTERRUPTED)
        }
        val facts = observeCurrent().access
        val visible = !activity.isFinishing && !activity.isDestroyed && activity.hasWindowFocus()
        val at = SystemClock.elapsedRealtime()
        val stillResumed = synchronized(monitor) { activity in resumed }
        return facts.copy(foreground = if (visible && stillResumed && facts.observedAtMs >= 0 &&
            at >= facts.observedAtMs && at - facts.observedAtMs <= 1000)
            Policy.Foreground.RESUMED else Policy.Foreground.OTHER)
    }

    override fun observeCurrent(): WakeModeAccessFacts {
        // No fabricated own capture/TTS context. IN_COMMUNICATION stays UNKNOWN until the
        // separately accepted phase-owned proof is actually implemented and bound.
        val actual = wake.accessFacts(null)
        return try {
            val notifications = application.getSystemService(NotificationManager::class.java)
            val channel = notifications?.getNotificationChannel(WakeListeningService.CHANNEL)
            val channelReady = notifications?.areNotificationsEnabled() == true && channel != null &&
                channel.importance != NotificationManager.IMPORTANCE_NONE
            // Preserve the actual access observation timestamp across channel reads.
            WakeModeAccessFacts(actual.access.copy(
                notifications = if (channelReady) actual.access.notifications else Policy.Notifications.MISSING),
                actual.mode)
        } catch (_: RuntimeException) {
            WakeModeAccessFacts(actual.access.copy(notifications = Policy.Notifications.MISSING,
                interruption = Policy.Interruption.AUDIO_INTERRUPTED), WakeModeClassification.UNKNOWN)
        }
    }

    override fun routes(): RouteEnumeration = wake.routes()

    override fun startService(lookupId: Long) {
        require(lookupId > 0) { "Invalid service cycle lookup" }
        checkNotNull(application.startForegroundService(Intent(application, WakeListeningService::class.java)
            .putExtra(WakeListeningService.REQUEST_ID, lookupId)
            .putExtra(WakeListeningService.MODE_SERVICE, true))) { "Service cycle not started" }
    }
}
