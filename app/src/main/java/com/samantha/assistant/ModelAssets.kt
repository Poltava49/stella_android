package com.samantha.assistant

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CancellationException

/** Installs only the public bundled model; no user audio is written here. */
internal class ModelAssets(private val context: Context) {
    private data class Entry(val path: String, val size: Long, val sha256: String)

    fun prepare(isCancelled: () -> Boolean): File = synchronized(LOCK) {
        checkCancellation(isCancelled)
        val entries = readManifest()
        val target = File(context.noBackupFilesDir, "asr-model-ru-$MODEL_SHA")
        val ready = File(target, READY)
        if (ready.isFile && ready.readText() == MODEL_SHA && verify(target, entries, isCancelled)) {
            return@synchronized target
        }
        val temporary = File(context.noBackupFilesDir, ".asr-model-ru-$MODEL_SHA.tmp")
        removePublicModel(temporary)
        if (!temporary.mkdir()) throw IOException("Cannot create model staging directory")
        try {
            entries.forEach { entry ->
                checkCancellation(isCancelled)
                val output = File(temporary, entry.path)
                if (!output.parentFile!!.isDirectory && !output.parentFile!!.mkdirs()) {
                    throw IOException("Cannot create model directory")
                }
                context.assets.open("model-ru/${entry.path}").use { source ->
                    output.outputStream().use { destination ->
                        val block = ByteArray(64 * 1024)
                        var written = 0L
                        while (true) {
                            checkCancellation(isCancelled)
                            val count = source.read(block)
                            if (count < 0) break
                            written += count
                            if (written > entry.size) throw IOException("Bundled model size mismatch")
                            destination.write(block, 0, count)
                        }
                        if (written != entry.size) throw IOException("Incomplete bundled model")
                    }
                }
                if (sha256(output, isCancelled) != entry.sha256) throw IOException("Bundled model hash mismatch")
            }
            checkCancellation(isCancelled)
            File(temporary, READY).writeText(MODEL_SHA)
            // A stale/corrupt public model is replaceable; notes and Keystore are untouched.
            removePublicModel(target)
            if (!temporary.renameTo(target)) throw IOException("Cannot publish bundled model")
            checkCancellation(isCancelled)
            target
        } finally {
            removePublicModel(temporary)
        }
    }

    private fun readManifest(): List<Entry> {
        val bytes = context.assets.open("model-manifest.json").use { it.readNBytes(64 * 1024 + 1) }
        if (bytes.size > 64 * 1024) throw IOException("Model manifest exceeds limit")
        val manifest = JSONObject(bytes.toString(Charsets.UTF_8))
        if (manifest.length() != 3 || manifest.getInt("version") != 1 ||
            manifest.getString("archiveSha256") != MODEL_SHA) throw IOException("Unsupported model manifest")
        val files = manifest.getJSONArray("files")
        if (files.length() != 14) throw IOException("Unexpected model file count")
        val entries = (0 until files.length()).map { index ->
            val entry = files.getJSONObject(index)
            if (entry.length() != 3) throw IOException("Unexpected model fields")
            val path = entry.getString("path")
            if (path.isEmpty() || path.startsWith('/') || path.split('/').any { it.isEmpty() || it == "." || it == ".." } ||
                !path.matches(Regex("[A-Za-z0-9._/-]+"))) throw IOException("Invalid model member path")
            val size = entry.getLong("size")
            val hash = entry.getString("sha256")
            if (size < 0 || size > MAX_BYTES || !hash.matches(Regex("[a-f0-9]{64}"))) {
                throw IOException("Invalid model file metadata")
            }
            Entry(path, size, hash)
        }
        if (entries.map { it.path }.toSet().size != entries.size || entries.sumOf { it.size } > MAX_BYTES) {
            throw IOException("Invalid model manifest bounds")
        }
        return entries
    }

    private fun verify(directory: File, entries: List<Entry>, isCancelled: () -> Boolean): Boolean =
        entries.all { entry ->
            checkCancellation(isCancelled)
            val file = File(directory, entry.path)
            file.isFile && file.length() == entry.size && sha256(file, isCancelled) == entry.sha256
        }

    private fun sha256(file: File, isCancelled: () -> Boolean): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { source ->
            val block = ByteArray(64 * 1024)
            while (true) {
                checkCancellation(isCancelled)
                val count = source.read(block)
                if (count < 0) break
                digest.update(block, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun removePublicModel(directory: File) {
        if (directory.exists() && !directory.deleteRecursively()) throw IOException("Cannot clean public model directory")
    }

    companion object {
        internal const val MODEL_SHA = "961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4"
        private const val READY = ".ready"
        private const val MAX_BYTES = 160L * 1024 * 1024
        private val LOCK = Any()

        internal fun checkCancellation(isCancelled: () -> Boolean) {
            if (isCancelled()) throw CancellationException("Dictation cancelled")
        }
    }
}
