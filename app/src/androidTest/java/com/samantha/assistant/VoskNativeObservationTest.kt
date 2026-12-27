package com.samantha.assistant

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import java.io.File
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipFile
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.vosk.LibVosk
import org.vosk.Model

/** Temporary exact-ABI metadata observation; no speech or recognizer. */
@RunWith(AndroidJUnit4::class)
class VoskNativeObservationTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun valid(value: Boolean) { if (!value) throw IllegalStateException("Invalid observation") }
    private fun cancelled() { valid(!Thread.currentThread().isInterrupted) }
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun emit(json: JSONObject) {
        val line = "SAMANTHA_NATIVE_OBSERVATION $json"
        valid(line.toByteArray(Charsets.UTF_8).size < 3500)
        println(line)
    }
    private fun gate(abi: Boolean, sha: String, schema: String, sdk: Int, size: Int, little: Boolean) {
        valid(abi && sha == SO && schema == CONTRACT && sdk == 33 && size == 8 && little)
    }
    private var stage = "guards"
    private sealed interface MapRow
    private data class Region(val start: Long, val end: Long, val readable: Boolean) : MapRow
    private object ExcludedHighRange : MapRow
    private data class Invalid(val reason: String) : MapRow
    private fun parseMap(line: String): MapRow {
        if (line.length > 4096) return Invalid("line")
        val fields = line.trim().split(Regex("\\s+"), limit = 3)
        if (fields.size < 2) return Invalid("fields")
        val range = fields[0].split('-')
        if (range.size != 2 || range.any { !it.matches(Regex("[0-9a-fA-F]{1,16}")) }) return Invalid("range")
        if (!fields[1].matches(Regex("[r-][w-][x-][ps]"))) return Invalid("permissions")
        val start = java.lang.Long.parseUnsignedLong(range[0], 16)
        val end = java.lang.Long.parseUnsignedLong(range[1], 16)
        if (java.lang.Long.compareUnsigned(end, start) <= 0) return Invalid("order")
        if (start < 0) return ExcludedHighRange
        if (end < 0) return Invalid("crossing")
        return Region(start, end, fields[1][0] == 'r')
    }
    private fun parsedMaps(lines: List<String>): List<Region> = lines.mapNotNull { line ->
        when (val row = parseMap(line)) {
            is Region -> row
            ExcludedHighRange -> null
            is Invalid -> error("Invalid maps")
        }
    }
    private fun maps(): List<Region> {
        val caller = stage
        stage = "mapsparse"
        val result = parsedMaps(File("/proc/self/maps").readLines())
        stage = caller
        return result
    }
    private fun covered(address: Long, size: Long, regions: List<Region>): Boolean {
        var cursor = address
        val end = address + size
        for (region in regions.sortedBy { it.start }) {
            if (region.end <= cursor) continue
            if (region.start > cursor || !region.readable) break
            cursor = minOf(end, region.end)
            if (cursor == end) break
        }
        return cursor == end
    }
    private fun category(problem: Throwable): String = when (problem) {
        is UnsatisfiedLinkError -> "UnsatisfiedLinkError"
        is ExceptionInInitializerError -> "ExceptionInInitializerError"
        is NumberFormatException -> "NumberFormatException"
        is SecurityException -> "SecurityException"
        is java.util.concurrent.CancellationException -> "CancellationException"
        is IllegalStateException -> "IllegalStateException"
        is java.io.IOException -> "IOException"
        is org.json.JSONException -> "JSONException"
        else -> "Other"
    }
    private fun retainFirstFailure(previous: String?, at: String, problem: Throwable) = previous ?: "$at:${category(problem)}"
    private fun add(a: Long, b: Long): Long { valid(a > 0 && b >= 0 && a <= Long.MAX_VALUE - b); return a + b }
    private class Reader(val readable: (Long, Long) -> Boolean, val byte: (Long, Int) -> Long, val stop: () -> Unit) {
        private val owner = Thread.currentThread()
        var reads = 0
        var live = true
        fun span(address: Long, size: Long, alignment: Int = 1) {
            stop()
            check(Thread.currentThread() === owner)
            check(live && address > 0 && size > 0 && address % alignment == 0L && address <= Long.MAX_VALUE - size)
            check(readable(address, size))
        }
        fun read(address: Long, size: Int): Long {
            check(size == 1 || size == 4 || size == 8)
            span(address, size.toLong(), if (size == 8) 8 else if (size == 4) 4 else 1)
            reads++
            return byte(address, size)
        }
    }
    private fun count(begin: Long, end: Long): Int {
        valid(begin > 0 && end >= begin && begin % 8 == 0L && end % 8 == 0L)
        val bytes = end - begin
        valid(bytes % 8 == 0L && bytes / 8 in 1..512)
        return (bytes / 8).toInt()
    }
    private fun flag(reader: Reader, component: Long, vtable: Long): Long? {
        reader.span(component, 8, 8)
        if (reader.read(component, 8) != vtable) return null
        return reader.read(add(component, 9), 1).also { valid(it in 0..1) }
    }
    private fun negatives() {
        fun rejected(action: () -> Unit) {
            var failed = false
            try { action() } catch (_: IllegalStateException) { failed = true }
            valid(failed)
        }
        var accesses = 0
        for (i in 0..5) rejected {
            gate(i != 0, if (i == 1) "bad" else SO, if (i == 2) "bad" else CONTRACT,
                if (i == 3) 34 else 33, if (i == 4) 4 else 8, i != 5)
            accesses++
        }
        valid(accesses == 0)
        rejected { add(Long.MAX_VALUE - 3, 8) }
        for (range in listOf(16L to 8L, 8L to 8L, 8L to 4112L, 8L to 17L)) {
            val reader = Reader({ _, _ -> true }, { _, _ -> accesses++; 0 }, {})
            rejected { val n = count(range.first, range.second); reader.span(range.first, n * 8L); reader.read(range.first, 8) }
            valid(reader.reads == 0)
        }
        valid(count(8, 16) == 1 && count(8, 4104) == 512)
        for (address in listOf(0L, 9L, Long.MAX_VALUE - 3)) {
            val reader = Reader({ _, _ -> true }, { _, _ -> 0 }, {})
            rejected { reader.read(address, 8) }; valid(reader.reads == 0)
        }
        for (size in listOf(0, 2, 3, 16)) {
            var callbacks = 0
            val reader = Reader({ _, _ -> true }, { _, _ -> callbacks++; 0 }, {})
            rejected { reader.read(8, size) }
            valid(reader.reads == 0 && callbacks == 0)
        }
        var negativeTargetCallbacks = 0
        val negativeTarget = Reader({ _, _ -> true }, { _, _ -> negativeTargetCallbacks++; 0 }, {})
        rejected { negativeTarget.read(-4096L, 8) }
        valid(negativeTarget.reads == 0 && negativeTargetCallbacks == 0)
        val unreadable = Reader({ _, _ -> false }, { _, _ -> 0 }, {})
        rejected { unreadable.read(8, 8) }; valid(unreadable.reads == 0)
        val unmatched = Reader({ _, _ -> true }, { _, _ -> 99 }, {})
        valid(flag(unmatched, 8, 100) == null && unmatched.reads == 1)
        val badFlag = Reader({ _, _ -> true }, { _, size -> if (size == 8) 100 else 2 }, {})
        rejected { flag(badFlag, 8, 100) }; valid(badFlag.reads == 2)
        var ticks = 0
        val mid = Reader({ _, _ -> true }, { _, _ -> 0 }, { if (++ticks == 2) error("Cancelled") })
        mid.read(8, 8); rejected { mid.read(16, 8) }; valid(mid.reads == 1)
        val before = Reader({ _, _ -> true }, { _, _ -> 0 }, { error("Cancelled") })
        rejected { before.read(8, 8) }; valid(before.reads == 0)
        val closed = Reader({ _, _ -> true }, { _, _ -> 0 }, {})
        var closes = 0
        rejected { try { error("Lifecycle") } finally { closes++; closed.live = false } }
        rejected { closed.read(8, 8) }; valid(closes == 1 && closed.reads == 0)
        val high = "ffffffffff600000-ffffffffff601000 r-xp"
        val low = "0-20 r--p"
        valid(parseMap(high) === ExcludedHighRange)
        valid(parseMap("0-7fffffffffffffff ---p") is Region)
        valid(parseMap("7ffffffffffffffe-7fffffffffffffff r--s") is Region)
        val regions = parsedMaps(listOf(high, low))
        valid(regions.size == 1 && covered(8, 8, regions))
        valid(!covered(8, 40, regions))
        valid(covered(8, 32, parsedMaps(listOf("0-20 r--p", "20-30 r--p"))))
        valid(!covered(8, 32, parsedMaps(listOf(low, "20-30 ---p"))))
        valid(!covered(8, 32, parsedMaps(listOf(low, "28-30 r--p"))))
        for (line in listOf("", "-1-2 r--p", "1-1 r--p", "2-1 r--p", "1-2-3 r--p",
            "g-2 r--p", "1-10000000000000000 r--p", "1-2 rwp", "1-2 rwxpq", "1-2 rwxq",
            "7fffffffffffffff-8000000000000000 r--p", "ffffffffffffffff-8000000000000000 r--p",
            "ffffffffff600000-ffffffffff601000 xxxx", "x".repeat(4097))) {
            valid(parseMap(line) is Invalid)
            rejected { parsedMaps(listOf(line)) }
        }
        val exceptions = listOf(
            UnsatisfiedLinkError("private") to "UnsatisfiedLinkError",
            ExceptionInInitializerError("private") to "ExceptionInInitializerError",
            NumberFormatException("private") to "NumberFormatException",
            SecurityException("private") to "SecurityException",
            java.util.concurrent.CancellationException("private") to "CancellationException",
            IllegalStateException("private") to "IllegalStateException",
            java.io.IOException("private") to "IOException",
            org.json.JSONException("private") to "JSONException",
            RuntimeException("private", Throwable("private")) to "Other")
        for ((exception, expected) in exceptions) {
            valid(category(exception) == expected)
            val primary = retainFirstFailure(null, "voskload", exception)
            valid(primary == "voskload:$expected")
            valid(retainFirstFailure(primary, "cleanup", RuntimeException("private")) == primary)
        }
        println("SAMANTHA_NATIVE_OBSERVATION_GUARDS verified")
    }

    @Test(timeout = 300000)
    fun twoFreshModelMetadata() {
        var owned: File? = null
        var complete = false
        var failure = false
        var firstFailure: String? = null
        try {
            negatives(); cancelled()
            stage = "gates"
            val nativeSha = ZipFile(context.applicationInfo.sourceDir).use { apk ->
                apk.getInputStream(checkNotNull(apk.getEntry("lib/x86_64/libvosk.so"))).use { hash(it.readBytes()) }
            }
            gate(Build.SUPPORTED_ABIS.contentEquals(arrayOf("x86_64")), nativeSha, CONTRACT,
                Build.VERSION.SDK_INT, Native.POINTER_SIZE, ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN)
            stage = "assets"
            val manifest = JSONObject(context.assets.open("model-manifest.json").use { it.readBytes().toString(Charsets.UTF_8) })
            valid(manifest.length() == 3 && manifest.getInt("version") == 1 && manifest.getString("archiveSha256") == ModelAssets.MODEL_SHA)
            val entries = manifest.getJSONArray("files"); valid(entries.length() == 14)
            val source = ModelAssets(context).prepare { Thread.currentThread().isInterrupted }
            val stockConf = File(source, CONF).readBytes(); valid(hash(stockConf) == SOURCE)
            val derived = stockConf + "--dither=0\n".toByteArray(Charsets.US_ASCII)
            val derivedSha = hash(derived)
            valid(derivedSha == "0fae68884a6bd62a86d0be65a7fd6e266de9262ea2ffb395e8a4561d8bf33ec0")
            val root = File(context.cacheDir, "native-observation-${UUID.randomUUID()}")
            owned = root; valid(root.mkdir())
            val dirs = listOf(File(root, "stock"), File(root, "derived"))
            for ((variant, dir) in dirs.withIndex()) {
                valid(dir.mkdir())
                for (i in 0 until 14) {
                    cancelled()
                    val entry = entries.getJSONObject(i); val name = entry.getString("path")
                    valid(name.isNotEmpty() && !name.startsWith('/') && name.split('/').none { it == ".." || it.isEmpty() || it == "." })
                    val input = File(source, name)
                    valid(input.length() == entry.getLong("size") && hash(input.readBytes()) == entry.getString("sha256"))
                    val output = File(dir, name); valid(output.parentFile!!.isDirectory || output.parentFile!!.mkdirs())
                    input.copyTo(output)
                    if (variant == 1 && name == CONF) output.writeBytes(derived)
                    valid(hash(output.readBytes()) == if (variant == 1 && name == CONF) derivedSha else entry.getString("sha256"))
                }
            }
            stage = "voskload"
            val library = NativeLibrary.getInstance("vosk", LibVosk::class.java.classLoader)
            stage = "vtable"
            val vtable = library.getGlobalVariableAddress("_ZTVN5kaldi5nnet323GeneralDropoutComponentE")
            stage = "setter"
            val setter = library.getFunction("_ZN5kaldi5nnet318SetDropoutTestModeEbPNS0_4NnetE")
            stage = "dlload"
            val dladdr = NativeLibrary.getInstance("dl").getFunction("dladdr")
            fun base(symbol: Pointer): Long = Memory(32).use { out ->
                out.clear(); valid(dladdr.invokeInt(arrayOf(symbol, out)) != 0)
                Pointer.nativeValue(out.getPointer(8)).also { valid(it > 0) }
            }
            stage = "dladdr"
            val module = base(vtable); valid(base(setter) == module)
            stage = "modulegate"
            valid(Pointer.nativeValue(vtable) == add(module, 0x9ca130) && Pointer.nativeValue(setter) == add(module, 0x74bab0))
            fun reader(): Reader = Reader({ address, size ->
                covered(address, size, maps())
            }, { address, size ->
                val ptr = Pointer(address)
                when (size) { 8 -> ptr.getLong(0); 4 -> ptr.getInt(0).toLong() and 0xffffffffL; else -> ptr.getByte(0).toLong() and 255L }
            }, { cancelled() })
            reader().span(Pointer.nativeValue(vtable), 24, 8)
            reader().span(Pointer.nativeValue(setter), 1)
            stage = "header"
            emit(JSONObject().put("kind", "header").put("runtime", "com.alphacephei:vosk-android:0.3.75@aar")
                .put("aarSha", AAR).put("nativeSha", nativeSha).put("sdk", Build.VERSION.SDK_INT)
                .put("abis", JSONArray(Build.SUPPORTED_ABIS.toList())).put("pointerBytes", Native.POINTER_SIZE)
                .put("endianness", "LITTLE_ENDIAN").put("sourceConfigSha", SOURCE).put("derivedConfigSha", derivedSha).put("abiContractSha", CONTRACT))
            for ((i, dir) in dirs.withIndex()) {
                stage = if (i == 0) "modelstock" else "modelderived"
                cancelled()
                Model(dir.absolutePath).use { model ->
                    val read = reader()
                    try {
                        val pointer = Pointer.nativeValue(model.pointer)
                        read.span(pointer, 0x6b0, 8)
                        val sample = read.read(add(pointer, 0x2c0), 4)
                        val dither = read.read(add(pointer, 0x2cc), 4)
                        val nnet = read.read(add(pointer, 0x6a8), 8); read.span(nnet, 0x28, 8)
                        val begin = read.read(add(nnet, 0x18), 8); val end = read.read(add(nnet, 0x20), 8)
                        val nodes = count(begin, end); read.span(begin, nodes * 8L, 8)
                        val components = JSONArray()
                        repeat(nodes) { index ->
                            val component = read.read(add(begin, index * 8L), 8)
                            val value = flag(read, component, add(Pointer.nativeValue(vtable), 16))
                            if (value != null) components.put(JSONObject().put("index", index).put("testModeByte", value))
                        }
                        emit(JSONObject().put("kind", "model").put("condition", if (i == 0) "stock" else "derived")
                            .put("configSha", if (i == 0) SOURCE else derivedSha).put("sampleFrequencyBits", sample).put("ditherBits", dither)
                            .put("componentCount", nodes).put("generalDropoutCount", components.length()).put("components", components)
                            .put("dropoutState", if (components.length() == 0) "UNKNOWN" else "OBSERVED"))
                    } finally { read.live = false }
                }
            }
            complete = true
        } catch (problem: Throwable) {
            failure = true
            firstFailure = retainFirstFailure(firstFailure, stage, problem)
            println("SAMANTHA_NATIVE_OBSERVATION_FAILURE $firstFailure")
        }
        finally {
            val removed = try { owned?.let { it.deleteRecursively() && !it.exists() } ?: true } catch (_: Throwable) { false }
            if (!removed) {
                failure = true
                firstFailure = retainFirstFailure(firstFailure, "cleanup", RuntimeException())
                println("SAMANTHA_NATIVE_OBSERVATION_CLEANUP_FAILURE")
            }
            emit(JSONObject().put("kind", "summary").put("status", if (failure) "INVALID" else "OBSERVED")
                .put("observationsComplete", complete).put("limits", "Metadata only; cause UNKNOWN; prior REJECTED unchanged"))
            emit(JSONObject().put("kind", "cleanup").put("ownedDirsRemoved", removed))
        }
        if (failure) throw AssertionError("INVALID native observation ${firstFailure ?: "unknown:Other"}")
    }
    companion object {
        private const val CONF = "conf/mfcc.conf"
        private const val SO = "139c42691fae9f5a65c390c0a1311fac1fc9119be662469f32e1af6cefbe496f"
        private const val SOURCE = "1e2228006d01d805ad1c267fee9f79709ca87ac51bd82b0e3f5c69ba543f0fc4"
        private const val CONTRACT = "4b5ff7fe4fbb869e022b6b99913fa877f130b6f6f0dbcca39e8e06c2bc77a43b"
        private const val AAR = "ab2f8b91ac8051561aa325546b35fed9a68b36b8121bac5c6fb927525c4adfad"
    }
}
