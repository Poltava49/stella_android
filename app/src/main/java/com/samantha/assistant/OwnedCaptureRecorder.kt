package com.samantha.assistant

import android.os.Handler
import android.os.Looper

/** Owns one driver reservation; construction uncertainty survives successful cleanup. */
internal class OwnedCaptureRecorder(
    private val worker: Handler,
    private val driver: RecorderDriver,
) : CaptureRecorder {
    private enum class State { NOT_STARTED, CONSTRUCTING, CREATED, CLOSED }

    private var state = State.NOT_STARTED
    private var outcome = CaptureRelease.CONFIRMED

    override fun construct(bufferBytes: Int) {
        checkWorker()
        check(state == State.NOT_STARTED) { "Recorder construction already attempted or reservation closed" }
        state = State.CONSTRUCTING
        try {
            driver.construct(bufferBytes)
            state = State.CREATED
        } catch (error: Throwable) {
            outcome = CaptureRelease.UNKNOWN
            throw error
        }
    }

    override fun initialized(): Boolean {
        checkWorker()
        return driver.initialized()
    }

    override fun sessionId(): Int {
        checkWorker()
        return driver.sessionId()
    }

    override fun recording(): Boolean {
        checkWorker()
        return driver.recording()
    }

    override fun start() {
        checkWorker()
        driver.start()
    }

    override fun read(destination: ShortArray, offset: Int, count: Int): Int {
        checkWorker()
        return driver.read(destination, offset, count)
    }

    override fun routedInput(): CapturePort? {
        checkWorker()
        return driver.routedInput()
    }

    override fun ownConfiguration(): CaptureConfiguration? {
        checkWorker()
        return driver.ownConfiguration()
    }

    override fun release(): CaptureRelease {
        checkWorker()
        val previous = state
        if (previous == State.CLOSED) return outcome
        state = State.CLOSED
        if (previous == State.NOT_STARTED) return outcome
        // A failed construct may have published a handle before throwing.
        if (previous == State.CONSTRUCTING && !driver.hasHandle()) return outcome

        var fatal: Throwable? = null
        try {
            if (driver.recording()) driver.stop()
        } catch (_: IllegalStateException) {
            // Disconnect may already have stopped capture. release remains mandatory.
        } catch (_: SecurityException) {
            // Permission revocation still requires release.
        } catch (error: Throwable) {
            outcome = CaptureRelease.UNKNOWN
            if (error !is RuntimeException) fatal = error
        } finally {
            try {
                driver.release()
            } catch (error: Throwable) {
                outcome = CaptureRelease.UNKNOWN
                if (error !is RuntimeException) {
                    val first = fatal
                    if (first == null) fatal = error else if (first !== error) first.addSuppressed(error)
                }
            }
        }
        fatal?.let { throw it }
        return outcome
    }

    private fun checkWorker() {
        check(Looper.myLooper() === worker.looper) { "Capture recorder requires its worker" }
    }
}
