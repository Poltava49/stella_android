package com.samantha.assistant

/** Release has only the primitive no-op boundary; instrumentation cannot arm it. */
@Suppress("UNUSED_PARAMETER")
internal object MemoryResourceProbe {
    fun asrBegin(): Long = 0
    fun asrClosed(token: Long) = Unit
    fun qwenLoadBegin(): Long = 0
    fun qwenLoadEnd(token: Long) = Unit
    fun generateBegin(): Long = 0
    fun generateEnd(token: Long) = Unit
    fun workerClosed(token: Long) = Unit
    fun applicationTrim(level: Int): Long = 0
    fun afterApplicationTrim(token: Long) = Unit
    fun activityTrim(level: Int) = Unit
}
