package com.samantha.assistant

import android.os.Looper

/** Issued on main from a binding-owned whole-results lease; worker reads are pure. */
internal class SummaryAccess private constructor(
    private val lease: WebSearchCoordinator.SourceAuthority,
    private val freshAllowed: (() -> Boolean)? = null,
) {
    @Volatile private var active = true
    /** Pure owned revocation state; never invokes the lease or fresh external guard. */
    internal val locallyActive: Boolean get() = active
    fun allowed(): Boolean = try { active && lease.isValid && (freshAllowed?.invoke() ?: true) } catch (_: RuntimeException) { false }
    fun revoke() { active = false }
    override fun toString() = "SummaryAccess"
    companion object {
        internal fun issueForBinding(lease: WebSearchCoordinator.SourceAuthority): SummaryAccess {
            check(Looper.myLooper() === Looper.getMainLooper())
            return SummaryAccess(lease)
        }
        internal fun issueForBinding(lease: WebSearchCoordinator.SourceAuthority, freshAllowed: () -> Boolean): SummaryAccess {
            check(Looper.myLooper() === Looper.getMainLooper())
            return SummaryAccess(lease, freshAllowed)
        }
    }
}

internal class SummaryTicket private constructor() {
    override fun toString() = "SummaryTicket"
    companion object { internal fun issue() = SummaryTicket() }
}
internal enum class SummaryRejection { NO_OWNER, INVALID_PROMPT, ADMISSION_DENIED, ACCESS_LOST }
internal sealed class SummaryAdmission {
    class Accepted(val ticket: SummaryTicket) : SummaryAdmission() {
        override fun toString() = "SummaryAdmission.Accepted"
    }
    class Rejected(val reason: SummaryRejection) : SummaryAdmission() {
        override fun toString() = "SummaryAdmission.Rejected($reason)"
    }
}
internal sealed class SummaryTerminal {
    class Generated(val finalText: String) : SummaryTerminal() {
        override fun toString() = "SummaryTerminal.Generated"
    }
    object Cancelled : SummaryTerminal()
    object OutputLimit : SummaryTerminal()
    object GenerationLimit : SummaryTerminal()
    object ResourceLimit : SummaryTerminal()
    object EngineFailure : SummaryTerminal()
    object CleanupUnknown : SummaryTerminal()
    object Withdrawn : SummaryTerminal()
    override fun toString() = "SummaryTerminal"
}
internal sealed class SummaryEvent {
    object WithdrawalRequested : SummaryEvent()
    class Finished(val terminal: SummaryTerminal) : SummaryEvent() {
        override fun toString() = "SummaryEvent.Finished"
    }
    override fun toString() = "SummaryEvent"
}
