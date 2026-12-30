package com.samantha.assistant

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import com.samantha.core.RouteSelection
import com.samantha.core.UseAttempt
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
    private val generation: Long,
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
    private val stopRequested = AtomicBoolean(false)
    private class OwnStopCancellation : RuntimeException(null, null, false, false)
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
    private val communicationLock = Any()
    @Volatile private var communication: WakeOwnCommunicationObservation? = null

    init {
        require(generation > 0)
        require(owner > 0)
        require(identity === fence.identity)
        require(audio === AudioRuntime.handler)
        require(audio.looper !== control.looper)
    }

    /** Immutable raw reports only; no snapshot grants execution or physical pairing. */
    fun snapshot(): Observation? = if (live()) latest else null

    /** The immutable ledger reports only this incarnation's actual operations. */
    fun communicationSnapshot(): WakeOwnCommunicationObservation? {
        val observed = communication ?: return null
        if (live()) return observed
        return observed.copy(stage = if (stopping.get()) WakeOwnModeStage.STOPPING
            else WakeOwnModeStage.FAILED, modeSetConfirmed = false, focusGranted = false,
            inFlight = null, capture = null)
    }

    private fun publishCommunication(
        stage: WakeOwnModeStage? = null,
        inFlight: UseAttempt? = null,
        capture: Observation? = latest,
        modeConfirmed: Boolean? = null,
        focusGranted: Boolean? = null,
    ) = synchronized(communicationLock) {
        val previous = communication
        val nextStage = stage ?: previous?.stage ?: return@synchronized
        // A late return on audio must not resurrect a proof revoked by control.
        if (stopping.get() || fence.revoked) return@synchronized
        communication = WakeOwnCommunicationObservation(generation, owner, identity, fence,
            selection, nextStage, modeConfirmed ?: previous?.modeSetConfirmed ?: false,
            focusGranted ?: previous?.focusGranted ?: false, inFlight, capture)
    }

    private fun revokeCommunication(stage: WakeOwnModeStage) = synchronized(communicationLock) {
        communication = communication?.copy(stage = stage, modeSetConfirmed = false,
            focusGranted = false, inFlight = null, capture = null)
    }

    private fun onAudio() {
        check(Looper.myLooper() === audio.looper) { "Wake capture requires its audio lane" }
    }

    private fun live(): Boolean = !stopping.get() && !fence.revoked &&
        AudioRuntime.ownership.canExecute(owner)

    /** Install every returned handle in its ledger before finishUse observes revocation. */
    private fun <T> operation(
        stage: WakeOwnModeStage? = null,
        onCurrent: () -> Unit = {},
        action: () -> T,
    ): T {
        check(live()) { "Wake audio access revoked" }
        val attempt = AudioRuntime.ownership.beginUse(owner)
            ?: throw IllegalStateException("Wake audio admission denied")
        var primary: Throwable? = null
        operationDepth++
        try {
            publishCommunication(stage = stage, inFlight = attempt)
            return action()
        }
        catch (error: Throwable) { primary = error; throw error }
        finally {
            var completion: UseCompletion? = null
            try { completion = AudioRuntime.ownership.finishUse(attempt) }
            finally {
                operationDepth--
                if (primary != null || completion != UseCompletion.CURRENT || !live()) {
                    revokeCommunication(WakeOwnModeStage.FAILED)
                } else {
                    onCurrent()
                    publishCommunication()
                }
            }
            if (primary == null && completion != UseCompletion.CURRENT) {
                throw IllegalStateException("Wake audio operation revoked")
            }
            // Only a successful, settled own operation may turn explicit Stop into cancellation.
            // Backend/finish/owner/guard failures never acquire this private type.
            if (primary == null && stopRequested.get() && !failureNotified &&
                AudioRuntime.ownership.canExecute(owner)) throw OwnStopCancellation()
            if (primary == null && !live()) {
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
        revokeCommunication(WakeOwnModeStage.FAILED)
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
            val selected = operation {
                own.communicationOutputs().singleOrNull { it.id == selection.output.id && it.sink }
                    ?: throw IllegalStateException("Selected wake output unavailable")
            }
            operation {
                previousMode = own.mode()
                check(previousMode == AudioManager.MODE_NORMAL) { "Wake initial audio mode interrupted" }
            }
            operation(stage = WakeOwnModeStage.MODE_SETTING, onCurrent = {
                publishCommunication(stage = WakeOwnModeStage.MODE_CONFIRMED, modeConfirmed = true)
            }) { modeAttempted = true; own.setMode(AudioManager.MODE_IN_COMMUNICATION) }
            operation(stage = WakeOwnModeStage.FOCUS_REQUESTING, onCurrent = {
                publishCommunication(stage = WakeOwnModeStage.CAPTURE_STARTING, focusGranted = true)
            }) {
                focusAttempted = true
                check(own.requestFocus { change ->
                    onAudio()
                    if (change < 0 && live()) fail(IllegalStateException("Wake audio focus lost"))
                }) { "Wake audio focus denied" }
            }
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
            operation {
                selectionAttempted = true
                check(own.selectOutput(selected)) { "Wake output selection denied" }
            }
            val minimum = operation {
                own.minimumBufferBytes().also { check(it > 0) { "Wake recording buffer unavailable" } }
            }
            operation {
                unknownAcquisition = true
                recorder = own.reserveRecorder()
                unknownAcquisition = false
            }
            val active = checkNotNull(recorder)
            reader = active as? Pcm16ByteReader
                ?: throw UnsupportedOperationException("Wake recorder lacks PCM16 byte capability")
            operation { active.construct(maxOf(minimum, 3200)) }
            operation { check(active.initialized()) { "Wake recorder not initialized" } }
            operation { active.start() }
            publishCommunication(stage = WakeOwnModeStage.PROBING)
            scheduleObservation()
        } catch (_: OwnStopCancellation) {
            // requestStop already queued teardown behind this settled audio operation.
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
        val configurations = operation {
            java.util.Collections.unmodifiableList(ArrayList(own.activeConfigurations()))
        }
        val end = clock()
        check(end >= begin)
        val observation = Observation(begin, end, recording, sessionId, configuration,
            input, output, configurations)
        check(live()) { "Wake capture observation revoked" }
        val config = observation.configuration
        // Missing initial reports may be probed within the coordinator's unchanged setup budget.
        // Known contradictions fail immediately; confirmed capture never falls back to setup.
        check(config == null || (!config.silenced && config.sessionId == sessionId)) {
            "Wake capture configuration invalid"
        }
        check(input == null || (input.source && input.id == selection.input.id)) {
            "Wake capture input changed"
        }
        check(output == null || (output.sink && output.id == selection.output.id)) {
            "Wake capture output changed"
        }
        check(config?.input == null || input == null || config.input == input) {
            "Wake capture configuration route conflict"
        }
        val ownConfigurations = configurations.filter { it.sessionId == sessionId }
        check(ownConfigurations.all { reported ->
            !reported.silenced && (config == null || reported == config) &&
                (reported.input == null || (reported.input.source &&
                    reported.input.id == selection.input.id &&
                    (input == null || reported.input == input))) &&
                reported == ownConfigurations.first()
        }) { "Wake capture active configuration conflict" }
        val full = recording && sessionId > 0 && config != null && config.input != null &&
            input != null && config.input == input && output != null &&
            ownConfigurations.size == 1 && ownConfigurations.single() == config
        check(full || communication?.stage != WakeOwnModeStage.CONFIRMED) {
            "Wake confirmed capture report lost"
        }
        latest = observation
        publishCommunication(stage = if (full) WakeOwnModeStage.CONFIRMED
            else WakeOwnModeStage.PROBING, capture = observation)
        postControl { if (live()) onObservation(observation) }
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
                val count = operation {
                    val returned = checkNotNull(reader).readPcm16(buffer, 0, 3200)
                    check(returned in 0..3200 && returned % 2 == 0) { "Invalid wake PCM byte count" }
                    returned
                }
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
            } catch (_: OwnStopCancellation) {
                // The finally block still wipes and releases this exact settled CAPTURE slot.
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
        stopRequested.set(true)
        stopping.set(true)
        revokeCommunication(WakeOwnModeStage.STOPPING)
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
        revokeCommunication(WakeOwnModeStage.STOPPING)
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
