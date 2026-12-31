package com.samantha.assistant

import android.content.Context
import android.os.Handler
import android.os.SystemClock
import com.samantha.core.AudioKind
import com.samantha.core.AudioSession
import com.samantha.core.CapturedPcm
import com.samantha.core.DictationError
import com.samantha.core.DictationPhase
import com.samantha.core.DictationSession
import com.samantha.core.RouteSelection
import java.util.IdentityHashMap

/** Same-host command capture. Reservation is inert; the actual shared audio lane owns effects. */
internal class AndroidServiceVoiceCaptureAdapter(
    private val context: Context,
    private val backend: CaptureBackendFactory,
    private val factory: DictationObservedDecoderFactory,
    private val supervisor: DictationNativeSupervisor,
    private val worker: Handler,
    private val observer: ServiceVoicePhaseObserver,
) : ServiceVoiceCaptureAdapter {
    private class Phase(
        val registration: ServiceVoiceRegistration,
        val mode: ServiceVoiceCapture,
        val selection: RouteSelection,
        val access: ServiceVoiceCaptureAccess,
        val host: ServiceVoiceServiceHost,
    ) {
        var reservation: DictationServiceReservation? = null
        var outcome: DictationServiceOutcome? = null
        var delivering = false
        var taken = false
        var terminalKnown = false
        var started = false
        @Volatile var retired = false
        @Volatile var captureFinished = false
        val state = CaptureState()
        var delegate: CaptureDelegate? = null
        var modeBinding: ModeBinding? = null
        var timer: Runnable? = null
    }
    private val phases = IdentityHashMap<ServiceVoiceRegistration, Phase>()
    private var current: Phase? = null
    private val coordinator = object : CaptureCoordinator {
        override fun find(token: Long) = DictationCoordinator.find(token)
        override fun reject(token: Long, error: DictationError) = DictationCoordinator.reject(token, error)
        override fun discard(session: DictationSession) = DictationCoordinator.discard(session)
        override fun captureCleanupComplete(token: Long, owner: Long, success: Boolean) =
            DictationCoordinator.captureCleanupComplete(token, owner, success)
        override fun decode(context: Context, session: DictationSession, pcm: CapturedPcm) =
            DictationCoordinator.decode(context, session, pcm, factory, supervisor)
    }

    override fun reserve(registration: ServiceVoiceRegistration, mode: ServiceVoiceCapture,
        selection: RouteSelection, access: ServiceVoiceCaptureAccess,
        host: ServiceVoiceServiceHost): DictationServiceReservation? {
        val phase = synchronized(this) {
            if (current != null || phases.containsKey(registration)) return null
            Phase(registration, mode, selection, access, host).also {
                phases[registration] = it
                current = it
            }
        }
        try {
            val reservation = DictationCoordinator.reserveForService { outcome -> settled(phase, outcome) }
            if (reservation == null) {
                synchronized(this) { phases.remove(registration); if (current === phase) current = null }
                return null
            }
            val retired = synchronized(this) {
                phase.reservation = reservation
                phase.state.voice = reservation.session
                phase.retired
            }
            if (retired) { DictationCoordinator.cancel(reservation.session); return null }
            // No decode can begin before start. Preserve any original early event without issuing text.
            val pending = synchronized(this) { phase.outcome }
            if (pending != null) deliver(phase, pending)
            return reservation
        } catch (failure: Throwable) {
            synchronized(this) { phase.retired = true; if (current === phase) current = null }
            phase.reservation?.let { reservation ->
                try { DictationCoordinator.cancel(reservation.session) }
                catch (secondary: Throwable) { retain(failure, secondary) }
            }
            throw failure
        }
    }

    override fun start(registration: ServiceVoiceRegistration) {
        val phase = synchronized(this) {
            val value = phases[registration] ?: return
            if (current !== value || value.retired || value.started || value.reservation == null) return
            value.started = true
            value
        }
        val reservation = checkNotNull(phase.reservation)
        try {
            if (!permitted(phase, reservation.session, reservation.owner) || !phase.host.permissionsGranted()) {
                stop(registration)
                return
            }
            // Read the real host even for the explicitly consented locked branch.
            phase.host.locked()
            if (!DictationCoordinator.captureEnqueued(reservation.session, reservation.owner)) {
                stop(registration)
                return
            }
            phase.state.captureQueued = true
            if (!worker.post { beginCapture(phase, reservation) }) {
                phase.state.acknowledgeCaptureCleanup(reservation.owner, true, coordinator)
                stop(registration)
            }
        } catch (failure: Throwable) {
            try { stop(registration) } catch (secondary: Throwable) { retain(failure, secondary) }
            throw failure
        }
    }

    private fun beginCapture(phase: Phase, reservation: DictationServiceReservation) {
        try {
            if (!permitted(phase, reservation.session, reservation.owner) || !phase.host.permissionsGranted()) {
                phase.state.acknowledgeCaptureCleanup(reservation.owner, true, coordinator)
                stop(phase.registration)
                return
            }
            phase.host.locked()
            if (!AudioRuntime.ownership.acquire(reservation.owner, AudioKind.DICTATION)) {
                phase.state.acknowledgeCaptureCleanup(reservation.owner, true, coordinator)
                stop(phase.registration)
                return
            }
            phase.state.captureResourcesAcquired = true
            val binding = Binding(phase)
            val modeBinding = ModeBinding(phase, reservation)
            synchronized(this) { phase.modeBinding = modeBinding }
            val delegate = CaptureDelegate(context, worker, backend, reservation.owner,
                AudioCaptureOwnership(AudioRuntime.ownership), AudioSession(modeBinding.clock),
                phase.state, coordinator, phase.host, binding, modeBinding)
            synchronized(this) { phase.delegate = delegate }
            if (!permitted(phase, reservation.session, reservation.owner)) {
                delegate.finish("Диктовка отменена")
                return
            }
            delegate.start(phase.selection.output.id)
            if (phase.mode != ServiceVoiceCapture.COMMAND && !phase.captureFinished) armConfirmation(phase)
        } catch (failure: Throwable) {
            try {
                val delegate = phase.delegate
                if (delegate != null) delegate.cleanupAndAcknowledge()
                else {
                    if (phase.state.captureResourcesAcquired) AudioRuntime.ownership.completeCleanup(reservation.owner, false)
                    phase.state.acknowledgeCaptureCleanup(reservation.owner,
                        !phase.state.captureResourcesAcquired, coordinator)
                }
            } catch (secondary: Throwable) { retain(failure, secondary) }
            try { stop(phase.registration) } catch (secondary: Throwable) { retain(failure, secondary) }
            throw failure
        }
    }

    private class ModeBinding(
        private val phase: Phase,
        override val reservation: DictationServiceReservation,
    ) : ServiceVoiceCaptureModeBinding {
        override val registration get() = phase.registration
        override val selection get() = phase.selection
        override val clock: () -> Long = SystemClock::elapsedRealtime
    }

    override fun readMode(registration: ServiceVoiceRegistration): ServiceVoiceCaptureModeObservation? {
        val retained = synchronized(this) {
            val phase = phases[registration] ?: return null
            val reservation = phase.reservation ?: return null
            val delegate = phase.delegate ?: return null
            val binding = phase.modeBinding ?: return null
            if (current !== phase || phase.retired || phase.captureFinished ||
                binding.reservation !== reservation || phase.state.voice !== reservation.session) return null
            Triple(phase, delegate, binding)
        }
        val (phase, delegate, binding) = retained
        val view = delegate.readServiceMode() ?: return null
        return synchronized(this) {
            val latest = delegate.readServiceMode()
            if (latest == null || latest.resource !== view.resource || (!view.lost && latest.lost) ||
                phases[registration] !== phase || current !== phase || phase.retired || phase.captureFinished ||
                phase.delegate !== delegate || phase.modeBinding !== binding || phase.reservation !== binding.reservation ||
                view.registration !== registration || view.reservation !== binding.reservation ||
                view.selection !== phase.selection || view.owner != binding.reservation.owner) null else view
        }
    }

    private inner class Binding(private val phase: Phase) : ServiceVoiceCaptureBinding {
        override fun permits(session: DictationSession, owner: Long) = permitted(phase, session, owner)
        override fun phaseFinished(session: DictationSession, owner: Long) {
            val reservation = phase.reservation ?: return
            if (reservation.session !== session || reservation.owner != owner) return
            phase.captureFinished = true
            phase.timer?.let { worker.removeCallbacks(it) }
            if (!phase.state.handedOff) {
                synchronized(this@AndroidServiceVoiceCaptureAdapter) {
                    phase.retired = true
                    if (current === phase) current = null
                }
                observer.interrupted(phase.registration, ServiceVoiceStop.ADMISSION)
            }
        }
    }

    private fun permitted(phase: Phase, session: DictationSession, owner: Long): Boolean {
        val bound = synchronized(this) {
            val reservation = phase.reservation
            phases[phase.registration] === phase && current === phase && !phase.retired &&
                reservation != null && reservation.session === session && reservation.owner == owner
        }
        if (!bound || !phase.access.permits(session, owner) || DictationCoordinator.find(session.token) !== session) return false
        if (phase.mode != ServiceVoiceCapture.COMMAND) {
            val start = session.captureStartedAtMs
            if (start != null) {
                val deadline = try { Math.addExact(start, 5_000L) } catch (_: ArithmeticException) { return false }
                val now = SystemClock.elapsedRealtime()
                if (now < start || now >= deadline) return false
            }
        }
        return true
    }

    private fun armConfirmation(phase: Phase) {
        val timer = object : Runnable {
            override fun run() {
                val reservation = phase.reservation ?: return
                if (phase.retired || phase.captureFinished) return
                val session = reservation.session
                if (!phase.access.permits(session, reservation.owner) || DictationCoordinator.find(session.token) !== session) {
                    stop(phase.registration)
                    return
                }
                val start = session.captureStartedAtMs
                if (start == null) {
                    if (session.snapshot.phase == DictationPhase.CONNECTING && !worker.postDelayed(this, 50)) {
                        stop(phase.registration)
                    }
                    return
                }
                val deadline = try { Math.addExact(start, 5_000L) }
                catch (failure: ArithmeticException) { stop(phase.registration); return }
                val now = SystemClock.elapsedRealtime()
                if (now < start) { stop(phase.registration); return }
                if (now >= deadline) {
                    session.finishCapture(session.token)
                    phase.delegate?.finishVoiceCapture()
                } else if (!worker.postDelayed(this, deadline - now)) stop(phase.registration)
            }
        }
        phase.timer = timer
        if (!worker.post(timer)) stop(phase.registration)
    }

    private fun settled(phase: Phase, outcome: DictationServiceOutcome) {
        val attached = synchronized(this) {
            if (phases[phase.registration] !== phase || phase.outcome != null) return
            phase.outcome = outcome
            phase.reservation != null
        }
        if (attached) deliver(phase, outcome)
    }

    private fun deliver(phase: Phase, outcome: DictationServiceOutcome) {
        synchronized(this) {
            if (phases[phase.registration] !== phase || phase.outcome !== outcome || phase.delivering || phase.taken) return
            phase.delivering = true
        }
        try { observer.dictationSettled(phase.registration, outcome) }
        finally {
            synchronized(this) {
                phase.delivering = false
                phase.outcome = null
                phase.retired = true
                if (current === phase) current = null
                // UNKNOWN retains its exact resource association; only an actual owner-issued
                // known settlement observed by takeOutcome retires this phase's references.
                if (phase.terminalKnown) phases.remove(phase.registration)
            }
        }
    }

    override fun takeOutcome(registration: ServiceVoiceRegistration,
        outcome: DictationServiceOutcome): DictationServiceResult? {
        val phase = synchronized(this) {
            val value = phases[registration] ?: return null
            if (value.outcome !== outcome || !value.delivering || value.taken) return null
            value
        }
        val reservation = phase.reservation ?: return null
        val result = DictationCoordinator.takeServiceOutcome(outcome, reservation.session) ?: return null
        synchronized(this) {
            phase.taken = true
            phase.terminalKnown = result.cleanup == DictationServiceCleanup.KNOWN
        }
        return if (phase.retired && result.proposal != null) null else result
    }

    override fun stop(registration: ServiceVoiceRegistration) {
        val phase = synchronized(this) {
            val value = phases[registration] ?: return
            value.retired = true
            if (current === value) current = null
            value
        }
        val reservation = phase.reservation ?: return
        var failure: Throwable? = null
        try { DictationCoordinator.cancel(reservation.session) } catch (error: Throwable) { failure = error }
        val posted = try { worker.post {
            phase.timer?.let { worker.removeCallbacks(it) }
            val delegate = phase.delegate
            if (delegate != null && !phase.captureFinished) delegate.finish("Диктовка отменена")
            else if (!phase.state.captureResourcesAcquired) {
                phase.state.acknowledgeCaptureCleanup(reservation.owner, true, coordinator)
            }
        } } catch (error: Throwable) { failure = retain(failure, error); false }
        if (!posted) {
            try {
                if (phase.state.captureResourcesAcquired) AudioRuntime.ownership.completeCleanup(reservation.owner, false)
                phase.state.acknowledgeCaptureCleanup(reservation.owner, !phase.state.captureResourcesAcquired, coordinator)
            } catch (error: Throwable) { failure = retain(failure, error) }
        }
        failure?.let { throw it }
    }

    private fun retain(primary: Throwable?, secondary: Throwable): Throwable {
        if (primary == null) return secondary
        if (primary !== secondary) try { primary.addSuppressed(secondary) } catch (_: Throwable) { }
        return primary
    }
}
