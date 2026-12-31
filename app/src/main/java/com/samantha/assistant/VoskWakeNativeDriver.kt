package com.samantha.assistant

import org.vosk.Model
import org.vosk.Recognizer
import java.io.File

/** Thin pinned Vosk boundary. The stream facade owns admission, worker and cleanup. */
internal class VoskWakeNativeDriver : WakeNativeDriver {
    private val owner = Any()
    private class OwnedModel(val owner: Any, val value: Model) : WakeNativeDriver.ModelHandle
    private class OwnedRecognizer(val owner: Any, val value: Recognizer) : WakeNativeDriver.RecognizerHandle

    private fun ownedModel(handle: WakeNativeDriver.ModelHandle): Model {
        require(handle is OwnedModel && handle.owner === owner) { "Foreign wake model" }
        return handle.value
    }
    private fun ownedRecognizer(handle: WakeNativeDriver.RecognizerHandle): Recognizer {
        require(handle is OwnedRecognizer && handle.owner === owner) { "Foreign wake recognizer" }
        return handle.value
    }
    override fun createModel(modelDirectory: File): WakeNativeDriver.ModelHandle =
        OwnedModel(owner, Model(modelDirectory.absolutePath))
    override fun createRecognizer(model: WakeNativeDriver.ModelHandle, sampleRate: Float): WakeNativeDriver.RecognizerHandle =
        OwnedRecognizer(owner, Recognizer(ownedModel(model), sampleRate))
    override fun accept(recognizer: WakeNativeDriver.RecognizerHandle, pcm: ByteArray, byteCount: Int): Boolean =
        ownedRecognizer(recognizer).acceptWaveForm(pcm, byteCount)
    override fun result(recognizer: WakeNativeDriver.RecognizerHandle): String = ownedRecognizer(recognizer).result
    override fun closeRecognizer(recognizer: WakeNativeDriver.RecognizerHandle) = ownedRecognizer(recognizer).close()
    override fun closeModel(model: WakeNativeDriver.ModelHandle) = ownedModel(model).close()
}
