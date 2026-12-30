package com.samantha.assistant

import android.app.Application
import android.app.Service
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.AudioKind
import com.samantha.core.DictationError
import com.samantha.core.DictationPhase
import com.samantha.core.DictationSession
import com.samantha.core.OwnerAllocation
import com.samantha.core.ProcessQuarantinePhase
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** RP07/F08 service Denied and RP08 committed cached-LLM gaps only.
 * Each method permanently quarantines the actual process. Direct runner must select ONE method
 * in a fresh process; suite execution requires the existing per-test Orchestrator isolation.
 * No onCreate/audio/native/model load, allocator seed, reflection or global reset.
 */
@RunWith(AndroidJUnit4::class)
class RuntimeDeniedPathsIndependentTest {
    private fun await(value: CountDownLatch) = check(value.await(5, TimeUnit.SECONDS))
    private fun drainAudio() {
        val done = CountDownLatch(1)
        check(AudioRuntime.handler.post { done.countDown() })
        await(done)
    }
    private fun cleanup(primary: Throwable?, actions: List<() -> Unit>) {
        var failure: Throwable? = null
        for (action in actions) try { action() } catch (error: Throwable) {
            val first = primary ?: failure
            if (first == null) failure = error else if (first !== error) first.addSuppressed(error)
        }
        if (primary == null) failure?.let { throw it }
    }

