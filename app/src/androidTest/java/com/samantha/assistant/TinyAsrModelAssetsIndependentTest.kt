package com.samantha.assistant

import android.system.Os
import android.system.OsConstants
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.*
import java.security.MessageDigest
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Source-only: positive cases require actual audited assets in target APK. No fake pins/assume/native. */
@RunWith(AndroidJUnit4::class)
class TinyAsrModelAssetsIndependentTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val current = "tinyasr-pair-v1"
    private val stage = ".tinyasr-pair-v1.stage"
    private val previous = ".tinyasr-pair-v1.previous"
    private val inventory = setOf("asr.tzf", "vad.onnx", "manifest.json", "ready.json", ".tinyasr-owned-v1")
    private class Io : TinyAsrInstallIo {
        var available = Long.MAX_VALUE
        val events = mutableListOf<String>()
        var renameFault: ((File, File, () -> Boolean) -> Boolean)? = null
        var fileFault: ((FileOutputStream, () -> Unit) -> Unit)? = null
        var dirFault: ((File, () -> Unit) -> Unit)? = null
        override fun availableBytes(parent: File): Long { events += "space"; return available }
        override fun rename(source: File, target: File): Boolean {
            events += "rename:${source.name}->${target.name}"; val actual = { source.renameTo(target) }
            return renameFault?.invoke(source, target, actual) ?: actual()
        }
        override fun syncFile(output: FileOutputStream) {
            events += "file-sync"; val actual = { output.fd.sync() }; fileFault?.invoke(output, actual) ?: actual()
        }
        override fun syncDirectory(directory: File) {
            events += "dir-sync:${directory.name}"
            val actual = {
                val fd = Os.open(directory.absolutePath, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW, 0)
                try {
                    if (!OsConstants.S_ISDIR(Os.fstat(fd).st_mode)) throw IOException("Expected directory descriptor")
                    Os.fsync(fd)
                } finally { Os.close(fd) }
            }
            dirFault?.invoke(directory, actual) ?: actual()
        }
    }
    private fun assets(opened: MutableList<String> = mutableListOf()) = TinyAsrAssetSource { name ->
        opened += name; context.assets.open("tinyasr/pair/$name")
    }
    private fun refused(block: () -> Unit): Throwable {
        try { block() } catch (e: Exception) { return e }; throw AssertionError("Expected refusal")
    }
    private inline fun root(block: (File) -> Unit) {
        val r = File(context.cacheDir, "independent-tinyasr-${UUID.randomUUID()}"); assertTrue(r.mkdir())
        val note = File(r, "user-note").apply { writeText("keep") }
        try { block(r); assertEquals("keep", note.readText()) } finally { deleteOwn(r) }
    }
    private fun deleteOwn(f: File) {
        if ((Os.lstat(f.absolutePath).st_mode and OsConstants.S_IFMT) != OsConstants.S_IFLNK && f.isDirectory)
            f.listFiles()?.forEach(::deleteOwn)
        assertTrue(f.delete())
    }
    private fun noCurrent(r: File) = assertFalse(File(r, current).exists())
    private fun hash(f: File): String {
        val h = MessageDigest.getInstance("SHA-256"); val b = ByteArray(65536)
        f.inputStream().use { input -> while (true) { val n = input.read(b); if (n < 0) break; h.update(b, 0, n) } }
        return h.digest().joinToString("") { "%02x".format(it) }
    }
    @Test fun invalidManifestAndTruncatedAsrNeverOpenLaterPayloadOrPublish() {
        root { r ->
            val opened = mutableListOf<String>()
            val source = TinyAsrAssetSource { name -> opened += name
                if (name == "manifest.json") ByteArrayInputStream("{}".toByteArray())
                else throw AssertionError("Payload after invalid manifest") }
            refused { TinyAsrModelAssets(r, source, Io()).prepare { false } }
            assertEquals(listOf("manifest.json"), opened); noCurrent(r)
        }
        root { r ->
            val real = assets(); val opened = mutableListOf<String>()
            val source = TinyAsrAssetSource { name -> opened += name
                when (name) {
                    "manifest.json", ".tinyasr-owned-v1", "ready.json" -> real.open(name)
                    "asr.tzf" -> ByteArrayInputStream(byteArrayOf(0))
                    else -> throw AssertionError("Later asset after truncated ASR") } }
            refused { TinyAsrModelAssets(r, source, Io()).prepare { false } }
            assertEquals(1, opened.count { it == "manifest.json" })
            assertEquals(listOf("asr.tzf"), opened.filter { it == "asr.tzf" || it == "vad.onnx" })
            assertEquals("asr.tzf", opened.last()); noCurrent(r)
        }
    }
    @Test fun initialCancellationAndExactSpaceMinusOneNeverCopy() {
        root { r ->
            var opens = 0
            val source = TinyAsrAssetSource { opens++; throw AssertionError("Cancelled setup opened source") }
            refused { TinyAsrModelAssets(r, source, Io()).prepare { true } }
            assertEquals(0, opens); noCurrent(r)
        }
        root { r ->
            val opened = mutableListOf<String>(); val io = Io().apply { available = 38257705L + 2204103L + 33554432L - 1 }
            refused { TinyAsrModelAssets(r, assets(opened), io).prepare { false } }
            assertFalse(opened.contains("asr.tzf")); assertFalse(opened.contains("vad.onnx")); noCurrent(r)
            assertFalse(File(r, stage).exists())
        }
    }
    @Test fun foreignNamespacesAndSymlinkArePreservedWithoutTraversal() {
        listOf(current, stage, previous).forEach { namespace -> root { r ->
            val dir = File(r, namespace).apply { assertTrue(mkdir()) }
            val note = File(dir, "foreign-note").apply { writeText("foreign") }
            refused { TinyAsrModelAssets(r, assets(), Io()).prepare { false } }
            assertEquals("foreign", note.readText()); assertEquals(setOf("foreign-note"), dir.list()!!.toSet())
        } }
        root { r ->
            val dir = File(r, "outside").apply { assertTrue(mkdir()) }
            val note = File(dir, "never-follow").apply { writeText("outside") }
            Os.symlink(dir.absolutePath, File(r, current).absolutePath)
            refused { TinyAsrModelAssets(r, assets(), Io()).prepare { false } }
            assertEquals("outside", note.readText())
            assertEquals(OsConstants.S_IFLNK, Os.lstat(File(r, current).absolutePath).st_mode and OsConstants.S_IFMT)
        }
    }
    @Test fun actualPairPublishesAfterSyncAndVerifiedReuseDoesNotRename() = root { r ->
        val io = Io(); val files = TinyAsrModelAssets(r, assets(), io).prepare { false }; val dir = File(r, current)
        assertEquals(inventory, dir.list()!!.toSet())
        assertEquals(File(dir, "asr.tzf"), files.asr); assertEquals(File(dir, "vad.onnx"), files.vad)
        assertEquals(38257705L, files.asr.length()); assertEquals(2204103L, files.vad.length())
        assertEquals("78ab8bfdf294829dcc804ec9403283bb9ce4e69483ea59812c49ea5934b7ee69", hash(files.asr))
        assertEquals("f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31", hash(files.vad))
        assertEquals("4adb0ae30e7d4cdd10f59de2caaff8b21dc97615cc4cfb9cdadf70ac7ba11857", hash(File(dir, "manifest.json")))
        val at = io.events.indexOf("rename:$stage->$current")
        assertTrue(at >= 0); assertTrue(io.events.indexOf("dir-sync:$stage") in 0 until at)
        assertTrue(io.events.drop(at + 1).contains("dir-sync:${r.name}"))
        val renames = io.events.count { it.startsWith("rename:") }
        TinyAsrModelAssets(r, assets(), io).prepare { false }
        assertEquals(renames, io.events.count { it.startsWith("rename:") })
        assertFalse(File(r, stage).exists()); assertFalse(File(r, previous).exists())
    }
    @Test fun syncFaultsBeforeAndAfterEffectsPreserveUncertainStage() {
        listOf(false, true).forEach { after ->
            root { r ->
                val error = IOException("file-sync-$after"); val io = Io()
                io.fileFault = { _, actual -> if (after) actual(); throw error }
                assertSame(error, refused { TinyAsrModelAssets(r, assets(), io).prepare { false } })
                noCurrent(r); assertTrue(File(r, stage).isDirectory); assertFalse(io.events.any { it.startsWith("rename:") })
            }
            root { r ->
                val error = IOException("dir-sync-$after"); val io = Io()
                io.dirFault = { _, actual -> if (after) actual(); throw error }
                assertSame(error, refused { TinyAsrModelAssets(r, assets(), io).prepare { false } })
                noCurrent(r); assertTrue(File(r, stage).isDirectory); assertFalse(io.events.any { it.startsWith("rename:") })
            }
        }
    }
    @Test fun renameBeforeAndAfterEffectPreservesImplicatedDirectoryWithoutRetry() {
        listOf(false, true).forEach { after -> root { r ->
            val error = IOException("rename-$after"); val io = Io()
            io.renameFault = { source, target, actual ->
                assertEquals(stage, source.name); assertEquals(current, target.name)
                if (after) assertTrue(actual()); throw error
            }
            assertSame(error, refused { TinyAsrModelAssets(r, assets(), io).prepare { false } })
            assertEquals(1, io.events.count { it.startsWith("rename:") })
            if (after) { assertEquals(inventory, File(r, current).list()!!.toSet()); assertFalse(File(r, stage).exists()) }
            else { noCurrent(r); assertEquals(inventory, File(r, stage).list()!!.toSet()) }
        } }
    }
    @Test fun cancelledAfterAsrAndExtraAsrByteCannotPublish() {
        root { r ->
            val real = assets(); val source = TinyAsrAssetSource { name ->
                if (name == "asr.tzf") SequenceInputStream(real.open(name), ByteArrayInputStream(byteArrayOf(1))) else real.open(name)
            }
            refused { TinyAsrModelAssets(r, source, Io()).prepare { false } }; noCurrent(r)
        }
        root { r ->
            var cancelled = false; val real = assets(); val opened = mutableListOf<String>()
            val source = TinyAsrAssetSource { name ->
                opened += name; if (name == "vad.onnx") throw AssertionError("VAD after cancellation")
                val input = real.open(name)
                if (name != "asr.tzf") input else object : FilterInputStream(input) {
                    var count = 0L
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        val n = super.read(b, off, len); if (n > 0) count += n
                        if (count >= 38257705L) cancelled = true
                        return n
                    }
                }
            }
            refused { TinyAsrModelAssets(r, source, Io()).prepare { cancelled } }; noCurrent(r)
            assertFalse(opened.contains("vad.onnx"))
        }
    }
    @Test fun exactManifestPinsAndClosedInventoryMutationsRejectBeforePayload() {
        val original = assets().open("manifest.json").use { it.readBytes().toString(Charsets.UTF_8) }
        val bad = listOf(
            original.replace("c2e03f26442ab2e4b9e14c3919a85eede2f86d84", "0".repeat(40)),
            original.replace("0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239", "0".repeat(40)),
            original.replace("38257705", "38257704"), original.replace("2204103", "-1"),
            original.replace("78ab8bfdf294829dcc804ec9403283bb9ce4e69483ea59812c49ea5934b7ee69", "0".repeat(64)),
            original.replace("VAD", "ASR"), original.replace("vad.onnx", "../vad.onnx"),
            original.replace("vad.onnx", "asr.tzf"),
            "{\"extra\":true," + original.substring(1)
        )
        bad.forEach { text -> root { r ->
            assertNotEquals(original, text); val opened = mutableListOf<String>()
            val source = TinyAsrAssetSource { name ->
                opened += name
                if (name == "manifest.json") ByteArrayInputStream(text.toByteArray(Charsets.UTF_8))
                else throw AssertionError("Payload opened after invalid pinned manifest")
            }
            refused { TinyAsrModelAssets(r, source, Io()).prepare { false } }
            assertEquals(listOf("manifest.json"), opened); noCurrent(r)
        } }
    }

}
