package com.samantha.assistant

import com.samantha.core.InferenceOwnership

/** Shared process admission for every dictation and local-model operation. */
internal object InferenceRuntime {
    @Volatile private var gate = InferenceOwnership()
    val ownership: InferenceOwnership get() = gate
    fun isBusy(): Boolean = gate.snapshot.busy
    fun isQuarantined(): Boolean = gate.snapshot.quarantined
    // Only instrumentation uses a fresh process admission after deliberate quarantine tests.
    internal fun resetForTests() { gate = InferenceOwnership() }
}
