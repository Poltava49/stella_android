package com.samantha.assistant

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.*
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.security.MessageDigest
import java.util.zip.ZipFile
import org.junit.Test
import org.junit.runner.RunWith

/** One finite observation, never retried. Only licensed publisher fixture text may leave the service. */
@RunWith(AndroidJUnit4::class)
class AsrProcessBoundaryProbeTest {
    @Test fun originalBinderDeathsSeparateFourStockRecognitions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val trace = AsrProcessBoundaryEvidence()
        val firstFailure = AsrProcessBoundaryControllerGate()
        val thread = HandlerThread("asr-process-v5-replies").apply { start() }
        val startedAt = SystemClock.elapsedRealtime()
        var starts = 0; var completed = 0; var deaths = 0
        var errorEmitted = false
        var active: Life? = null
        val texts = ArrayList<String>()
        val pids = HashSet<Int>()
        fun remaining(cap: Long, cleanup: Boolean = false): Long =
            AsrProcessBoundaryEvidence.waitBudget(SystemClock.elapsedRealtime() - startedAt, cap, cleanup)
        try {
            require(Build.VERSION.SDK_INT == 33 && Build.SUPPORTED_ABIS.first() == "x86_64")
            val component = ComponentName(context.packageName, "com.samantha.assistant.AsrProcessBoundaryProbeService")
            val info = context.packageManager.getServiceInfo(component, PackageManager.ComponentInfoFlags.of(0))
            require(!info.exported && info.processName == AsrProcessBoundaryEvidence.PROCESS)
            verifyNativeApk(context)
            trace.emit("header", linkedMapOf("v" to 1, "runtime" to "com.alphacephei:vosk-android:0.3.75@aar",
                "aarSha" to "ab2f8b91ac8051561aa325546b35fed9a68b36b8121bac5c6fb927525c4adfad",
                "nativeSha" to "139c42691fae9f5a65c390c0a1311fac1fc9119be662469f32e1af6cefbe496f",
                "archiveSha" to "961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4",
                "manifestSha" to AsrProcessBoundaryEvidence.MANIFEST, "configSha" to AsrProcessBoundaryEvidence.CONFIG,
                "wavSha" to AsrProcessBoundaryEvidence.WAV, "pcmSha" to AsrProcessBoundaryEvidence.PCM,
                "sampleRate" to 16000, "pcmBytes" to 226560, "chunkBytes" to 3200, "sdk" to Build.VERSION.SDK_INT,
                "abi" to Build.SUPPORTED_ABIS.first(), "maxDecodes" to 4, "maxLives" to 3, "timeoutMs" to 120000))
            for ((label, count) in listOf("P" to 2, "Q" to 1, "R" to 1)) {
                remaining(5000)
                val life = Life(context, component, thread.looper, firstFailure).apply { this.label = label }
                active = life
                life.bind(remaining(5000))
                val fresh = life.request(1, remaining(5000))
                require(fresh.state == "FRESH" && fresh.started == 0 && fresh.returned == 0 && fresh.completed == 0)
                require(fresh.uid == Process.myUid() && fresh.pid != Process.myPid() && pids.add(fresh.pid))
                life.pid = fresh.pid
                trace.emit("life", mapOf("label" to label, "pid" to fresh.pid, "uid" to fresh.uid,
                    "process" to fresh.process, "startedBefore" to 0))
                val result = life.request(if (count == 2) 2 else 3, remaining(30000))
                require(result.pid == fresh.pid && result.uid == fresh.uid && result.state == "COMPLETE")
                require(result.started == count && result.returned == count && result.completed == count && result.wipes.all { it })
                require(result.pins == listOf(AsrProcessBoundaryEvidence.WAV, AsrProcessBoundaryEvidence.PCM,
                    AsrProcessBoundaryEvidence.MANIFEST, AsrProcessBoundaryEvidence.CONFIG))
                for ((index, text) in result.texts.withIndex()) {
                    trace.emit("decode", mapOf("label" to label, "index" to index + 1, "started" to result.started,
                        "returned" to result.returned, "completed" to result.completed, "text" to text,
                        "sha" to AsrProcessBoundaryEvidence.sha(text), "pcmWiped" to result.wipes[index]))
                    texts.add(text)
                }
                life.retire(remaining(5000), { remaining(5000, true) })
                starts += life.observedStarted; completed += life.observedCompleted
                deaths++
                trace.emit("death", mapOf("label" to label, "pid" to life.pid, "exitAck" to true,
                    "unbound" to true, "originalBinderDied" to true))
                active = null
                require(firstFailure.get() == null)
            }
        } catch (_: Throwable) {
            firstFailure.fail("invalid")
            trace.emit("error", mapOf("label" to active?.label, "stage" to "cleanup", "category" to "other"), true)
            errorEmitted = true
        } finally {
            active?.let { life ->
                try { life.retire(remaining(5000, true), { remaining(5000, true) }) } catch (_: Throwable) { }
                finally { life.emergencyUnbind() }
                // On INVALID these are observed lower bounds, never inferred unseen lifecycle totals.
                starts += life.observedStarted; completed += life.observedCompleted
                if (life.died.count == 0L) {
                    deaths++
                    if (life.pid > 0) trace.emit("death", mapOf("label" to life.label, "pid" to life.pid,
                        "exitAck" to life.exitAck, "unbound" to life.unbound, "originalBinderDied" to true), true)
                }
            }
            thread.quitSafely()
            try { thread.join(remaining(5000, true)) } catch (_: Throwable) { firstFailure.fail("cleanup") }
        }
        val elapsed = SystemClock.elapsedRealtime() - startedAt
        val known = firstFailure.get() == null && !thread.isAlive && deaths == 3 && starts == 4 && completed == 4
        val outcome = AsrProcessBoundaryEvidence.classify(texts, known && elapsed < 120000)
        if (outcome == "INVALID" && !errorEmitted) trace.emit("error", mapOf("label" to null, "stage" to "cleanup", "category" to "other"), true)
        trace.emit("summary", mapOf("outcome" to outcome, "decodesStarted" to starts, "decodesCompleted" to completed,
            "livesCompleted" to deaths, "cleanupKnown" to known, "elapsedMs" to elapsed,
            "limits" to "Finite public process contrast; cause UNKNOWN; no product fix"), true)
        check(outcome != "INVALID") { "Finite process contrast INVALID; inspect bounded evidence" }
    }

    private fun verifyNativeApk(context: Context) {
        ZipFile(context.applicationInfo.sourceDir).use { apk ->
            val entry = checkNotNull(apk.getEntry("lib/x86_64/libvosk.so"))
            require(entry.size == 10335120L)
            val digest = MessageDigest.getInstance("SHA-256")
            var count = 0L
            apk.getInputStream(entry).use { input ->
                val buffer = ByteArray(65536)
                while (true) {
                    val size = input.read(buffer)
                    if (size < 0) break
                    count += size; require(count <= 10335120L); digest.update(buffer, 0, size)
                }
            }
            require(count == 10335120L && digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } ==
                "139c42691fae9f5a65c390c0a1311fac1fc9119be662469f32e1af6cefbe496f")
        }
    }

    private class Life(val context: Context, val component: ComponentName, looper: Looper,
        val failure: AsrProcessBoundaryControllerGate) {
        var label: String? = null
        var pid = 0
        var observedStarted = 0
        var observedCompleted = 0
        val died = CountDownLatch(1)
        private val connected = CountDownLatch(1)
        private val replies = LinkedBlockingQueue<Message>(1)
        private val awaiting = AtomicInteger(0)
        private val retirement = AsrProcessBoundaryRetirement()
        private var bound = false
        val unbound: Boolean get() = retirement.unbound
        var exitAck = false
        @Volatile private var original: IBinder? = null
        @Volatile private var remote: Messenger? = null
        private val recipient = IBinder.DeathRecipient { failure.observe {
            if (!retirement.unbindAttempted) failure.fail("early-death")
            died.countDown()
        } }
        private val incoming = Messenger(object : Handler(looper) {
            override fun handleMessage(msg: Message) {
                failure.receiveReply({ awaiting.get() }, msg.what) { replies.offer(Message.obtain(msg)) }
            }
        })
        private val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) = failure.observe {
                if (original != null || name != component || retirement.unbindAttempted) { failure.fail("generation"); return@observe }
                try {
                    original = binder
                    binder.linkToDeath(recipient, 0)
                    remote = Messenger(binder)
                } catch (_: Throwable) { failure.fail("death") }
                finally { connected.countDown() }
            }
            override fun onServiceDisconnected(name: ComponentName) = failure.observe { if (!retirement.unbindAttempted) failure.fail("disconnect") }
            override fun onBindingDied(name: ComponentName) = failure.observe { failure.fail("binding") }
            override fun onNullBinding(name: ComponentName) = failure.observe { failure.fail("binding"); connected.countDown() }
        }
        fun bind(ms: Long) {
            failure.admit { bound = context.bindService(Intent().setComponent(component), connection, Context.BIND_AUTO_CREATE) }
            require(bound && connected.await(ms, TimeUnit.MILLISECONDS) && remote != null && failure.get() == null)
        }
        fun request(op: Int, ms: Long): AsrProcessBoundaryReply {
            try {
                failure.admit(cleanup = op == 4) {
                    require(replies.isEmpty())
                    require(awaiting.compareAndSet(0, op))
                    val message = Message.obtain(null, op).apply { replyTo = incoming }
                    checkNotNull(remote).send(message)
                }
                val result = AsrProcessBoundaryEvidence.reply(checkNotNull(replies.poll(ms, TimeUnit.MILLISECONDS)), op)
                observedStarted = maxOf(observedStarted, result.started)
                observedCompleted = maxOf(observedCompleted, result.completed)
                require(result.status == 0)
                return result
            } catch (error: Throwable) {
                failure.fail("request")
                throw error
            } finally { failure.observe { awaiting.compareAndSet(op, 0) } }
        }

        fun emergencyUnbind() {
            failure.observe {
                retirement.unbind(bound) { context.unbindService(connection) }
            }
        }
        fun retire(ackMs: Long, deathMs: () -> Long) {
            try {
                if (remote != null && died.count != 0L && retirement.claimExit()) {
                    val ack = request(4, ackMs)
                    require(ack.state == "CLOSING")
                    exitAck = true
                }
            } finally { emergencyUnbind() }
            val wait = retirement.deathWait(SystemClock.elapsedRealtime(), deathMs())
            require(died.await(wait, TimeUnit.MILLISECONDS))
            // Keep the original strong proxy and recipient through the actual death, never unlink before it.
            require(original != null && exitAck && unbound)
        }
    }
}
