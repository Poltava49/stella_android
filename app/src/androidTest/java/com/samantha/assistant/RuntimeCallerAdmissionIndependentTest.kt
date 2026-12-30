package com.samantha.assistant

import android.app.Application
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.ProcessQuarantinePhase
import com.samantha.core.SpeechMessage
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** ONE test intentionally leaves the real process quarantine sticky. Orchestrator isolates defaults.
 * A direct runner must execute this class alone in a fresh process, never alongside old selectors.
 * No native/model/decoder/audio device is constructed; the only admitted operation is a fake factory.
 */
@RunWith(AndroidJUnit4::class)
class RuntimeCallerAdmissionIndependentTest {
    private fun await(latch: CountDownLatch) = check(latch.await(5, TimeUnit.SECONDS))
    private fun drainAudio() {
        val ready = CountDownLatch(1)
        check(AudioRuntime.handler.post { ready.countDown() })
        await(ready)
    }
    private class Driver : SpeechDriver {
        val initialization = AtomicInteger()
        val sends = AtomicInteger()
        val stops = AtomicInteger()
        val shutdowns = AtomicInteger()
        val releases = AtomicInteger()
        override fun initialize(listener: SpeechDriver.Listener) { initialization.incrementAndGet() }
        override fun configureRoute(deviceId: Int): Boolean = error("No route operation after revocation")
        override fun routeMatches(): Boolean = error("No route query after revocation")
        override fun speak(message: SpeechMessage, utteranceId: String): Boolean { sends.incrementAndGet(); return true }
        override fun speakText(chunk: String, utteranceId: String): Boolean { sends.incrementAndGet(); return true }
        override fun stop(): Boolean { stops.incrementAndGet(); return true }
        override fun shutdown(): Boolean { shutdowns.incrementAndGet(); return true }
        override fun releaseRoute(): Boolean { releases.incrementAndGet(); return true }
    }

