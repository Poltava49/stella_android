package com.samantha.assistant

import android.content.Context
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.system.Os
import android.system.OsConstants
import com.samantha.core.WebSearchController.Code
import com.samantha.core.WebSearchController.Outcome
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Private, revisioned storage. Corruption never grants permission to reset credentials. */
internal class AndroidWebSearchCredentialStore(
    context: Context,
    private val fileOverride: File? = null,
    private val alias: String = "samantha.websearch.credentials.v1",
    private val syncFile: (FileDescriptor) -> Unit = { it.sync() },
    private val syncParent: (File) -> Unit = { syncDirectory(it) },
    private val writeEnvelope: (FileOutputStream, ByteArray) -> Unit = { stream, envelope -> stream.write(envelope) },
) : WebSearchCredentialStore {
    private class Record(val configured: Boolean, val revision: Long, val key: ByteArray) {
        fun erase() { key.fill(0) }
        override fun toString() = "CredentialRecord"
    }
    private val appContext = context.applicationContext
    private val file by lazy { fileOverride ?: File(appContext.noBackupFilesDir, "web-search-credentials-v1") }
    private val atomic by lazy { AtomicFile(file) }
    override fun status(): CredentialResult<CredentialStatus> = synchronized(lock) {
        worker()
        try {
            val record = read()
            try { CredentialResult.Success(CredentialStatus(record.configured, record.revision)) }
            finally { record.erase() }
        } catch (_: Exception) { CredentialResult.Failure }
    }
    override fun replace(value: CharArray): CredentialResult<CredentialStatus> {
        try {
            worker()
            if (value.size !in 1..512 || value.any { it.code !in 0x21..0x7e }) return CredentialResult.Failure
            val bytes = ByteArray(value.size) { value[it].code.toByte() }
            return try { mutate(true, bytes) } finally { bytes.fill(0) }
        } finally { value.fill('\u0000') }
    }
    override fun delete(): CredentialResult<CredentialStatus> {
        worker()
        return mutate(false, ByteArray(0))
    }
    override fun readForRevision(expectedRevision: Long, use: (CharArray) -> Outcome): Outcome {
        worker()
        // Network IO must not retain this lock; the coordinator owns mutation serialization.
        val record = synchronized(lock) {
            try { read() } catch (_: Exception) { return Outcome.Failure(Code.CredentialStorageError) }
        }
        try {
            if (record.revision != expectedRevision) return Outcome.Cancelled
            if (!record.configured) return Outcome.Failure(Code.SetupRequired)
            val chars = CharArray(record.key.size) { record.key[it].toInt().toChar() }
            return try { use(chars) } finally { chars.fill('\u0000') }
        } finally { record.erase() }
    }
    private fun mutate(configured: Boolean, bytes: ByteArray): CredentialResult<CredentialStatus> = synchronized(lock) {
        try {
            val previous = read()
            val revision = try { Math.addExact(previous.revision, 1) } finally { previous.erase() }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            // Keystore supplies the fresh provider-generated randomized IV.
            cipher.init(Cipher.ENCRYPT_MODE, encryptionKey(create = true))
            val iv = cipher.iv
            check(iv.size == 12)
            cipher.updateAAD(metadata(configured, revision))
            val encrypted = cipher.doFinal(bytes)
            val envelope = ByteBuffer.allocate(25 + iv.size + encrypted.size)
                .putInt(MAGIC).putInt(VERSION).putLong(revision).put(if (configured) 1.toByte() else 0.toByte())
                .putInt(iv.size).putInt(encrypted.size).put(iv).put(encrypted).array()
            check(envelope.size <= MAX_FILE)
            val parent = checkNotNull(file.parentFile)
            check(parent.isDirectory || parent.mkdirs())
            val stream = atomic.startWrite()
            try { writeEnvelope(stream, envelope); syncFile(stream.fd); atomic.finishWrite(stream) }
            catch (failure: Exception) { atomic.failWrite(stream); throw failure }
            // AtomicFile logs some sync failures; explicitly require data and rename durability.
            syncParent(parent)
            // Authentication and exact readback remain necessary after both successful syncs.
            val actual = read()
            try {
                if (actual.revision != revision || actual.configured != configured ||
                    !MessageDigest.isEqual(actual.key, bytes)) return CredentialResult.Failure
                CredentialResult.Success(CredentialStatus(configured, revision))
            } finally { actual.erase() }
        } catch (_: Exception) { CredentialResult.Failure }
    }
    private fun read(): Record {
        if (!file.exists() && !File(file.path + ".bak").exists()) return Record(false, 0, ByteArray(0))
        val envelope = atomic.openRead().use { stream ->
            check(stream.channel.size() <= MAX_FILE)
            val data = stream.readNBytes(MAX_FILE + 1)
            check(data.size <= MAX_FILE)
            data
        }
        val input = DataInputStream(ByteArrayInputStream(envelope))
        check(input.readInt() == MAGIC && input.readInt() == VERSION)
        val revision = input.readLong()
        check(revision >= 1)
        val configured = when (input.readUnsignedByte()) { 0 -> false; 1 -> true; else -> error("Credential format") }
        val ivLength = input.readInt()
        val length = input.readInt()
        check(ivLength == 12 && length in 16..528 && input.available() == ivLength + length)
        val iv = ByteArray(ivLength).also { input.readFully(it) }
        val encrypted = ByteArray(length).also { input.readFully(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, encryptionKey(create = false), GCMParameterSpec(128, iv))
        cipher.updateAAD(metadata(configured, revision))
        val plain = cipher.doFinal(encrypted)
        try {
            check(if (configured) plain.size in 1..512 && plain.all { it.toInt() in 0x21..0x7e } else plain.isEmpty())
            return Record(configured, revision, plain)
        } catch (failure: Exception) { plain.fill(0); throw failure }
    }
    private fun encryptionKey(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (store.containsAlias(alias)) return store.getKey(alias, null) as SecretKey
        check(create)
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }
    private fun metadata(configured: Boolean, revision: Long): ByteArray = ByteBuffer.allocate(17)
        .putInt(MAGIC).putInt(VERSION).putLong(revision).put(if (configured) 1.toByte() else 0.toByte()).array()
    private fun worker() { check(Looper.myLooper() != Looper.getMainLooper()) { "Credential IO requires worker" } }
    override fun toString() = "AndroidWebSearchCredentialStore"
    private companion object {
        fun syncDirectory(directory: File) {
            check(directory.isDirectory)
            val descriptor = Os.open(directory.path, OsConstants.O_RDONLY, 0)
            try { Os.fsync(descriptor) } finally { Os.close(descriptor) }
        }
        val lock = Any()
        const val MAGIC = 0x53574331
        const val VERSION = 1
        const val MAX_FILE = 4096
    }
}
