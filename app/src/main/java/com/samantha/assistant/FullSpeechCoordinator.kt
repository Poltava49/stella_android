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
        val startedAt: Long, var chunks: List<String>) {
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
        lateinit var poll: Runnable
        lateinit var watchdog: Runnable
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
        commit: FullSpeechCommitHook?, cleanup: FullSpeechCleanupObserver?): FullSpeechSession? {
        val plan = (FullSpeechPolicy.prepare(text) as? FullSpeechPreparation.Ready)?.plan ?: return null
        if (!allowed(authorized) || unavailable()) return null
        val allocation = AudioRuntime.nextOwner() as? OwnerAllocation.Granted ?: return null
        val service = if (commit != null) Service(commit, checkNotNull(cleanup), nowMillis().also { check(it >= 0L) }, plan.chunks) else null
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
            try { work.session.cancel(token) }
            finally { work.authorized = null; if (!work.cleaned) cleanup(work) }
        }
    }
    /** Worker owns the attempt; install returned resources in action before revocation is observed. */
    private fun <T> operation(work: Work, action: () -> T): T {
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
                val configured = operation(work) { driver.configureRoute(deviceId) }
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
