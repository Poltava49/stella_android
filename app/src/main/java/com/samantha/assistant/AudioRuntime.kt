package com.samantha.assistant

import android.os.Handler
import android.os.HandlerThread
import com.samantha.core.AudioOwnership
import java.util.concurrent.atomic.AtomicLong

/** All audio modes share one lease, owner namespace and serialized cleanup queue. */
internal object AudioRuntime {
    val ownership = AudioOwnership()
    private val tokens = AtomicLong()
    private val thread = HandlerThread("samantha-audio").apply { start() }
    val handler = Handler(thread.looper)
    fun nextOwner(): Long = tokens.incrementAndGet()
    fun isBusy(): Boolean = ownership.snapshot.owner != null
}
