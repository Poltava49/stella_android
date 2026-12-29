package com.samantha.assistant

import android.os.Handler
import android.os.Looper
import com.samantha.core.PublicationReceipt
import com.samantha.core.RuntimeAdmissionAuthority
import com.samantha.core.ProcessQuarantinePhase
import java.util.ArrayDeque

/** Actual main-only callback lane; nested Looper delivery retains each original record. */
internal object RuntimePublicationLane {
    private val main = Handler(Looper.getMainLooper())
    private class Delivery(val authority: RuntimeAdmissionAuthority, val receipt: PublicationReceipt?,
        var action: (() -> Unit)?, val ack: () -> Unit)
    private val deferred = ArrayDeque<Delivery>()
    private val committing = mutableSetOf<RuntimeAdmissionAuthority>()
    private var active = false
    private var scheduled = false

    fun requested(authority: RuntimeAdmissionAuthority) {
        main.post {
            committing.add(authority)
            if (!active) drain()
        }
    }

    fun deliver(authority: RuntimeAdmissionAuthority, receipt: PublicationReceipt?, action: () -> Unit, ack: () -> Unit = {}) {
        check(Looper.myLooper() === Looper.getMainLooper())
        val delivery = Delivery(authority, receipt, action, ack)
        if (active || deferred.isNotEmpty()) { deferred.addLast(delivery); schedule() } else invoke(delivery)
    }

    private fun invoke(delivery: Delivery) {
        val authority = delivery.authority
        val attempt = delivery.receipt?.let { authority.beginPublication(it) }
        if (delivery.receipt != null && attempt == null) {
            delivery.action = null
            delivery.ack()
            if (authority.snapshot.quarantined) committing.add(authority)
            schedule()
            return
        }
        active = true
        var primary: Throwable? = null
        try { delivery.action?.invoke() }
        catch (failure: Throwable) { primary = failure; throw failure }
        finally {
            delivery.action = null
            try {
                if (attempt != null) authority.finishPublication(attempt)
                delivery.ack()
            } catch (cleanup: Throwable) {
                val failure = primary
                if (failure == null) throw cleanup else if (failure !== cleanup) failure.addSuppressed(cleanup)
            } finally {
                active = false
                if (authority.snapshot.quarantined) committing.add(authority)
                schedule()
            }
        }
    }

    private fun schedule() {
        if (scheduled || active || (deferred.isEmpty() && committing.isEmpty())) return
        scheduled = true
        if (!main.post { scheduled = false; drain() }) {
            scheduled = false
            while (deferred.isNotEmpty()) {
                val discarded = deferred.removeFirst()
                discarded.action = null
                discarded.ack()
            }
            committing.clear()
        }
    }

    private fun drain() {
        if (active) return
        val authorities = committing.toList()
        committing.clear()
        authorities.forEach {
            if (it.snapshot.phase == ProcessQuarantinePhase.REQUESTED) it.commitQuarantine(it.requestQuarantineUnknown())
        }
        if (deferred.isNotEmpty()) invoke(deferred.removeFirst())
    }
}
