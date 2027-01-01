package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.view.ViewTreeObserver
import com.samantha.core.RouteEnumeration
import com.samantha.core.RouteFamily
import com.samantha.core.RoutePort
import com.samantha.core.RouteRole
import com.samantha.core.WakeServiceSessionPolicy as Policy

/** Installed once during Application.onCreate, before any Activity callbacks. */
internal class AndroidWakePlatformPort(context: Context) : WakeOwnModePlatformPort {
    private val application = context.applicationContext as Application
    private val monitor = Any()
    private val resumed = mutableSetOf<Activity>()
    private val focused = mutableSetOf<Activity>()
    private val listeners = mutableMapOf<Activity, ViewTreeObserver.OnWindowFocusChangeListener>()

    init {
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, state: Bundle?) {
                val listener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
                    synchronized(monitor) {
                        if (hasFocus) focused.add(activity) else focused.remove(activity)
                    }
                }
                synchronized(monitor) { listeners[activity] = listener }
                activity.window.decorView.viewTreeObserver.addOnWindowFocusChangeListener(listener)
            }
            override fun onActivityResumed(activity: Activity) {
                synchronized(monitor) {
                    resumed.add(activity)
                    if (activity.hasWindowFocus()) focused.add(activity) else focused.remove(activity)
                }
            }
            override fun onActivityPaused(activity: Activity) {
                synchronized(monitor) { resumed.remove(activity); focused.remove(activity) }
            }
            override fun onActivityDestroyed(activity: Activity) {
                val listener = synchronized(monitor) {
                    resumed.remove(activity); focused.remove(activity); listeners.remove(activity)
                }
                val observer = activity.window.decorView.viewTreeObserver
                if (listener != null && observer.isAlive) observer.removeOnWindowFocusChangeListener(listener)
            }
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) {
                synchronized(monitor) { resumed.remove(activity); focused.remove(activity) }
            }
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        })
    }

    override fun accessFacts(): WakeAccessFacts = accessFacts(null).access

    override fun accessFacts(current: WakeOwnModeContext?): WakeModeAccessFacts = synchronized(monitor) {
        try {
            val keyguard = application.getSystemService(KeyguardManager::class.java)
            val power = application.getSystemService(PowerManager::class.java)
            val notifications = application.getSystemService(NotificationManager::class.java)
            val audio = application.getSystemService(AudioManager::class.java)
            val activity = resumed.singleOrNull()
            val foreground = if (activity != null && activity in focused &&
                !activity.isFinishing && !activity.isDestroyed && activity.hasWindowFocus())
                Policy.Foreground.RESUMED else Policy.Foreground.OTHER
            val lock = if (keyguard != null && !keyguard.isKeyguardLocked && !keyguard.isDeviceLocked)
                Policy.Lock.UNLOCKED else Policy.Lock.LOCKED
            val screen = if (power != null && power.isInteractive) Policy.Screen.INTERACTIVE else Policy.Screen.OFF
            val permissions = if (arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.POST_NOTIFICATIONS).all {
                    application.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
                }) Policy.Permissions.READY else Policy.Permissions.MISSING
            val notificationAccess = if (notifications != null && notifications.areNotificationsEnabled())
                Policy.Notifications.READY else Policy.Notifications.MISSING
            val actualMode = audio?.mode
            // Timestamp follows every potentially delaying platform read; never refresh supplied proof.
            val finalNow = SystemClock.elapsedRealtime()
            val mode = WakeCommunicationModeClassifier.classify(actualMode, current, finalNow)
            val interruption = when (mode) {
                WakeModeClassification.NORMAL, WakeModeClassification.OWN_STARTING,
                WakeModeClassification.OWN_CONFIRMED -> Policy.Interruption.CLEAR
                WakeModeClassification.KNOWN_CALL -> Policy.Interruption.CALL
                WakeModeClassification.UNKNOWN -> Policy.Interruption.AUDIO_INTERRUPTED
            }
            WakeModeAccessFacts(WakeAccessFacts(finalNow, foreground, lock, screen, permissions,
                notificationAccess, interruption), mode)
        } catch (_: RuntimeException) {
            // No optimistic facts survive a failed/unknown platform observation.
            WakeModeAccessFacts(WakeAccessFacts(SystemClock.elapsedRealtime(), Policy.Foreground.OTHER,
                Policy.Lock.LOCKED, Policy.Screen.OFF, Policy.Permissions.MISSING,
                Policy.Notifications.MISSING, Policy.Interruption.AUDIO_INTERRUPTED),
                WakeModeClassification.UNKNOWN)
        }
    }

    override fun routes(): RouteEnumeration {
        return try {
            if (application.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
                return RouteEnumeration(emptyList(), emptyList())
            val audio = application.getSystemService(AudioManager::class.java)
                ?: return RouteEnumeration(emptyList(), emptyList())
            val rawInputs = audio.getDevices(AudioManager.GET_DEVICES_INPUTS)
            val inputPorts = rawInputs.filter { it.isSource }.map { port(it, RouteRole.INPUT) }
            val rawOutputs = audio.availableCommunicationDevices
            val outputPorts = rawOutputs.filter { it.isSink }.map { port(it, RouteRole.OUTPUT) }
            val found = RouteEnumeration(inputPorts, outputPorts)
            try {
                val sink = (application as? SamanthaApplication)?.activeDeviceDiagnosticSink()
                if (sink != null && rawInputs.size <= 256 && rawOutputs.size <= 256 - rawInputs.size) {
                    // Full bounded count lets the logger account for its own 64-device truncation.
                    val devices = (rawInputs.asSequence() + rawOutputs.asSequence()).map { device ->
                        DiagnosticDevice(device.id, when (device.type) {
                            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> DiagnosticFamily.SCO
                            AudioDeviceInfo.TYPE_BLE_HEADSET -> DiagnosticFamily.BLE_HEADSET
                            AudioDeviceInfo.TYPE_WIRED_HEADSET -> DiagnosticFamily.WIRED_HEADSET
                            AudioDeviceInfo.TYPE_USB_HEADSET -> DiagnosticFamily.USB_HEADSET
                            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> DiagnosticFamily.A2DP
                            AudioDeviceInfo.TYPE_BUILTIN_MIC, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
                            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> DiagnosticFamily.BUILTIN
                            else -> DiagnosticFamily.OTHER
                        }, device.isSource, device.isSink)
                    }.toList()
                    sink.record(DeviceDiagnosticEvent.Catalog(DiagnosticArea.WAKE, DiagnosticRead.SUCCESS, devices))
                }
            } catch (_: Throwable) { /* Diagnostics cannot change the enumeration or its failures. */ }
            found
        } catch (_: RuntimeException) {
            RouteEnumeration(emptyList(), emptyList())
        }
    }

    override fun startService(requestId: Long) {
        require(requestId > 0) { "Invalid wake service request" }
        checkNotNull(application.startForegroundService(Intent(application, WakeListeningService::class.java)
            .putExtra(EXTRA_REQUEST_ID, requestId))) { "Wake service not started" }
    }

    private fun port(device: AudioDeviceInfo, role: RouteRole) = RoutePort(device.id, role, when (device.type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> RouteFamily.SCO
        AudioDeviceInfo.TYPE_BLE_HEADSET -> RouteFamily.BLE_HEADSET
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> RouteFamily.WIRED_HEADSET
        AudioDeviceInfo.TYPE_USB_HEADSET -> RouteFamily.USB_HEADSET
        else -> RouteFamily.OTHER
    })

    companion object {
        internal const val EXTRA_REQUEST_ID = "com.samantha.assistant.wake.REQUEST_ID"
    }
}
