package com.samantha.assistant

import android.app.Application
import android.content.ComponentCallbacks2
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import com.samantha.core.RouteSelectionAuthority

open class SamanthaApplication : Application() {
    private val diagnosticLogger = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        val info = try { packageManager.getPackageInfo(packageName, 0) } catch (_: Exception) { null }
        DeviceDiagnostics(DiagnosticBuildInfo(info?.versionName ?: "UNKNOWN", info?.longVersionCode,
            android.os.Build.VERSION.SDK_INT, android.os.Build.MODEL ?: "UNKNOWN"), SystemClock::elapsedRealtime)
    }
    /** Settings owns explicit initialization. Product event paths must use the non-initializing accessor. */
    internal val deviceDiagnostics: DeviceDiagnostics get() = diagnosticLogger.value
    internal fun activeDeviceDiagnosticSink(): DeviceDiagnosticSink? {
        if (!diagnosticLogger.isInitialized()) return null
        return diagnosticLogger.value.takeIf { it.state().recording }
    }
    internal val deviceDiagnosticExporter: DeviceDiagnosticExporter by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        DeviceDiagnosticExporter({ uri -> contentResolver.openOutputStream(uri, "w") })
    }
    private lateinit var wakePlatform: AndroidWakePlatformPort
    private lateinit var serviceVoicePlatform: AndroidServiceVoicePlatformPort
    private var createdWake: WakeCoordinator? = null
    private var createdCycle: ServiceVoiceCycleCoordinator? = null
    private val defaultCaptureFactory: CaptureBackendFactory by lazy { AndroidCaptureBackendFactory() }
    internal open val captureBackendFactory: CaptureBackendFactory get() = defaultCaptureFactory

    override fun onCreate() {
        super.onCreate()
        // Observe Activity creation before the first screen; this does not enable listening.
        wakePlatform = AndroidWakePlatformPort(this)
        serviceVoicePlatform = AndroidServiceVoicePlatformPort(this)
    }

    internal open fun createWakeAssemblyPorts(): WakeAssemblyPorts = WakeAssemblyPorts(
        clock = SystemClock::elapsedRealtime,
        platform = wakePlatform,
        model = AndroidTinyAsrWakeModelPort(this),
        capture = captureBackendFactory,
        native = TinyAsrWakeDriver(TinyAsrNativeBridge()),
        navigation = AndroidWakeNavigationPort(this),
    )

    /** Legacy and service modes share one actual wake owner and its selection epoch. */
    internal val wakeCoordinator: WakeCoordinator get() = serviceVoiceCycleCoordinator.legacyWakeCoordinator

    internal val serviceVoiceCycleCoordinator: ServiceVoiceCycleCoordinator by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        check(Looper.myLooper() === Looper.getMainLooper()) { "Wake component requires main" }
        synchronized(componentMonitor) {
            check(componentApplication == null) { "Wake component cannot be recreated in this process" }
            // Retain the attempt before allocation. Failed lazy initializers cannot retry resources.
            componentApplication = this
            var control: HandlerThread? = null
            var decoder: HandlerThread? = null
            try {
                val ownControl = HandlerThread("samantha-wake-control")
                control = ownControl
                ownControl.start()
                val ownDecoder = HandlerThread("samantha-wake-decoder")
                decoder = ownDecoder
                ownDecoder.start()
                val lanes = WakeLanes(Handler(Looper.getMainLooper()), Handler(ownControl.looper),
                    AudioRuntime.handler, Handler(ownDecoder.looper))
                val selections = RouteSelectionAuthority()
                ServiceVoiceCycleCoordinator(this, lanes, selections,
                    ServiceVoiceCyclePortsFactory { commit, observer ->
                        createServiceVoicePorts(lanes, selections, commit, observer)
                    }).also {
                    createdCycle = it
                    createdWake = it.legacyWakeCoordinator
                }
            } catch (failure: Throwable) {
                componentStartupFailure = failure
                listOf(control, decoder).forEachIndexed { index, thread ->
                    try { thread?.quitSafely() }
                    catch (cleanup: Throwable) { componentCleanupFailures[index] = cleanup }
                }
                val primary = if (failure is Error) failure
                    else componentCleanupFailures.firstOrNull { it is Error } ?: failure
                (listOf(failure) + componentCleanupFailures.toList()).forEach { other ->
                    if (other != null && other !== primary) {
                        try { primary.addSuppressed(other) } catch (_: Throwable) { /* Original slots remain retained. */ }
                    }
                }
                throw primary
            }
        }
    }

    internal fun attachServiceMemoryUi(activity: android.app.Activity, layout: android.widget.LinearLayout) {
        createdCycle?.attachMemoryUi(activity, layout)
    }
    internal fun detachServiceMemoryUi(activity: android.app.Activity) { createdCycle?.detachMemoryUi(activity) }
    internal fun serviceMemoryFocus(activity: android.app.Activity, focused: Boolean) { createdCycle?.memoryFocusChanged(activity, focused) }
    internal fun serviceMemoryBack(activity: android.app.Activity): Boolean = createdCycle?.memoryBack(activity) == true

    /** Inert leaf construction; actual capture/native/search/speech begin only through their owners. */
    internal open fun createServiceVoicePorts(
        lanes: WakeLanes,
        selections: RouteSelectionAuthority,
        commit: ServiceVoiceEffectCommitGate,
        observer: ServiceVoicePhaseObserver,
    ): ServiceVoiceCyclePorts {
        val wake = createWakeAssemblyPorts()
        val factory = DictationCoordinator.serviceObservedFactory
        val supervisor = DictationCoordinator.serviceNativeSupervisor
        val speech = FullSpeechCoordinator(
            factory = { AndroidSpeechDriver(this, lanes.audio) },
            nowMillis = wake.clock,
        )
        val memoryObserver = observer as ServiceMemoryObserver // Actual cycle object implements both notification interfaces.
        val memory = AndroidServiceMemoryAdapter(this, memoryObserver)
        return ServiceVoiceCyclePorts(
            clock = wake.clock,
            platform = serviceVoicePlatform,
            wake = wake,
            captureBackend = wake.capture,
            capture = AndroidServiceVoiceCaptureAdapter(this, wake.capture, factory,
                supervisor, lanes.audio, observer),
            wakeNative = wake.native,
            dictationFactory = factory,
            dictationSupervisor = supervisor,
            search = createServiceVoiceSearchAdapter(this, WebSearchCoordinator.get(this),
                LocalLlmCoordinator.get(this), commit, observer, selections),
            speech = createServiceVoiceSpeechAdapter(speech, commit, observer, selections),
            memory = memory,
            memoryUi = AndroidServiceMemoryUiPort(memory, memoryObserver),
        )
    }

    private companion object {
        val componentMonitor = Any()
        var componentApplication: SamanthaApplication? = null
        var componentStartupFailure: Throwable? = null
        val componentCleanupFailures = arrayOfNulls<Throwable>(2)
    }

    private fun stopWakeForMemory() {
        // Never create a component because Android reports memory pressure.
        var failure: Throwable? = null
        try { createdCycle?.stopForMemory() } catch (error: Throwable) { failure = error }
        try { createdWake?.stopForMemory() } catch (error: Throwable) {
            val primary = failure
            if (primary == null) failure = error
            else if (primary !== error) try { primary.addSuppressed(error) } catch (_: Throwable) { }
        }
        failure?.let { throw it }
    }

    override fun onTrimMemory(level: Int) {
        val memoryObservation = MemoryResourceProbe.applicationTrim(level)
        VoiceAdmissionTrace.mark(VoiceAdmissionTrace.capture(), VoiceAdmissionEvent.CALLBACK,
            VoiceAdmissionOrigin.APPLICATION, stage = VoiceAdmissionStage.ENTER,
            reason = VoiceAdmissionReason.APP_TRIM, trim = level)
        super.onTrimMemory(level)
        if (shouldStopForMemoryTrim(level)) {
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

/** UI visibility levels are separate from running and background memory pressure. */
internal fun shouldStopForMemoryTrim(level: Int): Boolean =
    level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
        (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW &&
            level < ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
