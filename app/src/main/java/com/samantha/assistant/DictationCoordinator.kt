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
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/** Reserves the whole pipeline before capture; only its worker owns native objects. */
internal object DictationCoordinator {
    private val tokens = AtomicLong()
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var current: DictationSession? = null
    private var nativeBusy = false
    private var owner: Long? = null
    private var candidate: DictationSession? = null
    private var candidateOwner: Long? = null
    private var listener: ((DictationSession, DictationProposal) -> Unit)? = null

    @Synchronized
    fun reserve(onProposal: (DictationSession, DictationProposal) -> Unit): DictationSession? {
        if (current != null || nativeBusy) return null
        candidate?.let { it.cancel(it.token) }
        candidate = null
        candidateOwner = null
        owner = null
        return DictationSession(tokens.incrementAndGet(), SystemClock::elapsedRealtime).also {
            current = it
            listener = onProposal
        }
    }

    @Synchronized
    fun isBusy(): Boolean = current != null || nativeBusy

    @Synchronized
    fun find(token: Long): DictationSession? = current?.takeIf {
        it.token == token && it.snapshot.phase !in terminal
    }

    @Synchronized
    fun discard(session: DictationSession) {
        if (candidate === session) {
            candidate = null
            candidateOwner = null
        }
        if (current !== session) return
        listener = null
        if (!nativeBusy) {
            current = null
            owner = null
        }
    }

    @Synchronized
    fun associateOwner(session: DictationSession, ownerToken: Long) {
        if (current === session) owner = ownerToken
    }

    /** Immutable notification capabilities remain cancellable after capture has released its lease. */
    fun cancelOwner(ownerToken: Long, token: Long) {
        val target = synchronized(this) {
            current?.takeIf { it.token == token && owner == ownerToken }
                ?: candidate?.takeIf { it.token == token && candidateOwner == ownerToken }
        } ?: return
        cancel(target)
    }

    fun cancel(session: DictationSession) {
        session.cancel(session.token)
        discard(session)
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
        worker.execute {
            var proposal: DictationProposal? = null
            try {
                val text = VoskOfflineDecoder(context.applicationContext).recognize(pcm) {
                    session.tick()
                    session.snapshot.phase != DictationPhase.DECODING
                }
                proposal = session.complete(session.token, text)
            } catch (_: CancellationException) {
                // The independent watchdog or UI has already invalidated this session.
            } catch (_: TranscriptLimitException) {
                session.fail(session.token, DictationError.TRANSCRIPT_LIMIT)
            } catch (_: Exception) {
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
                    }
                    callback
                }
                val ready = proposal
                if (ready != null && callback != null) {
                    main.post {
                        if (session.canPresent(session.token)) callback(session, ready)
                    }
                }
            }
        }
    }

    private val terminal = setOf(DictationPhase.COMPLETED, DictationPhase.CANCELLED, DictationPhase.FAILED)
}
