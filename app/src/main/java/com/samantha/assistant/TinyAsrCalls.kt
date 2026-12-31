package com.samantha.assistant

import java.io.File

/** S106 CPU boundary. Handles carry no route, recording or publication authority. */
internal interface TinyAsrCalls {
    interface Models
    interface Session
    fun load(asr: File, vad: File): Models
    fun newSession(models: Models): Session
    fun push(session: Session, pcm: ByteArray, offset: Int, byteCount: Int): ByteArray
    fun finish(session: Session): ByteArray
    fun closeSession(session: Session)
    fun closeModels(models: Models)
}
