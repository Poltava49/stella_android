package com.samantha.assistant

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.samantha.core.WebSearchController.Outcome
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.security.KeyStore
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class WebSearchCredentialStoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val suffix = UUID.randomUUID().toString()
    private val alias = "samantha.websearch.test.$suffix"
    private val file = File(context.noBackupFilesDir, "web-test-$suffix")
    private fun store() = AndroidWebSearchCredentialStore(context, file, alias)
    private fun success(value: CredentialResult<CredentialStatus>): CredentialStatus {
        assertTrue(value is CredentialResult.Success)
        return (value as CredentialResult.Success).value
    }
    @Before fun ensureWorker() { assertNotEquals(android.os.Looper.getMainLooper(), android.os.Looper.myLooper()) }
    @After fun cleanup() {
        file.delete(); File(file.path + ".bak").delete(); File(file.path + ".new").delete()
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (keys.containsAlias(alias)) keys.deleteEntry(alias)
    }
    @Test fun encryptedDurableRevisionFreshIvTombstoneAndReopen() {
        val initial = success(store().status())
        assertFalse(initial.configured); assertEquals(0L, initial.revision)
        val input = "synthetic-test-key".toCharArray()
        val first = success(store().replace(input))
        assertTrue(input.all { it == '\u0000' })
        assertTrue(first.configured); assertEquals(1L, first.revision)
        val firstBytes = file.readBytes()
        assertFalse(String(firstBytes, Charsets.ISO_8859_1).contains("synthetic-test-key"))
        var retained: CharArray? = null
        assertSame(Outcome.Empty, store().readForRevision(1) { chars ->
            assertArrayEquals("synthetic-test-key".toCharArray(), chars); retained = chars; Outcome.Empty
        })
        assertTrue(retained!!.all { it == '\u0000' })
        assertSame(Outcome.Cancelled, store().readForRevision(0) { fail("stale revision callback"); Outcome.Empty })
        val second = success(store().replace("synthetic-test-key".toCharArray()))
        assertEquals(2L, second.revision)
        val secondBytes = file.readBytes()
        assertFalse(firstBytes.copyOfRange(25, 37).contentEquals(secondBytes.copyOfRange(25, 37)))
        val deleted = success(store().delete())
        assertFalse(deleted.configured); assertEquals(3L, deleted.revision)
        val reopened = success(store().status())
        assertFalse(reopened.configured); assertEquals(3L, reopened.revision)
        assertTrue(store().readForRevision(3) { fail("deleted callback"); Outcome.Empty } is Outcome.Failure)
        assertEquals(4L, success(store().replace("next-synthetic".toCharArray())).revision)
    }
    @Test fun invalidInputNeverMutatesPriorCredentialAndAlwaysErasesInput() {
        success(store().replace("old-test".toCharArray()))
        val baseline = file.readBytes()
        for (text in listOf("", "a b", "a\r", "a\n", "é", "x".repeat(513))) {
            val chars = text.toCharArray()
            assertSame(CredentialResult.Failure, store().replace(chars))
            assertTrue(chars.all { it == '\u0000' })
            assertArrayEquals(baseline, file.readBytes())
        }
        for (text in listOf("!", "~".repeat(512))) assertTrue(store().replace(text.toCharArray()) is CredentialResult.Success)
    }
    @Test fun authenticatedMetadataTagBoundsTrailingBytesAndMissingAliasFailWithoutOverwrite() {
        success(store().replace("test-key".toCharArray()))
        val valid = file.readBytes()
        val variants = listOf(
            valid.copyOf().also { it[16] = 0 },
            valid.copyOf().also { ByteBuffer.wrap(it).putLong(8, 99) },
            valid.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() },
            valid + byteArrayOf(1), ByteArray(4097), byteArrayOf(1),
        )
        for (bad in variants) {
            file.writeBytes(bad)
            assertSame(CredentialResult.Failure, store().status())
            assertSame(CredentialResult.Failure, store().replace("replacement".toCharArray()))
            assertSame(CredentialResult.Failure, store().delete())
            assertArrayEquals(bad, file.readBytes())
        }
        file.writeBytes(valid)
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
        assertSame(CredentialResult.Failure, store().status())
        assertSame(CredentialResult.Failure, store().replace("replacement".toCharArray()))
        assertArrayEquals(valid, file.readBytes())
    }
    @Test fun missingParentCannotProduceFalseSuccessOrLeakPrivateFailure() {
        file.writeText("obstacle")
        val child = AndroidWebSearchCredentialStore(context, File(file, "child"), alias)
        val input = "synthetic".toCharArray()
        assertSame(CredentialResult.Failure, child.replace(input))
        assertTrue(input.all { it == '\u0000' })
        assertFalse(child.toString().contains("synthetic"))
        assertEquals("obstacle", file.readText())
    }
    @Test fun explicitSyncFaultsNeverReportSuccessAndReconcileActualRevision() {
        success(store().replace("old-test".toCharArray()))
        val prior = file.readBytes()
        var attempts = 0
        val beforeRename = AndroidWebSearchCredentialStore(context, file, alias,
            syncFile = { descriptor -> assertTrue(descriptor.valid()); attempts++; throw java.io.SyncFailedException("controlled") })
        val input = "replacement".toCharArray()
        assertSame(CredentialResult.Failure, beforeRename.replace(input))
        assertTrue(input.all { it == '\u0000' }); assertEquals(1, attempts)
        assertArrayEquals(prior, file.readBytes()); assertEquals(1L, success(store().status()).revision)
        val afterRename = AndroidWebSearchCredentialStore(context, file, alias,
            syncParent = { attempts++; throw java.io.SyncFailedException("controlled") })
        assertSame(CredentialResult.Failure, afterRename.replace("replacement".toCharArray()))
        assertEquals(2, attempts)
        val actual = success(store().status())
        assertEquals(2L, actual.revision); assertTrue(actual.configured)
        assertSame(CredentialResult.Failure, afterRename.delete())
        assertEquals(3, attempts)
        val tombstone = success(store().status())
        assertEquals(3L, tombstone.revision); assertFalse(tombstone.configured)
        assertEquals(4L, success(store().replace("fresh-consent-key".toCharArray())).revision)
    }

    @Test fun syncOrderingUsesActualDescriptorsBeforeSuccessAndDelete() {
        val phases = ArrayList<String>()
        val durable = AndroidWebSearchCredentialStore(context, file, alias,
            syncFile = { descriptor -> assertTrue(descriptor.valid()); descriptor.sync(); phases.add("data") },
            syncParent = { directory ->
                assertTrue(file.isFile); phases.add("renamed")
                val fd = android.system.Os.open(directory.path,
                    android.system.OsConstants.O_RDONLY or android.system.OsConstants.O_DIRECTORY, 0)
                try { android.system.Os.fsync(fd); phases.add("directory") } finally { android.system.Os.close(fd) }
            })
        success(durable.replace("synthetic".toCharArray()))
        assertEquals(listOf("data", "renamed", "directory"), phases)
        phases.clear()
        assertFalse(success(durable.delete()).configured)
        assertEquals(listOf("data", "renamed", "directory"), phases)
    }
    @Test fun authenticatedMaximumRevisionCannotWrapOrOverwrite() {
        success(store().replace("test".toCharArray()))
        val key = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(alias, null)
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, key)
        val aad = ByteBuffer.allocate(17).putInt(0x53574331).putInt(1).putLong(Long.MAX_VALUE).put(1.toByte()).array()
        cipher.updateAAD(aad)
        val encrypted = cipher.doFinal("test".toByteArray(Charsets.US_ASCII))
        val bytes = ByteBuffer.allocate(25 + cipher.iv.size + encrypted.size)
            .put(aad).putInt(cipher.iv.size).putInt(encrypted.size).put(cipher.iv).put(encrypted).array()
        file.writeBytes(bytes)
        assertEquals(Long.MAX_VALUE, success(store().status()).revision)
        assertSame(CredentialResult.Failure, store().replace("new-test".toCharArray()))
        assertSame(CredentialResult.Failure, store().delete())
        assertArrayEquals(bytes, file.readBytes())
    }

}
