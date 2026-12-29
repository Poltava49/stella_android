package com.samantha.assistant

import android.app.Application
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.InferenceOwnership
import com.samantha.core.LocalAnswerPolicy
import com.samantha.core.SummarySourceData
import com.samantha.core.WebSearchController as Core
import com.samantha.core.WebSearchQuery
import com.samantha.core.WebSearchResult
import com.samantha.core.WebSearchSummaryPolicy
import com.samantha.core.WebSearchSummaryPreparation
import com.samantha.core.WebSummaryPrompt
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Author fixtures use issued source capabilities and controlled engines; no JNI or model evaluation. */
@RunWith(AndroidJUnit4::class)
class SummaryRuntimeAuthorTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as Application
    private val model = byteArrayOf(1, 2, 3)
    private val directories = AtomicInteger()
    private fun prompt(): WebSummaryPrompt = (WebSearchSummaryPolicy.prepare(
        checkNotNull(WebSearchQuery.validate("Когда открыт зал?")),
        listOf(SummarySourceData(1, "Зал", "Открыт в среду.")),
    ) as WebSearchSummaryPreparation.Prepared).prompt
    private class Source : AutoCloseable {
        private val item = checkNotNull(WebSearchResult.validate("Зал", "https://example.com/", "Открыт в среду."))
        val coordinator = webMain { WebSearchCoordinator(WebSearchTestStore(), SearchTransport { _, _, _, _ -> Core.Outcome.Success(listOf(item), 0) }) }
        val session = webMain { coordinator.attach {} }
        val access: SummaryAccess
        init {
            webEventually { webMain { !coordinator.state().busy } }
            webMain { coordinator.edit(session, "Синтетический запрос"); coordinator.review(session); coordinator.confirm(session) }
            webEventually { webMain { !coordinator.state().busy && coordinator.state().state is Core.State.Results } }
            access = webMain { SummaryAccess.issueForBinding(checkNotNull(coordinator.registerSourceAuthority(session, item) {})) }
        }
        override fun close() {
            webMain { access.revoke(); coordinator.detach(session) }
            webEventually { webMain { !coordinator.state().busy } }
        }
    }
    private class Engine(
        val chunks: List<ByteArray> = listOf("Синтетический ответ".toByteArray()),
        val result: Int = 0,
        val holdGenerate: Boolean = false,
        val holdClose: Boolean = false,
        val failClose: Boolean = false,
        val mutateBorrowed: Boolean = false,
    ) : LocalLlmCoordinator.Engine {
        val generating = CountDownLatch(1)
        val releaseGenerate = CountDownLatch(if (holdGenerate) 1 else 0)
        val closing = CountDownLatch(1)
        val releaseClose = CountDownLatch(if (holdClose) 1 else 0)
        val cancellations = AtomicInteger()
        val closes = AtomicInteger()
        override fun create() = 92L
        override fun load(handle: Long, path: String) = true
        override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
            generating.countDown()
            check(releaseGenerate.await(10, TimeUnit.SECONDS))
            chunks.forEach { callback(it); if (mutateBorrowed) it.fill(120) }
            return result
        }
        override fun cancel(handle: Long) { cancellations.incrementAndGet() }
        override fun close(handle: Long) {
            closes.incrementAndGet(); closing.countDown()
            check(releaseClose.await(10, TimeUnit.SECONDS))
            if (failClose) throw IllegalStateException("Synthetic cleanup failure")
        }
        fun release() { releaseGenerate.countDown(); releaseClose.countDown() }
    }
    private fun coordinator(factory: () -> LocalLlmCoordinator.Engine, deadline: Long = 120000,
        inference: InferenceOwnership = InferenceOwnership(), builder: (String) -> ByteArray = LocalAnswerPolicy::prompt): LocalLlmCoordinator {
        val dir = File(app.noBackupFilesDir, "summary-runtime-author-${directories.incrementAndGet()}").apply { deleteRecursively(); mkdirs() }
        val sha = MessageDigest.getInstance("SHA-256").digest(model).joinToString("") { "%02x".format(it) }
        val store = LocalModelStore(dir, LocalModelStore.Spec(3, sha))
        store.install(model.inputStream(), 3L) { false }
        return LocalLlmCoordinator(app, store, factory, deadline, { model.inputStream() to 3L }, inference, builder)
    }
    private fun accepted(value: SummaryAdmission) = (value as SummaryAdmission.Accepted).ticket
    private fun finished(events: Collection<SummaryEvent>) = events.filterIsInstance<SummaryEvent.Finished>()
    private fun awaitFinished(events: Collection<SummaryEvent>) { webEventually { finished(events).size == 1 } }

    @Test fun cumulativeCallbacksAreReplacedAndBorrowedBytesNeverBecomePublicStorage() {
        Source().use { source ->
            val engine = Engine(listOf("A".toByteArray(), "AB".toByteArray()), mutateBorrowed = true)
            val c = coordinator({ engine }); val stream = ConcurrentLinkedQueue<String>()
            val owner = c.subscribe { _, text -> if (text != null) stream.add(text) }
            val events = ConcurrentLinkedQueue<SummaryEvent>()
            try {
                webMain { accepted(c.summarize(owner, prompt(), source.access, { _, event -> events.add(event) })) }
                awaitFinished(events)
                val generated = finished(events).single().terminal as SummaryTerminal.Generated
                assertEquals("AB", generated.finalText); assertTrue(stream.isEmpty())
                assertFalse(generated.toString().contains("AB"))
                assertEquals(1, engine.closes.get())
                assertEquals("AB", generated.finalText)
            } finally { engine.release(); c.unsubscribe(owner); c.shutdownForTests() }
        }
    }

    @Test fun settledSummarySurvivesDifferentOwnerAcceptedWhileMainDeliveryIsQueued() {
        Source().use { source ->
            val a = Engine(listOf("A-final".toByteArray())); val b = Engine(holdGenerate = true)
            val factories = AtomicInteger(); val c = coordinator({ if (factories.incrementAndGet() == 1) a else b })
            val ownerA = c.subscribe { _, _ -> }; val ownerB = c.subscribe { _, _ -> }
            val events = ConcurrentLinkedQueue<SummaryEvent>()
            try {
                webMain {
                    accepted(c.summarize(ownerA, prompt(), source.access, { _, event -> events.add(event) }))
                    c.workerBarrierForTests()
                    assertFalse(c.snapshot().busy)
                    assertTrue(c.answer(ownerB, "B"))
                    assertTrue(b.generating.await(5, TimeUnit.SECONDS))
                    assertTrue(events.isEmpty())
                }
                awaitFinished(events)
                val retained = (finished(events).single().terminal as SummaryTerminal.Generated).finalText
                assertEquals("A-final", retained); assertTrue(c.snapshot().busy); assertEquals(0, b.cancellations.get())
                c.cancel(ownerB); b.release(); c.workerBarrierForTests()
                assertEquals("A-final", retained)
            } finally { a.release(); b.release(); c.unsubscribe(ownerA); c.unsubscribe(ownerB); c.shutdownForTests() }
        }
    }

    @Test fun pendingTicketCancelDoesNotTouchUnrelatedActiveJobAndCannotRepeat() {
        Source().use { source ->
            val a = Engine(); val b = Engine(holdGenerate = true); val count = AtomicInteger()
            val c = coordinator({ if (count.incrementAndGet() == 1) a else b })
            val ownerA = c.subscribe { _, _ -> }; val ownerB = c.subscribe { _, _ -> }
            val events = ConcurrentLinkedQueue<SummaryEvent>()
            try {
                webMain {
                    val ticket = accepted(c.summarize(ownerA, prompt(), source.access, { _, event -> events.add(event) }))
                    c.workerBarrierForTests()
                    assertTrue(c.answer(ownerB, "B")); assertTrue(b.generating.await(5, TimeUnit.SECONDS))
                    val before = c.snapshot()
                    assertFalse(c.cancelSummary(ownerB, ticket)); assertTrue(c.cancelSummary(ownerA, ticket))
                    assertFalse(c.cancelSummary(ownerA, ticket)); assertEquals(before, c.snapshot())
                    assertEquals(0, b.cancellations.get())
                }
                awaitFinished(events)
                assertSame(SummaryTerminal.Cancelled, finished(events).single().terminal)
                assertTrue(c.snapshot().busy); assertEquals(0, b.cancellations.get())
            } finally { a.release(); b.release(); c.unsubscribe(ownerA); c.unsubscribe(ownerB); c.shutdownForTests() }
        }
    }

    @Test fun sameOwnerAcceptedDeleteSuppressesPendingButRejectedBusyStartPreservesIt() {
        for (supersede in listOf(false, true)) Source().use { source ->
            val a = Engine(listOf("A".toByteArray())); val b = Engine(holdGenerate = true); val count = AtomicInteger()
            val c = coordinator({ if (count.incrementAndGet() == 1) a else b })
            val ownerA = c.subscribe { _, _ -> }; val ownerB = c.subscribe { _, _ -> }
            val events = ConcurrentLinkedQueue<SummaryEvent>()
            try {
                webMain {
                    accepted(c.summarize(ownerA, prompt(), source.access, { _, event -> events.add(event) }))
                    c.workerBarrierForTests()
                    if (supersede) { assertTrue(c.delete(ownerA)); c.workerBarrierForTests() }
                    else {
                        assertTrue(c.answer(ownerB, "B")); assertTrue(b.generating.await(5, TimeUnit.SECONDS))
                        assertFalse(c.delete(ownerA)); assertFalse(c.answer(ownerA, "Busy"))
                        assertFalse(c.install(ownerA, Uri.parse("content://synthetic/model")))
                    }
                }
                instrumentation.waitForIdleSync()
                if (supersede) assertTrue(events.isEmpty())
                else { awaitFinished(events); assertEquals("A", (finished(events).single().terminal as SummaryTerminal.Generated).finalText) }
            } finally { a.release(); b.release(); c.unsubscribe(ownerA); c.unsubscribe(ownerB); c.shutdownForTests() }
        }
    }

    @Test fun outputLimitProgressDoesNotSettleUntilCleanupAndCleanupUnknownHasPriority() {
        Source().use { source ->
            val engine = Engine(listOf(ByteArray(4097) { 65 }), holdClose = true, failClose = true)
            val inference = InferenceOwnership(); val c = coordinator({ engine }, inference = inference)
            val owner = c.subscribe { _, _ -> }; val events = ConcurrentLinkedQueue<SummaryEvent>()
            try {
                webMain { accepted(c.summarize(owner, prompt(), source.access, { _, event -> events.add(event) })) }
                assertTrue(engine.closing.await(5, TimeUnit.SECONDS))
                webEventually { events.any { it === SummaryEvent.WithdrawalRequested } }
                assertTrue(finished(events).isEmpty()); assertTrue(c.snapshot().busy); assertTrue(inference.snapshot.busy)
                engine.releaseClose.countDown(); awaitFinished(events)
                assertSame(SummaryTerminal.CleanupUnknown, finished(events).single().terminal)
                assertTrue(inference.snapshot.quarantined); assertFalse(c.snapshot().busy)
                assertEquals(1, events.count { it === SummaryEvent.WithdrawalRequested })
            } finally { engine.release(); c.unsubscribe(owner); c.shutdownForTests() }
        }
    }

    @Test fun deadlineProgressAndThrowingProgressListenerStillPermitOneSettledFinal() {
        Source().use { source ->
            val engine = Engine(holdGenerate = true); val c = coordinator({ engine }, deadline = 100)
            val owner = c.subscribe { _, _ -> }; val events = ConcurrentLinkedQueue<SummaryEvent>()
            val progress = CountDownLatch(1)
            try {
                webMain { accepted(c.summarize(owner, prompt(), source.access, { _, event ->
                    events.add(event)
                    if (event === SummaryEvent.WithdrawalRequested) { progress.countDown(); throw IllegalStateException("Synthetic progress failure") }
                })) }
                assertTrue(engine.generating.await(5, TimeUnit.SECONDS)); assertTrue(progress.await(5, TimeUnit.SECONDS))
                assertTrue(c.snapshot().busy); assertTrue(finished(events).isEmpty())
                engine.releaseGenerate.countDown(); awaitFinished(events)
                assertSame(SummaryTerminal.Cancelled, finished(events).single().terminal)
            } finally { engine.release(); c.unsubscribe(owner); c.shutdownForTests() }
        }
    }

    @Test fun rejectedAdmissionsNeverInvokeListenerOrFactoryAndAccessIsMonotonic() {
        Source().use { source ->
            val factories = AtomicInteger(); val c = coordinator({ factories.incrementAndGet(); Engine() })
            val events = AtomicInteger(); val owner = c.subscribe { _, _ -> }
            try {
                webMain {
                    val noOwner = c.summarize(Long.MAX_VALUE, prompt(), source.access, { _, _ -> events.incrementAndGet() }) as SummaryAdmission.Rejected
                    assertSame(SummaryRejection.NO_OWNER, noOwner.reason)
                    source.access.revoke(); assertFalse(source.access.allowed())
                    val denied = c.summarize(owner, prompt(), source.access, { _, _ -> events.incrementAndGet() }) as SummaryAdmission.Rejected
                    assertSame(SummaryRejection.ACCESS_LOST, denied.reason)
                }
                assertEquals(0, events.get()); assertEquals(0, factories.get())
            } finally { c.unsubscribe(owner); c.shutdownForTests() }
        }
    }
}
