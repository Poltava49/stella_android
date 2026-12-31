package com.samantha.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.samantha.core.CapturedPcm
import com.samantha.core.DictationError
import com.samantha.core.DictationPhase
import com.samantha.core.DictationProposal
import com.samantha.core.DictationSession
import com.samantha.core.TranscriptLimitException
import com.samantha.core.PublicationReceipt
import com.samantha.core.UseAttempt
import com.samantha.core.UseCompletion
import com.samantha.core.OwnerAllocation
import com.samantha.core.InferenceKind
import com.samantha.core.InferenceLease
import com.samantha.core.InferenceOwnership
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

internal sealed interface DictationServiceReservation {
    val session: DictationSession
    val owner: Long
}
internal enum class DictationServiceCleanup { KNOWN, UNKNOWN }
internal sealed interface DictationServiceResult {
    val proposal: DictationProposal?
    val completion: UseCompletion?
    val cleanup: DictationServiceCleanup
}

/** Reserves the whole pipeline before capture; only its worker owns native objects. */
internal object DictationCoordinator {
    private val tokens = AtomicLong()
    private val worker = Executors.newSingleThreadExecutor()
    internal val SHARED_WORKER: java.util.concurrent.Executor get() = worker
    private val main = Handler(Looper.getMainLooper())
    private var current: DictationSession? = null
    private var nativeBusy = false
    private class Admission(val gate: InferenceOwnership, val lease: InferenceLease, val publication: PublicationReceipt) {
        var captureFailed = false
        var captureAck: PendingCapture? = null
        var releasing = false
    }
    private val publications = java.util.IdentityHashMap<DictationSession, Admission>()
    // Deferred runnables retain only this clearable holder, never an immutable proposal.
    private class ProposalDelivery(var proposal: DictationProposal?,
        var callback: ((DictationSession, DictationProposal) -> Unit)?,
        val service: ServiceOutcome? = null) {
        fun clear() { proposal = null; callback = null; service?.clear() }
    }
    private val deliveries = java.util.IdentityHashMap<DictationSession, ProposalDelivery>()
    private class ServiceReservation(override val session: DictationSession,
        override val owner: Long) : DictationServiceReservation
    private class ServiceResult(var content: DictationProposal?,
        override val completion: UseCompletion?, var actualCleanup: DictationServiceCleanup) : DictationServiceResult {
        override val cleanup: DictationServiceCleanup get() = actualCleanup
        override val proposal: DictationProposal? get() = content
    }
    private class ServiceAdmission(val session: DictationSession, val held: Admission,
        val receiver: (DictationServiceOutcome) -> Unit)
    private class ServiceOutcome(val session: DictationSession, val held: Admission,
        val operation: NativeOperation?, val settlement: DictationUseSettlement?,
        val result: ServiceResult, var receiver: ((DictationServiceOutcome) -> Unit)?) : DictationServiceOutcome {
        var active = false
        var consumed = false
        fun clear() { active = false; result.content = null; receiver = null }
    }
    private val serviceAdmissions = java.util.IdentityHashMap<Admission, ServiceAdmission>()
    private val serviceReceivers = java.util.IdentityHashMap<DictationSession, (DictationServiceOutcome) -> Unit>()
    private val serviceOutcomes = java.util.IdentityHashMap<DictationSession, ServiceOutcome>()

    fun reserveForService(onOutcome: (DictationServiceOutcome) -> Unit): DictationServiceReservation? {
        val session = reserveOwned(null, null, null, onOutcome) ?: return null
        try {
            val allocated = AudioRuntime.nextOwner() as? OwnerAllocation.Granted
            if (allocated == null) { cancel(session); return null }
            return synchronized(this) {
                if (current !== session || serviceReceivers[session] !== onOutcome) null
                else { owner = allocated.owner; ServiceReservation(session, allocated.owner) }
            } ?: run { cancel(session); null }
        } catch (failure: Throwable) {
            try { cancel(session) } catch (secondary: Throwable) { retain(failure, secondary) }
            throw failure
        }
    }

