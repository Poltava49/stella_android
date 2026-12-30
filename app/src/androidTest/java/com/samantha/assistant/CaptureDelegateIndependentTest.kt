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
    private inner class Fixture(
        val owner: Long? = 71L,
        val ownership: AudioOwnership = AudioOwnership(),
        private val sharedWorker: HandlerThread? = null,
    ) : AutoCloseable {
        val worker = sharedWorker ?: HandlerThread("capture97-independent-delegate").apply { start() }
        val handler = Handler(worker.looper)
        val main = Handler(Looper.getMainLooper())
        val state = CaptureState()
        val session = AudioSession { 0L }
        val trace = Collections.synchronizedList(mutableListOf<String>())
        val acks = Collections.synchronizedList(mutableListOf<Ack>())
        val snapshots = Collections.synchronizedList(mutableListOf<AudioDiagnosticService.Snapshot>())
        val errors = Collections.synchronizedMap(mutableMapOf<String, Throwable>())
        val blocked = mutableListOf<CountDownLatch>()
        var eventAction: ((String) -> Unit)? = null
        var constructFailure: Throwable? = null
        var readFailure: Throwable? = null
        var permissions = true
        var locked = false
        var wakeHeld = true
        var removedCallback: ((List<Int>) -> Unit)? = null
        var communicationCallback: ((CapturePort?) -> Unit)? = null
        var focusCallback: ((Int) -> Unit)? = null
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
        private fun event(name: String) { trace.add(name); eventAction?.invoke(name); errors[name]?.let { throw it } }
        val recorder = object : CaptureRecorder {
            override fun construct(bufferBytes: Int) {
                event("construct:$bufferBytes"); constructEntered?.countDown(); constructReturn?.let { await(it) }
                constructFailure?.let { throw it }
            }
            override fun initialized() = true
            override fun sessionId() = 72
            override fun recording() = true
            override fun start() { event("start") }
            override fun read(destination: ShortArray, offset: Int, count: Int): Int {
                event("read"); readBuffer = destination; destination.fill(7); readEntered?.countDown()
                readReturn?.let { await(it) }; readFailure?.let { throw it }; return readCount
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
            override fun requestFocus(onChange: (Int) -> Unit): Boolean { focusCallback = onChange; event("focus"); return true }
            override fun abandonFocus(): Boolean { event("focus.abandon"); return abandonResult }
            override fun registerDevices(onRemoved: (List<Int>) -> Unit) { removedCallback = onRemoved; event("devices.register") }
            override fun unregisterDevices() { event("devices.unregister") }
            override fun registerCommunication(onChanged: (CapturePort?) -> Unit) { communicationCallback = onChanged; event("communication.register") }
            override fun unregisterCommunication() { event("communication.unregister") }
            override fun selectOutput(output: CapturePort): Boolean { event("select"); assertEquals(port, output); return true }
            override fun clearOutput() { event("clear") }
            override fun minimumBufferBytes(): Int { event("minimum"); return 1599 }
            override fun reserveRecorder(): CaptureRecorder { event("reserve"); return recorder }
        }
        val wake = object : CaptureWakeLock {
            override fun acquire(timeoutMillis: Long) { event("wake.acquire:$timeoutMillis") }
            override fun isHeld(): Boolean { event("wake.held"); return wakeHeld }
            override fun release() { event("wake.release") }
        }
        val host = object : CaptureHost {
            override fun permissionsGranted() = permissions
            override fun locked() = locked
            override fun newWakeLock(): CaptureWakeLock { event("wake.new"); return wake }
            override fun publish(snapshot: AudioDiagnosticService.Snapshot) { snapshots.add(snapshot); event("publish") }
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
            }, owner, AudioCaptureOwnership(ownership), session, state, coordinator, host,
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
            try { if (worker.isAlive) call { delegate.cleanupAndAcknowledge() } } finally {
                if (sharedWorker == null) {
                    worker.quitSafely(); worker.join(2000); assertFalse(worker.isAlive)
                }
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
    @Test(timeout = 10000) fun k11MissingOwnerRecoversOnlyThroughFreshValidDelegateAndState() {
        for (success in listOf(true, false)) Fixture(owner = null).use { missing ->
            missing.armVoice()
            missing.call { missing.delegate.acknowledgeCaptureCleanup(success) }
            assertFalse(missing.state.captureAcknowledged.get())
            assertTrue(missing.acks.isEmpty())
            Fixture(71, missing.ownership, missing.worker).use { valid ->
                assertNotSame(missing.delegate, valid.delegate)
                assertNotSame(missing.state, valid.state)
                assertNull(missing.owner)
                assertEquals(71L, valid.owner)
                valid.armVoice()
                valid.call { valid.delegate.acknowledgeCaptureCleanup(success) }
                assertTrue(valid.state.captureAcknowledged.get())
                val ack = valid.acks.single()
                assertEquals(73L, ack.token); assertEquals(71L, ack.owner)
                assertEquals(success, ack.success); assertSame(valid.worker, ack.thread)
                valid.call { valid.delegate.acknowledgeCaptureCleanup(!success) }
                missing.call { missing.delegate.acknowledgeCaptureCleanup(!success) }
                assertEquals(1, valid.acks.size)
                assertFalse(missing.state.captureAcknowledged.get())
                assertTrue(missing.acks.isEmpty())
                assertFalse(missing.trace.contains("decode")); assertFalse(valid.trace.contains("decode"))
                assertFalse(missing.trace.contains("reserve")); assertFalse(valid.trace.contains("reserve"))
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
            assertFalse(f.trace.contains("decode"))
            assertEquals(1, f.acks.size)
            val ack = f.acks.single()
            assertEquals(73L, ack.token)
            assertEquals(71L, ack.owner)
            assertTrue(ack.success)
            assertSame(f.worker, ack.thread)
            assertTrue(f.ownership.snapshot.quarantined)
            assertFalse(f.ownership.acquire(99, AudioKind.DIAGNOSTIC))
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

    @Test(timeout = 10000) fun a03RevokeInsideReservePublishesReservationAndNeverConstructs() {
        Fixture().use { f ->
            f.acquire(); f.armVoice(); f.state.captureResourcesAcquired = true
            f.eventAction = { if (it == "reserve") f.ownership.authority.requestQuarantineUnknown() }
            f.call { f.delegate.start(10) }
            assertEquals(1, f.trace.count { it == "reserve" })
            assertFalse(f.trace.any { it.startsWith("construct:") })
            assertEquals(1, f.trace.count { it == "recorder.release" })
            assertEquals(1, f.acks.size); assertEquals(71L, f.acks.single().owner)
            assertFalse(f.ownership.acquire(99, AudioKind.DIAGNOSTIC))
        }
    }
    @Test(timeout = 10000) fun a06HeldConstructRuntimeAfterRevocationCannotAcknowledgeSuccess() {
        Fixture().use { f ->
            f.acquire(); f.armVoice(); f.state.captureResourcesAcquired = true
            val entered = CountDownLatch(1); val release = CountDownLatch(1)
            f.constructEntered = entered; f.constructReturn = release; f.blocked.add(release)
            val original = RuntimeException("synthetic partial construction")
            f.constructFailure = original
            f.releaseOutcome = CaptureRelease.UNKNOWN
            val done = CountDownLatch(1); val failure = AtomicReference<Throwable?>()
            assertTrue(f.handler.post { try { f.delegate.start(10) } catch (e: Throwable) { failure.set(e) } finally { done.countDown() } })
            try {
                await(entered); f.ownership.authority.requestQuarantineUnknown()
                assertFalse(f.trace.contains("recorder.release")); assertTrue(f.acks.isEmpty())
                assertFalse(f.ownership.acquire(99, AudioKind.DIAGNOSTIC))
            } finally { release.countDown() }
            await(done); assertSame(original, failure.get())
            assertEquals(1, f.trace.count { it == "recorder.release" })
            assertFalse(f.acks.single().success); assertTrue(f.ownership.snapshot.quarantined)
        }
    }
    @Test(timeout = 10000) fun a07HeldConstructObservationDoesNotFabricateSettlement() {
        Fixture().use { f ->
            f.acquire(); f.armVoice(); f.state.captureResourcesAcquired = true
            val entered = CountDownLatch(1); val release = CountDownLatch(1)
            f.constructEntered = entered; f.constructReturn = release; f.blocked.add(release)
            val done = CountDownLatch(1)
            assertTrue(f.handler.post { try { f.delegate.start(10) } finally { done.countDown() } })
            try {
                await(entered); f.ownership.authority.requestQuarantineUnknown()
                assertTrue(f.handler.post { f.delegate.cleanupAndAcknowledge() })
                assertEquals(1L, done.count); assertTrue(f.acks.isEmpty())
                assertFalse(f.trace.contains("recorder.release"))
                assertFalse(f.ownership.acquire(99, AudioKind.DIAGNOSTIC))
            } finally { release.countDown() }
            await(done); f.call { Unit }
            assertEquals(1, f.trace.count { it == "recorder.release" })
            assertEquals(1, f.acks.size); assertEquals(71L, f.acks.single().owner)
        }
    }
    @Test(timeout = 10000) fun c07WakeHeldReleaseAndPartialAcquireFailuresKeepAddressedLedger() {
        for (position in listOf("wake.held", "wake.release", "wake.acquire:610000")) {
            for (fatal in listOf(false, true)) Fixture().use { f ->
                f.acquire(); f.armVoice(); f.state.captureResourcesAcquired = true
                val error: Throwable = if (fatal) Fatal() else IllegalStateException("synthetic wake failure")
                if (position == "wake.acquire:610000") f.errors[position] = error
                else f.call { f.delegate.start(10) }
                f.errors[position] = error
                var thrown: Throwable? = null
                try {
                    f.call { if (position == "wake.acquire:610000") f.delegate.start(10) else f.delegate.cleanupAndAcknowledge() }
                } catch (actual: Throwable) { thrown = actual }
                if (fatal) assertSame(error, thrown) else assertNull(thrown)
                assertEquals(1, f.trace.count { it == "wake.held" })
                assertEquals(if (position == "wake.held") 0 else 1, f.trace.count { it == "wake.release" })
                assertEquals(1, f.acks.size)
                // A failed acquire with confirmed own cleanup is not itself a cleanup failure.
                if (position != "wake.acquire:610000") {
                    assertFalse(f.acks.single().success); assertTrue(f.ownership.snapshot.quarantined)
                    for (step in listOf("recorder.release", "devices.unregister", "communication.unregister", "clear", "mode.restore", "focus.abandon"))
                        assertEquals(step, 1, f.trace.count { it == step })
                }
            }
        }
    }
    @Test(timeout = 10000) fun p04ReadRuntimeAndFatalKeepOriginalIdentityAndWipeBeforeUncaughtDelivery() {
        for (error in listOf(RuntimeException("synthetic read"), Fatal())) Fixture().use { f ->
            f.acquire(); f.armVoice(); f.state.captureResourcesAcquired = true; f.readFailure = error
            val uncaught = CountDownLatch(1); val actual = AtomicReference<Throwable?>()
            f.worker.uncaughtExceptionHandler = Thread.UncaughtExceptionHandler { _, failure -> actual.set(failure); uncaught.countDown() }
            f.call { f.delegate.start(10) }
            await(uncaught); f.worker.join(2000); assertFalse(f.worker.isAlive)
            assertSame(error, actual.get())
            assertTrue(checkNotNull(f.readBuffer).all { it == 0.toShort() })
            assertEquals(0, checkNotNull(f.state.voice).snapshot.sampleCount)
            assertFalse(f.trace.contains("decode")); assertEquals(1, f.trace.count { it == "recorder.release" })
        }
    }
    @Test(timeout = 10000) fun p05PermissionOrLockLossBeforeReadPreventsReadAndAppend() {
        for (loss in listOf("permission", "lock", "cancel")) Fixture().use { f ->
            f.acquire(); f.armVoice(); f.state.captureResourcesAcquired = true
            f.call {
                f.delegate.start(10)
                when (loss) {
                    "permission" -> f.permissions = false
                    "lock" -> f.locked = true
                    else -> f.ownership.authority.requestQuarantineUnknown()
                }
            }
            f.call { Unit }
            assertFalse(f.trace.contains("read")); assertFalse(f.trace.contains("decode"))
            assertEquals(0, checkNotNull(f.state.voice).snapshot.sampleCount)
        }
    }
    @Test(timeout = 10000) fun p07RequestedAndCommittedAdmissionStatesBothDenyCapture() {
        for (committed in listOf(false, true)) Fixture().use { f ->
            f.acquire(); f.armVoice(); f.state.captureResourcesAcquired = true
            val receipt = f.ownership.authority.requestQuarantineUnknown()
            if (committed) assertTrue(f.ownership.authority.commitQuarantine(receipt))
            f.call { f.delegate.start(10) }
            assertFalse(f.trace.contains("reserve")); assertFalse(f.trace.contains("wake.new"))
            assertFalse(f.trace.contains("read")); assertFalse(f.trace.contains("decode"))
            assertFalse(f.ownership.acquire(99, AudioKind.DIAGNOSTIC))
            assertEquals(0, checkNotNull(f.state.voice).snapshot.sampleCount)
        }
    }
    @Test(timeout = 10000) fun i02i05p08OldCleanupAndLateCallbacksCannotMutateReplacementOnSharedWorker() {
        Fixture().use { old ->
            old.acquire(); old.armVoice(); old.state.captureResourcesAcquired = true
            old.call { old.delegate.start(10); old.state.destroyed = true; old.delegate.cleanupAndAcknowledge() }
            Fixture(99, old.ownership, old.worker).use { next ->
                assertNotSame(old.backend, next.backend); assertNotSame(old.recorder, next.recorder)
                next.acquire(); next.armVoice(); next.state.voice = DictationSession(99) { 0L }; next.state.captureResourcesAcquired = true
                next.call { next.delegate.start(10) }
                val acquisitionAndCleanup = setOf("reserve", "start", "recorder.release", "clear", "mode.restore", "focus.abandon", "wake.release")
                val before = next.call { next.trace.filter { it in acquisitionAndCleanup } }; val oldAckCount = old.acks.size
                old.call {
                    checkNotNull(old.removedCallback)(listOf(10))
                    checkNotNull(old.communicationCallback)(null)
                    checkNotNull(old.focusCallback)(-1)
                    old.delegate.start(10)
                    old.delegate.cleanupAndAcknowledge()
                }
                assertEquals(before, next.call { next.trace.filter { it in acquisitionAndCleanup } })
                assertTrue(next.ownership.canExecute(99)); assertEquals(oldAckCount, old.acks.size)
                assertTrue(next.acks.isEmpty()); assertFalse(old.trace.contains("decode"))
                assertEquals(1, old.trace.count { it == "reserve" }); assertEquals(73L, old.acks.single().token)
            }
        }
    }
    @Test(timeout = 10000) fun p06CallbacksQueuedDuringHeldReadAfterRevokeCannotReviveCapture() {
        Fixture().use { f ->
            f.acquire(); f.armVoice(); f.state.captureResourcesAcquired = true
            val entered = CountDownLatch(1); val release = CountDownLatch(1)
            f.readEntered = entered; f.readReturn = release; f.readCount = 1600; f.blocked.add(release)
            f.call { f.delegate.start(10) }
            try {
                await(entered); f.ownership.authority.requestQuarantineUnknown()
                assertTrue(f.handler.post { checkNotNull(f.removedCallback)(listOf(10)) })
                assertTrue(f.handler.post { checkNotNull(f.communicationCallback)(null) })
                assertTrue(f.handler.post { checkNotNull(f.focusCallback)(-1) })
                assertTrue(f.acks.isEmpty()); assertFalse(f.trace.contains("recorder.release"))
            } finally { release.countDown() }
            f.call { Unit }
            assertTrue(checkNotNull(f.readBuffer).all { it == 0.toShort() })
            assertEquals(0, checkNotNull(f.state.voice).snapshot.sampleCount)
            assertEquals(1, f.acks.size); assertEquals(71L, f.acks.single().owner)
            assertEquals(1, f.trace.count { it == "reserve" }); assertFalse(f.trace.contains("decode"))
        }
    }

    @Test(timeout = 10000) fun i03CreateAndReserveErrorsPreserveIdentityAndDoNotConstruct() {
        for (error in listOf(RuntimeException("synthetic acquisition"), Fatal())) Fixture().use { f ->
            try {
                CaptureDelegate(
                    InstrumentationRegistry.getInstrumentation().targetContext.applicationContext,
                    f.handler, object : CaptureBackendFactory {
                        override fun create(context: Context, worker: Handler): CaptureRouteBackend { throw error }
                    }, f.owner, AudioCaptureOwnership(f.ownership), f.session, CaptureState(), f.coordinator, f.host,
                )
                fail("Expected factory failure")
            } catch (actual: Throwable) { assertSame(error, actual) }
            f.acquire(); f.armVoice(); f.state.captureResourcesAcquired = true; f.errors["reserve"] = error
            try { f.call { f.delegate.start(10) }; fail("Expected reserve failure") }
            catch (actual: Throwable) { assertSame(error, actual) }
            assertEquals(1, f.trace.count { it == "reserve" })
            assertFalse(f.trace.any { it.startsWith("construct:") })
            assertFalse(f.trace.contains("recorder.release"))
            assertEquals(1, f.trace.count { it == "wake.release" })
        }
    }
    @Test(timeout = 10000) fun i04DelegateCallbackRunsOnWorkerOutsideOwnershipMonitor() {
        Fixture().use { f ->
            f.acquire(); f.call { f.delegate.start(10) }
            val entered = CountDownLatch(1); val release = CountDownLatch(1); f.blocked.add(release)
            val callbackThread = AtomicReference<Thread?>()
            f.eventAction = { name ->
                if (name == "recorder.release") {
                    callbackThread.set(Thread.currentThread()); entered.countDown(); await(release)
                }
            }
            assertTrue(f.handler.post { checkNotNull(f.removedCallback)(listOf(10)) })
            var gate: Thread? = null
            try {
                await(entered)
                val gateResult = FutureTask<Boolean> { f.ownership.canExecute(71) }
                gate = Thread(gateResult, "capture97-independent-monitor-probe").apply { start() }
                assertTrue(gateResult.get(2, TimeUnit.SECONDS))
                assertSame(f.worker, callbackThread.get())
            } finally { release.countDown(); gate?.join(2000) }
            f.call { Unit }; f.eventAction = null
            assertEquals(1, f.trace.count { it == "recorder.release" })
        }
    }

    @Test(timeout = 10000) fun c11c13c14ReadFatalRetainsIdentityAcrossAllCleanupErrorClasses() {
        for (secondary in listOf("self", "runtime", "fatal")) Fixture().use { f ->
            f.acquire(); f.armVoice(); f.state.captureResourcesAcquired = true
            val primary = Fatal()
            val cleanup: Throwable = when (secondary) {
                "self" -> primary; "runtime" -> RuntimeException("synthetic cleanup"); else -> Fatal()
            }
            f.readFailure = primary; f.errors["recorder.release"] = cleanup
            val uncaught = CountDownLatch(1); val actual = AtomicReference<Throwable?>()
            f.worker.uncaughtExceptionHandler = Thread.UncaughtExceptionHandler { _, failure -> actual.set(failure); uncaught.countDown() }
            f.call { f.delegate.start(10) }
            await(uncaught); f.worker.join(2000); assertFalse(f.worker.isAlive)
            assertSame(primary, actual.get())
            assertArrayEquals(if (secondary == "fatal") arrayOf(cleanup) else emptyArray<Throwable>(), primary.suppressed)
            for (step in listOf("recorder.release", "devices.unregister", "communication.unregister", "clear", "mode.restore", "focus.abandon", "wake.release"))
                assertEquals(step, 1, f.trace.count { it == step })
            assertTrue(checkNotNull(f.readBuffer).all { it == 0.toShort() })
            assertFalse(f.acks.single().success); assertTrue(f.ownership.snapshot.quarantined)
            assertFalse(f.trace.contains("decode"))
        }
    }

    /** P05 after-read placement: local access changes while the same admitted read is held. */
    private fun assertHeldReadAccessLossWithoutRevocation(loseAccess: (Fixture) -> Unit) {
        Fixture().use { f ->
            f.acquire(); f.armVoice(); f.state.captureResourcesAcquired = true
            val entered = CountDownLatch(1); val release = CountDownLatch(1)
            f.readEntered = entered; f.readReturn = release; f.readCount = 1600; f.blocked.add(release)
            f.call { f.delegate.start(10) }
            var publishedBeforeLoss = 0
            // Queue this sentinel before releasing read, so later delayed polls cannot overtake it.
            val observed = FutureTask<Unit> {
                assertEquals("P05: access lost during read must prevent stale append", 0,
                    checkNotNull(f.state.voice).snapshot.sampleCount)
                assertFalse(f.trace.contains("decode"))
                assertTrue("P05: no level delivery after access loss",
                    f.snapshots.drop(publishedBeforeLoss).all { it.level == 0 })
                assertTrue(checkNotNull(f.readBuffer).all { it == 0.toShort() })
                for (step in listOf("recorder.release", "devices.unregister", "communication.unregister", "clear", "mode.restore", "focus.abandon", "wake.held", "wake.release"))
                    assertEquals(step, 1, f.trace.count { it == step })
                assertEquals(1, f.acks.size)
                val ack = f.acks.single()
                assertEquals(73L, ack.token); assertEquals(71L, ack.owner)
                assertTrue(ack.success); assertSame(f.worker, ack.thread)
                assertNull(f.ownership.snapshot.owner)
                assertFalse(f.ownership.snapshot.quarantined)
                assertEquals(1, f.trace.count { it == "read" })
                f.delegate.cleanupAndAcknowledge()
                assertEquals(1, f.acks.size)
                assertEquals(1, f.trace.count { it == "recorder.release" })
            }
            try {
                await(entered)
                publishedBeforeLoss = f.snapshots.size
                assertEquals(0, checkNotNull(f.state.voice).snapshot.sampleCount)
                assertTrue(f.ownership.canExecute(71))
                assertFalse(f.ownership.snapshot.quarantined)
                assertTrue(f.acks.isEmpty()); assertFalse(f.trace.contains("recorder.release"))
                // The controlled read has filled this array and is now blocked on release.
                // Use a nonzero measurable level, so a leaked level delivery cannot round to zero.
                checkNotNull(f.readBuffer).fill(16384.toShort())
                loseAccess(f)
                assertTrue(f.ownership.canExecute(71))
                assertFalse(f.ownership.snapshot.quarantined)
                assertTrue(f.handler.post(observed))
            } finally { release.countDown() }
            try { observed.get(2, TimeUnit.SECONDS) }
            catch (e: ExecutionException) { throw checkNotNull(e.cause) }
        }
    }

    @Test(timeout = 10000) fun p05PermissionLostDuringHeldReadWithoutRevokeCannotAppendOrDeliverLevel() {
        assertHeldReadAccessLossWithoutRevocation { it.permissions = false }
    }

    @Test(timeout = 10000) fun p05LockedDuringHeldReadWithoutRevokeCannotAppendOrDeliverLevel() {
        assertHeldReadAccessLossWithoutRevocation { it.locked = true }
    }

    /** C09: the wake getter can fail before release while every earlier cleanup also fails. */
    @Test(timeout = 10000) fun c09CombinedRuntimeFailuresIncludeWakeHeldAndReleasePlacements() {
        for (wakeFailure in listOf("wake.held", "wake.release")) Fixture().use { f ->
            f.acquire(); f.armVoice(); f.state.captureResourcesAcquired = true
            f.call {
                f.delegate.start(10)
                f.releaseOutcome = CaptureRelease.UNKNOWN
                f.abandonResult = false
                for (step in listOf("devices.unregister", "communication.unregister", "clear", "mode.restore", wakeFailure))
                    f.errors[step] = RuntimeException("synthetic combined cleanup")
                assertFalse(f.delegate.cleanupAndAcknowledge())
            }
            assertRemainingCleanupOrder(f, wakeFailure != "wake.held")
            assertFalse(f.acks.single().success)
            assertEquals(73L, f.acks.single().token); assertEquals(71L, f.acks.single().owner)
            assertSame(f.worker, f.acks.single().thread)
            assertTrue(f.ownership.snapshot.quarantined)
            assertFalse(f.ownership.acquire(99, AudioKind.DIAGNOSTIC))
            f.call { f.delegate.cleanupAndAcknowledge() }
            assertRemainingCleanupOrder(f, wakeFailure != "wake.held")
            assertEquals(1, f.acks.size)
        }
    }

    /** C10: a late wake Fatal must not replace the first cleanup Fatal. */
    @Test(timeout = 10000) fun c10CombinedRecorderAndWakeFatalKeepOrderedIdentityAfterAttemptAll() {
        for (wakeFailure in listOf("wake.held", "wake.release")) Fixture().use { f ->
            f.acquire(); f.armVoice(); f.state.captureResourcesAcquired = true
            val first = Fatal(); val last = Fatal()
            var actual: Throwable? = null
            f.call {
                f.delegate.start(10)
                f.errors["recorder.release"] = first
                f.errors[wakeFailure] = last
                try { f.delegate.cleanupAndAcknowledge() } catch (error: Throwable) { actual = error }
            }
            assertSame(first, actual)
            assertArrayEquals(arrayOf(last), first.suppressed)
            assertRemainingCleanupOrder(f, wakeFailure != "wake.held")
            assertFalse(f.acks.single().success)
            assertTrue(f.ownership.snapshot.quarantined)
            f.call { f.delegate.cleanupAndAcknowledge() }
            assertEquals(1, f.acks.size)
            assertArrayEquals(arrayOf(last), first.suppressed)
        }
    }

    /** C13/C14: combine a primary read Fatal with early cleanup failure and late wake failure. */
    @Test(timeout = 10000) fun c13ReadFatalWithRuntimeWakeFailurePreservesPrimaryWithoutSuppression() {
        assertPrimaryReadFatalWithCombinedWakeFailure(false)
    }

    @Test(timeout = 10000) fun c14ReadFatalWithFatalWakeFailureSuppressesOriginalWakeOnce() {
        assertPrimaryReadFatalWithCombinedWakeFailure(true)
    }

    private fun assertPrimaryReadFatalWithCombinedWakeFailure(fatalWake: Boolean) {
        for (wakeFailure in listOf("wake.held", "wake.release")) Fixture().use { f ->
            f.acquire(); f.armVoice(); f.state.captureResourcesAcquired = true
            val primary = Fatal()
            val wakeError: Throwable = if (fatalWake) Fatal() else RuntimeException("synthetic wake cleanup")
            f.readFailure = primary
            f.errors["recorder.release"] = RuntimeException("synthetic early cleanup")
            f.errors[wakeFailure] = wakeError
            val uncaught = CountDownLatch(1); val actual = AtomicReference<Throwable?>()
            f.worker.uncaughtExceptionHandler = Thread.UncaughtExceptionHandler { _, error ->
                actual.set(error); uncaught.countDown()
            }
            f.call { f.delegate.start(10) }
            await(uncaught); f.worker.join(2000); assertFalse(f.worker.isAlive)
            assertSame(primary, actual.get())
            assertArrayEquals(if (fatalWake) arrayOf(wakeError) else emptyArray<Throwable>(), primary.suppressed)
            assertTrue(checkNotNull(f.readBuffer).all { it == 0.toShort() })
            assertEquals(0, checkNotNull(f.state.voice).snapshot.sampleCount)
            assertFalse(f.trace.contains("decode"))
            assertRemainingCleanupOrder(f, wakeFailure != "wake.held")
            assertFalse(f.acks.single().success)
            assertEquals(73L, f.acks.single().token); assertEquals(71L, f.acks.single().owner)
            assertSame(f.worker, f.acks.single().thread)
            assertTrue(f.ownership.snapshot.quarantined)
            assertFalse(f.ownership.acquire(99, AudioKind.DIAGNOSTIC))
        }
    }

    /** These assertions concern the production delegate, not Service.onDestroy or OS release. */
    @Test(timeout = 10000) fun c12ConfirmedDelegateFinishAndRepeatedDestroyCleanupCannotReleaseReplacement() {
        Fixture().use { old ->
            old.acquire(); old.armVoice(); old.state.captureResourcesAcquired = true
            old.call { old.delegate.start(10); old.delegate.finish("synthetic first finish") }
            assertTrue(old.acks.single().success)
            assertNull(old.ownership.snapshot.owner)
            assertRemainingCleanupOrder(old, true)
            Fixture(99, old.ownership, old.worker).use { next ->
                next.acquire(); next.armVoice(); next.state.voice = DictationSession(99) { 0L }
                next.state.captureResourcesAcquired = true
                next.call { next.delegate.start(10) }
                val foreignEffects = setOf("reserve", "start", "recorder.release", "devices.unregister",
                    "communication.unregister", "clear", "mode.restore", "focus.abandon", "wake.held", "wake.release")
                val nextBefore = next.call { next.trace.filter { it in foreignEffects } }
                old.call {
                    old.delegate.finish("synthetic repeated finish")
                    old.delegate.finishVoiceCapture()
                    old.state.destroyed = true
                    old.delegate.cleanupAndAcknowledge()
                    old.delegate.stopSessionAndPublishStoppedIfRunning()
                    old.delegate.finish("synthetic after destroy")
                    old.delegate.cleanupAndAcknowledge()
                }
                assertEquals(nextBefore, next.call { next.trace.filter { it in foreignEffects } })
                assertTrue(next.ownership.canExecute(99))
                assertEquals(99L, next.ownership.snapshot.owner)
                assertFalse(next.ownership.snapshot.quarantined)
                assertTrue(next.acks.isEmpty())
                assertEquals(1, old.acks.size); assertTrue(old.acks.single().success)
                assertRemainingCleanupOrder(old, true)
                assertFalse(old.trace.contains("decode"))
            }
        }
    }

    @Test(timeout = 10000) fun c12UnknownDelegateFinishAndRepeatedDestroyCleanupCannotUpgradeResult() {
        Fixture().use { f ->
            f.acquire(); f.armVoice(); f.state.captureResourcesAcquired = true
            f.call {
                f.delegate.start(10)
                f.releaseOutcome = CaptureRelease.UNKNOWN
                f.delegate.finish("synthetic first finish")
            }
            val failedAck = f.acks.single()
            assertFalse(failedAck.success)
            assertTrue(f.ownership.snapshot.quarantined)
            assertEquals(71L, f.ownership.snapshot.owner)
            f.call {
                f.delegate.finish("synthetic repeated finish")
                f.delegate.finishVoiceCapture()
                f.state.destroyed = true
                f.delegate.cleanupAndAcknowledge()
                f.delegate.stopSessionAndPublishStoppedIfRunning()
                f.delegate.finish("synthetic after destroy")
                f.delegate.cleanupAndAcknowledge()
            }
            assertSame(failedAck, f.acks.single())
            assertRemainingCleanupOrder(f, true)
            assertTrue(f.ownership.snapshot.quarantined)
            assertEquals(71L, f.ownership.snapshot.owner)
            assertFalse(f.ownership.acquire(99, AudioKind.DIAGNOSTIC))
            assertFalse(f.trace.contains("decode"))
        }
    }

    private fun assertRemainingCleanupOrder(f: Fixture, wakeReleaseExpected: Boolean) {
        val expected = listOf("recorder.release", "devices.unregister", "communication.unregister", "clear",
            "mode.restore", "focus.abandon", "wake.held") + if (wakeReleaseExpected) listOf("wake.release") else emptyList()
        val cleanupNames = expected.toSet() + "wake.release"
        assertEquals(expected, f.trace.filter { it in cleanupNames })
    }

    /** K01-K08 require a real independent gate operation while the winning ACK callback is held. */
    @Test(timeout = 10000) fun kMainWinnerCoordinatorHeldDoesNotBlockIndependentOwnershipOperation() {
        assertAckOutsideOwnershipMonitor(true)
    }

    @Test(timeout = 10000) fun kWorkerWinnerCoordinatorHeldDoesNotBlockIndependentOwnershipOperation() {
        assertAckOutsideOwnershipMonitor(false)
    }

    private fun assertAckOutsideOwnershipMonitor(mainWins: Boolean) {
        for ((mainSuccess, workerSuccess) in listOf(true to true, true to false, false to true, false to false)) Fixture().use { f ->
            f.acquire(); f.armVoice()
            val entered = CountDownLatch(1); val release = CountDownLatch(1)
            val winnerDone = CountDownLatch(1); val loserDone = CountDownLatch(1)
            val callbackFailure = AtomicReference<Throwable?>()
            f.blocked.add(release)
            f.ackAction = { entered.countDown(); await(release) }
            val winner = if (mainWins) f.main else f.handler
            val loser = if (mainWins) f.handler else f.main
            val winnerSuccess = if (mainWins) mainSuccess else workerSuccess
            val loserSuccess = if (mainWins) workerSuccess else mainSuccess
            var winnerPosted = false
            var probe: Thread? = null
            try {
                winnerPosted = winner.post {
                    try { f.delegate.acknowledgeCaptureCleanup(winnerSuccess) }
                    catch (error: Throwable) { callbackFailure.set(error) }
                    finally { winnerDone.countDown() }
                }
                assertTrue(winnerPosted)
                await(entered)
                val gateOperation = FutureTask<Boolean> {
                    assertTrue(f.ownership.canExecute(71))
                    val attempt = checkNotNull(f.ownership.beginUse(71))
                    assertEquals(UseCompletion.CURRENT, f.ownership.finishUse(attempt))
                    true
                }
                probe = Thread(gateOperation, "capture97-independent-ack-monitor-probe").apply { start() }
                assertTrue(gateOperation.get(2, TimeUnit.SECONDS))
                assertEquals(1L, release.count)
                assertEquals(1L, winnerDone.count)
                assertTrue(loser.post {
                    try { f.delegate.acknowledgeCaptureCleanup(loserSuccess) }
                    catch (error: Throwable) { callbackFailure.set(error) }
                    finally { loserDone.countDown() }
                })
                await(loserDone)
                assertEquals(1L, winnerDone.count)
                assertEquals(1, f.acks.size); assertTrue(f.state.captureAcknowledged.get())
                val ack = f.acks.single()
                assertEquals(winnerSuccess, ack.success); assertEquals(73L, ack.token); assertEquals(71L, ack.owner)
                assertSame(if (mainWins) Looper.getMainLooper().thread else f.worker, ack.thread)
                assertTrue(f.ownership.canExecute(71))
            } finally {
                release.countDown()
                probe?.join(2000); assertFalse(probe?.isAlive == true)
                // Release/join the main callback even if the bounded gate probe fails.
                if (winnerPosted) await(winnerDone)
            }
            assertNull(callbackFailure.get())
            assertEquals(1, f.acks.size)
        }
    }

    /** C10 plus the C07 wake placements: all three original Fatals coexist in source order. */
    @Test(timeout = 10000) fun c10RecorderDeviceAndWakeFatalsRetainAllThreeOriginalReferences() {
        for (wakeFailure in listOf("wake.held", "wake.release")) Fixture().use { f ->
            f.acquire(); f.armVoice(); f.state.captureResourcesAcquired = true
            val recorderFailure = Fatal(); val devicesFailure = Fatal(); val wakeError = Fatal()
            var thrown: Throwable? = null
            f.call {
                f.delegate.start(10)
                f.errors["recorder.release"] = recorderFailure
                f.errors["devices.unregister"] = devicesFailure
                f.errors[wakeFailure] = wakeError
                try { f.delegate.cleanupAndAcknowledge() } catch (error: Throwable) { thrown = error }
            }
            assertSame(recorderFailure, thrown)
            assertArrayEquals(arrayOf<Throwable>(devicesFailure, wakeError), recorderFailure.suppressed)
            assertRemainingCleanupOrder(f, wakeFailure != "wake.held")
            val ack = f.acks.single()
            assertFalse(ack.success); assertEquals(73L, ack.token); assertEquals(71L, ack.owner)
            assertSame(f.worker, ack.thread)
            assertTrue(f.ownership.snapshot.quarantined)
            assertFalse(f.ownership.acquire(99, AudioKind.DIAGNOSTIC))
            f.call { f.delegate.cleanupAndAcknowledge() }
            assertEquals(1, f.acks.size)
            assertRemainingCleanupOrder(f, wakeFailure != "wake.held")
            assertArrayEquals(arrayOf<Throwable>(devicesFailure, wakeError), recorderFailure.suppressed)
        }
    }

}
