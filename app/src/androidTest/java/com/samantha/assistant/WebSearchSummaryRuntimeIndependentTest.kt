package com.samantha.assistant

import android.app.Application
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.InferenceOwnership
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
    private class Engine(private val block: Boolean, private val text: String, private val result: Int = 0, val holdClose: Boolean = false, val failClose: Boolean = false, val loadFails: Boolean = false, val generateThrows: Boolean = false) : LocalLlmCoordinator.Engine {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val cancelled = AtomicInteger()
        val closes = AtomicInteger()
        val closing = CountDownLatch(1); val releaseClose = CountDownLatch(1)
        val borrowed = text.toByteArray(Charsets.UTF_8)
        override fun create() = 92L
        override fun load(handle: Long, path: String) = !loadFails
        override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
            entered.countDown()
            if (block) check(release.await(5, TimeUnit.SECONDS))
            if (generateThrows) throw IllegalStateException("Synthetic engine failure")
            callback(borrowed)
            return result
        }
        override fun cancel(handle: Long) { cancelled.incrementAndGet() }
        override fun close(handle: Long) { closes.incrementAndGet(); closing.countDown(); if (holdClose) check(releaseClose.await(5, TimeUnit.SECONDS)); if (failClose) throw IllegalStateException("Synthetic close failure") }
    }
    private fun exercise(cancelPending: Boolean, nativeCode: Int = 0, oversized: Boolean = false, revokeAccess: Boolean = false, supersede: String? = null, cancelPhase: String? = null, failClose: Boolean = false, loadFails: Boolean = false, generateThrows: Boolean = false, epochMode: String? = null, callbackMode: String? = null) {
        val item = checkNotNull(WebSearchResult.validate("Зал", "https://example.com/", "Открыт в среду."))
        val settled = CountDownLatch(1); val results = CountDownLatch(1)
        val search = webMain { WebSearchCoordinator(WebSearchTestStore(), SearchTransport { _, _, _, _ -> Core.Outcome.Success(listOf(item), 0) }) }
        val session = webMain { search.attach { if (!it.busy) settled.countDown(); if (!it.busy && it.state is Core.State.Results) results.countDown() } }
        val directory = File(context.noBackupFilesDir, "independent-summary-92-${UUID.randomUUID()}")
        val a = Engine(cancelPhase == "active", if (oversized) "x".repeat(4097) else literal, nativeCode, holdClose = cancelPhase == "cleanup", failClose = failClose, loadFails = loadFails, generateThrows = generateThrows); val b = Engine(true, "Другой ответ")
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
            val factories = AtomicInteger(); val inference = InferenceOwnership()
            val coordinator = LocalLlmCoordinator(context.applicationContext as Application, store, { if (factories.getAndIncrement() == 0) a else b }, source = { bytes.inputStream() to 3L }, inference = inference)
            llm = coordinator
            val ownerA = coordinator.subscribe { _, _ -> }; val ownerB = coordinator.subscribe { _, _ -> }
            val prompt = (WebSearchSummaryPolicy.prepare(checkNotNull(WebSearchQuery.validate("Когда открыт зал?")),
                listOf(SummarySourceData(1, "Зал", "Открыт в среду."))) as WebSearchSummaryPreparation.Prepared).prompt
            val finished = CountDownLatch(1); val terminals = mutableListOf<SummaryTerminal>(); val events = mutableListOf<SummaryEvent>(); var ticket: SummaryTicket? = null
            webMain {
                val admitted = coordinator.summarize(ownerA, prompt, access, { actualTicket, event ->
                    assertSame(ticket, actualTicket)
                    events.add(event)
                    if (event is SummaryEvent.Finished) {
                        terminals.add(event.terminal)
                        if (callbackMode == "reentry") {
                            assertFalse(coordinator.snapshot().busy)
                            assertEquals(1, a.closes.get())
                            assertTrue(coordinator.answer(ownerB, "Явное новое действие listener"))
                        }
                        finished.countDown()
                        if (callbackMode == "throw") throw IllegalStateException("Synthetic final listener failure")
                    }
                }) as SummaryAdmission.Accepted
                ticket = admitted.ticket
                // Main remains in this original callback; queued delivery cannot run yet.
                if (cancelPhase != null) {
                    assertTrue((if (cancelPhase == "active") a.entered else a.closing).await(5, TimeUnit.SECONDS))
                    assertFalse(coordinator.cancelSummary(ownerB, admitted.ticket))
                    assertTrue(coordinator.cancelSummary(ownerA, admitted.ticket))
                    assertFalse(coordinator.cancelSummary(ownerA, admitted.ticket))
                    assertTrue(coordinator.snapshot().busy)
                    assertTrue(inference.snapshot.busy)
                    a.release.countDown(); a.releaseClose.countDown()
                }
                coordinator.workerBarrierForTests()
                assertFalse(coordinator.snapshot().busy)
                assertEquals(1, a.closes.get())
                a.borrowed.fill(0) // Borrowed callback input must not be the retained owned bytes.
                if (revokeAccess) access.revoke()
                when (epochMode) {
                    "owner" -> coordinator.cancel(ownerA)
                    "global" -> coordinator.cancel()
                    "unsubscribe" -> coordinator.unsubscribe(ownerA)
                    "foreign" -> coordinator.unsubscribe(coordinator.subscribe { _, _ -> })
                }
                if (failClose || callbackMode == "reentry") return@webMain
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
                val expectedRejection = when {
                    epochMode == "unsubscribe" -> SummaryRejection.NO_OWNER
                    !access.allowed() -> SummaryRejection.ACCESS_LOST
                    else -> SummaryRejection.ADMISSION_DENIED
                }
                assertEquals(expectedRejection, (rejected as SummaryAdmission.Rejected).reason)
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
            if (failClose) {
                assertTrue(finished.await(5, TimeUnit.SECONDS))
                webMain { assertSame(SummaryTerminal.CleanupUnknown, terminals.single()); assertFalse(coordinator.snapshot().busy); assertTrue(inference.snapshot.quarantined) }
                return
            }
            if (supersede != null || epochMode == "unsubscribe") {
                if (supersede != "install") assertTrue(b.entered.await(5, TimeUnit.SECONDS))
                if (epochMode == "unsubscribe") assertEquals("Rejected summary must not create another engine", 2, factories.get())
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
                    epochMode == "owner" || epochMode == "global" -> SummaryTerminal.Withdrawn
                    revokeAccess -> SummaryTerminal.Withdrawn
                    cancelPending || cancelPhase != null || nativeCode == 2 -> SummaryTerminal.Cancelled
                    nativeCode == 1 -> SummaryTerminal.GenerationLimit
                    nativeCode == 3 -> SummaryTerminal.ResourceLimit
                    nativeCode == 4 || loadFails || generateThrows -> SummaryTerminal.EngineFailure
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
            if (!cancelPending && !oversized && !revokeAccess && nativeCode == 0 && cancelPhase == null && !loadFails && !generateThrows && epochMode != "owner" && epochMode != "global") assertEquals(literal, retained)
            assertEquals(1, a.closes.get()); assertEquals(1, b.closes.get())
        } catch (failure: Throwable) { primary = failure; throw failure }
        finally {
            var cleanupFailure: Throwable? = null
            var shutdownSucceeded = false
            for (cleanup in listOf<() -> Unit>(
                { a.release.countDown(); a.releaseClose.countDown(); b.release.countDown(); b.releaseClose.countDown() },
                { llm?.shutdownForTests(); shutdownSucceeded = true },
                { webMain { search.detach(session) } },
                {
                    check(shutdownSucceeded) { "Owned synthetic model directory retained because coordinator shutdown did not complete" }
                    check(!directory.exists() || directory.deleteRecursively())
                },
            )) try { cleanup() } catch (failure: Throwable) {
                if (primary != null) { if (primary !== failure) primary.addSuppressed(failure) }
                else if (cleanupFailure == null) cleanupFailure = failure
                else if (cleanupFailure !== failure) cleanupFailure!!.addSuppressed(failure)
            }
            if (primary == null) cleanupFailure?.let { throw it }
        }
    }
    @Test fun finalListenerExceptionDoesNotRetryAndExplicitReentryStartsOnlyAfterRelease() {
        exercise(false, callbackMode = "throw")
        exercise(false, callbackMode = "reentry")
    }
    @Test fun activeAndCleanupPendingCancellationAreMatchedAndRemainPhysicallyBusy() {
        exercise(false, cancelPhase = "active")
        exercise(false, cancelPhase = "cleanup")
    }
    @Test fun oldEpochCancellationUnsubscribeAndForeignUnsubscribePreserveTheirScopes() {
        for (mode in listOf("owner", "global", "unsubscribe", "foreign")) exercise(false, epochMode = mode)
    }
    @Test fun cleanupUnknownDominatesFullOverlapAndLoadExceptionsRemainTyped() {
        exercise(false, nativeCode = 4, oversized = true, revokeAccess = true, failClose = true, epochMode = "owner")
        exercise(false, loadFails = true)
        exercise(false, generateThrows = true)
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
