package com.samantha.assistant

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.ProcessQuarantinePhase
import com.samantha.core.RouteEnumeration
import com.samantha.core.RouteFamily
import com.samantha.core.RoutePort
import com.samantha.core.RouteRole
import com.samantha.core.RouteSelection
import com.samantha.core.RouteSelectionAuthority
import com.samantha.core.RouteSelectionResult
import com.samantha.core.WakeServiceSessionPolicy as Policy
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic external reports; actual coordinator,81 policy,selection and shared gates.
 * Each method requires a fresh process. Missing full capture/cleanup schedules stay OPEN.
 */
@RunWith(AndroidJUnit4::class)
class WakeAssemblyCoordinatorBoundaryTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private fun <T> main(action: () -> T): T {
        val result = AtomicReference<Result<T>>()
        instrumentation.runOnMainSync { result.set(runCatching(action)) }
        return result.get().getOrThrow()
    }
    private fun barrier(handler: Handler) {
        val done = CountDownLatch(1)
        assertTrue("Actual lane accepts barrier", handler.post { done.countDown() })
        assertTrue("Actual lane reaches barrier", done.await(5, TimeUnit.SECONDS))
    }
    private fun await(message: String, predicate: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!predicate() && System.nanoTime() < deadline) Thread.sleep(5)
        assertTrue(message, predicate())
    }
    private class Host(private val onPromotion: () -> Unit = {}) : WakeServiceHost {
        val promoted = AtomicInteger()
        val stopped = AtomicInteger()
        override fun promote(stopId: Long) { assertTrue(stopId > 0); promoted.incrementAndGet(); onPromotion() }
        override fun stopForegroundAndSelf() { stopped.incrementAndGet() }
    }
    private inner class Fixture : AutoCloseable {
        val now = AtomicLong(10000L)
        val controlThread = HandlerThread("104-independent-control").apply { start() }
        val decoderThread = HandlerThread("104-independent-decoder").apply { start() }
        val control = Handler(controlThread.looper)
        val decoder = Handler(decoderThread.looper)
        val starts = AtomicInteger()
        val request = AtomicLong()
        val models = AtomicInteger()
        val captures = AtomicInteger()
        val nativeCalls = AtomicInteger()
        val navigations = AtomicInteger()
        val selections = RouteSelectionAuthority()
        val catalog = RouteEnumeration(listOf(RoutePort(1041, RouteRole.INPUT, RouteFamily.USB_HEADSET)),
            listOf(RoutePort(1042, RouteRole.OUTPUT, RouteFamily.USB_HEADSET)))
        val access = AtomicReference(facts())
        val coordinator: WakeCoordinator
        init {
            assertEquals(ProcessQuarantinePhase.CLEAR, RuntimeAdmission.authority.snapshot.phase)
            assertFalse(AudioRuntime.isBusy()); assertFalse(InferenceRuntime.isBusy())
            val ports = WakeAssemblyPorts(now::get, object : WakePlatformPort {
                override fun accessFacts() = access.get()
                override fun routes() = catalog
                override fun startService(requestId: Long) { request.set(requestId); starts.incrementAndGet() }
            }, object : WakeModelPort {
                override fun prepare(isCancelled: () -> Boolean): File {
                    models.incrementAndGet()
                    error("Model preparation must not begin in these cases")
                }
            }, object : CaptureBackendFactory {
                override fun create(context: Context, worker: Handler): CaptureRouteBackend {
                    captures.incrementAndGet(); error("Capture must not be allocated in these cases")
                }
            }, object : WakeNativeDriver {
                private fun forbidden(): Nothing { nativeCalls.incrementAndGet(); error("Native boundary forbidden") }
                override fun createModel(modelDirectory: File): WakeNativeDriver.ModelHandle = forbidden()
                override fun createRecognizer(model: WakeNativeDriver.ModelHandle, sampleRate: Float): WakeNativeDriver.RecognizerHandle = forbidden()
                override fun accept(recognizer: WakeNativeDriver.RecognizerHandle, pcm: ByteArray, byteCount: Int): Boolean = forbidden()
                override fun result(recognizer: WakeNativeDriver.RecognizerHandle): String = forbidden()
                override fun closeRecognizer(recognizer: WakeNativeDriver.RecognizerHandle) = forbidden()
                override fun closeModel(model: WakeNativeDriver.ModelHandle) = forbidden()
            }, object : WakeNavigationPort {
                override fun openVoiceInput(lookupId: Long) { navigations.incrementAndGet() }
            })
            coordinator = main { WakeCoordinator(context,
                WakeLanes(Handler(Looper.getMainLooper()), control, AudioRuntime.handler, decoder), ports, selections) }
        }
        fun facts() = WakeAccessFacts(now.get(), Policy.Foreground.RESUMED, Policy.Lock.UNLOCKED,
            Policy.Screen.INTERACTIVE, Policy.Permissions.READY, Policy.Notifications.READY, Policy.Interruption.CLEAR)
        fun selected(): RouteSelection = main {
            coordinator.routes()
            (coordinator.select(1041, 1042) as RouteSelectionResult.Selected).selection
        }
        fun settle() { barrier(control); instrumentation.waitForIdleSync(); barrier(control); instrumentation.waitForIdleSync() }
        fun assertNoResources() {
            assertEquals(0, models.get()); assertEquals(0, captures.get()); assertEquals(0, nativeCalls.get())
            assertEquals(0, navigations.get()); assertFalse(AudioRuntime.isBusy()); assertFalse(InferenceRuntime.isBusy())
        }
        override fun close() {
            try {
                main { coordinator.snapshot().generation?.let(coordinator::stopFromUi) }
                settle(); barrier(AudioRuntime.handler); barrier(decoder); settle()
                await("owned cleanup quiescent", { !AudioRuntime.isBusy() && !InferenceRuntime.isBusy() })
            } finally {
                controlThread.quitSafely(); decoderThread.quitSafely()
                controlThread.join(5000); decoderThread.join(5000)
                assertFalse(controlThread.isAlive); assertFalse(decoderThread.isAlive)
            }
        }
    }

    /** A04: each negative is isolated while the actual coordinator remains OFF. */
    @Test(timeout = 90_000L) fun eachExplicitAdmissionPredicateRejectsBeforeAnyDownstreamAllocation() {
        Fixture().use { f ->
            val selection = f.selected()
            main { f.coordinator.enableFromVisibleUi(selection, false) }
            f.settle()
            assertEquals(0, f.starts.get()); f.assertNoResources()
            val good = f.facts()
            val negatives = listOf(
                good.copy(permissions = Policy.Permissions.MISSING),
                good.copy(foreground = Policy.Foreground.OTHER),
                good.copy(lock = Policy.Lock.LOCKED),
                good.copy(screen = Policy.Screen.OFF),
                good.copy(notifications = Policy.Notifications.MISSING),
                good.copy(interruption = Policy.Interruption.CALL),
                good.copy(interruption = Policy.Interruption.AUDIO_INTERRUPTED),
            )
            negatives.forEach { negative ->
                f.access.set(negative)
                main { f.coordinator.enableFromVisibleUi(selection, true) }
                f.settle()
                assertEquals("Denied predicate $negative cannot dispatch", 0, f.starts.get())
                assertEquals(Policy.Phase.OFF, main { f.coordinator.snapshot().phase })
                f.assertNoResources()
            }
        }
    }

    /** A05: a future timestamp cannot be repaired to the caller's current time. */
    @Test(timeout = 45_000L) fun futureAccessFactsNeverStartServiceOrAllocate() {
        Fixture().use { f ->
            val selection = f.selected()
            f.access.set(f.facts().copy(observedAtMs = f.now.get() + 1))
            main { f.coordinator.enableFromVisibleUi(selection, true) }
            f.settle()
            assertEquals(0, f.starts.get()); f.assertNoResources()
            val phase = main { f.coordinator.snapshot().phase }
            assertNotEquals(Policy.Phase.STARTING, phase); assertNotEquals(Policy.Phase.LISTENING, phase)
        }
    }

    /** A04/A06: only actual current opaque selection, never equal numeric ports. */
    @Test(timeout = 45_000L) fun refreshedAndForeignSelectionCannotEnableEvenWithSamePorts() {
        Fixture().use { f ->
            val retired = f.selected()
            main { f.coordinator.routes() }
            assertFalse(f.selections.isCurrent(retired))
            main { f.coordinator.enableFromVisibleUi(retired, true) }
            f.settle()
            val other = RouteSelectionAuthority()
            val owner = checkNotNull(other.openOwner())
            val epoch = checkNotNull(other.enumerate(owner, f.catalog))
            val foreign = (other.select(owner, epoch, 1041, 1042) as RouteSelectionResult.Selected).selection
            assertEquals(retired.input, foreign.input); assertEquals(retired.output, foreign.output)
            main { f.coordinator.enableFromVisibleUi(foreign, true) }
            f.settle()
            assertEquals(0, f.starts.get()); f.assertNoResources()
        }
    }

    /** A05: same production admission at the inclusive freshness boundary. */
    @Test(timeout = 45_000L) fun staleFactsDenyWhileAge1000AllowsOnlyOneServiceRequest() {
        Fixture().use { f ->
            val selection = f.selected()
            f.access.set(f.facts().copy(observedAtMs = f.now.get() - 1001))
            main { f.coordinator.enableFromVisibleUi(selection, true) }
            f.settle(); assertEquals(0, f.starts.get()); f.assertNoResources()
            f.access.set(f.facts().copy(observedAtMs = f.now.get() - 1000))
            main { f.coordinator.enableFromVisibleUi(selection, true) }
            f.settle()
            assertEquals(1, f.starts.get()); assertTrue(f.request.get() > 0)
            assertEquals(Policy.Phase.STARTING, main { f.coordinator.snapshot().phase })
            f.assertNoResources() // No service callback means no model/capture/native work.
        }
    }

    /** A03: an integer request and arbitrary host cannot authorize promotion. */
    @Test(timeout = 45_000L) fun unknownAndRetiredServiceRequestNeverPromoteOrAllocate() {
        Fixture().use { f ->
            val host = Host()
            main { f.coordinator.serviceStarted(104L, host) }
            f.settle(); assertEquals(0, host.promoted.get()); f.assertNoResources()
            val selection = f.selected()
            main { f.coordinator.enableFromVisibleUi(selection, true) }
            f.settle()
            assertEquals(1, f.starts.get())
            val generation = checkNotNull(main { f.coordinator.snapshot().generation })
            main { f.coordinator.stopFromUi(generation) }
            f.settle()
            main { f.coordinator.serviceStarted(f.request.get(), host) }
            f.settle()
            assertEquals(0, host.promoted.get()); f.assertNoResources()
            assertEquals(0, f.navigations.get())
        }
    }

    /** A02/A09: promotion elapsed3000 is allowed, but not proof of Ready. */
    @Test(timeout = 45_000L) fun servicePromotionAt3000IsAllowedButFreshPermissionLossDeniesWork() {
        Fixture().use { f ->
            val selection = f.selected()
            main { f.coordinator.enableFromVisibleUi(selection, true) }
            f.settle(); assertEquals(1, f.starts.get())
            f.now.addAndGet(3000); f.access.set(f.facts())
            val host = Host { f.access.set(f.facts().copy(permissions = Policy.Permissions.MISSING)) }
            main { f.coordinator.serviceStarted(f.request.get(), host) }
            f.settle()
            assertEquals(1, host.promoted.get())
            assertNotEquals(Policy.Phase.LISTENING, main { f.coordinator.snapshot().phase })
            await("permission loss own cleanup", { !AudioRuntime.isBusy() && !InferenceRuntime.isBusy() })
            f.assertNoResources()
        }
    }

    /** A02/A09: elapsed3001 denies even though the startup30000 deadline is valid. */
    @Test(timeout = 45_000L) fun servicePromotionAt3001CannotAllocateOrNavigate() {
        Fixture().use { f ->
            val selection = f.selected()
            main { f.coordinator.enableFromVisibleUi(selection, true) }
            f.settle(); assertEquals(1, f.starts.get())
            f.now.addAndGet(3001); f.access.set(f.facts())
            val host = Host()
            main { f.coordinator.serviceStarted(f.request.get(), host) }
            f.settle()
            assertEquals(0, host.promoted.get()); f.assertNoResources()
            assertNotEquals(Policy.Phase.LISTENING, main { f.coordinator.snapshot().phase })
        }
    }
}
