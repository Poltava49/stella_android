package com.samantha.assistant

import android.content.Context
import android.media.AudioDeviceInfo
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.*
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Same production delegate; only accepted instance ports are controlled. No service lifecycle claim. */
@RunWith(AndroidJUnit4::class)
class CaptureDelegateIndependentTest {
    private class Fatal : Error()
    private data class Ack(val token: Long, val owner: Long, val success: Boolean, val thread: Thread)
    private fun await(latch: CountDownLatch) { assertTrue("Bounded barrier", latch.await(2, TimeUnit.SECONDS)) }
    private inner class Fixture(val owner: Long? = 71L) : AutoCloseable {
        val worker = HandlerThread("capture97-independent-delegate").apply { start() }
        val handler = Handler(worker.looper)
        val main = Handler(Looper.getMainLooper())
        val state = CaptureState()
        val ownership = AudioOwnership()
        val session = AudioSession { 0L }
        val trace = Collections.synchronizedList(mutableListOf<String>())
        val acks = Collections.synchronizedList(mutableListOf<Ack>())
        val errors = Collections.synchronizedMap(mutableMapOf<String, Throwable>())
        val blocked = mutableListOf<CountDownLatch>()
        var ackAction: (() -> Unit)? = null
        var releaseOutcome = CaptureRelease.CONFIRMED
        var abandonResult = true
        var constructEntered: CountDownLatch? = null
        var constructReturn: CountDownLatch? = null
        var readEntered: CountDownLatch? = null
        var readReturn: CountDownLatch? = null
        var readBuffer: ShortArray? = null
        var readCount = 0
        val port = CapturePort(10, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, false, true, "", "synthetic")
        val input = CapturePort(20, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, true, false, "", "synthetic")
        private fun event(name: String) { trace.add(name); errors[name]?.let { throw it } }
        val recorder = object : CaptureRecorder {
            override fun construct(bufferBytes: Int) {
                event("construct:$bufferBytes"); constructEntered?.countDown(); constructReturn?.let { await(it) }
            }
            override fun initialized() = true
            override fun sessionId() = 72
            override fun recording() = true
            override fun start() { event("start") }
            override fun read(destination: ShortArray, offset: Int, count: Int): Int {
                event("read"); readBuffer = destination; destination.fill(7); readEntered?.countDown()
                readReturn?.let { await(it) }; return readCount
            }
            override fun routedInput() = input
            override fun ownConfiguration(): CaptureConfiguration? = null
            override fun release(): CaptureRelease { event("recorder.release"); return releaseOutcome }
        }
        val backend = object : CaptureRouteBackend {
            override fun communicationOutputs(): List<CapturePort> { event("outputs"); return listOf(port) }
            override fun communicationOutput() = port
            override fun activeConfigurations() = emptyList<CaptureConfiguration>()
            override fun mode(): Int { event("mode"); return 0 }
            override fun setMode(mode: Int) { event(if (mode == 0) "mode.restore" else "mode.set") }
            override fun requestFocus(onChange: (Int) -> Unit): Boolean { event("focus"); return true }
            override fun abandonFocus(): Boolean { event("focus.abandon"); return abandonResult }
            override fun registerDevices(onRemoved: (List<Int>) -> Unit) { event("devices.register") }
            override fun unregisterDevices() { event("devices.unregister") }
            override fun registerCommunication(onChanged: (CapturePort?) -> Unit) { event("communication.register") }
            override fun unregisterCommunication() { event("communication.unregister") }
            override fun selectOutput(output: CapturePort): Boolean { event("select"); assertEquals(port, output); return true }
            override fun clearOutput() { event("clear") }
            override fun minimumBufferBytes(): Int { event("minimum"); return 1599 }
            override fun reserveRecorder(): CaptureRecorder { event("reserve"); return recorder }
        }
        val wake = object : CaptureWakeLock {
            override fun acquire(timeoutMillis: Long) { event("wake.acquire:$timeoutMillis") }
            override fun isHeld(): Boolean { event("wake.held"); return true }
            override fun release() { event("wake.release") }
        }
        val host = object : CaptureHost {
            override fun permissionsGranted() = true
            override fun locked() = false
            override fun newWakeLock(): CaptureWakeLock { event("wake.new"); return wake }
            override fun publish(snapshot: AudioDiagnosticService.Snapshot) { event("publish") }
            override fun snapshotRunning() = false
            override fun stopForegroundAndSelf() { event("stopForegroundAndSelf") }
            override fun stopSelf() { event("stopSelf") }
        }
        val coordinator = object : CaptureCoordinator {
            override fun find(token: Long) = state.voice?.takeIf { it.token == token }
            override fun reject(token: Long, error: DictationError) { event("reject") }
            override fun discard(session: DictationSession) { event("discard") }
            override fun captureCleanupComplete(token: Long, owner: Long, success: Boolean): Boolean {
                acks.add(Ack(token, owner, success, Thread.currentThread())); ackAction?.invoke(); return success
            }
            override fun decode(context: Context, session: DictationSession, pcm: CapturedPcm) { event("decode") }
        }
        val delegate = CaptureDelegate(
            InstrumentationRegistry.getInstrumentation().targetContext.applicationContext,
            handler, object : CaptureBackendFactory {
                override fun create(context: Context, worker: Handler): CaptureRouteBackend { event("factory"); assertSame(handler, worker); return backend }
            }, owner, ownership, session, state, coordinator, host,
        )
        fun <T> call(action: () -> T): T {
            val task = FutureTask<T> { action() }; check(handler.post(task))
            try { return task.get(2, TimeUnit.SECONDS) } catch (e: ExecutionException) { throw checkNotNull(e.cause) }
        }
        fun armVoice() { state.voice = DictationSession(73) { 0L }; state.captureQueued = true }
        fun acquire() { assertTrue(ownership.acquire(checkNotNull(owner), AudioKind.DIAGNOSTIC)) }
        override fun close() {
            blocked.forEach { it.countDown() }
            // No global cleanup. This instance's delegate owns all controlled resources.
            try { call { delegate.cleanupAndAcknowledge() } } finally {
                worker.quitSafely(); worker.join(2000); assertFalse(worker.isAlive)
            }
        }
    }