    @Test fun deniedServiceRejectsPendingCaptureAndNeverCleansAnotherOwnerAtRequestedOrCommitted() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val mainEntered = CountDownLatch(1)
        val mainRelease = CountDownLatch(1)
        val mainDone = CountDownLatch(1)
        val mainFailure = AtomicReference<Throwable?>()
        val services = mutableListOf<AudioDiagnosticService>()
        var mainPosted = false
        var owner: Long? = null
        var pending: DictationSession? = null
        var primary: Throwable? = null
        try {
            assertEquals(ProcessQuarantinePhase.CLEAR, RuntimeAdmission.authority.snapshot.phase)
            assertFalse(AudioRuntime.isBusy()); assertFalse(InferenceRuntime.isBusy())
            val own = (AudioRuntime.nextOwner() as OwnerAllocation.Granted).owner
            owner = own
            assertTrue(AudioRuntime.ownership.acquire(own, AudioKind.DIAGNOSTIC))
            val session = checkNotNull(DictationCoordinator.reserve { _, _ -> error("Denied service cannot publish PCM") })
            pending = session
            check(Handler(Looper.getMainLooper()).post {
                mainEntered.countDown()
                try { await(mainRelease) } catch (error: Throwable) { mainFailure.set(error) }
                finally { mainDone.countDown() }
            })
            mainPosted = true
            await(mainEntered)
            RuntimeAdmission.authority.requestQuarantineUnknown()
            assertEquals(ProcessQuarantinePhase.REQUESTED, RuntimeAdmission.authority.snapshot.phase)
            // Actual constructor calls nextOwner directly, without Speech's early busy short-circuit.
            // Denied onStartCommand does not require onCreate, a context, FGS or audio device ports.
            val requested = AudioDiagnosticService().also { services.add(it) }
            val request = Intent().putExtra(AudioDiagnosticService.DICTATION_TOKEN, session.token)
                .putExtra(AudioDiagnosticService.DEVICE_ID, 73)
            assertEquals(Service.START_NOT_STICKY, requested.onStartCommand(request, 0, 1))
            assertEquals(DictationPhase.FAILED, session.snapshot.phase)
            assertEquals(DictationError.CAPTURE_ERROR, session.snapshot.error)
            assertNull(DictationCoordinator.find(session.token))
            assertFalse(DictationCoordinator.isBusy())
            assertNull(InferenceRuntime.ownership.snapshot.kind)
            assertTrue(AudioRuntime.ownership.owns(own))
            assertFalse(AudioDiagnosticService.snapshot.running)
            assertEquals(0, AudioDiagnosticService.snapshot.level)
            assertEquals("", AudioDiagnosticService.snapshot.route)
            requested.onDestroy(); requested.onDestroy()
            drainAudio()
            assertTrue("Never-acquired service cleanup cannot release the existing owner", AudioRuntime.ownership.owns(own))
            assertEquals(ProcessQuarantinePhase.REQUESTED, RuntimeAdmission.authority.snapshot.phase)
            assertEquals(1L, mainDone.count)
            mainRelease.countDown(); await(mainDone); mainFailure.get()?.let { throw it }
            RuntimePublicationLane.requested(RuntimeAdmission.authority)
            instrumentation.runOnMainSync { }
            assertEquals(ProcessQuarantinePhase.COMMITTED, RuntimeAdmission.authority.snapshot.phase)
            val committed = AudioDiagnosticService().also { services.add(it) }
            assertEquals(Service.START_NOT_STICKY, committed.onStartCommand(Intent(), 0, 2))
            committed.onDestroy(); committed.onDestroy()
            drainAudio()
            assertTrue(AudioRuntime.ownership.owns(own))
            assertFalse(AudioDiagnosticService.snapshot.running)
            assertEquals("Саманте нужен перезапуск после ошибки ресурсов", AudioDiagnosticService.snapshot.message)
            assertEquals(ProcessQuarantinePhase.COMMITTED, RuntimeAdmission.authority.snapshot.phase)
        } catch (error: Throwable) {
            primary = error; throw error
        } finally {
            mainRelease.countDown()
            cleanup(primary, listOf(
                { if (mainPosted) { await(mainDone); mainFailure.get()?.let { throw it } } },
                { services.forEach { it.onDestroy() } },
                { pending?.let { DictationCoordinator.cancel(it) } },
                { owner?.let { if (AudioRuntime.ownership.owns(it)) check(AudioRuntime.ownership.completeCleanup(it, true)) } },
                { drainAudio() },
            ))
            // Keep the actual authority sticky; only process isolation ends this case.
        }
    }

    @Test fun cachedLlmInstallAndDeleteAfterCommittedCannotOpenSourceOrCreateEngine() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as Application
        val engines = AtomicInteger()
        val sources = AtomicInteger()
        var coordinator: LocalLlmCoordinator? = null
        var subscriber: Long? = null
        var directory: java.io.File? = null
        var shutdownConfirmed = false
        var primary: Throwable? = null
        try {
            assertEquals(ProcessQuarantinePhase.CLEAR, RuntimeAdmission.authority.snapshot.phase)
            assertFalse(AudioRuntime.isBusy()); assertFalse(InferenceRuntime.isBusy())
            val dir = Files.createTempDirectory(app.cacheDir.toPath(), "runtime86-committed-denial-").toFile()
            directory = dir
            val store = LocalModelStore(dir)
            val cached = LocalLlmCoordinator(app, store,
                engineFactory = { engines.incrementAndGet(); error("Committed denial must not create engine") },
                source = { sources.incrementAndGet(); error("Committed denial must not open model source") })
            coordinator = cached
            val owner = cached.subscribe { _, _ -> }
            subscriber = owner
            instrumentation.runOnMainSync { }
            RuntimeAdmission.requestQuarantineUnknown()
            instrumentation.runOnMainSync { }
            assertEquals(ProcessQuarantinePhase.COMMITTED, RuntimeAdmission.authority.snapshot.phase)
            assertFalse(cached.install(owner, Uri.parse("content://synthetic/runtime86-committed-denied")))
            assertFalse(cached.delete(owner))
            cached.workerBarrierForTests()
            assertEquals(0, sources.get()); assertEquals(0, engines.get())
            assertFalse(cached.snapshot().busy)
            assertNull(InferenceRuntime.ownership.snapshot.kind)
            assertFalse(store.exists())
            assertTrue(checkNotNull(dir.list()).isEmpty())
            assertEquals(ProcessQuarantinePhase.COMMITTED, RuntimeAdmission.authority.snapshot.phase)
        } catch (error: Throwable) {
            primary = error; throw error
        } finally {
            cleanup(primary, listOf(
                { subscriber?.let { coordinator?.unsubscribe(it) } },
                { coordinator?.shutdownForTests(); shutdownConfirmed = true },
                { check(shutdownConfirmed) { "Retain own empty directory: physical shutdown unconfirmed" }; directory?.let { check(it.deleteRecursively()) } },
            ))
            // No authority/gate reset, no model installation or native engine call.
        }
    }
}