    @Synchronized
    fun takeServiceOutcome(outcome: DictationServiceOutcome, session: DictationSession): DictationServiceResult? {
        val actual = outcome as? ServiceOutcome ?: return null
        if (serviceOutcomes[session] !== actual || actual.session !== session ||
            !actual.active || actual.consumed) return null
        if (actual.result.proposal != null && (actual.operation == null || actual.operation.binding.fence.revoked ||
                !session.canPresent(session.token) || actual.result.completion != UseCompletion.CURRENT ||
                actual.result.cleanup != DictationServiceCleanup.KNOWN)) return null
        actual.consumed = true
        return actual.result
    }

    private fun notifyService(outcome: ServiceOutcome) {
        val session = outcome.session
        val receiver = synchronized(this) {
            if (serviceOutcomes[session] !== outcome) null
            else outcome.receiver?.also { outcome.active = true }
        }
        try { receiver?.invoke(outcome) }
        finally { synchronized(this) { outcome.active = false } }
    }

    private fun clearService(session: DictationSession, outcome: ServiceOutcome?) {
        synchronized(this) {
            outcome?.clear()
            if (outcome != null && serviceOutcomes[session] === outcome) serviceOutcomes.remove(session)
        }
    }

    private class PendingCapture(val session: DictationSession, val owner: Long, val admission: Admission)
    private var admission: Admission? = null
    private var capturePending: PendingCapture? = null
    private var reserving = false
    private class NativeOperation(
        val binding: DictationNativeBinding,
        val supervisor: DictationNativeSupervisor,
        val held: Admission,
        val pcm: CapturedPcm,
        val captureKnown: Boolean,
        val observed: Boolean,
    ) {
        var registration: DictationNativeRegistration? = null
        var attempt: UseAttempt? = null
        var workerStarted = false
        var finished = false
        var useSettlementFailure: Throwable? = null
    }
    private var nativeOperation: NativeOperation? = null
    private val control = Executors.newSingleThreadScheduledExecutor()
    private val productionSupervisor = DictationNativeSupervisor(control, SystemClock::elapsedRealtime)
    private val productionFactory = DictationObservedDecoderFactory { port ->
        TinyAsrDictationDecoder(TinyAsrNativeBridge(), { context, cancelled ->
            TinyAsrModelAssets(context.applicationContext).prepare(cancelled)
        }, port)
    }
    /** Wiring reads return the existing process-owned objects; no new pool or authority. */
    internal val serviceObservedFactory: DictationObservedDecoderFactory get() = productionFactory
    internal val serviceNativeSupervisor: DictationNativeSupervisor get() = productionSupervisor

    internal fun interface Decoder {
        fun recognize(context: Context, pcm: CapturedPcm, cancelled: () -> Boolean): String
    }
    // Callable standalone compatibility seam. An arbitrary replacement has no native proof.
    private val productionDecoder = Decoder { context, pcm, cancelled ->
        TinyAsrDictationDecoder(TinyAsrNativeBridge()).recognize(context.applicationContext, pcm, cancelled)
    }
    @Volatile internal var decoder: Decoder = productionDecoder
    private var owner: Long? = null
    private var candidate: DictationSession? = null
    private var candidateOwner: Long? = null
    private var listener: ((DictationSession, DictationProposal) -> Unit)? = null
    private var observedSession: DictationSession? = null
    private var observedContext: VoiceAdmissionTraceContext? = null
    private var observedHost: Int? = null
    private fun bindObservation(session: DictationSession, context: VoiceAdmissionTraceContext?, host: Int?) {
        observedSession = if (context == null) null else session
        observedContext = context
        observedHost = host
    }
    private fun clearObservation(session: DictationSession) {
        if (observedSession !== session) return
        observedSession = null; observedContext = null; observedHost = null
    }
    private fun observeCancellation(session: DictationSession, reason: VoiceAdmissionReason) {
        if (observedSession !== session) return
        VoiceAdmissionTrace.mark(observedContext, VoiceAdmissionEvent.CANCEL, VoiceAdmissionOrigin.DICTATION,
            stage = VoiceAdmissionStage.ENTER, reason = reason, host = observedHost,
            current = true, cancelled = true)
    }

