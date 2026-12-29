package com.samantha.assistant

import android.app.Application
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.WebSearchController as Core
import com.samantha.core.WebSearchQuery
import com.samantha.core.WebSearchResult
import com.samantha.core.WebSearchSummaryPolicy
import com.samantha.core.WebSearchSummaryPreparation
import com.samantha.core.SummarySourceData
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** P05/P06/P07: real issued lease, existing worker barrier and held main delivery. */
@RunWith(AndroidJUnit4::class)
class WebSearchSummaryRuntimeIndependentTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val literal = "{\"status\":\"READY\",\"claims\":[{\"text\":\"Зал открыт в среду.\",\"sources\":[1]}]}"
    private class Engine(private val block: Boolean, private val text: String, private val result: Int = 0) : LocalLlmCoordinator.Engine {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val cancelled = AtomicInteger()
        val closes = AtomicInteger()
        val borrowed = text.toByteArray(Charsets.UTF_8)
        override fun create() = 92L
        override fun load(handle: Long, path: String) = true
        override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
            entered.countDown()
            if (block) check(release.await(5, TimeUnit.SECONDS))
            callback(borrowed)
            return result
        }
        override fun cancel(handle: Long) { cancelled.incrementAndGet() }
        override fun close(handle: Long) { closes.incrementAndGet() }
    }
    private fun exercise(cancelPending: Boolean, nativeCode: Int = 0, oversized: Boolean = false, revokeAccess: Boolean = false, supersede: String? = null) {
        val item = checkNotNull(WebSearchResult.validate("Зал", "https://example.com/", "Открыт в среду."))
        val settled = CountDownLatch(1); val results = CountDownLatch(1)
        val search = webMain { WebSearchCoordinator(WebSearchTestStore(), SearchTransport { _, _, _, _ -> Core.Outcome.Success(listOf(item), 0) }) }
        val session = webMain { search.attach { if (!it.busy) settled.countDown(); if (!it.busy && it.state is Core.State.Results) results.countDown() } }
        val directory = File(context.noBackupFilesDir, "independent-summary-92-${UUID.randomUUID()}")
        val a = Engine(false, if (oversized) "x".repeat(4097) else literal, nativeCode); val b = Engine(true, "Другой ответ")
        var llm: LocalLlmCoordinator? = null
        var primary: Throwable? = null
        try {
            assertTrue(settled.await(5, TimeUnit.SECONDS))
            webMain { search.edit(session, "Синтетический запрос"); search.review(session); search.confirm(session) }
            assertTrue(results.await(5, TimeUnit.SECONDS))
            val access = webMain { SummaryAccess.issueForBinding(checkNotNull(search.registerSourceAuthority(session, item) {})) }
            val bytes = byteArrayOf(1, 2, 3)
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            val store = LocalModelStore(directory, LocalModelStore.Spec(3, digest))
            store.install(bytes.inputStream(), null) { false }
            val factories = AtomicInteger()
            val coordinator = LocalLlmCoordinator(context.applicationContext as Application, store, { if (factories.getAndIncrement() == 0) a else b }, source = { bytes.inputStream() to 3L })
            llm = coordinator
            val ownerA = coordinator.subscribe { _, _ -> }; val ownerB = coordinator.subscribe { _, _ -> }
            val prompt = (WebSearchSummaryPolicy.prepare(checkNotNull(WebSearchQuery.validate("Когда открыт зал?")),
                listOf(SummarySourceData(1, "Зал", "Открыт в среду."))) as WebSearchSummaryPreparation.Prepared).prompt
            val finished = CountDownLatch(1); val terminals = mutableListOf<SummaryTerminal>(); val events = mutableListOf<SummaryEvent>(); var ticket: SummaryTicket? = null
            webMain {
                val admitted = coordinator.summarize(ownerA, prompt, access, { actualTicket, event ->
                    assertSame(ticket, actualTicket)
                    events.add(event)
                    if (event is SummaryEvent.Finished) { terminals.add(event.terminal); finished.countDown() }
                }) as SummaryAdmission.Accepted
                ticket = admitted.ticket
                // Main remains in this original callback; queued delivery cannot run yet.
                coordinator.workerBarrierForTests()
                assertFalse(coordinator.snapshot().busy)
                assertEquals(1, a.closes.get())
                a.borrowed.fill(0) // Borrowed callback input must not be the retained owned bytes.
                if (revokeAccess) access.revoke()
                if (supersede != null) {
                    when (supersede) {
                        "answer" -> assertTrue(coordinator.answer(ownerA, "Новый вопрос"))
                        "install" -> assertTrue(coordinator.install(ownerA, Uri.parse("content://synthetic/model")))
                        "summary" -> assertTrue(coordinator.summarize(ownerA, prompt, access, { _, _ -> }) is SummaryAdmission.Accepted)
                        else -> error("Unknown fixture case")
                    }
                    assertFalse(coordinator.cancelSummary(ownerA, admitted.ticket))
                    return@webMain
                }
                assertTrue(coordinator.answer(ownerB, "Другой вопрос"))
                var rejectedCallbacks = 0
                val rejected = coordinator.summarize(ownerA, prompt, access, { _, _ -> rejectedCallbacks++ })
                if (access.allowed()) assertEquals(SummaryRejection.ADMISSION_DENIED, (rejected as SummaryAdmission.Rejected).reason)
                else assertEquals(SummaryRejection.ACCESS_LOST, (rejected as SummaryAdmission.Rejected).reason)
                assertEquals(0, rejectedCallbacks)
                assertTrue(coordinator.snapshot().busy)
                if (cancelPending) {
                    assertFalse(coordinator.cancelSummary(ownerB, admitted.ticket))
                    assertTrue(coordinator.cancelSummary(ownerA, admitted.ticket))
                    assertFalse(coordinator.cancelSummary(ownerA, admitted.ticket))
                    assertEquals(0, b.cancelled.get())
                    assertTrue(coordinator.snapshot().busy)
                }
            }
            if (supersede != null) {
                if (supersede != "install") assertTrue(b.entered.await(5, TimeUnit.SECONDS))
                b.release.countDown(); coordinator.workerBarrierForTests()
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                webMain { assertTrue("Accepted same-owner job must suppress A", terminals.isEmpty()) }
                return
            }
            assertTrue(b.entered.await(5, TimeUnit.SECONDS))
            assertEquals("Rejected summary must not create another engine", 2, factories.get())
            assertTrue(finished.await(5, TimeUnit.SECONDS))
            webMain {
                assertEquals(1, terminals.size)
                assertEquals(0, b.cancelled.get())
                assertTrue(coordinator.snapshot().busy)
                val expected: SummaryTerminal? = when {
                    oversized -> SummaryTerminal.OutputLimit
                    revokeAccess -> SummaryTerminal.Withdrawn
                    cancelPending || nativeCode == 2 -> SummaryTerminal.Cancelled
                    nativeCode == 1 -> SummaryTerminal.GenerationLimit
                    nativeCode == 3 -> SummaryTerminal.ResourceLimit
                    nativeCode == 4 -> SummaryTerminal.EngineFailure
                    else -> null
                }
                if (expected != null) assertSame(expected, terminals.single())
                else assertEquals(literal, (terminals.single() as SummaryTerminal.Generated).finalText)
                if (cancelPending && !oversized) assertEquals("Settled Finished queued before cancel progress must suppress late progress", 1, events.size)
                assertFalse("Delivered ticket cannot be cancelled", coordinator.cancelSummary(ownerA, checkNotNull(ticket)))
            }
            val retained = webMain { (terminals.single() as? SummaryTerminal.Generated)?.finalText }
            b.release.countDown(); coordinator.workerBarrierForTests()
            webMain { coordinator.unsubscribe(ownerA); coordinator.unsubscribe(ownerB) }
            if (!cancelPending && !oversized && !revokeAccess && nativeCode == 0) assertEquals(literal, retained)
            assertEquals(1, a.closes.get()); assertEquals(1, b.closes.get())
        } catch (failure: Throwable) { primary = failure; throw failure }
        finally {
            var cleanupFailure: Throwable? = null
            for (cleanup in listOf<() -> Unit>(
                { a.release.countDown(); b.release.countDown() },
                { llm?.shutdownForTests() },
                { webMain { search.detach(session) } },
                { check(!directory.exists() || directory.deleteRecursively()) },
            )) try { cleanup() } catch (failure: Throwable) {
                if (primary != null) { if (primary !== failure) primary.addSuppressed(failure) }
                else if (cleanupFailure == null) cleanupFailure = failure
                else if (cleanupFailure !== failure) cleanupFailure!!.addSuppressed(failure)
            }
            if (primary == null) cleanupFailure?.let { throw it }
        }
    }
    @Test fun everyAcceptedSameOwnerJobKindSuppressesPendingSummary() {
        for (kind in listOf("answer", "install", "summary")) exercise(false, supersede = kind)
    }
    @Test fun ownNativeTerminalMappingAndRequestLocalPriorityRemainIndependentOfOwnerB() {
        for (code in 0..4) exercise(false, nativeCode = code)
        exercise(false, nativeCode = 4, oversized = true, revokeAccess = true)
        exercise(true, nativeCode = 4, revokeAccess = true)
        exercise(true, nativeCode = 4)
    }
    @Test fun settledOwnerADeliversDespiteOtherOwnerBActiveAndRetainedStringRemainsExact() = exercise(false)
    @Test fun matchedPendingCancellationDoesNotCancelOtherOwnerOrReleaseItsPhysicalLease() = exercise(true)
}
