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

class MemoryRepositoryTest {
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

    private fun note(number: Int = 1, time: Long = 1, text: String = "Ключи в ящике") =
        MemoryNote(UUID(0, number.toLong()).toString(), time, text)

    private fun expect(reason: MemoryError, action: () -> Unit) {
        val failure = assertThrows(MemoryException::class.java, action)
        assertEquals(reason, failure.reason)
    }

    @Test fun savesExactOriginalTextAndMetadataAcrossRepositories() {
        val store = Storage()
        val lock = Any()
        val original = note(text = "  Ключи в ЯЩИКЕ.\n🔑\t")
        MemoryRepository(store, lock).save(original)
        assertEquals(listOf(original), MemoryRepository(store, lock).all())
        assertEquals(1, store.writes)
        assertEquals(3, store.reads)
    }

    @Test fun searchesRussianSubstringsAndOrdersDeterministically() {
        val store = Storage()
        val repository = MemoryRepository(store, Any())
        val first = note(1, 2, "КЛЮЧИ дома")
        val second = note(2, 2, "Маленькие ключи в ящике")
        val oldest = note(3, 0, "ключи")
        repository.save(oldest)
        repository.save(second)
        repository.save(first)
        assertEquals(listOf(first, second, oldest), repository.search(" КлЮчИ "))
        assertEquals(listOf(second), repository.search("ЯЩИК"))
        assertEquals(emptyList<MemoryNote>(), repository.search("нет совпадений"))
        assertEquals(repository.all(), repository.search(" \t\n"))
        assertEquals(repository.all(), repository.search(""))
    }

    @Test fun searchDoesNotDependOnDeviceLocale() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            val store = Storage()
            val repository = MemoryRepository(store, Any())
            val original = note(text = "TITLE")
            repository.save(original)
            assertEquals(listOf(original), repository.search("title"))
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test fun validatesTextAndMetadataBeforeTouchingStorage() {
        val store = Storage()
        val repository = MemoryRepository(store, Any())
        listOf("", " \t\n", "\u2003", "x".repeat(4001)).forEach { text ->
            expect(MemoryError.INVALID_TEXT) { repository.save(note(text = text)) }
        }
        expect(MemoryError.INVALID_TEXT) { repository.save(note().copy(id = "1-1-1-1-1")) }
        expect(MemoryError.INVALID_TEXT) { repository.save(note().copy(id = "invalid")) }
        expect(MemoryError.INVALID_TEXT) { repository.save(note(time = -1)) }
        expect(MemoryError.INVALID_TEXT) { repository.delete("invalid") }
        assertEquals(0, store.reads)
        assertEquals(0, store.writes)
        val boundary = note(time = 0, text = "x".repeat(4000))
        repository.save(boundary)
        assertEquals(listOf(boundary), repository.all())
    }

    @Test fun queryLengthBoundaryDoesNotAlterData() {
        val store = Storage()
        val repository = MemoryRepository(store, Any())
        val original = note(text = "x".repeat(256))
        repository.save(original)
        assertEquals(listOf(original), repository.search("x".repeat(256)))
        val reads = store.reads
        expect(MemoryError.INVALID_QUERY) { repository.search("x".repeat(257)) }
        assertEquals(reads, store.reads)
        assertEquals(1, store.writes)
        assertEquals(listOf(original), store.notes)
    }

    @Test fun noteLimitAllowsIdempotentRepeatAndRefusesNewEntry() {
        val store = Storage()
        val repository = MemoryRepository(store, Any())
        repeat(100) { repository.save(note(it)) }
        repository.save(note(99))
        assertEquals(100, store.writes)
        expect(MemoryError.LIMIT) { repository.save(note(101)) }
        assertEquals(100, store.notes.size)
        assertEquals(100, store.writes)
    }

    @Test fun sameUuidIsIdempotentAcrossHexCaseButConflictingContentIsRejected() {
        val store = Storage()
        val repository = MemoryRepository(store, Any())
        val original = note(0xabcdef)
        repository.save(original)
        repository.save(original.copy(id = original.id.uppercase(Locale.ROOT)))
        expect(MemoryError.CONFLICT) { repository.save(original.copy(text = "Другой текст")) }
        expect(MemoryError.CONFLICT) { repository.save(original.copy(createdAtEpochMillis = 2)) }
        assertEquals(1, store.writes)
        assertEquals(listOf(original), store.notes)
    }

    @Test fun deletingOnlyChosenIdAndMissingIdIsIdempotent() {
        val store = Storage()
        val repository = MemoryRepository(store, Any())
        val first = note(0xabcdef)
        val second = note(2)
        repository.save(first)
        repository.save(second)
        repository.delete(first.id.uppercase(Locale.ROOT))
        assertEquals(listOf(second), MemoryRepository(store, Any()).all())
        repository.delete(first.id)
        repository.delete(note(5).id)
        assertEquals(3, store.writes)
    }

    @Test fun readFailureCannotBecomeEmptyDataOrOverwriteIt() {
        val store = Storage()
        val original = note()
        store.notes = listOf(original)
        store.beforeRead = { throw IOException("Read unavailable") }
        val repository = MemoryRepository(store, Any())
        expect(MemoryError.STORAGE) { repository.all() }
        expect(MemoryError.STORAGE) { repository.search("ключ") }
        expect(MemoryError.STORAGE) { repository.save(note(2)) }
        expect(MemoryError.STORAGE) { repository.delete(original.id) }
        assertEquals(0, store.writes)
        assertEquals(listOf(original), store.notes)
    }

