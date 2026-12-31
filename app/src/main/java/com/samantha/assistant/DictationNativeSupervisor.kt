package com.samantha.assistant

import com.samantha.core.DictationSession
import com.samantha.core.InferenceLease
import com.samantha.core.InferenceOwnership
import com.samantha.core.PublicationReceipt
import com.samantha.core.UseCompletion
import java.util.concurrent.atomic.AtomicBoolean

internal enum class DictationNativeCall { LOAD, NEW_SESSION, PUSH, FINISH, CLOSE_SESSION, CLOSE_MODELS }
internal enum class DictationNativeRelease { NOT_ACQUIRED, OWNED, RELEASED, UNKNOWN }
internal enum class DictationNativeStop { STOP, CANCEL, ROUTE_LOSS, PERMISSION_LOSS, ADMISSION_LOSS, TIMEOUT }

/** Resource facts only: no transcript, PCM, native handle or publication authority. */
internal data class DictationNativeSnapshot(
    val inFlight: DictationNativeCall?,
    val models: DictationNativeRelease,
    val recognizer: DictationNativeRelease,
    val operationFailure: Throwable?,
    val finishFailure: Throwable?,
    val recognizerCloseFailure: Throwable?,
    val modelCloseFailure: Throwable?,
)

internal interface DictationNativeOperationPort {
    fun <T : Any> run(call: DictationNativeCall, action: () -> T): T
    fun snapshot(): DictationNativeSnapshot
}

internal fun interface DictationObservedDecoderFactory {
    fun create(observations: DictationNativeOperationPort): DictationCoordinator.Decoder
}

/** One-way publication revocation; no reset and no ownership substitution. */
internal class DictationNativeFence {
    private val stopped = AtomicBoolean(false)
    val revoked: Boolean get() = stopped.get()
    fun revoke() { stopped.set(true) }

    internal interface StopObservation {
        val reason: DictationNativeStop
        val at: Long?
        val failure: Throwable?
    }
    private class FirstStop(val issuer: Any, val binding: DictationNativeBinding,
        override val reason: DictationNativeStop, override val at: Long?,
        override val failure: Throwable?) : StopObservation
    private var firstStop: FirstStop? = null
    private var clockIssuer: Any? = null
    private var clockBinding: DictationNativeBinding? = null
    private var lastClock: Long? = null

    @Synchronized
    internal fun observation(issuer: Any, binding: DictationNativeBinding): StopObservation? =
        firstStop?.takeIf { it.issuer === issuer && it.binding === binding }

    /** Called under supervisor clock serialization; clock itself holds no fence/record monitor. */
    internal fun observeStop(issuer: Any, binding: DictationNativeBinding, reason: DictationNativeStop,
        clock: () -> Long): StopObservation {
        observation(issuer, binding)?.let { return it }
        var at: Long? = null
        var failure: Throwable? = null
        try {
            val now = clock()
            observeClock(issuer, binding, now)
            val anchor = if (reason == DictationNativeStop.TIMEOUT) binding.decodeDeadlineMillis else now
            check(anchor >= 0 && anchor <= Long.MAX_VALUE - 5000L) { "Dictation stop deadline overflow" }
            at = now
        } catch (error: Throwable) { failure = error }
        return synchronized(this) {
            val previous = firstStop
            if (previous != null) {
                check(previous.issuer === issuer && previous.binding === binding)
                previous
            } else FirstStop(issuer, binding, reason, at, failure).also {
                firstStop = it
                stopped.set(true)
            }
        }
    }

    @Synchronized
    internal fun observeClock(issuer: Any, binding: DictationNativeBinding, now: Long) {
        check((clockIssuer == null || clockIssuer === issuer) &&
            (clockBinding == null || clockBinding === binding)) { "Foreign dictation clock" }
        check(now >= 0 && (lastClock == null || now >= checkNotNull(lastClock))) { "Invalid dictation clock" }
        clockIssuer = issuer
        clockBinding = binding
        lastClock = now
    }
}

