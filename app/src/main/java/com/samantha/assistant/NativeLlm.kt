package com.samantha.assistant

/** Raw UTF-8 boundary. Only the process worker may load, generate, or close a job. */
class NativeLlm {
    companion object {
        init {
            System.loadLibrary("samantha_llm")
        }
    }

    fun interface Callback {
        /** The complete accumulated, valid UTF-8 prefix. Never modified UTF-8. */
        fun onBytes(bytes: ByteArray)
    }

    external fun create(): Long
    external fun load(handle: Long, path: String): Boolean
    external fun generate(handle: Long, prompt: ByteArray, maxTokens: Int, callback: Callback): Int
    external fun cancel(handle: Long)
    external fun close(handle: Long)
}
