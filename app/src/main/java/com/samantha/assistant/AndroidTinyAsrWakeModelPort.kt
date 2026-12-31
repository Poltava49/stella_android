package com.samantha.assistant

import android.content.Context
import java.io.File
import java.util.concurrent.CancellationException

/** The verified pair is prepared only after the actual wake caller admits this work. */
internal class AndroidTinyAsrWakeModelPort(private val context: Context) : WakeModelPort {
    override fun prepare(isCancelled: () -> Boolean): File {
        val cancelled = { isCancelled() || RuntimeAdmission.isQuarantined() }
        if (cancelled()) throw CancellationException("Wake model preparation cancelled")
        val files = TinyAsrModelAssets(context.applicationContext).prepare(cancelled)
        if (cancelled()) throw CancellationException("Wake model preparation cancelled")
        val directory = checkNotNull(files.asr.parentFile) { "TinyASR pair directory missing" }
        check(files.vad.parentFile == directory) { "TinyASR pair directories differ" }
        return directory
    }
}
