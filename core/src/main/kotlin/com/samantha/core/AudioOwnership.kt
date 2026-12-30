package com.samantha.core

enum class AudioKind { DIAGNOSTIC, DICTATION, SPEECH, VOICE_ACTIVATION }
data class AudioOwnershipSnapshot(val owner: Long?, val kind: AudioKind?, val quarantined: Boolean = false)

/** Cleanup authority survives execution quarantine; operation slots never prove settlement. */
class AudioOwnership(val authority: RuntimeAdmissionAuthority = RuntimeAdmissionAuthority()) {
    private var current = AudioOwnershipSnapshot(null, null)
    private var attempt: UseAttempt? = null
    private var receipt: PublicationReceipt? = null

    val snapshot: AudioOwnershipSnapshot
        get() = synchronized(authority.monitor) { current.copy(quarantined = current.quarantined || !authority.isClear()) }

    fun acquire(owner: Long, kind: AudioKind): Boolean = synchronized(authority.monitor) {
        if (current.owner != null || current.quarantined || !authority.isClear()) false
        else { current = AudioOwnershipSnapshot(owner, kind); receipt = null; true }
    }

    fun owns(owner: Long): Boolean = synchronized(authority.monitor) { current.owner == owner }

    fun canExecute(owner: Long): Boolean = synchronized(authority.monitor) { executable(owner) }

    private fun executable(owner: Long) = current.owner == owner && !current.quarantined && authority.isClear()

    fun beginUse(owner: Long): UseAttempt? = synchronized(authority.monitor) {
        if (!executable(owner) || attempt != null) null
        else UseAttempt.issue().also { attempt = it }
    }

    fun finishUse(value: UseAttempt): UseCompletion = synchronized(authority.monitor) {
        if (attempt !== value) UseCompletion.IGNORED
        else {
            attempt = null
            if (!current.quarantined && authority.isClear()) UseCompletion.CURRENT else UseCompletion.REVOKED
        }
    }

    fun publication(owner: Long): PublicationReceipt? = synchronized(authority.monitor) {
        if (!executable(owner)) null
        else {
            val existing = receipt
            if (existing == null) PublicationReceipt.issue(authority).also { receipt = it }
            else existing.takeIf { it.phase == PublicationReceipt.Phase.OPEN }
        }
    }

    fun completeCleanup(owner: Long, success: Boolean): Boolean = synchronized(authority.monitor) {
        if (current.owner != owner || current.quarantined) false
        else if (!success) { current = current.copy(quarantined = true); false }
        else release(owner)
    }

    fun release(owner: Long): Boolean = synchronized(authority.monitor) {
        if (current.owner != owner || current.quarantined || attempt != null) false
        else { current = AudioOwnershipSnapshot(null, null); receipt = null; true }
    }
}
