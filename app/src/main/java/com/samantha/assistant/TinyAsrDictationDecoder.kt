package com.samantha.assistant

import android.content.Context
import com.samantha.core.CapturedPcm
import com.samantha.core.TinyAsrEventAccumulator
import com.samantha.core.TranscriptLimitException
import java.util.concurrent.CancellationException

/** Synchronous decoder on the caller's existing inference worker and admission attempt. */
internal class TinyAsrDictationDecoder : DictationCoordinator.Decoder {
    private val calls: TinyAsrCalls
    private val modelSource: (Context, () -> Boolean) -> TinyAsrModelFiles
    private val observations: DictationNativeOperationPort?

    constructor(calls: TinyAsrCalls,
        modelSource: (Context, () -> Boolean) -> TinyAsrModelFiles) {
        this.calls = calls
        this.modelSource = modelSource
        this.observations = null
    }

    constructor(calls: TinyAsrCalls,
        modelSource: (Context, () -> Boolean) -> TinyAsrModelFiles,
        observations: DictationNativeOperationPort) {
        this.calls = calls
        this.modelSource = modelSource
        this.observations = observations
    }

    constructor(calls: TinyAsrCalls) : this(calls, { context, cancelled ->
        TinyAsrModelAssets(context.applicationContext).prepare(cancelled)
    })

    private class Invocation {
        val accumulator = TinyAsrEventAccumulator(TinyAsrEventAccumulator.Mode.DICTATION)
        var models: TinyAsrCalls.Models? = null
        var session: TinyAsrCalls.Session? = null
        var modelAcquisitionPending = false
        var sessionAcquisitionPending = false
        var sessionCloseAttempted = false
        var modelCloseAttempted = false
        var operationFailure: Throwable? = null
        var finishFailure: Throwable? = null
        var sessionCloseFailure: Throwable? = null
        var modelCloseFailure: Throwable? = null

        fun primary(): Throwable? = when {
            operationFailure is Error -> operationFailure
            finishFailure is Error -> finishFailure
            sessionCloseFailure is Error -> sessionCloseFailure
            modelCloseFailure is Error -> modelCloseFailure
            else -> operationFailure ?: finishFailure ?: sessionCloseFailure ?: modelCloseFailure
        }
    }

    // Bounded original slots survive even when the primary Throwable disables suppression.
    @Volatile private var retainedInvocation: Invocation? = null

    override fun recognize(context: Context, pcm: CapturedPcm, cancelled: () -> Boolean): String {
        try {
            // Allocate all managed invocation state before any native acquisition.
            val own = Invocation()
            retainedInvocation = own
            var draft: String? = null
            try {
                require(pcm.byteCount in 2..640000 && pcm.byteCount % 2 == 0 &&
                    pcm.byteCount <= pcm.bytes.size) { "Invalid captured PCM bounds" }
                checkCancellation(cancelled)
                val files = modelSource(context.applicationContext, cancelled)
                checkCancellation(cancelled)
                own.modelAcquisitionPending = true
                native(DictationNativeCall.LOAD) {
                    calls.load(files.asr, files.vad).also { own.models = it }
                }
                own.modelAcquisitionPending = false
                checkCancellation(cancelled)
                own.sessionAcquisitionPending = true
                native(DictationNativeCall.NEW_SESSION) {
                    calls.newSession(checkNotNull(own.models)).also { own.session = it }
                }
                own.sessionAcquisitionPending = false
                checkCancellation(cancelled)
                var offset = 0
                while (offset < pcm.byteCount) {
                    val count = minOf(3200, pcm.byteCount - offset)
                    push(own, pcm.bytes, offset, count, cancelled)
                    offset += count
                }
                try {
                    checkCancellation(cancelled)
                    var returnedEvents: ByteArray? = null
                    try {
                        val events = native(DictationNativeCall.FINISH) {
                            calls.finish(checkNotNull(own.session)).also { returnedEvents = it }
                        }
                        checkCancellation(cancelled)
                        applied(own.accumulator.finish(events))
                        checkCancellation(cancelled)
                    } finally { returnedEvents?.fill(0) }
                } catch (failure: Throwable) {
                    own.finishFailure = failure
                    throw failure
                }
                draft = own.accumulator.committedText()
                checkCancellation(cancelled)
            } catch (failure: Throwable) {
                if (own.finishFailure == null) own.operationFailure = failure
            } finally {
                own.accumulator.close()
                // Every native push has returned before this worker can begin closing its handles.
                pcm.bytes.fill(0)
                closeHandles(own)
            }
            own.primary()?.let { primary ->
                suppress(primary, own.operationFailure)
                suppress(primary, own.finishFailure)
                suppress(primary, own.sessionCloseFailure)
                suppress(primary, own.modelCloseFailure)
                throw primary
            }
            check(!own.modelAcquisitionPending && !own.sessionAcquisitionPending &&
                own.sessionCloseAttempted && own.modelCloseAttempted) { "TinyASR cleanup unconfirmed" }
            try { checkCancellation(cancelled) }
            catch (failure: Throwable) { own.operationFailure = failure; throw failure }
            return checkNotNull(draft)
        } finally {
            // Covers invalid bounds and allocation/callback failure before an invocation exists too.
            pcm.bytes.fill(0)
        }
    }

    private fun push(own: Invocation, pcm: ByteArray, offset: Int, count: Int,
        cancelled: () -> Boolean) {
        checkCancellation(cancelled)
        var returnedEvents: ByteArray? = null
        try {
            val events = native(DictationNativeCall.PUSH) {
                calls.push(checkNotNull(own.session), pcm, offset, count).also { returnedEvents = it }
            }
            checkCancellation(cancelled)
            applied(own.accumulator.push(events))
            checkCancellation(cancelled)
        } finally { returnedEvents?.fill(0) }
    }

    private fun applied(result: TinyAsrEventAccumulator.Result) {
        if (result is TinyAsrEventAccumulator.Rejected) {
            if (result.reason == TinyAsrEventAccumulator.Reason.LIMIT_EXCEEDED) throw TranscriptLimitException()
            throw IllegalStateException("TinyASR event batch rejected")
        }
    }

    private fun closeHandles(own: Invocation) {
        own.session?.let { session ->
            own.sessionCloseAttempted = true
            try {
                native(DictationNativeCall.CLOSE_SESSION) {
                    calls.closeSession(session)
                    own.session = null
                }
            }
            catch (failure: Throwable) { own.sessionCloseFailure = failure }
        }
        own.models?.let { models ->
            own.modelCloseAttempted = true
            try {
                native(DictationNativeCall.CLOSE_MODELS) {
                    calls.closeModels(models)
                    own.models = null
                }
            }
            catch (failure: Throwable) { own.modelCloseFailure = failure }
        }
    }

    private fun <T : Any> native(call: DictationNativeCall, action: () -> T): T {
        val port = observations
        // Only the existing standalone constructors retain the legacy raw path.
        if (port == null) return action()
        return port.run(call, action)
    }

    private fun checkCancellation(cancelled: () -> Boolean) {
        if (cancelled()) throw CancellationException("Dictation cancelled")
    }

    private fun suppress(primary: Throwable, other: Throwable?) {
        if (other != null && other !== primary) {
            try { primary.addSuppressed(other) } catch (_: Throwable) { /* Original slots remain retained. */ }
        }
    }
}
