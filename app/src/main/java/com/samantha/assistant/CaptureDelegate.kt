package com.samantha.assistant

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import com.samantha.core.AudioSession
import com.samantha.core.UseAttempt
import com.samantha.core.UseCompletion
import com.samantha.core.DictationError
import com.samantha.core.DictationPhase
import com.samantha.core.DictationSession
import com.samantha.core.pcmLevel

internal sealed interface ServiceVoiceCaptureBinding {
    fun permits(session: DictationSession, owner: Long): Boolean
    fun phaseFinished(session: DictationSession, owner: Long)
}

internal class CaptureDelegate(
    private val context: Context,
    private val worker: Handler,
    factory: CaptureBackendFactory,
    private val owner: Long?,
    private val ownership: CaptureOwnership,
    private val session: AudioSession,
    private val state: CaptureState,
    private val coordinator: CaptureCoordinator,
    private val host: CaptureHost,
    private val service: ServiceVoiceCaptureBinding? = null,
    private val mode: ServiceVoiceCaptureModeBinding? = null,
) {
    private val backend = factory.create(context, worker)
    private var recorder: CaptureRecorder? = null
    private var headset: CapturePort? = null
    private var previousMode: Int? = null
    private var focusRequested = false
    private var wakeLock: CaptureWakeLock? = null
    private var callbackRegistered = false
    private var communicationListenerRegistered = false
    private val samples = ShortArray(1600)

    private class Resource : ServiceVoiceModeResource
    private class Report(
        override val beginMs: Long, override val endMs: Long,
        override val recording: Boolean, override val sessionId: Int,
        override val ownConfiguration: CaptureConfiguration?,
        configurations: List<CaptureConfiguration>, override val routedInput: CapturePort?,
        override val communicationOutput: CapturePort?,
    ) : ServiceVoiceCaptureReport {
        override val activeConfigurations: List<CaptureConfiguration> =
            java.util.Collections.unmodifiableList(ArrayList(configurations))
    }
    private data class ModeView(
        override val registration: ServiceVoiceRegistration,
        override val resource: ServiceVoiceModeResource,
        override val selection: com.samantha.core.RouteSelection,
        override val reservation: DictationServiceReservation,
        override val owner: Long,
        override val stage: ServiceVoiceModeStage,
        override val setupStartMs: Long, override val setupDeadlineMs: Long,
        override val activeUse: UseAttempt? = null,
        override val modeUse: UseAttempt? = null, override val modeCompletion: UseCompletion? = null,
        override val modeSetConfirmed: Boolean = false,
        override val focusUse: UseAttempt? = null, override val focusCompletion: UseCompletion? = null,
        override val focusGranted: Boolean = false,
        override val lost: Boolean = false, override val report: ServiceVoiceCaptureReport? = null,
    ) : ServiceVoiceCaptureModeObservation
    private enum class ModeOperation { OTHER, MODE, FOCUS }
    private val resource = Resource()
    @Volatile private var modeView: ModeView? = null
    @Volatile private var modeLost = false
    @Volatile private var modeActiveUse: UseAttempt? = null
    private var modePublicationFailure: Throwable? = null
    private var modeFinishFailure: Throwable? = null

    private fun retainModeFailure(primary: Throwable?, secondary: Throwable): Throwable {
        if (primary == null) return secondary
        if (primary !== secondary) try { primary.addSuppressed(secondary) } catch (_: Throwable) { }
        return primary
    }
    private inline fun publishMode(change: (ModeView) -> ModeView) {
        if (modeLost) return
        val current = modeView ?: return
        try { modeView = change(current) }
        catch (failure: Throwable) {
            if (modePublicationFailure == null) modePublicationFailure = failure
            revokeMode()
            throw failure
        }
    }

    /** Cached owner publication only: no clock, recorder, Binder or worker wait. */
    fun readServiceMode(): ServiceVoiceCaptureModeObservation? {
        val binding = mode ?: return null
        if (modeLost) return null
        val view = modeView ?: return null
        if (binding.reservation !== view.reservation || state.voice !== view.reservation.session ||
            owner != view.owner || binding.registration !== view.registration) return null
        return if (modeLost || state.destroyed || state.handedOff || view.activeUse !== modeActiveUse) null else view
    }
    private fun revokeMode() {
        if (mode == null) return
        // Non-allocating invalidation must never prevent actual release/finishUse.
        modeLost = true
        modeView = null
    }
    private fun initializeMode() {
        val binding = mode ?: return
        check(binding.reservation.session === state.voice && binding.reservation.owner == owner)
        val timing = session.timing()
        check(timing.state == AudioSession.State.Connecting && timing.startedAtMs >= 0)
        try {
            val initial = ModeView(binding.registration, resource, binding.selection, binding.reservation,
                binding.reservation.owner, ServiceVoiceModeStage.NOT_STARTED, timing.startedAtMs,
                Math.addExact(timing.startedAtMs, 5_000L))
            if (!modeLost) modeView = initial
        } catch (failure: Throwable) {
            if (modePublicationFailure == null) modePublicationFailure = failure
            revokeMode()
            throw failure
        }
    }
    private fun samePort(port: CapturePort?, expected: com.samantha.core.RoutePort): Boolean {
        if (port == null || port.id != expected.id) return false
        val family = when (port.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> com.samantha.core.RouteFamily.SCO
            AudioDeviceInfo.TYPE_BLE_HEADSET -> com.samantha.core.RouteFamily.BLE_HEADSET
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> com.samantha.core.RouteFamily.WIRED_HEADSET
            AudioDeviceInfo.TYPE_USB_HEADSET -> com.samantha.core.RouteFamily.USB_HEADSET
            else -> com.samantha.core.RouteFamily.OTHER
        }
        return family == expected.family && if (expected.role == com.samantha.core.RouteRole.INPUT) port.source else port.sink
    }
    private fun probeMode(active: CaptureRecorder) {
        val binding = mode ?: return
        publishMode { it.copy(stage = ServiceVoiceModeStage.ROUTE_PROBING) }
        val report = operation {
            val begin = binding.clock()
            val recording = active.recording()
            val id = active.sessionId()
            val own = active.ownConfiguration()
            val configurations = backend.activeConfigurations().toList()
            val input = active.routedInput()
            val output = backend.communicationOutput()
            Report(begin, binding.clock(), recording, id, own, configurations, input, output)
        }
        publishMode { view ->
            val selection = view.selection
            val own = report.ownConfiguration
            val matching = report.activeConfigurations.filter { it.sessionId == report.sessionId }
            val input = report.routedInput
            val output = report.communicationOutput
            val consistent = report.beginMs >= 0 && report.endMs >= report.beginMs && report.recording &&
                report.sessionId > 0 && own != null && own.sessionId == report.sessionId && !own.silenced &&
                samePort(own.input, selection.input) && matching.size == 1 && matching.single() == own &&
                samePort(input, selection.input) && samePort(output, selection.output)
            view.copy(report = report, stage = if (!view.lost && view.modeSetConfirmed && view.focusGranted && consistent)
                ServiceVoiceModeStage.CONFIRMED else if (view.lost) ServiceVoiceModeStage.REVOKED
                else ServiceVoiceModeStage.ROUTE_PROBING)
        }
    }
    private fun modeReadReady(): Boolean {
        val binding = mode ?: return true
        if (modeLost) return false
        val view = modeView ?: return false
        val report = view.report ?: return false
        val now = binding.clock()
        return !view.lost && view.stage == ServiceVoiceModeStage.CONFIRMED &&
            view.modeCompletion == UseCompletion.CURRENT && view.focusCompletion == UseCompletion.CURRENT &&
            report.beginMs >= 0 && report.endMs >= report.beginMs && now >= report.endMs &&
            now - report.beginMs <= 1_000L
    }

    private fun checkWorker() {
        check(Looper.myLooper() === worker.looper) { "Capture delegate requires its worker" }
    }

    private val poll = object : Runnable {
        override fun run() {
            checkWorker()
            if (state.destroyed) return
            try {
                if (owner?.let { ownership.canExecute(it) } != true) {
                    finish("Аудиоресурс недоступен")
                    return
                }
                val dictation = state.voice
                if (dictation != null && ((mode == null && !capturePermitted(dictation)) ||
                        !host.permissionsGranted() || coordinator.find(dictation.token) !== dictation)) {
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
                if (mode != null) {
                    probeMode(active)
                    if (!modeReadReady()) {
                        samples.fill(0)
                        worker.postDelayed(this, 100)
                        return
                    }
                    if (dictation == null || !capturePermitted(dictation) || !modeReadReady()) { finish("Диктовка отменена"); return }
                }
                val count = operation { active.read(samples, 0, samples.size) }
                // A held read must pass against its original pre-read report before any new probe.
                if (mode != null && (!modeReadReady() || dictation == null || !capturePermitted(dictation) || !modeReadReady())) {
                    finish("Диктовка отменена")
                    return
                }
                if (count < 0) {
                    finish("Ошибка чтения микрофона")
                    return
                }
                val input = operation { active.routedInput() }
                val matches = input != null && input.source && input.type == selected.type &&
                    (selected.address.isEmpty() || input.address == selected.address)
                val output = operation { backend.communicationOutput() }
                if (session.state == AudioSession.State.Capturing || (matches && output?.id == selected.id)) {
                    session.confirmRoute(output?.id, matches)
                }
                if (session.state == AudioSession.State.Error) {
                    finish("Маршрут гарнитуры потерян")
                    return
                }
                if (operation { backend.activeConfigurations().any { it.sessionId == active.sessionId() && it.silenced } }) {
                    finish("Android отключил микрофон для этой сессии")
                    return
                }
                if (mode != null) probeMode(active)
                // Access can change while a non-blocking read or route observation is in flight.
                if (dictation != null && (!modeReadReady() || !capturePermitted(dictation) ||
                        !host.permissionsGranted() || coordinator.find(dictation.token) !== dictation ||
                        (mode != null && (!capturePermitted(dictation) || !modeReadReady())))) {
                    finish("Диктовка отменена")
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
                host.publish(if (session.state == AudioSession.State.Capturing) {
                    AudioDiagnosticService.Snapshot("Микрофон гарнитуры активен", true, (pcmLevel(samples, count) * 100).toInt(),
                        "Вход ${input?.label} · ${input?.id}; выход ${selected.label} · ${selected.id}")
                } else AudioDiagnosticService.Snapshot("Подключение микрофона гарнитуры…", true))
                samples.fill(0)
                worker.postDelayed(this, 100)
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

    private fun capturePermitted(dictation: DictationSession): Boolean {
        val locked = host.locked()
        val binding = service ?: return !locked
        val own = owner ?: return false
        return binding.permits(dictation, own)
    }

    private fun phaseFinished() {
        val binding = service
        val dictation = state.voice
        val own = owner
        if (binding == null) host.stopForegroundAndSelf()
        else if (dictation != null && own != null) binding.phaseFinished(dictation, own)
    }

    /** No action runs under the gate monitor; partial resources must enter the ledger here. */
    private fun <T> operation(kind: ModeOperation = ModeOperation.OTHER, action: () -> T): T {
        if (mode == null) return legacyOperation(action)
        val own = owner ?: throw IllegalStateException("Audio owner unavailable")
        val attempt = ownership.beginUse(own) ?: throw IllegalStateException("Audio admission denied")
        modeActiveUse = attempt
        var primary: Throwable? = null
        var succeeded = false
        var value: Any? = null
        try {
            // Every allocating observation after admission is inside this settlement finally.
            publishMode { view -> view.copy(activeUse = attempt,
                stage = when (kind) {
                    ModeOperation.MODE -> ServiceVoiceModeStage.MODE_SETTING
                    ModeOperation.FOCUS -> ServiceVoiceModeStage.FOCUS_REQUESTING
                    else -> view.stage
                }, modeUse = if (kind == ModeOperation.MODE) attempt else view.modeUse,
                focusUse = if (kind == ModeOperation.FOCUS) attempt else view.focusUse) }
            return action().also { value = it; succeeded = true }
        } catch (failure: Throwable) {
            primary = failure
            revokeMode()
            throw failure
        } finally {
            var completion: UseCompletion? = null
            try { completion = ownership.finishUse(attempt) }
            catch (failure: Throwable) {
                revokeMode()
                if (modeFinishFailure == null) modeFinishFailure = failure
                primary = retainModeFailure(primary, failure)
            } finally { modeActiveUse = null }
            if (completion != UseCompletion.CURRENT) revokeMode()
            try {
                publishMode { view -> view.copy(activeUse = null,
                    stage = if (kind == ModeOperation.MODE) ServiceVoiceModeStage.MODE_CONFIRMED
                        else if (kind == ModeOperation.FOCUS && succeeded && value == true)
                            ServiceVoiceModeStage.ROUTE_PROBING else view.stage,
                    modeCompletion = if (kind == ModeOperation.MODE) completion else view.modeCompletion,
                    modeSetConfirmed = if (kind == ModeOperation.MODE) succeeded && completion == UseCompletion.CURRENT else view.modeSetConfirmed,
                    focusCompletion = if (kind == ModeOperation.FOCUS) completion else view.focusCompletion,
                    focusGranted = if (kind == ModeOperation.FOCUS) succeeded && value == true && completion == UseCompletion.CURRENT else view.focusGranted) }
            } catch (failure: Throwable) {
                primary = retainModeFailure(primary, failure)
            }
            val original = primary
            if (original != null) throw original
            if (completion != UseCompletion.CURRENT) throw IllegalStateException("Audio admission revoked")
        }
    }

    private fun <T> legacyOperation(action: () -> T): T {
        val own = owner ?: throw IllegalStateException("Audio owner unavailable")
        val attempt = ownership.beginUse(own) ?: throw IllegalStateException("Audio admission denied")
        var primary: Throwable? = null
        try { return action() }
        catch (error: Throwable) { primary = error; throw error }
        finally {
            val completion = ownership.finishUse(attempt)
            if (primary == null && completion != UseCompletion.CURRENT) throw IllegalStateException("Audio admission revoked")
        }
    }

    fun start(deviceId: Int) {
        checkWorker()
        if (state.destroyed) return
        try {
            val granted = host.permissionsGranted()
            val available = if (granted) operation { backend.communicationOutputs().filter { it.type in setOf(
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET) } } else emptyList()
            session.start(granted, deviceId, available.map { it.id }.toSet())
            if (session.state == AudioSession.State.Error) {
                finish("Нет разрешений или выбранная гарнитура недоступна")
                return
            }
            initializeMode()
            headset = available.first { it.id == deviceId }
            host.publish(AudioDiagnosticService.Snapshot("Подключение микрофона гарнитуры…", true))
            operation { wakeLock = host.newWakeLock() }
            operation { checkNotNull(wakeLock).acquire(610_000L) }
            operation { previousMode = backend.mode() }
            operation(ModeOperation.MODE) { backend.setMode(AudioManager.MODE_IN_COMMUNICATION) }
            if (!operation(ModeOperation.FOCUS) {
                    focusRequested = true
                    backend.requestFocus { change ->
                        checkWorker()
                        if (change < 0) revokeMode()
                        if (change < 0 && recorder != null && !state.handedOff && !state.destroyed &&
                            owner?.let { ownership.canExecute(it) } == true) {
                            finish("Микрофон остановлен из-за другого аудиоприложения")
                        }
                    }
                }) {
                finish("Аудиофокус занят")
                return
            }
            operation {
                callbackRegistered = true
                backend.registerDevices { removed ->
                    checkWorker()
                    if (removed.any { it == headset?.id }) revokeMode()
                    if (!state.destroyed && owner?.let { ownership.canExecute(it) } == true &&
                        removed.any { it == headset?.id }) finish("Гарнитура отключена")
                }
            }
            operation {
                communicationListenerRegistered = true
                backend.registerCommunication { device ->
                    checkWorker()
                    if (device?.id != headset?.id) revokeMode()
                    if (!state.destroyed && owner?.let { ownership.canExecute(it) } == true &&
                        session.state == AudioSession.State.Capturing && device?.id != headset?.id) {
                        finish("Аудиомаршрут изменился")
                    }
                }
            }
            if (!operation { backend.selectOutput(headset!!) }) {
                finish("Android отклонил выбор гарнитуры")
                return
            }
            val minimum = operation { backend.minimumBufferBytes() }
            if (minimum <= 0) {
                finish("Формат микрофона не поддерживается")
                return
            }
            operation { recorder = backend.reserveRecorder() }
            operation { checkNotNull(recorder).construct(maxOf(minimum, samples.size * 2)) }
            val capture = checkNotNull(recorder)
            if (!operation { capture.initialized() }) {
                finish("Не удалось открыть микрофон")
                return
            }
            operation { capture.start() }
            worker.post(poll)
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
        revokeMode()
        val ownerToken = owner ?: return false
        worker.removeCallbacks(poll)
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
                if (active.release() != CaptureRelease.CONFIRMED) released = false
            } catch (error: Throwable) { record(error) }
        }
        if (callbackRegistered) {
            try { backend.unregisterDevices() }
            catch (error: Throwable) { record(error) }
            callbackRegistered = false
        }
        if (communicationListenerRegistered) {
            try { backend.unregisterCommunication() }
            catch (error: Throwable) { record(error) }
            communicationListenerRegistered = false
        }
        if (headset != null) {
            try { backend.clearOutput() } catch (error: Throwable) { record(error) }
        }
        previousMode?.let {
            try { backend.setMode(it) } catch (error: Throwable) { record(error) }
        }
        if (focusRequested) {
            try { if (!backend.abandonFocus()) released = false }
            catch (error: Throwable) { record(error) }
        }
        wakeLock?.let {
            try { if (it.isHeld()) it.release() } catch (error: Throwable) { record(error) }
        }
        wakeLock = null
        previousMode = null
        focusRequested = false
        headset = null
        samples.fill(0)
        val completed = ownership.completeCleanup(ownerToken, released)
        fatal?.let { throw it }
        return completed
    }

    /** Idempotent and scoped: repeated onDestroy cleanup never changes a prior result. */
    fun acknowledgeCaptureCleanup(success: Boolean) {
        state.acknowledgeCaptureCleanup(owner, success, coordinator)
    }

    fun cleanupAndAcknowledge(): Boolean {
        checkWorker()
        var released = false
        var failure: Throwable? = null
        try {
            released = cleanup()
        } catch (error: Throwable) {
            failure = error
        }
        try {
            // An unconfirmed cleanup must still settle the addressed capture ledger as failed.
            acknowledgeCaptureCleanup(failure == null && (!state.captureResourcesAcquired || released))
        } catch (error: Throwable) {
            val primary = failure
            if (primary == null) failure = error else if (primary !== error) primary.addSuppressed(error)
        }
        failure?.let { throw it }
        return released
    }

    fun finishVoiceCapture() {
        checkWorker()
        val dictation = state.voice ?: return
        if (dictation.snapshot.phase in setOf(DictationPhase.FAILED, DictationPhase.CANCELLED)) {
            finish("Диктовка остановлена")
            return
        }
        if (dictation.snapshot.phase != DictationPhase.WAITING_FOR_RELEASE) return
        val released = cleanupAndAcknowledge()
        session.stop()
        val pcm = dictation.captureReleased(dictation.token, released)
        host.publish(AudioDiagnosticService.Snapshot(if (released) "Остановлено" else "Ошибка освобождения аудио"))
        if (pcm != null) {
            state.handedOff = true
            coordinator.decode(context, dictation, pcm)
        } else coordinator.discard(dictation)
        phaseFinished()
    }

    fun finish(message: String) {
        checkWorker()
        if (state.destroyed) return
        revokeMode()
        state.voice?.let {
            if (it.snapshot.phase !in setOf(DictationPhase.FAILED, DictationPhase.CANCELLED)) {
                it.fail(it.token, DictationError.CAPTURE_ERROR)
            }
            coordinator.discard(it)
        }
        session.fail(message)
        cleanupAndAcknowledge()
        host.publish(AudioDiagnosticService.Snapshot(message))
        phaseFinished()
    }

    fun stopSessionAndPublishStoppedIfRunning() {
        checkWorker()
        session.stop()
        if (host.snapshotRunning()) host.publish(AudioDiagnosticService.Snapshot("Остановлено"))
    }

    fun clearSamples() {
        if (owner != null) checkWorker()
        samples.fill(0)
    }
}
