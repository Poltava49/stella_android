package com.samantha.core

import java.util.Locale

/** Worker-owned bounded committed text; endpoint flags never replace caller admission guards. */
class TinyAsrEventAccumulator(private val mode: Mode) {
    enum class Mode { WAKE, DICTATION }
    sealed interface Result
    data class Applied(val completedEndpoint: Boolean, val exactCandidate: Boolean) : Result
    data class Rejected(val reason: Reason) : Result
    enum class Reason { CLOSED, INVALID_BATCH, LIMIT_EXCEEDED }

    private val text = StringBuilder(4096)
    private var utf8Bytes = 0
    private var wordCount = 0 // Saturates at two, including empty committed words.
    private var closed = false
    private var finished = false

    fun push(ownedBytes: ByteArray): Result = apply(ownedBytes, finishing = false)
    fun finish(ownedBytes: ByteArray): Result = apply(ownedBytes, finishing = true)

    fun committedText(): String = try { text.toString() }
    catch (failure: Throwable) { close(); throw failure }

    /** Terminal revocation; immutable strings previously returned cannot be erased here. */
    fun close() {
        closed = true
        clearCurrent()
    }

    private fun apply(ownedBytes: ByteArray, finishing: Boolean): Result = try {
        if (closed || finished) {
            close()
            Rejected(Reason.CLOSED)
        } else {
            when (val parsed = TinyAsrEventParser.parseAndWipe(ownedBytes)) {
                is TinyAsrEventParser.Rejected -> {
                    close()
                    Rejected(Reason.INVALID_BATCH)
                }
                is TinyAsrEventParser.Parsed -> {
                    var completed = false
                    var candidate = false
                    // Parsing validates all events, including discarded partial branches.
                    // Flags cannot escape before later accumulation/overflow checks pass too.
                    for (event in parsed.events) {
                        when (event) {
                            is TinyAsrEventParser.Event.Commit -> event.words.forEach(::append)
                            is TinyAsrEventParser.Event.Partial -> Unit
                            is TinyAsrEventParser.Event.Eou -> {
                                if (mode == Mode.WAKE && !finishing && event.p > 0.5) {
                                    completed = true
                                    candidate = candidate || exactCurrent()
                                    clearCurrent()
                                }
                            }
                        }
                    }
                    if (finishing) finished = true
                    Applied(completed, candidate)
                }
            }
        }
    } catch (_: LimitFailure) {
        close()
        Rejected(Reason.LIMIT_EXCEEDED)
    } catch (failure: Throwable) {
        close()
        throw failure
    } finally {
        // Closed inputs and failures before entering the parser transfer the whole array too.
        ownedBytes.fill(0)
    }

    private fun append(word: TinyAsrEventParser.Word) {
        if (wordCount < 2) wordCount++
        if (word.text.isEmpty()) return
        val separator = if (text.isNotEmpty() && !word.join) 1 else 0
        if (word.text.length > 4096 - text.length - separator) throw LimitFailure()
        val addedBytes = utf8Size(word.text)
        if (mode == Mode.WAKE && addedBytes > 4096 - utf8Bytes - separator) throw LimitFailure()
        if (separator != 0) text.append(' ')
        text.append(word.text)
        utf8Bytes += addedBytes + separator
    }

    private fun exactCurrent(): Boolean {
        if (wordCount != 1) return false
        return when (text.toString().trim().lowercase(Locale.ROOT)) {
            "саманта", "саманта.", "саманта!", "саманта?" -> true
            else -> false
        }
    }

    private fun clearCurrent() {
        for (index in 0 until text.length) text.setCharAt(index, '\u0000')
        text.setLength(0)
        utf8Bytes = 0
        wordCount = 0
    }

    private fun utf8Size(value: String): Int {
        var result = 0
        var index = 0
        while (index < value.length) {
            val scalar = Character.codePointAt(value, index)
            result += when {
                scalar <= 0x7f -> 1
                scalar <= 0x7ff -> 2
                scalar <= 0xffff -> 3
                else -> 4
            }
            index += Character.charCount(scalar)
        }
        return result
    }

    private class LimitFailure : RuntimeException(null, null, false, false)
}
