package com.samantha.assistant

import com.samantha.core.RuntimeAdmissionAuthority

/** The process authority is never replaced by screen, service or test-local gate recreation. */
internal object RuntimeAdmission {
    val authority = RuntimeAdmissionAuthority()
    fun isQuarantined(): Boolean = authority.snapshot.quarantined
}
