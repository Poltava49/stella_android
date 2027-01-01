package com.samantha.assistant

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.samantha.core.UseCompletion
import com.samantha.core.AudioKind
import com.samantha.core.OwnerAllocation
import com.samantha.core.SpeechError
import com.samantha.core.SpeechMessage
import com.samantha.core.SpeechPhase
import com.samantha.core.SpeechSession
import com.samantha.core.SpeechSnapshot
import java.util.concurrent.atomic.AtomicBoolean

/** Owns one bounded request. Native calls are serialized; logical cancellation never waits for them. */
internal class SpeechCoordinator(
    private val factory: () -> SpeechDriver,
    private val nowMillis: () -> Long = SystemClock::elapsedRealtime,
) {
    private class Work(val session: SpeechSession, val authorized: () -> Boolean) {
        var driver: SpeechDriver? = null
        val cleanupQueued = AtomicBoolean()
        @Volatile var cleaned = false
        lateinit var poll: Runnable
        lateinit var watchdog: Runnable
    }

    private val worker = AudioRuntime.handler
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var current: Work? = null
    val snapshot: SpeechSnapshot? get() = current?.session?.snapshot
    val currentToken: Long? get() = current?.session?.token

    @Synchronized
    fun start(message: SpeechMessage, deviceId: Int, authorized: () -> Boolean): SpeechSession? {
        if (!allowed(authorized) || AudioRuntime.isBusy()) return null
        val allocation = AudioRuntime.nextOwner() as? OwnerAllocation.Granted ?: return null
        val next = SpeechSession(allocation.owner, message, nowMillis)
        val work = Work(next, authorized)
        if (next.snapshot.phase == SpeechPhase.FAILED) {
            work.cleaned = true
            current = work
            return next
        }
        if (!AudioRuntime.ownership.acquire(next.token, AudioKind.SPEECH)) return null
        current = work
        work.poll = Runnable { poll(work) }
        work.watchdog = object : Runnable {
            override fun run() {
                if (current !== work || work.cleaned) return
                tick()
                if (!work.cleanupQueued.get()) main.postDelayed(this, 100)
            }
        }
        main.post(work.watchdog)
        worker.post {
            if (!mayPrepare(work)) return@post scheduleCleanup(work)
            try {
                operation(work) { work.driver = factory() }
                val driver = checkNotNull(work.driver)
                if (!mayPrepare(work)) return@post scheduleCleanup(work)
                operation(work) { driver.initialize(listener(work, deviceId)) }
            } catch (_: RuntimeException) {
                next.fail(next.token, SpeechError.INIT_ERROR)
                scheduleCleanup(work)
            } catch (error: Throwable) { scheduleCleanup(work); throw error }
        }
        return next
    }

    /** The independent UI watchdog and controlled-clock tests use the same transition. */
    fun tick() {
        val work = current ?: return
        if (work.cleaned) return
        work.session.tick()
        if (!AudioRuntime.ownership.canExecute(work.session.token) || !allowed(work.authorized)) work.session.fail(work.session.token, SpeechError.ACCESS_LOST)
        if (work.session.snapshot.phase == SpeechPhase.STOPPING) scheduleCleanup(work)
    }

    fun cancel(token: Long) {
        val work = current?.takeIf { it.session.token == token } ?: return
        work.session.cancel(token)
        if (!work.cleaned) scheduleCleanup(work)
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
            if (error != null) {
                work.session.fail(work.session.token, error)
                scheduleCleanup(work)
            } else if (work.session.initialized(work.session.token, true)) {
                if (!mayPrepare(work)) return@dispatch scheduleCleanup(work)
                val configured = operation(work) { checkNotNull(work.driver).configureRoute(deviceId) }
                // configureRoute may be a blocking Binder call. Recheck after it returns.
                if (!mayPrepare(work)) return@dispatch scheduleCleanup(work)
                if (!configured) {
                    work.session.fail(work.session.token, SpeechError.ROUTE_REJECTED)
                    scheduleCleanup(work)
                } else poll(work)
            }
        }

        override fun onStarted(utteranceId: String) = dispatch(work) {
            work.session.started(work.session.token, utteranceId)
        }

        override fun onDone(utteranceId: String) = dispatch(work) {
            if (work.session.done(work.session.token, utteranceId)) scheduleCleanup(work)
        }

        override fun onError(utteranceId: String) = dispatch(work) {
            if (work.session.fail(work.session.token, utteranceId, SpeechError.ENGINE_ERROR)) scheduleCleanup(work)
        }

        override fun onRouteChanged() = dispatch(work) { poll(work) }
        override fun onFocusLost() = stopWith(SpeechError.FOCUS_LOST)
        override fun onDeviceRemoved() = stopWith(SpeechError.ROUTE_LOST)
        private fun stopWith(error: SpeechError) = dispatch(work) {
            work.session.fail(work.session.token, error)
            scheduleCleanup(work)
        }
    }

    private fun dispatch(work: Work, action: () -> Unit) {
        worker.post {
            if (current !== work || work.cleaned || work.cleanupQueued.get()) return@post
            if (!mayPrepare(work)) return@post scheduleCleanup(work)
            try {
                action()
            } catch (_: RuntimeException) {
                work.session.fail(work.session.token, SpeechError.ENGINE_ERROR)
                scheduleCleanup(work)
            } catch (error: Throwable) { scheduleCleanup(work); throw error }
        }
    }

    private fun mayPrepare(work: Work): Boolean {
        work.session.tick()
        if (!AudioRuntime.ownership.canExecute(work.session.token) || !allowed(work.authorized)) work.session.fail(work.session.token, SpeechError.ACCESS_LOST)
        return current === work && !work.cleaned && !work.cleanupQueued.get() &&
            work.session.snapshot.phase in setOf(SpeechPhase.INITIALIZING, SpeechPhase.CONNECTING, SpeechPhase.SPEAKING)
    }

    private fun poll(work: Work) {
        worker.removeCallbacks(work.poll)
        if (current !== work || work.cleaned || work.cleanupQueued.get()) return
        try {
            if (!mayPrepare(work)) return scheduleCleanup(work)
            val driver = checkNotNull(work.driver)
            val phase = work.session.snapshot.phase
            if (phase == SpeechPhase.CONNECTING || phase == SpeechPhase.SPEAKING) {
                val matches = operation(work) { driver.routeMatches() }
                if (!mayPrepare(work)) return scheduleCleanup(work)
                if (phase == SpeechPhase.SPEAKING && !matches) {
                    work.session.fail(work.session.token, SpeechError.ROUTE_LOST)
                    return scheduleCleanup(work)
                }
                if (phase == SpeechPhase.CONNECTING && matches) {
                    val request = work.session.confirmRoute(work.session.token)
                    if (request != null) {
                        if (!mayPrepare(work)) return scheduleCleanup(work)
                        if (work.session.begin(work.session.token, request.utteranceId) &&
                            !operation(work) { driver.speak(request.message, request.utteranceId) }) {
                            work.session.fail(work.session.token, SpeechError.ENGINE_ERROR)
                            return scheduleCleanup(work)
                        }
                    }
                }
            }
            worker.postDelayed(work.poll, 100)
        } catch (_: RuntimeException) {
            work.session.fail(work.session.token, SpeechError.ENGINE_ERROR)
            scheduleCleanup(work)
        } catch (error: Throwable) { scheduleCleanup(work); throw error }
    }

    private fun scheduleCleanup(work: Work) {
        if (!work.cleanupQueued.compareAndSet(false, true)) return
        worker.post {
            worker.removeCallbacks(work.poll)
            main.removeCallbacks(work.watchdog)
            var fatal: Throwable? = null
            fun safe(action: () -> Boolean): Boolean = try { action() } catch (error: Throwable) {
                if (error !is RuntimeException) {
                    val first = fatal
                    if (first == null) fatal = error else if (first !== error) first.addSuppressed(error)
                }
                false
            }
            val driver = work.driver
            var stopped = true
            var resourcesReleased = true
            if (driver != null) {
                // Each step is independent, including exceptions from the preceding one.
                stopped = safe { driver.stop() }
                if (!safe { driver.shutdown() }) resourcesReleased = false
                if (!safe { driver.releaseRoute() }) resourcesReleased = false
            }
            work.driver = null
            val accepted = work.session.cleanupComplete(work.session.token, stopped, resourcesReleased)
            val success = accepted && work.session.snapshot.error != SpeechError.CLEANUP_ERROR
            AudioRuntime.ownership.completeCleanup(work.session.token, success)
            // A failed cleanup deliberately quarantines this owner until process death.
            work.cleaned = true
            fatal?.let { throw it }
        }
    }

    private fun allowed(check: () -> Boolean): Boolean = try { check() } catch (_: RuntimeException) { false }
}
