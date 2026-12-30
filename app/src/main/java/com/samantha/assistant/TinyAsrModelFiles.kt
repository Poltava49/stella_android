package com.samantha.assistant

import java.io.File

/** Immutable path pair; verification and installation remain the model source's responsibility. */
internal data class TinyAsrModelFiles(val asr: File, val vad: File)
