package com.samantha.core

import java.io.IOException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class MemoryCommandSessionTest {
    private class Storage : MemoryStorage {
        var notes = emptyList<MemoryNote>()
        var reads = 0
        var writes = 0
        var beforeRead: (() -> Unit)? = null
        var onWrite: ((List<MemoryNote>) -> Unit)? = null

        override fun read(): List<MemoryNote> {
            reads++
            beforeRead?.invoke()
            return notes.toList()
        }

        override fun write(notes: List<MemoryNote>) {
            writes++
            val action = onWrite
            if (action == null) this.notes = notes.toList() else action(notes)
        }
    }

    private val id = "00000000-0000-0000-0000-000000abcdef"
    private val time = 1700000000000L

    private fun session(text: String, storage: Storage = Storage(), id: String = this.id, time: Long = this.time) =
        MemoryCommandSession(text, MemoryRepository(storage, Any()), { id }, { time })

    private fun note(number: Int, text: String, timestamp: Long = number.toLong()) =
        MemoryNote(UUID(0, number.toLong()).toString(), timestamp, text)

    @Test
    fun reviewAndQueueHaveNoIoAndConfirmationCreatesOneFixedNote() {
        val storage = Storage()
        var ids = 0
        var clocks = 0
        val controller = MemoryCommandSession("  Запомни: Ключи В  синей сумке!  ", MemoryRepository(storage, Any()),
            { ids++; id }, { clocks++; time })
        assertEquals(CommandIntent.SaveNote("Ключи В  синей сумке!"), controller.intent)
        assertEquals(MemoryCommandSnapshot(MemoryCommandPhase.REVIEW, null), controller.snapshot)
        assertEquals(1, ids)
        assertEquals(1, clocks)
        assertEquals(0, storage.reads)
        assertEquals(0, storage.writes)
        assertFalse(controller.canPresent())
        assertNull(controller.run { fail("An unconfirmed command must not check authorization"); true })
        assertTrue(controller.request())
        assertFalse(controller.request())
        assertEquals(MemoryCommandPhase.QUEUED, controller.snapshot.phase)
        assertEquals(0, storage.reads)
        assertEquals(0, storage.writes)
        assertEquals(MemoryCommandResult.Saved, controller.run { true })
        assertEquals(listOf(MemoryNote(id, time, "Ключи В  синей сумке!")), storage.notes)
        assertEquals(1, storage.writes)
        assertEquals(2, storage.reads)
        assertEquals(1, ids)
        assertEquals(1, clocks)
        assertEquals(MemoryCommandSnapshot(MemoryCommandPhase.SAVED, null), controller.snapshot)
        assertTrue(controller.canPresent())
        assertFalse(controller.request())
        assertNull(controller.run { fail("A repeated run must not check authorization"); true })
        assertEquals(1, storage.writes)
        assertEquals(2, storage.reads)
    }

    @Test
    fun unsupportedAndStopNeverAccessRepositoryOrCreateNoteIdentity() {
        val cases = listOf(
            "Стоп" to MemoryCommandPhase.CANCELLED,
            "Найди в интернете ключи" to MemoryCommandPhase.UNSUPPORTED,
            "Неизвестный текст" to MemoryCommandPhase.UNSUPPORTED,
            "Запомни" to MemoryCommandPhase.UNSUPPORTED,
            "" to MemoryCommandPhase.UNSUPPORTED,
        )
        cases.forEach { (text, expected) ->
            val storage = Storage()
            val controller = MemoryCommandSession(text, MemoryRepository(storage, Any()),
                { fail("No note ID may be created"); id }, { fail("No timestamp may be created"); time })
            assertEquals(expected, controller.snapshot.phase)
            assertFalse(controller.request())
            assertNull(controller.run { fail("Unsupported commands do not execute"); true })
            assertFalse(controller.canPresent())
            assertEquals(0, storage.reads)
            assertEquals(0, storage.writes)
        }
    }

    @Test
    fun onlyFinalTextIsParsedEvenWhenAnExternalIntentWouldGrantAnotherAction() {
        val forged = DictationProposal("Найди в интернете ключи", CommandIntent.SaveNote("ключи"), StopCause.MANUAL)
        val storage = Storage()
        val controller = session(forged.text, storage)
        assertEquals(CommandIntent.SearchWeb("ключи"), controller.intent)
        assertFalse(controller.request())
        assertEquals(0, storage.reads)
        assertEquals(0, storage.writes)
    }

    @Test
    fun cancellingBeforeQueueOrBeforeWorkerStartForbidsAllRepositoryIo() {
        listOf(false, true).forEach { queued ->
            val storage = Storage()
            val controller = session("Запомни ключи", storage)
            if (queued) assertTrue(controller.request())
            controller.cancel()
            controller.cancel()
            assertFalse(controller.request())
            assertNull(controller.run { fail("Cancelled work must not check authorization"); true })
            assertEquals(MemoryCommandPhase.CANCELLED, controller.snapshot.phase)
            assertFalse(controller.canPresent())
            assertEquals(0, storage.reads)
            assertEquals(0, storage.writes)
        }
    }

    @Test
    fun deniedOrThrowingAuthorizationCancelsWithoutRepositoryIo() {
        listOf<() -> Boolean>({ false }, { throw IllegalStateException("Authorization unavailable") }).forEach { gate ->
            val storage = Storage()
            val controller = session("Запомни ключи", storage)
            controller.request()
            assertNull(controller.run(gate))
            assertEquals(MemoryCommandSnapshot(MemoryCommandPhase.CANCELLED, null), controller.snapshot)
            assertFalse(controller.canPresent())
            assertFalse(controller.request())
            assertEquals(0, storage.reads)
            assertEquals(0, storage.writes)
        }
    }

    @Test
    fun authorizationIsCheckedAtWorkerStartAndMayReentrantlyCancelTheProposal() {
        val storage = Storage()
        val controller = session("Запомни ключи", storage)
        var allowed = true
        controller.request()
        allowed = false
        assertNull(controller.run { allowed })
        assertEquals(0, storage.reads)
        val cancelledInsideGate = session("Запомни ключи", storage)
        cancelledInsideGate.request()
        assertNull(cancelledInsideGate.run { cancelledInsideGate.cancel(); true })
        assertEquals(MemoryCommandPhase.CANCELLED, cancelledInsideGate.snapshot.phase)
        assertEquals(0, storage.reads)
        assertEquals(0, storage.writes)
    }

    @Test
    fun oneRunClaimsAuthorizationBeforeAnyConcurrentDuplicateCanEnterIt() {
        val storage = Storage()
        val controller = session("Запомни ключи", storage)
        controller.request()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val checks = AtomicInteger()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val task = executor.submit<MemoryCommandResult?> {
                controller.run {
                    checks.incrementAndGet()
                    entered.countDown()
                    assertTrue(release.await(10, TimeUnit.SECONDS))
                    true
                }
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertNull(controller.run { checks.incrementAndGet(); true })
            assertEquals(1, checks.get())
            controller.cancel()
            assertEquals(MemoryCommandPhase.CANCELLED, controller.snapshot.phase)
            release.countDown()
            assertNull(task.get(5, TimeUnit.SECONDS))
            assertEquals(0, storage.reads)
            assertEquals(0, storage.writes)
        } finally {
            release.countDown()
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun cancelDoesNotWaitForRunningWriteAndLateSuccessCannotRestoreUi() {
        val storage = Storage()
        val controller = session("Запомни ключи", storage)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        storage.onWrite = { notes ->
            entered.countDown()
            assertTrue(release.await(10, TimeUnit.SECONDS))
            storage.notes = notes
        }
        controller.request()
        val executor = Executors.newFixedThreadPool(2)
        try {
            val work = executor.submit<MemoryCommandResult?> { controller.run { true } }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertEquals(MemoryCommandPhase.RUNNING, controller.snapshot.phase)
            assertFalse(controller.canPresent())
            assertFalse(controller.request())
            assertNull(controller.run { true })
            executor.submit { controller.cancel() }.get(5, TimeUnit.SECONDS)
            assertEquals(MemoryCommandPhase.CANCELLED, controller.snapshot.phase)
            assertFalse(work.isDone)
            assertEquals(1L, release.count)
            release.countDown()
            assertNull(work.get(5, TimeUnit.SECONDS))
            assertEquals(listOf(MemoryNote(id, time, "ключи")), storage.notes)
            assertEquals(1, storage.writes)
            assertEquals(MemoryCommandPhase.CANCELLED, controller.snapshot.phase)
            assertFalse(controller.canPresent())
        } finally {
            release.countDown()
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun cancellationAfterEverySettledOutcomeIsIrreversible() {
        val saved = session("Запомни ключи")
        val found = session("Моя память")
        val failedStorage = Storage().apply { beforeRead = { throw IOException("Read unavailable") } }
        val failed = session("Моя память", failedStorage)
        val unknownStorage = Storage().apply { onWrite = { throw IOException("Write unacknowledged") } }
        val unknown = session("Запомни ключи", unknownStorage)
        listOf(saved, found, failed, unknown).forEach { controller ->
            assertTrue(controller.request())
            assertNotNull(controller.run { true })
            assertTrue(controller.canPresent())
            controller.cancel()
            assertFalse(controller.canPresent())
            assertFalse(controller.request())
            assertNull(controller.run { true })
            assertEquals(MemoryCommandSnapshot(MemoryCommandPhase.CANCELLED, null), controller.snapshot)
        }
    }

    @Test
    fun unknownCommittedWriteIsConfirmedByOneReadWithoutAnotherWrite() {
        val storage = Storage().apply {
            onWrite = { notes -> this.notes = notes; throw IOException("Write acknowledgement lost") }
        }
        val controller = session("Запомни ключи", storage)
        controller.request()
        assertEquals(MemoryCommandResult.Saved, controller.run { true })
        assertEquals(MemoryCommandPhase.SAVED, controller.snapshot.phase)
        assertEquals(2, storage.reads)
        assertEquals(1, storage.writes)
        assertEquals(listOf(MemoryNote(id, time, "ключи")), storage.notes)
        assertFalse(controller.request())
        assertNull(controller.run { true })
        assertEquals(2, storage.reads)
        assertEquals(1, storage.writes)
    }

    @Test
    fun unknownWithoutCommitRemainsUnknownAndNeverRepeatsSave() {
        val storage = Storage().apply { onWrite = { throw IOException("No commit confirmed") } }
        val controller = session("Запомни ключи", storage)
        controller.request()
        assertEquals(MemoryCommandResult.Unknown, controller.run { true })
        assertEquals(MemoryCommandSnapshot(MemoryCommandPhase.UNKNOWN, MemoryError.UNKNOWN), controller.snapshot)
        assertTrue(controller.canPresent())
        assertTrue(storage.notes.isEmpty())
        assertEquals(2, storage.reads)
        assertEquals(1, storage.writes)
        assertFalse(controller.request())
        assertNull(controller.run { true })
        assertEquals(2, storage.reads)
        assertEquals(1, storage.writes)
    }

    @Test
    fun unknownWithUnreadableAcknowledgementAndReconciliationKeepsUnknown() {
        val storage = Storage().apply {
            onWrite = { notes ->
                this.notes = notes
                beforeRead = { throw IOException("Read unavailable") }
            }
        }
        val controller = session("Запомни ключи", storage)
        controller.request()
        assertEquals(MemoryCommandResult.Unknown, controller.run { true })
        assertEquals(MemoryCommandPhase.UNKNOWN, controller.snapshot.phase)
        assertEquals(3, storage.reads)
        assertEquals(1, storage.writes)
    }

    @Test
    fun reconciliationRequiresExactFixedIdTimeAndText() {
        val variants: List<(MemoryNote) -> MemoryNote> = listOf(
            { it.copy(id = it.id.uppercase(Locale.ROOT)) },
            { it.copy(createdAtEpochMillis = it.createdAtEpochMillis + 1) },
            { it.copy(text = "другой текст") },
            { it.copy(id = UUID(0, 123).toString()) },
        )
        variants.forEach { change ->
            val storage = Storage().apply { onWrite = { notes -> this.notes = notes.map(change) } }
            val controller = session("Запомни ключи", storage)
            controller.request()
            assertEquals(MemoryCommandResult.Unknown, controller.run { true })
            assertEquals(MemoryCommandPhase.UNKNOWN, controller.snapshot.phase)
            assertEquals(3, storage.reads)
            assertEquals(1, storage.writes)
        }
    }

    @Test
    fun reconciliationChecksRequestedNoteRatherThanWholeSnapshotOrder() {
        val storage = Storage().apply {
            notes = listOf(note(1, "другая заметка"))
            onWrite = { notes -> this.notes = notes.reversed() }
        }
        val controller = session("Запомни ключи", storage)
        controller.request()
        assertEquals(MemoryCommandResult.Saved, controller.run { true })
        assertEquals(3, storage.reads)
        assertEquals(1, storage.writes)
        assertTrue(storage.notes.contains(MemoryNote(id, time, "ключи")))
    }

    @Test
    fun knownPreWriteFailuresAreNotRetriedOrReconciled() {
        val storageFailure = Storage().apply { beforeRead = { throw IOException("Read unavailable") } }
        val full = Storage().apply { notes = List(100) { note(it + 1, "заметка") } }
        val conflict = Storage().apply { notes = listOf(MemoryNote(id, time, "другой текст")) }
        val cases = listOf(
            Triple(storageFailure, session("Запомни ключи", storageFailure), MemoryError.STORAGE),
            Triple(full, session("Запомни ключи", full), MemoryError.LIMIT),
            Triple(conflict, session("Запомни ключи", conflict), MemoryError.CONFLICT),
        )
        cases.forEach { (storage, controller, expected) ->
            controller.request()
            assertEquals(MemoryCommandResult.Failure(expected), controller.run { true })
            assertEquals(MemoryCommandSnapshot(MemoryCommandPhase.FAILED, expected), controller.snapshot)
            assertTrue(controller.canPresent())
            assertEquals(1, storage.reads)
            assertEquals(0, storage.writes)
            assertFalse(controller.request())
        }
        val invalid = Storage()
        val badMetadata = session("Запомни ключи", invalid, id = "invalid", time = -1)
        badMetadata.request()
        assertEquals(MemoryCommandResult.Failure(MemoryError.INVALID_TEXT), badMetadata.run { true })
        assertEquals(0, invalid.reads)
        assertEquals(0, invalid.writes)
    }

    @Test
    fun searchReadsOnlyAfterConfirmationAndReturnsLiteralOrderedMatches() {
        val newest = note(1, "КЛЮЧИ в сумке", 3)
        val older = note(2, "Запасные ключи дома", 2)
        val unrelated = note(3, "Купить молоко", 1)
        val storage = Storage().apply { notes = listOf(older, unrelated, newest) }
        val controller = MemoryCommandSession("Моя память: КлЮчИ", MemoryRepository(storage, Any()),
            { fail("Search cannot allocate a note ID"); id }, { fail("Search cannot allocate a timestamp"); time })
        assertEquals(0, storage.reads)
        assertEquals(0, storage.writes)
        controller.request()
        assertEquals(0, storage.reads)
        val result = controller.run { true }
        assertEquals(MemoryCommandResult.Results(listOf(newest, older)), result)
        assertEquals(MemoryCommandSnapshot(MemoryCommandPhase.RESULTS, null), controller.snapshot)
        assertEquals(listOf(older, unrelated, newest), storage.notes)
        assertEquals(1, storage.reads)
        assertEquals(0, storage.writes)
        assertNull(controller.run { true })
        assertEquals(1, storage.reads)
    }

    @Test
    fun emptyMemoryQueryReturnsAllAndNoMatchReturnsAnEmptySuccessfulResult() {
        val newest = note(1, "Ключи", 3)
        val oldest = note(2, "Молоко", 1)
        listOf("Моя память" to listOf(newest, oldest), "Моя память нигде" to emptyList()).forEach { (text, expected) ->
            val storage = Storage().apply { notes = listOf(oldest, newest) }
            val controller = session(text, storage)
            controller.request()
            assertEquals(MemoryCommandResult.Results(expected), controller.run { true })
            assertEquals(MemoryCommandPhase.RESULTS, controller.snapshot.phase)
            assertTrue(controller.canPresent())
            assertEquals(1, storage.reads)
            assertEquals(0, storage.writes)
        }
    }

    @Test
    fun searchErrorIsFailedAndHasNoWriteOrAutomaticRetry() {
        val storage = Storage().apply { beforeRead = { throw IOException("Read unavailable") } }
        val controller = session("Моя память ключи", storage)
        controller.request()
        assertEquals(MemoryCommandResult.Failure(MemoryError.STORAGE), controller.run { true })
        assertEquals(MemoryCommandSnapshot(MemoryCommandPhase.FAILED, MemoryError.STORAGE), controller.snapshot)
        assertEquals(1, storage.reads)
        assertEquals(0, storage.writes)
        assertFalse(controller.request())
        assertNull(controller.run { true })
        assertEquals(1, storage.reads)
    }

    @Test
    fun simultaneousConfirmationHasOneWinnerAndSimultaneousRunsHaveOneWrite() {
        val storage = Storage()
        val controller = session("Запомни ключи", storage)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(4)
        try {
            val claims = (1..16).map {
                executor.submit<Boolean> {
                    assertTrue(start.await(5, TimeUnit.SECONDS))
                    controller.request()
                }
            }
            start.countDown()
            assertEquals(1, claims.count { it.get(5, TimeUnit.SECONDS) })
            val runs = (1..16).map { executor.submit<MemoryCommandResult?> { controller.run { true } } }
            val results = runs.map { it.get(5, TimeUnit.SECONDS) }
            assertEquals(1, results.count { it == MemoryCommandResult.Saved })
            assertEquals(15, results.count { it == null })
            assertEquals(1, storage.writes)
            assertEquals(2, storage.reads)
        } finally {
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        }
    }
}
