package com.samantha.assistant

import android.os.Message
import android.os.Parcel
import android.util.Log
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import org.json.JSONObject

internal data class AsrProcessBoundaryReply(val status: Int, val pid: Int, val uid: Int, val process: String,
    val state: String, val started: Int, val returned: Int, val completed: Int,
    val texts: List<String>, val wipes: BooleanArray, val pins: List<String?>)
internal class AsrProcessBoundaryEvidence(private val output: (String) -> Unit = { Log.i("SamanthaAsrProcessV5", it) }) {
    private var records = 0
    private var bytes = 0
    fun emit(kind: String, data: Map<String, Any?>, terminal: Boolean = false) {
        require(data.keys == fields[kind])
        val json = JSONObject().put("kind", kind)
        data.forEach { (key, value) -> json.put(key, value ?: JSONObject.NULL) }
        val line = PREFIX + json.toString()
        val size = utf8(line).size
        require(admits(records, bytes, size, terminal))
        records++; bytes += size; output(line)
    }
    companion object {
        const val PREFIX = "SAMANTHA_ASR_PROCESS_V5 "
        const val PROCESS = "com.samantha.assistant:asrProcessV5"
        const val WAV = "d6e768803b3bc3afcb08326677f3bb872c9beeed29af40d3579bcc14e74484f8"
        const val PCM = "05aeefa874a275ec6a3fe1130752c499201802050c66a3aad52496521ed5e418"
        const val MANIFEST = "900ea773fafac4aba25fdd3d06ac197180525701d67a10799988b7a938dd3541"
        const val CONFIG = "1e2228006d01d805ad1c267fee9f79709ca87ac51bd82b0e3f5c69ba543f0fc4"
        private val keys = setOf("v","status","pid","uid","process","state","started","returned","completed","texts","pcmWiped","fixtureSha","pcmSha","manifestSha","configSha")
        private val fields = mapOf(
            "header" to setOf("v","runtime","aarSha","nativeSha","archiveSha","manifestSha","configSha","wavSha","pcmSha","sampleRate","pcmBytes","chunkBytes","sdk","abi","maxDecodes","maxLives","timeoutMs"),
            "life" to setOf("label","pid","uid","process","startedBefore"),
            "decode" to setOf("label","index","started","returned","completed","text","sha","pcmWiped"),
            "death" to setOf("label","pid","exitAck","unbound","originalBinderDied"),
            "error" to setOf("label","stage","category"),
            "summary" to setOf("outcome","decodesStarted","decodesCompleted","livesCompleted","cleanupKnown","elapsedMs","limits"))
        fun admits(records: Int, bytes: Int, size: Int, terminal: Boolean): Boolean =
            records >= 0 && bytes >= 0 && size in 0..3500 && records < (if (terminal) 32 else 29) &&
                bytes.toLong() + size <= (if (terminal) 65536 else 57344)
        fun utf8(text: String): ByteArray {
            val buffer = Charsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(text))
            return ByteArray(buffer.remaining()).also { buffer.get(it) }
        }
        fun sane(text: String): Boolean = try {
            text.isNotBlank() && text.length <= 4096 && utf8(text).size <= 16384 && text.any { it in 'а'..'я' || it in 'А'..'Я' || it == 'ё' || it == 'Ё' }
        } catch (_: Exception) { false }
        fun sha(text: String): String = MessageDigest.getInstance("SHA-256").digest(utf8(text)).joinToString("") { "%02x".format(it.toInt() and 255) }
        fun waitBudget(elapsed: Long, cap: Long, cleanup: Boolean): Long {
            require(elapsed >= 0 && cap > 0)
            val left = (if (cleanup) 120000 else 110000) - elapsed
            require(left > 0); return minOf(cap, left)
        }
        fun classify(texts: List<String>, valid: Boolean): String {
            if (!valid || texts.size != 4 || !texts.all(::sane)) return "INVALID"
            return when {
                texts[0] != texts[2] || texts[2] != texts[3] -> "RESET_SUFFICIENCY_REJECTED"
                texts[1] != texts[0] -> "PROCESS_BOUNDARY_EFFECT_OBSERVED"
                else -> "INCONCLUSIVE"
            }
        }
        fun reply(message: Message, opcode: Int): AsrProcessBoundaryReply {
            require(message.what == opcode)
            val parcel = Parcel.obtain()
            try { message.writeToParcel(parcel, 0); require(parcel.dataSize() <= 65536) } finally { parcel.recycle() }
            val bundle = message.data; require(bundle.keySet() == keys)
            @Suppress("DEPRECATION") fun raw(key: String): Any? = bundle.get(key)
            fun number(key: String, min: Int, max: Int): Int {
                val value = raw(key); require(value is Int && value in min..max); return value
            }
            require(number("v", 1, 1) == 1)
            val status = number("status", 0, 9); val pid = number("pid", 1, Int.MAX_VALUE); val uid = number("uid", 0, Int.MAX_VALUE)
            require(raw("process") == PROCESS)
            val state = raw("state"); require(state is String && state in setOf("FRESH","RUNNING","COMPLETE","FAILED","CLOSING"))
            val started = number("started", 0, 2); val returned = number("returned", 0, started); val completed = number("completed", 0, returned)
            val texts = raw("texts"); require(texts is ArrayList<*> && texts.size == completed && texts.all { it is String && sane(it) })
            val wipes = raw("pcmWiped"); require(wipes is BooleanArray && wipes.size == returned)
            val pins = listOf("fixtureSha","pcmSha","manifestSha","configSha").map {
                val value = raw(it); require(value == null || value is String && value.matches(Regex("[0-9a-f]{64}"))); value as String?
            }
            return AsrProcessBoundaryReply(status, pid, uid, PROCESS, state, started, returned, completed, texts.map { it as String }, wipes.copyOf(), pins)
        }
    }
}

/** Production controller and controlled faults use the same one-shot retirement policy. */
internal class AsrProcessBoundaryRetirement {
    private var exitAttempted = false
    @Volatile var unbindAttempted = false
        private set
    @Volatile var unbound = false
        private set
    fun unbind(bound: Boolean, operation: () -> Unit) {
        if (bound && claimUnbind()) {
            operation()
            unbound = true
        }
    }
    fun claimUnbind(): Boolean {
        if (unbindAttempted) return false
        unbindAttempted = true
        return true
    }
    private var deathDeadline: Long? = null
    fun claimExit(): Boolean {
        if (exitAttempted) return false
        exitAttempted = true
        return true
    }
    fun deathWait(now: Long, cap: Long): Long {
        require(cap > 0)
        if (deathDeadline == null) deathDeadline = now + cap
        val remaining = checkNotNull(deathDeadline) - now
        require(remaining > 0)
        return minOf(cap, remaining)
    }
}

/** The dispatch and callback fault linearization point is shared across every process life. */
internal class AsrProcessBoundaryControllerGate {
    private var failure: String? = null
    @Synchronized fun get(): String? = failure
    @Synchronized fun fail(reason: String) { if (failure == null) failure = reason }
    @Synchronized fun <T> admit(cleanup: Boolean = false, dispatch: () -> T): T {
        check(cleanup || failure == null) { "Controller admission closed" }
        return dispatch()
    }
    @Synchronized fun <T> observe(callback: () -> T): T = callback()
    @Synchronized fun receiveReply(expected: () -> Int, actual: Int, enqueue: () -> Boolean) {
        val owner = expected()
        if (owner == 0 || owner != actual || !enqueue()) fail("reply")
    }
}
