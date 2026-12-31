package com.samantha.assistant

import android.Manifest
import android.app.Application
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.samantha.core.CapturedPcm
import com.samantha.core.CommandIntent
import com.samantha.core.CommandParser
import com.samantha.core.OwnerAllocation
import java.security.MessageDigest
import com.samantha.core.LocalAnswerPolicy
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** One future separately granted real TinyASR→review/edit→explicitSend→same Qwen selector.
 * Actual process-owned observed decoder/supervisor; controlled PCM capture is not microphone proof.
 * No runtime grant is provided by this source. Existing Vosk-era selector remains untouched.
 */
@RunWith(AndroidJUnit4::class)
class TinyAsrVoiceQuestionRuntimeIndependentTest {
    @Test(timeout = 300_000)
    fun licensedTinySpeechUnknownNoStoredAudioThenExplicitEditedReviewToSameQwen() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val diagnostics = VoiceRuntimeDiagnostics()
        var scenarioEntered = false
        var traceContext: VoiceAdmissionTraceContext? = null
        var traceHost: Int? = null
        try {
        traceContext = checkNotNull(VoiceAdmissionTrace.arm(VoiceAdmissionCase.VOICE_QUESTION_RUNTIME))
        val device = UiDevice.getInstance(instrumentation)
        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.POST_NOTIFICATIONS).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
        }
        val store = LocalModelStore(File(context.noBackupFilesDir, "voice-tiny-qwen-real-ci"))
        val pipe = instrumentation.uiAutomation.executeShellCommand("cat /data/local/tmp/samantha-qwen-ci.gguf")
        ParcelFileDescriptor.AutoCloseInputStream(pipe).use {
            store.install(it, LocalModelStore.PRODUCTION.size) { false }
        }
        val fixture = fixture()
        val created = AtomicInteger()
        val generated = AtomicInteger()
        val nativeResult = AtomicInteger(-1)
        val closed = CountDownLatch(1)
        val successfulCloses = AtomicInteger()
        val terminalObserver = LlmTerminalObserver()
        var observerToken: Long? = null
        val native = NativeLlm()
        var confirmedText = ""
        var ownedPcm: CapturedPcm? = null
        val engine = object : LocalLlmCoordinator.Engine {
            override fun create(): Long {
                VoiceAdmissionTrace.mark(traceContext, VoiceAdmissionEvent.CREATE, VoiceAdmissionOrigin.TEST,
                    stage = VoiceAdmissionStage.ENTER, host = traceHost)
                try {
                assertFalse("TinyASR worker must have released its ownership before Qwen starts", DictationCoordinator.isBusy())
                VoiceAdmissionTrace.mark(traceContext, VoiceAdmissionEvent.CREATE, VoiceAdmissionOrigin.TEST,
                    stage = VoiceAdmissionStage.AFTER_DICTATION, host = traceHost)
                assertFalse("Audio must already be released before Qwen starts", AudioRuntime.isBusy())
                VoiceAdmissionTrace.mark(traceContext, VoiceAdmissionEvent.CREATE, VoiceAdmissionOrigin.TEST,
                    stage = VoiceAdmissionStage.AFTER_AUDIO, host = traceHost)
                assertTrue("The owned PCM must be wiped before publishing review", checkNotNull(ownedPcm).bytes.all { it == 0.toByte() })
                VoiceAdmissionTrace.mark(traceContext, VoiceAdmissionEvent.CREATE, VoiceAdmissionOrigin.TEST,
                    stage = VoiceAdmissionStage.AFTER_PCM, host = traceHost)
                } catch (failure: AssertionError) {
                    VoiceAdmissionTrace.mark(traceContext, VoiceAdmissionEvent.CREATE, VoiceAdmissionOrigin.TEST,
                        stage = VoiceAdmissionStage.EXIT, reason = VoiceAdmissionReason.CREATE_ASSERTION,
                        result = VoiceAdmissionResult.FAILED, host = traceHost)
                    throw failure
                }
                created.incrementAndGet()
                VoiceAdmissionTrace.mark(traceContext, VoiceAdmissionEvent.NATIVE_CREATE, VoiceAdmissionOrigin.TEST,
                    stage = VoiceAdmissionStage.BEGIN, host = traceHost)
                return native.create()
            }
            override fun load(handle: Long, path: String) = native.load(handle, path)
            override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
                assertArrayEquals("The explicit button must use the edited review", LocalAnswerPolicy.prompt(confirmedText), prompt)
                generated.incrementAndGet()
                // The runtime and production review are real; CI bounds only the output token budget.
                val result = native.generate(handle, prompt, 32, object : NativeLlm.Callback {
                    override fun onBytes(bytes: ByteArray) = callback(bytes)
                })
                nativeResult.set(result)
                return result
            }
            override fun cancel(handle: Long) = native.cancel(handle)
            override fun close(handle: Long) {
                try { native.close(handle); successfulCloses.incrementAndGet() }
                finally { closed.countDown() }
            }
        }
        val coordinator = LocalLlmCoordinator(context.applicationContext as Application, store, { engine })
        LocalLlmCoordinator.setForTests(coordinator)
        var retained: com.samantha.core.DictationSession? = null
        val entered = AtomicInteger()
        val exited = AtomicInteger()
        val matches = java.util.concurrent.atomic.AtomicReference<Boolean?>(null)
        var liveActivity: VoiceInputActivity? = null
        fun baseSnapshot(): VoiceRuntimeDiagnostics.Snapshot {
            val state = retained?.snapshot
            return VoiceRuntimeDiagnostics.Snapshot(
                session_present = retained != null, callback_source_matches_retained = matches.get(),
                phase = state?.phase, error = state?.error, callback_entered = entered.get(), callback_exited = exited.get(),
                dictation_busy = DictationCoordinator.isBusy(), audio_busy = AudioRuntime.isBusy(),
                pcm_present = ownedPcm != null, pcm_wiped = ownedPcm?.bytes?.all { it == 0.toByte() },
                qwen_created = created.get(), qwen_generated = generated.get(),
            )
        }

        MemoryResourceProbeAssertions.arm(context, checkNotNull(traceContext).gen)
        try {
            ActivityScenario.launch<VoiceInputActivity>(Intent(context, VoiceInputActivity::class.java)
                .putExtra(VoiceInputActivity.EXTRA_LOCAL_QUESTION, true)).use { scenario ->
                scenarioEntered = true
                var bodyPassed = false
                var bodyFailure: Throwable? = null
                try {
                instrumentation.waitForIdleSync()
                lateinit var captured: CapturedPcm
                scenario.onActivity { activity ->
                    liveActivity = activity
                    traceHost = System.identityHashCode(activity)
                    VoiceAdmissionTrace.bindHost(checkNotNull(traceContext), checkNotNull(traceHost))
                    val owner = checkNotNull(DictationCoordinator.reserve(observation = traceContext,
                        traceHost = traceHost) { source, proposal ->
                        entered.incrementAndGet()
                        matches.set(source === retained)
                        try { activity.showProposal(source, proposal) }
                        finally { exited.incrementAndGet() }
                    })
                    retained = owner
                    activity.bindSession(owner)
                    val captureOwner = when (val allocation = AudioRuntime.nextOwner()) {
                        is OwnerAllocation.Granted -> allocation.owner
                        is OwnerAllocation.Denied -> throw AssertionError("Capture fixture owner denied")
                    }
                    DictationCoordinator.associateOwner(owner, captureOwner)
                    assertTrue(DictationCoordinator.captureEnqueued(owner, captureOwner))
                    assertTrue(owner.confirmRoute(owner.token))
                    val samples = ShortArray(fixture.byteCount / 2)
                    ByteBuffer.wrap(fixture.bytes, 0, fixture.byteCount).order(ByteOrder.LITTLE_ENDIAN)
                        .asShortBuffer().get(samples)
                    try { assertTrue(owner.append(owner.token, samples, samples.size)) }
                    finally { samples.fill(0); fixture.bytes.fill(0) }
                    assertTrue(owner.finishCapture(owner.token))
                    captured = checkNotNull(owner.captureReleased(owner.token, true))
                    ownedPcm = captured
                    // Controlled capture owns no Android recorder. ACK only its exact own ledger.
                    assertTrue(DictationCoordinator.captureCleanupComplete(owner.token, captureOwner, true))
                    // Existing actual process-owned observed factory selects TinyASR; no decoder replacement.
                    DictationCoordinator.decode(context, owner, captured,
                        DictationCoordinator.serviceObservedFactory, DictationCoordinator.serviceNativeSupervisor)
                }
                val reviewObserved = device.wait(
                    Until.hasObject(By.res(context.packageName, "voice_question_input").text(java.util.regex.Pattern.compile("""(?s).*\S.*"""))), 45_000)
                diagnostics.report(VoiceRuntimeDiagnostics.Point.review_wait,
                    if (reviewObserved) VoiceRuntimeDiagnostics.Outcome.pass else VoiceRuntimeDiagnostics.Outcome.fail,
                    ::baseSnapshot, { diagnostics.sampleViews(liveActivity) })
                assertTrue("Real TinyASR must publish a review through the production callback", reviewObserved)
                VoiceAdmissionTrace.mark(traceContext, VoiceAdmissionEvent.REVIEW_READY, VoiceAdmissionOrigin.TEST,
                    host = traceHost)
                MemoryResourceProbeAssertions.reviewReady()
                scenario.onActivity { activity ->
                    val input = activity.findViewById<EditText>(R.id.voice_question_input)
                    val recognized = input.text.toString()
                    assertTrue(recognized.isNotBlank() && recognized.length <= 4096 &&
                        recognized.any { it in 'а'..'я' || it == 'ё' })
                    assertEquals("Fixed licensed prose must not become an authorized command",
                        CommandIntent.Unknown, CommandParser.parse(recognized))
                    assertNoStoredAudio(context)
                    assertTrue(captured.bytes.all { it == 0.toByte() })
                    assertFalse(DictationCoordinator.isBusy())
                    assertEquals("Recognition alone must not create a Qwen handle", 0, created.get())
                    assertEquals(0, generated.get())
                    assertEquals("", activity.findViewById<TextView>(R.id.voice_question_answer).text.toString())
                    confirmedText = "$recognized. Объясни эту фразу кратко."
                    input.setText(confirmedText)
                    val ask = activity.findViewById<Button>(R.id.voice_question_ask)
                    assertTrue(ask.isEnabled)
                    VoiceAdmissionTrace.mark(traceContext, VoiceAdmissionEvent.CLICK_BEFORE, VoiceAdmissionOrigin.TEST,
                        host = traceHost)
                    observerToken = coordinator.subscribe { state, _ -> terminalObserver.observe(state) }
                    terminalObserver.arm(coordinator.snapshot())
                    ask.performClick()
                    VoiceAdmissionTrace.mark(traceContext, VoiceAdmissionEvent.CLICK_AFTER, VoiceAdmissionOrigin.TEST,
                        host = traceHost)
                    VoiceAdmissionTrace.mark(traceContext, VoiceAdmissionEvent.CLICK_BEFORE, VoiceAdmissionOrigin.TEST,
                        host = traceHost)
                    ask.performClick()
                    VoiceAdmissionTrace.mark(traceContext, VoiceAdmissionEvent.CLICK_AFTER, VoiceAdmissionOrigin.TEST,
                        host = traceHost)
                }
                try { terminalObserver.awaitSuccess() }
                catch (failure: AssertionError) {
                    throw AssertionError("${failure.message} created=${created.get()} generated=${generated.get()} " +
                        "successful_closes=${successfulCloses.get()} closed=${closed.count}", failure)
                }
                assertEquals("Actual Qwen must really close before the final UI flush", 0L, closed.count)
                assertEquals("Actual Qwen must close successfully once", 1, successfulCloses.get())
                coordinator.workerBarrierForTests()
                assertTrue("A partial answer followed by a native error is not successful decode", nativeResult.get() == 0 || nativeResult.get() == 1)
                assertTrue(coordinator.snapshot().status in setOf(LocalLlmCoordinator.Status.DONE, LocalLlmCoordinator.Status.LIMIT))
                assertFalse(coordinator.snapshot().busy)
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    val answer = activity.findViewById<TextView>(R.id.voice_question_answer).text.toString()
                    assertTrue("Actual JNI must emit a nonempty answer into the production UI", answer.isNotBlank())
                    assertFalse(answer.contains('\uFFFD'))
                    assertFalse(answer.contains("<think>"))
                    assertFalse(activity.findViewById<Button>(R.id.voice_question_ask).isEnabled)
                }
                assertEquals("Double confirmation must create one native session", 1, created.get())
                assertEquals(1, generated.get())
                assertFalse("Question mode must not create memory storage", File(context.noBackupFilesDir,
                    AndroidMemoryStorage.FILE_NAME).exists())
                assertFalse(AudioRuntime.isBusy())
                assertNoStoredAudio(context)
                bodyPassed = true
                } catch (failure: Throwable) {
                    bodyFailure = failure
                    throw failure
                } finally {
                    terminalObserver.finish(bodyFailure, report = {
                        var reportFailure = bodyFailure
                        try {
                            diagnostics.report(VoiceRuntimeDiagnostics.Point.test_exit,
                                if (bodyPassed) VoiceRuntimeDiagnostics.Outcome.pass else VoiceRuntimeDiagnostics.Outcome.fail,
                                ::baseSnapshot, { diagnostics.sampleViews(liveActivity) })
                        } catch (failure: Throwable) {
                            if (reportFailure == null) reportFailure = failure
                            else if (reportFailure !== failure) checkNotNull(reportFailure).addSuppressed(failure)
                            throw checkNotNull(reportFailure)
                        } finally {
                            try {
                                VoiceAdmissionTraceAssertions.finishAndEmit(checkNotNull(traceContext),
                                    if (bodyPassed) VoiceAdmissionResult.SUCCESS else VoiceAdmissionResult.FAILED,
                                    reportFailure)
                            } finally {
                                diagnostics.close()
                                liveActivity = null
                            }
                        }
                    }, unsubscribe = { observerToken?.let(coordinator::unsubscribe) })
                }
            }
        } finally {
            diagnostics.close()
            DictationCoordinator.cancelActive()
            LocalLlmCoordinator.setForTests(null)
            coordinator.shutdownForTests()
            fixture.bytes.fill(0)
            store.delete()
        }
        } finally {
            try {
                if (!scenarioEntered) diagnostics.report(VoiceRuntimeDiagnostics.Point.setup,
                    VoiceRuntimeDiagnostics.Outcome.unknown, { VoiceRuntimeDiagnostics.Snapshot() })
                diagnostics.close()
            } finally {
                MemoryResourceProbeAssertions.finishAndEmit()
                traceContext?.let { VoiceAdmissionTrace.disarm(it) }
            }
        }
    }

    private fun fixture(): CapturedPcm {
        val context = InstrumentationRegistry.getInstrumentation().context
        val bytes = context.assets.open("asr-fixture.wav").use { it.readBytes() }
        assertEquals("Preserved publisher-licensed fixture bytes",
            "d6e768803b3bc3afcb08326677f3bb872c9beeed29af40d3579bcc14e74484f8",
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })
        val source = DataInputStream(ByteArrayInputStream(bytes))
        assertEquals("RIFF", String(source.readNBytes(4), Charsets.US_ASCII))
        assertEquals(bytes.size - 8, littleInt(source.readNBytes(4)))
        assertEquals("WAVE", String(source.readNBytes(4), Charsets.US_ASCII))
        var formatVerified = false
        var pcm: ByteArray? = null
        while (source.available() > 0) {
            val id = String(source.readNBytes(4), Charsets.US_ASCII)
            val size = littleInt(source.readNBytes(4))
            assertTrue(size >= 0 && size <= source.available())
            val chunk = source.readNBytes(size)
            if (size % 2 != 0) assertEquals(0, source.readUnsignedByte())
            when (id) {
                "fmt " -> {
                    val format = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)
                    assertEquals(1, format.short.toInt()); assertEquals(1, format.short.toInt())
                    assertEquals(16000, format.int); assertEquals(32000, format.int)
                    assertEquals(2, format.short.toInt()); assertEquals(16, format.short.toInt())
                    formatVerified = true
                }
                "data" -> { assertNull(pcm); pcm = chunk }
            }
        }
        assertTrue(formatVerified)
        val samples = checkNotNull(pcm)
        assertEquals(226560, samples.size)
        return CapturedPcm(samples, samples.size)
    }
    private fun assertNoStoredAudio(context: android.content.Context) {
        for (root in listOf(context.filesDir, context.noBackupFilesDir, context.cacheDir)) {
            assertFalse("No capture file may be created in ${root.name}", root.walkTopDown().any {
                it.isFile && it.extension.lowercase(java.util.Locale.ROOT) in setOf("wav", "pcm", "raw")
            })
        }
    }
    private fun littleInt(bytes: ByteArray): Int = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).int
}
