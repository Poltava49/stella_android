package com.samantha.assistant

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.*
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Controlled engine, actual source lease/owner/inference/publication lane; never native. */
@RunWith(AndroidJUnit4::class)
class GuardedSummaryLifecycleIndependentTest {
    private class Sources {
        val item = checkNotNull(WebSearchResult.validate("Источник", "https://example.com/one", "Фрагмент"))
        val web = webMain { WebSearchCoordinator(WebSearchTestStore(), SearchTransport { request, _, _, gate ->
            check(gate.allowed(request)); WebSearchController.Outcome.Success(listOf(item), 0)
        }, { 1000L }) }
        val session = webMain { web.attach {} }
        init {
            webEventually { webMain { !web.state().busy } }
            webMain { web.edit(session, "Вопрос"); web.review(session); web.confirm(session) }
            webEventually { webMain { !web.state().busy && web.state().state is WebSearchController.State.Results } }
        }
        fun access(guard: () -> Boolean = { true }) = webMain {
            SummaryAccess.issueForBinding(checkNotNull(web.registerSourceAuthority(session, item) {}), guard)
        }
        fun close() { webMain { web.detach(session) }; webEventually { webMain { !web.state().busy } } }
    }
    private class Engine : LocalLlmCoordinator.Engine {
        val generating = CountDownLatch(1)
        val generateRelease = CountDownLatch(1)
        val closing = CountDownLatch(1)
        val closeRelease = CountDownLatch(1)
        val closeReturned = CountDownLatch(1)
        val closes = AtomicInteger()
        val creates = AtomicInteger()
        val borrowed = "Синтетический ответ".toByteArray()
        override fun create(): Long { creates.incrementAndGet(); return 91L }
        override fun load(handle: Long, path: String) = true
        override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
            generating.countDown(); check(generateRelease.await(5, TimeUnit.SECONDS))
            callback(borrowed); return 0
        }
        override fun cancel(handle: Long) {}
        override fun close(handle: Long) {
            closes.incrementAndGet(); closing.countDown()
            check(closeRelease.await(5, TimeUnit.SECONDS)); closeReturned.countDown()
        }
    }
    private class Model(val engine: Engine, builder: (WebSummaryPrompt) -> ByteArray = WebSummaryPrompt::renderModelPrompt) {
        val inference = InferenceOwnership()
        private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        private val dir = File(app.noBackupFilesDir, "summary-independent-${UUID.randomUUID()}")
        val coordinator: LocalLlmCoordinator
        init {
            check(dir.mkdir())
            val bytes = byteArrayOf(1, 2, 3)
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            val store = LocalModelStore(dir, LocalModelStore.Spec(3L, hash))
            store.install(bytes.inputStream(), 3L) { false }
            coordinator = LocalLlmCoordinator(app, store, { engine }, inference = inference, summaryPromptBuilder = builder)
        }
        val owner: Long get() = coordinator.subscribe { _, _ -> }
        fun close(owner: Long) {
            engine.generateRelease.countDown(); engine.closeRelease.countDown()
            webEventually { !coordinator.snapshot().busy }
            coordinator.unsubscribe(owner); coordinator.shutdownForTests(); check(dir.deleteRecursively())
        }
    }
    private fun prompt() = (WebSearchSummaryPolicy.prepare(
        checkNotNull(WebSearchQuery.validate("Вопрос")), listOf(SummarySourceData(1, "Источник", "Фрагмент")),
    ) as WebSearchSummaryPreparation.Prepared).prompt

    @Test fun addressedCancelAndServiceRevokeWaitForActualCloseThenFinishOnceThroughPublicationAck() {
        for (revoke in listOf(false, true)) {
            val sources = Sources(); val engine = Engine(); val model = Model(engine)
            val c = model.coordinator; val owner = model.owner
            val access = sources.access()
            val events = ConcurrentLinkedQueue<SummaryEvent>()
            val final = CountDownLatch(1)
            val callbackFailure = AtomicReference<Throwable>()
            try {
                val admitted = webMain { c.summarize(owner, prompt(), access, { _, event ->
                    events.add(event)
                    if (event is SummaryEvent.Finished) {
                        try {
                            assertEquals(0L, engine.closeReturned.count)
                            assertNull(model.inference.snapshot.kind)
                            val receipt = model.inference.authority.requestQuarantineUnknown()
                            assertFalse("Actual publication attempt is still active in callback", model.inference.authority.commitQuarantine(receipt))
                        } catch (failure: Throwable) { callbackFailure.set(failure) }
                        finally { final.countDown() }
                    }
                }) } as SummaryAdmission.Accepted
                assertTrue(engine.generating.await(5, TimeUnit.SECONDS))
                engine.generateRelease.countDown()
                assertTrue(engine.closing.await(5, TimeUnit.SECONDS))
                assertTrue(engine.borrowed.all { it == 0.toByte() })
                webMain { if (revoke) access.revoke(); assertTrue(c.cancelSummary(owner, admitted.ticket)) }
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                assertTrue(c.snapshot().busy)
                assertEquals(0, events.count { it is SummaryEvent.Finished })
                assertFalse(webMain { c.cancelSummary(owner, admitted.ticket) })
                engine.closeRelease.countDown()
                assertTrue(final.await(5, TimeUnit.SECONDS))
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                callbackFailure.get()?.let { throw it }
                val finished = events.filterIsInstance<SummaryEvent.Finished>()
                assertEquals(1, finished.size)
                assertSame(if (revoke) SummaryTerminal.Withdrawn else SummaryTerminal.Cancelled, finished.single().terminal)
                assertEquals(1, engine.closes.get())
                assertEquals(ProcessQuarantinePhase.COMMITTED, model.inference.authority.snapshot.phase)
                assertFalse(webMain { model.inference.authority.commitQuarantine(model.inference.authority.requestQuarantineUnknown()) })
                assertFalse(webMain { c.cancelSummary(owner, admitted.ticket) })
                assertEquals(1, events.count { it is SummaryEvent.Finished })
            } finally { model.close(owner); sources.close() }
        }
    }

    @Test fun freshGuardCanReenterFromAnotherThreadAndFailureWithdrawsAfterActualSettlement() {
        val sources = Sources(); val engine = Engine(); val model = Model(engine)
        val c = model.coordinator; val owner = model.owner
        val armed = AtomicBoolean(false); val probed = CountDownLatch(1)
        val guardFailure = IllegalStateException("Controlled external guard failure")
        val access = sources.access {
            if (armed.compareAndSet(true, false)) {
                val returned = CountDownLatch(1)
                Thread { c.snapshot(); returned.countDown() }.start()
                check(returned.await(2, TimeUnit.SECONDS)) { "External guard ran under coordinator lock" }
                probed.countDown()
                throw guardFailure
            }
            true
        }
        val events = ConcurrentLinkedQueue<SummaryEvent>(); val final = CountDownLatch(1)
        try {
            assertTrue(webMain { c.summarize(owner, prompt(), access, { _, event ->
                events.add(event); if (event is SummaryEvent.Finished) final.countDown()
            }) } is SummaryAdmission.Accepted)
            assertTrue(engine.generating.await(5, TimeUnit.SECONDS))
            armed.set(true); engine.generateRelease.countDown()
            assertTrue(probed.await(5, TimeUnit.SECONDS))
            assertTrue(engine.closing.await(5, TimeUnit.SECONDS))
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            assertEquals(0, events.count { it is SummaryEvent.Finished })
            engine.closeRelease.countDown()
            assertTrue(final.await(5, TimeUnit.SECONDS))
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            assertSame(SummaryTerminal.Withdrawn, events.filterIsInstance<SummaryEvent.Finished>().single().terminal)
            assertEquals(1, engine.closes.get())
            assertTrue(engine.borrowed.all { it == 0.toByte() })
        } finally { model.close(owner); sources.close() }
    }

    @Test fun preJobGuardThrowableWipesPreparedBytesAndPreservesExactFailureWithoutAdmission() {
        val sources = Sources(); val engine = Engine(); val prepared = byteArrayOf(4, 5, 6)
        val model = Model(engine) { prepared }; val c = model.coordinator; val owner = model.owner
        val failure = AssertionError("Controlled pre-job external failure")
        val callbacks = AtomicInteger()
        val access = sources.access { throw failure }
        try {
            val caught = webMain {
                try { c.summarize(owner, prompt(), access, { _, _ -> callbacks.incrementAndGet() }); null }
                catch (actual: Throwable) { actual }
            }
            assertSame(failure, caught)
            assertArrayEquals(byteArrayOf(0, 0, 0), prepared)
            assertEquals(0, engine.creates.get()); assertEquals(0, engine.closes.get())
            assertFalse(c.snapshot().busy); assertNull(model.inference.snapshot.kind)
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            assertEquals(0, callbacks.get())
        } finally { model.close(owner); sources.close() }
    }
}
