package com.samantha.assistant

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.samantha.core.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.IdentityHashMap

internal interface FullSpeechCommitHook {
    fun beforeSpeak(session: FullSpeechSession, chunk: String, utteranceId: String): Boolean
}
internal fun interface FullSpeechCleanupObserver { fun settled(session: FullSpeechSession) }
internal interface FullSpeechCommitDriver : SpeechDriver {
    fun installFullSpeechCommit(session: FullSpeechSession, commit: FullSpeechCommitHook)
}
internal sealed interface FullSpeechCleanupResult { val known: Boolean }

/** Separate bounded private-text protocol; the generic speech protocol remains unchanged. */
internal class FullSpeechCoordinator(
    private val factory: () -> SpeechDriver,
    private val nowMillis: () -> Long = SystemClock::elapsedRealtime,
    private val nativeAccess: () -> Boolean = { true },
) {
    private class CleanupReceipt(override val known: Boolean) : FullSpeechCleanupResult
    private class Service(var commit: FullSpeechCommitHook?, var observer: FullSpeechCleanupObserver?,
        val startedAt: Long, var chunks: List<String>, val mode: ServiceVoiceOutputModeBinding? = null) {
        var index = 0
        var receipt: FullSpeechCleanupResult? = null
        var taken = false
        var useKnown = true
        val failures = ArrayList<Throwable>()
        val clockLock = Any()
        var lastClock = startedAt
    }
    private class Work(val session: FullSpeechSession, val largestChunk: Int, authorized: () -> Boolean,
        val service: Service? = null) {
        @Volatile var authorized: (() -> Boolean)? = authorized
        @Volatile var driver: SpeechDriver? = null
        val cleanupQueued = AtomicBoolean()
        @Volatile var cleaned = false
        @Volatile var quarantined = false
        val modeLock = Any()
        @Volatile var modeLost = false
        var activeUse: UseAttempt? = null
        var configureUse: UseAttempt? = null
        var configureCompletion: UseCompletion? = null
        var configureSucceeded = false
        var routeStartedAt: Long? = null
        val modeResource = if (service?.mode == null) null else ModeResource()
        lateinit var poll: Runnable
        lateinit var watchdog: Runnable
    }
    private class ModeResource : ServiceVoiceModeResource
    private class ModeView(
        override val registration: ServiceVoiceRegistration,
        override val resource: ServiceVoiceModeResource,
        override val selection: RouteSelection,
        override val owner: Long,
        override val stage: ServiceVoiceModeStage,
        override val setupStartMs: Long,
        override val setupDeadlineMs: Long,
        override val activeUse: UseAttempt?,
        override val modeUse: UseAttempt?,
        override val modeCompletion: UseCompletion?,
        override val modeSetConfirmed: Boolean,
        override val focusUse: UseAttempt?,
        override val focusCompletion: UseCompletion?,
        override val focusGranted: Boolean,
        override val lost: Boolean,
        override val session: FullSpeechSession,
        override val report: ServiceVoiceOutputReport?,
    ) : ServiceVoiceOutputModeObservation
    private inner class ModeOwner(private val work: Work,
        override val binding: ServiceVoiceOutputModeBinding) : FullSpeechModeOwner {
        override val session: FullSpeechSession get() = work.session
        override fun activeUse(): UseAttempt? = synchronized(work.modeLock) { work.activeUse }
        override fun nowMs(): Long = modeNow(work)
    }
    private fun modeNow(work: Work): Long {
        val service = checkNotNull(work.service)
        return synchronized(service.clockLock) {
            nowMillis().also { check(it >= service.lastClock); service.lastClock = it }
        }
    }
    private fun modeReadyToSpeak(work: Work): Boolean {
        val observed = readServiceMode(work.session) ?: return false
        val report = observed.report ?: return false
        val selection = observed.selection
        val now = modeNow(work)
        fun direction(values: List<RoutePort>, role: RouteRole) = values.size <= 128 &&
            values.all { it.role == role } && values.map { it.id }.toSet().size == values.size
        if (observed.stage != ServiceVoiceModeStage.CONFIRMED || !observed.modeSetConfirmed ||
            observed.modeCompletion != UseCompletion.CURRENT || observed.focusCompletion != UseCompletion.CURRENT ||
            !observed.focusGranted || report.beginMs < 0L || report.endMs < report.beginMs ||
            now < report.endMs || now - report.beginMs > 1000L || !report.routeMatches ||
            report.communicationOutput != selection.output ||
            !direction(report.ports.inputs, RouteRole.INPUT) || !direction(report.ports.outputs, RouteRole.OUTPUT) ||
            selection.input.family == RouteFamily.OTHER || selection.output.family == RouteFamily.OTHER ||
            !report.ports.inputs.contains(selection.input) || !report.ports.outputs.contains(selection.output)) return false
        val fresh = readServiceMode(work.session) ?: return false
        return fresh.resource === observed.resource && fresh.session === work.session &&
            fresh.selection === selection && fresh.stage == ServiceVoiceModeStage.CONFIRMED && !fresh.lost
    }
    private val worker = AudioRuntime.handler
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var current: Work? = null
    private val serviceWorks = IdentityHashMap<FullSpeechSession, Work>()
    val snapshot: FullSpeechSnapshot? get() = current?.session?.snapshot
    val currentToken: Long? get() = current?.session?.token

    @Synchronized fun start(text: String, deviceId: Int, authorized: () -> Boolean): FullSpeechSession? =
        startWork(text, deviceId, authorized, null, null)

    @Synchronized fun start(text: String, deviceId: Int, authorized: () -> Boolean,
        commit: FullSpeechCommitHook, cleanup: FullSpeechCleanupObserver): FullSpeechSession? =
        startWork(text, deviceId, authorized, commit, cleanup)

    @Synchronized fun start(text: String, deviceId: Int, authorized: () -> Boolean,
        commit: FullSpeechCommitHook, cleanup: FullSpeechCleanupObserver,
        mode: ServiceVoiceOutputModeBinding): FullSpeechSession? =
        startWork(text, deviceId, authorized, commit, cleanup, mode)

    /** Addressed cached observation: no worker wait, clock, admission acquisition or platform IO. */
    fun readServiceMode(session: FullSpeechSession): ServiceVoiceOutputModeObservation? {
        val work = synchronized(serviceWorks) { serviceWorks[session] } ?: return null
        val service = work.service ?: return null
        val mode = service.mode ?: return null
        fun currentWork() = current === work && !work.cleaned && !work.quarantined &&
            !work.cleanupQueued.get() && !work.modeLost && work.authorized != null &&
            synchronized(serviceWorks) { serviceWorks[session] === work } &&
            AudioRuntime.ownership.canExecute(session.token)
        if (!currentWork()) return null
        val driver = work.driver as? FullSpeechModeDriver ?: return null
        val observed = driver.readServiceMode() ?: return null
        if (observed.lost || observed.stage in setOf(ServiceVoiceModeStage.REVOKED,
                ServiceVoiceModeStage.STOPPING, ServiceVoiceModeStage.CLOSED)) return null
        val timing = session.timing()
        if (timing.phase !in setOf(SpeechPhase.INITIALIZING, SpeechPhase.CONNECTING, SpeechPhase.SPEAKING)) return null
        val result = synchronized(work.modeLock) {
            val start = work.routeStartedAt ?: timing.createdAtMs
            if (start < 0L || timing.createdAtMs < 0L || start > Long.MAX_VALUE - 5000L ||
                timing.createdAtMs > Long.MAX_VALUE - 1200000L || service.startedAt > Long.MAX_VALUE - 60000L)
                return@synchronized null
            val deadline = minOf(start + 5000L, timing.createdAtMs + 1200000L, service.startedAt + 60000L)
            if (work.configureCompletion != null && !work.configureSucceeded) return@synchronized null
            val same = work.configureUse != null && observed.modeUse === work.configureUse &&
                observed.focusUse === work.configureUse
            val settled = same && work.configureSucceeded && work.configureCompletion == UseCompletion.CURRENT
            val positive = settled && observed.focusGranted && !observed.lost
            val stage = when {
                observed.lost -> ServiceVoiceModeStage.REVOKED
                positive && observed.report?.routeMatches == true -> ServiceVoiceModeStage.CONFIRMED
                positive -> ServiceVoiceModeStage.ROUTE_PROBING
                work.activeUse === work.configureUse && work.configureCompletion == null &&
                    observed.modeUse === work.configureUse && observed.focusGranted &&
                    observed.stage == ServiceVoiceModeStage.MODE_CONFIRMED -> ServiceVoiceModeStage.MODE_SETTING
                observed.stage == ServiceVoiceModeStage.CONFIRMED -> ServiceVoiceModeStage.ROUTE_PROBING
                else -> observed.stage
            }
            ModeView(mode.registration, checkNotNull(work.modeResource), mode.selection, session.token, stage,
                start, deadline, work.activeUse, observed.modeUse, work.configureCompletion,
                positive, observed.focusUse, work.configureCompletion, observed.focusGranted, observed.lost,
                session, observed.report)
        }
        val fresh = driver.readServiceMode()
        if (!currentWork() || work.driver !== driver || fresh == null || fresh.lost ||
            fresh.stage in setOf(ServiceVoiceModeStage.REVOKED, ServiceVoiceModeStage.STOPPING, ServiceVoiceModeStage.CLOSED) ||
            fresh.modeUse !== observed.modeUse || fresh.focusUse !== observed.focusUse) return null
        return result
    }

    fun takeCleanupResult(session: FullSpeechSession): FullSpeechCleanupResult? = synchronized(serviceWorks) {
        val work = serviceWorks[session] ?: return@synchronized null
        val service = checkNotNull(work.service)
        if (service.taken) return@synchronized null
        val result = service.receipt ?: return@synchronized null
        service.taken = true
        if (result.known) serviceWorks.remove(session)
        result
    }

    private fun startWork(text: String, deviceId: Int, authorized: () -> Boolean,
        commit: FullSpeechCommitHook?, cleanup: FullSpeechCleanupObserver?,
        mode: ServiceVoiceOutputModeBinding? = null): FullSpeechSession? {
        val plan = (FullSpeechPolicy.prepare(text) as? FullSpeechPreparation.Ready)?.plan ?: return null
        if (!allowed(authorized) || unavailable()) return null
        val allocation = AudioRuntime.nextOwner() as? OwnerAllocation.Granted ?: return null
        val service = if (commit != null) Service(commit, checkNotNull(cleanup), nowMillis().also { check(it >= 0L) }, plan.chunks, mode) else null
        val session = FullSpeechSession(allocation.owner, plan, nowMillis)
        val work = Work(session, plan.chunks.maxOf { it.length }, authorized, service)
        if (!AudioRuntime.ownership.acquire(session.token, AudioKind.SPEECH)) return null
        current = work
        if (service != null) synchronized(serviceWorks) { serviceWorks[session] = work }
        work.poll = Runnable { poll(work) }
        work.watchdog = object : Runnable {
            override fun run() {
                if (work.cleaned || work.quarantined) return
                tick()
                if (!work.cleaned && !work.quarantined) main.postDelayed(this, 100)
            }
        }
        main.post(work.watchdog)
        val initialize = Runnable {
            if (!maySend(work)) return@Runnable cleanup(work)
            try {
                operation(work) { work.driver = factory() }
                (work.driver as? AndroidSpeechDriver)?.let { driver ->
                    driver.fullSpeechAuthorized = { maySend(work) }
                    driver.fullSpeechCachedAuthorized = { maySendCached(work) }
                }
                if (service != null) {
                    val driver = work.driver as? FullSpeechCommitDriver
                        ?: return@Runnable fail(work, FullSpeechError.INIT_ERROR)
                    operation(work) { driver.installFullSpeechCommit(session, object : FullSpeechCommitHook {
                        override fun beforeSpeak(session: FullSpeechSession, chunk: String, utteranceId: String): Boolean {
                            if (session !== work.session || !maySendCached(work)) return false
                            if (mode != null && !modeReadyToSpeak(work)) return false
                            val index = service.index
                            if (index !in service.chunks.indices || service.chunks[index] != chunk ||
                                utteranceId != "samantha-full-speech-${session.token}-$index") return false
                            val commit = service.commit ?: return false
                            if (!commit.beforeSpeak(session, chunk, utteranceId)) return false
                            service.index++
                            return true
                        }
                    }) }
                }
                if (mode != null) {
                    val driver = work.driver as? FullSpeechModeDriver
                        ?: return@Runnable fail(work, FullSpeechError.INIT_ERROR)
                    operation(work) { driver.installServiceMode(ModeOwner(work, mode)) }
                }
                if (!maySend(work)) return@Runnable cleanup(work)
                operation(work) { work.driver!!.initialize(listener(work, deviceId)) }
                if (!maySend(work)) cleanup(work)
            } catch (error: RuntimeException) {
                work.service?.let { synchronized(serviceWorks) { it.failures.add(error) } }
                fail(work, FullSpeechError.INIT_ERROR)
            }
            catch (error: Throwable) { cleanupAfterFailure(work, error) }
        }
        // The adapter starts on main and attaches the returned session before this queued
        // initialization dispatch can run. Work/session are already retained by this owner.
        if (service == null) worker.post(initialize)
        else try {
            if (!main.post { if (!worker.post(initialize)) cleanup(work) }) cleanup(work)
        } catch (failure: Throwable) {
            try { cleanup(work) } catch (secondary: Throwable) {
                if (secondary !== failure) try { failure.addSuppressed(secondary) } catch (_: Throwable) { }
            }
            throw failure
        }
        return session
    }
    fun tick() {
        val work = current ?: return
        if (work.cleaned || work.quarantined) return
        if (work.service != null) maySendCached(work) else work.session.tick()
        if (!AudioRuntime.ownership.canExecute(work.session.token)) work.session.fail(work.session.token, FullSpeechError.ACCESS_LOST)
        if (work.session.snapshot.phase == SpeechPhase.STOPPING) cleanup(work)
        if (work.cleanupQueued.get() && work.session.snapshot.phase == SpeechPhase.FAILED) {
            // Logical quarantine must not cancel the queued native cleanup.
            work.authorized = null
            work.quarantined = true
            AudioRuntime.ownership.completeCleanup(work.session.token, false)
        }
    }
    fun cancel(token: Long) {
        val work = current?.takeIf { it.session.token == token } ?: return
        if (work.service == null) {
            work.session.cancel(token)
            work.authorized = null
            if (!work.cleaned) cleanup(work)
        } else {
            if (work.service.mode != null) work.modeLost = true
            try { work.session.cancel(token) }
            finally { work.authorized = null; if (!work.cleaned) cleanup(work) }
        }
    }
    /** Worker owns the attempt; install returned resources in action before revocation is observed. */
    private fun <T> operation(work: Work, configure: Boolean = false, action: () -> T): T {
        if (work.service?.mode != null) return operationMode(work, configure, action)
        val gate = AudioRuntime.ownership
        val attempt = gate.beginUse(work.session.token) ?: throw IllegalStateException("Audio admission denied")
        var primary: Throwable? = null
        try { return action() }
        catch (error: Throwable) { primary = error; throw error }
        finally {
            val completion = try { gate.finishUse(attempt) } catch (failure: Throwable) {
                work.service?.let { service -> synchronized(serviceWorks) { service.failures.add(failure) }; service.useKnown = false }
                if (primary == null) throw failure
                if (primary !== failure) try { primary.addSuppressed(failure) } catch (_: Throwable) { }
                throw primary
            }
            if (completion == UseCompletion.IGNORED) work.service?.useKnown = false
            if (primary == null && completion != UseCompletion.CURRENT) throw IllegalStateException("Audio admission revoked")
        }
    }

    private fun <T> operationMode(work: Work, configure: Boolean, action: () -> T): T {
        val gate = AudioRuntime.ownership
        val attempt = gate.beginUse(work.session.token) ?: throw IllegalStateException("Audio admission denied")
        var primary: Throwable? = null
        try {
            synchronized(work.modeLock) {
                work.activeUse = attempt
                if (configure) {
                    work.configureUse = attempt
                    work.configureCompletion = null
                    work.configureSucceeded = false
                }
            }
            val result = action()
            if (configure) synchronized(work.modeLock) { work.configureSucceeded = result == true }
            return result
        }
        catch (error: Throwable) { primary = error; throw error }
        finally {
            val completion = try { gate.finishUse(attempt) } catch (failure: Throwable) {
                synchronized(work.modeLock) {
                    work.activeUse = null
                    if (configure) work.configureCompletion = null
                }
                work.service?.let { service -> synchronized(serviceWorks) { service.failures.add(failure) }; service.useKnown = false }
                if (primary == null) throw failure
                if (primary !== failure) try { primary.addSuppressed(failure) } catch (_: Throwable) { }
                throw primary
            }
            synchronized(work.modeLock) {
                work.activeUse = null
                if (configure) work.configureCompletion = completion
            }
            if (completion == UseCompletion.IGNORED) work.service?.useKnown = false
            if (primary == null && completion != UseCompletion.CURRENT) throw IllegalStateException("Audio admission revoked")
        }
    }

    private fun listener(work: Work, deviceId: Int) = object : SpeechDriver.Listener {
        override fun onInitialized(error: SpeechError?) = dispatch(work) {
            if (work.session.snapshot.phase != SpeechPhase.INITIALIZING) return@dispatch
            if (error != null) return@dispatch fail(work, if (error == SpeechError.VOICE_UNAVAILABLE)
                FullSpeechError.VOICE_UNAVAILABLE else FullSpeechError.INIT_ERROR)
            val driver = work.driver ?: return@dispatch fail(work, FullSpeechError.INIT_ERROR)
            val limit = operation(work) { driver.maxTextLength() }
            if (!maySend(work)) return@dispatch cleanup(work)
            if (limit <= 0 || work.largestChunk > limit) return@dispatch fail(work, FullSpeechError.ENGINE_LIMIT)
            if (work.session.initialized(work.session.token, true)) {
                if (!maySend(work)) return@dispatch cleanup(work)
                if (work.service?.mode != null) {
                    val timing = work.session.timing()
                    synchronized(work.modeLock) { work.routeStartedAt = timing.phaseStartedAtMs }
                }
                val configured = operation(work, configure = work.service?.mode != null) { driver.configureRoute(deviceId) }
                if (!maySend(work)) return@dispatch cleanup(work)
                if (!configured) fail(work, FullSpeechError.ROUTE_REJECTED) else poll(work)
            }
        }
        override fun onStarted(utteranceId: String) = dispatch(work) { work.session.started(work.session.token, utteranceId); Unit }
        override fun onDone(utteranceId: String) = dispatch(work) {
            if (work.session.done(work.session.token, utteranceId)) {
                if (work.session.snapshot.phase == SpeechPhase.STOPPING) cleanup(work) else poll(work)
            }
        }
        override fun onError(utteranceId: String) = utteranceFailure(utteranceId)
        override fun onStopped(utteranceId: String) = utteranceFailure(utteranceId)
        private fun utteranceFailure(id: String) = dispatch(work) {
            if (work.session.fail(work.session.token, id, FullSpeechError.ENGINE_ERROR)) cleanup(work)
        }
        override fun onRouteChanged() = dispatch(work) { poll(work) }
        override fun onFocusLost() = revokeImmediately(work, FullSpeechError.FOCUS_LOST)
        override fun onDeviceRemoved() = revokeImmediately(work, FullSpeechError.ROUTE_LOST)
    }
    /** Loss events arrive independently of the serialized, potentially blocked native worker. */
    private fun revokeImmediately(work: Work, error: FullSpeechError) {
        if (current !== work || work.cleaned || work.cleanupQueued.get() ||
            work.session.snapshot.phase !in setOf(SpeechPhase.INITIALIZING, SpeechPhase.CONNECTING, SpeechPhase.SPEAKING)) return
        if (work.service?.mode != null) work.modeLost = true
        if (work.session.fail(work.session.token, error)) cleanup(work)
    }
    private fun dispatch(work: Work, action: () -> Unit) {
        worker.post {
            if (work.cleaned || work.cleanupQueued.get() || current !== work) return@post
            if (!maySend(work)) return@post cleanup(work)
            try { action() } catch (error: RuntimeException) {
                work.service?.let { synchronized(serviceWorks) { it.failures.add(error) } }
                fail(work, FullSpeechError.ENGINE_ERROR)
            }
            catch (error: Throwable) { cleanupAfterFailure(work, error) }
        }
    }
    /** Nonblocking token/source/deadline guard. Production authorized reads cached host flags only. */
    private fun maySendCached(work: Work): Boolean {
        if (work.service == null) return maySendCachedNow(work)
        return try { maySendCachedNow(work) } catch (failure: Throwable) {
            synchronized(serviceWorks) { checkNotNull(work.service).failures.add(failure) }
            work.authorized = null
            try { cleanup(work) } catch (secondary: Throwable) {
                if (secondary !== failure) try { failure.addSuppressed(secondary) } catch (_: Throwable) { }
            }
            throw failure
        }
    }
    private fun maySendCachedNow(work: Work): Boolean {
        fun active() = current === work && !work.cleaned && !work.cleanupQueued.get() && !work.quarantined &&
            work.session.snapshot.phase in setOf(SpeechPhase.INITIALIZING, SpeechPhase.CONNECTING, SpeechPhase.SPEAKING)
        work.session.tick()
        work.service?.let { service ->
            val now = try { synchronized(service.clockLock) {
                nowMillis().also { check(it >= service.lastClock); service.lastClock = it }
            } } catch (failure: Throwable) {
                work.authorized = null
                cleanup(work)
                throw failure
            }
            if (now < service.startedAt || now - service.startedAt >= 60000L)
                work.session.fail(work.session.token, FullSpeechError.TOTAL_TIMEOUT)
        }
        if (!active()) return false
        if (!AudioRuntime.ownership.canExecute(work.session.token) || !allowed(work.authorized) || InferenceRuntime.isBusy() || InferenceRuntime.isQuarantined()) {
            work.session.fail(work.session.token, FullSpeechError.ACCESS_LOST)
        }
        return active()
    }
    /** Worker only. Platform access refresh can block; finish with only the cached guard. */
    private fun maySend(work: Work): Boolean {
        if (!maySendCached(work)) return false
        if (!allowed(nativeAccess)) work.session.fail(work.session.token, FullSpeechError.ACCESS_LOST)
        return maySendCached(work)
    }
    private fun poll(work: Work) {
        worker.removeCallbacks(work.poll)
        if (!maySend(work)) return cleanup(work)
        try {
            val driver = work.driver ?: return fail(work, FullSpeechError.INIT_ERROR)
            val matches = operation(work) { driver.routeMatches() }
            if (!maySend(work)) return cleanup(work)
            if (!matches && work.session.snapshot.phase == SpeechPhase.SPEAKING) return fail(work, FullSpeechError.ROUTE_LOST)
            if (matches) {
                val request = work.session.confirmRoute(work.session.token)
                if (request != null) {
                    if (!maySend(work)) return cleanup(work)
                    // Access refresh can block after the earlier poll. Check actual route last again.
                    val stillMatches = operation(work) { driver.routeMatches() }
                    if (!maySendCached(work)) return cleanup(work)
                    if (!stillMatches) return fail(work, FullSpeechError.ROUTE_LOST)
                    if (work.session.begin(work.session.token, request.utteranceId)) {
                        val sent = operation(work) { driver.speakText(request.text, request.utteranceId) }
                        if (!maySend(work)) return cleanup(work)
                        if (!sent) return fail(work, FullSpeechError.ENGINE_ERROR)
                    }
                }
            }
            worker.postDelayed(work.poll, 100)
        } catch (error: RuntimeException) {
            work.service?.let { synchronized(serviceWorks) { it.failures.add(error) } }
            fail(work, FullSpeechError.ENGINE_ERROR)
        }
        catch (error: Throwable) { cleanupAfterFailure(work, error) }
    }
    private fun fail(work: Work, error: FullSpeechError) {
        if (work.service?.mode != null) work.modeLost = true
        work.session.fail(work.session.token, error)
        cleanup(work)
    }
    private fun cleanup(work: Work) {
        if (!work.cleanupQueued.compareAndSet(false, true)) return
        work.authorized = null
        (work.driver as? AndroidSpeechDriver)?.let { driver ->
            driver.fullSpeechAuthorized = null
            driver.fullSpeechCachedAuthorized = null
        }
        worker.removeCallbacks(work.poll)
        if (work.service != null) {
            if (!worker.post { cleanupService(work) }) {
                AudioRuntime.ownership.completeCleanup(work.session.token, false)
                work.quarantined = true
                publishCleanup(work, false)
            }
            return
        }
        worker.post {
            var fatal: Throwable? = null
            fun safe(action: () -> Boolean): Boolean = try { action() } catch (error: Throwable) {
                if (error !is RuntimeException) {
                    val first = fatal
                    if (first == null) fatal = error else if (first !== error) first.addSuppressed(error)
                }
                false
            }
            val driver = work.driver
            val stopped = driver == null || safe { driver.stop() }
            var released = true
            if (driver != null) {
                if (!safe { driver.shutdown() }) released = false
                if (!safe { driver.releaseRoute() }) released = false
            }
            work.driver = null
            work.session.tick()
            val accepted = work.session.cleanupComplete(work.session.token, stopped, released)
            AudioRuntime.ownership.completeCleanup(work.session.token,
                !work.quarantined && accepted && work.session.snapshot.error != FullSpeechError.CLEANUP_ERROR)
            work.cleaned = true
            main.removeCallbacks(work.watchdog)
            fatal?.let { throw it }
        }
    }
    private fun cleanupAfterFailure(work: Work, error: Throwable): Nothing {
        if (work.service == null) { cleanup(work); throw error }
        if (work.service.mode != null) work.modeLost = true
        synchronized(serviceWorks) { checkNotNull(work.service).failures.add(error) }
        try { cleanup(work) } catch (secondary: Throwable) {
            if (secondary !== error) try { error.addSuppressed(secondary) } catch (_: Throwable) { }
        }
        throw error
    }
    private fun publishCleanup(work: Work, known: Boolean) {
        val service = checkNotNull(work.service)
        synchronized(serviceWorks) {
            if (service.receipt != null) return
            service.receipt = CleanupReceipt(known)
        }
        val observer = service.observer
        service.observer = null
        service.commit = null
        service.chunks = emptyList()
        observer?.settled(work.session)
    }
    private fun cleanupService(work: Work) {
        var fatal: Throwable? = null
        fun retain(error: Throwable) {
            synchronized(serviceWorks) { checkNotNull(work.service).failures.add(error) }
            if (error !is RuntimeException) {
                if (fatal == null) fatal = error
                else if (fatal !== error) try { fatal!!.addSuppressed(error) } catch (_: Throwable) { }
            }
        }
        fun attempt(action: () -> Boolean): Boolean = try { action() } catch (failure: Throwable) { retain(failure); false }
        val driver = work.driver
        val stopped = driver == null || attempt { driver.stop() }
        val shutdown = driver == null || attempt { driver.shutdown() }
        val route = driver == null || attempt { driver.releaseRoute() }
        work.driver = null
        val accepted = attempt {
            work.session.tick()
            work.session.cleanupComplete(work.session.token, stopped, shutdown && route)
        }
        val known = !work.quarantined && stopped && shutdown && route && accepted &&
            checkNotNull(work.service).useKnown && work.session.snapshot.error != FullSpeechError.CLEANUP_ERROR
        val released = attempt { AudioRuntime.ownership.completeCleanup(work.session.token, known) }
        work.cleaned = true
        main.removeCallbacks(work.watchdog)
        try { publishCleanup(work, known && released) } catch (failure: Throwable) { retain(failure) }
        fatal?.let { throw it }
    }
    private fun unavailable() = AudioRuntime.isBusy() || AudioRuntime.ownership.snapshot.quarantined ||
        InferenceRuntime.isBusy() || InferenceRuntime.isQuarantined()
    private fun allowed(block: (() -> Boolean)?) = try { block?.invoke() == true } catch (_: RuntimeException) { false }
}