    fun reserve(observation: VoiceAdmissionTraceContext? = VoiceAdmissionTrace.capture(), traceHost: Int? = null,
        onProposal: (DictationSession, DictationProposal) -> Unit): DictationSession? =
        reserveOwned(observation, traceHost, onProposal, null)

    private fun reserveOwned(observation: VoiceAdmissionTraceContext?, traceHost: Int?,
        onProposal: ((DictationSession, DictationProposal) -> Unit)?,
        onOutcome: ((DictationServiceOutcome) -> Unit)?): DictationSession? {
        val allowed = synchronized(this) {
            if (reserving || current != null || nativeBusy || capturePending != null || admission != null) false
            else { reserving = true; true }
        }
        if (!allowed) return null
        var held: Admission? = null
        try {
            val gate = InferenceRuntime.ownership
            val lease = gate.acquire(InferenceKind.DICTATION) ?: return null
            val publication = try { gate.publication(lease) }
                catch (failure: Throwable) { gate.complete(lease, true); throw failure }
            if (publication == null) { gate.complete(lease, true); return null }
            held = Admission(gate, lease, publication)
            val previous = synchronized(this) { candidate }
            if (previous != null) {
                val changed = previous.cancel(previous.token)
                discard(previous, if (changed) VoiceAdmissionReason.BEGIN_CAPTURE else null)
            }
            val session = DictationSession(tokens.incrementAndGet(), SystemClock::elapsedRealtime)
            synchronized(this) {
                // Allocate the map entry before publishing current/admission.
                publications[session] = checkNotNull(held)
                admission = held
                current = session
                owner = null
                candidate = null
                candidateOwner = null
                bindObservation(session, observation, traceHost)
                listener = onProposal
                if (onOutcome != null) {
                    serviceReceivers[session] = onOutcome
                    serviceAdmissions[checkNotNull(held)] = ServiceAdmission(session, checkNotNull(held), onOutcome)
                }
            }
            held = null // The published admission owns completion now.
            return session
        } catch (_: OutOfMemoryError) { return null }
        finally {
            try {
                held?.let { unused ->
                    try { unused.gate.authority.revokePublication(unused.publication) }
                    finally {
                        try { unused.gate.authority.closePublication(unused.publication) }
                        finally { unused.gate.complete(unused.lease, true) }
                    }
                }
            } finally { synchronized(this) { reserving = false } }
        }
    }

    @Synchronized
    fun isBusy(): Boolean = reserving || current != null || nativeBusy || capturePending != null || admission != null

    @Synchronized
    fun find(token: Long): DictationSession? = current?.takeIf {
        it.token == token && it.snapshot.phase !in terminal
    }

    private fun observeStop(session: DictationSession) {
        val op = synchronized(this) {
            nativeOperation?.takeIf { it.binding.session === session && !it.finished }
        } ?: return
        op.supervisor.observePendingStop(op.binding, DictationNativeStop.CANCEL)
    }

