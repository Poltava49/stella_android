package com.samantha.core

/** Each decision applies only to the immediately following addressed storage boundary. */
enum class MemoryEffectBoundary { READ, KEY_CREATE, START_WRITE, FINISH_WRITE, PUBLISH }
enum class MemoryEffectDecision { CURRENT, DENIED }

/** Implemented by the actual operation owner; no default grant or cached success. */
interface MemoryEffectGuard {
    fun check(boundary: MemoryEffectBoundary): MemoryEffectDecision
}

/** Guarded service operations have no fallback to the legacy unguarded storage methods. */
interface GuardedMemoryStorage : MemoryStorage {
    fun read(guard: MemoryEffectGuard): List<MemoryNote>
    fun write(notes: List<MemoryNote>, guard: MemoryEffectGuard)
}

/** A typed denial survives adapter/repository exception wrapping without authorizing IO. */
class MemoryAccessRevoked(val writeStarted: Boolean = false) : Exception("Memory access revoked")

/** Retain both actual failures even when Java suppression is disabled. */
class MemoryCleanupUnknown(
    val primaryFailure: Throwable,
    val cleanupFailure: Throwable,
) : Exception("Memory cleanup is unknown", primaryFailure)

internal fun MemoryEffectGuard.requireCurrent(
    boundary: MemoryEffectBoundary,
    writeStarted: Boolean = false,
) {
    if (check(boundary) != MemoryEffectDecision.CURRENT) throw MemoryAccessRevoked(writeStarted)
}
