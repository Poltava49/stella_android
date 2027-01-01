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

    /** Attempt every cleanup and preserve the original listener/ack throwable identity. */
    private fun cleanup(primary: Throwable?, vararg actions: () -> Unit) {
        var failure = primary
        actions.forEach { action ->
            try { action() } catch (error: Throwable) {
                val first = failure
                if (first == null) failure = error else if (first !== error) first.addSuppressed(error)
            }
        }
        if (primary == null) failure?.let { throw it }
    }

    private fun invoke(delivery: Delivery) {
        val authority = delivery.authority
        val attempt = delivery.receipt?.let { authority.beginPublication(it) }
        if (delivery.receipt != null && attempt == null) {
            delivery.action = null
            var primary: Throwable? = null
            try { delivery.ack() }
            catch (failure: Throwable) { primary = failure; throw failure }
            finally {
                cleanup(primary,
                    { if (authority.snapshot.quarantined) committing.add(authority) },
                    { schedule() })
            }
            return
        }
        active = true
        var primary: Throwable? = null
        try { delivery.action?.invoke() }
        catch (failure: Throwable) { primary = failure; throw failure }
        finally {
            delivery.action = null
            cleanup(primary,
                { if (attempt != null) authority.finishPublication(attempt) },
                { delivery.ack() },
                { active = false },
                { if (authority.snapshot.quarantined) committing.add(authority) },
                { schedule() })
        }
    }

    private fun schedule() {
        if (scheduled || active || (deferred.isEmpty() && committing.isEmpty())) return
        scheduled = true
        var failure: Throwable? = null
        val posted = try { main.post { scheduled = false; drain() } }
        catch (error: Throwable) { failure = error; false }
        if (!posted) {
            scheduled = false
            while (deferred.isNotEmpty()) {
                val discarded = deferred.removeFirst()
                discarded.action = null
                try { discarded.ack() } catch (error: Throwable) {
                    val first = failure
                    if (first == null) failure = error else if (first !== error) first.addSuppressed(error)
                }
            }
            committing.clear()
            failure?.let { throw it }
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