    fun discard(session: DictationSession, traceReason: VoiceAdmissionReason? = null) {
        var failure: Throwable? = null
        try { observeStop(session) } catch (error: Throwable) { failure = error }
        val effects = synchronized(this) {
            val serviceOutcome = serviceOutcomes[session]
            if (serviceOutcome?.result?.proposal != null) {
                serviceOutcomes.remove(session)
                serviceOutcome.clear()
            }
            // Repeated Stop revokes text, but cannot erase an already issued cleanup-only ACK.
            deliveries.remove(session)?.clear()
            val held = publications.remove(session)
            val op = nativeOperation?.takeIf { it.binding.session === session }
            if (traceReason != null) observeCancellation(session, traceReason)
            if (candidate === session) {
                candidate = null; candidateOwner = null; clearObservation(session)
            }
            if (current === session) {
                listener = null
                if (!nativeBusy) { current = null; owner = null; clearObservation(session) }
            }
            held to op
        }
        // Original fact/anchor adoption precedes potentially blocking publication callbacks.
        effects.second?.let { op ->
            val registration = synchronized(this) { op.registration }
            if (registration != null) try { op.supervisor.stop(registration, DictationNativeStop.CANCEL) }
            catch (error: Throwable) { failure = retain(failure, error) }
        }
        effects.first?.let { held ->
            try { held.gate.authority.revokePublication(held.publication) }
            catch (error: Throwable) { failure = retain(failure, error) }
            try { held.gate.authority.closePublication(held.publication) }
            catch (error: Throwable) { failure = retain(failure, error) }
        }
        try { releaseIfSettled() } catch (error: Throwable) { failure = retain(failure, error) }
        failure?.let { throw it }
    }

    @Synchronized
    fun associateOwner(session: DictationSession, ownerToken: Long) {
        if (current === session) owner = ownerToken
    }

    /** Register before posting capture. A cancelled session must never create a queued job. */
    @Synchronized
    fun captureEnqueued(session: DictationSession, ownerToken: Long): Boolean {
        val held = admission ?: return false
        if (current !== session || session.snapshot.phase in terminal || capturePending != null) return false
        capturePending = PendingCapture(session, ownerToken, held)
        return true
    }

    /** Transfer the exact successful ACK before removing the pending capture record. */
    fun captureCleanupComplete(token: Long, ownerToken: Long, success: Boolean): Boolean {
        synchronized(this) {
            val pending = capturePending ?: return false
            if (pending.session.token != token || pending.owner != ownerToken) return false
            pending.admission.captureFailed = pending.admission.captureFailed || !success
            if (success) pending.admission.captureAck = pending
            capturePending = null
        }
        releaseIfSettled()
        return true
    }

    /** Admission remains occupied until all external completion effects return. */
    private fun releaseIfSettled() {
        val held = synchronized(this) {
            if (current != null || nativeBusy || capturePending != null || nativeOperation != null) return
            val value = admission ?: return
            if (value.releasing) return
            value.releasing = true
            value
        }
        var failure: Throwable? = null
        var completed = false
        try {
            if (held.captureFailed) try { quarantine(held) } catch (error: Throwable) { failure = error }
            try { completed = held.gate.complete(held.lease, !held.captureFailed) }
            catch (error: Throwable) { failure = retain(failure, error) }
        } finally { synchronized(this) { if (admission === held) admission = null } }
        // No NativeOperation can exist at this boundary. Actual capture ACK/absence and the
        // actual inference completion decide the cleanup-only observation, never a caller flag.
        try { settledBeforeDecode(held, completed && !held.captureFailed && failure == null) }
        catch (error: Throwable) { failure = retain(failure, error) }
        failure?.let { throw it }
    }

    private fun settledBeforeDecode(held: Admission, known: Boolean) {
        val outcome = synchronized(this) {
            val actual = serviceAdmissions.remove(held) ?: return
            if (serviceReceivers[actual.session] !== actual.receiver) return
            serviceReceivers.remove(actual.session)
            ServiceOutcome(actual.session, held, null, null,
                ServiceResult(null, null, if (known) DictationServiceCleanup.KNOWN else DictationServiceCleanup.UNKNOWN),
                actual.receiver).also { serviceOutcomes[actual.session] = it }
        }
        try {
            val posted = main.post {
                RuntimePublicationLane.deliver(held.gate.authority, null,
                    { notifyService(outcome) }, { clearService(outcome.session, outcome) })
            }
            if (!posted) clearService(outcome.session, outcome)
        } catch (failure: Throwable) {
            clearService(outcome.session, outcome)
            throw failure
        }
    }

