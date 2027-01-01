package com.samantha.core

import java.util.Locale
import java.util.UUID

data class MemoryNote(val id: String, val createdAtEpochMillis: Long, val text: String)

interface MemoryStorage {
    fun read(): List<MemoryNote>
    fun write(notes: List<MemoryNote>)
}

enum class MemoryError { INVALID_TEXT, INVALID_QUERY, LIMIT, CONFLICT, STORAGE, UNKNOWN }

class MemoryException(val reason: MemoryError, cause: Throwable? = null) : Exception(reason.name, cause)

/** All repositories for one store must receive the same process-wide lock. */
class MemoryRepository(private val storage: MemoryStorage, private val lock: Any) {
    companion object {
        const val MAX_NOTES = 100
        const val MAX_TEXT_LENGTH = 4000
        const val MAX_QUERY_LENGTH = 256
    }

    fun all(): List<MemoryNote> = synchronized(lock) { ordered(readValidated()) }

    fun search(query: String): List<MemoryNote> {
        if (query.length > MAX_QUERY_LENGTH) throw MemoryException(MemoryError.INVALID_QUERY)
        val needle = query.trim().lowercase(Locale.ROOT)
        return synchronized(lock) {
            ordered(readValidated().filter { it.text.lowercase(Locale.ROOT).contains(needle) })
        }
    }

    fun save(note: MemoryNote) {
        if (!valid(note)) throw MemoryException(MemoryError.INVALID_TEXT)
        synchronized(lock) {
            val previous = readValidated()
            val existing = previous.find { it.id.equals(note.id, ignoreCase = true) }
            if (existing != null) {
                if (existing.createdAtEpochMillis != note.createdAtEpochMillis || existing.text != note.text) {
                    throw MemoryException(MemoryError.CONFLICT)
                }
                return
            }
            if (previous.size >= MAX_NOTES) throw MemoryException(MemoryError.LIMIT)
            commit(previous + note)
        }
    }

    fun all(guard: MemoryEffectGuard): List<MemoryNote> = synchronized(lock) {
        val notes = ordered(readValidated(guard))
        guard.requireCurrent(MemoryEffectBoundary.PUBLISH)
        notes
    }

    fun search(query: String, guard: MemoryEffectGuard): List<MemoryNote> {
        if (query.length > MAX_QUERY_LENGTH) throw MemoryException(MemoryError.INVALID_QUERY)
        val needle = query.trim().lowercase(Locale.ROOT)
        return synchronized(lock) {
            val notes = ordered(readValidated(guard).filter { it.text.lowercase(Locale.ROOT).contains(needle) })
            guard.requireCurrent(MemoryEffectBoundary.PUBLISH)
            notes
        }
    }

    fun save(note: MemoryNote, guard: MemoryEffectGuard) = save(note, guard) {}

    /** Local commit-risk bookkeeping; this callback is not authorization or cleanup proof. */
    internal fun save(note: MemoryNote, guard: MemoryEffectGuard, onWriteReturned: () -> Unit) {
        if (!valid(note)) throw MemoryException(MemoryError.INVALID_TEXT)
        synchronized(lock) {
            val previous = readValidated(guard)
            val existing = previous.find { it.id.equals(note.id, ignoreCase = true) }
            if (existing != null) {
                if (existing.createdAtEpochMillis != note.createdAtEpochMillis || existing.text != note.text) {
                    throw MemoryException(MemoryError.CONFLICT)
                }
                guard.requireCurrent(MemoryEffectBoundary.PUBLISH)
                return
            }
            if (previous.size >= MAX_NOTES) throw MemoryException(MemoryError.LIMIT)
            commit(previous + note, guard, onWriteReturned)
        }
    }

    fun delete(id: String) {
        if (!validId(id)) throw MemoryException(MemoryError.INVALID_TEXT)
        synchronized(lock) {
            val previous = readValidated()
            val updated = previous.filterNot { it.id.equals(id, ignoreCase = true) }
            if (updated.size != previous.size) commit(updated)
        }
    }

    private fun readValidated(): List<MemoryNote> {
        try {
            val notes = storage.read().toList()
            if (notes.size > MAX_NOTES || notes.any { !valid(it) } ||
                notes.map { it.id.lowercase(Locale.ROOT) }.toSet().size != notes.size) {
                throw IllegalStateException("Invalid memory schema")
            }
            return notes
        } catch (error: Exception) {
            throw MemoryException(MemoryError.STORAGE, error)
        }
    }

    private fun commit(expected: List<MemoryNote>) {
        try {
            storage.write(expected)
            if (readValidated() != expected) throw IllegalStateException("Memory write not confirmed")
        } catch (error: Exception) {
            // A write can commit before reporting failure. The next operation must read first.
            throw MemoryException(MemoryError.UNKNOWN, error)
        }
    }

    private fun guardedStorage(): GuardedMemoryStorage = storage as? GuardedMemoryStorage
        ?: throw MemoryException(MemoryError.STORAGE)

    private fun readValidated(guard: MemoryEffectGuard): List<MemoryNote> {
        try {
            val guarded = guardedStorage()
            // This check follows acquisition of the repository's shared transaction lock.
            guard.requireCurrent(MemoryEffectBoundary.READ)
            val notes = guarded.read(guard).toList()
            guard.requireCurrent(MemoryEffectBoundary.READ)
            if (notes.size > MAX_NOTES || notes.any { !valid(it) } ||
                notes.map { it.id.lowercase(Locale.ROOT) }.toSet().size != notes.size) {
                throw IllegalStateException("Invalid memory schema")
            }
            return notes
        } catch (failure: MemoryAccessRevoked) {
            throw failure
        } catch (failure: MemoryCleanupUnknown) {
            throw failure
        } catch (failure: Exception) {
            throw MemoryException(MemoryError.STORAGE, failure)
        }
    }

    private fun commit(
        expected: List<MemoryNote>,
        guard: MemoryEffectGuard,
        onWriteReturned: () -> Unit,
    ) {
        try {
            val guarded = guardedStorage()
            guard.requireCurrent(MemoryEffectBoundary.START_WRITE)
            guarded.write(expected, guard)
            onWriteReturned()
            if (readValidated(guard) != expected) throw IllegalStateException("Memory write not confirmed")
            guard.requireCurrent(MemoryEffectBoundary.PUBLISH, writeStarted = true)
        } catch (failure: MemoryAccessRevoked) {
            // The immutable typed denial is never replaced by a general storage wrapper.
            throw failure
        } catch (failure: MemoryCleanupUnknown) {
            throw failure
        } catch (failure: Exception) {
            // Never repeat an uncertain write; any reconciliation must use this same guard.
            throw MemoryException(MemoryError.UNKNOWN, failure)
        }
    }

    private fun ordered(notes: List<MemoryNote>): List<MemoryNote> =
        notes.sortedWith(compareByDescending<MemoryNote> { it.createdAtEpochMillis }.thenBy { it.id })

    private fun valid(note: MemoryNote): Boolean = validId(note.id) && note.createdAtEpochMillis >= 0 &&
        note.text.length <= MAX_TEXT_LENGTH && note.text.isNotBlank()

    private fun validId(id: String): Boolean = try {
        UUID.fromString(id).toString().equals(id, ignoreCase = true)
    } catch (_: IllegalArgumentException) {
        false
    }
}
