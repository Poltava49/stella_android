package com.samantha.assistant

import android.app.Activity
import android.app.Application
import android.os.Looper
import com.samantha.core.MemoryEffectBoundary
import com.samantha.core.MemoryEffectDecision
import com.samantha.core.FullSpeechSession
import com.samantha.core.AudioKind
import com.samantha.core.CommandIntent
import com.samantha.core.DictationSession
import com.samantha.core.RouteRole
import com.samantha.core.RouteEnumeration
import com.samantha.core.RouteSelection
import com.samantha.core.RouteSelectionAuthority
import com.samantha.core.RouteSelectionResult
import com.samantha.core.UseCompletion
import com.samantha.core.WebSearchController
import com.samantha.core.WebSearchQuery
import com.samantha.core.WakeServiceSessionPolicy as WakePolicy
import java.security.MessageDigest
import java.util.IdentityHashMap
import java.util.Locale

/** Actual cycle policy patch by stream99_process; leaf implementations retain their own authority. */
internal class ServiceVoiceCycleCoordinator(
    application: Application,
    private val lanes: WakeLanes,
    private val selections: RouteSelectionAuthority,
    ports: ServiceVoiceCyclePortsFactory,
) {
    private enum class Phase {
        STARTING, WAKE, WAKE_CLEANUP, COMMAND, PREVIEW_CONFIRM, PREVIEW,
        SEND_CONFIRM, SEARCH, SPEAK_CONFIRM, SPEAK, MEMORY_REVIEW, MEMORY_IO, MEMORY_RESULTS, MEMORY_READ, STOPPING, OFF, ERROR,
    }
    private enum class Kind { WAKE, CAPTURE, PROMPT, PREVIEW, SEARCH, SPEAK, MEMORY_UI, MEMORY_IO, MEMORY_READ }
    private class Session : ServiceVoiceSession
    private class Turn : ServiceVoiceTurn
    private class Effect : ServiceVoiceEffectPermit
    private class Current(val session: Session, val turn: Turn, val lookup: Long,
        val selection: RouteSelection, val activity: Activity, val cycleDeadline: Long, var phaseDeadline: Long) {
        var phase = Phase.STARTING
        var revoked = false
        var reason: ServiceVoiceStop? = null
        var host: ServiceVoiceServiceHost? = null
        var wakeLookup: Long? = null
        var wakeGeneration: Long? = null
        var active: Registration? = null
        var memoryRequest: MemoryRequest? = null
        var memoryUi: Registration? = null
        var memorySelection: ServiceMemorySelection? = null
        var query: Query? = null
        var result: Result? = null
        var configRevision: Long? = null
        var cleanupAnchor: Long? = null
        var cleanupDeadline: Long? = null
        var unknown = false
        var quarantineRequested = false
        val failures = arrayOfNulls<Throwable>(7)
        fun remember(failure: Throwable, slot: Int) { if (failures[slot] == null) failures[slot] = failure }
    }
    private class Registration(val owner: Current, val kind: Kind, val phase: Phase,
        val capture: ServiceVoiceCapture? = null, val afterPrompt: ServiceVoiceCapture? = null) :
        ServiceVoiceRegistration {
        var entered = false
        var memoryOffered = false
        var retired = false
        var done = false
        var reservation: DictationServiceReservation? = null
        var outcome: Any? = null
        var pendingCapture: CaptureObservation? = null
        var permit: Permit? = null
        var request: WebSearchController.Request? = null
        var modeResource: ServiceVoiceModeResource? = null
        var speechSession: com.samantha.core.FullSpeechSession? = null
    }
    // Coordinator-owned semantic decision captured while the actual publication guard is active.
    // Never retain/re-read the actual owner's clearable result or proposal after its callback.
    private class CaptureObservation(val known: Boolean, val current: Boolean,
        val query: Query?, val confirmation: Boolean, val acknowledgedAt: Long?, val memory: CommandIntent? = null)
    private class AccessObservation(val phase: Phase, val facts: WakeAccessFacts?,
        val context: OwnModeContext? = null, val confirmed: Boolean = false)
    private class Permit(val registration: Registration, val identity: Effect,
        val kind: ServiceVoiceEffect, val payload: Payload, val deadline: Long) {
        var consumed = false
    }
    private abstract class Payload(val owner: Current, text: String) {
        var text: String? = text
        val length: Int
        val digest: String
        init {
            val bytes = text.toByteArray(Charsets.UTF_8)
            try {
                length = bytes.size
                digest = MessageDigest.getInstance("SHA-256").digest(bytes)
                    .joinToString("") { "%02x".format(it.toInt() and 255) }
            } finally { bytes.fill(0) }
        }
    }
    private inner class Query(owner: Current, text: String) : Payload(owner, text), ServiceVoiceQuery {
        override val utf8Sha256 get() = digest
        override val utf8Length get() = length
        override fun readText(): String? = synchronized(lock) {
            text.takeIf { current === owner && !owner.revoked && owner.query === this }
        }
    }
    private inner class Result(owner: Current, text: String) : Payload(owner, text), ServiceVoiceResult {
        override val utf8Sha256 get() = digest
        override val utf8Length get() = length
        override fun readText(): String? = synchronized(lock) {
            text.takeIf { current === owner && !owner.revoked && owner.result === this }
        }
    }
    private inner class CaptureAccess(private val registration: Registration) : ServiceVoiceCaptureAccess {
        override fun permits(session: DictationSession, owner: Long): Boolean {
            val c = synchronized(lock) {
                val own = live(registration) ?: return false
                val actual = registration.reservation ?: return false
                if (actual.session !== session || actual.owner != owner) return false
                own
            }
            return access(c) && synchronized(lock) {
                live(registration) === c && registration.reservation?.let {
                    it.session === session && it.owner == owner
                } == true
            }
        }
    }
    /** Issued only from an actual addressed adapter read, never from snapshot/claimed owner data. */
    private inner class OwnModeContext(private val r: Registration,
        override val observation: ServiceVoiceModeObservation,
        private val expectedPhase: Phase,
        override val cycleDeadlineMs: Long,
        override val phaseDeadlineMs: Long) : ServiceVoiceOwnModeContext {
        private val c = r.owner
        private val session = c.session
        private val turn = c.turn
        override val registration: ServiceVoiceRegistration get() = r
        override val selection: RouteSelection get() = c.selection
        override val selections: RouteSelectionAuthority get() = this@ServiceVoiceCycleCoordinator.selections
        private fun bound(): Boolean = live(r) === c && c.session === session && c.turn === turn &&
            c.phase == expectedPhase && c.cycleDeadline == cycleDeadlineMs && c.phaseDeadline == phaseDeadlineMs &&
            r.modeResource === observation.resource &&
            lastTime?.let { it < cycleDeadlineMs && it < phaseDeadlineMs } == true
        // Called only under the coordinator monitor; no source/authority/clock reads.
        fun matchesPrivateLedger(): Boolean = bound()
        override fun isCurrent(): Boolean {
            if (!synchronized(lock) { bound() }) return false
            // Addressed producer getter only: no clock, framework reads, use/admission or effects.
            val latest = try { sourceMode(r) } catch (failure: Throwable) {
                remember(c, failure, 5)
                if (failure is Error) throw failure
                return false
            } ?: return false
            return synchronized(lock) { bound() && sameMode(r, latest) &&
                latest.resource === observation.resource && latest.owner == observation.owner && !latest.lost &&
                latest.stage !in setOf(ServiceVoiceModeStage.REVOKED, ServiceVoiceModeStage.STOPPING,
                    ServiceVoiceModeStage.CLOSED) }
        }
    }
    private fun sourceMode(r: Registration): ServiceVoiceModeObservation? = when (r.kind) {
        Kind.CAPTURE -> ports.capture.readMode(r)
        Kind.MEMORY_READ -> ports.memoryUi.readMode(r)
        Kind.PROMPT, Kind.PREVIEW, Kind.SPEAK -> ports.speech.readMode(r)
        else -> null
    }
    /** Must be called under the private policy lock; no producer/authority calls here. */
    private fun sameMode(r: Registration, view: ServiceVoiceModeObservation): Boolean {
        if (view.registration !== r || view.selection !== r.owner.selection ||
            r.modeResource !== view.resource || view.lost) return false
        return when (view) {
            is ServiceVoiceCaptureModeObservation -> r.kind == Kind.CAPTURE &&
                r.reservation === view.reservation && view.owner == view.reservation.owner
            is ServiceVoiceOutputModeObservation -> r.kind in setOf(Kind.PROMPT, Kind.PREVIEW, Kind.SPEAK, Kind.MEMORY_READ) &&
                r.speechSession === view.session
        }
    }
    private fun modeContext(r: Registration): OwnModeContext? {
        if (synchronized(lock) { live(r) == null }) return null
        val view = read(r.owner, 5) { sourceMode(r) } ?: return null
        return synchronized(lock) {
            if (live(r) == null || view.registration !== r || view.selection !== r.owner.selection || view.lost) return null
            // Capture was already bound before start. Output's owner reader verifies the real pending
            // Record/Work/session before exposing it; a caller-supplied session is never learned here.
            if (view is ServiceVoiceCaptureModeObservation && r.reservation !== view.reservation) return null
            if (view is ServiceVoiceOutputModeObservation) {
                if (r.kind == Kind.MEMORY_READ) r.entered = true
                if (r.speechSession == null) r.speechSession = view.session
                else if (r.speechSession !== view.session) return null
            }
            if (r.modeResource == null) r.modeResource = view.resource
            if (!sameMode(r, view)) return null
            OwnModeContext(r, view, r.owner.phase, r.owner.cycleDeadline, r.owner.phaseDeadline)
        }
    }
    private val app = application
    private val lock = Any()
    private var current: Current? = null
    private var lookupCounter = 0L
    private var lastTime: Long? = null
    private var sticky = false
    private var terminalReason: ServiceVoiceStop? = null
    // Live authorization and addressed late cleanup are deliberately different ledgers.
    private val records = IdentityHashMap<ServiceVoiceRegistration, Registration>()
    private val permits = IdentityHashMap<ServiceVoiceEffectPermit, Permit>()
    // Keep an accepted host addressed through its actual destruction, including retired cleanup.
    private val acceptedHosts = IdentityHashMap<ServiceVoiceServiceHost, Current>()

    private val commit = object : ServiceVoiceEffectCommitGate {
        override fun consumeSearch(registration: ServiceVoiceRegistration,
            request: WebSearchController.Request, permit: ServiceVoiceEffectPermit): Boolean =
            consume(registration, permit, ServiceVoiceEffect.SEARCH_SEND, request.query.value, request)
        override fun consumeSpeech(registration: ServiceVoiceRegistration,
            text: String, permit: ServiceVoiceEffectPermit): Boolean {
            val kind = synchronized(lock) { permits[permit]?.kind } ?: return false
            if (kind != ServiceVoiceEffect.QUERY_PREVIEW && kind != ServiceVoiceEffect.RESULT_SPEECH) return false
            return consume(registration, permit, kind, text, null)
        }
    }
    private val observer = object : ServiceVoicePhaseObserver, ServiceMemoryObserver {
        override fun uiAction(registration: ServiceVoiceRegistration, action: ServiceMemoryUiAction) = memoryAction(registration, action)
        override fun memorySettled(registration: ServiceVoiceRegistration, completion: ServiceMemoryCompletion) = memoryOutcome(registration, completion)
        override fun readSettled(registration: ServiceVoiceRegistration) = memoryReadOutcome(registration)
        override fun wakeSettled(registration: ServiceVoiceRegistration) = wakeOutcome(registration)
        override fun dictationSettled(registration: ServiceVoiceRegistration,
            outcome: DictationServiceOutcome) = captureOutcome(registration, outcome)
        override fun searchSettled(registration: ServiceVoiceRegistration) = searchOutcome(registration)
        override fun outputSettled(registration: ServiceVoiceRegistration) = outputOutcome(registration)
        override fun interrupted(registration: ServiceVoiceRegistration, reason: ServiceVoiceStop) {
            val c = synchronized(lock) { records[registration]?.let { live(it) } } ?: return
            stopOwned(c, reason)
        }
    }
    // Reentrant factory callbacks find empty ledgers. No clock or effect port is called by factory wiring.
    private val ports = ports.create(commit, observer)
    private inner class WakeBinding : ServiceVoiceWakeBinding {
        override val registration: ServiceVoiceRegistration? get() = synchronized(lock) {
            current?.active?.takeIf { it.kind == Kind.WAKE && live(it) != null }
        }
        override val observer: ServiceVoicePhaseObserver get() = this@ServiceVoiceCycleCoordinator.observer
    }
    private val binding = WakeBinding()
    private val sharedWakeLeaves = this.ports.wake.capture === this.ports.captureBackend &&
        this.ports.wake.native === this.ports.wakeNative
    private val wake = WakeCoordinator(app, lanes, this.ports.wake.copy(platform = boundWakePlatform()), selections,
        service = binding)

    private fun boundWakePlatform(): WakePlatformPort = object : WakeOwnModePlatformPort {
        override fun accessFacts(): WakeAccessFacts = ports.wake.platform.accessFacts()
        override fun accessFacts(current: WakeOwnModeContext?): WakeModeAccessFacts {
            val actual = ports.wake.platform
            return if (actual is WakeOwnModePlatformPort) actual.accessFacts(current)
            else WakeModeAccessFacts(actual.accessFacts(), WakeModeClassification.UNKNOWN)
        }
        override fun routes(): RouteEnumeration = ports.wake.platform.routes()
        override fun startService(requestId: Long) {
            // Only the actual wake owner can identify a legacy admitted Run. Absence of a cycle
            // is never a fallback for stale service requests.
            if (wake.isLegacyServiceStart(requestId)) {
                ports.wake.platform.startService(requestId)
                return
            }
            val c = synchronized(lock) {
                val own = current ?: return
                val r = own.active ?: return
                if (live(r) !== own || r.kind != Kind.WAKE || own.wakeLookup != null) return
                own.wakeLookup = requestId
                own
            }
            try { ports.platform.startService(c.lookup) }
            catch (failure: Throwable) { failed(c, failure, 0) }
        }
    }

    val legacyWakeCoordinator: WakeCoordinator get() = wake
    fun routes(): RouteEnumeration = wake.routes()
    fun select(inputId: Int, outputId: Int): RouteSelectionResult = wake.select(inputId, outputId)
    fun snapshot(): ServiceVoiceCycleSnapshot = synchronized(lock) {
        val c = current
        ServiceVoiceCycleSnapshot(c?.phase?.name ?: if (sticky) Phase.ERROR.name else Phase.OFF.name,
            c?.reason ?: terminalReason, c != null)
    }
    fun startFromVisibleUi(activity: Activity, selection: RouteSelection): ServiceVoiceSession? {
        if (Looper.myLooper() !== lanes.main.looper) return null
        if (synchronized(lock) { current != null || sticky } || !sharedWakeLeaves) return null
        val facts = ports.platform.observeVisible(activity)
        if (facts.foreground != WakePolicy.Foreground.RESUMED || facts.lock != WakePolicy.Lock.UNLOCKED ||
            facts.screen != WakePolicy.Screen.INTERACTIVE || facts.permissions != WakePolicy.Permissions.READY ||
            facts.notifications != WakePolicy.Notifications.READY || facts.interruption != WakePolicy.Interruption.CLEAR ||
            !selections.isCurrent(selection) || RuntimeAdmission.isQuarantined() ||
            AudioRuntime.isBusy() || InferenceRuntime.isBusy()) return null
        val now = initialTime() ?: return null
        if (!fresh(facts, now)) return null
        val c = synchronized(lock) {
            if (current != null || sticky || lookupCounter == Long.MAX_VALUE) return null
            val cycle = checked(now, 900000L) ?: return null
            val startup = checked(now, 30000L) ?: return null
            Current(Session(), Turn(), ++lookupCounter, selection, activity, cycle, minOf(startup, cycle)).also {
                current = it
                register(it, Kind.WAKE)
            }
        }
        val r = checkNotNull(c.active)
        synchronized(lock) { r.entered = true }
        try {
            if (wake.enableFromVisibleUi(selection, true) != WakeEnableResult.REQUESTED) {
                synchronized(lock) { r.done = true }
                stopOwned(c, ServiceVoiceStop.ADMISSION)
                return null
            }
            // The retained actual wake owner keeps its original startup/listening/native deadlines.
            // Cycle watches its parent cap without renewing or duplicating those child deadlines.
            synchronized(lock) {
                if (current === c && !c.revoked && (c.phase == Phase.STARTING || c.phase == Phase.WAKE))
                    c.phaseDeadline = c.cycleDeadline
            }
            schedule(c)
        } catch (failure: Throwable) { failed(c, failure, 0); return null }
        return c.session
    }

    fun serviceStarted(lookupId: Long, host: ServiceVoiceServiceHost) {
        if (Looper.myLooper() !== lanes.main.looper) return
        val c = synchronized(lock) {
            current?.takeIf { it.lookup == lookupId && !it.revoked && it.host == null &&
                it.wakeLookup != null && !acceptedHosts.containsKey(host) }
                ?.also { it.host = host; acceptedHosts[host] = it }
        }
        if (c == null) {
            // Never retire a current/retired accepted host on replay or a foreign lookup.
            val cycleAccepted = synchronized(lock) { acceptedHosts.containsKey(host) }
            val wakeAccepted = wake.isAcceptedServiceHost(host)
            if (!cycleAccepted && !wakeAccepted) {
                try { host.stopForegroundAndSelf() }
                catch (failure: Throwable) {
                    RuntimeAdmission.requestQuarantineUnknown()
                    if (failure is Error) throw failure
                }
            }
            return
        }
        try {
            val generation = wake.snapshot().generation
            synchronized(lock) { if (current === c) c.wakeGeneration = generation }
            wake.serviceStarted(checkNotNull(c.wakeLookup), host)
        } catch (failure: Throwable) { failed(c, failure, 0) }
    }
    fun serviceStop(lookupId: Long, host: ServiceVoiceServiceHost) {
        val c = synchronized(lock) { current?.takeIf { it.lookup == lookupId && it.host === host } } ?: return
        stopOwned(c, ServiceVoiceStop.NOTIFICATION)
    }
    fun serviceDestroyed(host: ServiceVoiceServiceHost) {
        val c = synchronized(lock) {
            val accepted = acceptedHosts.remove(host)
            current?.takeIf { it === accepted && it.host === host }
        } ?: return
        var fatal: Error? = null
        try { wake.serviceDestroyed(host) } catch (failure: Throwable) {
            remember(c, failure, 0)
            if (failure is Error) fatal = failure
        }
        stopOwned(c, ServiceVoiceStop.DESTROYED)
        fatal?.let { throw it }
    }
    fun stop(session: ServiceVoiceSession, reason: ServiceVoiceStop) {
        val c = synchronized(lock) { current?.takeIf { it.session === session } } ?: return
        stopOwned(c, reason)
    }
    internal fun stopForMemory() {
        val c = synchronized(lock) { current } ?: return
        stopOwned(c, ServiceVoiceStop.MEMORY)
    }
    internal fun stopFromVisibleUi(activity: Activity) {
        if (Looper.myLooper() !== lanes.main.looper) return
        val facts = ports.platform.observeVisible(activity)
        if (facts.foreground != WakePolicy.Foreground.RESUMED || !activity.hasWindowFocus()) return
        val c = synchronized(lock) { current } ?: return
        stopOwned(c, ServiceVoiceStop.UI)
    }
    private fun addressed(value: ServiceVoiceRegistration, vararg kinds: Kind): Registration? = synchronized(lock) {
        records[value]?.takeIf { !it.done && it.owner === current && it.kind in kinds }
    }
    private fun live(r: Registration): Current? = current?.takeIf {
        r.owner === it && !r.retired && !r.done && !it.revoked && it.active === r && phaseMatches(r, it)
    }
    private fun phaseMatches(r: Registration, c: Current): Boolean =
        if (r.kind == Kind.WAKE) c.phase == Phase.STARTING || c.phase == Phase.WAKE || c.phase == Phase.WAKE_CLEANUP
        else r.phase == c.phase
    private fun register(c: Current, kind: Kind, capture: ServiceVoiceCapture? = null,
        afterPrompt: ServiceVoiceCapture? = null): Registration =
        Registration(c, kind, c.phase, capture, afterPrompt).also { records[it] = it; c.active = it }
    private fun liveCompleted(r: Registration): Boolean = current === r.owner && !r.owner.revoked &&
        !r.retired && r.owner.active === r && phaseMatches(r, r.owner)

    private fun wakeOutcome(value: ServiceVoiceRegistration) {
        val r = addressed(value, Kind.WAKE) ?: return
        val result = read(r.owner, 0) { wake.takeServiceWakeOutcome(value) } ?: return
        val known = result.audioLease == ServiceVoiceLeaseSettlement.RELEASED &&
            result.inferenceLease == ServiceVoiceLeaseSettlement.RELEASED &&
            (result.audioCleanup == null || result.audioCleanup?.release == CaptureRelease.CONFIRMED) &&
            (result.decoderCleanup == null || result.decoderCleanup?.release == StreamRelease.CONFIRMED)
        val matched = known && result.audioCleanup != null && result.decoderCleanup != null && result.keyword?.let { exact(it, "саманта") } == true
        onControl(r.owner) {
            synchronized(lock) { if (r.done) return@onControl; r.outcome = result; r.done = known }
            if (!known) { stopOwned(r.owner, ServiceVoiceStop.ADMISSION, unknown = true); return@onControl }
            if (synchronized(lock) { liveCompleted(r) }) {
                if (!matched) stopOwned(r.owner, ServiceVoiceStop.ADMISSION)
                else {
                    synchronized(lock) { if (liveCompleted(r)) r.owner.phase = Phase.WAKE_CLEANUP }
                    beginCapture(r.owner, ServiceVoiceCapture.COMMAND)
                }
            } else finishIfSettled(r.owner)
        }
    }
    private fun beginCapture(c: Current, mode: ServiceVoiceCapture) {
        val now = time(c) ?: return
        if (!access(c) || expired(c, now)) return
        val r = synchronized(lock) {
            if (current !== c || c.revoked) return
            c.phase = when (mode) {
                ServiceVoiceCapture.COMMAND -> Phase.COMMAND
                ServiceVoiceCapture.PREVIEW_CONFIRM -> Phase.PREVIEW_CONFIRM
                ServiceVoiceCapture.SEND_CONFIRM -> Phase.SEND_CONFIRM
                ServiceVoiceCapture.SPEAK_CONFIRM -> Phase.SPEAK_CONFIRM
            }
            if (mode == ServiceVoiceCapture.COMMAND) c.phaseDeadline = c.cycleDeadline
            register(c, Kind.CAPTURE, mode)
        }
        effect(r) {
            val host = synchronized(lock) { c.host } ?: run { stopOwned(c, ServiceVoiceStop.DESTROYED); return@effect }
            val reservation = ports.capture.reserve(r, mode, c.selection, CaptureAccess(r), host)
            if (reservation == null) { stopOwned(c, ServiceVoiceStop.ADMISSION); return@effect }
            val pending = synchronized(lock) {
                r.reservation = reservation
                r.pendingCapture.also { r.pendingCapture = null }
            }
            if (synchronized(lock) { live(r) != null }) ports.capture.start(r) else ports.capture.stop(r)
            if (pending != null) onControl(c) { processCapture(r, pending) }
        }
    }
    private fun captureOutcome(value: ServiceVoiceRegistration, outcome: DictationServiceOutcome) {
        val r = addressed(value, Kind.CAPTURE) ?: return
        // The take occurs synchronously within #108's original guarded publication callback.
        val result = read(r.owner, 1) { ports.capture.takeOutcome(value, outcome) } ?: return
        // Read every borrowed field before actual acknowledgeDelivery clears its content.
        val known = result.cleanup == DictationServiceCleanup.KNOWN
        val completed = result.completion == UseCompletion.CURRENT
        val proposal = result.proposal
        val own = synchronized(lock) { live(r) != null }
        val query = if (own && known && completed && r.capture == ServiceVoiceCapture.COMMAND) {
            val intent = proposal?.intent as? CommandIntent.SearchWeb
            intent?.query?.let(WebSearchQuery::validate)?.let { Query(r.owner, it.value) }
        } else null
        val confirmation = own && known && completed && proposal != null && when (r.capture) {
            ServiceVoiceCapture.PREVIEW_CONFIRM -> exact(proposal.text, "повтори запрос")
            ServiceVoiceCapture.SEND_CONFIRM -> exact(proposal.text, "отправить поиск")
            ServiceVoiceCapture.SPEAK_CONFIRM -> exact(proposal.text, "озвучь результат")
            else -> false
        }
        // This timestamp observes the real callback, not a delayed control continuation. The actual
        // DictationSession.complete already enforced its original decode deadline before publication.
        val memory = if (own && known && completed && r.capture == ServiceVoiceCapture.COMMAND)
            proposal?.intent?.takeIf { it is CommandIntent.SaveNote || it is CommandIntent.SearchMemory } else null
        val observation = CaptureObservation(known, completed, query, confirmation, time(r.owner), memory)
        val pending = synchronized(lock) {
            if (r.reservation == null) {
                if (r.pendingCapture == null) r.pendingCapture = observation
                else observation.query?.text = null
                true
            } else false
        }
        if (!pending) onControl(r.owner) { processCapture(r, observation) }
    }
    private fun processCapture(r: Registration, observation: CaptureObservation) {
        val c = r.owner
        val eligible = synchronized(lock) {
            if (r.done || current !== c) { observation.query?.text = null; return }
            r.outcome = observation
            r.done = observation.known
            liveCompleted(r)
        }
        if (!observation.known) { observation.query?.text = null
            stopOwned(c, ServiceVoiceStop.ADMISSION, unknown = true); return }
        val acknowledgedAt = observation.acknowledgedAt
        if (!eligible || acknowledgedAt == null) { observation.query?.text = null; finishIfSettled(c); return }
        if (expired(c, acknowledgedAt) || !access(c)) { observation.query?.text = null; return }
        if (!observation.current) { observation.query?.text = null
            stopOwned(c, ServiceVoiceStop.ADMISSION); return }
        when (r.capture) {
            ServiceVoiceCapture.COMMAND -> {
                val memory = observation.memory
                if (memory != null) { beginMemory(c, memory, acknowledgedAt); return }
                val query = observation.query ?: run { stopOwned(c, ServiceVoiceStop.UI); return }
                prepareQuery(r, query)
            }
            ServiceVoiceCapture.PREVIEW_CONFIRM -> if (observation.confirmation)
                beginPayloadOutput(c, false, acknowledgedAt) else stopOwned(c, ServiceVoiceStop.UI)
            ServiceVoiceCapture.SEND_CONFIRM -> if (observation.confirmation)
                beginSearch(c, acknowledgedAt) else stopOwned(c, ServiceVoiceStop.UI)
            ServiceVoiceCapture.SPEAK_CONFIRM -> if (observation.confirmation)
                beginPayloadOutput(c, true, acknowledgedAt) else stopOwned(c, ServiceVoiceStop.UI)
            null -> stopOwned(c, ServiceVoiceStop.ADMISSION)
        }
    }

    private inner class MemoryRequest(val owner: Current, override val operation: ServiceMemoryOperation,
        var argument: String?) : ServiceMemoryRequest {
        override fun readArgument(): String? = if (memoryVisible(owner)) synchronized(lock) {
            argument.takeIf { current === owner && !owner.revoked && owner.memoryRequest === this }
        } else null
    }
    private inner class MemoryAccess(private val r: Registration) : ServiceMemoryAccess {
        override fun check(boundary: MemoryEffectBoundary): MemoryEffectDecision =
            if (synchronized(lock) { live(r) != null && r.kind == Kind.MEMORY_IO } && memoryVisible(r.owner))
                MemoryEffectDecision.CURRENT else MemoryEffectDecision.DENIED
    }
    private class MemoryMode(private val r: Registration) : ServiceVoiceOutputModeBinding {
        override val registration: ServiceVoiceRegistration get() = r
        override val selection: RouteSelection get() = r.owner.selection
    }
    private inner class ReadAccess(private val r: Registration, private val ui: Registration,
        private val selection: ServiceMemorySelection) : ServiceMemoryReadAccess {
        override val mode: ServiceVoiceOutputModeBinding = MemoryMode(r)
        override fun isCurrent(): Boolean {
            if (!synchronized(lock) { live(r) != null && r.owner.memoryUi === ui && r.owner.memorySelection === selection }) return false
            if (ports.memoryUi.readSelection(ui) !== selection) return false
            return memoryVisible(r.owner) && synchronized(lock) { live(r) != null && r.owner.memorySelection === selection }
        }
        override fun beforeSpeak(session: FullSpeechSession, chunk: String, utteranceId: String): Boolean {
            if (!isCurrent()) return false
            val observation = observeAccess(r.owner, requireConfirmed = true) ?: return false
            val view = observation.context?.observation as? ServiceVoiceOutputModeObservation ?: return false
            return view.session === session && observation.confirmed && isCurrent()
        }
    }
    /** Exact visible Start Activity is retained; no Activity launch or host migration. */
    private fun memoryVisible(c: Current): Boolean {
        if (synchronized(lock) { current !== c || c.revoked }) return false
        if ((ports.memoryUi as? AndroidServiceMemoryUiPort)?.isAttachedTo(c.activity) == false) {
            stopOwned(c, ServiceVoiceStop.PRIVACY); return false
        }
        val visible = read(c, 5) { ports.platform.observeVisible(c.activity) } ?: return false
        val observed = observeAccess(c) ?: return false
        val catalog = read(c, 5) { ports.platform.routes() } ?: return false
        val now = time(c) ?: return false
        val catalogValid = catalog.inputs.size <= 128 && catalog.outputs.size <= 128 &&
            catalog.inputs.all { it.role == RouteRole.INPUT } && catalog.outputs.all { it.role == RouteRole.OUTPUT } &&
            catalog.inputs.map { it.id }.distinct().size == catalog.inputs.size &&
            catalog.outputs.map { it.id }.distinct().size == catalog.outputs.size
        val allowed = catalogValid && catalog.inputs.contains(c.selection.input) && catalog.outputs.contains(c.selection.output) &&
            visible.foreground == WakePolicy.Foreground.RESUMED &&
            visible.lock == WakePolicy.Lock.UNLOCKED && visible.screen == WakePolicy.Screen.INTERACTIVE &&
            visible.permissions == WakePolicy.Permissions.READY && visible.notifications == WakePolicy.Notifications.READY &&
            fresh(visible, now) && observed.facts?.let { fresh(it, now) } != false &&
            selections.isCurrent(c.selection) && !RuntimeAdmission.isQuarantined()
        if (!allowed) stopOwned(c, ServiceVoiceStop.PRIVACY)
        return allowed && synchronized(lock) { current === c && !c.revoked }
    }
    internal fun attachMemoryUi(activity: Activity, layout: android.widget.LinearLayout) {
        (ports.memoryUi as? AndroidServiceMemoryUiPort)?.attachVisible(activity, layout)
    }
    internal fun detachMemoryUi(activity: Activity) {
        val c = synchronized(lock) { current?.takeIf { it.activity === activity && it.phase in
            setOf(Phase.MEMORY_REVIEW, Phase.MEMORY_IO, Phase.MEMORY_RESULTS, Phase.MEMORY_READ) } }
        if (c != null) stopOwned(c, ServiceVoiceStop.PRIVACY)
        (ports.memoryUi as? AndroidServiceMemoryUiPort)?.detachVisible(activity)
    }
    internal fun memoryBack(activity: Activity): Boolean =
        (ports.memoryUi as? AndroidServiceMemoryUiPort)?.back(activity) == true
    internal fun memoryFocusChanged(activity: Activity, focused: Boolean) {
        (ports.memoryUi as? AndroidServiceMemoryUiPort)?.focusChanged(activity, focused)
    }
    private fun beginMemory(c: Current, intent: CommandIntent, acknowledgedAt: Long) {
        if (!memoryVisible(c)) return
        val r = synchronized(lock) {
            if (current !== c || c.revoked) return
            c.memoryRequest = when (intent) {
                is CommandIntent.SaveNote -> MemoryRequest(c, ServiceMemoryOperation.SAVE, intent.text)
                is CommandIntent.SearchMemory -> MemoryRequest(c, ServiceMemoryOperation.SEARCH, intent.query)
                else -> return
            }
            c.phase = Phase.MEMORY_REVIEW; c.phaseDeadline = limit(c, acknowledgedAt, 60000L)
            register(c, Kind.MEMORY_UI).also { c.memoryUi = it }
        }
        effect(r) { if (memoryVisible(c)) ports.memoryUi.present(r, checkNotNull(c.memoryRequest)) }
    }
    private fun memoryAction(value: ServiceVoiceRegistration, action: ServiceMemoryUiAction) {
        val r = synchronized(lock) { records[value]?.takeIf { it.kind == Kind.MEMORY_UI && it.owner === current && !it.retired } } ?: return
        val ui = read(r.owner, 6) { ports.memoryUi.takeAction(value, action) } ?: return
        val actionAt = time(r.owner) ?: return
        onControl(r.owner) {
            val c = r.owner
            if (!memoryVisible(c)) return@onControl
            when (ui.decision) {
                ServiceMemoryUiDecision.CANCEL -> stopOwned(c, ServiceVoiceStop.UI)
                ServiceMemoryUiDecision.EXECUTE -> {
                    val next = synchronized(lock) {
                        if (live(r) !== c || c.phase != Phase.MEMORY_REVIEW) return@onControl
                        r.done = true; c.phase = Phase.MEMORY_IO; c.phaseDeadline = limit(c, actionAt, 60000L)
                        register(c, Kind.MEMORY_IO)
                    }
                    effect(next) { ports.memory.start(next, checkNotNull(c.memoryRequest), MemoryAccess(next)) }
                }
                ServiceMemoryUiDecision.SELECT_NOTE -> {
                    val selected = ui.selection ?: return@onControl
                    if (ports.memoryUi.readSelection(r) !== selected) return@onControl
                    val next = synchronized(lock) {
                        if (current !== c || c.revoked || c.memoryUi !== r || c.phase != Phase.MEMORY_RESULTS) return@onControl
                        c.memorySelection = selected; c.phase = Phase.MEMORY_READ
                        register(c, Kind.MEMORY_READ)
                    }
                    effect(next) {
                        if (memoryVisible(c)) {
                            checkNotNull(c.host).addMediaPlaybackType()
                            ports.memoryUi.offerRead(next, selected, ReadAccess(next, r, selected))
                        }
                    }
                }
            }
        }
    }
    private fun memoryOutcome(value: ServiceVoiceRegistration, completion: ServiceMemoryCompletion) {
        val r = addressed(value, Kind.MEMORY_IO) ?: return
        val result = read(r.owner, 6) { ports.memory.takeOutcome(value, completion) } ?: return
        val acknowledgedAt = time(r.owner)
        onControl(r.owner) {
            val c = r.owner
            val eligible = synchronized(lock) {
                if (r.done || current !== c) return@onControl
                r.done = result.cleanup == ServiceVoiceIoSettlement.SETTLED; r.outcome = result
                liveCompleted(r)
            }
            if (!r.done) { stopOwned(c, ServiceVoiceStop.ADMISSION, unknown = true); return@onControl }
            if (!eligible || acknowledgedAt == null) { finishIfSettled(c); return@onControl }
            if (!memoryVisible(c)) return@onControl
            val ui = synchronized(lock) {
                val ui = c.memoryUi ?: return@onControl
                c.phase = Phase.MEMORY_RESULTS; c.phaseDeadline = limit(c, acknowledgedAt, 60000L)
                ui
            }
            postMain(c) { if (memoryVisible(c)) ports.memoryUi.showResult(ui, result) }
        }
    }
    private fun memoryReadOutcome(value: ServiceVoiceRegistration) {
        val r = addressed(value, Kind.MEMORY_READ) ?: return
        val result = read(r.owner, 3) { ports.memoryUi.takeReadCleanup(value) } ?: return
        val acknowledgedAt = time(r.owner)
        onControl(r.owner) {
            val c = r.owner
            val eligible = synchronized(lock) {
                if (r.done || current !== c) return@onControl
                r.done = result.cleanup == ServiceVoiceIoSettlement.SETTLED && result.output?.cleanup?.known != false; r.outcome = result; liveCompleted(r)
            }
            if (!r.done) stopOwned(c, ServiceVoiceStop.ADMISSION, unknown = true)
            else if (eligible && acknowledgedAt != null) stopOwned(c, ServiceVoiceStop.UI, anchor = acknowledgedAt)
            else finishIfSettled(c)
        }
    }

    private fun prepareQuery(r: Registration, query: Query) {
        val c = r.owner
        postMain(c) {
            val revision = WebSearchCoordinator.get(app).settingsStatus().revision
            onControl(c) {
                if (!access(c)) { query.text = null; return@onControl }
                synchronized(lock) {
                    if (!liveCompleted(r)) { query.text = null; return@onControl }
                    c.query = query
                    c.configRevision = revision
                }
                prompt(c, ServiceVoicePrompt.ASK_PREVIEW, ServiceVoiceCapture.PREVIEW_CONFIRM)
            }
        }
    }

    private fun prompt(c: Current, prompt: ServiceVoicePrompt, next: ServiceVoiceCapture) {
        val now = time(c) ?: return
        if (expired(c, now) || !access(c)) return
        val r = synchronized(lock) {
            if (current !== c || c.revoked) return
            c.phase = when (next) {
                ServiceVoiceCapture.PREVIEW_CONFIRM -> Phase.PREVIEW_CONFIRM
                ServiceVoiceCapture.SEND_CONFIRM -> Phase.SEND_CONFIRM
                ServiceVoiceCapture.SPEAK_CONFIRM -> Phase.SPEAK_CONFIRM
                else -> return
            }
            c.phaseDeadline = limit(c, now, 60000L)
            register(c, Kind.PROMPT, afterPrompt = next)
        }
        effect(r) {
            checkNotNull(c.host).addMediaPlaybackType()
            ports.speech.prompt(r, prompt, c.selection)
        }
    }
    private fun beginPayloadOutput(c: Current, result: Boolean, consentAt: Long) {
        if (!access(c)) return
        val r = synchronized(lock) {
            if (current !== c || c.revoked) return
            val payload: Payload = (if (result) c.result else c.query) ?: return
            c.phase = if (result) Phase.SPEAK else Phase.PREVIEW
            c.phaseDeadline = limit(c, consentAt, 60000L)
            register(c, if (result) Kind.SPEAK else Kind.PREVIEW).also {
                issue(it, if (result) ServiceVoiceEffect.RESULT_SPEECH else ServiceVoiceEffect.QUERY_PREVIEW,
                    payload, consentAt)
            }
        }
        effect(r) {
            checkNotNull(c.host).addMediaPlaybackType()
            val permit = checkNotNull(r.permit).identity
            if (result) ports.speech.result(r, checkNotNull(c.result), permit, c.selection)
            else ports.speech.preview(r, checkNotNull(c.query), permit, c.selection)
        }
    }
    private fun beginSearch(c: Current, consentAt: Long) {
        if (!access(c)) return
        val r = synchronized(lock) {
            if (current !== c || c.revoked) return
            val query = c.query ?: return
            c.phase = Phase.SEARCH
            // Original transport/summary owners retain their own unchanged deadlines.
            c.phaseDeadline = c.cycleDeadline
            register(c, Kind.SEARCH).also { issue(it, ServiceVoiceEffect.SEARCH_SEND, query, consentAt) }
        }
        effect(r) { ports.search.start(r, checkNotNull(c.query), c.selection, checkNotNull(r.permit).identity) }
    }
    private fun searchOutcome(value: ServiceVoiceRegistration) {
        val r = addressed(value, Kind.SEARCH) ?: return
        val result = read(r.owner, 2) { ports.search.takeOutcome(value) } ?: return
        onControl(r.owner) {
            val c = r.owner
            val eligible = synchronized(lock) {
                if (r.done || current !== c) return@onControl
                r.done = result.cleanup == ServiceVoiceIoSettlement.SETTLED
                r.outcome = result
                liveCompleted(r)
            }
            // This addressed view comes from the actual adapter's retained IO AND summary receipt.
            // A notification or nullable text alone is never settlement evidence.
            if (result.cleanup != ServiceVoiceIoSettlement.SETTLED) {
                stopOwned(c, ServiceVoiceStop.ADMISSION, unknown = true); return@onControl
            }
            if (!eligible) { finishIfSettled(c); return@onControl }
            if (!access(c)) return@onControl
            val actualRequest = synchronized(lock) { r.request }
            val text = result.text
            if (actualRequest == null || result.request !== actualRequest || text == null ||
                text.isBlank() || text.length > 2048) {
                stopOwned(c, ServiceVoiceStop.ADMISSION); return@onControl
            }
            synchronized(lock) { if (liveCompleted(r)) c.result = Result(c, text) else return@onControl }
            prompt(c, ServiceVoicePrompt.ASK_SPEAK, ServiceVoiceCapture.SPEAK_CONFIRM)
        }
    }
    private fun outputOutcome(value: ServiceVoiceRegistration) {
        val r = addressed(value, Kind.PROMPT, Kind.PREVIEW, Kind.SPEAK) ?: return
        val result = read(r.owner, 3) { ports.speech.takeCleanup(value) } ?: return
        // Anchor at actual acknowledged output cleanup, never at delayed control execution.
        val acknowledgedAt = time(r.owner)
        onControl(r.owner) {
            val c = r.owner
            val known = result.cleanup.known
            val eligible = synchronized(lock) {
                if (r.done || current !== c) return@onControl
                r.outcome = result
                r.done = known
                liveCompleted(r)
            }
            if (!known) { stopOwned(c, ServiceVoiceStop.ADMISSION, unknown = true); return@onControl }
            if (!eligible || acknowledgedAt == null) { finishIfSettled(c); return@onControl }
            if (!access(c) || expired(c, acknowledgedAt)) return@onControl
            when (r.kind) {
                Kind.PROMPT -> {
                    val mode = r.afterPrompt ?: run { stopOwned(c, ServiceVoiceStop.ADMISSION); return@onControl }
                    synchronized(lock) { c.phaseDeadline = limit(c, acknowledgedAt, 45000L) }
                    beginCapture(c, mode)
                }
                Kind.PREVIEW -> prompt(c, ServiceVoicePrompt.ASK_SEND, ServiceVoiceCapture.SEND_CONFIRM)
                Kind.SPEAK -> stopOwned(c, ServiceVoiceStop.UI, anchor = acknowledgedAt)
                else -> Unit
            }
        }
    }
    private fun issue(r: Registration, kind: ServiceVoiceEffect, payload: Payload, consentAt: Long) {
        check(live(r) != null && r.permit == null && payload.owner === r.owner)
        val permit = Permit(r, Effect(), kind, payload, minOf(limit(r.owner, consentAt, 1000L), r.owner.phaseDeadline))
        r.permit = permit
        permits[permit.identity] = permit
    }
    private fun consume(value: ServiceVoiceRegistration, identity: ServiceVoiceEffectPermit,
        kind: ServiceVoiceEffect, text: String, request: WebSearchController.Request?): Boolean {
        val p = synchronized(lock) {
            val r = records[value] ?: return false
            if (live(r) == null) return false
            permits[identity]?.takeIf { it.registration === r && it.identity === identity &&
                it.kind == kind && !it.consumed && it.payload.owner === r.owner }
        } ?: return false
        val c = p.registration.owner
        if (!access(c)) return false
        val actual = text.toByteArray(Charsets.UTF_8)
        val matches = try {
            actual.size == p.payload.length &&
                MessageDigest.getInstance("SHA-256").digest(actual).joinToString("") {
                    "%02x".format(it.toInt() and 255)
                } == p.payload.digest && p.payload.text == text
        } finally { actual.fill(0) }
        if (!matches) { stopOwned(c, ServiceVoiceStop.ADMISSION); return false }
        val access = observeAccess(c, requireConfirmed = kind != ServiceVoiceEffect.SEARCH_SEND) ?: return false
        if (!selections.isCurrent(c.selection) || RuntimeAdmission.isQuarantined() ||
            access.context?.let { !it.isCurrent() || !resourceCurrent(it) } == true) {
            stopOwned(c, ServiceVoiceStop.ADMISSION); return false
        }
        val now = time(c) ?: return false
        if (access.facts?.let { !fresh(it, now) } == true ||
            (access.confirmed && access.context?.let { !reportFresh(it, now) } == true)) {
            stopOwned(c, ServiceVoiceStop.ADMISSION); return false
        }
        // Final clock is not a revocation barrier. Recheck addressed source/selection/owner/loss
        // after it, then linearize only private identities below; never renew the clock/TTL here.
        if (!finalAccessCurrent(c, access.context)) {
            stopOwned(c, ServiceVoiceStop.ADMISSION); return false
        }
        var expiredPermit = false
        var wrongRequest = false
        val consumed = synchronized(lock) {
            if (live(p.registration) !== c || c.phase != access.phase || permits[identity] !== p || p.consumed ||
                access.context?.let { !it.matchesPrivateLedger() } == true) return false
            if (request != null && (kind != ServiceVoiceEffect.SEARCH_SEND ||
                    request.credentialRevision != c.configRevision || p.registration.request != null)) {
                wrongRequest = true
                false
            } else if (now >= p.deadline || now >= c.phaseDeadline || now >= c.cycleDeadline) {
                expiredPermit = true
                false
            } else {
                p.consumed = true
                permits.remove(identity)
                if (request != null) p.registration.request = request
                true
            }
        }
        if (wrongRequest) stopOwned(c, ServiceVoiceStop.ADMISSION)
        else if (expiredPermit) stopOwned(c, ServiceVoiceStop.DEADLINE)
        return consumed
    }

    private fun access(c: Current): Boolean = observeAccess(c) != null
    private fun observeAccess(c: Current, requireConfirmed: Boolean = false): AccessObservation? {
        val phase = synchronized(lock) {
            if (current !== c || c.revoked) return null
            c.phase
        }
        val r = synchronized(lock) { c.active?.takeIf { live(it) === c } }
        val audioPhase = r != null && (r.entered || r.kind == Kind.MEMORY_READ) && r.kind in setOf(Kind.CAPTURE, Kind.PROMPT, Kind.PREVIEW, Kind.SPEAK, Kind.MEMORY_READ)
        val context = if (audioPhase) modeContext(checkNotNull(r)) else null
        val hadResource = synchronized(lock) { r?.modeResource != null }
        // Missing/retired proof after a real resource was observed cannot restart setup.
        if (audioPhase && context == null && (hadResource || requireConfirmed)) {
            stopOwned(c, ServiceVoiceStop.ADMISSION); return null
        }
        // Observe actual framework facts using only a privately issued addressed context. No wake
        // identity/context is transplanted into capture or output. Original104 classifier is untouched.
        val ownFacts = if (context == null) null else {
            if (!context.isCurrent()) { stopOwned(c, ServiceVoiceStop.ADMISSION); return null }
            read(c, 5) { ports.platform.observeServiceCurrent(context) } ?: return null
        }
        val plainFacts = if (context != null || phase == Phase.STARTING || phase == Phase.WAKE) null
            else { read(c, 5) { ports.platform.observeCurrent() } ?: return null }
        val facts = ownFacts?.access ?: plainFacts?.access
        val selectionCurrent = selections.isCurrent(c.selection)
        val quarantined = RuntimeAdmission.isQuarantined()
        val sameResource = context == null || (context.isCurrent() && resourceCurrent(context))
        val now = time(c) ?: return null
        if (expired(c, now)) return null
        val confirmed = ownFacts?.mode == ServiceVoiceModeClassification.OWN_CONFIRMED
        val modeAllowed = if (ownFacts != null) {
            confirmed || (!requireConfirmed && ownFacts.mode == ServiceVoiceModeClassification.OWN_SETUP) ||
                (!requireConfirmed && ownFacts.mode == ServiceVoiceModeClassification.NORMAL &&
                    context?.observation?.stage == ServiceVoiceModeStage.NOT_STARTED)
        } else !requireConfirmed && (plainFacts == null || plainFacts.mode == WakeModeClassification.NORMAL)
        val reason = when {
            !selectionCurrent || quarantined || !sameResource -> ServiceVoiceStop.ADMISSION
            confirmed && context?.let { !reportFresh(it, now) } == true -> ServiceVoiceStop.ADMISSION
            ownFacts?.mode == ServiceVoiceModeClassification.OWN_SETUP &&
                context?.let { !setupCurrent(it, now) } == true -> ServiceVoiceStop.ADMISSION
            facts != null && !fresh(facts, now) -> ServiceVoiceStop.ADMISSION
            facts != null && facts.permissions != WakePolicy.Permissions.READY -> ServiceVoiceStop.PERMISSION
            facts != null && facts.notifications != WakePolicy.Notifications.READY -> ServiceVoiceStop.PERMISSION
            facts != null && facts.interruption != WakePolicy.Interruption.CLEAR -> ServiceVoiceStop.CALL
            ownFacts?.mode == ServiceVoiceModeClassification.KNOWN_CALL -> ServiceVoiceStop.CALL
            !modeAllowed -> ServiceVoiceStop.ADMISSION
            else -> null
        }
        if (reason != null) { stopOwned(c, reason); return null }
        if (!finalAccessCurrent(c, context)) {
            stopOwned(c, ServiceVoiceStop.ADMISSION); return null
        }
        return synchronized(lock) {
            if (current === c && !c.revoked && c.phase == phase &&
                (r == null || live(r) === c) && context?.let { !it.matchesPrivateLedger() } != true)
                AccessObservation(phase, facts, context, confirmed) else null
        }
    }
    /** Clock-free final revocation observations, outside policy lock and after the final timestamp. */
    private fun finalAccessCurrent(c: Current, context: OwnModeContext?): Boolean {
        if (!selections.isCurrent(c.selection) || RuntimeAdmission.isQuarantined()) return false
        if (context != null && (!context.isCurrent() || !resourceCurrent(context))) return false
        return selections.isCurrent(c.selection) && !RuntimeAdmission.isQuarantined()
    }
    private fun resourceCurrent(context: OwnModeContext): Boolean {
        val observation = context.observation
        val kind = when (observation) {
            is ServiceVoiceCaptureModeObservation -> AudioKind.DICTATION
            is ServiceVoiceOutputModeObservation -> AudioKind.SPEECH
        }
        val state = AudioRuntime.ownership.snapshot
        return state.owner == observation.owner && state.kind == kind && !state.quarantined &&
            AudioRuntime.ownership.canExecute(observation.owner) && !RuntimeAdmission.isQuarantined()
    }
    private fun setupCurrent(context: OwnModeContext, now: Long): Boolean {
        val view = context.observation
        return view.setupStartMs >= 0 && view.setupStartMs <= now &&
            view.setupStartMs <= Long.MAX_VALUE - 5000L &&
            view.setupDeadlineMs > view.setupStartMs && view.setupDeadlineMs <= view.setupStartMs + 5000L &&
            now < view.setupDeadlineMs
    }
    private fun reportFresh(context: OwnModeContext, now: Long): Boolean {
        val observation = context.observation
        val times = when (observation) {
            is ServiceVoiceCaptureModeObservation -> observation.report?.let { it.beginMs to it.endMs }
            is ServiceVoiceOutputModeObservation -> observation.report?.let { it.beginMs to it.endMs }
        } ?: return false
        return times.first >= 0 && times.second >= times.first && times.second <= now &&
            now - times.first <= 1000L
    }
    // Existing trusted wake freshness limit, not a new permit/observation TTL.
    private fun fresh(facts: WakeAccessFacts, now: Long): Boolean = facts.observedAtMs >= 0 &&
        facts.observedAtMs <= now && now - facts.observedAtMs <= 1000L
    private fun expired(c: Current, now: Long): Boolean {
        val deadline = synchronized(lock) {
            if (current !== c || c.revoked) return true
            minOf(c.phaseDeadline, c.cycleDeadline)
        }
        if (now < deadline) return false
        stopOwned(c, ServiceVoiceStop.DEADLINE, anchor = deadline)
        return true
    }
    private fun effect(r: Registration, action: () -> Unit) {
        postMain(r.owner) {
            if (synchronized(lock) { live(r) == null } || !access(r.owner)) return@postMain
            synchronized(lock) {
                if (live(r) == null) return@postMain
                if (r.kind == Kind.MEMORY_READ) r.memoryOffered = true else r.entered = true
            }
            action()
        }
    }
    private fun onControl(c: Current, action: () -> Unit) {
        val wrapped = Runnable {
            if (synchronized(lock) { current !== c }) return@Runnable
            try { action() } catch (failure: Throwable) { failed(c, failure, 6) }
        }
        if (Looper.myLooper() === lanes.control.looper) wrapped.run()
        else if (!lanes.control.post(wrapped)) {
            remember(c, IllegalStateException("Cycle control rejected"), 6)
            stopOwned(c, ServiceVoiceStop.ADMISSION, unknown = true)
        }
    }
    private fun postMain(c: Current, action: () -> Unit) {
        val wrapped = Runnable {
            if (synchronized(lock) { current !== c }) return@Runnable
            try { action() } catch (failure: Throwable) { failed(c, failure, 6) }
        }
        if (Looper.myLooper() === lanes.main.looper) wrapped.run()
        else if (!lanes.main.post(wrapped)) {
            remember(c, IllegalStateException("Cycle main rejected"), 6)
            stopOwned(c, ServiceVoiceStop.ADMISSION, unknown = true)
        }
    }
    private fun schedule(c: Current) {
        if (synchronized(lock) { current !== c }) return
        if (!lanes.control.postDelayed({ poll(c) }, 250L)) {
            remember(c, IllegalStateException("Cycle watchdog rejected"), 6)
            stopOwned(c, ServiceVoiceStop.DEADLINE, unknown = true)
        }
    }
    private fun poll(c: Current) {
        if (synchronized(lock) { current !== c }) return
        val now = time(c)
        if (now != null) {
            val stopped = synchronized(lock) { c.revoked }
            if (stopped) {
                val deadline = synchronized(lock) { c.cleanupDeadline }
                if (deadline != null && now >= deadline && synchronized(lock) {
                        records.values.any { it.owner === c && !it.done }
                    }) quarantine(c)
                finishIfSettled(c)
            } else {
                if (!expired(c, now)) {
                    val phase = synchronized(lock) { c.phase }
                    if (phase == Phase.STARTING || phase == Phase.WAKE) {
                        // Read the real published wake phase on its required main lane.
                        // Original wake control owns its startup/listening/native deadlines.
                        postMain(c) {
                            val snapshot = wake.snapshot()
                            synchronized(lock) {
                                if (current === c && !c.revoked &&
                                    (c.phase == Phase.STARTING || c.phase == Phase.WAKE)) {
                                    if (snapshot.generation != null) c.wakeGeneration = snapshot.generation
                                    if (snapshot.phase == WakePolicy.Phase.LISTENING) c.phase = Phase.WAKE
                                }
                            }
                        }
                    } else if (phase in setOf(Phase.MEMORY_REVIEW, Phase.MEMORY_IO, Phase.MEMORY_RESULTS, Phase.MEMORY_READ)) memoryVisible(c) else access(c)
                }
            }
        }
        schedule(c)
    }
    private fun stopOwned(c: Current, reason: ServiceVoiceStop, anchor: Long? = null, unknown: Boolean = false) {
        val first = synchronized(lock) {
            if (current !== c) return
            if (unknown) { c.unknown = true; sticky = true }
            if (c.revoked) false else {
                c.revoked = true
                c.reason = reason
                c.phase = if (c.unknown) Phase.ERROR else Phase.STOPPING
                permits.entries.removeAll { it.value.registration.owner === c }
                records.values.filter { it.owner === c }.forEach { r ->
                    r.retired = true
                    r.pendingCapture?.query?.text = null
                    (r.outcome as? CaptureObservation)?.query?.text = null
                    if ((!r.entered && !r.memoryOffered) || r.kind == Kind.MEMORY_UI) r.done = true // Actual no-dispatch fact; queued effects revalidate before entry.
                }
                c.memoryRequest?.argument = null
                c.memorySelection = null
                c.query?.text = null
                c.result?.text = null
                c.query = null
                c.result = null
                true
            }
        }
        if (unknown) quarantine(c)
        if (!first) { finishIfSettled(c); return }
        val at = anchor ?: if (unknown) null else time(c)
        if (at != null) synchronized(lock) {
            if (current === c && c.cleanupAnchor == null) {
                c.cleanupAnchor = at
                try { c.cleanupDeadline = Math.addExact(at, 5000L) }
                catch (failure: ArithmeticException) {
                    c.remember(failure, 5); c.unknown = true; sticky = true; c.phase = Phase.ERROR
                }
            }
        }
        cleanup(c)
        finishIfSettled(c)
    }
    private fun cleanup(c: Current) {
        postMain(c) {
            val pending = synchronized(lock) { records.values.filter { it.owner === c && !it.done && (it.entered || it.memoryOffered) } }
            var fatal: Error? = null
            val memoryJobs = synchronized(lock) { records.values.filter { it.owner === c && it.kind == Kind.MEMORY_IO && it.done } }
            memoryJobs.forEach { job ->
                try { ports.memory.stop(job) } catch (failure: Throwable) {
                    remember(c, failure, 6); if (failure is Error && fatal == null) fatal = failure
                }
            }
            c.memoryUi?.let { ui ->
                try { ports.memoryUi.stop(ui) } catch (failure: Throwable) {
                    remember(c, failure, 6); if (failure is Error) fatal = failure
                }
            }
            pending.forEach { r ->
                try {
                    when (r.kind) {
                        // Exact addressed pending admission/Run; absence of a generation is not no-op.
                        Kind.WAKE -> wake.stopService(r)
                        Kind.CAPTURE -> ports.capture.stop(r)
                        Kind.MEMORY_IO -> ports.memory.stop(r)
                        Kind.MEMORY_UI, Kind.MEMORY_READ -> ports.memoryUi.stop(r)
                        Kind.SEARCH -> ports.search.stop(r)
                        Kind.PROMPT, Kind.PREVIEW, Kind.SPEAK -> ports.speech.stop(r)
                    }
                } catch (failure: Throwable) {
                    remember(c, failure, r.kind.ordinal.coerceAtMost(6))
                    if (failure is Error && fatal == null) fatal = failure
                }
            }
            fatal?.let { throw it }
        }
    }
    private fun quarantine(c: Current) {
        val request = synchronized(lock) {
            if (current !== c) return
            c.unknown = true
            sticky = true
            c.phase = Phase.ERROR
            if (c.quarantineRequested) false else { c.quarantineRequested = true; true }
        }
        if (request) {
            try { RuntimeAdmission.requestQuarantineUnknown() }
            catch (failure: Throwable) {
                remember(c, failure, 6)
                if (failure is Error) throw failure
            }
        }
    }
    private fun finishIfSettled(c: Current) {
        val deadline = synchronized(lock) {
            if (current !== c || !c.revoked) return
            if (records.values.any { it.owner === c && !it.done }) return
            c.cleanupDeadline
        }
        if (!c.unknown && deadline != null) {
            val now = time(c) ?: return
            if (now >= deadline) quarantine(c)
        }
        val host = synchronized(lock) {
            if (current !== c || records.values.any { it.owner === c && !it.done }) return
            terminalReason = c.reason
            if (c.unknown) sticky = true
            records.entries.removeAll { it.value.owner === c }
            permits.entries.removeAll { it.value.registration.owner === c }
            current = null
            c.host
        }
        // All actual addressed leaf outcomes are known; no shared complete/reset is performed here.
        selections.revoke(c.selection)
        if (host != null && !lanes.main.post {
                try { host.stopForegroundAndSelf() }
                catch (failure: Throwable) {
                    synchronized(lock) { sticky = true; c.remember(failure, 4) }
                    RuntimeAdmission.requestQuarantineUnknown()
                    if (failure is Error) throw failure
                }
            }) {
            synchronized(lock) { sticky = true }
            RuntimeAdmission.requestQuarantineUnknown()
        }
    }
    private fun time(c: Current): Long? {
        if (synchronized(lock) { current !== c }) return null
        val now = try { ports.clock() } catch (failure: Throwable) {
            remember(c, failure, 5)
            stopOwned(c, ServiceVoiceStop.DEADLINE, unknown = true)
            if (failure is Error) throw failure
            return null
        }
        val valid = synchronized(lock) {
            if (current !== c) return null
            if (now < 0 || lastTime?.let { now < it } == true) false else { lastTime = now; true }
        }
        if (!valid) {
            remember(c, IllegalStateException("Invalid cycle clock"), 5)
            stopOwned(c, ServiceVoiceStop.DEADLINE, unknown = true)
            return null
        }
        return now
    }
    private fun initialTime(): Long? {
        val now = try { ports.clock() } catch (failure: Throwable) {
            synchronized(lock) { sticky = true; terminalReason = ServiceVoiceStop.DEADLINE }
            if (failure is Error) throw failure
            return null
        }
        return synchronized(lock) {
            if (now < 0 || lastTime?.let { now < it } == true) {
                sticky = true; terminalReason = ServiceVoiceStop.DEADLINE; null
            } else { lastTime = now; now }
        }
    }
    private fun checked(anchor: Long, duration: Long): Long? = try { Math.addExact(anchor, duration) }
    catch (_: ArithmeticException) { sticky = true; terminalReason = ServiceVoiceStop.DEADLINE; null }
    private fun limit(c: Current, anchor: Long, duration: Long): Long =
        minOf(Math.addExact(anchor, duration), c.cycleDeadline)
    private fun exact(value: String, expected: String): Boolean = value.trim().lowercase(Locale.ROOT) == expected
    private fun remember(c: Current, failure: Throwable, slot: Int) = synchronized(lock) {
        if (current === c) c.remember(failure, slot)
    }
    private fun failed(c: Current, failure: Throwable, slot: Int) {
        remember(c, failure, slot)
        stopOwned(c, ServiceVoiceStop.ADMISSION)
        if (failure is Error) throw failure
    }
    private fun <T> read(c: Current, slot: Int, action: () -> T): T? = try { action() }
    catch (failure: Throwable) { failed(c, failure, slot); null }
}