    @Synchronized
    internal fun matchesPendingNativeOperation(binding: DictationNativeBinding,
        supervisor: DictationNativeSupervisor): Boolean {
        val op = nativeOperation ?: return false
        return op.binding === binding && op.supervisor === supervisor && !op.finished &&
            admission === op.held && current === binding.session && owner == binding.owner &&
            binding.token == binding.session.token && binding.gate === op.held.gate &&
            binding.lease === op.held.lease && binding.publication === op.held.publication
    }

    @Synchronized
    internal fun matchesNativeOperation(registration: DictationNativeRegistration, attempt: UseAttempt?): Boolean {
        val op = nativeOperation ?: return false
        val b = op.binding
        if (registration.issuer !== op.supervisor || registration.binding !== b ||
            (op.registration != null && op.registration !== registration) || op.finished ||
            admission !== op.held || current !== b.session || owner != b.owner || b.session.token != b.token ||
            b.gate !== op.held.gate || b.lease !== op.held.lease || b.publication !== op.held.publication) return false
        return attempt == null || op.attempt === attempt
    }

    @Synchronized
    internal fun nativeCaptureCleanupKnown(registration: DictationNativeRegistration): Boolean {
        val op = nativeOperation ?: return false
        return matchesNativeOperation(registration, null) && op.captureKnown &&
            capturePending == null && !op.held.captureFailed
    }

    internal fun revokeNativeOperation(registration: DictationNativeRegistration, reason: DictationNativeStop) {
        val session = synchronized(this) {
            if (!matchesNativeOperation(registration, null)) return
            val op = checkNotNull(nativeOperation)
            op.binding.fence.revoke()
            val target = op.binding.session
            deliveries.remove(target)?.clear()
            if (current === target) listener = null
            if (candidate === target) { candidate = null; candidateOwner = null }
            target
        }
        // Never re-enter supervisor.stop from its callback; session effects are outside our monitor.
        if (reason == DictationNativeStop.TIMEOUT) session.fail(session.token, DictationError.DECODE_TIMEOUT)
        else session.cancel(session.token)
    }

    fun cancelActive(traceReason: VoiceAdmissionReason = VoiceAdmissionReason.EXTERNAL_CANCEL) {
        val sessions = synchronized(this) {
            listOfNotNull(current, candidate, capturePending?.session).distinct()
        }
        sessions.forEach { cancel(it, traceReason) }
    }

    /** Immutable notification capabilities remain cancellable after capture has released its lease. */
    fun cancelOwner(ownerToken: Long, token: Long) {
        val target = synchronized(this) {
            current?.takeIf { it.token == token && owner == ownerToken }
                ?: candidate?.takeIf { it.token == token && candidateOwner == ownerToken }
        } ?: return
        cancel(target)
    }

    fun cancel(session: DictationSession, traceReason: VoiceAdmissionReason = VoiceAdmissionReason.EXTERNAL_CANCEL) {
        var failure: Throwable? = null
        try { observeStop(session) } catch (error: Throwable) { failure = error }
        var changed = false
        try { changed = session.cancel(session.token) } catch (error: Throwable) { failure = retain(failure, error) }
        try { discard(session, if (changed) traceReason else null) }
        catch (error: Throwable) { failure = retain(failure, error) }
        try { AudioDiagnosticService.cancelDictation(session.token) }
        catch (error: Throwable) { failure = retain(failure, error) }
        failure?.let { throw it }
    }

    fun reject(token: Long, error: DictationError) {
        val session = synchronized(this) { current?.takeIf { it.token == token } } ?: return
        var failure: Throwable? = null
        try { observeStop(session) } catch (caught: Throwable) { failure = caught }
        try { session.fail(token, error) } catch (caught: Throwable) { failure = retain(failure, caught) }
        try { discard(session) } catch (caught: Throwable) { failure = retain(failure, caught) }
        failure?.let { throw it }
    }

