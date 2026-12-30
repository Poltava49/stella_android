package com.samantha.assistant

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.samantha.core.*
import java.util.concurrent.atomic.AtomicBoolean

/** Separate bounded private-text protocol; the generic speech protocol remains unchanged. */
internal class FullSpeechCoordinator(
    private val factory: () -> SpeechDriver,
    private val nowMillis: () -> Long = SystemClock::elapsedRealtime,
    private val nativeAccess: () -> Boolean = { true },
) {
    private class Work(val session: FullSpeechSession, val largestChunk: Int, authorized: () -> Boolean) {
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
    val snapshot: FullSpeechSnapshot? get() = current?.session?.snapshot
    val currentToken: Long? get() = current?.session?.token

    @Synchronized fun start(text: String, deviceId: Int, authorized: () -> Boolean): FullSpeechSession? {
        val plan = (FullSpeechPolicy.prepare(text) as? FullSpeechPreparation.Ready)?.plan ?: return null
        if (!allowed(authorized) || unavailable()) return null
        val allocation = AudioRuntime.nextOwner() as? OwnerAllocation.Granted ?: return null
        val session = FullSpeechSession(allocation.owner, plan, nowMillis)
        val work = Work(session, plan.chunks.maxOf { it.length }, authorized)
        if (!AudioRuntime.ownership.acquire(session.token, AudioKind.SPEECH)) return null
        current = work
        work.poll = Runnable { poll(work) }
        work.watchdog = object : Runnable {
            override fun run() {
                if (work.cleaned || work.quarantined) return
                tick()
                if (!work.cleaned && !work.quarantined) main.postDelayed(this, 100)
            }
        }
        main.post(work.watchdog)
        worker.post {
            if (!maySend(work)) return@post cleanup(work)
            try {
                operation(work) { work.driver = factory() }
                (work.driver as? AndroidSpeechDriver)?.let { driver ->
                    driver.fullSpeechAuthorized = { maySend(work) }
                    driver.fullSpeechCachedAuthorized = { maySendCached(work) }
                }
                if (!maySend(work)) return@post cleanup(work)
                operation(work) { work.driver!!.initialize(listener(work, deviceId)) }
                if (!maySend(work)) cleanup(work)
            } catch (_: RuntimeException) { fail(work, FullSpeechError.INIT_ERROR) }
            catch (error: Throwable) { cleanup(work); throw error }
        }
        return session
    }
    fun tick() {
        val work = current ?: return
        if (work.cleaned || work.quarantined) return
        work.session.tick()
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
        work.session.cancel(token)
        work.authorized = null
        if (!work.cleaned) cleanup(work)
    }
    /** Worker owns the attempt; install returned resources in action before revocation is observed. */
    private fun <T> operation(work: Work, action: () -> T): T {
        val gate = AudioRuntime.ownership
        val attempt = gate.beginUse(work.session.token) ?: throw IllegalStateException("Audio admission denied")
        var primary: Throwable? = null
        try { return action() }
        catch (error: Throwable) { primary = error; throw error }
        finally {
            val completion = gate.finishUse(attempt)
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
            try { action() } catch (_: RuntimeException) { fail(work, FullSpeechError.ENGINE_ERROR) }
            catch (error: Throwable) { cleanup(work); throw error }
        }
    }
    /** Nonblocking token/source/deadline guard. Production authorized reads cached host flags only. */
    private fun maySendCached(work: Work): Boolean {
        fun active() = current === work && !work.cleaned && !work.cleanupQueued.get() && !work.quarantined &&
            work.session.snapshot.phase in setOf(SpeechPhase.INITIALIZING, SpeechPhase.CONNECTING, SpeechPhase.SPEAKING)
        work.session.tick()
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
        } catch (_: RuntimeException) { fail(work, FullSpeechError.ENGINE_ERROR) }
        catch (error: Throwable) { cleanup(work); throw error }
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
    private fun unavailable() = AudioRuntime.isBusy() || AudioRuntime.ownership.snapshot.quarantined ||
        InferenceRuntime.isBusy() || InferenceRuntime.isQuarantined()
    private fun allowed(block: (() -> Boolean)?) = try { block?.invoke() == true } catch (_: RuntimeException) { false }
}
