package com.samantha.core

enum class AudioKind { DIAGNOSTIC, DICTATION, SPEECH }
data class AudioOwnershipSnapshot(val owner: Long?, val kind: AudioKind?, val quarantined: Boolean = false)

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
    fun completeCleanup(owner: Long, success: Boolean): Boolean {
        if (current.owner != owner || current.quarantined) return false
        if (!success) {
            current = current.copy(quarantined = true)
            return false
        }
        return release(owner)
    }

    @Synchronized
    fun release(owner: Long): Boolean {
        if (current.owner != owner || current.quarantined) return false
        current = AudioOwnershipSnapshot(null, null)
        return true
    }
}