    fun decode(context: Context, session: DictationSession, pcm: CapturedPcm) {
        val selected = decoder
        if (selected === productionDecoder) decode(context, session, pcm, productionFactory, productionSupervisor)
        else if (selected is DictationObservedDecoderFactory) {
            // Factory routing is not resource proof; actual port observations/settlement still decide.
            decode(context, session, pcm, selected, productionSupervisor)
        } else {
            // Preserve the callable legacy invocation but never infer resource absence from its String.
            decodeOwned(context, session, pcm, DictationObservedDecoderFactory { selected }, productionSupervisor, false)
        }
    }

    fun decode(context: Context, session: DictationSession, pcm: CapturedPcm,
        factory: DictationObservedDecoderFactory, supervisor: DictationNativeSupervisor) {
        decodeOwned(context, session, pcm, factory, supervisor, true)
    }

    private fun decodeOwned(context: Context, session: DictationSession, pcm: CapturedPcm,
        factory: DictationObservedDecoderFactory, supervisor: DictationNativeSupervisor, observed: Boolean) {
        val op = try {
            synchronized(this) {
                val held = publications[session]
                val deadline = session.decodeDeadlineMillis
                if (current !== session || nativeBusy || nativeOperation != null ||
                    session.snapshot.phase != DictationPhase.DECODING || held == null ||
                    held !== admission || deadline == null) null
                else {
                    val associatedOwner = owner
                    val ack = held.captureAck
                    val captureKnown = session.matchesCaptureRelease(pcm) && !held.captureFailed &&
                        capturePending == null && (associatedOwner == null || (ack?.session === session && ack.owner == associatedOwner))
                    val binding = DictationNativeBinding(session, session.token, associatedOwner,
                        held.gate, held.lease, held.publication, DictationNativeFence(), factory, deadline)
                    NativeOperation(binding, supervisor, held, pcm, captureKnown, observed).also {
                        nativeOperation = it
                        nativeBusy = true
                    }
                }
            }
        } catch (failure: Throwable) {
            pcm.bytes.fill(0)
            session.dropCaptureReleaseReceipt(pcm)
            try { session.fail(session.token, DictationError.ENGINE_ERROR) }
            catch (secondary: Throwable) { retain(failure, secondary) }
            try { discard(session) } catch (secondary: Throwable) { retain(failure, secondary) }
            throw failure
        }
        if (op == null) {
            pcm.bytes.fill(0)
            session.dropCaptureReleaseReceipt(pcm)
            return
        }
        try {
            val registration = supervisor.register(op.binding)
            synchronized(this) { op.registration = registration }
            // Exactly one Runnable, even if Stop already revoked this pending binding.
            supervisor.dispatch(registration) { own -> runDecode(context.applicationContext, op, own) }
        } catch (failure: Throwable) {
            val needsCleanup = synchronized(this) { !op.workerStarted && !op.finished }
            if (needsCleanup) finishDecode(op, null, null, failure, noUse = true)
            if (failure is Error) throw failure
        }
    }

    private fun runDecode(context: Context, op: NativeOperation, registration: DictationNativeRegistration) {
        synchronized(this) { op.workerStarted = true }
        var text: String? = null
        var primary: Throwable? = null
        var settlement: DictationUseSettlement? = null
        try {
            val eligible = synchronized(this) {
                nativeOperation === op && current === op.binding.session &&
                    publications[op.binding.session] === op.held && !op.binding.fence.revoked
            }
            if (!eligible || !op.captureKnown || op.binding.session.snapshot.phase != DictationPhase.DECODING ||
                !op.held.gate.canExecute(op.held.lease)) throw CancellationException()
            val attempt = op.held.gate.beginUse(op.held.lease) ?: throw CancellationException()
            // Retain this actual attempt even if Stop wins before enter.
            synchronized(this) { op.attempt = attempt }
            val port = op.supervisor.enter(registration, attempt)
            val selected = op.binding.factory.create(port)
            text = op.supervisor.observeDecode(registration) {
                selected.recognize(context, op.pcm) {
                    op.binding.session.tick()
                    op.binding.fence.revoked ||
                        op.binding.session.snapshot.phase != DictationPhase.DECODING ||
                        !op.held.gate.canExecute(op.held.lease)
                }
            }
        } catch (failure: Throwable) { primary = failure }
        finally {
            op.pcm.bytes.fill(0)
            op.binding.session.dropCaptureReleaseReceipt(op.pcm)
            val attempt = synchronized(this) { op.attempt }
            if (attempt != null) {
                // A custom legacy Decoder may own unobserved handles. Its return is never proof.
                if (!op.observed) try { quarantine(op.held) }
                catch (failure: Throwable) { primary = retain(primary, failure) }
                try {
                    settlement = op.supervisor.settle(registration) { op.held.gate.finishUse(attempt) }
                    val outer = settlement?.useSettlementFailure
                    synchronized(this) { op.useSettlementFailure = outer }
                    if (outer != null) primary = retain(primary, outer)
                } catch (failure: Throwable) {
                    synchronized(this) { op.useSettlementFailure = failure }
                    primary = retain(primary, failure)
                }
            }
            finishDecode(op, text, settlement, primary, noUse = attempt == null)
        }
    }