    @Test fun invalidPersistedSchemaNeverGetsReplaced() {
        val cases = listOf(
            listOf(note().copy(id = "bad")),
            listOf(note(time = -1)),
            listOf(note(text = " ")),
            listOf(note(text = "x".repeat(4001))),
            listOf(note(), note()),
            listOf(note(0xabc), note(0xabc).copy(id = note(0xabc).id.uppercase(Locale.ROOT))),
            List(101) { note(it) },
        )
        cases.forEach { corrupted ->
            val store = Storage().apply { notes = corrupted }
            val repository = MemoryRepository(store, Any())
            expect(MemoryError.STORAGE) { repository.all() }
            expect(MemoryError.STORAGE) { repository.save(note(999)) }
            assertEquals(corrupted, store.notes)
            assertEquals(0, store.writes)
        }
    }

    @Test fun failedWriteBeforeCommitIsUnknownAndRetryStartsWithRead() {
        val store = Storage()
        val repository = MemoryRepository(store, Any())
        store.onWrite = { throw IOException("Write unavailable") }
        val original = note()
        expect(MemoryError.UNKNOWN) { repository.save(original) }
        assertEquals(emptyList<MemoryNote>(), store.notes)
        store.onWrite = null
        repository.save(original)
        assertEquals(listOf(original), repository.all())
        assertEquals(2, store.writes)
    }

    @Test fun failedWriteAfterCommitCanBeRetriedWithoutDuplicate() {
        val store = Storage()
        val lock = Any()
        val original = note()
        store.onWrite = { notes ->
            store.notes = notes.toList()
            throw IOException("Acknowledgement lost")
        }
        expect(MemoryError.UNKNOWN) { MemoryRepository(store, lock).save(original) }
        store.onWrite = null
        MemoryRepository(store, lock).save(original)
        assertEquals(listOf(original), store.notes)
        assertEquals(1, store.writes)
    }

    @Test fun failedReadBackIsUnknownAndCanBeReconciled() {
        val store = Storage()
        val repository = MemoryRepository(store, Any())
        val original = note()
        store.onWrite = { notes ->
            store.notes = notes.toList()
            store.beforeRead = { throw IOException("Read-back unavailable") }
        }
        expect(MemoryError.UNKNOWN) { repository.save(original) }
        store.beforeRead = null
        store.onWrite = null
        repository.save(original)
        assertEquals(listOf(original), repository.all())
        assertEquals(1, store.writes)
    }

    @Test fun mismatchingReadBackIsUnknown() {
        val store = Storage()
        val repository = MemoryRepository(store, Any())
        store.onWrite = { }
        expect(MemoryError.UNKNOWN) { repository.save(note()) }
        assertEquals(emptyList<MemoryNote>(), store.notes)
        store.onWrite = { notes -> store.notes = notes.reversed() }
        store.notes = listOf(note(1))
        expect(MemoryError.UNKNOWN) { repository.save(note(2)) }
    }

    @Test fun invalidReadBackIsUnknownRatherThanSuccessfulWrite() {
        val store = Storage()
        val repository = MemoryRepository(store, Any())
        store.onWrite = { store.notes = listOf(note(text = "")) }
        expect(MemoryError.UNKNOWN) { repository.save(note()) }
    }

    @Test fun deleteUnknownOutcomeIsReconciledOnRetry() {
        val store = Storage()
        val repository = MemoryRepository(store, Any())
        store.notes = listOf(note())
        store.onWrite = { notes ->
            store.notes = notes
            throw IOException("Acknowledgement lost")
        }
        expect(MemoryError.UNKNOWN) { repository.delete(note().id) }
        store.onWrite = null
        repository.delete(note().id)
        assertEquals(emptyList<MemoryNote>(), repository.all())
        assertEquals(1, store.writes)
    }

    @Test fun sharedLockSerializesIndependentRepositoriesWithoutLosingNotes() {
        val lock = Any()
        val active = AtomicInteger()
        val maximumActive = AtomicInteger()
        val delegate = Storage()
        val store = object : MemoryStorage {
            override fun read(): List<MemoryNote> {
                val current = active.incrementAndGet()
                maximumActive.accumulateAndGet(current) { previous, next -> maxOf(previous, next) }
                try {
                    assertTrue(Thread.holdsLock(lock))
                    return delegate.read()
                } finally {
                    active.decrementAndGet()
                }
            }
            override fun write(notes: List<MemoryNote>) {
                assertTrue(Thread.holdsLock(lock))
                delegate.write(notes)
            }
        }
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(4)
        try {
            val tasks = (1..20).map { number ->
                executor.submit {
                    assertTrue(start.await(5, TimeUnit.SECONDS))
                    MemoryRepository(store, lock).save(note(number))
                }
            }
            start.countDown()
            tasks.forEach { it.get(10, TimeUnit.SECONDS) }
            assertEquals(20, delegate.notes.size)
            assertEquals(20, delegate.notes.map { it.id }.toSet().size)
            assertEquals(1, maximumActive.get())
        } finally {
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        }
    }

    @Test fun emptyStoreIsReadableAndDeleteDoesNotWrite() {
        val store = Storage()
        val repository = MemoryRepository(store, Any())
        assertEquals(emptyList<MemoryNote>(), repository.all())
        repository.delete(note().id)
        assertEquals(0, store.writes)
    }
}
