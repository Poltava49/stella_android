package com.samantha.assistant

import android.os.Looper
import java.io.File
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction

/** Synchronous CPU calls. Outer callers retain all admission and publication authority. */
internal class TinyAsrNativeBridge : TinyAsrCalls {
    private class ModelsImpl(val issuer: TinyAsrNativeBridge, val worker: Thread) : TinyAsrCalls.Models {
        // Primitive zero is the absent handle: publication after FFI needs no Long allocation.
        var nativeHandle = 0L
    }

    private class SessionImpl(val parent: ModelsImpl) : TinyAsrCalls.Session {
        var nativeHandle = 0L
    }

    override fun load(asr: File, vad: File): TinyAsrCalls.Models {
        check(Looper.myLooper() !== Looper.getMainLooper()) { "TinyASR requires a worker" }
        val asrPath = pathBytes(asr)
        val vadPath = pathBytes(vad)
        val models = ModelsImpl(this, Thread.currentThread())
        ensureLoaded()
        check(nLoad(models, asrPath, vadPath) != 0L) { "TinyASR load failed" }
        return models
    }

    override fun newSession(models: TinyAsrCalls.Models): TinyAsrCalls.Session {
        val own = ownModels(models)
        val session = SessionImpl(own)
        check(nNewSession(session, own) != 0L) { "TinyASR session failed" }
        return session
    }

    override fun push(
        session: TinyAsrCalls.Session, pcm: ByteArray, offset: Int, byteCount: Int,
    ): ByteArray {
        val own = ownSession(session)
        require(offset >= 0 && byteCount in 2..3200 && byteCount % 2 == 0 &&
            byteCount <= pcm.size && offset <= pcm.size - byteCount) { "Invalid TinyASR PCM range" }
        return nPush(own, pcm, offset, byteCount)
    }

    override fun finish(session: TinyAsrCalls.Session): ByteArray = nFinish(ownSession(session))

    override fun closeSession(session: TinyAsrCalls.Session) {
        val own = ownSession(session)
        nCloseSession(own)
        own.nativeHandle = 0L
    }

    override fun closeModels(models: TinyAsrCalls.Models) {
        val own = ownModels(models)
        nCloseModels(own)
        own.nativeHandle = 0L
    }

    private fun ownModels(models: TinyAsrCalls.Models): ModelsImpl {
        val own = models as? ModelsImpl
        check(own != null && own.issuer === this && own.worker === Thread.currentThread() &&
            own.nativeHandle != 0L) { "Invalid TinyASR models lifecycle" }
        return own
    }

    private fun ownSession(session: TinyAsrCalls.Session): SessionImpl {
        val own = session as? SessionImpl
        check(own != null && own.parent.issuer === this &&
            own.parent.worker === Thread.currentThread() && own.nativeHandle != 0L &&
            own.parent.nativeHandle != 0L) { "Invalid TinyASR session lifecycle" }
        return own
    }

    private fun pathBytes(file: File): ByteArray {
        val path = file.canonicalPath
        require(path.isNotEmpty() && '\u0000' !in path) { "Invalid TinyASR model path" }
        val encoded = Charsets.UTF_8.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .encode(CharBuffer.wrap(path))
        return ByteArray(encoded.remaining()).also { encoded.get(it) }
    }

    private external fun nLoad(resource: ModelsImpl, asrPath: ByteArray, vadPath: ByteArray): Long
    private external fun nNewSession(resource: SessionImpl, models: ModelsImpl): Long
    private external fun nPush(resource: SessionImpl, pcm: ByteArray, offset: Int, byteCount: Int): ByteArray
    private external fun nFinish(resource: SessionImpl): ByteArray
    private external fun nCloseSession(resource: SessionImpl)
    private external fun nCloseModels(resource: ModelsImpl)

    private companion object {
        private val libraryMonitor = Any()
        private var loaded = false
        fun ensureLoaded() = synchronized(libraryMonitor) {
            if (!loaded) {
                System.loadLibrary("samantha_asr")
                loaded = true
            }
        }
    }
}
