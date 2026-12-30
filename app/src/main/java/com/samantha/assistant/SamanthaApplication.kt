package com.samantha.assistant

import android.app.Application
import android.content.ComponentCallbacks2
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import com.samantha.core.RouteSelectionAuthority

open class SamanthaApplication : Application() {
    private lateinit var wakePlatform: AndroidWakePlatformPort
    private var createdWake: WakeCoordinator? = null
    private val defaultCaptureFactory: CaptureBackendFactory by lazy { AndroidCaptureBackendFactory() }
    internal open val captureBackendFactory: CaptureBackendFactory get() = defaultCaptureFactory

    override fun onCreate() {
        super.onCreate()
        // Observe Activity creation before the first screen; this does not enable listening.
        wakePlatform = AndroidWakePlatformPort(this)
    }

    internal open fun createWakeAssemblyPorts(): WakeAssemblyPorts = WakeAssemblyPorts(
        clock = SystemClock::elapsedRealtime,
        platform = wakePlatform,
        model = AndroidWakeModelPort(this),
        capture = captureBackendFactory,
        native = VoskWakeNativeDriver(),
        navigation = AndroidWakeNavigationPort(this),
    )

    internal val wakeCoordinator: WakeCoordinator by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        check(Looper.myLooper() === Looper.getMainLooper()) { "Wake component requires main" }
        synchronized(componentMonitor) {
            check(componentApplication == null) { "Wake component already belongs to this process" }
            val control = HandlerThread("samantha-wake-control").apply { start() }
            val decoder = HandlerThread("samantha-wake-decoder").apply { start() }
            try {
                WakeCoordinator(this,
                    WakeLanes(Handler(Looper.getMainLooper()), Handler(control.looper),
                        AudioRuntime.handler, Handler(decoder.looper)),
                    createWakeAssemblyPorts(), RouteSelectionAuthority()).also {
                    componentApplication = this
                    createdWake = it
                }
            } catch (failure: Throwable) {
                control.quitSafely()
                decoder.quitSafely()
                throw failure
            }
        }
    }

    private companion object {
        val componentMonitor = Any()
        var componentApplication: SamanthaApplication? = null
    }

    private fun stopWakeForMemory() {
        val coordinator = createdWake ?: return
        val generation = coordinator.snapshot().generation ?: return
        coordinator.stopFromUi(generation)
    }

    override fun onTrimMemory(level: Int) {
        val memoryObservation = MemoryResourceProbe.applicationTrim(level)
        VoiceAdmissionTrace.mark(VoiceAdmissionTrace.capture(), VoiceAdmissionEvent.CALLBACK,
            VoiceAdmissionOrigin.APPLICATION, stage = VoiceAdmissionStage.ENTER,
            reason = VoiceAdmissionReason.APP_TRIM, trim = level)
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            stopWakeForMemory()
            DictationCoordinator.cancelActive(VoiceAdmissionReason.APP_TRIM)
            LocalLlmCoordinator.get(this).cancel(traceReason = VoiceAdmissionReason.APP_TRIM)
        }
        MemoryResourceProbe.afterApplicationTrim(memoryObservation)
    }
    override fun onLowMemory() {
        VoiceAdmissionTrace.mark(VoiceAdmissionTrace.capture(), VoiceAdmissionEvent.CALLBACK,
            VoiceAdmissionOrigin.APPLICATION, stage = VoiceAdmissionStage.ENTER,
            reason = VoiceAdmissionReason.APP_LOW_MEMORY)
        super.onLowMemory()
        stopWakeForMemory()
        DictationCoordinator.cancelActive(VoiceAdmissionReason.APP_LOW_MEMORY)
        LocalLlmCoordinator.get(this).cancel(traceReason = VoiceAdmissionReason.APP_LOW_MEMORY)
    }
}
