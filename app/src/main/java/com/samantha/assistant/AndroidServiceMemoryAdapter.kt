package com.samantha.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.samantha.core.*
import java.util.IdentityHashMap
import java.util.UUID

/** Uses the exact manual-memory process worker and actual guarded repository; no private executor. */
internal class AndroidServiceMemoryAdapter(context: Context, private val observer: ServiceMemoryObserver) : ServiceMemoryAdapter {
    private class Job(val registration: ServiceVoiceRegistration, val request: ServiceMemoryRequest,
        val access: ServiceMemoryAccess) {
        var command: MemoryCommandSession? = null
        @Volatile var revoked = false
        var result: MemoryCommandResult? = null
        var terminal: Throwable? = null
        var mutation: Any? = null
        var returned = false
        var released = false
        var taken = false
        var completion: Completion? = null
    }
    private class Completion(val job: Job) : ServiceMemoryCompletion
    private class Result(val issuer: AndroidServiceMemoryAdapter, val job: Job,
        override val result: MemoryCommandResult?, override val cleanup: ServiceVoiceIoSettlement) : ServiceMemoryResult
    private val repository = AndroidMemoryStorage(context.applicationContext).repository()
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val jobs = IdentityHashMap<ServiceVoiceRegistration, Job>()
    private val issued = IdentityHashMap<ServiceMemoryResult, Job>()
    override fun start(registration: ServiceVoiceRegistration, request: ServiceMemoryRequest, access: ServiceMemoryAccess) {
        val job = Job(registration, request, access)
        if (!synchronized(lock) { if (jobs.containsKey(registration) || issued.values.any { it.registration === registration }) false else { jobs[registration] = job; true } }) return
        val argument = request.readArgument()
        if (argument == null || access.check(MemoryEffectBoundary.PUBLISH) != MemoryEffectDecision.CURRENT) {
            releaseWithoutDispatch(job); return
        }
        val text = (if (request.operation == ServiceMemoryOperation.SAVE) "запомни " else "моя память ") + argument
        val command = MemoryCommandSession(text, repository, { UUID.randomUUID().toString() }, System::currentTimeMillis, access)
        synchronized(lock) { job.command = command }
        val accepted = MemoryCommandWorker.enqueueIfIdle(Runnable {
            var original: Throwable? = null
            try {
                if (request.operation == ServiceMemoryOperation.SEARCH) job.mutation = AndroidMemoryStorage.currentMutationToken()
                if (!job.revoked && command.request()) job.result = command.run {
                    !job.revoked && access.check(MemoryEffectBoundary.READ) == MemoryEffectDecision.CURRENT
                }
            } catch (failure: Throwable) {
                synchronized(lock) { job.terminal = failure }
                original = failure
                while (original is MemoryCleanupUnknown) original = original.primaryFailure
            } finally { synchronized(lock) { job.returned = true } }
            original?.let { throw it }
        }, { settled(job) })
        if (!accepted) releaseWithoutDispatch(job)
    }
    private fun releaseWithoutDispatch(job: Job) {
        synchronized(lock) { job.returned = true }
        settled(job)
    }
    private fun settled(job: Job) {
        val completion = synchronized(lock) {
            if (jobs[job.registration] !== job || job.released || !job.returned) return
            job.released = true
            Completion(job).also { job.completion = it }
        }
        if (job.terminal is MemoryCleanupUnknown) RuntimeAdmission.requestQuarantineUnknown()
        // Notification after actual worker finally released its own slot; no callback manufactures settlement.
        if (!main.post { observer.memorySettled(job.registration, completion) }) RuntimeAdmission.requestQuarantineUnknown()
    }
    override fun takeOutcome(registration: ServiceVoiceRegistration, completion: ServiceMemoryCompletion): ServiceMemoryResult? {
        val job = synchronized(lock) {
            jobs[registration]?.takeIf { it.released && it.returned && !it.taken && it.completion === completion }
        } ?: return null
        val allowed = mutationCurrent(job) && !job.revoked && job.access.check(MemoryEffectBoundary.PUBLISH) == MemoryEffectDecision.CURRENT
        return synchronized(lock) {
            if (jobs[registration] !== job || job.taken || job.completion !== completion) return null
            job.taken = true
            val known = job.terminal !is MemoryCleanupUnknown
            Result(this, job, job.result.takeIf { allowed && !job.revoked },
                if (known) ServiceVoiceIoSettlement.SETTLED else ServiceVoiceIoSettlement.UNKNOWN).also {
                issued[it] = job
                if (known) jobs.remove(registration)
                job.result = null
            }
        }
    }
    private fun mutationCurrent(job: Job): Boolean = job.request.operation != ServiceMemoryOperation.SEARCH ||
        (job.mutation != null && job.mutation === AndroidMemoryStorage.currentMutationToken())
    internal fun ownsResult(value: ServiceMemoryResult): Boolean = synchronized(lock) {
        val result = value as? Result ?: return false
        result.issuer === this && issued[value] === result.job && result.job.taken && !result.job.revoked && mutationCurrent(result.job)
    }
    override fun stop(registration: ServiceVoiceRegistration) {
        val command = synchronized(lock) {
            val job = jobs[registration] ?: issued.values.firstOrNull { it.registration === registration } ?: return
            job.revoked = true; job.result = null
            issued.entries.removeAll { it.value === job }
            job.command
        }
        command?.cancel()
    }
}
