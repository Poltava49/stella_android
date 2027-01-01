package com.samantha.assistant

import android.os.StatFs
import java.io.File
import java.io.InputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CancellationException

/** Fixed private destination. Only tests can supply a smaller, separate contract. */
internal class LocalModelStore(private val directory: File, private val spec: Spec = PRODUCTION,
    private val availableBytes: (File) -> Long = { StatFs(it.absolutePath).availableBytes }) {
    internal data class Spec(val size: Long, val sha256: String)
    val modelFile: File get() = File(directory, "qwen3.gguf")
    private val partial get() = File(directory, "import.partial")
    fun exists(): Boolean = modelFile.isFile
    fun verify(cancelled: () -> Boolean) {
        if (!exists() || modelFile.length() != spec.size) throw IOException("Invalid model")
        modelFile.inputStream().use { validate(it, null, cancelled) }
    }
    fun availableSpace(): Long {
        directory.mkdirs()
        if (!directory.isDirectory) throw IOException("Storage unavailable")
        return availableBytes(directory)
    }
    fun preflight() {
        if (availableSpace() < spec.size + 1048576L) throw IOException("Insufficient space")
    }
    internal val expectedSize: Long get() = spec.size
    fun install(input: InputStream, declaredSize: Long?, commitGate: ((() -> Unit) -> Unit) = { it() }, cancelled: () -> Boolean) {
        directory.mkdirs()
        if (!directory.isDirectory) throw IOException("Storage unavailable")
        partial.delete()
        try {
            if (declaredSize != null && declaredSize != spec.size) throw IOException("Invalid size")
            // Require already available bytes; never evict another app's cache to install.
            preflight()
            partial.outputStream().use { validate(input, it, cancelled) }
            commitGate {
                checkCancelled(cancelled)
                if (!partial.renameTo(modelFile)) throw IOException("Install failed")
            }
        } finally { partial.delete() }
    }
    fun delete() {
        partial.delete()
        if (modelFile.exists() && !modelFile.delete()) throw IOException("Delete failed")
    }
    private fun validate(input: InputStream, output: java.io.OutputStream?, cancelled: () -> Boolean) {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(65536)
        var count = 0L
        while (true) {
            checkCancelled(cancelled)
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), spec.size - count + 1).toInt())
            checkCancelled(cancelled)
            if (read < 0) break
            if (read == 0) continue
            count += read
            if (count > spec.size) throw IOException("Invalid size")
            digest.update(buffer, 0, read)
            output?.write(buffer, 0, read)
        }
        if (count != spec.size || digest.digest().joinToString("") { "%02x".format(it) } != spec.sha256) throw IOException("Invalid model")
        checkCancelled(cancelled)
    }
    private fun checkCancelled(cancelled: () -> Boolean) { if (cancelled()) throw CancellationException() }
    companion object {
        val PRODUCTION = Spec(1282439264L, "d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5")
    }
}
