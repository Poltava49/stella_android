package com.samantha.assistant

import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import android.system.Os
import android.system.OsConstants
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Positive methods require the real frozen official pair in the target APK; no native calls. */
@RunWith(AndroidJUnit4::class)
class AndroidTinyAsrWakeModelPortIndependentTest {
    private val target get() = InstrumentationRegistry.getInstrumentation().targetContext
    private class ObservedContext(base: Context, private val root: File) : ContextWrapper(base) {
        var applicationReads = 0
        var assetReads = 0
        var rootReads = 0
        override fun getApplicationContext(): Context { applicationReads++; return this }
        override fun getAssets(): AssetManager { assetReads++; return super.getAssets() }
        override fun getNoBackupFilesDir(): File { rootReads++; return root }
        fun reads() = listOf(applicationReads, assetReads, rootReads)
    }
    private val pins = mapOf(
        ".tinyasr-owned-v1" to (27L to "d7ba228cefa887bf5f6cf1f06ff354493cfeb0c245c55bd7ac87b549778eaaf6"),
        "manifest.json" to (671L to "4adb0ae30e7d4cdd10f59de2caaff8b21dc97615cc4cfb9cdadf70ac7ba11857"),
        "ready.json" to (101L to "e8888f61dc4d9a7e5a376cebb1324818b6423cca7cf135221577528fc11a6ef3"),
        "asr.tzf" to (38257705L to "78ab8bfdf294829dcc804ec9403283bb9ce4e69483ea59812c49ea5934b7ee69"),
        "vad.onnx" to (2204103L to "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"),
    )
    private fun hash(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val scratch = ByteArray(65536)
        file.inputStream().use { source ->
            while (true) {
                val count = source.read(scratch)
                if (count < 0) break
                digest.update(scratch, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
    private fun verified(directory: File): Map<String, List<Any>> {
        assertEquals(pins.keys, checkNotNull(directory.list()).toSet())
        return pins.mapValues { (name, pin) ->
            val file = File(directory, name)
            val stat = Os.lstat(file.absolutePath)
            assertTrue(OsConstants.S_ISREG(stat.st_mode))
            assertEquals(pin.first, stat.st_size)
            assertEquals(pin.second, hash(file))
            listOf(stat.st_dev, stat.st_ino, stat.st_size, stat.st_mtime, stat.st_uid, stat.st_gid, stat.st_mode, pin.second)
        }
    }
    private fun deleteOwn(file: File) {
        val stat = Os.lstat(file.absolutePath)
        assertFalse("Fixture must never follow symlinks", OsConstants.S_ISLNK(stat.st_mode))
        if (OsConstants.S_ISDIR(stat.st_mode)) checkNotNull(file.listFiles()).forEach(::deleteOwn)
        assertTrue(file.delete())
    }
    private inline fun isolated(block: (File, ObservedContext) -> Unit) {
        val root = File(target.cacheDir.canonicalFile, "wake-model-independent-${UUID.randomUUID()}")
        assertTrue(root.mkdir())
        val sentinel = File(root, "user-note").apply { writeText("keep exactly") }
        val context = ObservedContext(target, root)
        try { block(root, context) }
        finally {
            try { assertEquals("keep exactly", sentinel.readText()) }
            finally { deleteOwn(root) }
        }
    }
    private fun cancelled(action: () -> Unit): CancellationException {
        try { action() } catch (failure: CancellationException) { return failure }
        throw AssertionError("Expected cancellation")
    }

    @Test fun constructorDoesNotTouchApplicationAssetsOrPrivateRoot() = isolated { root, context ->
        AndroidTinyAsrWakeModelPort(context)
        assertEquals(listOf(0, 0, 0), context.reads())
        assertEquals(setOf("user-note"), checkNotNull(root.list()).toSet())
    }

    @Test fun cancellationBeforePreparationDoesNotReadContextOrCreateModel() = isolated { root, context ->
        var calls = 0
        val port = AndroidTinyAsrWakeModelPort(context)
        cancelled { port.prepare { calls++; true } }
        assertEquals(1, calls)
        assertEquals(listOf(0, 0, 0), context.reads())
        assertEquals(setOf("user-note"), checkNotNull(root.list()).toSet())
    }

    /** Sticky global authority: this method requires a fresh instrumentation process. */
    @Test fun actualQuarantineBeforePreparationDoesNotReadAssetsOrPrivateRoot() = isolated { root, context ->
        assertFalse(RuntimeAdmission.isQuarantined())
        RuntimeAdmission.requestQuarantineUnknown()
        assertTrue(RuntimeAdmission.isQuarantined())
        var checks = 0
        cancelled { AndroidTinyAsrWakeModelPort(context).prepare { checks++; false } }
        assertEquals(1, checks)
        assertEquals(listOf(0, 0, 0), context.reads())
        assertEquals(setOf("user-note"), checkNotNull(root.list()).toSet())
    }

    @Test fun actualOfficialPairReturnsOneVerifiedParentAndReusePreservesIdentity() = isolated { root, context ->
        assertFalse(RuntimeAdmission.isQuarantined())
        val port = AndroidTinyAsrWakeModelPort(context)
        val first = port.prepare { false }
        assertEquals(File(root.canonicalFile, "tinyasr-pair-v1"), first)
        assertEquals(first, File(first, "asr.tzf").parentFile)
        assertEquals(first, File(first, "vad.onnx").parentFile)
        val before = verified(first)
        assertEquals(first, port.prepare { false })
        assertEquals(before, verified(first))
        assertEquals(setOf("user-note", "tinyasr-pair-v1"), checkNotNull(root.list()).toSet())
        assertTrue(context.assetReads > 0)
        val contextBeforeCancel = context.reads()
        cancelled { port.prepare { true } }
        assertEquals(contextBeforeCancel, context.reads())
        assertEquals(before, verified(first))
    }

    @Test fun sameCancellationGuardReachesActualInstallerAfterRealAssetAccess() = isolated { root, context ->
        assertFalse(RuntimeAdmission.isQuarantined())
        var afterAssetChecks = 0
        cancelled {
            AndroidTinyAsrWakeModelPort(context).prepare {
                (context.assetReads > 0).also { if (it) afterAssetChecks++ }
            }
        }
        assertTrue(context.applicationReads > 0)
        assertTrue(context.rootReads > 0)
        assertTrue(context.assetReads > 0)
        assertTrue(afterAssetChecks > 0)
        assertFalse(File(root, "tinyasr-pair-v1").exists())
        assertFalse(File(root, ".tinyasr-pair-v1.stage").exists())
        assertFalse(File(root, ".tinyasr-pair-v1.previous").exists())
        assertEquals(setOf("user-note"), checkNotNull(root.list()).toSet())
    }

    @Test fun callerCancellationThrowableKeepsOriginalIdentityBeforeContextEffects() = isolated { root, context ->
        val original = CancellationException("caller cancellation identity")
        assertSame(original, cancelled { AndroidTinyAsrWakeModelPort(context).prepare { throw original } })
        assertEquals(listOf(0, 0, 0), context.reads())
        assertEquals(setOf("user-note"), checkNotNull(root.list()).toSet())
    }
}
