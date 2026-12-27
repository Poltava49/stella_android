package com.samantha.assistant

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.CapturedPcm
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.ZipFile
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.vosk.LibVosk

/** Temporary causal probe. Only licensed publisher speech is printed. Not a product acceptance test. */
@RunWith(AndroidJUnit4::class)
class VoskRepeatabilityProbeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test(timeout = 600000)
    fun stockDerivedStockInOneProcess() {
        assertEquals(33, Build.VERSION.SDK_INT)
        assertEquals("x86_64", Build.SUPPORTED_ABIS.first())
        val nativeHash = ZipFile(context.applicationInfo.sourceDir).use { apk ->
            apk.getInputStream(checkNotNull(apk.getEntry("lib/x86_64/libvosk.so"))).use { hash(it.readBytes()) }
        }
        assertEquals(NATIVE_SHA, nativeHash)
        val manifest = JSONObject(context.assets.open("model-manifest.json").use { it.readBytes().toString(Charsets.UTF_8) })
        assertEquals(ModelAssets.MODEL_SHA, manifest.getString("archiveSha256"))
        val entries = manifest.getJSONArray("files")
        assertEquals(14, entries.length())
        val source = ModelAssets(context).prepare { false }
        val sourceHashes = hashes(source, entries)
        assertEquals(SOURCE_CONF_SHA, sourceHashes.getString(CONF))
        val sourceConf = File(source, CONF).readBytes()
        assertTrue("Stock config must terminate with LF", sourceConf.last() == 0x0a.toByte())
        val derivedConf = sourceConf + "--dither=0\n".toByteArray(Charsets.US_ASCII)
        val derivedHash = hash(derivedConf)
        val fixture = fixture()
        val owned = File(context.cacheDir, "samantha-asr-probe-${java.util.UUID.randomUUID()}")
        assertTrue(owned.mkdir())
        try {
            val a = File(owned, "A")
            val b = File(owned, "B")
            for (directory in listOf(a, b)) {
                assertTrue(directory.mkdir())
                for (i in 0 until entries.length()) {
                    val entry = entries.getJSONObject(i)
                    val name = entry.getString("path")
                    val output = File(directory, name)
                    assertTrue(output.parentFile!!.isDirectory || output.parentFile!!.mkdirs())
                    File(source, name).copyTo(output)
                }
            }
            File(b, CONF).writeBytes(derivedConf)
            assertTrue(File(b, CONF).readBytes().contentEquals(sourceConf + byteArrayOf(
                45, 45, 100, 105, 116, 104, 101, 114, 61, 48, 10
            )))
            val aHashes = hashes(a, entries)
            val bHashes = hashes(b, entries, derivedHash, derivedConf.size.toLong())
            assertEquals(sourceHashes.toString(), aHashes.toString())
            for (i in 0 until entries.length()) {
                val name = entries.getJSONObject(i).getString("path")
                if (name != CONF) assertEquals(aHashes.getString(name), bHashes.getString(name))
            }
            emit(JSONObject().put("kind", "header").put("runtime", "com.alphacephei:vosk-android:0.3.75@aar")
                .put("aarSha256", AAR_SHA).put("aarHashEvidence", "Pinned research; native binary verified from installed APK")
                .put("nativeSha256", nativeHash).put("sdk", Build.VERSION.SDK_INT)
                .put("abis", JSONArray(Build.SUPPORTED_ABIS.toList())).put("modelArchiveSha256", ModelAssets.MODEL_SHA)
                .put("fixtureSha256", FIXTURE_SHA).put("modelFileCount", entries.length())
                .put("derivedConfigSha256", derivedHash)
                .put("wipeScope", "Probe wrapper only; does not establish public recognize ownership"))
            // Keep each stdout record below Android log line limits.
            for (i in 0 until entries.length()) {
                val name = entries.getJSONObject(i).getString("path")
                emit(JSONObject().put("kind", "modelFile").put("path", name)
                    .put("sourceSha256", sourceHashes.getString(name))
                    .put("aSha256", aHashes.getString(name)).put("bSha256", bHashes.getString(name)))
            }
            LibVosk.vosk_set_log_level(-1)
            val decoder = VoskOfflineDecoder(context)
            val method = VoskOfflineDecoder::class.java.getDeclaredMethod(
                "decode", File::class.java, CapturedPcm::class.java, Function0::class.java
            ).apply { isAccessible = true }
            val unequal = mutableMapOf<String, Int>()
            val bOutputs = mutableListOf<String>()
            for ((phase, directory) in listOf("A1" to a, "B" to b, "A2" to a)) {
                val expected = if (phase == "B") bHashes else sourceHashes
                assertEquals(expected.toString(), hashes(directory, entries,
                    if (phase == "B") derivedHash else null,
                    if (phase == "B") derivedConf.size.toLong() else null).toString())
                unequal[phase] = 0
                repeat(16) { pair ->
                    fun decode(): String {
                        val pcm = CapturedPcm(fixture.copyOf(), fixture.size)
                        try {
                            val cancelled: () -> Boolean = { Thread.currentThread().isInterrupted }
                            return try {
                                method.invoke(decoder, directory, pcm, cancelled) as String
                            } catch (failure: InvocationTargetException) {
                                throw (failure.cause ?: failure)
                            }
                        } finally {
                            pcm.bytes.fill(0)
                            assertTrue("Probe wrapper PCM wipe", pcm.bytes.all { it == 0.toByte() })
                        }
                    }
                    val first = decode()
                    val second = decode()
                    val equal = first == second
                    if (!equal) unequal[phase] = unequal.getValue(phase) + 1
                    if (phase == "B") bOutputs.addAll(listOf(first, second))
                    emit(JSONObject().put("kind", "pair").put("phase", phase).put("pair", pair + 1)
                        .put("configSha256", expected.getString(CONF)).put("first", first).put("second", second)
                        .put("equal", equal).put("pcmwiped", true)
                        .put("nativeClose", "Unchanged decode returned after Model/Recognizer.use; not independently instrumented"))
                }
            }
            assertEquals(sourceHashes.toString(), hashes(a, entries).toString())
            assertEquals(sourceHashes.toString(), hashes(source, entries).toString())
            val result = when {
                bOutputs.size != 32 || bOutputs.toSet().size != 1 -> "REJECTED"
                unequal.getValue("A1") == 0 || unequal.getValue("A2") == 0 -> "INCONCLUSIVE"
                else -> "SUPPORTED"
            }
            emit(JSONObject().put("kind", "summary").put("result", result)
                .put("unequal", JSONObject().put("A1", unequal.getValue("A1")).put("B", unequal.getValue("B")).put("A2", unequal.getValue("A2"))).put("bDistinct", bOutputs.toSet().size)
                .put("pairs", 48).put("decodes", 96))
            assertEquals("Bounded causal result; all pair evidence retained", "SUPPORTED", result)
        } finally {
            fixture.fill(0)
            val removed = owned.deleteRecursively()
            emit(JSONObject().put("kind", "cleanup").put("isolatedPublicModelsRemoved", removed && !owned.exists()))
            assertTrue("Remove only owned temporary public-model directory", removed && !owned.exists())
        }
    }

    private fun hashes(directory: File, entries: JSONArray, configHash: String? = null, configSize: Long? = null): JSONObject {
        val result = JSONObject()
        for (i in 0 until entries.length()) {
            val entry = entries.getJSONObject(i)
            val name = entry.getString("path")
            val file = File(directory, name)
            assertEquals(if (name == CONF && configSize != null) configSize else entry.getLong("size"), file.length())
            val actual = file.inputStream().use { input ->
                val digest = MessageDigest.getInstance("SHA-256")
                val block = ByteArray(65536)
                while (true) {
                    val count = input.read(block)
                    if (count < 0) break
                    digest.update(block, 0, count)
                }
                hex(digest.digest())
            }
            assertEquals(if (name == CONF && configHash != null) configHash else entry.getString("sha256"), actual)
            result.put(name, actual)
        }
        return result
    }

    private fun fixture(): ByteArray {
        val wav = instrumentation.context.assets.open("asr-fixture.wav").use { it.readBytes() }
        try {
            assertEquals(FIXTURE_SHA, hash(wav))
            assertEquals(226604, wav.size)
            val source = DataInputStream(ByteArrayInputStream(wav))
            fun littleInt(bytes: ByteArray) = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).int
            assertEquals("RIFF", String(source.readNBytes(4), Charsets.US_ASCII))
            assertEquals(wav.size - 8, littleInt(source.readNBytes(4)))
            assertEquals("WAVE", String(source.readNBytes(4), Charsets.US_ASCII))
            var formatValid = false
            var pcm: ByteArray? = null
            while (source.available() > 0) {
                val id = String(source.readNBytes(4), Charsets.US_ASCII)
                val size = littleInt(source.readNBytes(4))
                assertTrue(size >= 0 && size <= source.available())
                val chunk = source.readNBytes(size)
                if (size % 2 != 0) assertEquals(0, source.readUnsignedByte())
                when (id) {
                    "fmt " -> {
                        val format = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)
                        assertEquals(1, format.short.toInt())
                        assertEquals(1, format.short.toInt())
                        assertEquals(16000, format.int)
                        assertEquals(32000, format.int)
                        assertEquals(2, format.short.toInt())
                        assertEquals(16, format.short.toInt())
                        formatValid = true
                    }
                    "data" -> { assertTrue(pcm == null); pcm = chunk }
                }
            }
            assertTrue(formatValid)
            return checkNotNull(pcm).also { assertEquals(226560, it.size) }
        } finally { wav.fill(0) }
    }

    private fun hash(bytes: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(bytes))
    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
    private fun emit(json: JSONObject) { println("SAMANTHA_ASR_PROBE $json") }

    companion object {
        private const val CONF = "conf/mfcc.conf"
        private const val SOURCE_CONF_SHA = "1e2228006d01d805ad1c267fee9f79709ca87ac51bd82b0e3f5c69ba543f0fc4"
        private const val NATIVE_SHA = "139c42691fae9f5a65c390c0a1311fac1fc9119be662469f32e1af6cefbe496f"
        private const val AAR_SHA = "ab2f8b91ac8051561aa325546b35fed9a68b36b8121bac5c6fb927525c4adfad"
        private const val FIXTURE_SHA = "d6e768803b3bc3afcb08326677f3bb872c9beeed29af40d3579bcc14e74484f8"
    }
}
