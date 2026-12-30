package com.samantha.assistant

import com.samantha.core.TinyAsrEventAccumulator
import java.io.File

/** Synchronous worker-bound adapter; the outer facade retains every admission and cleanup gate. */
internal class TinyAsrWakeDriver(private val calls: TinyAsrCalls) : WakeNativeDriver {
    private val issuer = Any()

    private class Model(val issuer: Any, val worker: Thread) : WakeNativeDriver.ModelHandle {
        var raw: TinyAsrCalls.Models? = null
        var child: Recognizer? = null
        var closed = false
        var unknownChildClose = false
    }

    private class Recognizer(val issuer: Any, val model: Model) : WakeNativeDriver.RecognizerHandle {
        val accumulator = TinyAsrEventAccumulator(TinyAsrEventAccumulator.Mode.WAKE)
        var raw: TinyAsrCalls.Session? = null
        var closed = false
        var failed = false
        var completed = false
        var candidate = false
    }

    override fun createModel(modelDirectory: File): WakeNativeDriver.ModelHandle {
        // Allocate all managed return/address storage before a native handle can be acquired.
        val model = Model(issuer, Thread.currentThread())
        val asr = File(modelDirectory, "asr.tzf")
        val vad = File(modelDirectory, "vad.onnx")
        model.raw = calls.load(asr, vad)
        return model
    }

    override fun createRecognizer(model: WakeNativeDriver.ModelHandle,
        sampleRate: Float): WakeNativeDriver.RecognizerHandle {
        val own = ownedModel(model)
        require(!own.closed && !own.unknownChildClose && own.raw != null) { "Wake model unavailable" }
        require(sampleRate.isFinite() && sampleRate == 16000f) { "Invalid wake sample rate" }
        require(own.child == null) { "Wake model already has an active recognizer" }
        // This driver follows the outer facade's single-session lifecycle, not an engine limit.
        val recognizer = Recognizer(issuer, own)
        try {
            recognizer.raw = calls.newSession(checkNotNull(own.raw))
        } catch (failure: Throwable) {
            recognizer.accumulator.close()
            throw failure
        }
        own.child = recognizer
        return recognizer
    }

    override fun accept(recognizer: WakeNativeDriver.RecognizerHandle,
        pcm: ByteArray, byteCount: Int): Boolean {
        val own = liveRecognizer(recognizer)
        own.completed = false
        own.candidate = false
        try {
            require(byteCount in 2..3200 && byteCount % 2 == 0 && byteCount <= pcm.size) {
                "Invalid wake PCM bounds"
            }
            // The queue owns PCM. Only returned event bytes transfer to the accumulator.
            val events = calls.push(checkNotNull(own.raw), pcm, 0, byteCount)
            val result = try { own.accumulator.push(events) } finally { events.fill(0) }
            when (result) {
                is TinyAsrEventAccumulator.Applied -> {
                    own.completed = result.completedEndpoint
                    own.candidate = result.exactCandidate
                    return own.completed
                }
                is TinyAsrEventAccumulator.Rejected -> throw IllegalStateException("TinyASR event batch rejected")
            }
        } catch (failure: Throwable) {
            own.completed = false
            own.candidate = false
            own.failed = true
            own.accumulator.close()
            // Preserve the actual error; the outer worker performs both resource close attempts.
            throw failure
        }
    }

    override fun result(recognizer: WakeNativeDriver.RecognizerHandle): String {
        val own = liveRecognizer(recognizer)
        val exact = own.completed && own.candidate
        own.completed = false
        own.candidate = false
        return if (exact) MATCH else NEUTRAL
    }

    override fun closeRecognizer(recognizer: WakeNativeDriver.RecognizerHandle) {
        val own = ownedRecognizer(recognizer)
        if (own.closed) return
        own.closed = true
        own.completed = false
        own.candidate = false
        own.accumulator.close()
        val raw = own.raw
        own.raw = null // Consume exactly once, including a failed/unknown native close.
        try {
            if (raw != null) calls.closeSession(raw)
        } catch (failure: Throwable) {
            own.model.unknownChildClose = true
            throw failure
        } finally {
            // Permit the outer model-close attempt after the session attempt has returned/thrown.
            if (own.model.child === own) own.model.child = null
        }
    }

    override fun closeModel(model: WakeNativeDriver.ModelHandle) {
        val own = ownedModel(model)
        if (own.closed) return
        require(own.child == null) { "Wake recognizer cleanup has not settled" }
        own.closed = true
        val raw = own.raw
        own.raw = null
        if (raw != null) calls.closeModels(raw)
    }

    private fun ownedModel(handle: WakeNativeDriver.ModelHandle): Model {
        require(handle is Model && handle.issuer === issuer) { "Foreign wake model" }
        require(handle.worker === Thread.currentThread()) { "Wrong wake worker" }
        return handle
    }

    private fun ownedRecognizer(handle: WakeNativeDriver.RecognizerHandle): Recognizer {
        require(handle is Recognizer && handle.issuer === issuer) { "Foreign wake recognizer" }
        require(handle.model.worker === Thread.currentThread()) { "Wrong wake worker" }
        return handle
    }

    private fun liveRecognizer(handle: WakeNativeDriver.RecognizerHandle): Recognizer {
        val own = ownedRecognizer(handle)
        require(!own.closed && !own.failed && own.raw != null && !own.model.closed &&
            own.model.raw != null && own.model.child === own) { "Wake recognizer unavailable" }
        return own
    }

    private companion object {
        const val MATCH = "{\"text\":\"саманта\"}"
        const val NEUTRAL = "{\"text\":\"\"}"
    }
}
