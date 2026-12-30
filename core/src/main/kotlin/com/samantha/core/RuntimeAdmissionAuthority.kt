package com.samantha.core

enum class ProcessQuarantinePhase { CLEAR, REQUESTED, COMMITTED }
enum class ProcessQuarantineReason { UNKNOWN_CROSS_RESOURCE, OWNER_NAMESPACE_EXHAUSTED }
data class ProcessAdmissionSnapshot(val phase: ProcessQuarantinePhase, val reason: ProcessQuarantineReason?) {
    val quarantined: Boolean get() = phase != ProcessQuarantinePhase.CLEAR
}
enum class OwnerDenialReason { QUARANTINED, EXHAUSTED }
sealed interface OwnerAllocation {
    data class Granted(val owner: Long) : OwnerAllocation
    data class Denied(val reason: OwnerDenialReason) : OwnerAllocation
}
enum class UseCompletion { CURRENT, REVOKED, IGNORED }

class UseAttempt private constructor() {
    internal companion object { fun issue() = UseAttempt() }
}
class QuarantineReceipt private constructor() {
    internal companion object { fun issue() = QuarantineReceipt() }
}
class PublicationAttempt private constructor() {
    internal companion object { fun issue() = PublicationAttempt() }
}
class PublicationReceipt private constructor(internal val issuer: RuntimeAdmissionAuthority) {
    internal enum class Phase { OPEN, REVOKED, CLOSED }
    internal var phase = Phase.OPEN
    internal companion object {
        fun issue(issuer: RuntimeAdmissionAuthority) = PublicationReceipt(issuer)
    }
}

/** Shared leaf monitor: callers execute operations/listeners only after returning. */
class RuntimeAdmissionAuthority {
    internal val monitor = Any()
    private var phase = ProcessQuarantinePhase.CLEAR
    private var reason: ProcessQuarantineReason? = null
    private var counter = 0L
    private var quarantineReceipt: QuarantineReceipt? = null
    private var publicationAttempt: PublicationAttempt? = null
    private var publishingReceipt: PublicationReceipt? = null

    val snapshot: ProcessAdmissionSnapshot
        get() = synchronized(monitor) { ProcessAdmissionSnapshot(phase, reason) }

    internal fun isClear(): Boolean = phase == ProcessQuarantinePhase.CLEAR

    private fun request(reason: ProcessQuarantineReason): QuarantineReceipt {
        quarantineReceipt?.let { return it }
        this.reason = reason
        phase = ProcessQuarantinePhase.REQUESTED
        return QuarantineReceipt.issue().also { quarantineReceipt = it }
    }

    fun requestQuarantineUnknown(): QuarantineReceipt = synchronized(monitor) {
        request(ProcessQuarantineReason.UNKNOWN_CROSS_RESOURCE)
    }

    /** The Android adapter additionally enforces its actual main publication lane. */
    fun commitQuarantine(receipt: QuarantineReceipt): Boolean = synchronized(monitor) {
        if (receipt !== quarantineReceipt || phase != ProcessQuarantinePhase.REQUESTED || publicationAttempt != null) false
        else { phase = ProcessQuarantinePhase.COMMITTED; true }
    }

    fun nextOwner(): OwnerAllocation = synchronized(monitor) {
        when {
            !isClear() -> OwnerAllocation.Denied(OwnerDenialReason.QUARANTINED)
            counter == Long.MAX_VALUE -> {
                request(ProcessQuarantineReason.OWNER_NAMESPACE_EXHAUSTED)
                OwnerAllocation.Denied(OwnerDenialReason.EXHAUSTED)
            }
            else -> OwnerAllocation.Granted(++counter)
        }
    }

    fun beginPublication(receipt: PublicationReceipt): PublicationAttempt? = synchronized(monitor) {
        if (receipt.issuer !== this || receipt.phase != PublicationReceipt.Phase.OPEN || !isClear() || publicationAttempt != null) null
        else PublicationAttempt.issue().also { publicationAttempt = it; publishingReceipt = receipt }
    }

    fun finishPublication(attempt: PublicationAttempt): Boolean = synchronized(monitor) {
        if (publicationAttempt !== attempt) false
        else { publicationAttempt = null; publishingReceipt = null; true }
    }

    fun revokePublication(receipt: PublicationReceipt): Boolean = synchronized(monitor) {
        if (receipt.issuer !== this || receipt.phase != PublicationReceipt.Phase.OPEN) false
        else { receipt.phase = PublicationReceipt.Phase.REVOKED; true }
    }

    fun closePublication(receipt: PublicationReceipt): Boolean = synchronized(monitor) {
        if (receipt.issuer !== this || receipt.phase == PublicationReceipt.Phase.CLOSED || publishingReceipt === receipt) false
        else { receipt.phase = PublicationReceipt.Phase.CLOSED; true }
    }
}
