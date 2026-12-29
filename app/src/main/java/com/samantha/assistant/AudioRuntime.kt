package com.samantha.assistant

import android.os.Handler
import android.os.HandlerThread
import com.samantha.core.AudioOwnership
import com.samantha.core.OwnerAllocation

/** All audio modes share one lease, owner namespace and serialized cleanup queue. */
internal object AudioRuntime {
    val ownership = AudioOwnership(RuntimeAdmission.authority)
    private val thread = HandlerThread("samantha-audio").apply { start() }
    val handler = Handler(thread.looper)
    fun nextOwner(): OwnerAllocation = RuntimeAdmission.authority.nextOwner().also {
        if (it is OwnerAllocation.Denied) RuntimePublicationLane.requested(RuntimeAdmission.authority)
    }
    fun isBusy(): Boolean = ownership.snapshot.owner != null || RuntimeAdmission.isQuarantined()
}
