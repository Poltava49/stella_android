package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import com.samantha.core.AudioKind
import com.samantha.core.RouteEnumeration
import com.samantha.core.RouteFamily
import com.samantha.core.RouteRole
import com.samantha.core.WakeServiceSessionPolicy as Policy

/** Raw catalog/mode observations only; never an ownership or readiness authority. */
internal interface ServiceVoiceRawAudioSource {
    fun routes(): RouteEnumeration
    fun mode(): Int?
}

/** Install once in Application.onCreate before Activity callbacks. No listening is started here. */
internal class AndroidServiceVoicePlatformPort(
    context: Context,
    private val serviceClock: () -> Long = SystemClock::elapsedRealtime,
    private val serviceAudio: ServiceVoiceRawAudioSource? = null,
) : ServiceVoicePlatformPort {
    private val application = context.applicationContext as Application
    private val wake = AndroidWakePlatformPort(application)
    private val serviceTimeMonitor = Any()
    private var serviceLastTime = -1L
    private var serviceClockFailed = false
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

    override fun observeServiceCurrent(context: ServiceVoiceOwnModeContext): ServiceVoiceModeAccessFacts {
        return try {
            // The cycle supplies its privately issued context. Retain the exact addressed report;
            // neither a type nor numeric owner alone establishes that association.
            if (!context.isCurrent()) return unavailableServiceFacts()
            val observation = context.observation
            if (!serviceBindingCurrent(context, observation)) return unavailableServiceFacts()
            val begin = serviceNow()
            if (begin < 0) return unavailableServiceFacts()
            val activity = synchronized(monitor) { resumed.singleOrNull() }
            val foreground = if (activity != null && !activity.isFinishing && !activity.isDestroyed &&
                activity.hasWindowFocus()) Policy.Foreground.RESUMED else Policy.Foreground.OTHER
            val keyguard = application.getSystemService(KeyguardManager::class.java)
            val lock = if (keyguard != null && !keyguard.isKeyguardLocked && !keyguard.isDeviceLocked)
                Policy.Lock.UNLOCKED else Policy.Lock.LOCKED
            val power = application.getSystemService(PowerManager::class.java)
            val screen = if (power != null && power.isInteractive) Policy.Screen.INTERACTIVE else Policy.Screen.OFF
            val permissions = if (arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.POST_NOTIFICATIONS).all {
                    application.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
                }) Policy.Permissions.READY else Policy.Permissions.MISSING
            val notifications = application.getSystemService(NotificationManager::class.java)
            val channel = notifications?.getNotificationChannel(WakeListeningService.CHANNEL)
            val notificationAccess = if (notifications?.areNotificationsEnabled() == true && channel != null &&
                channel.importance != NotificationManager.IMPORTANCE_NONE)
                Policy.Notifications.READY else Policy.Notifications.MISSING
            val ports = if (serviceAudio == null) wake.routes() else serviceAudio.routes()
            val selection = context.selection
            if (ports.inputs.size > 128 || ports.outputs.size > 128 ||
                ports.inputs.any { it.role != RouteRole.INPUT } || ports.outputs.any { it.role != RouteRole.OUTPUT } ||
                ports.inputs.map { it.id }.toSet().size != ports.inputs.size ||
                ports.outputs.map { it.id }.toSet().size != ports.outputs.size ||
                selection.input.family == RouteFamily.OTHER || selection.output.family == RouteFamily.OTHER ||
                !ports.inputs.contains(selection.input) || !ports.outputs.contains(selection.output))
                return unavailableServiceFacts()
            val rawMode = if (serviceAudio == null) application.getSystemService(AudioManager::class.java)?.mode
                else serviceAudio.mode()
            val stillForeground = activity != null && !activity.isFinishing && !activity.isDestroyed &&
                activity.hasWindowFocus() && synchronized(monitor) { resumed.singleOrNull() === activity }
            if (!serviceBindingCurrent(context, observation)) return unavailableServiceFacts()
            // Final time follows blocking Android/catalog reads. The original leaf report is
            // passed unchanged; its setup and observation timestamps are never refreshed here.
            val finalNow = serviceNow()
            if (finalNow < begin || finalNow - begin > 1000) return unavailableServiceFacts()
            val classification = ServiceVoiceCommunicationModeClassifier.classify(rawMode, context, ports, finalNow)
            if (!serviceBindingCurrent(context, observation)) return unavailableServiceFacts()
            val interruption = when (classification) {
                ServiceVoiceModeClassification.NORMAL, ServiceVoiceModeClassification.OWN_SETUP,
                ServiceVoiceModeClassification.OWN_CONFIRMED -> Policy.Interruption.CLEAR
                ServiceVoiceModeClassification.KNOWN_CALL -> Policy.Interruption.CALL
                ServiceVoiceModeClassification.UNKNOWN -> Policy.Interruption.AUDIO_INTERRUPTED
            }
            ServiceVoiceModeAccessFacts(WakeAccessFacts(begin,
                if (stillForeground) foreground else Policy.Foreground.OTHER, lock, screen, permissions,
                notificationAccess, interruption), classification)
        } catch (_: RuntimeException) {
            unavailableServiceFacts()
        }
        // Errors propagate unchanged to the actual owner's error ledger.
    }

    private fun serviceBindingCurrent(context: ServiceVoiceOwnModeContext,
        observation: ServiceVoiceModeObservation): Boolean {
        if (!context.isCurrent() || context.observation !== observation ||
            observation.registration !== context.registration || observation.selection !== context.selection ||
            observation.owner <= 0 || observation.lost || !context.selections.isCurrent(context.selection) ||
            RuntimeAdmission.isQuarantined()) return false
        val kind = when (observation) {
            is ServiceVoiceCaptureModeObservation -> {
                if (observation.reservation.owner != observation.owner) return false
                AudioKind.DICTATION
            }
            is ServiceVoiceOutputModeObservation -> {
                if (observation.session.token != observation.owner) return false
                AudioKind.SPEECH
            }
        }
        val actual = AudioRuntime.ownership.snapshot
        return actual.owner == observation.owner && actual.kind == kind && !actual.quarantined &&
            AudioRuntime.ownership.canExecute(observation.owner) && !RuntimeAdmission.isQuarantined() &&
            context.observation === observation && !observation.lost && context.isCurrent() &&
            context.selections.isCurrent(context.selection)
    }

    private fun serviceNow(): Long = synchronized(serviceTimeMonitor) {
        if (serviceClockFailed) return@synchronized -1L
        val at = try { serviceClock() } catch (failure: Throwable) {
            serviceClockFailed = true
            throw failure
        }
        if (at < 0 || at < serviceLastTime) {
            serviceClockFailed = true
            -1L
        } else {
            serviceLastTime = at
            at
        }
    }

    private fun unavailableServiceFacts() = ServiceVoiceModeAccessFacts(
        WakeAccessFacts(-1, Policy.Foreground.OTHER, Policy.Lock.LOCKED, Policy.Screen.OFF,
            Policy.Permissions.MISSING, Policy.Notifications.MISSING, Policy.Interruption.AUDIO_INTERRUPTED),
        ServiceVoiceModeClassification.UNKNOWN)

    override fun routes(): RouteEnumeration = wake.routes()

    override fun startService(lookupId: Long) {
        require(lookupId > 0) { "Invalid service cycle lookup" }
        checkNotNull(application.startForegroundService(Intent(application, WakeListeningService::class.java)
            .putExtra(WakeListeningService.REQUEST_ID, lookupId)
            .putExtra(WakeListeningService.MODE_SERVICE, true))) { "Service cycle not started" }
    }
}
