package com.samantha.core

enum class InferenceKind { DICTATION, LLM }
class InferenceLease internal constructor(val kind: InferenceKind)
data class InferenceSnapshot(val kind: InferenceKind?, val quarantined: Boolean) {
    val busy: Boolean get() = kind != null || quarantined
}

/** Leaf monitor: no callbacks, platform calls, or acquisition of another lock. */
class InferenceOwnership {
    private var active: InferenceLease? = null
    private var quarantined = false

    val snapshot: InferenceSnapshot
        @Synchronized get() = InferenceSnapshot(active?.kind, quarantined)

    @Synchronized
    fun acquire(kind: InferenceKind): InferenceLease? {
        if (active != null || quarantined) return null
        return InferenceLease(kind).also { active = it }
    }

    /** Identity is a capability: another gate's lease and duplicate completions are inert. */
    @Synchronized
    fun complete(lease: InferenceLease, cleanupSucceeded: Boolean): Boolean {
        if (active !== lease) return false
        active = null
        if (!cleanupSucceeded) quarantined = true
        return cleanupSucceeded
    }
}
