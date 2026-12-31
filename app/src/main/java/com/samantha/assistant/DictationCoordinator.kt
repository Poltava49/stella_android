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
import com.samantha.core.UseCompletion
import com.samantha.core.InferenceKind
import com.samantha.core.InferenceLease
import com.samantha.core.InferenceOwnership
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/** Reserves the whole pipeline before capture; only its worker owns native objects. */
internal object DictationCoordinator {
    private val tokens = AtomicLong()
    private val worker = Executors.newSingleThreadExecutor()
    internal val SHARED_WORKER: java.util.concurrent.Executor get() = worker
    private val main = Handler(Looper.getMainLooper())
    private var current: DictationSession? = null
    private var nativeBusy = false
    private data class Admission(val gate: InferenceOwnership, val lease: InferenceLease, val publication: PublicationReceipt)
    private val publications = java.util.IdentityHashMap<DictationSession, Admission>()
    // Deferred runnables retain only this clearable holder, never an immutable proposal.
    private class ProposalDelivery(var proposal: DictationProposal?,
        var callback: ((DictationSession, DictationProposal) -> Unit)?) {
        fun clear() { proposal = null; callback = null }
    }
    private val deliveries = java.util.IdentityHashMap<DictationSession, ProposalDelivery>()
    private data class PendingCapture(val session: DictationSession, val owner: Long)
    private var admission: Admission? = null
    private var capturePending: PendingCapture? = null
    private var cleanupSucceeded = true
    internal fun interface Decoder {
        fun recognize(context: Context, pcm: CapturedPcm, cancelled: () -> Boolean): String
    }
    @Volatile internal var decoder: Decoder = Decoder { context, pcm, cancelled ->
        VoskOfflineDecoder(context.applicationContext).recognize(pcm, cancelled)
    }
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

    @Synchronized
    fun reserve(observation: VoiceAdmissionTraceContext? = VoiceAdmissionTrace.capture(), traceHost: Int? = null,
        onProposal: (DictationSession, DictationProposal) -> Unit): DictationSession? {
        if (current != null || nativeBusy || capturePending != null || admission != null) return null
        val gate = InferenceRuntime.ownership
        val lease = gate.acquire(InferenceKind.DICTATION) ?: return null
        val publication = try { gate.publication(lease) } catch (_: OutOfMemoryError) {
            gate.complete(lease, true)
            return null
        }
        if (publication == null) {
            // A global request can win after acquire; no external resource was created.
            gate.complete(lease, true)
            return null
        }
        admission = Admission(gate, lease, publication)
        cleanupSucceeded = true
        candidate?.let {
            if (it.cancel(it.token)) observeCancellation(it, VoiceAdmissionReason.BEGIN_CAPTURE)
            discard(it)
        }
        candidate = null
        candidateOwner = null
        owner = null
        return try {
            DictationSession(tokens.incrementAndGet(), SystemClock::elapsedRealtime).also {
                current = it
                publications[it] = checkNotNull(admission)
                bindObservation(it, observation, traceHost)
                listener = onProposal
            }
        } catch (_: OutOfMemoryError) {
            releaseIfSettled()
            null
        }
    }

    @Synchronized
    fun isBusy(): Boolean = current != null || nativeBusy || capturePending != null

    @Synchronized
    fun find(token: Long): DictationSession? = current?.takeIf {
        it.token == token && it.snapshot.phase !in terminal
    }

    @Synchronized
    fun discard(session: DictationSession, traceReason: VoiceAdmissionReason? = null) {
        deliveries.remove(session)?.clear()
        publications.remove(session)?.let {
            it.gate.authority.revokePublication(it.publication)
            it.gate.authority.closePublication(it.publication)
        }
        if (traceReason != null) observeCancellation(session, traceReason)
        if (candidate === session) {
            candidate = null
            candidateOwner = null
            clearObservation(session)
        }
        if (current !== session) return
        listener = null
        if (!nativeBusy) {
            current = null
            owner = null
            clearObservation(session)
        }
        releaseIfSettled()
    }

    @Synchronized
    fun associateOwner(session: DictationSession, ownerToken: Long) {
        if (current === session) owner = ownerToken
    }

    /** Register before posting capture. A cancelled session must never create a queued job. */
    @Synchronized
    fun captureEnqueued(session: DictationSession, ownerToken: Long): Boolean {
        if (current !== session || session.snapshot.phase in terminal || capturePending != null) return false
        capturePending = PendingCapture(session, ownerToken)
        return true
    }

    /** A scoped completion acknowledges only this service queue, never another owner's audio. */
    @Synchronized
    fun captureCleanupComplete(token: Long, ownerToken: Long, success: Boolean): Boolean {
        val pending = capturePending ?: return false
        if (pending.session.token != token || pending.owner != ownerToken) return false
        capturePending = null
        cleanupSucceeded = cleanupSucceeded && success
        releaseIfSettled()
        return true
    }

