package com.samantha.core

enum class MemoryCommandPhase { REVIEW, QUEUED, RUNNING, SAVED, RESULTS, FAILED, UNKNOWN, CANCELLED, UNSUPPORTED }

data class MemoryCommandSnapshot(val phase: MemoryCommandPhase, val error: MemoryError?)

sealed interface MemoryCommandResult {
    data object Saved : MemoryCommandResult
    data class Results(val notes: List<MemoryNote>) : MemoryCommandResult
    data class Failure(val error: MemoryError) : MemoryCommandResult
    data object Unknown : MemoryCommandResult
}

/** A final transcript creates one reviewable command, never an authorization by itself. */
class MemoryCommandSession(
    finalText: String,
    private val repository: MemoryRepository,
    idSupplier: () -> String,
    nowMillis: () -> Long,
) {
    val intent: CommandIntent = CommandParser.parse(finalText)
    private val operation: (() -> MemoryCommandResult)? = when (val command = intent) {
        is CommandIntent.SaveNote -> {
            val note = MemoryNote(idSupplier(), nowMillis(), command.text)
            val work: () -> MemoryCommandResult = { save(note) }
            work
        }
        is CommandIntent.SearchMemory -> {
            { search(command.query) }
        }
        else -> null
    }
    private var phase = when {
        operation != null -> MemoryCommandPhase.REVIEW
        intent == CommandIntent.Stop -> MemoryCommandPhase.CANCELLED
        else -> MemoryCommandPhase.UNSUPPORTED
    }
    private var error: MemoryError? = null
    private var cancelled = phase == MemoryCommandPhase.CANCELLED
    private var runClaimed = false

    val snapshot: MemoryCommandSnapshot
        @Synchronized get() = MemoryCommandSnapshot(phase, error)

    /** The process runner must reserve its bounded slot before consuming this confirmation. */
    @Synchronized
    fun request(): Boolean {
        if (phase != MemoryCommandPhase.REVIEW) return false
        phase = MemoryCommandPhase.QUEUED
        return true
    }

    /** Only the short state transitions hold the monitor; neither authorization nor IO does. */
    fun run(isAuthorized: () -> Boolean): MemoryCommandResult? {
        synchronized(this) {
            if (phase != MemoryCommandPhase.QUEUED || runClaimed) return null
            runClaimed = true
        }
        val authorized = try {
            isAuthorized()
        } catch (_: Exception) {
            false
        }
        val work = synchronized(this) {
            if (phase != MemoryCommandPhase.QUEUED) return null
            if (!authorized) {
                cancel()
                return null
            }
            // Authorization applies to the operation beginning here, including its read-back.
            phase = MemoryCommandPhase.RUNNING
            checkNotNull(operation)
        }
        val result = work()
        return synchronized(this) {
            if (cancelled) return null
            when (result) {
                MemoryCommandResult.Saved -> phase = MemoryCommandPhase.SAVED
                is MemoryCommandResult.Results -> phase = MemoryCommandPhase.RESULTS
                is MemoryCommandResult.Failure -> {
                    phase = MemoryCommandPhase.FAILED
                    error = result.error
                }
                MemoryCommandResult.Unknown -> {
                    phase = MemoryCommandPhase.UNKNOWN
                    error = MemoryError.UNKNOWN
                }
            }
            result
        }
    }

    @Synchronized
    fun cancel() {
        cancelled = true
        phase = MemoryCommandPhase.CANCELLED
        error = null
    }

    @Synchronized
    fun canPresent(): Boolean = !cancelled && when (phase) {
        MemoryCommandPhase.SAVED, MemoryCommandPhase.RESULTS, MemoryCommandPhase.FAILED, MemoryCommandPhase.UNKNOWN -> true
        else -> false
    }

    private fun save(note: MemoryNote): MemoryCommandResult = try {
        repository.save(note)
        MemoryCommandResult.Saved
    } catch (failure: Exception) {
        val known = (failure as? MemoryException)?.reason
        if (known == null || known == MemoryError.UNKNOWN) reconcile(note)
        else MemoryCommandResult.Failure(known)
    }

    /** Exactly one additional read. An absent or different note never authorizes another write. */
    private fun reconcile(note: MemoryNote): MemoryCommandResult = try {
        if (repository.all().any { it == note }) MemoryCommandResult.Saved else MemoryCommandResult.Unknown
    } catch (_: Exception) {
        MemoryCommandResult.Unknown
    }

    private fun search(query: String): MemoryCommandResult = try {
        MemoryCommandResult.Results(repository.search(query))
    } catch (failure: Exception) {
        MemoryCommandResult.Failure((failure as? MemoryException)?.reason ?: MemoryError.STORAGE)
    }
}
