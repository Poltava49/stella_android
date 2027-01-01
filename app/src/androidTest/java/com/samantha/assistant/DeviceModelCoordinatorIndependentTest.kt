package com.samantha.assistant

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import android.widget.Button
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.UiDevice
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.InferenceKind
import com.samantha.core.InferenceOwnership
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual coordinator/store/ownership; tiny owned fixtures, no network/engine/default model. */
@RunWith(AndroidJUnit4::class)
class DeviceModelCoordinatorIndependentTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun <T> main(action: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(action) }
        return checkNotNull(result).getOrThrow()
    }
    private class Port(private val payload: ByteArray) : DeviceModelDownload {
        val opens = AtomicInteger()
        val closes = AtomicInteger()
        val openEntered = CountDownLatch(1)
        val readEntered = CountDownLatch(1)
        val closeEntered = CountDownLatch(1)
        val releaseOpen = CountDownLatch(1)
        val releaseRead = CountDownLatch(1)
        val releaseClose = CountDownLatch(1)
        @Volatile var holdOpen = false
        @Volatile var holdRead = false
        @Volatile var holdClose = false
        @Volatile var closed = false
        var chunk = Int.MAX_VALUE
        var readFailure: IOException? = null
        var closeFailure: Throwable? = null
        override fun open(onBytes: (Long) -> Unit): InputStream {
            opens.incrementAndGet(); openEntered.countDown()
            if (holdOpen) check(releaseOpen.await(5, TimeUnit.SECONDS))
            if (closed) throw IOException("Controlled closed port")
            onBytes(0)
            return object : InputStream() {
                private var position = 0
                override fun read(): Int = error("Actual installer must use bounded bulk read")
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    readEntered.countDown()
                    if (holdRead) check(releaseRead.await(5, TimeUnit.SECONDS))
                    if (closed) throw IOException("Controlled cancelled read")
                    readFailure?.let { throw it }
                    if (position == payload.size) { onBytes(position.toLong()); return -1 }
                    val count = minOf(length, chunk, payload.size - position)
                    payload.copyInto(buffer, offset, position, position + count)
                    position += count
                    onBytes(position.toLong())
                    return count
                }
            }
        }
        override fun close() {
            closes.incrementAndGet(); closed = true; closeEntered.countDown()
            if (holdClose) check(releaseClose.await(5, TimeUnit.SECONDS))
            closeFailure?.let { throw it }
        }
        fun releaseAll() { releaseOpen.countDown(); releaseRead.countDown(); releaseClose.countDown() }
    }
    private inner class Fixture(payload: ByteArray = DATA) : Closeable {
        val directory = File(instrumentation.targetContext.noBackupFilesDir, "download-independent-${UUID.randomUUID()}").apply { check(mkdir()) }
        val notes = File(directory, "sentinel-notes").apply { writeBytes(byteArrayOf(91, 0, 92)) }
        val available = AtomicLong(DATA.size + 1048576L)
        val diskCalls = AtomicInteger()
        var diskAction: () -> Long = { available.get() }
        val store = LocalModelStore(directory, LocalModelStore.Spec(DATA.size.toLong(), HASH), availableBytes = { diskCalls.incrementAndGet(); diskAction() })
        val port = Port(payload)
        val creates = AtomicInteger()
        val sourceOpens = AtomicInteger()
        val engineCalls = AtomicInteger()
        val factoryEntered = CountDownLatch(1)
        val releaseFactory = CountDownLatch(1)
        @Volatile var holdFactory = false
        val network = AtomicReference(DeviceModelNetwork.UNMETERED)
        val now = AtomicLong(1000)
        val ownership = InferenceOwnership()
        val states = CopyOnWriteArrayList<LocalLlmCoordinator.State>()
        val coordinator = LocalLlmCoordinator(
            instrumentation.targetContext.applicationContext as Application,
            store = store,
            engineFactory = { engineCalls.incrementAndGet(); error("Download must never create a native engine") },
            source = { sourceOpens.incrementAndGet(); error("Download must not open SAF") },
            inference = ownership,
            downloadFactory = {
                creates.incrementAndGet(); factoryEntered.countDown()
                if (holdFactory) check(releaseFactory.await(5, TimeUnit.SECONDS))
                port
            },
            networkState = { network.get() }, downloadClock = { now.get() },
        )
        val owner = coordinator.subscribe { state, _ -> states.add(state) }
        fun installOld() { store.install(ByteArrayInputStream(DATA), DATA.size.toLong()) { false }; check(store.modelFile.setLastModified(1000)) }
        fun awaitIdle() {
            val deadline = SystemClock.elapsedRealtime() + 5000
            while (coordinator.snapshot().busy && SystemClock.elapsedRealtime() < deadline) Thread.sleep(5)
            assertFalse("Actual worker/closer never settled", coordinator.snapshot().busy)
            instrumentation.waitForIdleSync()
        }
        fun assertPreserved() {
            assertArrayEquals(byteArrayOf(91, 0, 92), notes.readBytes())
            assertFalse(File(directory, "import.partial").exists())
        }
        override fun close() {
            releaseFactory.countDown(); port.releaseAll()
            coordinator.unsubscribe(owner)
            coordinator.shutdownForTests()
            // Exclusively created UUID fixture; production no_backup/llm is never addressed.
            check(directory.deleteRecursively())
        }
    }

    @Test fun heldReadKeepsActualLeaseAndRefusesConcurrentJobsBeforeTransport() {
        Fixture().use { f ->
            f.installOld(); f.port.holdRead = true
            assertTrue(main { f.coordinator.download(f.owner) })
            assertTrue(f.port.readEntered.await(5, TimeUnit.SECONDS))
            assertTrue(f.ownership.snapshot.busy)
            assertFalse(main { f.coordinator.download(f.owner) })
            assertFalse(f.coordinator.install(f.owner, Uri.parse("content://controlled/no-read")))
            assertFalse(f.coordinator.delete(f.owner))
            assertFalse(f.coordinator.answer(f.owner, "Не запускать модель"))
            assertEquals(1, f.creates.get()); assertEquals(0, f.sourceOpens.get()); assertEquals(0, f.engineCalls.get())
            main { f.coordinator.cancel(f.owner) }
            assertTrue(f.port.closeEntered.await(5, TimeUnit.SECONDS))
            assertTrue(f.coordinator.snapshot().busy)
            assertTrue(f.ownership.snapshot.busy)
            f.port.releaseRead.countDown(); f.awaitIdle()
            assertEquals(1, f.port.closes.get())
            assertArrayEquals(DATA, f.store.modelFile.readBytes()); assertEquals(1000L, f.store.modelFile.lastModified())
            f.assertPreserved()
        }
        Fixture().use { f ->
            val foreign = checkNotNull(f.ownership.acquire(InferenceKind.DICTATION))
            try {
                assertFalse(main { f.coordinator.download(f.owner) })
                assertFalse(main { f.coordinator.download(-1L) })
                assertEquals(0, f.creates.get())
                assertEquals(InferenceKind.DICTATION, f.ownership.snapshot.kind)
            } finally { assertTrue(f.ownership.complete(foreign, true)) }
        }
    }

    @Test fun revokeDuringFactoryOrOpenClosesReturnedResourceWithoutLateInstall() {
        for (factory in listOf(true, false)) Fixture().use { f ->
            f.installOld(); f.holdFactory = factory; f.port.holdOpen = !factory
            assertTrue(main { f.coordinator.download(f.owner) })
            assertTrue((if (factory) f.factoryEntered else f.port.openEntered).await(5, TimeUnit.SECONDS))
            main { f.coordinator.cancel(f.owner) }
            assertTrue(f.coordinator.snapshot().busy)
            if (factory) f.releaseFactory.countDown() else {
                assertTrue("Transport must already be published before open", f.port.closeEntered.await(5, TimeUnit.SECONDS))
                f.port.releaseOpen.countDown()
            }
            f.awaitIdle()
            assertEquals(if (factory) 0 else 1, f.port.opens.get())
            assertEquals(1, f.port.closes.get())
            assertArrayEquals(DATA, f.store.modelFile.readBytes()); assertEquals(1000L, f.store.modelFile.lastModified())
            f.assertPreserved()
        }
    }

    @Test fun actualCommitWaitsForCloserAndCancelNeverDeletesCommittedModel() {
        Fixture().use { f ->
            f.installOld(); f.port.holdClose = true
            assertTrue(main { f.coordinator.download(f.owner) })
            assertTrue(f.port.closeEntered.await(5, TimeUnit.SECONDS))
            assertArrayEquals(DATA, f.store.modelFile.readBytes())
            assertNotEquals(1000L, f.store.modelFile.lastModified())
            assertTrue(f.coordinator.snapshot().busy)
            assertNotEquals(LocalLlmCoordinator.Status.INSTALLED, f.coordinator.snapshot().status)
            main { f.coordinator.cancel(f.owner) }
            assertFalse(f.coordinator.delete(f.owner))
            assertArrayEquals(DATA, f.store.modelFile.readBytes())
            f.port.releaseClose.countDown(); f.awaitIdle()
            assertEquals(LocalLlmCoordinator.Status.INSTALLED, f.coordinator.snapshot().status)
            assertEquals(1, f.port.closes.get()); assertEquals(0, f.engineCalls.get())
            f.assertPreserved()
        }
    }

    @Test fun badBodiesAndDiskFailuresPreservePreviousModelAndNotes() {
        for (body in listOf(ByteArray(DATA.size), DATA.copyOf(2), DATA + byteArrayOf(9))) Fixture(body).use { f ->
            f.installOld()
            assertTrue(main { f.coordinator.download(f.owner) }); f.awaitIdle()
            assertEquals(LocalLlmCoordinator.Status.ERROR, f.coordinator.snapshot().status)
            assertArrayEquals(DATA, f.store.modelFile.readBytes()); assertEquals(1000L, f.store.modelFile.lastModified())
            f.assertPreserved()
        }
        Fixture().use { f ->
            f.installOld(); f.port.readFailure = IOException("Controlled broken network body")
            assertTrue(main { f.coordinator.download(f.owner) }); f.awaitIdle()
            assertEquals(LocalLlmCoordinator.Status.ERROR, f.coordinator.snapshot().status)
            assertArrayEquals(DATA, f.store.modelFile.readBytes()); assertEquals(1000L, f.store.modelFile.lastModified())
            assertEquals(1, f.port.closes.get()); f.assertPreserved()
        }
        for (free in listOf(-1L, DATA.size + 1048576L - 1, DATA.size + 1048576L, DATA.size + 1048576L + 1)) Fixture().use { f ->
            f.available.set(free)
            assertTrue(main { f.coordinator.download(f.owner) }); f.awaitIdle()
            assertEquals(if (free >= DATA.size + 1048576L) 1 else 0, f.creates.get())
            assertEquals(if (free >= DATA.size + 1048576L) LocalLlmCoordinator.Status.INSTALLED else LocalLlmCoordinator.Status.ERROR, f.coordinator.snapshot().status)
            f.assertPreserved()
        }
        Fixture().use { f ->
            f.installOld(); f.diskCalls.set(0)
            f.diskAction = { if (f.diskCalls.get() == 1) DATA.size + 1048576L else -1L }
            assertTrue(main { f.coordinator.download(f.owner) }); f.awaitIdle()
            assertEquals(2, f.diskCalls.get())
            assertEquals(1, f.port.opens.get())
            assertArrayEquals(DATA, f.store.modelFile.readBytes()); assertEquals(1000L, f.store.modelFile.lastModified())
            f.assertPreserved()
        }
        Fixture().use { f ->
            f.diskAction = { throw IOException("PRIVATE_path_must_not_be_UI") }
            assertTrue(main { f.coordinator.download(f.owner) }); f.awaitIdle()
            assertEquals(0, f.creates.get()); assertEquals(LocalLlmCoordinator.DownloadError.STORAGE, f.coordinator.snapshot().downloadError)
        }
    }

    @Test fun meteredConsentIsPerAttemptAndNetworkChangeCancelsHeldRead() {
        for (network in listOf(DeviceModelNetwork.OFFLINE, DeviceModelNetwork.METERED)) Fixture().use { f ->
            f.network.set(network)
            assertTrue(main { f.coordinator.download(f.owner) }); f.awaitIdle()
            assertEquals(0, f.creates.get())
            assertEquals(if (network == DeviceModelNetwork.OFFLINE) LocalLlmCoordinator.DownloadError.NETWORK else LocalLlmCoordinator.DownloadError.METERED, f.coordinator.snapshot().downloadError)
        }
        Fixture().use { f ->
            f.network.set(DeviceModelNetwork.METERED)
            assertTrue(main { f.coordinator.download(f.owner, true) }); f.awaitIdle()
            assertEquals(LocalLlmCoordinator.Status.INSTALLED, f.coordinator.snapshot().status)
            assertTrue(main { f.coordinator.download(f.owner) }); f.awaitIdle()
            assertEquals(1, f.creates.get()) // Previous consent cannot authorize the next job.
        }
        Fixture().use { f ->
            f.installOld(); f.port.holdRead = true
            assertTrue(main { f.coordinator.download(f.owner) })
            assertTrue(f.port.readEntered.await(5, TimeUnit.SECONDS))
            f.network.set(DeviceModelNetwork.METERED)
            assertTrue(f.port.closeEntered.await(5, TimeUnit.SECONDS))
            assertTrue(f.coordinator.snapshot().busy)
            f.port.releaseRead.countDown(); f.awaitIdle()
            assertEquals(LocalLlmCoordinator.DownloadError.METERED, f.coordinator.snapshot().downloadError)
            assertArrayEquals(DATA, f.store.modelFile.readBytes()); f.assertPreserved()
        }
    }

    @Test fun absoluteDeadlineDoesNotRenewAndDoesNotReleaseHeldIo() {
        for (elapsed in listOf(1_799_999L, 1_800_000L, 1_800_001L)) Fixture().use { f ->
            f.installOld(); f.port.holdRead = true
            assertTrue(main { f.coordinator.download(f.owner) })
            assertTrue(f.port.readEntered.await(5, TimeUnit.SECONDS))
            f.now.set(1000L + elapsed)
            if (elapsed < 1_800_000L) {
                f.port.releaseRead.countDown(); f.awaitIdle()
                assertEquals(LocalLlmCoordinator.Status.INSTALLED, f.coordinator.snapshot().status)
            } else {
                assertTrue(f.port.closeEntered.await(5, TimeUnit.SECONDS))
                assertTrue(f.coordinator.snapshot().busy)
                assertFalse(main { f.coordinator.download(f.owner) })
                f.port.releaseRead.countDown(); f.awaitIdle()
                assertEquals(LocalLlmCoordinator.DownloadError.DEADLINE, f.coordinator.snapshot().downloadError)
                assertEquals(1000L, f.store.modelFile.lastModified())
            }
            assertEquals(1, f.creates.get()); assertEquals(0, f.engineCalls.get()); f.assertPreserved()
        }
    }

    @Test fun unsubscribeWithdrawsQueuedProgressAndFreshOwnerCannotReceiveIt() {
        Fixture().use { f ->
            f.port.holdRead = true
            assertTrue(main { f.coordinator.download(f.owner) })
            assertTrue(f.port.readEntered.await(5, TimeUnit.SECONDS))
            val freshStates = CopyOnWriteArrayList<LocalLlmCoordinator.State>()
            main { f.coordinator.unsubscribe(f.owner) }
            val fresh = main { f.coordinator.subscribe { state, _ -> freshStates.add(state) } }
            try {
                assertFalse(main { f.coordinator.download(fresh) })
                f.port.releaseRead.countDown(); f.awaitIdle()
                assertTrue(freshStates.none { it.download != null || it.status == LocalLlmCoordinator.Status.INSTALLED })
                assertFalse(f.store.exists()); assertEquals(1, f.port.closes.get()); f.assertPreserved()
            } finally { f.coordinator.unsubscribe(fresh) }
        }
    }

    @Test fun burstProgressCoalescesWhileMainQueueIsHeldAndFinalIsNotLost() {
        Fixture().use { f ->
            f.port.chunk = 1; f.port.holdRead = true; f.port.holdClose = true
            assertTrue(main { f.coordinator.download(f.owner) })
            assertTrue(f.port.readEntered.await(5, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
            assertTrue(f.states.any { it.download?.phase == LocalLlmCoordinator.DownloadPhase.CONNECTING })
            f.now.set(1250L) // Exactly250ms after the first actual observer publication.
            main {
                f.port.releaseRead.countDown()
                assertTrue("Worker must reach known committed, held close while main is held", f.port.closeEntered.await(5, TimeUnit.SECONDS))
            }
            instrumentation.waitForIdleSync()
            val progress = f.states.mapNotNull { it.download }
            assertTrue(progress.all { it.bytes in 0L..DATA.size.toLong() && it.total == DATA.size.toLong() })
            assertTrue(progress.none { it.phase == LocalLlmCoordinator.DownloadPhase.RECEIVING })
            // One coalesced progress delivery plus at most the ordinary worker-settlement state.
            assertTrue(progress.count { it.phase == LocalLlmCoordinator.DownloadPhase.VERIFYING } in 1..2)
            assertTrue(f.coordinator.snapshot().busy)
            assertNotEquals(LocalLlmCoordinator.Status.INSTALLED, f.coordinator.snapshot().status)
            f.port.releaseClose.countDown(); f.awaitIdle()
            assertEquals(LocalLlmCoordinator.Status.INSTALLED, f.coordinator.snapshot().status)
            assertEquals(1, f.port.closes.get()); assertEquals(0, f.engineCalls.get()); f.assertPreserved()
        }
    }

    @Test fun failedCloseCannotAdvertiseReadyOrAdmitReplacement() {
        Fixture().use { f ->
            f.port.closeFailure = LinkageError("Controlled completed close error")
            assertTrue(main { f.coordinator.download(f.owner) }); f.awaitIdle()
            assertEquals(LocalLlmCoordinator.Status.ERROR, f.coordinator.snapshot().status)
            assertTrue(f.ownership.snapshot.quarantined)
            assertFalse(main { f.coordinator.download(f.owner) })
            assertFalse(f.coordinator.delete(f.owner))
            assertEquals(1, f.creates.get()); assertEquals(1, f.port.closes.get())
            assertArrayEquals(DATA, f.store.modelFile.readBytes()); f.assertPreserved()
        }
    }

    private fun control(activity: LocalAnswerActivity, name: String): Button {
        val id = activity.resources.getIdentifier(name, "id", activity.packageName)
        assertTrue("Actual download control missing: $name", id != 0)
        return activity.findViewById(id)
    }
    private fun focused(scenario: ActivityScenario<LocalAnswerActivity>) {
        val device = UiDevice.getInstance(instrumentation)
        assertTrue(device.wait(object : Condition<UiDevice, Boolean> {
            override fun apply(device: UiDevice): Boolean {
                var result = false
                scenario.onActivity { result = it.hasWindowFocus() && !it.isFinishing && !it.isDestroyed }
                return result
            }
        }, 5000))
    }
    private fun click(scenario: ActivityScenario<LocalAnswerActivity>, name: String) {
        var id = 0
        scenario.onActivity { id = control(it, name).id }
        UiTestViewport.reveal(id)
        scenario.onActivity { assertTrue(control(it, name).performClick()) }
    }

    @Test fun actualActivityTapUsesAdmittedWorkerThenShowsReadyOnlyAfterClose() {
        Fixture().use { f ->
            f.port.holdRead = true; f.port.holdClose = true
            LocalLlmCoordinator.setForTests(f.coordinator)
            try {
                ActivityScenario.launch(LocalAnswerActivity::class.java).use { screen ->
                    focused(screen); assertEquals(0, f.creates.get())
                    click(screen, "llm_download")
                    assertTrue(f.port.readEntered.await(5, TimeUnit.SECONDS))
                    instrumentation.waitForIdleSync()
                    screen.onActivity { activity ->
                        assertFalse(control(activity, "llm_download").isEnabled)
                        control(activity, "llm_download").performClick() // A retained/double tap cannot start a second job.
                        assertEquals(1, f.creates.get())
                        assertFalse(activity.findViewById<Button>(R.id.llm_install).isEnabled)
                        assertTrue(activity.findViewById<TextView>(R.id.llm_status).text.toString().contains("Подключение"))
                    }
                    f.port.releaseRead.countDown()
                    assertTrue(f.port.closeEntered.await(5, TimeUnit.SECONDS))
                    assertTrue(f.coordinator.snapshot().busy)
                    assertNotEquals(LocalLlmCoordinator.Status.INSTALLED, f.coordinator.snapshot().status)
                    f.port.releaseClose.countDown(); f.awaitIdle()
                    assertTrue("Actual final UI did not receive settled Ready", UiDevice.getInstance(instrumentation).wait(object : Condition<UiDevice, Boolean> {
                        override fun apply(device: UiDevice): Boolean {
                            var ready = false
                            screen.onActivity { activity -> ready = activity.findViewById<Button>(R.id.llm_ask).isEnabled && activity.findViewById<TextView>(R.id.llm_status).text.toString().contains("Модель установлена") }
                            return ready
                        }
                    }, 5000))
                    screen.onActivity { activity ->
                        assertTrue(activity.findViewById<Button>(R.id.llm_ask).isEnabled)
                        assertTrue(activity.findViewById<Button>(R.id.llm_install).isEnabled)
                        assertEquals(1, f.creates.get())
                        assertTrue(activity.findViewById<TextView>(R.id.llm_status).text.toString().contains("Модель установлена"))
                    }
                    assertEquals(1, f.creates.get()); assertEquals(0, f.engineCalls.get()); assertEquals(0, f.sourceOpens.get())
                    f.assertPreserved()
                }
            } finally { LocalLlmCoordinator.setForTests(null) }
        }
    }

    @Test fun actualMeteredDialogRejectsStaleConsentAndOnStopCancelsWithoutResume() {
        Fixture().use { f ->
            f.network.set(DeviceModelNetwork.METERED); f.port.holdRead = true
            LocalLlmCoordinator.setForTests(f.coordinator)
            try {
                ActivityScenario.launch(LocalAnswerActivity::class.java).use { screen ->
                    focused(screen); click(screen, "llm_download")
                    lateinit var retained: Button
                    screen.onActivity { activity -> retained = control(activity, "llm_download_confirm") }
                    assertEquals(0, f.creates.get())
                    screen.moveToState(Lifecycle.State.CREATED)
                    main { retained.performClick() }
                    assertEquals(0, f.creates.get())
                    screen.moveToState(Lifecycle.State.RESUMED); focused(screen)
                    click(screen, "llm_download"); click(screen, "llm_download_confirm")
                    assertTrue(f.port.readEntered.await(5, TimeUnit.SECONDS))
                    assertEquals(1, f.creates.get())
                    screen.moveToState(Lifecycle.State.CREATED)
                    assertTrue(f.port.closeEntered.await(5, TimeUnit.SECONDS))
                    assertTrue(f.coordinator.snapshot().busy)
                    f.port.releaseRead.countDown(); f.awaitIdle()
                    screen.moveToState(Lifecycle.State.RESUMED); focused(screen)
                    instrumentation.waitForIdleSync()
                    assertEquals(1, f.creates.get())
                    assertFalse(f.store.exists()); assertEquals(0, f.engineCalls.get()); f.assertPreserved()
                }
            } finally { LocalLlmCoordinator.setForTests(null) }
        }
    }

    private companion object {
        val DATA = byteArrayOf(1, 4, 9, 16, 25, 36, 49, 64)
        val HASH = MessageDigest.getInstance("SHA-256").digest(DATA).joinToString("") { "%02x".format(it) }
    }
}
