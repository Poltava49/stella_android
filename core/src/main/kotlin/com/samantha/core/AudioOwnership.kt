package com.samantha.core

enum class AudioKind { DIAGNOSTIC, DICTATION }
data class AudioOwnershipSnapshot(val owner: Long?, val kind: AudioKind?)

/** The platform owner must clean up audio before releasing its lease. */
class AudioOwnership {
    private var current = AudioOwnershipSnapshot(null, null)

    val snapshot: AudioOwnershipSnapshot
        @Synchronized get() = current

    @Synchronized
    fun acquire(owner: Long, kind: AudioKind): Boolean {
        if (current.owner != null) return false
        current = AudioOwnershipSnapshot(owner, kind)
        return true
    }

    @Synchronized
    fun owns(owner: Long): Boolean = current.owner == owner

    @Synchronized
    fun release(owner: Long): Boolean {
        if (current.owner != owner) return false
        current = AudioOwnershipSnapshot(null, null)
        return true
    }
}