    @Test(timeout = 10000) fun k01ThroughK08MainWorkerWinnersForwardExactlyOneLiteralWinnerValue() {
        for ((m, w) in listOf(true to true, true to false, false to true, false to false)) {
            for (mainWins in listOf(true, false)) Fixture().use { f ->
                f.armVoice()
                val entered = CountDownLatch(1); val release = CountDownLatch(1)
                f.blocked.add(release)
                f.ackAction = { entered.countDown(); await(release) }
                val firstDone = CountDownLatch(1); val otherDone = CountDownLatch(1)
                val failure = AtomicReference<Throwable?>()
                val winner = if (mainWins) f.main else f.handler
                val loser = if (mainWins) f.handler else f.main
                assertTrue(winner.post {
                    try { f.delegate.acknowledgeCaptureCleanup(if (mainWins) m else w) }
                    catch (e: Throwable) { failure.set(e) } finally { firstDone.countDown() }
                })
                try {
                    await(entered)
                    assertTrue(loser.post { try { f.delegate.acknowledgeCaptureCleanup(if (mainWins) w else m) }
                        catch (e: Throwable) { failure.set(e) } finally { otherDone.countDown() } })
                    await(otherDone)
                    assertEquals(1, f.acks.size); assertTrue(f.state.captureAcknowledged.get())
                } finally { release.countDown() }
                await(firstDone); assertNull(failure.get())
                val ack = f.acks.single()
                assertEquals(73L, ack.token); assertEquals(71L, ack.owner)
                assertEquals(if (mainWins) m else w, ack.success)
                assertSame(if (mainWins) Looper.getMainLooper().thread else f.worker, ack.thread)
                f.call { f.delegate.acknowledgeCaptureCleanup(true) }; assertEquals(1, f.acks.size)
            }
        }
    }
    @Test(timeout = 10000) fun k09k10CoordinatorThrowPreservesIdentityAndNeverResetsClaim() {
        for (error in listOf(RuntimeException("synthetic"), Fatal())) Fixture().use { f ->
            f.armVoice(); f.ackAction = { throw error }
            try { f.call { f.delegate.acknowledgeCaptureCleanup(false) }; fail("Expected original Throwable") }
            catch (actual: Throwable) { assertSame(error, actual) }
            assertTrue(f.state.captureAcknowledged.get())
            f.call { f.delegate.acknowledgeCaptureCleanup(true) }
            assertEquals(1, f.acks.size); assertFalse(f.acks.single().success)
        }
    }
    @Test(timeout = 10000) fun k11MissingOwnerVoiceOrQueuedDoesNotClaimOrForward() {
        for (missing in listOf("owner", "voice", "queued")) Fixture(if (missing == "owner") null else 71L).use { f ->
            f.armVoice()
            if (missing == "voice") f.state.voice = null
            if (missing == "queued") f.state.captureQueued = false
            f.call { f.delegate.acknowledgeCaptureCleanup(true) }
            assertFalse(f.state.captureAcknowledged.get()); assertTrue(f.acks.isEmpty())
            if (missing != "owner") {
                f.armVoice(); f.call { f.delegate.acknowledgeCaptureCleanup(false) }
                assertEquals(1, f.acks.size)
            }
        }
    }
    @Test(timeout = 10000) fun k12AckClaimIsNotResourceReleaseAndKeepsCapturedIdentity() {
        Fixture().use { f ->
            f.armVoice(); f.acquire(); assertFalse(f.ownership.completeCleanup(71, false))
            f.ackAction = { f.state.voice = DictationSession(99) { 0L } }
            f.call { f.delegate.acknowledgeCaptureCleanup(false); f.delegate.acknowledgeCaptureCleanup(true) }
            val ack = f.acks.single(); assertEquals(73L, ack.token); assertEquals(71L, ack.owner); assertFalse(ack.success)
            assertTrue(f.ownership.snapshot.quarantined); assertFalse(f.ownership.acquire(99, AudioKind.DIAGNOSTIC))
        }
    }
    @Test(timeout = 10000) fun a02DeniedOwnershipCallsNoBackendAcquisitionEffect() {
        Fixture().use { f ->
            f.call { f.delegate.start(10) }
            assertFalse(f.trace.contains("reserve")); assertFalse(f.trace.any { it.startsWith("construct:") })
            assertFalse(f.trace.contains("wake.new")); assertFalse(f.trace.contains("select"))
        }
    }
    @Test(timeout = 10000) fun a05HeldConstructReturnsLateIntoAddressedCleanupAfterRevocation() {
        Fixture().use { f ->
            f.acquire(); val entered = CountDownLatch(1); val release = CountDownLatch(1)
            f.constructEntered = entered; f.constructReturn = release; f.blocked.add(release)
            val done = CountDownLatch(1); val failure = AtomicReference<Throwable?>()
            assertTrue(f.handler.post { try { f.delegate.start(10) } catch (e: Throwable) { failure.set(e) } finally { done.countDown() } })
            try {
                await(entered); f.ownership.authority.requestQuarantineUnknown()
                assertFalse(f.trace.contains("recorder.release")); assertFalse(f.ownership.acquire(99, AudioKind.DIAGNOSTIC))
            } finally { release.countDown() }
            await(done); assertNull(failure.get())
            f.call { f.delegate.cleanupAndAcknowledge() }
            assertEquals(1, f.trace.count { it == "reserve" }); assertEquals(1, f.trace.count { it == "construct:3200" })
            assertEquals(1, f.trace.count { it == "recorder.release" })
        }
    }
    @Test(timeout = 10000) fun p01HeldReadRevokeWipesReturnedArrayAndCannotAppendOrDecode() {
        Fixture().use { f ->
            f.acquire(); f.armVoice(); f.state.captureResourcesAcquired = true
            val entered = CountDownLatch(1); val release = CountDownLatch(1)
            f.readEntered = entered; f.readReturn = release; f.readCount = 1600; f.blocked.add(release)
            f.call { f.delegate.start(10) }
            try { await(entered); f.ownership.authority.requestQuarantineUnknown() } finally { release.countDown() }
            f.call { f.delegate.cleanupAndAcknowledge() }
            assertTrue(checkNotNull(f.readBuffer).all { it == 0.toShort() })
            assertEquals(0, checkNotNull(f.state.voice).snapshot.sampleCount)
            assertFalse(f.trace.contains("decode")); assertFalse(f.acks.any { it.success })
        }
    }
    @Test(timeout = 10000) fun c01ThroughC07AndC09RuntimeCleanupFailuresAttemptEveryRemainingResource() {
        val positions = listOf("recorder.release", "devices.unregister", "communication.unregister", "clear", "mode.restore", "focus.abandon", "wake.release")
        for (failed in positions.map { listOf(it) } + listOf(positions)) Fixture().use { f ->
            f.acquire(); f.armVoice(); f.state.captureResourcesAcquired = true
            f.call { f.delegate.start(10) }
            for (p in failed) when (p) {
                "recorder.release" -> f.releaseOutcome = CaptureRelease.UNKNOWN
                "focus.abandon" -> f.abandonResult = false
                else -> f.errors[p] = RuntimeException("synthetic")
            }
            assertFalse(f.call { f.delegate.cleanupAndAcknowledge() })
            for (p in positions) assertEquals(p, 1, f.trace.count { it == p })
            assertTrue(f.ownership.snapshot.quarantined)
            assertEquals(1, f.acks.size); assertFalse(f.acks.single().success)
        }
    }
    @Test(timeout = 10000) fun a01NormalAcquisitionKeepsReserveBeforeConstructAndLiteralWakeBudget() {
        Fixture().use { f ->
            f.acquire(); f.call { f.delegate.start(10); f.delegate.cleanupAndAcknowledge() }
            assertEquals(1, f.trace.count { it == "reserve" })
            assertEquals(1, f.trace.count { it == "construct:3200" })
            assertTrue(f.trace.indexOf("reserve") < f.trace.indexOf("construct:3200"))
            assertTrue(f.trace.contains("wake.acquire:610000"))
            assertEquals(1, f.trace.count { it == "recorder.release" })
        }
    }
    @Test(timeout = 10000) fun c08CoordinatorErrorAfterCleanupIsNotRetried() {
        Fixture().use { f ->
            f.acquire(); f.armVoice(); f.state.captureResourcesAcquired = true
            f.call { f.delegate.start(10) }
            val error = RuntimeException("synthetic"); f.ackAction = { throw error }
            try { f.call { f.delegate.cleanupAndAcknowledge() }; fail("Expected ack error") }
            catch (actual: Throwable) { assertSame(error, actual) }
            assertTrue(f.state.captureAcknowledged.get())
            f.call { f.delegate.cleanupAndAcknowledge() }; assertEquals(1, f.acks.size)
        }
    }
    @Test(timeout = 10000) fun c10FatalCleanupStillAttemptsEveryResourceAndKeepsOrderedSuppression() {
        Fixture().use { f ->
            f.acquire(); f.armVoice(); f.state.captureResourcesAcquired = true
            f.call { f.delegate.start(10) }
            val first = Fatal(); val second = Fatal()
            f.errors["recorder.release"] = first; f.errors["devices.unregister"] = second
            try { f.call { f.delegate.cleanupAndAcknowledge() }; fail("Expected Fatal") }
            catch (actual: Throwable) { assertSame(first, actual); assertArrayEquals(arrayOf<Throwable>(second), actual.suppressed) }
            for (p in listOf("recorder.release", "devices.unregister", "communication.unregister", "clear", "mode.restore", "focus.abandon", "wake.release"))
                assertEquals(p, 1, f.trace.count { it == p })
            assertFalse(f.acks.single().success); assertTrue(f.ownership.snapshot.quarantined)
        }
    }
    @Test(timeout = 10000) fun c11c13c14OriginalConstructFatalIsNotMaskedBySelfRuntimeOrSecondaryFatal() {
        for (secondary in listOf("self", "runtime", "fatal")) Fixture().use { f ->
            f.acquire(); f.armVoice(); f.state.captureResourcesAcquired = true
            val primary = Fatal(); val other: Throwable = when (secondary) {
                "self" -> primary; "runtime" -> RuntimeException("synthetic"); else -> Fatal()
            }
            f.errors["construct:3200"] = primary; f.errors["recorder.release"] = other
            try { f.call { f.delegate.start(10) }; fail("Expected construct Fatal") }
            catch (actual: Throwable) {
                assertSame(primary, actual)
                assertArrayEquals(if (secondary == "fatal") arrayOf(other) else emptyArray<Throwable>(), actual.suppressed)
            }
            assertEquals(1, f.trace.count { it == "wake.release" })
            assertFalse(f.acks.single().success)
        }
    }
    @Test(timeout = 10000) fun c12RepeatedOwnCleanupDoesNotRepeatAckOrChangePriorReleaseResult() {
        for (outcome in listOf(CaptureRelease.CONFIRMED, CaptureRelease.UNKNOWN)) Fixture().use { f ->
            f.acquire(); f.armVoice(); f.state.captureResourcesAcquired = true
            f.call { f.delegate.start(10) }; f.releaseOutcome = outcome
            val first = f.call { f.delegate.cleanupAndAcknowledge() }
            val attempts = f.trace.count { it == "recorder.release" }
            f.call { f.delegate.cleanupAndAcknowledge() }
            assertEquals(1, attempts); assertEquals(1, f.trace.count { it == "recorder.release" })
            assertEquals(1, f.acks.size); assertEquals(outcome == CaptureRelease.CONFIRMED, first)
            assertEquals(outcome == CaptureRelease.CONFIRMED, f.acks.single().success)
            if (outcome == CaptureRelease.UNKNOWN) assertTrue(f.ownership.snapshot.quarantined)
        }
    }
    @Test(timeout = 10000) fun p02HeldZeroReadAfterRevokeCannotAppendOldSamples() {
        Fixture().use { f ->
            f.acquire(); f.armVoice(); f.state.captureResourcesAcquired = true
            val entered = CountDownLatch(1); val release = CountDownLatch(1)
            f.readEntered = entered; f.readReturn = release; f.readCount = 0; f.blocked.add(release)
            f.call { f.delegate.start(10) }
            try { await(entered); f.ownership.authority.requestQuarantineUnknown() } finally { release.countDown() }
            f.call { f.delegate.cleanupAndAcknowledge() }
            assertTrue(checkNotNull(f.readBuffer).all { it == 0.toShort() })
            assertEquals(0, checkNotNull(f.state.voice).snapshot.sampleCount)
            assertFalse(f.trace.contains("decode"))
        }
    }
    @Test(timeout = 10000) fun p03NegativeReadUsesExistingFailureAndFinallyWipesSamples() {
        Fixture().use { f ->
            f.acquire(); f.armVoice(); f.state.captureResourcesAcquired = true; f.readCount = -1
            f.call { f.delegate.start(10) }; f.call { Unit }
            assertTrue(checkNotNull(f.readBuffer).all { it == 0.toShort() })
            assertEquals(0, checkNotNull(f.state.voice).snapshot.sampleCount)
            assertFalse(f.trace.contains("decode")); assertEquals(1, f.trace.count { it == "recorder.release" })
        }
    }

}