    private fun finishDecode(op: NativeOperation, text: String?, settlement: DictationUseSettlement?,
        originalFailure: Throwable?, noUse: Boolean) {
        val session = op.binding.session
        var primary = originalFailure
        var proposal: DictationProposal? = null
        // The no-use case is a real pre-entry denial: no attempt or native invocation exists.
        var known = op.captureKnown && op.observed && (noUse || settlement?.knownCleanup == true)
        if (!known) {
            try { quarantine(op.held) } catch (failure: Throwable) { primary = retain(primary, failure) }
        }
        try {
            if (primary == null && !noUse && known && settlement?.actualCompletion == UseCompletion.CURRENT &&
                !op.binding.fence.revoked && synchronized(this) { current === session && nativeOperation === op }) {
                proposal = session.complete(session.token, checkNotNull(text))
            } else if (primary != null && primary !is CancellationException) {
                session.fail(session.token, if (primary is TranscriptLimitException)
                    DictationError.TRANSCRIPT_LIMIT else DictationError.ENGINE_ERROR)
            } else if (session.snapshot.phase == DictationPhase.DECODING) session.cancel(session.token)
        } catch (failure: Throwable) { primary = retain(primary, failure); known = false }
        // All own finally paths wipe/drop, including registration/dispatch rejection before worker entry.
        op.pcm.bytes.fill(0)
        session.dropCaptureReleaseReceipt(op.pcm)
        if (!known) {
            try { quarantine(op.held) } catch (failure: Throwable) { primary = retain(primary, failure) }
        }
        var serviceOutcome: ServiceOutcome? = null
        val delivery = synchronized(this) {
            if (nativeOperation !== op || op.finished) return
            op.finished = true
            known = known && capturePending == null && !op.held.captureFailed
            val callback = if (current === session && !op.binding.fence.revoked) listener else null
            serviceAdmissions.remove(op.held)
            val serviceReceiver = serviceReceivers.remove(session)
            val service = serviceReceiver?.let {
                ServiceOutcome(session, op.held, op, settlement, ServiceResult(null, settlement?.actualCompletion,
                    if (known) DictationServiceCleanup.KNOWN else DictationServiceCleanup.UNKNOWN), it).also { issued ->
                    serviceOutcomes[session] = issued
                    serviceOutcome = issued
                }
            }
            val value = if (known && proposal != null && (callback != null || service != null) &&
                publications[session] === op.held && session.canPresent(session.token)) {
                candidate = session
                candidateOwner = op.binding.owner
                service?.result?.content = proposal
                ProposalDelivery(proposal, callback, service).also { deliveries[session] = it }
            } else null
            if (current === session) { current = null; owner = null; listener = null }
            if (candidate !== session) clearObservation(session)
            value
        }
        // A newly pending/failing capture cannot be replaced by an earlier historical ACK.
        if (!known) try { quarantine(op.held) }
        catch (failure: Throwable) { primary = retain(primary, failure) }
        // Keep nativeOperation/nativeBusy/admission retained through complete and publication effects.
        try { op.held.gate.complete(op.held.lease, known) }
        catch (failure: Throwable) {
            primary = retain(primary, failure)
            try { quarantine(op.held) } catch (secondary: Throwable) { primary = retain(primary, secondary) }
            synchronized(this) { delivery?.clear(); serviceOutcome?.result?.content = null; serviceOutcome?.result?.actualCleanup = DictationServiceCleanup.UNKNOWN; if (candidate === session) { candidate = null; candidateOwner = null } }
        }
        try {
            if (delivery != null) {
                val posted = main.post {
                    RuntimePublicationLane.deliver(op.held.gate.authority, op.held.publication, {
                        val ready = synchronized(this) {
                            if (deliveries[session] !== delivery || op.binding.fence.revoked || !session.canPresent(session.token)) {
                                delivery.clear(); null
                            } else {
                                val content = delivery.proposal
                                val receiver = delivery.callback
                                if (content == null || receiver == null) null else receiver to content
                            }
                        }
                        if (delivery.service != null) {
                            val permitted = synchronized(this) {
                                deliveries[session] === delivery && !op.binding.fence.revoked &&
                                    session.canPresent(session.token) && delivery.proposal != null &&
                                    delivery.service.result.proposal != null
                            }
                            if (permitted) notifyService(delivery.service)
                        } else if (ready != null) ready.first(session, ready.second)
                    }, { acknowledgeDelivery(session, op.held, delivery) })
                }
                if (!posted) acknowledgeDelivery(session, op.held, delivery)
            } else {
                acknowledgeDelivery(session, op.held, null)
                serviceOutcome?.let { outcome ->
                    val posted = main.post {
                        RuntimePublicationLane.deliver(op.held.gate.authority, null,
                            { notifyService(outcome) }, { clearService(session, outcome) })
                    }
                    if (!posted) clearService(session, outcome)
                }
            }
        } catch (failure: Throwable) {
            primary = retain(primary, failure)
            try { acknowledgeDelivery(session, op.held, delivery) }
            catch (secondary: Throwable) { primary = retain(primary, secondary) }
            clearService(session, serviceOutcome)
        } finally {
            synchronized(this) {
                if (nativeOperation === op) {
                    nativeOperation = null
                    nativeBusy = false
                    if (admission === op.held) admission = null
                }
            }
        }
        if (primary is Error) throw primary
    }