    // Called only under this monitor. The gate is a leaf; it never enters a coordinator.
    private fun releaseIfSettled() {
        if (current != null || nativeBusy || capturePending != null) return
        val held = admission ?: return
        admission = null
        held.gate.complete(held.lease, cleanupSucceeded)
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
        val changed = session.cancel(session.token)
        discard(session, if (changed) traceReason else null)
        AudioDiagnosticService.cancelDictation(session.token)
    }

    fun reject(token: Long, error: DictationError) {
        val session = synchronized(this) { current?.takeIf { it.token == token } } ?: return
        session.fail(token, error)
        discard(session)
    }

    fun decode(context: Context, session: DictationSession, pcm: CapturedPcm) {
        val accepted = synchronized(this) {
            if (current !== session || nativeBusy || session.snapshot.phase != DictationPhase.DECODING) false
            else {
                nativeBusy = true
                true
            }
        }
        if (!accepted) {
            pcm.bytes.fill(0)
            return
        }
        val held = synchronized(this) { publications[session] }
        if (held == null) {
            pcm.bytes.fill(0)
            synchronized(this) { nativeBusy = false; releaseIfSettled() }
            return
        }
        worker.execute {
            var proposal: DictationProposal? = null
            try {
                val attempt = held.gate.beginUse(held.lease) ?: throw CancellationException()
                var primary: Throwable? = null
                val text = try {
                    decoder.recognize(context.applicationContext, pcm) {
                        session.tick()
                        session.snapshot.phase != DictationPhase.DECODING || !held.gate.canExecute(held.lease)
                    }
                } catch (failure: Throwable) { primary = failure; throw failure }
                finally {
                    val completion = held.gate.finishUse(attempt)
                    if (primary == null && completion != UseCompletion.CURRENT) throw CancellationException()
                }
                proposal = session.complete(session.token, text)
            } catch (_: CancellationException) {
                // The independent watchdog or UI has already invalidated this session.
            } catch (_: TranscriptLimitException) {
                session.fail(session.token, DictationError.TRANSCRIPT_LIMIT)
            } catch (_: Exception) {
                session.fail(session.token, DictationError.ENGINE_ERROR)
            } catch (_: LinkageError) {
                session.fail(session.token, DictationError.ENGINE_ERROR)
            } catch (_: OutOfMemoryError) {
                session.fail(session.token, DictationError.ENGINE_ERROR)
            } finally {
                pcm.bytes.fill(0)
                val callback = synchronized(this) {
                    nativeBusy = false
                    val callback = if (current === session) listener else null
                    if (current === session) {
                        if (proposal != null && callback != null && session.canPresent(session.token)) {
                            candidate = session
                            candidateOwner = owner
                        }
                        current = null
                        owner = null
                        listener = null
                        if (candidate !== session) clearObservation(session)
                    }
                    releaseIfSettled()
                    callback
                }
                val delivery = synchronized(this) {
                    if (publications[session] === held && proposal != null && callback != null && session.canPresent(session.token)) {
                        ProposalDelivery(proposal, callback).also { deliveries[session] = it }
                    } else null
                }
                proposal = null
                if (delivery != null) {
                    val posted = main.post {
                        RuntimePublicationLane.deliver(held.gate.authority, held.publication, {
                            val ready = synchronized(this) {
                                if (deliveries[session] !== delivery || !session.canPresent(session.token)) {
                                    delivery.clear()
                                    null
                                } else {
                                    val content = delivery.proposal
                                    val receiver = delivery.callback
                                    if (content == null || receiver == null) null else receiver to content
                                }
                            }
                            // Callback begins outside the coordinator and leaf monitors.
                            if (ready != null) ready.first(session, ready.second)
                        }, { acknowledgeDelivery(session, held, delivery) })
                    }
                    if (!posted) acknowledgeDelivery(session, held, delivery)
                } else acknowledgeDelivery(session, held, null)
            }
        }
    }

    private fun acknowledgeDelivery(session: DictationSession, held: Admission, delivery: ProposalDelivery?) {
        synchronized(this) {
            delivery?.clear()
            if (delivery != null && deliveries[session] === delivery) deliveries.remove(session)
            if (publications[session] === held) publications.remove(session)
        }
        held.gate.authority.closePublication(held.publication)
    }

    internal fun workerBarrierForTests() { worker.submit {}.get(5, java.util.concurrent.TimeUnit.SECONDS) }

    private val terminal = setOf(DictationPhase.COMPLETED, DictationPhase.CANCELLED, DictationPhase.FAILED)
}