    @Test fun admittedSpeechFactoryReturnsAfterGlobalRequestCleansOwnDriverAndBlocksCachedCallers() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val mainEntered = CountDownLatch(1)
        val mainRelease = CountDownLatch(1)
        val mainFinished = CountDownLatch(1)
        val mainFailure = AtomicReference<Throwable?>()
        var mainHoldPosted = false
        val driver = Driver()
        val speechFactories = AtomicInteger()
        val fullFactories = AtomicInteger()
        val engines = AtomicInteger()
        val sources = AtomicInteger()
        val speech = SpeechCoordinator({
            speechFactories.incrementAndGet()
            entered.countDown()
            await(release)
            driver
        })
        var llm: LocalLlmCoordinator? = null
        var subscriber: Long? = null
        var sessionToken: Long? = null
        var dir: java.io.File? = null
        var primary: Throwable? = null
        try {
            assertEquals(ProcessQuarantinePhase.CLEAR, RuntimeAdmission.authority.snapshot.phase)
            assertFalse(AudioRuntime.isBusy())
            assertFalse(InferenceRuntime.isBusy())
            val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
            val ownedDir = Files.createTempDirectory(app.cacheDir.toPath(), "runtime86-denial-").toFile()
            dir = ownedDir
            // Capture the real process inference facade BEFORE request; no model file is installed.
            val coordinator = LocalLlmCoordinator(app, LocalModelStore(ownedDir),
                engineFactory = { engines.incrementAndGet(); error("Denied job cannot create engine") },
                source = { sources.incrementAndGet(); error("Denied import cannot open source") })
            llm = coordinator
            val owner = coordinator.subscribe { _, _ -> }
            subscriber = owner
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            instrumentation.runOnMainSync { } // drain subscribe's initial publication before request
            check(Handler(Looper.getMainLooper()).post {
                mainEntered.countDown()
                try { await(mainRelease) }
                catch (failure: Throwable) { mainFailure.set(failure) }
                finally { mainFinished.countDown() }
            })
            mainHoldPosted = true
            await(mainEntered)
            val session = checkNotNull(speech.start(SpeechMessage.Saved, 73) { true })
            sessionToken = session.token
            await(entered) // beginUse already succeeded; the worker owns the blocked external call
            assertTrue(AudioRuntime.ownership.owns(session.token))
            RuntimeAdmission.authority.requestQuarantineUnknown()
            assertEquals(ProcessQuarantinePhase.REQUESTED, RuntimeAdmission.authority.snapshot.phase)
            assertTrue(AudioRuntime.ownership.owns(session.token))
            assertEquals(0, driver.shutdowns.get())
            assertNull(SpeechCoordinator({ error("Denied speech factory") }).start(SpeechMessage.Saved, 73) { true })
            val full = FullSpeechCoordinator({ fullFactories.incrementAndGet(); driver })
            assertNull(full.start("Синтетический текст.", 73) { true })
            assertNull(DictationCoordinator.reserve { _, _ -> error("Denied decode cannot publish") })
            assertFalse(coordinator.answer(owner, "Синтетический вопрос"))
            assertFalse(coordinator.install(owner, Uri.parse("content://synthetic/runtime86-denied")))
            assertFalse(coordinator.delete(owner))
            coordinator.workerBarrierForTests()
            assertEquals(0, fullFactories.get())
            assertEquals(0, engines.get())
            assertEquals(0, sources.get())
            release.countDown()
            drainAudio() // factory returned; its revoked result was installed then own cleanup queued
            drainAudio() // cleanup scheduled behind the first barrier must also physically finish
            assertEquals(1, speechFactories.get())
            assertEquals(0, driver.initialization.get())
            assertEquals(0, driver.sends.get())
            assertEquals(1, driver.stops.get())
            assertEquals(1, driver.shutdowns.get())
            assertEquals(1, driver.releases.get())
            assertFalse(AudioRuntime.ownership.owns(session.token))
            assertNull(AudioRuntime.ownership.snapshot.owner)
            assertEquals(1L, mainFinished.count)
            assertEquals(ProcessQuarantinePhase.REQUESTED, RuntimeAdmission.authority.snapshot.phase)
            // The real main lane, rather than a direct core commit, completes the latch.
            mainRelease.countDown()
            await(mainFinished)
            mainFailure.get()?.let { throw it }
            RuntimePublicationLane.requested(RuntimeAdmission.authority)
            instrumentation.runOnMainSync { }
            assertEquals(ProcessQuarantinePhase.COMMITTED, RuntimeAdmission.authority.snapshot.phase)
            assertNull(full.start("Синтетический текст.", 73) { true })
            assertFalse(coordinator.answer(owner, "Синтетический вопрос"))
            assertNull(DictationCoordinator.reserve { _, _ -> error("Committed process cannot decode") })
            assertEquals(0, engines.get())
        } catch (failure: Throwable) {
            primary = failure
            throw failure
        } finally {
            var cleanupFailure: Throwable? = null
            fun attempt(action: () -> Unit) {
                try { action() } catch (failure: Throwable) {
                    val original = cleanupFailure
                    if (original == null) cleanupFailure = failure else if (original !== failure) original.addSuppressed(failure)
                }
            }
            release.countDown()
            mainRelease.countDown()
            attempt {
                if (mainHoldPosted) {
                    await(mainFinished)
                    mainFailure.get()?.let { throw it }
                }
            }
            attempt { sessionToken?.let(speech::cancel) }
            attempt { drainAudio() }
            attempt { drainAudio() }
            attempt { subscriber?.let { llm?.unsubscribe(it) } }
            var shutdownConfirmed = llm == null
            attempt { llm?.shutdownForTests(); shutdownConfirmed = true }
            attempt {
                if (shutdownConfirmed) dir?.let { check(it.deleteRecursively()) }
                else error("Retain owned directory: coordinator shutdown unconfirmed")
            }
            cleanupFailure?.let { failure ->
                val original = primary
                if (original == null) throw failure else if (original !== failure) original.addSuppressed(failure)
            }
            // Deliberately never reset process quarantine. Only process isolation ends this test.
        }
    }
}
