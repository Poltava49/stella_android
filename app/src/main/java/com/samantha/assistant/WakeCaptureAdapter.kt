package com.samantha.assistant

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import com.samantha.core.RouteSelection
import com.samantha.core.UseCompletion
import java.util.concurrent.atomic.AtomicBoolean

/** Audio-lane resource ledger. The coordinator retains both lease and readiness authority. */
internal class WakeCaptureAdapter(
    context: Context,
    private val audio: Handler,
    private val control: Handler,
    private val identity: StreamIdentity,
    private val fence: StreamFence,
    private val owner: Long,
    private val selection: RouteSelection,
    private val factory: CaptureBackendFactory,
    private val queue: WakeStreamQueue,
    private val checks: WakeStreamChecks,
    private val clock: () -> Long,
    private val onObservation: (Observation) -> Unit,
    private val onBlock: () -> Unit,
    private val onFailure: (Throwable?) -> Unit,
) {
    internal data class Observation(
        val beginMs: Long,
        val endMs: Long,
        val recording: Boolean,
        val sessionId: Int,
        val configuration: CaptureConfiguration?,
        val routedInput: CapturePort?,
        val communicationOutput: CapturePort?,
        val activeConfigurations: List<CaptureConfiguration>,
    )
    internal data class Cleanup(val release: CaptureRelease, val failures: List<Throwable>)

    private val context = context.applicationContext
    private val stopping = AtomicBoolean(false)
    private var started = false
    private var operationDepth = 0
    private var captureSlotOwned = false
    private var backend: CaptureRouteBackend? = null
    private var recorder: CaptureRecorder? = null
    private var reader: Pcm16ByteReader? = null
    private var previousMode: Int? = null
    private var modeAttempted = false
    private var focusAttempted = false
    private var devicesAttempted = false
    private var communicationAttempted = false
    private var selectionAttempted = false
    private var unknownAcquisition = false
    private var failureNotified = false
    private var cleanupResult: Cleanup? = null
    private val failures = ArrayList<Throwable>()
    @Volatile private var latest: Observation? = null

    init {
        require(identity === fence.identity)
        require(audio === AudioRuntime.handler)
        require(audio.looper !== control.looper)
    }

    /** Immutable raw reports only; no snapshot grants execution or physical pairing. */
    fun snapshot(): Observation? = latest

    private fun onAudio() {
        check(Looper.myLooper() === audio.looper) { "Wake capture requires its audio lane" }
    }

    private fun live(): Boolean = !stopping.get() && !fence.revoked &&
        AudioRuntime.ownership.canExecute(owner)

    /** Install every returned handle in its ledger before finishUse observes revocation. */
    private fun <T> operation(action: () -> T): T {
        check(live()) { "Wake audio access revoked" }
        val attempt = AudioRuntime.ownership.beginUse(owner)
            ?: throw IllegalStateException("Wake audio admission denied")
        var primary: Throwable? = null
        operationDepth++
        try { return action() }
        catch (error: Throwable) { primary = error; throw error }
        finally {
            val completion = try { AudioRuntime.ownership.finishUse(attempt) }
                finally { operationDepth-- }
            if (primary == null && (completion != UseCompletion.CURRENT || !live())) {
                throw IllegalStateException("Wake audio operation revoked")
            }
        }
    }

    private fun postControl(action: () -> Unit) {
        val posted = try { control.post(action) } catch (_: Throwable) { false }
        // Missing delivery cannot be turned into a successful cleanup/readiness acknowledgement.
        if (!posted) RuntimeAdmission.requestQuarantineUnknown()
    }

    private fun remember(error: Throwable) {
        if (failures.none { it === error }) failures.add(error)
    }

    private fun fail(error: Throwable) {
        onAudio()
        remember(error)
        stopping.set(true)
        fence.revoke()
        latest = null
        audio.removeCallbacks(poll)
        if (!failureNotified) {
            failureNotified = true
            postControl { onFailure(error) }
        }
        // A platform callback may reenter while operation/read still owns its slot.
        // Queue teardown behind the current audio command, never close an in-flight handle.
        val posted = try { audio.post { cleanup() } }
            catch (dispatch: Throwable) { remember(dispatch); false }
        if (!posted) RuntimeAdmission.requestQuarantineUnknown()
    }

    fun start() {
        onAudio()
        check(!started) { "Wake capture already started" }
        started = true
        try {
            check(live())
            operation {
                unknownAcquisition = true
                backend = factory.create(context, audio)
                unknownAcquisition = false
            }
            val own = checkNotNull(backend)
            val outputs = operation { own.communicationOutputs() }
            val selected = outputs.singleOrNull { it.id == selection.output.id && it.sink }
                ?: throw IllegalStateException("Selected wake output unavailable")
            operation { previousMode = own.mode() }
            operation { modeAttempted = true; own.setMode(AudioManager.MODE_IN_COMMUNICATION) }
            check(operation {
                focusAttempted = true
                own.requestFocus { change ->
                    onAudio()
                    if (change < 0 && live()) fail(IllegalStateException("Wake audio focus lost"))
                }
            }) { "Wake audio focus denied" }
            operation {
                devicesAttempted = true
                own.registerDevices {
                    onAudio()
                    if (live()) scheduleObservation()
                }
            }
            operation {
                communicationAttempted = true
                own.registerCommunication {
                    onAudio()
                    if (live()) scheduleObservation()
                }
            }
            check(operation { selectionAttempted = true; own.selectOutput(selected) }) {
                "Wake output selection denied"
            }
            val minimum = operation { own.minimumBufferBytes() }
            check(minimum > 0) { "Wake recording buffer unavailable" }
            operation {
                unknownAcquisition = true
                recorder = own.reserveRecorder()
                unknownAcquisition = false
            }
            val active = checkNotNull(recorder)
            reader = active as? Pcm16ByteReader
                ?: throw UnsupportedOperationException("Wake recorder lacks PCM16 byte capability")
            operation { active.construct(maxOf(minimum, 3200)) }
            check(operation { active.initialized() }) { "Wake recorder not initialized" }
            operation { active.start() }
            scheduleObservation()
        } catch (error: Throwable) { fail(error) }
    }

    private fun observe(): Observation {
        val begin = clock()
        check(begin >= 0)
        val own = checkNotNull(backend)
        val active = checkNotNull(recorder)
        val recording = operation { active.recording() }
        val sessionId = operation { active.sessionId() }
        val configuration = operation { active.ownConfiguration() }
        val input = operation { active.routedInput() }
        val output = operation { own.communicationOutput() }
        val configurations = operation { own.activeConfigurations().toList() }
        val end = clock()
        check(end >= begin)
        val observation = Observation(begin, end, recording, sessionId, configuration,
            input, output, configurations)
        latest = observation
        postControl { onObservation(observation) }
        return observation
    }

    private fun scheduleObservation() {
        onAudio()
        if (!live()) return
        audio.removeCallbacks(poll)
        check(audio.post(poll)) { "Wake audio poll rejected" }
    }

    private val poll = object : Runnable {
        override fun run() {
            onAudio()
            if (!live()) { cleanup(); return }
            var bytes: ByteArray? = null
            var captureOwned = false
            try {
                observe()
                val before = checks.captureAdmission(identity)
                check(live() && before != StreamCaptureAdmission.DENIED) { "Wake capture access lost" }
                val buffer = queue.acquireCapture(identity)
                    ?: throw IllegalStateException("Wake PCM pool unavailable")
                bytes = buffer
                captureOwned = true
                captureSlotOwned = true
                check(buffer.size == 3200) { "Wake PCM slot has invalid capacity" }
                val count = operation { checkNotNull(reader).readPcm16(buffer, 0, 3200) }
                check(count in 0..3200 && count % 2 == 0) { "Invalid wake PCM byte count" }
                observe()
                val after = checks.captureAdmission(identity)
                check(live() && after != StreamCaptureAdmission.DENIED) { "Wake capture read became stale" }
                if (before == StreamCaptureAdmission.PROBE || after == StreamCaptureAdmission.PROBE || count == 0) {
                    buffer.fill(0)
                } else {
                    when (queue.offer(identity, buffer, count)) {
                        StreamOffer.QUEUED -> {
                            captureOwned = false
                            captureSlotOwned = false
                            postControl { onBlock() }
                        }
                        StreamOffer.PROBE_WIPED -> Unit
                        StreamOffer.REJECTED_WIPED -> throw IllegalStateException("Wake PCM queue rejected block")
                    }
                }
            } catch (error: Throwable) {
                // The in-flight read has returned before this lane can settle its CAPTURE slot.
                fail(error)
            } finally {
                if (captureOwned) {
                    val own = checkNotNull(bytes)
                    own.fill(0)
                    try { queue.releaseCapture(identity, own); captureSlotOwned = false }
                    catch (error: Throwable) { fail(error) }
                }
            }
            if (live()) {
                if (!audio.postDelayed(this, 100)) fail(IllegalStateException("Wake audio poll rejected"))
            }
        }
    }

    /** Caller revokes immediately, then audio FIFO orders cleanup behind any held read/acquisition. */
    fun requestStop(onComplete: (Cleanup) -> Unit): Boolean {
        stopping.set(true)
        fence.revoke()
        latest = null
        return try {
            audio.post {
                val result = cleanup()
                postControl { onComplete(result) }
            }
        } catch (_: Throwable) { false }
    }

    /** Audio FIFO barrier only. It never releases a shared owner or acknowledges decoder cleanup. */
    fun cleanup(): Cleanup {
        onAudio()
        check(operationDepth == 0) { "Wake operation still in flight" }
        cleanupResult?.let { return it }
        stopping.set(true)
        fence.revoke()
        latest = null
        audio.removeCallbacks(poll)
        var confirmed = !unknownAcquisition && !captureSlotOwned
        fun attempt(action: () -> Unit) {
            try { action() } catch (error: Throwable) { confirmed = false; remember(error) }
        }
        recorder?.let { own ->
            attempt { if (own.release() != CaptureRelease.CONFIRMED) confirmed = false }
        }
        recorder = null
        reader = null
        backend?.let { own ->
            if (devicesAttempted) attempt { own.unregisterDevices() }
            if (communicationAttempted) attempt { own.unregisterCommunication() }
            if (selectionAttempted) attempt { own.clearOutput() }
            if (modeAttempted) previousMode?.let { previous -> attempt { own.setMode(previous) } }
            if (focusAttempted) attempt { if (!own.abandonFocus()) confirmed = false }
        }
        // Preserve original error identities in an immutable snapshot, including disabled suppression.
        val result = Cleanup(if (confirmed) CaptureRelease.CONFIRMED else CaptureRelease.UNKNOWN,
            java.util.Collections.unmodifiableList(ArrayList(failures)))
        cleanupResult = result
        return result
    }
}
