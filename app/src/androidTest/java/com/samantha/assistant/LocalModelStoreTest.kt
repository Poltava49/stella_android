package com.samantha.assistant

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalModelStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val bytes = "synthetic-model-only".toByteArray()
    private fun store(): LocalModelStore {
        val dir = File(context.noBackupFilesDir, "llm-store-test").apply { deleteRecursively(); mkdirs() }
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        return LocalModelStore(dir, LocalModelStore.Spec(bytes.size.toLong(), sha))
    }
    @Test fun atomicImportRejectsHashSizeAndOverflowAndPreservesPrevious() {
        val store = store()
        store.install(bytes.inputStream(), null) { false }
        listOf(ByteArray(bytes.size), bytes + byteArrayOf(1), bytes.copyOf(2)).forEach { invalid ->
            try { store.install(invalid.inputStream(), null) { false }; fail("Must reject") } catch (_: IOException) { }
            assertArrayEquals(bytes, store.modelFile.readBytes())
            assertFalse(File(store.modelFile.parentFile, "import.partial").exists())
        }
        try { store.install(bytes.inputStream(), 1) { false }; fail("Must reject declared size") } catch (_: IOException) { }
        store.verify { false }
        assertArrayEquals(bytes, store.modelFile.readBytes())
    }
    @Test fun cancelledAndBrokenReadRemovePartialAndKeepModel() {
        val store = store()
        store.install(bytes.inputStream(), null) { false }
        try { store.install(bytes.inputStream(), null) { true }; fail("Must cancel") } catch (_: CancellationException) { }
        val broken = object : ByteArrayInputStream(bytes) {
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int { throw IOException("fixture") }
        }
        try { store.install(broken, null) { false }; fail("Must fail") } catch (_: IOException) { }
        assertArrayEquals(bytes, store.modelFile.readBytes())
        assertFalse(File(store.modelFile.parentFile, "import.partial").exists())
    }
    @Test fun cancellationAtFinalPublicationCheckPreservesPreviousModel() {
        val store = store()
        store.install(bytes.inputStream(), null) { false }
        assertTrue(store.modelFile.setLastModified(1000L))
        var checks = 0
        try {
            store.install(bytes.inputStream(), null) { ++checks == 6 }
            fail("Must cancel immediately before atomic replacement")
        } catch (_: CancellationException) { }
        assertEquals(6, checks)
        assertEquals(1000L, store.modelFile.lastModified())
        assertArrayEquals(bytes, store.modelFile.readBytes())
        assertFalse(File(store.modelFile.parentFile, "import.partial").exists())
    }
    @Test fun cancelImmediatelyBeforeCommitGatePreservesPreviousModel() {
        val store = store()
        store.install(bytes.inputStream(), null) { false }
        assertTrue(store.modelFile.setLastModified(2000L))
        var cancelled = false
        try {
            store.install(bytes.inputStream(), null, commitGate = { commit ->
                cancelled = true
                commit()
            }) { cancelled }
            fail("Must reject cancelled commit")
        } catch (_: CancellationException) { }
        assertEquals(2000L, store.modelFile.lastModified())
        assertFalse(File(store.modelFile.parentFile, "import.partial").exists())
        assertArrayEquals(bytes, store.modelFile.readBytes())
    }
    @Test fun verificationAfterNewStoreDetectsTamperingAndDeletionIsExplicit() {
        val store = store()
        store.install(bytes.inputStream(), null) { false }
        val replacement = LocalModelStore(store.modelFile.parentFile!!, LocalModelStore.Spec(bytes.size.toLong(), "00"))
        try { replacement.verify { false }; fail("Must rehash") } catch (_: IOException) { }
        assertTrue(store.exists())
        store.delete()
        assertFalse(store.exists())
        assertEquals(1282439264L, LocalModelStore.PRODUCTION.size)
    }
}
