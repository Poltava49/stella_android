package com.samantha.core

enum class InferenceKind { DICTATION, LLM, VOICE_ACTIVATION }
class InferenceLease private constructor(val kind: InferenceKind) {
    internal companion object { fun issue(kind: InferenceKind) = InferenceLease(kind) }
}
data class InferenceSnapshot(val kind: InferenceKind?, val quarantined: Boolean) {
    val busy: Boolean get() = kind != null || quarantined
}

/** Related test generations share an admission slot; unrelated constructors remain autonomous. */
class InferenceOwnership private constructor(
    val authority: RuntimeAdmissionAuthority,
    private val slot: Slot,
) {
    private class Slot {
        var active: InferenceLease? = null
        var issuer: InferenceOwnership? = null
        var attempt: UseAttempt? = null
        var attemptIssuer: InferenceOwnership? = null
        var receipt: PublicationReceipt? = null
    }

    constructor(authority: RuntimeAdmissionAuthority = RuntimeAdmissionAuthority()) : this(authority, Slot())
    private var quarantined = false

    val snapshot: InferenceSnapshot
        get() = synchronized(authority.monitor) { InferenceSnapshot(slot.active?.kind, quarantined || !authority.isClear()) }

    /** Test-only generation factory: allocation is the only effect until a caller publishes the facade. */
    fun replacementForTests(): InferenceOwnership? = synchronized(authority.monitor) {
        if (slot.active != null || slot.attempt != null) null
        else InferenceOwnership(authority, slot)
    }

    fun acquire(kind: InferenceKind): InferenceLease? = synchronized(authority.monitor) {
        if (slot.active != null || slot.attempt != null || quarantined || !authority.isClear()) null
        else InferenceLease.issue(kind).also {
            slot.active = it
            slot.issuer = this
            slot.receipt = null
        }
    }

    private fun executable(lease: InferenceLease) =
        slot.active === lease && slot.issuer === this && !quarantined && authority.isClear()

    fun canExecute(lease: InferenceLease): Boolean = synchronized(authority.monitor) { executable(lease) }

    fun beginUse(lease: InferenceLease): UseAttempt? = synchronized(authority.monitor) {
        if (!executable(lease) || slot.attempt != null) null
        else UseAttempt.issue().also { slot.attempt = it; slot.attemptIssuer = this }
    }

    fun finishUse(value: UseAttempt): UseCompletion = synchronized(authority.monitor) {
        if (slot.attempt !== value || slot.attemptIssuer !== this) UseCompletion.IGNORED
        else {
            slot.attempt = null
            slot.attemptIssuer = null
            if (quarantined) clearSlot()
            if (slot.active != null && slot.issuer === this && !quarantined && authority.isClear()) UseCompletion.CURRENT
            else UseCompletion.REVOKED
        }
    }

    fun publication(lease: InferenceLease): PublicationReceipt? = synchronized(authority.monitor) {
        if (!executable(lease)) null
        else {
            val existing = slot.receipt
            if (existing == null) PublicationReceipt.issue(authority).also { slot.receipt = it }
            else existing.takeIf { it.phase == PublicationReceipt.Phase.OPEN }
        }
    }

    private fun clearSlot() {
        slot.active = null
        slot.issuer = null
        slot.receipt = null
    }

    /** Foreign generations cannot acknowledge another issuer's resource or operation. */
    fun complete(lease: InferenceLease, cleanupSucceeded: Boolean): Boolean = synchronized(authority.monitor) {
        if (slot.active !== lease || slot.issuer !== this || quarantined) false
        else if (slot.attempt != null) {
            if (!cleanupSucceeded) quarantined = true
            false
        } else {
            clearSlot()
            if (!cleanupSucceeded) quarantined = true
            cleanupSucceeded
        }
    }
}
