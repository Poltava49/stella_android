package com.samantha.assistant

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.*
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual Keystore/AtomicFile adapter, isolated files. Never deletes the app key or user store. */
@RunWith(AndroidJUnit4::class)
class GuardedAndroidMemoryPersistenceIndependentTest {
    private class PrivateDirectoryContext(base: Context, private val directory: File) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getNoBackupFilesDir(): File = directory
    }
    private fun isolated(body: (Context, File) -> Unit) {
        val actual = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(actual.noBackupFilesDir, "memory116-independent-${UUID.randomUUID()}")
        check(directory.mkdir())
        try { body(PrivateDirectoryContext(actual, directory), directory) }
        finally { check(directory.deleteRecursively()) }
    }
    private val current = object : MemoryEffectGuard {
        override fun check(boundary: MemoryEffectBoundary) = MemoryEffectDecision.CURRENT
    }

    @Test fun guardedSaveReopensExactNoteUsingActualEncryptedStore() = isolated { context, directory ->
        val text = "private116-sentinel-Записать 🔑"; val id = UUID.randomUUID().toString()
        val command = MemoryCommandSession("запомни $text", AndroidMemoryStorage(context).repository(), { id }, { 116L }, current)
        assertTrue(command.request()); assertEquals(MemoryCommandResult.Saved, command.run { true })
        val file = File(directory, "samantha-memory-v1.bin")
        assertTrue(file.isFile)
        assertEquals(listOf(MemoryNote(id, 116L, text)), AndroidMemoryStorage(context).repository().all(current))
        assertFalse(file.readBytes().toString(Charsets.UTF_8).contains(text))
        assertNull(command.run { true }); assertFalse(command.request())
    }

    @Test fun actualAdapterStartWriteDenialLeavesSnapshotAbsent() = isolated { context, directory ->
        var startChecks = 0
        val denied = object : MemoryEffectGuard {
            override fun check(boundary: MemoryEffectBoundary): MemoryEffectDecision {
                if (boundary == MemoryEffectBoundary.START_WRITE) {
                    startChecks++; return MemoryEffectDecision.DENIED
                }
                return MemoryEffectDecision.CURRENT
            }
        }
        val storage: GuardedMemoryStorage = AndroidMemoryStorage(context)
        val caught = assertThrows(MemoryAccessRevoked::class.java) {
            storage.write(listOf(MemoryNote(UUID.randomUUID().toString(), 116L, "Только после допуска")), denied)
        }
        assertFalse(caught.writeStarted); assertEquals(1, startChecks)
        assertTrue(directory.listFiles()!!.isEmpty())
    }
}
