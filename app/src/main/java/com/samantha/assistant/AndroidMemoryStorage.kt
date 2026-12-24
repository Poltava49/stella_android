package com.samantha.assistant

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.samantha.core.MemoryError
import com.samantha.core.MemoryException
import com.samantha.core.MemoryNote
import com.samantha.core.MemoryRepository
import com.samantha.core.MemoryStorage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypted, bounded snapshot. Repository transactions share this adapter's process lock. */
class AndroidMemoryStorage(context: Context) : MemoryStorage {
    private val file = File(context.applicationContext.noBackupFilesDir, FILE_NAME)
    private val atomicFile = AtomicFile(file)

    fun repository() = MemoryRepository(this, LOCK)

    override fun read(): List<MemoryNote> = synchronized(LOCK) {
        storageOperation { readLocked() }
    }

    override fun write(notes: List<MemoryNote>) = synchronized(LOCK) {
        storageOperation {
            validate(notes)
            // Fail closed on existing unreadable data, including a missing Keystore key.
            readLocked()
            val plaintext = encode(notes)
            try {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, key(allowCreate = true))
                check(cipher.iv.size == IV_BYTES)
                cipher.updateAAD(HEADER)
                val encrypted = HEADER + cipher.iv + cipher.doFinal(plaintext)
                check(encrypted.size <= MAX_FILE_BYTES)
                var stream: FileOutputStream? = null
                try {
                    stream = atomicFile.startWrite()
                    stream.write(encrypted)
                    atomicFile.finishWrite(stream)
                    stream = null
                } catch (failure: Exception) {
                    stream?.let { atomicFile.failWrite(it) }
                    throw failure
                }
            } finally {
                plaintext.fill(0)
            }
        }
    }

    private fun readLocked(): List<MemoryNote> {
        val backup = File(file.path + ".bak")
        val pending = File(file.path + ".new")
        if (!file.exists() && !backup.exists()) {
            check(!pending.exists()) { "An unconfirmed memory snapshot exists" }
            return emptyList()
        }
        val encrypted = atomicFile.openRead().use { input ->
            // Bound allocation even if an externally damaged file is larger than expected.
            val bytes = input.readNBytes(MAX_FILE_BYTES + 1)
            check(bytes.size <= MAX_FILE_BYTES)
            bytes
        }
        check(encrypted.size >= HEADER.size + IV_BYTES + TAG_BYTES)
        check(encrypted.copyOfRange(0, HEADER.size).contentEquals(HEADER))
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val iv = encrypted.copyOfRange(HEADER.size, HEADER.size + IV_BYTES)
        cipher.init(Cipher.DECRYPT_MODE, key(allowCreate = false), GCMParameterSpec(128, iv))
        cipher.updateAAD(HEADER)
        val plaintext = cipher.doFinal(encrypted, HEADER.size + IV_BYTES,
            encrypted.size - HEADER.size - IV_BYTES)
        return try {
            decode(plaintext)
        } finally {
            plaintext.fill(0)
        }
    }

    private fun key(allowCreate: Boolean): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val existing = store.getKey(KEY_ALIAS, null)
        if (existing != null) return existing as SecretKey
        check(allowCreate) { "Memory key is unavailable" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build())
        }.generateKey()
    }

    private fun encode(notes: List<MemoryNote>): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            output.writeInt(notes.size)
            notes.forEach { note ->
                output.writeUTF(note.id)
                output.writeLong(note.createdAtEpochMillis)
                // Modified UTF-8 preserves every UTF-16 code unit, including lone surrogates.
                output.writeUTF(note.text)
            }
        }
        return bytes.toByteArray()
    }

    private fun decode(bytes: ByteArray): List<MemoryNote> =
        DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            val count = input.readInt()
            check(count in 0..MAX_NOTES)
            val notes = List(count) {
                MemoryNote(input.readUTF(), input.readLong(), input.readUTF())
            }
            check(input.read() == -1) { "Unexpected memory fields" }
            validate(notes)
            notes
        }

    private fun validate(notes: List<MemoryNote>) {
        check(notes.size <= MAX_NOTES)
        check(notes.map { it.id.lowercase(Locale.ROOT) }.toSet().size == notes.size)
        notes.forEach { note ->
            check(UUID.fromString(note.id).toString().equals(note.id, ignoreCase = true))
            check(note.createdAtEpochMillis >= 0)
            check(note.text.isNotBlank() && note.text.length <= MAX_TEXT_UNITS)
        }
    }

    private inline fun <T> storageOperation(operation: () -> T): T = try {
        operation()
    } catch (failure: MemoryException) {
        throw failure
    } catch (failure: Exception) {
        throw MemoryException(MemoryError.STORAGE, failure)
    }

    companion object {
        internal const val FILE_NAME = "samantha-memory-v1.bin"
        internal const val KEY_ALIAS = "samantha.memory.v1"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val MAX_FILE_BYTES = 2 * 1024 * 1024
        private const val MAX_NOTES = 100
        private const val MAX_TEXT_UNITS = 4000
        private const val IV_BYTES = 12
        private const val TAG_BYTES = 16
        private val HEADER = byteArrayOf(0x53, 0x41, 0x4D, 0x4D, 1)
        private val LOCK = Any()
    }
}
