package com.samantha.assistant

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.MemoryError
import com.samantha.core.MemoryException
import com.samantha.core.MemoryNote
import java.io.File
import java.security.KeyStore
import java.util.Locale
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic data only. Orchestrator clears package data between these independent cases. */
@RunWith(AndroidJUnit4::class)
class AndroidMemoryStorageTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = File(context.noBackupFilesDir, AndroidMemoryStorage.FILE_NAME)
    private val store get() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    @Before
    fun requireIsolatedTestData() {
        assertFalse("Orchestrator must clear the previous test snapshot", file.exists())
    }

    @Test
    fun encryptedSnapshotReopensAndDeletionPersists() {
        val text = "  SyntheticMemorySentinel_4d2b37f3\nКлючи в верхнем ящике 🔑\uD800  "
        val note = MemoryNote(UUID.randomUUID().toString(), 1_700_000_000_001L, text)
        AndroidMemoryStorage(context).repository().save(note)

        val reopened = AndroidMemoryStorage(context)
        assertEquals(listOf(note), reopened.read())
        assertEquals(listOf(note), reopened.repository().search("КЛЮЧИ"))
        val snapshots = context.noBackupFilesDir.listFiles().orEmpty().filter {
            it.name.startsWith(AndroidMemoryStorage.FILE_NAME)
        }
        assertTrue(snapshots.isNotEmpty())
        snapshots.forEach { snapshot ->
            assertFalse("Open control text must not be written to disk",
                snapshot.readBytes().toString(Charsets.UTF_8).contains("SyntheticMemorySentinel_4d2b37f3"))
        }
        reopened.repository().delete(note.id)
        assertTrue(AndroidMemoryStorage(context).read().isEmpty())
    }

    @Test
    fun uppercaseUuidRoundTripsAndCaseOnlyDuplicateIsRejected() {
        val note = MemoryNote("A2C73A1F-4FBB-4D56-8BC6-F8076910BB14",
            1_700_000_000_003L, "Synthetic uppercase UUID snapshot")
        val storage = AndroidMemoryStorage(context)
        storage.repository().save(note)
        assertEquals(listOf(note), AndroidMemoryStorage(context).read())
        val lowercaseNote = note.copy(id = note.id.lowercase(Locale.ROOT))
        storage.repository().save(lowercaseNote)
        assertEquals("Case-only retry must not duplicate a UUID", listOf(note), storage.read())
        val original = file.readBytes()
        assertStorageFailure { storage.write(listOf(note, lowercaseNote)) }
        assertArrayEquals(original, file.readBytes())
    }

    @Test
    fun rewritingSnapshotUsesFreshProviderIv() {
        val note = note("Synthetic repeated snapshot")
        val storage = AndroidMemoryStorage(context)
        storage.write(listOf(note))
        val first = file.readBytes()
        storage.write(listOf(note))
        val second = file.readBytes()
        assertFalse("Provider must choose a fresh IV for each write",
            first.copyOfRange(5, 17).contentEquals(second.copyOfRange(5, 17)))
        assertEquals(listOf(note), AndroidMemoryStorage(context).read())
    }

    @Test
    fun damagedSnapshotIsRejectedAndNeverReplacedBySave() {
        val storage = AndroidMemoryStorage(context)
        storage.repository().save(note("Synthetic intact snapshot"))
        val damaged = file.readBytes().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }
        file.writeBytes(damaged)
        assertStorageFailure { AndroidMemoryStorage(context).read() }
        assertStorageFailure { storage.repository().save(note("Synthetic refused replacement")) }
        assertArrayEquals(damaged, file.readBytes())
    }

    @Test
    fun unknownHeaderIsRejectedWithoutReplacingTheFile() {
        val storage = AndroidMemoryStorage(context)
        storage.repository().save(note("Synthetic versioned snapshot"))
        val unsupported = file.readBytes().apply { this[4] = 2 }
        file.writeBytes(unsupported)
        assertStorageFailure { storage.read() }
        assertStorageFailure { storage.write(listOf(note("Synthetic refused version overwrite"))) }
        assertArrayEquals(unsupported, file.readBytes())
    }

    @Test
    fun missingKeyDoesNotCreateAnotherKeyOrOverwriteExistingSnapshot() {
        val storage = AndroidMemoryStorage(context)
        storage.repository().save(note("Synthetic inaccessible snapshot"))
        val original = file.readBytes()
        store.deleteEntry(AndroidMemoryStorage.KEY_ALIAS)
        assertStorageFailure { AndroidMemoryStorage(context).read() }
        assertStorageFailure { storage.repository().save(note("Synthetic refused key replacement")) }
        assertFalse(store.containsAlias(AndroidMemoryStorage.KEY_ALIAS))
        assertArrayEquals(original, file.readBytes())
    }

    @Test
    fun oversizedSnapshotFailsBeforeDecryptionAndRemainsUnchanged() {
        file.writeBytes(ByteArray(2 * 1024 * 1024 + 1))
        assertStorageFailure { AndroidMemoryStorage(context).read() }
        assertEquals(2 * 1024 * 1024 + 1L, file.length())
    }

    private fun note(text: String) = MemoryNote(UUID.randomUUID().toString(), 1_700_000_000_002L, text)

    private fun assertStorageFailure(operation: () -> Unit) {
        val failure = assertThrows(MemoryException::class.java) { operation() }
        assertEquals(MemoryError.STORAGE, failure.reason)
    }
}
