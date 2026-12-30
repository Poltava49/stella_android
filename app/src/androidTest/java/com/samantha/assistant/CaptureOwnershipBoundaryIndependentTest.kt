package com.samantha.assistant

import android.content.Context
import android.media.AudioDeviceInfo
import android.os.Handler
import android.os.HandlerThread
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.*
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual delegate, real gate and owned recorder. No native or global runtime hooks. */
@RunWith(AndroidJUnit4::class)
class CaptureOwnershipBoundaryIndependentTest {
    private fun await(latch: CountDownLatch) { assertTrue("Bounded barrier", latch.await(2, TimeUnit.SECONDS)) }
    private class Worker : AutoCloseable {
        val thread = HandlerThread("capture97-independent-admission-boundary").apply { start() }
        val handler = Handler(thread.looper)
        fun <T> call(action: () -> T): T {
            val task = FutureTask<T> { action() }; check(handler.post(task))
            try { return task.get(2, TimeUnit.SECONDS) } catch (error: ExecutionException) { throw checkNotNull(error.cause) }
        }
        override fun close() { thread.quitSafely(); thread.join(2000); assertFalse(thread.isAlive) }
    }
    @Test(timeout = 10000) fun o01ProductionOwnershipForwarderUsesOriginalGateAndTicket() {
        val original = AudioOwnership(); val port = AudioCaptureOwnership(original)
        assertTrue(original.acquire(71, AudioKind.DIAGNOSTIC)); assertTrue(port.canExecute(71))
        val attempt = checkNotNull(port.beginUse(71)); assertNull(original.beginUse(71)); assertNull(port.beginUse(71))
        assertEquals(UseCompletion.CURRENT, original.finishUse(attempt))
        assertEquals(UseCompletion.IGNORED, port.finishUse(attempt))
        val revoked = checkNotNull(port.beginUse(71)); original.authority.requestQuarantineUnknown()
        assertEquals(UseCompletion.REVOKED, port.finishUse(revoked))
        assertFalse(port.canExecute(71)); assertNull(port.beginUse(71))
        assertFalse(port.completeCleanup(71, false)); assertTrue(original.snapshot.quarantined)
        val fresh = AudioOwnership(); val clean = AudioCaptureOwnership(fresh)
        assertTrue(fresh.acquire(99, AudioKind.DIAGNOSTIC)); assertTrue(clean.completeCleanup(99, true))
        assertNull(fresh.snapshot.owner); assertFalse(clean.completeCleanup(99, true))
    }
    @Test(timeout = 10000) fun a04RequestedAfterRealReserveFinishDeniesConstructBeforeDriverEffect() { assertBoundary(false) }
    @Test(timeout = 10000) fun a04CommittedAfterRealReserveFinishDeniesConstructBeforeDriverEffect() { assertBoundary(true) }
    private fun assertBoundary(committed: Boolean) {
        Worker().use { w ->
            val own = AudioOwnership(); val forwarding = AudioCaptureOwnership(own)
            assertTrue(own.acquire(71, AudioKind.DIAGNOSTIC))
            val foreign = AudioOwnership(); assertTrue(foreign.acquire(99, AudioKind.DIAGNOSTIC)); val foreignBefore = foreign.snapshot
            val trace = Collections.synchronizedList(mutableListOf<String>())
            val effects = Collections.synchronizedList(mutableListOf<String>())
            val entered = CountDownLatch(1); val release = CountDownLatch(1)
            var active: UseAttempt? = null; var reserved: UseAttempt? = null; var finished = false
            val port = object : CaptureOwnership {
                override fun canExecute(owner: Long) = forwarding.canExecute(owner)
                override fun beginUse(owner: Long): UseAttempt? {
                    val result = forwarding.beginUse(owner); active = result
                    if (finished) trace.add(if (result == null) "construct.denied" else "unexpected.current")
                    return result
                }
                override fun finishUse(attempt: UseAttempt): UseCompletion {
                    val result = forwarding.finishUse(attempt)
                    if (attempt === reserved) {
                        assertEquals(UseCompletion.CURRENT, result); finished = true
                        trace.add("finish.reserve.CURRENT"); entered.countDown(); await(release)
                    }
                    return result
                }
                override fun completeCleanup(owner: Long, success: Boolean): Boolean {
                    trace.add("cleanup:$owner:$success"); return forwarding.completeCleanup(owner, success)
                }
            }
            val driver = object : RecorderDriver {
                override fun construct(bufferBytes: Int) { effects.add("construct") }
                override fun hasHandle(): Boolean { effects.add("hasHandle"); return false }
                override fun initialized(): Boolean { effects.add("initialized"); return true }
                override fun sessionId(): Int { effects.add("sessionId"); return 72 }
                override fun recording(): Boolean { effects.add("recording"); return false }
                override fun start() { effects.add("start") }
                override fun read(destination: ShortArray, offset: Int, count: Int): Int { effects.add("read"); return 0 }
                override fun routedInput(): CapturePort? { effects.add("input"); return null }
                override fun ownConfiguration(): CaptureConfiguration? { effects.add("configuration"); return null }
                override fun stop() { effects.add("stop") }
                override fun release() { effects.add("release") }
            }
            val recorder = OwnedCaptureRecorder(w.handler, driver)
            val output = CapturePort(10, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, false, true, "", "synthetic")
            val backend = object : CaptureRouteBackend {
                override fun communicationOutputs() = listOf(output)
                override fun communicationOutput() = output
                override fun activeConfigurations() = emptyList<CaptureConfiguration>()
                override fun mode() = 0
                override fun setMode(mode: Int) { trace.add("mode:$mode") }
                override fun requestFocus(onChange: (Int) -> Unit) = true
                override fun abandonFocus() = true
                override fun registerDevices(onRemoved: (List<Int>) -> Unit) { trace.add("register.devices") }
                override fun unregisterDevices() { trace.add("unregister.devices") }
                override fun registerCommunication(onChanged: (CapturePort?) -> Unit) { trace.add("register.communication") }
                override fun unregisterCommunication() { trace.add("unregister.communication") }
                override fun selectOutput(output: CapturePort) = true
                override fun clearOutput() { trace.add("clear") }
                override fun minimumBufferBytes() = 3200
                override fun reserveRecorder(): CaptureRecorder { reserved = checkNotNull(active); trace.add("reserve"); return recorder }
            }
            val state = CaptureState().apply { voice = DictationSession(73) { 0L }; captureQueued = true; captureResourcesAcquired = true }
            val acks = Collections.synchronizedList(mutableListOf<Triple<Long, Long, Boolean>>())
            val coordinator = object : CaptureCoordinator {
                override fun find(token: Long) = state.voice?.takeIf { it.token == token }
                override fun reject(token: Long, error: DictationError) { trace.add("reject") }
                override fun discard(session: DictationSession) { trace.add("discard") }
                override fun captureCleanupComplete(token: Long, owner: Long, success: Boolean): Boolean {
                    assertSame(w.thread, Thread.currentThread()); acks.add(Triple(token, owner, success)); trace.add("ack"); return success
                }
                override fun decode(context: Context, session: DictationSession, pcm: CapturedPcm) { fail("No decode") }
            }
            val host = object : CaptureHost {
                override fun permissionsGranted() = true
                override fun locked() = false
                override fun newWakeLock() = object : CaptureWakeLock {
                    override fun acquire(timeoutMillis: Long) { assertEquals(610000L, timeoutMillis) }
                    override fun isHeld() = true
                    override fun release() { trace.add("wake.release") }
                }
                override fun publish(snapshot: AudioDiagnosticService.Snapshot) { trace.add("publish") }
                override fun snapshotRunning() = false
                override fun stopForegroundAndSelf() { trace.add("stop") }
                override fun stopSelf() { trace.add("stopSelf") }
            }
            val delegate = CaptureDelegate(InstrumentationRegistry.getInstrumentation().targetContext.applicationContext,
                w.handler, object : CaptureBackendFactory {
                    override fun create(context: Context, worker: Handler): CaptureRouteBackend { assertSame(w.handler, worker); return backend }
                }, 71L, port, AudioSession { 0L }, state, coordinator, host)
            val start = FutureTask<Unit> { delegate.start(10) }
            var primary: Throwable? = null
            try {
                assertTrue(w.handler.post(start))
                try {
                    await(entered); assertEquals(1, trace.count { it == "finish.reserve.CURRENT" })
                    assertTrue(effects.isEmpty()); assertTrue(acks.isEmpty()); assertEquals(1L, release.count)
                    val receipt = own.authority.requestQuarantineUnknown(); trace.add("request")
                    if (committed) { assertTrue(own.authority.commitQuarantine(receipt)); trace.add("commit") }
                    assertFalse(own.canExecute(71)); assertFalse(own.acquire(99, AudioKind.DIAGNOSTIC))
                } finally { release.countDown() }
                try { start.get(2, TimeUnit.SECONDS) } catch (error: ExecutionException) { throw checkNotNull(error.cause) }
                assertTrue(effects.isEmpty())
                assertEquals(listOf("reserve", "finish.reserve.CURRENT", "request") +
                    (if (committed) listOf("commit") else emptyList()) + listOf("construct.denied"),
                    trace.filter { it in setOf("reserve", "finish.reserve.CURRENT", "request", "commit", "construct.denied") })
                assertEquals(listOf(Triple(73L, 71L, true)), acks)
                assertTrue(trace.indexOf("cleanup:71:true") >= 0)
                assertTrue(trace.indexOf("cleanup:71:true") < trace.indexOf("ack"))
                val backendNames = setOf("register.devices", "unregister.devices", "register.communication",
                    "unregister.communication", "clear", "wake.release", "reserve")
                fun backendTrace() = trace.filter { it.startsWith("mode:") || it in backendNames }
                val afterFirstCleanup = backendTrace()
                val expectedPhase = if (committed) ProcessQuarantinePhase.COMMITTED else ProcessQuarantinePhase.REQUESTED
                assertEquals(expectedPhase, own.authority.snapshot.phase)
                w.call {
                    assertEquals(CaptureRelease.CONFIRMED, recorder.release())
                    assertEquals(CaptureRelease.CONFIRMED, recorder.release())
                    delegate.cleanupAndAcknowledge()
                    delegate.cleanupAndAcknowledge()
                }
                assertEquals(afterFirstCleanup, backendTrace())
                assertEquals(expectedPhase, own.authority.snapshot.phase)
                assertTrue(effects.isEmpty()); assertEquals(1, acks.size)
                assertFalse(own.canExecute(71)); assertFalse(own.acquire(99, AudioKind.DIAGNOSTIC)); assertTrue(own.snapshot.quarantined)
                assertEquals(foreignBefore, foreign.snapshot); assertTrue(foreign.canExecute(99))
                assertEquals(0, checkNotNull(state.voice).snapshot.sampleCount)
            } catch (error: Throwable) {
                primary = error; throw error
            } finally {
                release.countDown()
                try { w.call { delegate.cleanupAndAcknowledge() } }
                catch (cleanup: Throwable) {
                    val original = primary
                    if (original == null) throw cleanup
                    if (cleanup !== original) original.addSuppressed(cleanup)
                }
            }
        }
    }
}
