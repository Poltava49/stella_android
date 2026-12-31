package com.samantha.assistant

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import com.samantha.core.AudioSession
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
                if (dictation != null && (!capturePermitted(dictation) ||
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
                val count = operation { active.read(samples, 0, samples.size) }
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
                // Access can change while a non-blocking read or route observation is in flight.
                if (dictation != null && (!capturePermitted(dictation) ||
                        !host.permissionsGranted() || coordinator.find(dictation.token) !== dictation)) {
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
    private fun <T> operation(action: () -> T): T {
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
            headset = available.first { it.id == deviceId }
            host.publish(AudioDiagnosticService.Snapshot("Подключение микрофона гарнитуры…", true))
            operation { wakeLock = host.newWakeLock() }
            operation { checkNotNull(wakeLock).acquire(610_000L) }
            operation { previousMode = backend.mode() }
            operation { backend.setMode(AudioManager.MODE_IN_COMMUNICATION) }
            if (!operation {
                    focusRequested = true
                    backend.requestFocus { change ->
                        checkWorker()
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
                    if (!state.destroyed && owner?.let { ownership.canExecute(it) } == true &&
                        removed.any { it == headset?.id }) finish("Гарнитура отключена")
                }
            }
            operation {
                communicationListenerRegistered = true
                backend.registerCommunication { device ->
                    checkWorker()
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
