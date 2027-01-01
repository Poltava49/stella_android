package com.samantha.assistant

import android.content.Context
import android.os.StatFs
import android.system.Os
import android.system.OsConstants
import android.util.JsonReader
import android.util.JsonToken
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.concurrent.CancellationException

internal fun interface TinyAsrAssetSource { fun open(member: String): InputStream }
internal interface TinyAsrInstallIo {
    fun availableBytes(parent: File): Long
    fun rename(source: File, target: File): Boolean
    fun syncFile(output: FileOutputStream)
    fun syncDirectory(directory: File)
}
internal class AndroidTinyAsrInstallIo : TinyAsrInstallIo {
    override fun availableBytes(parent: File): Long = StatFs(parent.absolutePath).availableBytes
    override fun rename(source: File, target: File): Boolean = source.renameTo(target)
    override fun syncFile(output: FileOutputStream) = output.fd.sync()
    override fun syncDirectory(directory: File) {
        val fd = Os.open(directory.absolutePath,
            OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW, 0)
        var primary: Throwable? = null
        try {
            if (!OsConstants.S_ISDIR(Os.fstat(fd).st_mode)) throw IOException("Not a TinyASR directory")
            Os.fsync(fd)
        }
        catch (failure: Throwable) { primary = failure; throw failure }
        finally {
            try { Os.close(fd) }
            catch (cleanup: Throwable) {
                if (primary == null) throw cleanup
                try { primary.addSuppressed(cleanup) } catch (_: Throwable) { }
            }
        }
    }
}
internal class TinyAsrInstallOutcomeUnknown : IOException("TinyASR disk outcome requires inspection")
private class AndroidTinyAsrAssets(private val context: Context) : TinyAsrAssetSource {
    override fun open(member: String): InputStream {
        if (member !in setOf("asr.tzf", "vad.onnx", "manifest.json", "ready.json", ".tinyasr-owned-v1"))
            throw IOException("Invalid TinyASR asset member")
        return context.assets.open("tinyasr/pair/$member")
    }
}

