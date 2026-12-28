package com.samantha.assistant

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Closed diagnostic protocol. This source is excluded from release. */
internal object AsrProcessBoundaryProtocol {
    const val STATUS = 1
    const val PAIR = 2
    const val SINGLE = 3
    const val EXIT = 4
    const val OK = 0
    const val INVALID_REQUEST = 1
    const val DENIED = 2
    const val BUSY = 3
    const val STATE = 4
    const val ASSET = 5
    const val DECODE = 6
    const val TIMEOUT = 7
    const val CLEANUP = 8
    const val PROCESS = 9
    const val PROCESS_NAME = "com.samantha.assistant:asrProcessV5"
    const val SERVICE_CLASS = "com.samantha.assistant.AsrProcessBoundaryProbeService"

    fun requestStatus(opcode: Int, sendingUid: Int, ownUid: Int, hasReply: Boolean,
        arg1: Int, arg2: Int, hasObject: Boolean, dataEmpty: Boolean): Int = when {
        sendingUid < 0 || sendingUid != ownUid -> DENIED
        opcode !in STATUS..EXIT || !hasReply || arg1 != 0 || arg2 != 0 || hasObject || !dataEmpty -> INVALID_REQUEST
        else -> OK
    }

    fun validText(text: String): Boolean = text.isNotBlank() && text.length <= 4096 &&
        text.any { it in 'а'..'я' || it in 'А'..'Я' || it == 'ё' || it == 'Ё' } &&
        Charsets.UTF_8.newEncoder().canEncode(text) && text.toByteArray(Charsets.UTF_8).size <= 16384

    fun withinParcelLimit(bytes: Int): Boolean = bytes in 0..65536
}

/** The entry lock is released by recognize's first cancellation callback, before model IO. */
internal class AsrProcessBoundaryAdmission {
    private val gate = ReentrantLock()
    private var used = false
    @Volatile var state: String = "FRESH"
        private set
    @Volatile var retired: Boolean = false
        private set

    fun admitMode(opcode: Int): Int = gate.withLock {
        when {
            opcode != AsrProcessBoundaryProtocol.PAIR && opcode != AsrProcessBoundaryProtocol.SINGLE ->
                AsrProcessBoundaryProtocol.INVALID_REQUEST
            retired -> AsrProcessBoundaryProtocol.STATE
            used -> if (state == "RUNNING") AsrProcessBoundaryProtocol.BUSY else AsrProcessBoundaryProtocol.STATE
            state != "FRESH" -> AsrProcessBoundaryProtocol.STATE
            else -> {
                used = true
                state = "RUNNING"
                AsrProcessBoundaryProtocol.OK
            }
        }
    }

    fun retire(): Boolean = gate.withLock {
        val first = !retired
        retired = true
        state = "CLOSING"
        first
    }

    fun complete(success: Boolean) = gate.withLock {
        if (!retired) state = if (success) "COMPLETE" else "FAILED"
    }

    fun canDecode(): Boolean = state == "RUNNING" && !retired

    /** Success transfers the held entry lock to the same worker's enteredDecode/finally. */
    fun beginDecodeEntry(): Boolean {
        gate.lock()
        if (!canDecode()) {
            gate.unlock()
            return false
        }
        return true
    }

    fun enteredDecode() = gate.unlock()
}
