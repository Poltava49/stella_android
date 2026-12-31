package com.samantha.assistant

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.samantha.core.*
import com.samantha.core.OfflineVoicePolicy
import com.samantha.core.SpeechError
import com.samantha.core.SpeechMessage
import com.samantha.core.VoiceDescriptor
import java.util.concurrent.Executor

/** Control-plane route checks do not prove the physical sink of the external TTS engine. */
internal class AndroidSpeechDriver(context: Context, private val handler: Handler) : FullSpeechModeDriver {
    private val context = context.applicationContext
    private val audio = this.context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val fullSpeechEvents = Handler(Looper.getMainLooper())
    private val executor = Executor { command -> handler.post(command) }
    private val fullSpeechExecutor = Executor { command -> fullSpeechEvents.post(command) }
    private val fullSpeechRevocation = FullSpeechRevocation()
    @Volatile private var fullSpeechMatchedRoute = false
    @Volatile private var listener: SpeechDriver.Listener? = null
    private var tts: TextToSpeech? = null
    private var initializationStarted = false
    @Volatile private var initialized = false
    private var chosenVoice: VoiceDescriptor? = null
    @Volatile internal var fullSpeechCachedAuthorized: (() -> Boolean)? = null
    @Volatile private var fullSpeechMode = false
    @Volatile internal var fullSpeechAuthorized: (() -> Boolean)? = null
        set(value) { if (value != null) fullSpeechMode = true; field = value }
    private class DriverModeView(
        override val stage: ServiceVoiceModeStage,
        override val modeUse: UseAttempt?,
        override val focusUse: UseAttempt?,
        override val focusGranted: Boolean,
        override val lost: Boolean,
        override val report: ServiceVoiceOutputReport?,
    ) : FullSpeechDriverModeObservation
    private class OutputReport(
        override val beginMs: Long,
        override val endMs: Long,
        override val ports: RouteEnumeration,
        override val communicationOutput: RoutePort?,
        override val routeMatches: Boolean,
    ) : ServiceVoiceOutputReport
    @Volatile private var serviceModeOwner: FullSpeechModeOwner? = null
    @Volatile private var serviceModeView: DriverModeView? = null
    override fun installServiceMode(owner: FullSpeechModeOwner) {
        checkWorker()
        check(!initializationStarted && !closed && serviceModeOwner == null && serviceSession === owner.session)
        serviceModeOwner = owner
        serviceModeView = DriverModeView(ServiceVoiceModeStage.NOT_STARTED, null, null, false, false, null)
    }
    override fun readServiceMode(): FullSpeechDriverModeObservation? {
        val owner = serviceModeOwner ?: return null
        if (serviceSession !== owner.session) return null
        val observed = serviceModeView ?: return null
        if (closed || !fullSpeechRevocation.allows) return DriverModeView(
            if (closed) ServiceVoiceModeStage.CLOSED else ServiceVoiceModeStage.REVOKED,
            observed.modeUse, observed.focusUse, observed.focusGranted, true, observed.report)
        return observed
    }
    private fun modeView(stage: ServiceVoiceModeStage, modeUse: UseAttempt? = serviceModeView?.modeUse,
        focusUse: UseAttempt? = serviceModeView?.focusUse,
        focusGranted: Boolean = serviceModeView?.focusGranted == true,
        report: ServiceVoiceOutputReport? = serviceModeView?.report) {
        if (serviceModeOwner != null) serviceModeView = DriverModeView(stage, modeUse, focusUse,
            focusGranted, !fullSpeechRevocation.allows || closed, report)
    }
    @Volatile private var serviceSession: com.samantha.core.FullSpeechSession? = null
    private var serviceCommit: FullSpeechCommitHook? = null
    override fun installFullSpeechCommit(session: com.samantha.core.FullSpeechSession, commit: FullSpeechCommitHook) {
        checkWorker()
        check(!initializationStarted && !closed && serviceCommit == null) { "Speech commit binding is one-shot" }
        serviceSession = session
        serviceCommit = commit
    }
    @Volatile private var closed = false
    @Volatile private var selected: AudioDeviceInfo? = null
    private var deviceListenerRegistered = false
    private var routeListenerRegistered = false
    private var communicationRequested = false
    private var previousMode: Int? = null
    private var focus: AudioFocusRequest? = null
    private val routeListener = AudioManager.OnCommunicationDeviceChangedListener { actual ->
        val target = selected
        if (fullSpeechMode && fullSpeechMatchedRoute && target != null &&
            (actual == null || actual.id != target.id || actual.type != target.type || !actual.isSink)) {
            fullSpeechRevocation.revoke()
            listener?.onDeviceRemoved()
        } else listener?.onRouteChanged()
    }
    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            val target = selected ?: return
            if (removedDevices.any { it.id == target.id }) {
                if (fullSpeechMode) fullSpeechRevocation.revoke()
                listener?.onDeviceRemoved()
            }
        }
    }

    override fun initialize(listener: SpeechDriver.Listener) {
        checkWorker()
        check(!initializationStarted && !closed) { "Speech driver initialization is one-shot" }
        initializationStarted = true
        this.listener = listener
        try {
            // No constructor side effects before initialize; fake-driver tests never reach this.
            tts = TextToSpeech(context) { status ->
                // Posting also handles an engine that reports init before constructor assignment.
                handler.post { completeInitialization(status) }
            }
        } catch (_: RuntimeException) {
            listener.onInitialized(SpeechError.INIT_ERROR)
        }
    }

    private fun completeInitialization(status: Int) {
        checkWorker()
        if (closed) return
        if (status != TextToSpeech.SUCCESS) {
            listener?.onInitialized(SpeechError.INIT_ERROR)
            return
        }
        val engine = tts
        if (engine == null) {
            listener?.onInitialized(SpeechError.INIT_ERROR)
            return
        }
        try {
            if (!mayConfigure()) return
            val voices = engine.voices?.toList().orEmpty()
            if (!mayConfigure()) return
            val chosen = OfflineVoicePolicy.select(voices.map(::describe))
            val voice = voices.firstOrNull { describe(it) == chosen }
            if (chosen == null || voice == null) {
                listener?.onInitialized(SpeechError.VOICE_UNAVAILABLE)
                return
            }
            val configured = engine.setVoice(voice)
            if (!mayConfigure()) return
            val actualVoice = engine.voice?.let(::describe)
            if (!mayConfigure()) return
            if (configured != TextToSpeech.SUCCESS || actualVoice != chosen) {
                listener?.onInitialized(SpeechError.VOICE_UNAVAILABLE)
                return
            }
            val attributesResult = engine.setAudioAttributes(attributes)
            if (!mayConfigure()) return
            if (attributesResult != TextToSpeech.SUCCESS ||
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String) = post { it.onStarted(utteranceId) }
                    override fun onStop(utteranceId: String, interrupted: Boolean) = post { it.onStopped(utteranceId) }
                    override fun onDone(utteranceId: String) = post { it.onDone(utteranceId) }
                    @Deprecated("Required compatibility callback")
                    override fun onError(utteranceId: String) = post { it.onError(utteranceId) }
                    override fun onError(utteranceId: String, errorCode: Int) = post { it.onError(utteranceId) }
                }) != TextToSpeech.SUCCESS) {
                listener?.onInitialized(SpeechError.INIT_ERROR)
                return
            }
            if (!mayConfigure()) return
            chosenVoice = chosen
            initialized = true
            listener?.onInitialized(null)
        } catch (_: RuntimeException) {
            listener?.onInitialized(SpeechError.INIT_ERROR)
        }
    }

    override fun configureRoute(deviceId: Int): Boolean {
        if (serviceModeOwner != null) return serviceConfigureRoute(deviceId)
        checkWorker()
        if (!initialized || closed || selected != null) return false
        return try {
            val target = audio.availableCommunicationDevices.firstOrNull {
                it.id == deviceId && it.isSink && it.type in HEADSET_TYPES
            } ?: return false
            selected = target
            deviceListenerRegistered = true
            val eventHandler = if (fullSpeechMode) fullSpeechEvents else handler
            audio.registerAudioDeviceCallback(devices, eventHandler)
            routeListenerRegistered = true
            audio.addOnCommunicationDeviceChangedListener(if (fullSpeechMode) fullSpeechExecutor else executor, routeListener)
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attributes)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener({ change ->
                    if (fullSpeechMode) {
                        if (fullSpeechRevocation.focusChanged(change)) listener?.onFocusLost()
                    } else if (change == AudioManager.AUDIOFOCUS_LOSS ||
                        change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT ||
                        change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) listener?.onFocusLost()
                }, eventHandler).build()
            focus = request
            if (audio.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
            previousMode = audio.mode
            audio.mode = AudioManager.MODE_IN_COMMUNICATION
            communicationRequested = true
            audio.setCommunicationDevice(target)
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun serviceConfigureRoute(deviceId: Int): Boolean {
        checkWorker()
        if (!initialized || closed || selected != null) return false
        return try {
            val target = audio.availableCommunicationDevices.firstOrNull {
                it.id == deviceId && it.isSink && it.type in HEADSET_TYPES
            } ?: return false
            selected = target
            deviceListenerRegistered = true
            val eventHandler = if (fullSpeechMode) fullSpeechEvents else handler
            audio.registerAudioDeviceCallback(devices, eventHandler)
            routeListenerRegistered = true
            audio.addOnCommunicationDeviceChangedListener(if (fullSpeechMode) fullSpeechExecutor else executor, routeListener)
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attributes)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener({ change ->
                    if (fullSpeechMode) {
                        if (fullSpeechRevocation.focusChanged(change)) listener?.onFocusLost()
                    } else if (change == AudioManager.AUDIOFOCUS_LOSS ||
                        change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT ||
                        change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) listener?.onFocusLost()
                }, eventHandler).build()
            focus = request
            val modeOwner = serviceModeOwner
            if (modeOwner != null) modeView(ServiceVoiceModeStage.FOCUS_REQUESTING,
                focusUse = checkNotNull(modeOwner.activeUse()))
            if (audio.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
            if (modeOwner != null) modeView(ServiceVoiceModeStage.FOCUS_REQUESTING, focusGranted = true)
            previousMode = audio.mode
            if (modeOwner != null) modeView(ServiceVoiceModeStage.MODE_SETTING,
                modeUse = checkNotNull(modeOwner.activeUse()))
            audio.mode = AudioManager.MODE_IN_COMMUNICATION
            if (modeOwner != null) modeView(ServiceVoiceModeStage.MODE_CONFIRMED)
            communicationRequested = true
            val routed = audio.setCommunicationDevice(target)
            if (!routed && modeOwner != null) modeView(ServiceVoiceModeStage.REVOKED, report = null)
            routed
        } catch (_: RuntimeException) {
            if (serviceModeOwner != null) modeView(ServiceVoiceModeStage.REVOKED, report = null)
            false
        } catch (failure: Throwable) {
            if (serviceModeOwner != null) modeView(ServiceVoiceModeStage.REVOKED, report = null)
            throw failure
        }
    }

    override fun routeMatches(): Boolean {
        checkWorker()
        val target = selected ?: return false
        if (closed) return false
        if (serviceModeOwner != null) return serviceRouteMatches(target)
        return try {
            val available = audio.availableCommunicationDevices.any {
                it.id == target.id && it.type == target.type && it.isSink
            }
            // Query the actual route last; no further platform read belongs after this check.
            val actual = audio.communicationDevice
            val matches = available && actual != null && actual.id == target.id && actual.type == target.type && actual.isSink
            if (matches && fullSpeechMode) fullSpeechMatchedRoute = true
            matches
        } catch (_: RuntimeException) {
            false
        }
    }

    /** One actual report, bracketed on the Work clock; the cached reader performs no IO. */
    private fun serviceRouteMatches(target: AudioDeviceInfo): Boolean {
        val owner = serviceModeOwner ?: return false
        modeView(ServiceVoiceModeStage.ROUTE_PROBING, report = null)
        return try {
            val begin = owner.nowMs()
            val inputs = audio.getDevices(AudioManager.GET_DEVICES_INPUTS).filter { it.isSource }
                .map { modePort(it, RouteRole.INPUT) }
            val outputs = audio.availableCommunicationDevices.filter { it.isSink }
                .map { modePort(it, RouteRole.OUTPUT) }
            val ports = RouteEnumeration(inputs, outputs)
            // Actual output is the final platform read, after complete catalog/input membership.
            val actual = audio.communicationDevice
            val output = actual?.takeIf { it.isSink }?.let { modePort(it, RouteRole.OUTPUT) }
            val selection = owner.binding.selection
            val matches = inputs.contains(selection.input) && outputs.contains(selection.output) &&
                output == selection.output && target.id == selection.output.id &&
                modePort(target, RouteRole.OUTPUT) == selection.output && fullSpeechRevocation.allows && !closed
            val end = owner.nowMs()
            check(begin >= 0L && end >= begin)
            val report = OutputReport(begin, end, ports, output, matches)
            modeView(ServiceVoiceModeStage.ROUTE_PROBING, report = report)
            if (matches && fullSpeechMode) fullSpeechMatchedRoute = true
            matches
        } catch (_: RuntimeException) {
            modeView(ServiceVoiceModeStage.REVOKED, report = null)
            false
        } catch (failure: Throwable) {
            modeView(ServiceVoiceModeStage.REVOKED, report = null)
            throw failure
        }
    }
    private fun modePort(device: AudioDeviceInfo, role: RouteRole) = RoutePort(device.id, role, when (device.type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> RouteFamily.SCO
        AudioDeviceInfo.TYPE_BLE_HEADSET -> RouteFamily.BLE_HEADSET
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> RouteFamily.WIRED_HEADSET
        AudioDeviceInfo.TYPE_USB_HEADSET -> RouteFamily.USB_HEADSET
        else -> RouteFamily.OTHER
    })

    override fun speak(message: SpeechMessage, utteranceId: String): Boolean {
        checkWorker()
        if (!initialized || closed || utteranceId.isBlank()) return false
        val text = when (message) {
            SpeechMessage.Saved -> context.getString(R.string.speech_native_saved)
            is SpeechMessage.SearchCount -> {
                if (message.count !in 0..100) return false
                context.getString(R.string.speech_native_count, message.count)
            }
        }
        if (text.isBlank() || text.length > 256) return false
        return try {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), utteranceId) == TextToSpeech.SUCCESS
        } catch (_: RuntimeException) {
            false
        }
    }

    override fun maxTextLength(): Int { checkWorker(); return TextToSpeech.getMaxSpeechInputLength() }

    override fun speakText(chunk: String, utteranceId: String): Boolean {
        checkWorker()
        if (!initialized || closed || !validChunk(chunk) || utteranceId.isBlank() ||
            chunk.length > maxTextLength()) return false
        return try {
            val engine = tts ?: return false
            val chosen = chosenVoice ?: return false
            FullSpeechVoiceBoundary.send(
                chosen,
                { initialized && !closed && fullSpeechRevocation.allows && fullSpeechAuthorized?.invoke() == true },
                { engine.voice?.let(::describe) },
                { engine.voices?.map(::describe).orEmpty() },
                {
                    // This is INSIDE the actual send, after all voice/catalog/route guards.
                    val bound = serviceCommit
                    if (bound != null && !bound.beforeSpeak(checkNotNull(serviceSession), chunk, utteranceId)) false
                    else if (serviceModeOwner != null && !serviceReadyForSpeak()) false
                    else engine.speak(chunk, TextToSpeech.QUEUE_FLUSH, Bundle(), utteranceId) == TextToSpeech.SUCCESS
                },
                ::routeMatches,
                { initialized && !closed && fullSpeechRevocation.allows && fullSpeechCachedAuthorized?.invoke() == true },
            )
        } catch (_: RuntimeException) { false }
    }

    /** Final own-mode check after voice/catalog/route reads; applies also to neutral prompts. */
    private fun serviceReadyForSpeak(): Boolean {
        val owner = serviceModeOwner ?: return false
        val observed = readServiceMode() ?: return false
        val report = observed.report ?: return false
        val selection = owner.binding.selection
        // Read actual mode here; NORMAL, calls, unknown and failure are never ready for a send.
        val rawMode = audio.mode
        val now = owner.nowMs()
        return rawMode == AudioManager.MODE_IN_COMMUNICATION && initialized && !closed &&
            fullSpeechRevocation.allows && !observed.lost &&
            observed.stage == ServiceVoiceModeStage.ROUTE_PROBING && owner.activeUse() != null &&
            serviceModeOwner === owner && serviceSession === owner.session &&
            observed.modeUse != null && observed.focusUse === observed.modeUse && observed.focusGranted &&
            report.beginMs >= 0L && report.endMs >= report.beginMs && now >= report.endMs &&
            now - report.beginMs <= 1000L && report.routeMatches &&
            report.communicationOutput == selection.output && modeCatalog(selection, report.ports)
    }

    private fun modeCatalog(selection: RouteSelection, ports: RouteEnumeration): Boolean {
        fun direction(values: List<RoutePort>, role: RouteRole) = values.size <= 128 &&
            values.all { it.role == role } && values.map { it.id }.toSet().size == values.size
        return direction(ports.inputs, RouteRole.INPUT) && direction(ports.outputs, RouteRole.OUTPUT) &&
            selection.input.family != RouteFamily.OTHER && selection.output.family != RouteFamily.OTHER &&
            ports.inputs.contains(selection.input) && ports.outputs.contains(selection.output)
    }

    private fun mayConfigure() = !fullSpeechMode || (fullSpeechRevocation.allows && fullSpeechAuthorized?.invoke() == true)

    private fun validChunk(text: String): Boolean {
        if (text.isEmpty() || text.length > 512) return false
        var index = 0
        while (index < text.length) {
            val char = text[index++]
            if (Character.isHighSurrogate(char)) {
                if (index >= text.length || !Character.isLowSurrogate(text[index++])) return false
            } else if (Character.isLowSurrogate(char)) return false
        }
        return true
    }

    override fun stop(): Boolean {
        checkWorker()
        val engine = tts ?: return true
        return try { engine.stop() == TextToSpeech.SUCCESS } catch (_: RuntimeException) { false }
    }

    override fun shutdown(): Boolean {
        checkWorker()
        closed = true
        initialized = false
        chosenVoice = null
        fullSpeechAuthorized = null
        fullSpeechCachedAuthorized = null
        listener = null
        serviceCommit = null
        serviceSession = null
        val engine = tts ?: return true
        return try {
            engine.shutdown()
            tts = null
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    override fun releaseRoute(): Boolean {
        checkWorker()
        var success = true
        fun attempt(action: () -> Unit) {
            try { action() } catch (_: RuntimeException) { success = false }
        }
        if (deviceListenerRegistered) attempt {
            audio.unregisterAudioDeviceCallback(devices)
            deviceListenerRegistered = false
        }
        if (routeListenerRegistered) attempt {
            audio.removeOnCommunicationDeviceChangedListener(routeListener)
            routeListenerRegistered = false
        }
        if (communicationRequested) attempt {
            audio.clearCommunicationDevice()
            communicationRequested = false
        }
        previousMode?.let { mode -> attempt { audio.mode = mode; previousMode = null } }
        focus?.let { request -> attempt {
            if (audio.abandonAudioFocusRequest(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) success = false
            focus = null
        } }
        selected = null
        return success
    }

    private fun describe(voice: Voice) = VoiceDescriptor(
        name = voice.name,
        language = voice.locale.language,
        country = voice.locale.country,
        requiresNetwork = voice.isNetworkConnectionRequired,
        installed = voice.features?.let { TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it } == true,
    )

    private fun post(action: (SpeechDriver.Listener) -> Unit) {
        handler.post { if (!closed) listener?.let(action) }
    }

    private fun checkWorker() = check(Looper.myLooper() == handler.looper) { "Speech driver requires audio worker" }

    companion object {
        private val HEADSET_TYPES = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET)
    }
}
