package com.samantha.assistant

import android.os.Handler
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.samantha.core.VoiceDescriptor
import com.samantha.core.WebSearchController as Core
import com.samantha.core.WebSearchResult
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** UVT14b: actual issued search leases, synthetic speech boundary, no engine or native work. */
@RunWith(AndroidJUnit4::class)
class WebSearchSourceBoundaryIndependentTest {
    private val voice = VoiceDescriptor("independent-source-ru", "ru", "RU", false, true)
    private val text = "Фрагмент источника 1. example.com. Источник. Фрагмент"

    private class Fixture(val coordinator: WebSearchCoordinator, val session: WebSearchCoordinator.Session,
        val item: WebSearchResult) {
        fun lease(callback: () -> Unit = {}): WebSearchCoordinator.SourceAuthority = webMain {
            checkNotNull(coordinator.registerSourceAuthority(session, item, callback))
        }
        fun close() = webMain { coordinator.detach(session) }
    }

    private fun results(): Fixture {
        val item = checkNotNull(WebSearchResult.validate("Источник", "https://example.com/source", "Фрагмент"))
        val status = CountDownLatch(1)
        val results = CountDownLatch(1)
        val coordinator = webMain {
            WebSearchCoordinator(WebSearchTestStore(), SearchTransport { request, _, _, gate ->
                check(gate.allowed(request))
                Core.Outcome.Success(listOf(item), 0)
            })
        }
        val session = webMain {
            coordinator.attach {
                if (!it.busy) status.countDown()
                if (!it.busy && it.state is Core.State.Results) results.countDown()
            }
        }
        try {
            assertTrue("Actual initial store worker must settle", status.await(5, TimeUnit.SECONDS))
            webMain {
                coordinator.edit(session, "Синтетический запрос")
                coordinator.review(session)
                coordinator.confirm(session)
            }
            assertTrue("Actual search worker/closer must settle", results.await(5, TimeUnit.SECONDS))
            return Fixture(coordinator, session, item)
        } catch (failure: Throwable) {
            try { webMain { coordinator.detach(session) } } catch (cleanup: Throwable) { failure.addSuppressed(cleanup) }
            throw failure
        }
    }

    @Test fun revokedIssuedLeaseBlocksFinalSendBeforeBindingCallbackClearsCache() {
        val fixture = results()
        val routeEntered = CountDownLatch(1)
        val releaseRoute = CountDownLatch(1)
        val sentinelEntered = CountDownLatch(1)
        val workerDone = CountDownLatch(1)
        val mutationDone = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()
        val staleAccessCache = AtomicBoolean(true)
        val bindingCallbacks = AtomicInteger()
        val freshCalls = AtomicInteger()
        val sends = AtomicInteger()
        val accepted = AtomicBoolean(true)
        val allFalseBeforeBinding = AtomicBoolean(false)
        var worker: Thread? = null
        var mutationPosted = false
        var primary: Throwable? = null
        try {
            // First callback holds delivery of the later binding callback; it never reenters coordinator.
            val observed = AtomicReference<List<WebSearchCoordinator.SourceAuthority>>(emptyList())
            val sentinel = fixture.lease {
                allFalseBeforeBinding.set(observed.get().all { !it.isValid } && staleAccessCache.get() && bindingCallbacks.get() == 0)
                sentinelEntered.countDown()
                check(workerDone.await(5, TimeUnit.SECONDS))
            }
            val lease = fixture.lease { bindingCallbacks.incrementAndGet(); staleAccessCache.set(false) }
            observed.set(listOf(sentinel, lease))
            assertTrue(sentinel.isValid && lease.isValid)
            worker = Thread({
                try {
                    accepted.set(FullSpeechVoiceBoundary.send(voice,
                        { freshCalls.incrementAndGet(); staleAccessCache.get() && lease.isValid },
                        { voice }, { listOf(voice) }, { sends.incrementAndGet(); true },
                        { routeEntered.countDown(); check(releaseRoute.await(5, TimeUnit.SECONDS)); true },
                        { staleAccessCache.get() && lease.isValid }))
                } catch (error: Throwable) { failure.compareAndSet(null, error) }
                finally { workerDone.countDown() }
            }, "independent-source-boundary").apply { start() }
            assertTrue(routeEntered.await(5, TimeUnit.SECONDS))
            assertTrue("Fresh guard ran while source was valid", freshCalls.get() > 0)
            mutationPosted = true
            Handler(Looper.getMainLooper()).post {
                try { fixture.coordinator.edit(fixture.session, "Новый синтетический запрос") }
                catch (error: Throwable) { failure.compareAndSet(null, error) }
                finally { mutationDone.countDown() }
            }
            assertTrue(sentinelEntered.await(5, TimeUnit.SECONDS))
            assertTrue("All issued leases false before binding callback", allFalseBeforeBinding.get())
            assertTrue(staleAccessCache.get())
            assertEquals(0, bindingCallbacks.get())
            assertFalse(lease.isValid)
            val freshBeforeRelease = freshCalls.get()
            releaseRoute.countDown()
            assertTrue(workerDone.await(5, TimeUnit.SECONDS))
            assertTrue(mutationDone.await(5, TimeUnit.SECONDS))
            failure.get()?.let { throw it }
            assertEquals("Final cached guard does not call fresh/platform access", freshBeforeRelease, freshCalls.get())
            assertFalse(accepted.get())
            assertEquals("Actual speak closure must never execute", 0, sends.get())
            assertEquals(1, bindingCallbacks.get())
            assertFalse(staleAccessCache.get())
            assertFalse(sentinel.isValid || lease.isValid)
        } catch (error: Throwable) { primary = error; throw error }
        finally {
            releaseRoute.countDown()
            if (worker == null) workerDone.countDown()
            val ownedWorker = worker
            var cleanupFailure: Throwable? = null
            fun cleanup(action: () -> Unit) {
                try { action() } catch (failure: Throwable) {
                    val previous = cleanupFailure
                    if (previous == null) cleanupFailure = failure else previous.addSuppressed(failure)
                }
            }
            cleanup {
                if (ownedWorker != null) {
                    assertTrue("Owned speech worker exits", workerDone.await(5, TimeUnit.SECONDS))
                    ownedWorker.join(5000)
                    assertFalse(ownedWorker.isAlive)
                }
            }
            cleanup { if (mutationPosted) assertTrue("Main sweep exits", mutationDone.await(5, TimeUnit.SECONDS)) }
            cleanup { fixture.close() }
            cleanupFailure?.let { failure -> if (primary != null) primary.addSuppressed(failure) else throw failure }
        }
    }

    @Test fun currentIssuedLeaseAllowsExactlyOneLiteralSendAtFinalBoundary() {
        val fixture = results()
        var primary: Throwable? = null
        try {
            val lease = fixture.lease()
            val sent = AtomicReference<String?>()
            val calls = AtomicInteger()
            val accepted = FullSpeechVoiceBoundary.send(voice, { lease.isValid }, { voice }, { listOf(voice) },
                { calls.incrementAndGet(); sent.set(text); true }, { true }, { lease.isValid })
            assertTrue(accepted)
            assertEquals(1, calls.get())
            assertEquals("Фрагмент источника 1. example.com. Источник. Фрагмент", sent.get())
            assertTrue(lease.isValid)
            webMain { fixture.coordinator.unregisterSourceAuthority(lease) }
            assertFalse(lease.isValid)
        } catch (error: Throwable) { primary = error; throw error }
        finally {
            try { fixture.close() }
            catch (cleanup: Throwable) { if (primary != null) primary.addSuppressed(cleanup) else throw cleanup }
        }
    }
}
