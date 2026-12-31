package com.samantha.assistant

import android.os.Handler
import android.os.Looper
import com.samantha.core.UseCompletion
import java.io.File
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.CancellationException

internal class OwnedWakeStreamFactory(
    private val identity: StreamIdentity,
    private val fence: StreamFence,
    private val driver: WakeNativeDriver,
    private val guard: WakeStreamGuard,
    private val observations: OwnedStreamObservations,
    private val checks: WakeStreamChecks,
) : WakeStreamFactory {
    init {
        require(fence.identity === identity)
        require(observations.boundIdentity(identity, fence))
    }
    override fun reserve(worker: Handler): WakeStreamEngine {
        require(observations.boundWorker(worker))
        return OwnedEngine(worker)
    }

    fun reserveWorker(worker: Handler): OwnedWakeStreamWorker {
        require(observations.boundWorker(worker))
        return OwnedWakeStreamWorker(OwnedEngine(worker), observations, worker)
    }

    internal inner class OwnedWakeStreamWorker internal constructor(
        private val engine: WakeStreamEngine,
        private val retained: OwnedStreamObservations,
        private val worker: Handler,
    ) {
        private fun onWorker() { check(Looper.myLooper() === worker.looper) }
        fun construct(modelDirectory: File) { onWorker(); engine.construct(modelDirectory) }
        fun accept(pcm: ByteArray, byteCount: Int): Boolean {
            onWorker()
            return engine.accept(pcm, byteCount)
        }
        fun result(): String { onWorker(); return engine.result() }
        fun cleanup(): StreamCleanupReport {
            onWorker()
            val report = engine.close()
            val snapshot = retained.snapshot()
            retainedPrimary(arrayOf(
                snapshot.operationFailure, snapshot.finishFailure,
                snapshot.recognizerCloseFailure, snapshot.modelCloseFailure,
            ))?.let { throw it }
            return report
        }
    }

    private inner class OwnedEngine(private val worker: Handler) : WakeStreamEngine {
        private var currentStage = StreamStage.RESERVED
        private var currentRelease: StreamRelease? = StreamRelease.CONFIRMED
        private var unknown = false
        private var model: WakeNativeDriver.ModelHandle? = null
        private var recognizer: WakeNativeDriver.RecognizerHandle? = null
        private var modelCloseAttempted = false
        private var recognizerCloseAttempted = false
        private var closed = false
        private var resultPending = false
        private var operationFailure: Throwable? = null
        private var finishFailure: Throwable? = null
        private var recognizerCloseFailure: Throwable? = null
        private var modelCloseFailure: Throwable? = null

        private fun onWorker() { check(Looper.myLooper() === worker.looper) }
        override val stage: StreamStage get() { onWorker(); return currentStage }
        override val release: StreamRelease? get() { onWorker(); return currentRelease }
        private fun markUnknown() {
            unknown = true
            currentStage = StreamStage.UNKNOWN
            currentRelease = StreamRelease.UNKNOWN
        }
        private fun record(cleanupPending: Boolean) {
            observations.recordWorker(
                currentStage, currentRelease, cleanupPending,
                operationFailure, finishFailure, recognizerCloseFailure, modelCloseFailure,
            )
        }
        private fun cancelled(): CancellationException = CancellationException("Stream admission revoked")
        private fun <T : Any> guarded(call: StreamCall, action: () -> T): T {
            val attempt = try { if (fence.revoked) null else guard.begin(call) } catch (failure: Throwable) {
                operationFailure = failure
                markUnknown()
                failAndClose()
            }
            if (attempt == null) {
                operationFailure = cancelled()
                failAndClose()
            }
            var value: T? = null
            try {
                value = action()
            } catch (failure: Throwable) {
                operationFailure = failure
                markUnknown()
            } finally {
                try {
                    when (guard.finish(attempt)) {
                        UseCompletion.CURRENT -> Unit
                        UseCompletion.REVOKED -> if (operationFailure == null) operationFailure = cancelled()
                        UseCompletion.IGNORED -> {
                            finishFailure = IllegalStateException("Unowned stream attempt")
                            markUnknown()
                        }
                    }
                } catch (failure: Throwable) {
                    finishFailure = failure
                    markUnknown()
                }
            }
            if (operationFailure != null || finishFailure != null || fence.revoked) {
                if (operationFailure == null && finishFailure == null) operationFailure = cancelled()
                failAndClose()
            }
            if (value == null) {
                operationFailure = IllegalStateException("Native driver returned null")
                markUnknown()
                failAndClose()
            }
            return value
        }
        private fun failAndClose(): Nothing {
            fence.revoke()
            close()
            // Fixed original-reference slots remain authoritative when suppression is disabled.
            val failures = arrayOf(operationFailure, finishFailure, recognizerCloseFailure, modelCloseFailure)
            val primary = checkNotNull(retainedPrimary(failures))
            record(currentRelease != StreamRelease.CONFIRMED)
            throw primary
        }
        override fun construct(modelDirectory: File) {
            onWorker()
            check(currentStage == StreamStage.RESERVED && !closed)
            currentRelease = null
            currentStage = StreamStage.MODEL_CONSTRUCTING
            guarded(StreamCall.CREATE_MODEL) {
                driver.createModel(modelDirectory).also {
                    model = it
                    currentStage = StreamStage.MODEL_CREATED
                }
            }
            currentStage = StreamStage.RECOGNIZER_CONSTRUCTING
            guarded(StreamCall.CREATE_RECOGNIZER) {
                driver.createRecognizer(checkNotNull(model), 16000f).also { recognizer = it }
            }
            if (fence.revoked) {
                operationFailure = cancelled()
                failAndClose()
            }
            val ready = try { checks.permits(identity, StreamBoundary.READY) } catch (failure: Throwable) {
                operationFailure = failure
                markUnknown()
                failAndClose()
            }
            if (!ready || fence.revoked) {
                operationFailure = cancelled()
                failAndClose()
            }
            currentStage = StreamStage.READY
            record(false)
        }
        override fun accept(pcm: ByteArray, byteCount: Int): Boolean {
            onWorker()
            check(currentStage == StreamStage.READY && !closed && !resultPending)
            require(byteCount > 0 && byteCount <= 3200 && byteCount <= pcm.size && byteCount % 2 == 0)
            return guarded(StreamCall.ACCEPT) {
                driver.accept(checkNotNull(recognizer), pcm, byteCount)
            }.also { resultPending = it; record(false) }
        }
        override fun result(): String {
            onWorker()
            check(currentStage == StreamStage.READY && !closed && resultPending)
            resultPending = false
            return guarded(StreamCall.RESULT) { driver.result(checkNotNull(recognizer)) }.also { record(false) }
        }
        override fun close(): StreamCleanupReport {
            onWorker()
            if (closed) return StreamCleanupReport(checkNotNull(currentRelease), null, null)
            currentStage = StreamStage.RELEASING
            val ownedRecognizer = recognizer
            if (ownedRecognizer != null && !recognizerCloseAttempted) {
                recognizerCloseAttempted = true
                try { driver.closeRecognizer(ownedRecognizer) } catch (failure: Throwable) {
                    recognizerCloseFailure = failure
                    unknown = true
                }
            }
            val ownedModel = model
            if (ownedModel != null && !modelCloseAttempted) {
                modelCloseAttempted = true
                try { driver.closeModel(ownedModel) } catch (failure: Throwable) {
                    modelCloseFailure = failure
                    unknown = true
                }
            }
            closed = true
            resultPending = false
            currentRelease = if (unknown) StreamRelease.UNKNOWN else StreamRelease.CONFIRMED
            currentStage = if (unknown) StreamStage.UNKNOWN else StreamStage.RELEASED
            record(unknown)
            return StreamCleanupReport(checkNotNull(currentRelease), recognizerCloseFailure, modelCloseFailure)
        }
    }
    private fun retainedPrimary(failures: Array<Throwable?>): Throwable? {
        val primary = failures.firstOrNull { it is Error } ?: failures.firstOrNull { it != null } ?: return null
        val attempted = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        for (other in failures) {
            if (other == null || other === primary || !attempted.add(other)) continue
            try {
                if (!reaches(primary, other) && !reaches(other, primary)) primary.addSuppressed(other)
            } catch (_: Throwable) {
                // Best-attempt Java edges cannot replace the original primary or retained ledger.
            }
        }
        return primary
    }
    private fun reaches(start: Throwable, target: Throwable): Boolean {
        val visited = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        val pending = ArrayDeque<Throwable>()
        pending.add(start)
        while (pending.isNotEmpty()) {
            val next = pending.removeLast()
            if (next === target) return true
            if (!visited.add(next)) continue
            next.cause?.let { pending.add(it) }
            next.suppressed.forEach { pending.add(it) }
        }
        return false
    }
}
