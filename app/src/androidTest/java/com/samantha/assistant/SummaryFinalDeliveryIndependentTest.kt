package com.samantha.assistant

import android.app.Application
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.InferenceOwnership
import com.samantha.core.SummarySourceData
import com.samantha.core.WebSearchController as Core
import com.samantha.core.WebSearchQuery
import com.samantha.core.WebSearchResult
import com.samantha.core.WebSearchSummaryPolicy
import com.samantha.core.WebSearchSummaryPreparation
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** FP92 F01..08. G01 wrapper throws and private byte wiping require separate SOURCE proof.
 * Receiver only stores the exact production Runnable; it never replaces its body or dispatch.
 */
@RunWith(AndroidJUnit4::class)
class SummaryFinalDeliveryIndependentTest {
    private class SyntheticFatal : Error("Synthetic final listener Fatal")
    private val literal = "{\"status\":\"READY\",\"claims\":[{\"text\":\"Зал открыт в среду.\",\"sources\":[1]}]}"
    private class Engine(private val held: Boolean, private val text: String) : LocalLlmCoordinator.Engine {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closes = AtomicInteger()
        val cancels = AtomicInteger()
        override fun create() = 92L
        override fun load(handle: Long, path: String) = true
        override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
            entered.countDown()
            if (held) check(release.await(5, TimeUnit.SECONDS))
            callback(text.toByteArray(Charsets.UTF_8))
            return 0
        }
        override fun cancel(handle: Long) { cancels.incrementAndGet() }
        override fun close(handle: Long) { closes.incrementAndGet() }
    }
    private inner class Fixture(private val holdSecond: Boolean) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.noBackupFilesDir, "summary-final-independent-${UUID.randomUUID()}")
        val queue = ConcurrentLinkedQueue<Runnable>()
        val captured = Semaphore(0)
        // Read/written only on MAIN: close before cleanup so late posted wrappers drop locally.
        private var acceptingFinals = true
        val engines = ConcurrentLinkedQueue<Engine>()
        private val factories = AtomicInteger()
        var search: WebSearchCoordinator? = null
        var session: WebSearchCoordinator.Session? = null
        var local: LocalLlmCoordinator? = null
        lateinit var access: SummaryAccess
        val llm get() = checkNotNull(local)
        var ownerA = 0L
        var ownerB = 0L
        val prompt = (WebSearchSummaryPolicy.prepare(checkNotNull(WebSearchQuery.validate("Когда открыт зал?")),
            listOf(SummarySourceData(1, "Зал", "Открыт в среду."))) as WebSearchSummaryPreparation.Prepared).prompt
        fun setup() {
            val ready = CountDownLatch(1)
            val results = CountDownLatch(1)
            val item = checkNotNull(WebSearchResult.validate("Зал", "https://example.com/hall", "Открыт в среду."))
            val coordinator = webMain { WebSearchCoordinator(WebSearchTestStore(), SearchTransport { _, _, _, _ -> Core.Outcome.Success(listOf(item), 0) }) }
            search = coordinator
            val attached = webMain { coordinator.attach { if (!it.busy) ready.countDown(); if (!it.busy && it.state is Core.State.Results) results.countDown() } }
            session = attached
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            webMain { coordinator.edit(attached, "Синтетический запрос"); coordinator.review(attached); coordinator.confirm(attached) }
            assertTrue(results.await(5, TimeUnit.SECONDS))
            access = webMain { SummaryAccess.issueForBinding(checkNotNull(coordinator.registerSourceAuthority(attached, item) {})) }
            val bytes = byteArrayOf(1, 2, 3)
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            val store = LocalModelStore(directory, LocalModelStore.Spec(3, digest))
            store.install(bytes.inputStream(), 3L) { false }
            local = LocalLlmCoordinator(context.applicationContext as Application, store,
                engineFactory = { Engine(holdSecond && factories.getAndIncrement() == 1, literal).also { engines.add(it) } },
                inference = InferenceOwnership(), summaryFinalDeliveryReceiver = { actual ->
                    assertSame(Looper.getMainLooper(), Looper.myLooper())
                    if (acceptingFinals) {
                        queue.add(actual)
                        captured.release()
                    }
                })
            webMain { ownerA = llm.subscribe { _, _ -> }; ownerB = llm.subscribe { _, _ -> } }
        }
        fun start(owner: Long = ownerA, listener: (SummaryTicket, SummaryEvent) -> Unit): SummaryTicket = webMain {
            (llm.summarize(owner, prompt, access, listener) as SummaryAdmission.Accepted).ticket
        }
        fun next(): Runnable {
            assertTrue("Actual posted-main receiver must capture settled final", captured.tryAcquire(5, TimeUnit.SECONDS))
            return webMain { checkNotNull(queue.poll()).also {
                assertFalse(llm.snapshot().busy)
                assertEquals(1, engines.last().closes.get())
            } }
        }
        fun finish(primary: Throwable?) {
            var failure: Throwable? = primary
            var shutdown = false
            val actions = listOf<() -> Unit>(
                { webMain { acceptingFinals = false } },
                { engines.forEach { it.release.countDown() } },
                { local?.let { value -> webMain { if (ownerA != 0L) value.unsubscribe(ownerA) } } },
                { local?.let { value -> webMain { if (ownerB != 0L) value.unsubscribe(ownerB) } } },
                { local?.shutdownForTests(); shutdown = true },
                { webMain { queue.clear() } },
                { search?.let { value -> session?.let { attached -> webMain { value.detach(attached) } } } },
                { check(shutdown) { "Owned directory retained: shutdown not confirmed" }; check(!directory.exists() || directory.deleteRecursively()) },
            )
            for (action in actions) try { action() } catch (secondary: Throwable) {
                if (failure == null) failure = secondary else if (failure !== secondary) failure!!.addSuppressed(secondary)
            }
            if (primary == null) failure?.let { throw it }
        }
    }
    private fun fixture(holdSecond: Boolean = false, body: (Fixture) -> Unit) {
        val value = Fixture(holdSecond)
        var primary: Throwable? = null
        try { value.setup(); body(value) } catch (failure: Throwable) { primary = failure; throw failure }
        finally { value.finish(primary) }
    }

    @Test fun capturedProductionFinalFatalIsSameIdentityOnceAndFreshExplicitSummaryStillWorks() = fixture { f ->
        val fatal = SyntheticFatal()
        val count = AtomicInteger()
        val finalLatch = CountDownLatch(1)
        var retained: String? = null
        val ticket = f.start { _, event -> if (event is SummaryEvent.Finished) {
            retained = (event.terminal as SummaryTerminal.Generated).finalText
            count.incrementAndGet(); finalLatch.countDown(); throw fatal
        } }
        val actual = f.next()
        webMain {
            var caught: Throwable? = null
            try { actual.run() } catch (failure: SyntheticFatal) { caught = failure }
            assertSame(fatal, caught)
            assertEquals(0L, finalLatch.count)
            assertEquals(1, count.get())
            actual.run(); assertEquals(1, count.get())
            assertFalse(f.llm.cancelSummary(f.ownerA, ticket))
        }
        val followup = AtomicInteger()
        f.start { _, event -> if (event is SummaryEvent.Finished) {
            assertEquals(literal, (event.terminal as SummaryTerminal.Generated).finalText); followup.incrementAndGet()
        } }
        val fresh = f.next()
        webMain { fresh.run(); fresh.run(); assertEquals(1, followup.get()) }
        assertEquals(literal, retained)
    }

    @Test fun runtimeExceptionListenerHasOneFinalWithoutRetry() = fixture { f ->
        val count = AtomicInteger()
        val ticket = f.start { _, event -> if (event is SummaryEvent.Finished) { count.incrementAndGet(); throw IllegalStateException("Synthetic listener") } }
        val actual = f.next()
        webMain { actual.run(); actual.run(); assertEquals(1, count.get()); assertFalse(f.llm.cancelSummary(f.ownerA, ticket)) }
    }

    @Test fun finalListenerReentryThenFatalDoesNotCancelNewOwnerB() = fixture(true) { f ->
        val fatal = SyntheticFatal()
        val count = AtomicInteger()
        f.start { _, event -> if (event is SummaryEvent.Finished) {
            count.incrementAndGet()
            assertFalse(f.llm.snapshot().busy)
            assertTrue(f.llm.answer(f.ownerB, "Явный новый вопрос"))
            throw fatal
        } }
        val actual = f.next()
        webMain {
            var caught: Throwable? = null
            try { actual.run() } catch (failure: SyntheticFatal) { caught = failure }
            assertSame(fatal, caught)
            actual.run(); assertEquals(1, count.get())
            assertTrue(f.llm.snapshot().busy)
        }
        webEventually { f.engines.size == 2 }
        val b = f.engines.last()
        assertTrue(b.entered.await(5, TimeUnit.SECONDS)); assertEquals(0, b.cancels.get())
        b.release.countDown(); f.llm.workerBarrierForTests()
        webMain { assertFalse(f.llm.snapshot().busy); assertEquals(1, b.closes.get()) }
    }

    @Test fun heldFinalPreservesStaleSuppressionEpochAndAccessMatrix() {
        for (cause in listOf("unsubscribe", "supersede", "owner", "global", "access")) fixture { f ->
            val terminals = mutableListOf<SummaryTerminal>()
            f.start { _, event -> if (event is SummaryEvent.Finished) terminals.add(event.terminal) }
            val actual = f.next()
            webMain {
                when (cause) {
                    "unsubscribe" -> f.llm.unsubscribe(f.ownerA)
                    "supersede" -> assertTrue(f.llm.answer(f.ownerA, "Явная замена"))
                    "owner" -> f.llm.cancel(f.ownerA)
                    "global" -> f.llm.cancel()
                    "access" -> f.access.revoke()
                }
                actual.run(); actual.run()
                if (cause == "unsubscribe" || cause == "supersede") assertTrue(terminals.isEmpty())
                else { assertEquals(1, terminals.size); assertSame(SummaryTerminal.Withdrawn, terminals.single()) }
            }
        }
    }

    @Test fun heldFinalStillDeliversWhileDifferentOwnerIsPhysicallyActive() = fixture(true) { f ->
        val finals = AtomicInteger()
        f.start { _, event -> if (event is SummaryEvent.Finished) { assertEquals(literal, (event.terminal as SummaryTerminal.Generated).finalText); finals.incrementAndGet() } }
        val actual = f.next()
        webMain { assertTrue(f.llm.answer(f.ownerB, "Другой вопрос")) }
        webEventually { f.engines.size == 2 }
        val b = f.engines.last()
        assertTrue(b.entered.await(5, TimeUnit.SECONDS))
        webMain { actual.run(); actual.run(); assertEquals(1, finals.get()); assertTrue(f.llm.snapshot().busy); assertEquals(0, b.cancels.get()) }
        b.release.countDown(); f.llm.workerBarrierForTests()
    }

    @Test fun sameCapturedRunnableRejectsWrongThreadBeforeCallbacksThenDeliversOnMain() = fixture { f ->
        val finals = AtomicInteger()
        f.start { _, event -> if (event is SummaryEvent.Finished) finals.incrementAndGet() }
        val actual = f.next()
        val thrown = AtomicReference<Throwable?>()
        val thread = Thread { try { actual.run() } catch (failure: Throwable) { thrown.set(failure) } }
        thread.start(); thread.join(5000)
        assertFalse("Owned off-main probe must end", thread.isAlive)
        assertTrue(thrown.get() is IllegalStateException)
        assertEquals(0, finals.get())
        webMain { actual.run(); actual.run(); assertEquals(1, finals.get()) }
    }
}