internal data class DictationNativeBinding(
    val session: DictationSession,
    val token: Long,
    val owner: Long?,
    val gate: InferenceOwnership,
    val lease: InferenceLease,
    val publication: PublicationReceipt,
    val fence: DictationNativeFence,
    val factory: DictationObservedDecoderFactory,
    val decodeDeadlineMillis: Long,
)

/** Constructor seam wraps only the same actual gate's finishUse delegate. */
internal fun interface DictationUseFinalizer {
    fun finish(settleActual: () -> UseCompletion): UseCompletion
}

internal data class DictationUseSettlement(
    val native: DictationNativeSnapshot,
    val delegateInvoked: Int,
    val actualCompletion: UseCompletion?,
    val useSettlementFailure: Throwable?,
    val knownCleanup: Boolean,
)

internal class DictationNativeRegistration private constructor(
    internal val binding: DictationNativeBinding,
    internal val issuer: Any,
    internal val state: Any,
) {
    internal companion object {
        fun issue(binding: DictationNativeBinding, issuer: Any, state: Any) =
            DictationNativeRegistration(binding, issuer, state)
    }
}

/** No native work runs on control, and no coordinator/authority call holds the leaf monitor. */
internal class DictationNativeSupervisor(
    private val control: java.util.concurrent.ScheduledExecutorService,
    private val nowMillis: () -> Long,
    private val decodeWorker: java.util.concurrent.Executor = DictationCoordinator.SHARED_WORKER,
    private val useFinalizer: DictationUseFinalizer = DictationUseFinalizer { it() },
) {
    private class Record(val binding: DictationNativeBinding) {
        val lock = Any()
        lateinit var registration: DictationNativeRegistration
        var admitted = false
        var dispatched = false
        var returned = false
        var worker: Thread? = null
        var attempt: com.samantha.core.UseAttempt? = null
        var observed = false
        var inFlight: DictationNativeCall? = null
        var models = DictationNativeRelease.NOT_ACQUIRED
        var recognizer = DictationNativeRelease.NOT_ACQUIRED
        var hasModels = false
        var hasRecognizer = false
        var closedRecognizer = false
        var closedModels = false
        var operationFailure: Throwable? = null
        var finishFailure: Throwable? = null
        var recognizerCloseFailure: Throwable? = null
        var modelCloseFailure: Throwable? = null
        var outerFailure: Throwable? = null
        var controlFailure: Throwable? = null
        var hasClock = false
        var lastClock = 0L
        var decodeExit: Long? = null
        var cleanupAnchor: Long? = null
        var stop: DictationNativeStop? = null
        var pendingStopAdopted = false
        var unknown = false
        var settling = false
        var finalizerActive = false
        var settleStarted = false
        var actualSettled = false
        var settleReturned = false
        var delegateInvoked = 0
        var completion: UseCompletion? = null
        var timer: java.util.concurrent.ScheduledFuture<*>? = null
        var timerClosed = false
    }

    fun register(binding: DictationNativeBinding): DictationNativeRegistration {
        val r = Record(binding)
        val registration = DictationNativeRegistration.issue(binding, this, r)
        r.registration = registration
        // ROOT associates this exact immutable binding before calling register.
        if (!DictationCoordinator.matchesNativeOperation(registration, null) ||
            binding.token != binding.session.token ||
            (binding.fence.revoked && binding.fence.observation(this, binding) == null) ||
            binding.session.decodeDeadlineMillis != binding.decodeDeadlineMillis ||
            binding.session.snapshot.phase != com.samantha.core.DictationPhase.DECODING ||
            !binding.gate.canExecute(binding.lease) || binding.gate.publication(binding.lease) !== binding.publication) {
            throw java.util.concurrent.CancellationException("Foreign dictation binding")
        }
        r.admitted = true
        adoptPendingStop(r)
        val now = fresh(r)
        expire(r, now)
        if (now >= binding.decodeDeadlineMillis) stopAt(r, DictationNativeStop.TIMEOUT, binding.decodeDeadlineMillis)
        schedule(r)
        return registration
    }

    fun dispatch(registration: DictationNativeRegistration, work: (DictationNativeRegistration) -> Unit) {
        val r = own(registration)
        synchronized(r.lock) { check(!r.dispatched); r.dispatched = true }
        try {
            decodeWorker.execute {
                synchronized(r.lock) { r.worker = Thread.currentThread() }
                var entryFailure: Throwable? = null
                try {
                    if (!entry(r, null)) {
                        val now = fresh(r)
                        expire(r, now)
                        stopAt(r, DictationNativeStop.ADMISSION_LOSS, now)
                    }
                } catch (failure: Throwable) { entryFailure = failure; failClosed(r, failure) }
                // Always reach ROOT's own finally/wipe, even for a stale queued job.
                // ROOT checks fence/current/session/lease BEFORE beginUse.
                try { work(registration) }
                catch (failure: Throwable) {
                    operationFailure(r, failure)
                    if (entryFailure == null) entryFailure = failure else retain(entryFailure, failure)
                } finally {
                    synchronized(r.lock) { r.returned = true }
                    try { closeTimerIfDone(r) }
                    catch (failure: Throwable) {
                        failClosed(r, failure)
                        if (entryFailure == null) entryFailure = failure else retain(entryFailure, failure)
                    }
                }
                entryFailure?.let { throw it }
            }
        } catch (failure: Throwable) {
            synchronized(r.lock) { r.returned = true }
            failClosed(r, failure)
            throw failure
        }
    }

    fun enter(registration: DictationNativeRegistration, attempt: com.samantha.core.UseAttempt): DictationNativeOperationPort {
        val r = own(registration)
        worker(r)
        if (!DictationCoordinator.matchesNativeOperation(registration, attempt))
            throw java.util.concurrent.CancellationException("Foreign dictation use")
        synchronized(r.lock) { check(r.attempt == null && !r.settleStarted); r.attempt = attempt }
        if (!entry(r, attempt)) throw java.util.concurrent.CancellationException("Dictation use denied")
        return object : DictationNativeOperationPort {
            override fun <T : Any> run(call: DictationNativeCall, action: () -> T): T = runActual(r, call, action)
            override fun snapshot(): DictationNativeSnapshot = observedSnapshot(r)
        }
    }

    fun observeDecode(registration: DictationNativeRegistration, action: () -> String): String {
        val r = own(registration)
        worker(r)
        val attempt = synchronized(r.lock) { r.attempt }
        check(attempt != null && entry(r, attempt))
        synchronized(r.lock) { check(!r.observed && !r.settleStarted); r.observed = true }
        var primary: Throwable? = null
        try { return action() }
        catch (failure: Throwable) { primary = failure; operationFailure(r, failure); throw failure }
        finally {
            try {
                val exit = fresh(r)
                if (exit >= r.binding.decodeDeadlineMillis) stopAt(r, DictationNativeStop.TIMEOUT, r.binding.decodeDeadlineMillis)
                anchor(r, exit)
            } catch (failure: Throwable) {
                if (primary == null) operationFailure(r, failure)
                failClosed(r, failure)
                if (primary == null) throw failure else retain(primary, failure)
            }
        }
    }

    internal fun observePendingStop(binding: DictationNativeBinding, reason: DictationNativeStop) {
        if (!DictationCoordinator.matchesPendingNativeOperation(binding, this)) return
        val observation = synchronized(clockLock) {
            if (!DictationCoordinator.matchesPendingNativeOperation(binding, this)) return
            binding.fence.observeStop(this, binding, reason, nowMillis)
        }
        observation.failure?.let { throw it }
    }

    fun stop(registration: DictationNativeRegistration, reason: DictationNativeStop): Boolean {
        val r = ownedOrNull(registration) ?: return false
        if (synchronized(r.lock) { r.stop != null || r.settleReturned }) return false
        try { observePendingStop(r.binding, reason) }
        catch (failure: Throwable) {
            try { adoptPendingStop(r) } catch (secondary: Throwable) { retain(failure, secondary) }
            throw failure
        }
        val adopted = adoptPendingStop(r)
        val observation = r.binding.fence.observation(this, r.binding)
        val at = observation?.at
        if (at != null) {
            val now = synchronized(r.lock) { if (r.hasClock) maxOf(at, r.lastClock) else at }
            expire(r, now)
        }
        return adopted
    }

    fun snapshot(registration: DictationNativeRegistration): DictationNativeSnapshot = observedSnapshot(own(registration))

    fun settle(registration: DictationNativeRegistration, settleActual: () -> UseCompletion): DictationUseSettlement {
        val r = own(registration)
        worker(r)
        synchronized(r.lock) {
            check(!r.settleStarted && r.attempt != null)
            r.settleStarted = true
            r.settling = true
        }
        // Bookkeeping failure must not prevent the one actual outer settlement attempt.
        try {
            val now = fresh(r)
            expire(r, now)
            if (!nativeReleased(r) || !captureKnown(r) || synchronized(r.lock) { r.unknown }) quarantine(r, null)
        } catch (failure: Throwable) { settlementFailure(r, failure) }
        var wrapperResult: UseCompletion? = null
        try {
            synchronized(r.lock) { r.finalizerActive = true }
            wrapperResult = useFinalizer.finish {
                val violation = synchronized(r.lock) {
                    // A retained callback has no authority once this wrapper stack ends.
                    // Refuse it before counters, actual finishUse or shared state changes.
                    check(r.finalizerActive) { "Dictation use delegate is closed" }
                    val failure = when {
                        r.worker !== Thread.currentThread() ->
                            IllegalStateException("Wrong dictation settlement worker")
                        r.delegateInvoked != 0 -> {
                            r.delegateInvoked = 2
                            IllegalStateException("Dictation use delegate repeated")
                        }
                        else -> { r.delegateInvoked = 1; null }
                    }
                    // Publish an active violation before the wrapper can return on its worker.
                    if (failure != null && r.outerFailure == null) r.outerFailure = failure
                    failure
                }
                if (violation != null) {
                    settlementFailure(r, violation)
                    throw violation
                }
                try {
                    settleActual().also { completion ->
                        synchronized(r.lock) {
                            r.completion = completion
                            r.actualSettled = completion != UseCompletion.IGNORED
                        }
                    }
                } catch (failure: Throwable) {
                    settlementFailure(r, failure)
                    throw failure
                }
            }
        } catch (failure: Throwable) { settlementFailure(r, failure) }
        finally {
            synchronized(r.lock) { r.finalizerActive = false; r.settling = false }
        }
        var valid = synchronized(r.lock) {
            r.delegateInvoked == 1 && r.actualSettled && wrapperResult == r.completion && r.outerFailure == null
        }
        if (!valid) {
            // A foreign callback may pause after recording U but before requesting quarantine.
            // The owning worker establishes REQUESTED itself before returning to completion.
            val failure = synchronized(r.lock) { r.outerFailure }
                ?: IllegalStateException("Unproved dictation use settlement")
            settlementFailure(r, failure)
        }
        try { expire(r, fresh(r)) } catch (failure: Throwable) { settlementFailure(r, failure) }
        val capture = try { captureKnown(r) } catch (failure: Throwable) { settlementFailure(r, failure); false }
        valid = valid && synchronized(r.lock) { r.outerFailure == null }
        var known = valid && capture && nativeReleased(r) && !synchronized(r.lock) { r.unknown }
        synchronized(r.lock) { r.settleReturned = true }
        try { closeTimerIfDone(r) } catch (failure: Throwable) { settlementFailure(r, failure) }
        known = known && !synchronized(r.lock) { r.unknown || r.outerFailure != null }
        try {
            return synchronized(r.lock) {
                DictationUseSettlement(snapshotOf(r), r.delegateInvoked, r.completion, r.outerFailure, known)
            }
        } catch (failure: Throwable) { failClosed(r, failure); throw failure }
    }

    private val clockLock = Any()

    private fun ownedOrNull(registration: DictationNativeRegistration): Record? {
        if (registration.issuer !== this) return null
        val r = registration.state as? Record ?: return null
        return r.takeIf { it.registration === registration && it.binding === registration.binding }
    }
    private fun own(registration: DictationNativeRegistration): Record = ownedOrNull(registration)
        ?: throw java.util.concurrent.CancellationException("Foreign dictation registration")
    private fun worker(r: Record) {
        check(synchronized(r.lock) { r.worker === Thread.currentThread() }) { "Wrong dictation worker" }
    }
    private fun entry(r: Record, attempt: com.samantha.core.UseAttempt?): Boolean {
        try {
        adoptPendingStop(r)
        if (r.binding.fence.revoked) return false
        val now = fresh(r)
        if (now >= r.binding.decodeDeadlineMillis) {
            stopAt(r, DictationNativeStop.TIMEOUT, r.binding.decodeDeadlineMillis)
            return false
        }
        return DictationCoordinator.matchesNativeOperation(r.registration, attempt) &&
            r.binding.session.decodeDeadlineMillis == r.binding.decodeDeadlineMillis &&
            r.binding.session.snapshot.phase == com.samantha.core.DictationPhase.DECODING &&
            r.binding.gate.canExecute(r.binding.lease) &&
            r.binding.gate.publication(r.binding.lease) === r.binding.publication && !r.binding.fence.revoked
            } catch (failure: Throwable) { failClosed(r, failure); throw failure }
    }
    private fun fresh(r: Record): Long {
        adoptPendingStop(r)
        try {
            return synchronized(clockLock) {
                val now = nowMillis()
                r.binding.fence.observeClock(this, r.binding, now)
                synchronized(r.lock) {
                    check(now >= 0 && (!r.hasClock || now >= r.lastClock)) { "Invalid dictation clock" }
                    r.hasClock = true
                    r.lastClock = now
                }
                now
            }
        } catch (failure: Throwable) { failClosed(r, failure); throw failure }
    }
    private fun adoptPendingStop(r: Record): Boolean {
        val observation = r.binding.fence.observation(this, r.binding) ?: return false
        observation.failure?.let { failure ->
            synchronized(r.lock) { if (r.controlFailure == null) r.controlFailure = failure }
            // Permanent failed first observation: never substitute timestamp zero or current time.
            if (r.admitted) {
                if (uncertain(r)) quarantine(r, failure)
                else revoke(r, observation.reason, failure)
            }
            throw failure
        }
        val original = if (observation.reason == DictationNativeStop.TIMEOUT)
            r.binding.decodeDeadlineMillis else checkNotNull(observation.at)
        val first = synchronized(r.lock) {
            if (r.pendingStopAdopted) false else {
                r.pendingStopAdopted = true
                val existing = r.cleanupAnchor
                r.cleanupAnchor = if (existing == null) original else minOf(existing, original)
                if (r.stop == null) r.stop = observation.reason
                true
            }
        }
        if (first) revoke(r, observation.reason, null)
        return first
    }

    private fun anchor(r: Record, value: Long) = synchronized(r.lock) {
        if (r.cleanupAnchor == null) {
            check(value >= 0 && value <= Long.MAX_VALUE - CLEANUP_MILLIS) { "Dictation cleanup deadline overflow" }
            r.cleanupAnchor = value
        }
    }
    private fun stopAt(r: Record, reason: DictationNativeStop, value: Long): Boolean {
        if (adoptPendingStop(r)) return true
        val first = synchronized(r.lock) {
            if (r.stop != null || r.settleReturned) false else { r.stop = reason; true }
        }
        if (!first) return false
        try { anchor(r, value); revoke(r, reason, null) }
        catch (failure: Throwable) { failClosed(r, failure); throw failure }
        return true
    }
    private fun revoke(r: Record, reason: DictationNativeStop, primary: Throwable?) {
        var failure = primary
        r.binding.fence.revoke()
        try { r.binding.gate.authority.revokePublication(r.binding.publication) }
        catch (error: Throwable) { failure = retain(failure, error) }
        try { DictationCoordinator.revokeNativeOperation(r.registration, reason) }
        catch (error: Throwable) { failure = retain(failure, error) }
        if (primary == null) failure?.let { throw it }
    }
    private fun quarantine(r: Record, primary: Throwable?) {
        synchronized(r.lock) {
            r.unknown = true
            if (r.models == DictationNativeRelease.OWNED || r.inFlight == DictationNativeCall.LOAD)
                r.models = DictationNativeRelease.UNKNOWN
            if (r.recognizer == DictationNativeRelease.OWNED || r.inFlight == DictationNativeCall.NEW_SESSION)
                r.recognizer = DictationNativeRelease.UNKNOWN
        }
        var failure = primary
        // REQUESTED must precede callbacks that could complete this lease or begin a new use.
        try { r.binding.gate.authority.requestQuarantineUnknown() }
        catch (error: Throwable) { failure = retain(failure, error) }
        try { revoke(r, DictationNativeStop.ADMISSION_LOSS, failure) }
        catch (error: Throwable) { failure = retain(failure, error) }
        try { RuntimePublicationLane.requested(r.binding.gate.authority) }
        catch (error: Throwable) { failure = retain(failure, error) }
        if (primary == null) failure?.let { throw it }
    }
    private fun failClosed(r: Record, primary: Throwable) {
        synchronized(r.lock) { if (r.controlFailure == null) r.controlFailure = primary }
        if (!r.admitted) return
        val now = synchronized(r.lock) { if (r.hasClock) r.lastClock else 0L }
        if (r.binding.fence.observation(this, r.binding)?.failure == null) {
            try { anchor(r, now) } catch (secondary: Throwable) { retain(primary, secondary) }
        }
        if (uncertain(r)) {
            try { quarantine(r, primary) } catch (secondary: Throwable) { retain(primary, secondary) }
        } else {
            try { revoke(r, DictationNativeStop.ADMISSION_LOSS, primary) }
            catch (secondary: Throwable) { retain(primary, secondary) }
        }
    }
    private fun uncertain(r: Record): Boolean = synchronized(r.lock) {
        r.inFlight != null || !released(r.models) || !released(r.recognizer) ||
            (r.attempt != null && !r.actualSettled) || (r.attempt == null && r.dispatched && !r.returned)
    }
    private fun released(value: DictationNativeRelease) =
        value == DictationNativeRelease.NOT_ACQUIRED || value == DictationNativeRelease.RELEASED
    private fun nativeReleased(r: Record) = synchronized(r.lock) {
        r.inFlight == null && released(r.models) && released(r.recognizer)
    }
    private fun captureKnown(r: Record) = DictationCoordinator.nativeCaptureCleanupKnown(r.registration)
    private fun expire(r: Record, now: Long) {
        val deadline = synchronized(r.lock) { r.cleanupAnchor?.let { it + CLEANUP_MILLIS } }
        if (deadline != null && now >= deadline &&
            !(nativeReleased(r) && captureKnown(r) && synchronized(r.lock) {
                (r.actualSettled && r.settleReturned) || (r.returned && r.attempt == null)
            })) quarantine(r, null)
    }
    private fun schedule(r: Record) {
        if (synchronized(r.lock) { r.timerClosed }) return
        val timer = try { control.schedule({ poll(r) }, POLL_MILLIS, java.util.concurrent.TimeUnit.MILLISECONDS) }
        catch (failure: Throwable) { failClosed(r, failure); throw failure }
        val cancel = synchronized(r.lock) {
            if (r.timerClosed) true else { r.timer = timer; false }
        }
        if (cancel) timer.cancel(false)
    }
    private fun poll(r: Record) {
        if (synchronized(r.lock) { r.timerClosed }) return
        try {
            val now = fresh(r)
            if (!synchronized(r.lock) { r.stop != null }) {
                if (now >= r.binding.decodeDeadlineMillis) stopAt(r, DictationNativeStop.TIMEOUT, r.binding.decodeDeadlineMillis)
                else {
                    val attempt = synchronized(r.lock) { r.attempt }
                    if (r.binding.fence.revoked || !DictationCoordinator.matchesNativeOperation(r.registration, attempt) ||
                        !r.binding.gate.canExecute(r.binding.lease)) stopAt(r, DictationNativeStop.ADMISSION_LOSS, now)
                }
            }
            expire(r, now)
            closeTimerIfDone(r)
            if (!synchronized(r.lock) { r.timerClosed }) schedule(r)
        } catch (failure: Throwable) {
            failClosed(r, failure)
            closeTimer(r)
            if (failure is Error) throw failure
        }
    }
    private fun closeTimerIfDone(r: Record) {
        if (synchronized(r.lock) { r.unknown || r.settleReturned || (r.returned && r.attempt == null) }) closeTimer(r)
    }
    private fun closeTimer(r: Record) {
        val timer = synchronized(r.lock) { r.timerClosed = true; r.timer.also { r.timer = null } }
        timer?.cancel(false)
    }
    private fun operationFailure(r: Record, failure: Throwable) = synchronized(r.lock) {
        if (r.operationFailure == null && failure !== r.finishFailure &&
            failure !== r.recognizerCloseFailure && failure !== r.modelCloseFailure) r.operationFailure = failure
    }
    private fun settlementFailure(r: Record, failure: Throwable) {
        synchronized(r.lock) { if (r.outerFailure == null) r.outerFailure = failure }
        quarantine(r, failure)
    }
    private fun snapshotOf(r: Record) = synchronized(r.lock) {
        DictationNativeSnapshot(r.inFlight, r.models, r.recognizer, r.operationFailure,
            r.finishFailure, r.recognizerCloseFailure, r.modelCloseFailure)
    }
    private fun observedSnapshot(r: Record): DictationNativeSnapshot = try { snapshotOf(r) }
        catch (failure: Throwable) { failClosed(r, failure); throw failure }

    private fun <T : Any> runActual(r: Record, call: DictationNativeCall, action: () -> T): T {
        worker(r)
        val closing = call == DictationNativeCall.CLOSE_SESSION || call == DictationNativeCall.CLOSE_MODELS
        val attempt = synchronized(r.lock) { r.attempt }
        check(attempt != null && !synchronized(r.lock) { r.settleStarted })
        if (!closing && !entry(r, attempt)) throw java.util.concurrent.CancellationException("Dictation native entry denied")
        synchronized(r.lock) {
            check(r.inFlight == null)
            if (!closing) check(!r.binding.fence.revoked)
            when (call) {
                DictationNativeCall.LOAD -> check(!r.hasModels && r.models == DictationNativeRelease.NOT_ACQUIRED)
                DictationNativeCall.NEW_SESSION -> check(r.hasModels && !r.hasRecognizer && !r.closedModels)
                DictationNativeCall.PUSH, DictationNativeCall.FINISH -> check(r.hasRecognizer && !r.closedRecognizer)
                DictationNativeCall.CLOSE_SESSION -> { check(r.hasRecognizer && !r.closedRecognizer); r.closedRecognizer = true }
                DictationNativeCall.CLOSE_MODELS -> {
                    check(r.hasModels && !r.closedModels && (!r.hasRecognizer || r.closedRecognizer))
                    r.closedModels = true
                }
            }
            r.inFlight = call
        }
        var primary: Throwable? = null
        if (closing) {
            try {
                val lastExit = synchronized(r.lock) { r.decodeExit }
                anchor(r, lastExit ?: fresh(r))
                expire(r, fresh(r))
            } catch (failure: Throwable) {
                primary = failure
                operationFailure(r, failure)
                failClosed(r, failure)
            }
        }
        var result: T? = null
        try {
            result = action()
            synchronized(r.lock) {
                when (call) {
                    DictationNativeCall.LOAD -> {
                        r.hasModels = true
                        if (r.models != DictationNativeRelease.UNKNOWN) r.models = DictationNativeRelease.OWNED
                    }
                    DictationNativeCall.NEW_SESSION -> {
                        r.hasRecognizer = true
                        if (r.recognizer != DictationNativeRelease.UNKNOWN) r.recognizer = DictationNativeRelease.OWNED
                    }
                    // Release is recorded after the late-return deadline check below.
                    else -> Unit
                }
            }
        } catch (failure: Throwable) {
            synchronized(r.lock) {
                when (call) {
                    DictationNativeCall.LOAD -> { r.models = DictationNativeRelease.UNKNOWN; if (r.operationFailure == null) r.operationFailure = failure }
                    DictationNativeCall.NEW_SESSION -> { r.recognizer = DictationNativeRelease.UNKNOWN; if (r.operationFailure == null) r.operationFailure = failure }
                    DictationNativeCall.PUSH -> if (r.operationFailure == null) r.operationFailure = failure
                    DictationNativeCall.FINISH -> if (r.finishFailure == null) r.finishFailure = failure
                    DictationNativeCall.CLOSE_SESSION -> { r.recognizer = DictationNativeRelease.UNKNOWN; if (r.recognizerCloseFailure == null) r.recognizerCloseFailure = failure }
                    DictationNativeCall.CLOSE_MODELS -> { r.models = DictationNativeRelease.UNKNOWN; if (r.modelCloseFailure == null) r.modelCloseFailure = failure }
                }
            }
            primary = if (primary !is Error && failure is Error) retain(failure, primary ?: failure)
                else retain(primary, failure)
            if (call == DictationNativeCall.LOAD || call == DictationNativeCall.NEW_SESSION || closing) {
                quarantine(r, primary)
            }
        }
        try {
            val exit = fresh(r)
            if (!closing) {
                synchronized(r.lock) { r.decodeExit = exit }
                if (exit >= r.binding.decodeDeadlineMillis) stopAt(r, DictationNativeStop.TIMEOUT, r.binding.decodeDeadlineMillis)
            }
            expire(r, exit)
        } catch (failure: Throwable) {
            operationFailure(r, failure)
            primary = retain(primary, failure)
            failClosed(r, failure)
        } finally {
            synchronized(r.lock) {
                if (closing && primary == null) {
                    if (call == DictationNativeCall.CLOSE_SESSION && r.recognizer != DictationNativeRelease.UNKNOWN)
                        r.recognizer = DictationNativeRelease.RELEASED
                    if (call == DictationNativeCall.CLOSE_MODELS && r.models != DictationNativeRelease.UNKNOWN)
                        r.models = DictationNativeRelease.RELEASED
                }
                r.inFlight = null
            }
        }
        primary?.let { throw it }
        return checkNotNull(result)
    }

    private fun retain(primary: Throwable?, secondary: Throwable): Throwable {
        if (primary == null) return secondary
        if (primary !== secondary) try { primary.addSuppressed(secondary) } catch (_: Throwable) { }
        return primary
    }

    private companion object {
        const val POLL_MILLIS = 250L
        const val CLEANUP_MILLIS = 5000L
    }
}