/** Fixed pinned pair installer; model-use admission remains with the actual caller. */
internal class TinyAsrModelAssets(
    privateRoot: File,
    private val assets: TinyAsrAssetSource,
    private val io: TinyAsrInstallIo,
) {
    constructor(context: Context) : this(context.applicationContext.noBackupFilesDir,
        AndroidTinyAsrAssets(context.applicationContext), AndroidTinyAsrInstallIo())

    private val suppliedRoot = privateRoot
    private var uncertain = false
    private var failures = arrayOfNulls<Throwable>(16)
    private var failureCount = 0

    fun prepare(cancelled: () -> Boolean): TinyAsrModelFiles = synchronized(LOCK) {
        if (uncertain) throw TinyAsrInstallOutcomeUnknown()
        failures = arrayOfNulls(16)
        failureCount = 0
        var stage: File? = null
        var createdMask = 0
        try {
            checkCancelled(cancelled)
            if (!Files.isDirectory(suppliedRoot.toPath(), NOFOLLOW_LINKS)) throw IOException("Invalid TinyASR private root")
            val root = suppliedRoot.canonicalFile
            val current = File(root, "tinyasr-pair-v1")
            val staging = File(root, ".tinyasr-pair-v1.stage")
            val previous = File(root, ".tinyasr-pair-v1.previous")
            if (exists(staging) || exists(previous)) throw TinyAsrInstallOutcomeUnknown()
            val scratch = ByteArray(32768)
            val manifest = readAsset("manifest.json", cancelled)
            if (sha(manifest) != MANIFEST_SHA) throw IOException("Unexpected TinyASR manifest")
            // Exact manifest bytes fix the complete closed schema and all frozen raw pins.
            val marker = readAsset(MARKER, cancelled)
            if (!marker.contentEquals(MARKER_BYTES)) throw IOException("Invalid TinyASR asset owner")
            val ready = readAsset("ready.json", cancelled)
            verifyReady(ready)
            if (exists(current)) {
                verify(current, scratch, cancelled)
                checkCancelled(cancelled)
                return@synchronized TinyAsrModelFiles(File(current, "asr.tzf"), File(current, "vad.onnx"))
            }
            // Valid current is reused, corrupt current refused. Fixed pins have no update entry.
            if (io.availableBytes(root) < ASR_BYTES + VAD_BYTES + manifest.size + marker.size + ready.size + RESERVE) {
                throw IOException("Insufficient space for TinyASR pair")
            }
            checkCancelled(cancelled)
            if (!staging.mkdir()) throw IOException("Cannot create TinyASR stage")
            stage = staging
            fun write(member: String, action: (FileOutputStream) -> Unit) {
                val fd = Os.open(File(staging, member).absolutePath,
                    OsConstants.O_WRONLY or OsConstants.O_CREAT or OsConstants.O_EXCL or OsConstants.O_NOFOLLOW, 384)
                createdMask = createdMask or (1 shl MEMBERS.indexOf(member))
                var output: FileOutputStream? = null
                try {
                    val created = FileOutputStream(fd)
                    output = created
                    using(created) { destination ->
                        action(destination)
                        destination.flush()
                        try { io.syncFile(destination) }
                        catch (failure: Throwable) { uncertain = true; throw failure }
                    }
                } catch (failure: Throwable) {
                    record(failure)
                    throw failure
                } finally {
                    if (output == null) {
                        try { Os.close(fd) }
                        catch (failure: Throwable) { uncertain = true; record(failure); throw failure }
                    }
                }
            }
            write(MARKER) { it.write(marker) }
            for (entry in PAYLOADS) {
                checkCancelled(cancelled)
                using(assets.open(entry.name)) { input ->
                    write(entry.name) { output -> copy(input, output, entry, scratch, cancelled) }
                }
            }
            write("manifest.json") { it.write(manifest) }
            write("ready.json") { it.write(ready) }
            verify(staging, scratch, cancelled)
            checkCancelled(cancelled)
            sync(staging)
            val identity = attributes(staging).fileKey()
            if (identity == null) { uncertain = true; throw TinyAsrInstallOutcomeUnknown() }
            if (exists(current) || exists(previous)) { uncertain = true; throw TinyAsrInstallOutcomeUnknown() }
            uncertain = true // Until addressed postconditions resolve the publication attempt.
            val renamed = try { io.rename(staging, current) }
                catch (failure: Throwable) { uncertain = true; throw failure }
            if (!renamed) {
                if (exists(current) || !exists(staging) || attributes(staging).fileKey() != identity) {
                    uncertain = true
                    throw TinyAsrInstallOutcomeUnknown()
                }
                uncertain = false // Confirmed unchanged stage identity and absent target.
                throw IOException("Cannot publish TinyASR pair")
            }
            if (exists(staging) || !exists(current) || attributes(current).fileKey() != identity) {
                uncertain = true
                throw TinyAsrInstallOutcomeUnknown()
            }
            stage = null // Current is never removed if a subsequent guard or durability step fails.
            sync(root)
            uncertain = false
            verify(current, scratch, cancelled)
            checkCancelled(cancelled)
            TinyAsrModelFiles(File(current, "asr.tzf"), File(current, "vad.onnx"))
        } catch (failure: Throwable) {
            record(failure)
            if (failure is TinyAsrInstallOutcomeUnknown) uncertain = true
            if (stage != null && !uncertain) {
                try { removeStage(checkNotNull(stage), createdMask) }
                catch (cleanup: Throwable) { uncertain = true; record(cleanup) }
            }
            val primary = (0 until failureCount).firstOrNull { failures[it] is Error }
                ?.let { checkNotNull(failures[it]) } ?: failure
            for (index in 0 until failureCount) {
                val other = failures[index]
                if (other != null && other !== primary) {
                    try { primary.addSuppressed(other) } catch (_: Throwable) { }
                }
            }
            throw primary
        }
    }

    private fun copy(input: InputStream, output: FileOutputStream, entry: Payload,
        scratch: ByteArray, cancelled: () -> Boolean) {
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        while (true) {
            checkCancelled(cancelled)
            val count = input.read(scratch)
            if (count < 0) break
            if (count == 0 || count > scratch.size || count > entry.bytes - total) throw IOException("TinyASR payload size mismatch")
            output.write(scratch, 0, count)
            digest.update(scratch, 0, count)
            total += count
        }
        if (total != entry.bytes || hex(digest.digest()) != entry.hash) throw IOException("TinyASR payload integrity failure")
        checkCancelled(cancelled)
    }

    private fun verify(directory: File, scratch: ByteArray, cancelled: () -> Boolean) {
        if (!attributes(directory).isDirectory) throw IOException("Invalid TinyASR directory")
        val names = inventory(directory)
        if (names != MEMBERS.toSet()) throw IOException("Invalid TinyASR inventory")
        for (name in names) regular(File(directory, name))
        if (!readFile(File(directory, MARKER), cancelled).contentEquals(MARKER_BYTES)) throw IOException("Invalid TinyASR owner")
        if (sha(readFile(File(directory, "manifest.json"), cancelled)) != MANIFEST_SHA) throw IOException("Unexpected TinyASR manifest")
        verifyReady(readFile(File(directory, "ready.json"), cancelled))
        for (entry in PAYLOADS) {
            val file = File(directory, entry.name)
            if (attributes(file).size() != entry.bytes) throw IOException("Invalid TinyASR payload size")
            using(openRegular(file)) { input ->
                val digest = MessageDigest.getInstance("SHA-256")
                var total = 0L
                while (true) {
                    checkCancelled(cancelled)
                    val count = input.read(scratch)
                    if (count < 0) break
                    if (count == 0 || count > scratch.size || count > entry.bytes - total) throw IOException("Invalid TinyASR payload size")
                    digest.update(scratch, 0, count)
                    total += count
                }
                if (total != entry.bytes || hex(digest.digest()) != entry.hash) throw IOException("Invalid TinyASR payload hash")
            }
        }
    }

    private fun readAsset(name: String, cancelled: () -> Boolean): ByteArray =
        using(assets.open(name)) { readSmall(it, cancelled) }
    private fun readFile(file: File, cancelled: () -> Boolean): ByteArray =
        using(openRegular(file)) { readSmall(it, cancelled) }
    private fun readSmall(input: InputStream, cancelled: () -> Boolean): ByteArray {
        val bytes = ByteArray(4097)
        var total = 0
        while (true) {
            checkCancelled(cancelled)
            val count = input.read(bytes, total, bytes.size - total)
            if (count < 0) break
            if (count == 0) throw IOException("Invalid TinyASR metadata stream")
            total += count
            if (total > 4096) throw IOException("TinyASR metadata exceeds limit")
        }
        return bytes.copyOf(total)
    }

    private fun verifyReady(bytes: ByteArray) {
        val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        using(JsonReader(StringReader(text))) { reader ->
            reader.isLenient = false
            val names = HashSet<String>()
            reader.beginObject()
            while (reader.hasNext()) {
                val name = reader.nextName()
                if (!names.add(name)) throw IOException("Duplicate TinyASR ready field")
                when (name) {
                    "manifestSha256" -> if (reader.peek() != JsonToken.STRING || reader.nextString() != MANIFEST_SHA)
                        throw IOException("Invalid TinyASR ready fingerprint")
                    "version" -> if (reader.peek() != JsonToken.NUMBER || reader.nextString() != "1")
                        throw IOException("Invalid TinyASR ready version")
                    else -> throw IOException("Unknown TinyASR ready field")
                }
            }
            reader.endObject()
            if (names != setOf("manifestSha256", "version") || reader.peek() != JsonToken.END_DOCUMENT)
                throw IOException("Invalid TinyASR ready schema")
        }
    }

    private fun inventory(directory: File): Set<String> {
        val result = HashSet<String>()
        using(Files.newDirectoryStream(directory.toPath())) { entries ->
            for (entry in entries) {
                if (result.size == MEMBERS.size) throw IOException("TinyASR inventory exceeds limit")
                result.add(entry.fileName.toString())
            }
        }
        return result
    }

    private fun removeStage(stage: File, createdMask: Int) {
        if (!attributes(stage).isDirectory) throw IOException("Unknown TinyASR stage type")
        val names = inventory(stage)
        for (name in names) {
            val index = MEMBERS.indexOf(name)
            if (index < 0 || (createdMask and (1 shl index)) == 0) throw IOException("Unowned TinyASR stage entry")
            regular(File(stage, name))
        }
        // Only entries actually created by this invocation, with the owner marker removed last.
        for (name in MEMBERS) {
            if (name in names && !File(stage, name).delete()) throw IOException("Cannot clean TinyASR stage entry")
        }
        if (!stage.delete()) throw IOException("Cannot clean TinyASR stage")
    }

    private fun openRegular(file: File): InputStream {
        regular(file)
        val fd = Os.open(file.absolutePath, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW, 0)
        return try { FileInputStream(fd) }
        catch (failure: Throwable) {
            record(failure)
            try { Os.close(fd) } catch (cleanup: Throwable) { uncertain = true; record(cleanup) }
            throw failure
        }
    }
    private fun attributes(file: File): BasicFileAttributes =
        Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
    private fun regular(file: File) {
        if (!attributes(file).isRegularFile) throw IOException("Invalid TinyASR file type")
    }
    private fun exists(file: File): Boolean = try { attributes(file); true }
        catch (_: NoSuchFileException) { false }
    private fun sync(directory: File) {
        try { io.syncDirectory(directory) }
        catch (failure: Throwable) { uncertain = true; throw failure }
    }
    private fun checkCancelled(cancelled: () -> Boolean) {
        if (cancelled()) throw CancellationException("TinyASR installation cancelled")
    }
    private fun record(failure: Throwable) {
        for (index in 0 until failureCount) if (failures[index] === failure) return
        if (failureCount < failures.size) failures[failureCount++] = failure
    }
    private inline fun <T : Closeable, R> using(resource: T, action: (T) -> R): R {
        var primary: Throwable? = null
        try { return action(resource) }
        catch (failure: Throwable) { primary = failure; record(failure); throw failure }
        finally {
            try { resource.close() }
            catch (cleanup: Throwable) {
                uncertain = true
                record(cleanup)
                if (primary == null || (cleanup is Error && primary !is Error)) throw cleanup
                try { primary?.addSuppressed(cleanup) } catch (_: Throwable) { }
            }
        }
    }
    private fun sha(bytes: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(bytes))
    private fun hex(bytes: ByteArray): String = buildString(64) {
        for (byte in bytes) {
            val value = byte.toInt() and 255
            append("0123456789abcdef"[value ushr 4])
            append("0123456789abcdef"[value and 15])
        }
    }
    private data class Payload(val name: String, val bytes: Long, val hash: String)
    private companion object {
        val LOCK = Any()
        const val RESERVE = 32L * 1024 * 1024
        const val ASR_BYTES = 38257705L
        const val VAD_BYTES = 2204103L
        const val MANIFEST_SHA = "4adb0ae30e7d4cdd10f59de2caaff8b21dc97615cc4cfb9cdadf70ac7ba11857"
        const val MARKER = ".tinyasr-owned-v1"
        val MARKER_BYTES = "samantha-tinyasr-assets-v1\n".toByteArray(Charsets.UTF_8)
        val MEMBERS = listOf("asr.tzf", "vad.onnx", "manifest.json", "ready.json", MARKER)
        val PAYLOADS = listOf(
            Payload("asr.tzf", ASR_BYTES, "78ab8bfdf294829dcc804ec9403283bb9ce4e69483ea59812c49ea5934b7ee69"),
            Payload("vad.onnx", VAD_BYTES, "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"),
        )
    }
}
