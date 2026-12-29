package com.samantha.assistant

import com.samantha.core.InferenceOwnership

/** Shared process admission for every dictation and local-model operation. */
internal object InferenceRuntime {
    @Volatile private var gate = InferenceOwnership(RuntimeAdmission.authority)
    val ownership: InferenceOwnership get() = gate
    fun isBusy(): Boolean = gate.snapshot.busy || RuntimeAdmission.isQuarantined()
    fun isQuarantined(): Boolean = gate.snapshot.quarantined || RuntimeAdmission.isQuarantined()
    // Instrumentation may replace a settled legacy local gate, never the process authority.
    @Synchronized internal fun resetForTests() {
        check(gate.snapshot.kind == null)
        gate = InferenceOwnership(RuntimeAdmission.authority)
    }
}