    private fun quarantine(held: Admission) {
        var failure: Throwable? = null
        try { held.gate.authority.requestQuarantineUnknown() } catch (error: Throwable) { failure = error }
        try { held.gate.authority.revokePublication(held.publication) }
        catch (error: Throwable) { failure = retain(failure, error) }
        try { RuntimePublicationLane.requested(held.gate.authority) }
        catch (error: Throwable) { failure = retain(failure, error) }
        failure?.let { throw it }
    }

    private fun retain(primary: Throwable?, secondary: Throwable): Throwable {
        if (primary == null) return secondary
        if (primary !== secondary) try { primary.addSuppressed(secondary) } catch (_: Throwable) { }
        return primary
    }

    private fun acknowledgeDelivery(session: DictationSession, held: Admission, delivery: ProposalDelivery?) {
        synchronized(this) {
            delivery?.clear()
            if (delivery?.service != null && serviceOutcomes[session] === delivery.service) serviceOutcomes.remove(session)
            if (delivery != null && deliveries[session] === delivery) deliveries.remove(session)
            if (publications[session] === held) publications.remove(session)
        }
        held.gate.authority.closePublication(held.publication)
    }

    internal fun workerBarrierForTests() { worker.submit {}.get(5, java.util.concurrent.TimeUnit.SECONDS) }

    private val terminal = setOf(DictationPhase.COMPLETED, DictationPhase.CANCELLED, DictationPhase.FAILED)
}
