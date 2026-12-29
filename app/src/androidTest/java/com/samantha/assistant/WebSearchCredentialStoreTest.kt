package com.samantha.assistant

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.samantha.core.WebSearchController.Code
import com.samantha.core.WebSearchController.Outcome
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.security.KeyStore
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class WebSearchCredentialStoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val suffix = UUID.randomUUID().toString()
    private val alias = "samantha.websearch.test.$suffix"
    private val file = File(context.noBackupFilesDir, "web-test-$suffix")
    private fun store() = AndroidWebSearchCredentialStore(context, file, alias)
    private fun success(value: CredentialResult<CredentialStatus>): CredentialStatus {
        assertTrue(value is CredentialResult.Success)
        return (value as CredentialResult.Success).value
    }
    @Before fun ensureWorker() { assertNotEquals(android.os.Looper.getMainLooper(), android.os.Looper.myLooper()) }
    @After fun cleanup() {
        file.delete(); File(file.path + ".bak").delete(); File(file.path + ".new").delete()
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (keys.containsAlias(alias)) keys.deleteEntry(alias)
    }
    @Test fun encryptedDurableRevisionFreshIvTombstoneAndReopen() {
        val initial = success(store().status())
        assertFalse(initial.configured); assertEquals(0L, initial.revision)
        val initialKeys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        assertFalse(initialKeys.containsAlias(alias)); assertFalse(file.exists())
        var missingCalls = 0
        val missing = store().readForRevision(0) { missingCalls++; Outcome.Empty }
        assertTrue(missing is Outcome.Failure)
        assertEquals(Code.SetupRequired, (missing as Outcome.Failure).code)
        assertEquals(0, missingCalls)
        assertFalse(initialKeys.containsAlias(alias)); assertFalse(file.exists())
        val input = "synthetic-test-key".toCharArray()
        val first = success(store().replace(input))
        assertTrue(input.all { it == '\u0000' })
        assertTrue(first.configured); assertEquals(1L, first.revision)
        val firstBytes = file.readBytes()
        assertFalse(String(firstBytes, Charsets.ISO_8859_1).contains("synthetic-test-key"))
        var retained: CharArray? = null
        assertSame(Outcome.Empty, store().readForRevision(1) { chars ->
            assertArrayEquals("synthetic-test-key".toCharArray(), chars); retained = chars; Outcome.Empty
        })
        assertTrue(retained!!.all { it == '\u0000' })
        assertSame(Outcome.Cancelled, store().readForRevision(0) { fail("stale revision callback"); Outcome.Empty })
        val second = success(store().replace("synthetic-test-key".toCharArray()))
        assertEquals(2L, second.revision)
        val secondBytes = file.readBytes()
        assertFalse(firstBytes.copyOfRange(25, 37).contentEquals(secondBytes.copyOfRange(25, 37)))
        assertFalse(firstBytes.copyOfRange(37, firstBytes.size).contentEquals(secondBytes.copyOfRange(37, secondBytes.size)))
        var currentCalls = 0
        var secondRetained: CharArray? = null
        assertSame(Outcome.Empty, store().readForRevision(2) { chars ->
            currentCalls++; assertArrayEquals("synthetic-test-key".toCharArray(), chars)
            secondRetained = chars; Outcome.Empty
        })
        assertEquals(1, currentCalls); assertTrue(checkNotNull(secondRetained).all { it == '\u0000' })
        var staleCalls = 0
        assertSame(Outcome.Cancelled, store().readForRevision(1) { staleCalls++; Outcome.Empty })
        assertEquals(0, staleCalls)
        assertArrayEquals(secondBytes, file.readBytes())
        val deleted = success(store().delete())
        assertFalse(deleted.configured); assertEquals(3L, deleted.revision)
        val reopened = success(store().status())
        assertFalse(reopened.configured); assertEquals(3L, reopened.revision)
        assertTrue(store().readForRevision(3) { fail("deleted callback"); Outcome.Empty } is Outcome.Failure)
        assertEquals(4L, success(store().replace("next-synthetic".toCharArray())).revision)
    }
    @Test fun invalidInputNeverMutatesPriorCredentialAndAlwaysErasesInput() {
        success(store().replace("old-test".toCharArray()))
        val baseline = file.readBytes()
        for (text in listOf("", "a b", "a\r", "a\n", "é", "x".repeat(513))) {
            val chars = text.toCharArray()
            assertSame(CredentialResult.Failure, store().replace(chars))
            assertTrue(chars.all { it == '\u0000' })
            assertArrayEquals(baseline, file.readBytes())
        }
        for (text in listOf("!", "~".repeat(512))) assertTrue(store().replace(text.toCharArray()) is CredentialResult.Success)
    }
    @Test fun authenticatedMetadataTagBoundsTrailingBytesAndMissingAliasFailWithoutOverwrite() {
        success(store().replace("test-key".toCharArray()))
        val valid = file.readBytes()
        val variants = listOf(
            valid.copyOf().also { ByteBuffer.wrap(it).putInt(4, 99) },
            valid.copyOf().also { it[25] = (it[25].toInt() xor 1).toByte() },
            valid.copyOf().also { ByteBuffer.wrap(it).putInt(17, 17) },
            valid.copyOf().also { it[16] = 0 },
            valid.copyOf().also { it[16] = 2 },
            valid.copyOf().also { ByteBuffer.wrap(it).putInt(21, 15) },
            valid.copyOf().also { ByteBuffer.wrap(it).putInt(21, 16) },
            valid.copyOf().also { ByteBuffer.wrap(it).putLong(8, 99) },
            valid.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() },
            // Offset 37 is the first ciphertext byte, distinct from the final authentication tag.
            valid.copyOf().also { it[37] = (it[37].toInt() xor 1).toByte() },
            valid + byteArrayOf(1), ByteArray(4097), byteArrayOf(1),
            ByteArray(0), valid.copyOf(7), valid.copyOf(24),
        )
        for (bad in variants) {
            file.writeBytes(bad)
            assertSame(CredentialResult.Failure, store().status())
            assertSame(CredentialResult.Failure, store().replace("replacement".toCharArray()))
            assertSame(CredentialResult.Failure, store().delete())
            var callbacks = 0
            val read = store().readForRevision(1) { callbacks++; Outcome.Empty }
            assertTrue(read is Outcome.Failure)
            assertEquals(Code.CredentialStorageError, (read as Outcome.Failure).code)
            assertEquals(0, callbacks)
            assertArrayEquals(bad, file.readBytes())
            assertTrue(KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(alias))
        }
        file.writeBytes(valid)
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
        assertFalse(keys.containsAlias(alias))
        assertSame(CredentialResult.Failure, store().status())
        assertFalse(keys.containsAlias(alias))
        assertSame(CredentialResult.Failure, store().replace("replacement".toCharArray()))
        assertFalse(keys.containsAlias(alias))
        assertSame(CredentialResult.Failure, store().delete())
        assertFalse(keys.containsAlias(alias))
        var missingAliasCalls = 0
        val missingAlias = store().readForRevision(1) { missingAliasCalls++; Outcome.Empty }
        assertTrue(missingAlias is Outcome.Failure)
        assertEquals(Code.CredentialStorageError, (missingAlias as Outcome.Failure).code)
        assertEquals(0, missingAliasCalls)
        assertFalse(KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(alias))
        assertArrayEquals(valid, file.readBytes())
    }
    @Test fun missingParentCannotProduceFalseSuccessOrLeakPrivateFailure() {
        file.writeText("obstacle")
        val child = AndroidWebSearchCredentialStore(context, File(file, "child"), alias)
        val input = "synthetic".toCharArray()
        assertSame(CredentialResult.Failure, child.replace(input))
        assertTrue(input.all { it == '\u0000' })
        assertFalse(child.toString().contains("synthetic"))
        assertEquals("obstacle", file.readText())
    }
    @Test fun explicitSyncFaultsNeverReportSuccessAndReconcileActualRevision() {
        success(store().replace("old-test".toCharArray()))
        val prior = file.readBytes()
        var attempts = 0
        val beforeRename = AndroidWebSearchCredentialStore(context, file, alias,
            syncFile = { descriptor -> assertTrue(descriptor.valid()); attempts++; throw java.io.SyncFailedException("controlled") })
        val input = "replacement".toCharArray()
        assertSame(CredentialResult.Failure, beforeRename.replace(input))
        assertTrue(input.all { it == '\u0000' }); assertEquals(1, attempts)
        assertArrayEquals(prior, file.readBytes()); assertEquals(1L, success(store().status()).revision)
        assertSame(CredentialResult.Failure, beforeRename.delete())
        assertEquals("Delete sync failure must not retry", 2, attempts)
        assertArrayEquals(prior, file.readBytes())
        val afterFailedDelete = success(store().status())
        assertTrue(afterFailedDelete.configured); assertEquals(1L, afterFailedDelete.revision)
        val afterRename = AndroidWebSearchCredentialStore(context, file, alias,
            syncParent = { attempts++; throw java.io.SyncFailedException("controlled") })
        assertSame(CredentialResult.Failure, afterRename.replace("replacement".toCharArray()))
        assertEquals(3, attempts)
        val actual = success(store().status())
        assertEquals(2L, actual.revision); assertTrue(actual.configured)
        assertSame(CredentialResult.Failure, afterRename.delete())
        assertEquals(4, attempts)
        val tombstone = success(store().status())
        assertEquals(3L, tombstone.revision); assertFalse(tombstone.configured)
        assertEquals(4L, success(store().replace("fresh-consent-key".toCharArray())).revision)
    }

    @Test fun syncOrderingUsesActualDescriptorsBeforeSuccessAndDelete() {
        val phases = ArrayList<String>()
        val durable = AndroidWebSearchCredentialStore(context, file, alias,
            syncFile = { descriptor -> assertTrue(descriptor.valid()); descriptor.sync(); phases.add("data") },
            syncParent = { directory ->
                assertTrue(file.isFile); phases.add("renamed")
                val fd = android.system.Os.open(directory.path,
                    android.system.OsConstants.O_RDONLY, 0)
                try { android.system.Os.fsync(fd); phases.add("directory") } finally { android.system.Os.close(fd) }
            })
        success(durable.replace("synthetic".toCharArray()))
        assertEquals(listOf("data", "renamed", "directory"), phases)
        phases.clear()
        assertFalse(success(durable.delete()).configured)
        assertEquals(listOf("data", "renamed", "directory"), phases)
    }
    @Test fun authenticatedMaximumRevisionCannotWrapOrOverwrite() {
        success(store().replace("test".toCharArray()))
        val key = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(alias, null)
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, key)
        val aad = ByteBuffer.allocate(17).putInt(0x53574331).putInt(1).putLong(Long.MAX_VALUE).put(1.toByte()).array()
        cipher.updateAAD(aad)
        val encrypted = cipher.doFinal("test".toByteArray(Charsets.US_ASCII))
        val bytes = ByteBuffer.allocate(25 + cipher.iv.size + encrypted.size)
            .put(aad).putInt(cipher.iv.size).putInt(encrypted.size).put(cipher.iv).put(encrypted).array()
        file.writeBytes(bytes)
        assertEquals(Long.MAX_VALUE, success(store().status()).revision)
        assertSame(CredentialResult.Failure, store().replace("new-test".toCharArray()))
        assertSame(CredentialResult.Failure, store().delete())
        assertArrayEquals(bytes, file.readBytes())
    }

    private class ProbeReply(val ok: Boolean, val configured: Boolean, val revision: Long, val pid: Int, val error: Int)

    /** One outstanding IPC; a reply is never used as evidence of process death. */
    private inner class ProbeClient : AutoCloseable {
        private val connected = java.util.concurrent.CountDownLatch(1)
        private val died = java.util.concurrent.CountDownLatch(1)
        private val binder = java.util.concurrent.atomic.AtomicReference<android.os.IBinder>()
        private val callbackFailure = java.util.concurrent.atomic.AtomicReference<Throwable>()
        private val replies = java.util.concurrent.ArrayBlockingQueue<android.os.Message>(1)
        private val outstanding = java.util.concurrent.atomic.AtomicBoolean()
        private val callbackThread = android.os.HandlerThread("web-probe-test-replies").apply { start() }
        private val receiver = android.os.Messenger(android.os.Handler(callbackThread.looper) { message ->
            val copy = android.os.Message.obtain().apply {
                what = message.what; arg1 = message.arg1; arg2 = message.arg2; obj = message.obj
                data = android.os.Bundle(message.data)
            }
            if (!replies.offer(copy)) callbackFailure.compareAndSet(null, AssertionError("Unexpected duplicate probe reply"))
            true
        })
        private val death = android.os.IBinder.DeathRecipient { died.countDown() }
        private var bound = false
        private var closed = false
        private val connection = object : android.content.ServiceConnection {
            override fun onServiceConnected(name: android.content.ComponentName, service: android.os.IBinder) {
                // Android may reconnect before unbind; the original Binder remains the death subject.
                if (binder.compareAndSet(null, service)) {
                    try { service.linkToDeath(death, 0) }
                    catch (failure: android.os.RemoteException) { callbackFailure.set(failure) }
                    finally { connected.countDown() }
                }
            }
            override fun onServiceDisconnected(name: android.content.ComponentName) = Unit
            override fun onNullBinding(name: android.content.ComponentName) {
                callbackFailure.set(AssertionError("Unexpected null probe binding")); connected.countDown()
            }
            override fun onBindingDied(name: android.content.ComponentName) = Unit
        }
        init {
            try {
                val component = android.content.ComponentName(context, WebSearchStoreProbeService::class.java)
                @Suppress("DEPRECATION")
                val info = context.packageManager.getServiceInfo(component, 0)
                assertFalse(info.exported)
                assertEquals(context.packageName + ":webStoreProbe", info.processName)
                assertEquals(android.os.Process.myUid(), info.applicationInfo.uid)
                bound = context.bindService(android.content.Intent().setComponent(component), connection, Context.BIND_AUTO_CREATE)
                assertTrue("Probe binding must be accepted", bound)
                assertTrue("Probe bind timeout", connected.await(5, java.util.concurrent.TimeUnit.SECONDS))
                assertNull("Probe connection failure", callbackFailure.get())
                assertTrue(checkNotNull(binder.get()).isBinderAlive)
            } catch (failure: Throwable) {
                try { close() } catch (cleanupFailure: Throwable) {
                    if (cleanupFailure !== failure) failure.addSuppressed(cleanupFailure)
                }
                throw failure
            }
        }
        @Suppress("DEPRECATION")
        fun request(command: Int, data: android.os.Bundle? = null, arg1: Int = 0, arg2: Int = 0,
            obj: Any? = null): ProbeReply {
            check(!closed && outstanding.compareAndSet(false, true))
            try {
                val message = android.os.Message.obtain(null, command).apply {
                    replyTo = receiver; this.arg1 = arg1; this.arg2 = arg2; this.obj = obj
                    if (data != null) this.data = data
                }
                android.os.Messenger(checkNotNull(binder.get())).send(message)
                val response = replies.poll(5, java.util.concurrent.TimeUnit.SECONDS)
                assertNotNull("Probe reply timeout", response)
                val reply = checkNotNull(response)
                assertNull(callbackFailure.get())
                assertEquals(command, reply.what); assertEquals(0, reply.arg1); assertEquals(0, reply.arg2); assertNull(reply.obj)
                val payload = reply.data
                assertEquals(setOf("ok", "configured", "revision", "pid", "error"), payload.keySet())
                assertTrue(payload.get("ok") is Boolean); assertTrue(payload.get("configured") is Boolean)
                assertTrue(payload.get("revision") is Long); assertTrue(payload.get("pid") is Int); assertTrue(payload.get("error") is Int)
                val result = ProbeReply(payload.getBoolean("ok"), payload.getBoolean("configured"), payload.getLong("revision"),
                    payload.getInt("pid"), payload.getInt("error"))
                assertTrue(result.revision >= 0); assertTrue(result.pid > 0)
                assertNotEquals(android.os.Process.myPid(), result.pid)
                assertTrue(result.error in setOf(WebSearchStoreProbeService.OK, WebSearchStoreProbeService.BUSY,
                    WebSearchStoreProbeService.INVALID_REQUEST, WebSearchStoreProbeService.STORAGE_FAILURE))
                return result
            } finally { outstanding.set(false) }
        }
        fun withoutReply(command: Int) {
            check(!closed && !outstanding.get())
            android.os.Messenger(checkNotNull(binder.get())).send(android.os.Message.obtain(null, command))
        }
        fun exitAndObserveDeath() {
            val result = request(WebSearchStoreProbeService.EXIT)
            assertTrue(result.ok); assertEquals(WebSearchStoreProbeService.OK, result.error)
            assertTrue("EXIT ACK does not prove death: original Binder must die", died.await(5, java.util.concurrent.TimeUnit.SECONDS))
            assertFalse(checkNotNull(binder.get()).isBinderAlive)
        }
        fun stopForCleanup() {
            if (!closed && binder.get()?.isBinderAlive == true) exitAndObserveDeath()
        }
        override fun close() {
            if (closed) return
            closed = true
            try {
                binder.get()?.let { try { it.unlinkToDeath(death, 0) } catch (_: java.util.NoSuchElementException) { } }
            } finally {
                try { if (bound) { context.unbindService(connection); bound = false } }
                finally {
                    callbackThread.quitSafely(); callbackThread.join(5000)
                    assertFalse("Reply callback thread must terminate", callbackThread.isAlive)
                }
            }
        }
    }
    private fun cleanupAttempts(primary: Throwable? = null, actions: List<() -> Unit>) {
        var failure = primary
        for (action in actions) try { action() } catch (problem: Throwable) {
            if (failure == null) failure = problem else if (failure !== problem) failure.addSuppressed(problem)
        }
        if (primary == null) failure?.let { throw it }
    }
    private fun removeProbeFixtureOnly() {
        val probeFile = File(context.noBackupFilesDir, WebSearchStoreProbeService.FILE_NAME)
        val paths = listOf(probeFile, File(probeFile.path + ".bak"), File(probeFile.path + ".new"))
        cleanupAttempts(actions = paths.map { path ->
            { assertTrue("Synthetic probe file cleanup failed", !path.exists() || path.delete()) }
        } + listOf({
            val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (keys.containsAlias(WebSearchStoreProbeService.ALIAS)) keys.deleteEntry(WebSearchStoreProbeService.ALIAS)
            assertFalse(keys.containsAlias(WebSearchStoreProbeService.ALIAS))
        }))
    }
    private fun closeProbeFixture(client: ProbeClient?, primary: Throwable?) {
        // Stop, unbind/join, and owned-file cleanup are all attempted even if an earlier phase fails.
        cleanupAttempts(primary, listOf(
            { client?.stopForCleanup(); Unit },
            { client?.close(); Unit },
            { removeProbeFixtureOnly() },
        ))
    }
    @Test fun actualProbeDeathNewPidPreservesKeyAndTombstoneWithoutReseeding() {
        val originalPid = android.os.Process.myPid()
        var client: ProbeClient? = null
        var primary: Throwable? = null
        try {
            client = ProbeClient()
            val initial = client.request(WebSearchStoreProbeService.STATUS)
            assertTrue(initial.ok); assertEquals(WebSearchStoreProbeService.OK, initial.error)
            val seed = client.request(WebSearchStoreProbeService.SEED)
            assertTrue(seed.ok && seed.configured); assertTrue(seed.revision > initial.revision)
            val read = client.request(WebSearchStoreProbeService.READ_MATCH)
            assertTrue(read.ok && read.configured); assertEquals(seed.revision, read.revision)
            assertEquals(WebSearchStoreProbeService.OK, read.error)
            val before = client.request(WebSearchStoreProbeService.PID).pid
            client.exitAndObserveDeath(); client.close(); client = null
            assertEquals(originalPid, android.os.Process.myPid())
            client = ProbeClient()
            val after = client.request(WebSearchStoreProbeService.STATUS)
            assertNotEquals(before, after.pid); assertTrue(after.ok && after.configured); assertEquals(seed.revision, after.revision)
            val persisted = client.request(WebSearchStoreProbeService.READ_MATCH)
            assertTrue(persisted.ok); assertEquals(WebSearchStoreProbeService.OK, persisted.error); assertEquals(seed.revision, persisted.revision)
            val tombstone = client.request(WebSearchStoreProbeService.DELETE)
            assertTrue(tombstone.ok); assertFalse(tombstone.configured); assertTrue(tombstone.revision > seed.revision)
            val secondPid = tombstone.pid
            client.exitAndObserveDeath(); client.close(); client = null
            assertEquals(originalPid, android.os.Process.myPid())
            client = ProbeClient()
            val deleted = client.request(WebSearchStoreProbeService.STATUS)
            assertNotEquals(secondPid, deleted.pid); assertTrue(deleted.ok); assertFalse(deleted.configured)
            assertEquals(tombstone.revision, deleted.revision)
            val absent = client.request(WebSearchStoreProbeService.READ_MATCH)
            assertFalse(absent.ok); assertFalse(absent.configured); assertEquals(WebSearchStoreProbeService.OK, absent.error)
            assertEquals(tombstone.revision, absent.revision)
            val next = client.request(WebSearchStoreProbeService.SEED)
            assertTrue(next.ok && next.configured); assertTrue(next.revision > tombstone.revision)
            assertEquals(originalPid, android.os.Process.myPid())
        } catch (failure: Throwable) { primary = failure; throw failure }
        finally { closeProbeFixture(client, primary) }
    }
    @Test fun probeClosedProtocolRejectsUnknownDataArgsObjAndMissingReplyWithoutMutation() {
        var client: ProbeClient? = null
        var primary: Throwable? = null
        try {
            client = ProbeClient()
            val initial = client.request(WebSearchStoreProbeService.STATUS)
            assertTrue(initial.ok); assertEquals(WebSearchStoreProbeService.OK, initial.error)
            val bad = listOf(
                client.request(999),
                client.request(WebSearchStoreProbeService.SEED, android.os.Bundle().apply { putString("key", "not accepted") }),
                client.request(WebSearchStoreProbeService.DELETE, arg1 = 1),
                client.request(WebSearchStoreProbeService.SEED, arg2 = 1),
                client.request(WebSearchStoreProbeService.SEED, obj = android.os.Bundle()),
            )
            bad.forEach { assertFalse(it.ok); assertEquals(WebSearchStoreProbeService.INVALID_REQUEST, it.error) }
            client.withoutReply(WebSearchStoreProbeService.SEED)
            // Same Binder/one-way sender ordering puts STATUS after the rejected no-reply request.
            val after = client.request(WebSearchStoreProbeService.STATUS)
            assertTrue(after.ok); assertEquals(WebSearchStoreProbeService.OK, after.error)
            assertEquals(initial.configured, after.configured); assertEquals(initial.revision, after.revision)
            assertEquals(initial.pid, after.pid)
        } catch (failure: Throwable) { primary = failure; throw failure }
        finally { closeProbeFixture(client, primary) }
    }

    @Test fun actualProbeAdmissionRejectsBusyBeforeWorkerReleaseWithoutFaultIpc() {
        val instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val held = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val replies = java.util.concurrent.ArrayBlockingQueue<android.os.Message>(2)
        val overflow = java.util.concurrent.atomic.AtomicBoolean()
        val callbackThread = android.os.HandlerThread("probe-admission-test-replies").apply { start() }
        val receiver = android.os.Messenger(android.os.Handler(callbackThread.looper) { message ->
            val copy = android.os.Message.obtain().apply {
                what = message.what; data = android.os.Bundle(message.data)
            }
            if (!replies.offer(copy)) overflow.set(true)
            true
        })
        val service = WebSearchStoreProbeService()
        var created = false
        var worker: android.os.Handler? = null
        try {
            instrumentation.runOnMainSync { service.onCreate(); created = true }
            // Own debug class field only: no framework/hidden API or IPC-controlled fault.
            val field = WebSearchStoreProbeService::class.java.getDeclaredField("worker").apply { isAccessible = true }
            worker = field.get(service) as android.os.Handler
            assertTrue(worker.post {
                held.countDown()
                if (!release.await(5, java.util.concurrent.TimeUnit.SECONDS)) overflow.set(true)
            })
            assertTrue("Admission worker hold timeout", held.await(5, java.util.concurrent.TimeUnit.SECONDS))
            val endpoint = android.os.Messenger(service.onBind(null))
            endpoint.send(android.os.Message.obtain(null, WebSearchStoreProbeService.STATUS).apply { replyTo = receiver })
            // Local Messenger queues on the real main Handler before this barrier.
            instrumentation.runOnMainSync { }
            endpoint.send(android.os.Message.obtain(null, WebSearchStoreProbeService.PID).apply { replyTo = receiver })
            val rejected = replies.poll(5, java.util.concurrent.TimeUnit.SECONDS)
            assertNotNull("BUSY must be returned while worker is held", rejected)
            val busyReply = checkNotNull(rejected)
            assertEquals(WebSearchStoreProbeService.PID, busyReply.what)
            assertEquals(setOf("ok", "configured", "revision", "pid", "error"), busyReply.data.keySet())
            assertFalse(busyReply.data.getBoolean("ok"))
            assertEquals(WebSearchStoreProbeService.BUSY, busyReply.data.getInt("error"))
            assertEquals(1L, release.count)
            release.countDown()
            val first = replies.poll(5, java.util.concurrent.TimeUnit.SECONDS)
            assertNotNull("First admitted command must drain after release", first)
            assertEquals(WebSearchStoreProbeService.STATUS, checkNotNull(first).what)
            // This local service is intentionally unattached: STATUS cannot access Android storage.
            // Only the real admission/queue path is under test; separate bound-process tests prove IO.
            assertFalse(first.data.getBoolean("ok"))
            assertEquals(WebSearchStoreProbeService.STORAGE_FAILURE, first.data.getInt("error"))
            assertFalse(overflow.get())
        } finally {
            release.countDown()
            try {
                if (created) instrumentation.runOnMainSync { service.onDestroy() }
                worker?.looper?.thread?.let { thread -> thread.join(5000); assertFalse("Probe worker must terminate", thread.isAlive) }
            } finally {
                callbackThread.quitSafely(); callbackThread.join(5000)
                assertFalse("Reply thread must terminate", callbackThread.isAlive)
            }
        }
    }

    private inner class OwnedFault {
        val name = UUID.randomUUID().toString()
        val keyAlias = "samantha.websearch.test.fault.$name"
        val base = File(context.noBackupFilesDir, "web-fault-$name")
        val fresh = File(base.path + ".new")
        val backup = File(base.path + ".bak")
        fun actual() = AndroidWebSearchCredentialStore(context, base, keyAlias)
        fun baseline(): ByteArray {
            assertEquals(1L, success(actual().replace("owned-synthetic-key".toCharArray())).revision)
            return base.readBytes()
        }
        fun unchanged(prior: ByteArray) {
            assertArrayEquals(prior, base.readBytes())
            val state = success(actual().status())
            assertTrue(state.configured); assertEquals(1L, state.revision)
            var calls = 0
            assertSame(Outcome.Empty, actual().readForRevision(1) { chars ->
                calls++; assertTrue(chars.contentEquals("owned-synthetic-key".toCharArray())); Outcome.Empty
            })
            assertEquals(1, calls)
        }
        fun cleanup() {
            var failure: Throwable? = null
            fun attempt(action: () -> Unit) {
                try { action() } catch (problem: Throwable) {
                    if (failure == null) failure = problem else failure!!.addSuppressed(problem)
                }
            }
            for (path in listOf(base, fresh, backup)) attempt {
                if (path.isDirectory) {
                    val marker = File(path, "owned-marker")
                    if (marker.exists()) check(marker.delete()) { "Owned marker cleanup failed" }
                }
                if (path.exists()) check(path.delete()) { "Owned path cleanup failed" }
            }
            attempt {
                val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                if (keys.containsAlias(keyAlias)) keys.deleteEntry(keyAlias)
                check(!keys.containsAlias(keyAlias)) { "Owned alias cleanup failed" }
            }
            failure?.let { throw it }
        }
    }
    private fun ownedFault(block: (OwnedFault) -> Unit) {
        val fixture = OwnedFault()
        var primary: Throwable? = null
        try { block(fixture) } catch (failure: Throwable) { primary = failure; throw failure }
        finally {
            try { fixture.cleanup() } catch (cleanup: Throwable) {
                if (primary == null) throw cleanup else primary.addSuppressed(cleanup)
            }
        }
    }
    private fun actualDirectorySync(directory: File) {
        check(directory.isDirectory)
        val descriptor = android.system.Os.open(directory.path,
            android.system.OsConstants.O_RDONLY, 0)
        try { android.system.Os.fsync(descriptor) } finally { android.system.Os.close(descriptor) }
    }
    @Test fun actualMidstreamClosedDescriptorWriteFailsReplaceAndDeleteWithoutCommit() {
        for (delete in listOf(false, true)) ownedFault { f ->
            val prior = f.baseline()
            var writes = 0; var dataSync = 0; var parentSync = 0; var actualIoFailure = false
            val broken = AndroidWebSearchCredentialStore(context, f.base, f.keyAlias,
                syncFile = { dataSync++; it.sync() },
                syncParent = { parentSync++; actualDirectorySync(it) },
                writeEnvelope = { stream, envelope ->
                    writes++
                    stream.use { ownedStream ->
                        val prefix = envelope.size / 2
                        assertTrue(prefix > 0 && prefix < envelope.size)
                        ownedStream.write(envelope, 0, prefix)
                        assertEquals(prefix.toLong(), f.fresh.length())
                        ownedStream.close()
                        try { ownedStream.write(envelope, prefix, envelope.size - prefix) }
                        catch (failure: java.io.IOException) { actualIoFailure = true; throw failure }
                    }
                })
            val input = "replacement-synthetic".toCharArray()
            assertSame(CredentialResult.Failure, if (delete) broken.delete() else broken.replace(input))
            if (!delete) assertTrue(input.all { it == '\u0000' })
            assertTrue(actualIoFailure); assertEquals(1, writes)
            assertEquals(0, dataSync); assertEquals(0, parentSync)
            assertFalse(f.fresh.exists()); assertFalse(f.backup.exists())
            f.unchanged(prior)
        }
    }
    @Test fun actualNonemptyRenameTargetFailsReplaceAndDeleteWithoutRollbackClaim() {
        for (delete in listOf(false, true)) ownedFault { f ->
            f.baseline()
            var writes = 0; var dataSync = 0; var parentSync = 0
            val broken = AndroidWebSearchCredentialStore(context, f.base, f.keyAlias,
                syncFile = { descriptor ->
                    dataSync++; descriptor.sync()
                    assertTrue(f.base.delete()); assertTrue(f.base.mkdir())
                    File(f.base, "owned-marker").writeText("obstacle")
                }, syncParent = { parentSync++; actualDirectorySync(it) },
                writeEnvelope = { stream, bytes -> writes++; stream.write(bytes) })
            val input = "replacement-synthetic".toCharArray()
            assertSame(CredentialResult.Failure, if (delete) broken.delete() else broken.replace(input))
            if (!delete) assertTrue(input.all { it == '\u0000' })
            assertEquals(1, writes); assertEquals(1, dataSync); assertEquals(1, parentSync)
            assertTrue(f.base.isDirectory); assertTrue(File(f.base, "owned-marker").isFile)
            // AtomicFile.openRead may clean its own leftover .new even when base is an obstacle.
            assertTrue(!f.fresh.exists() || f.fresh.isFile)
            assertSame(CredentialResult.Failure, f.actual().status())
            assertTrue(!f.fresh.exists() || f.fresh.isFile)
            assertTrue(f.base.isDirectory)
            // The fixture intentionally destroyed base: no old-state or committed-revision claim.
        }
    }
    @Test fun actualPostDirectorySyncTamperFailsAuthenticatedReadbackForReplaceAndDelete() {
        for (delete in listOf(false, true)) ownedFault { f ->
            f.baseline()
            var writes = 0; var dataSync = 0; var parentSync = 0; var seamReturned = false
            val broken = AndroidWebSearchCredentialStore(context, f.base, f.keyAlias,
                syncFile = { dataSync++; it.sync() },
                syncParent = { directory ->
                    parentSync++; actualDirectorySync(directory)
                    val bytes = f.base.readBytes()
                    bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
                    f.base.writeBytes(bytes)
                    seamReturned = true
                }, writeEnvelope = { stream, bytes -> writes++; stream.write(bytes) })
            val input = "replacement-synthetic".toCharArray()
            assertSame(CredentialResult.Failure, if (delete) broken.delete() else broken.replace(input))
            if (!delete) assertTrue(input.all { it == '\u0000' })
            assertTrue(seamReturned); assertEquals(1, writes); assertEquals(1, dataSync); assertEquals(1, parentSync)
            val tampered = f.base.readBytes()
            assertSame(CredentialResult.Failure, f.actual().status())
            assertArrayEquals(tampered, f.base.readBytes())
            assertEquals(1, writes); assertEquals(1, dataSync); assertEquals(1, parentSync)
        }
    }
    @Test fun actualReadCallbackThrowIdentityAndCancelledWipeRetainedNonemptyArrays() {
        for (throws in listOf(true, false)) ownedFault { f ->
            val prior = f.baseline()
            var retained: CharArray? = null
            var calls = 0
            val chosen = IllegalStateException("controlled callback")
            var observed: Throwable? = null
            var outcome: Outcome? = null
            try {
                outcome = f.actual().readForRevision(1) { chars ->
                    calls++; assertTrue(chars.isNotEmpty()); retained = chars
                    if (throws) throw chosen else Outcome.Cancelled
                }
            } catch (failure: Throwable) { observed = failure }
            assertEquals(1, calls)
            assertTrue(checkNotNull(retained).isNotEmpty())
            assertTrue(checkNotNull(retained).all { it == '\u0000' })
            if (throws) { assertSame(chosen, observed); assertNull(outcome) }
            else { assertNull(observed); assertSame(Outcome.Cancelled, outcome) }
            f.unchanged(prior)
        }
    }
    @Test fun exactMalformed4095And4096AndOversize4097NeverMutateFileOrAlias() {
        for (size in listOf(4095, 4096, 4097)) ownedFault { f ->
            f.baseline()
            val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val aliasBefore = keys.getKey(f.keyAlias, null)
            val invalid = ByteArray(size) { 0x7f.toByte() }
            f.base.writeBytes(invalid)
            assertEquals(size.toLong(), f.base.length())
            assertSame(CredentialResult.Failure, f.actual().status())
            val input = "replacement-synthetic".toCharArray()
            assertSame(CredentialResult.Failure, f.actual().replace(input))
            assertTrue(input.all { it == '\u0000' })
            assertSame(CredentialResult.Failure, f.actual().delete())
            var calls = 0
            val result = f.actual().readForRevision(1) { calls++; Outcome.Empty }
            assertTrue(result is Outcome.Failure)
            assertEquals(Code.CredentialStorageError, (result as Outcome.Failure).code)
            assertEquals(0, calls); assertArrayEquals(invalid, f.base.readBytes())
            assertTrue(keys.containsAlias(f.keyAlias)); assertEquals(aliasBefore, keys.getKey(f.keyAlias, null))
            assertFalse(f.fresh.exists()); assertFalse(f.backup.exists())
        }
    }
    @Test fun nonemptyTemporaryDirectoryRejectsStartWriteSeparatelyFromMidstreamFault() {
        for (delete in listOf(false, true)) ownedFault { f ->
            val prior = f.baseline()
            assertTrue(f.fresh.mkdir()); File(f.fresh, "owned-marker").writeText("obstacle")
            var writes = 0; var syncs = 0
            val broken = AndroidWebSearchCredentialStore(context, f.base, f.keyAlias,
                syncFile = { syncs++; it.sync() }, syncParent = { syncs++; actualDirectorySync(it) },
                writeEnvelope = { stream, bytes -> writes++; stream.write(bytes) })
            val input = "replacement-synthetic".toCharArray()
            assertSame(CredentialResult.Failure, if (delete) broken.delete() else broken.replace(input))
            if (!delete) assertTrue(input.all { it == '\u0000' })
            assertEquals(0, writes); assertEquals(0, syncs)
            assertTrue(File(f.fresh, "owned-marker").isFile)
            f.unchanged(prior)
        }
    }

}
