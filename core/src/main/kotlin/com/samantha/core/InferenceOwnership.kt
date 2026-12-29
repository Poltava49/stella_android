package com.samantha.core

enum class InferenceKind { DICTATION, LLM }
class InferenceLease private constructor(val kind: InferenceKind) {
    internal companion object { fun issue(kind: InferenceKind) = InferenceLease(kind) }
}
data class InferenceSnapshot(val kind: InferenceKind?, val quarantined: Boolean) {
    val busy: Boolean get() = kind != null || quarantined
}

/** All gate and process transitions share one leaf monitor, with no external calls. */
class InferenceOwnership(val authority: RuntimeAdmissionAuthority = RuntimeAdmissionAuthority()) {
    private var active: InferenceLease? = null
    private var quarantined = false
    private var attempt: UseAttempt? = null
    private var receipt: PublicationReceipt? = null

    val snapshot: InferenceSnapshot
        get() = synchronized(authority.monitor) { InferenceSnapshot(active?.kind, quarantined || !authority.isClear()) }

    fun acquire(kind: InferenceKind): InferenceLease? = synchronized(authority.monitor) {
        if (active != null || quarantined || !authority.isClear()) null
        else InferenceLease.issue(kind).also { active = it; receipt = null }
    }

    private fun executable(lease: InferenceLease) = active === lease && !quarantined && authority.isClear()

    fun canExecute(lease: InferenceLease): Boolean = synchronized(authority.monitor) { executable(lease) }

    fun beginUse(lease: InferenceLease): UseAttempt? = synchronized(authority.monitor) {
        if (!executable(lease) || attempt != null) null
        else UseAttempt.issue().also { attempt = it }
    }

    fun finishUse(value: UseAttempt): UseCompletion = synchronized(authority.monitor) {
        if (attempt !== value) UseCompletion.IGNORED
        else {
            attempt = null
            if (quarantined) active = null
            if (active != null && !quarantined && authority.isClear()) UseCompletion.CURRENT else UseCompletion.REVOKED
        }
    }

    fun publication(lease: InferenceLease): PublicationReceipt? = synchronized(authority.monitor) {
        if (!executable(lease)) null
        else {
            val existing = receipt
            if (existing == null) PublicationReceipt.issue(authority).also { receipt = it }
            else existing.takeIf { it.phase == PublicationReceipt.Phase.OPEN }
        }
    }

    /** Without an outstanding attempt, preserve the original completion return/state table. */
    fun complete(lease: InferenceLease, cleanupSucceeded: Boolean): Boolean = synchronized(authority.monitor) {
        if (active !== lease || quarantined) false
        else if (attempt != null) {
            if (!cleanupSucceeded) quarantined = true
            false
        } else {
            active = null
            receipt = null
            if (!cleanupSucceeded) quarantined = true
            cleanupSucceeded
        }
    }
}
