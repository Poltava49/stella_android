package com.samantha.assistant

import android.content.Context
import android.media.AudioDeviceInfo
import android.os.Handler
import android.os.Looper
import com.samantha.core.*
import java.io.File
import java.util.Locale
import com.samantha.core.WakeServiceSessionPolicy as Policy

/** Policy stays on control; resource cleanup stays on the owning FIFO lane. */
internal class WakeCoordinator(context: Context, private val lanes: WakeLanes,
    private val ports: WakeAssemblyPorts, private val selections: RouteSelectionAuthority,
    private val service: ServiceVoiceWakeBinding? = null) {
    private val context = context.applicationContext
    private val timeMonitor = Any()
    private var lastTime: Long? = null
    private val policy = Policy(::now)
    @Volatile private var published = policy.snapshot
    @Volatile private var current: Run? = null
    @Volatile private var handoff: Run? = null
    @Volatile private var serviceRun: Run? = null
    @Volatile private var pendingService: ServiceRequest? = null
    // Main owns the reference index; control publishes only into its own actual request.
    private val serviceRequests = java.util.IdentityHashMap<ServiceVoiceRegistration, ServiceRequest>()
    private class ServiceRequest(val requestId: Long, val requestedAt: Long,
        val selection: RouteSelection, val registration: ServiceVoiceRegistration?) {
        val revoked = java.util.concurrent.atomic.AtomicBoolean(false)
        @Volatile var run: Run? = null
        @Volatile var result: ServiceResult? = null
        @Volatile var admissionFailure: Throwable? = null
        @Volatile var notificationFailure: Throwable? = null
        var taken = false // Main only.
    }
    @Volatile private var requestPending = false
    private var requestCounter = 0L
    private val hostMonitor = Any()
    private val acceptedHosts = java.util.Collections.newSetFromMap(
        java.util.IdentityHashMap<WakeServiceHost, Boolean>())
    private val routeOwner: RouteOwner
    private var routeEpoch: RouteEpoch? = null
    val invocationBridge: WakeInvocationBridge

    private class Run(val requestId: Long, val requestedAt: Long, val generation: Long,
        val start: Policy.Effect, val selection: RouteSelection,
        val identity: StreamIdentity, val fence: StreamFence,
        val serviceRegistration: ServiceVoiceRegistration?) {
        @Volatile var phase = Policy.Phase.STARTING
        @Volatile var phaseDeadline = Long.MAX_VALUE
        @Volatile var routeDeadline: Long? = null
        @Volatile var stopping = false
        @Volatile var unknown = false
        @Volatile var inference: InferenceOwnership? = null
        @Volatile var lease: InferenceLease? = null
        @Volatile var owner: Long? = null
        @Volatile var host: WakeServiceHost? = null
        @Volatile var promoted = false
        @Volatile var capture: WakeCaptureAdapter? = null
        @Volatile var observations: OwnedStreamObservations? = null
        @Volatile var queue: OwnedWakeStreamQueue? = null
        @Volatile var worker: OwnedWakeStreamFactory.OwnedWakeStreamWorker? = null
        @Volatile var nativeCallDeadline: Long? = null
        var model: File? = null
        var constructionPosted = false
        var decoderDrainPosted = false
        var stop: Policy.Effect? = null
        var cleanupStarted = false
        var audioAck = false
        var decoderAck = false
        var audioReleased = false
        var decoderReleased = false
        var cleanupFinished = false
        var audioReport: WakeCaptureAdapter.Cleanup? = null
        var decoderReport: StreamCleanupReport? = null
        @Volatile var serviceResult: ServiceResult? = null
        var serviceTaken = false
        var serviceNotified = false
        @Volatile var keyword: String? = null
        @Volatile var matched = false
        @Volatile var handoffCancelled = false
        @Volatile var ownHostShutdown = false
        val emergencyIssued = java.util.concurrent.atomic.AtomicBoolean(false)
        private val monitor = Any()
        private val failures = ArrayList<Throwable>()
        fun remember(failure: Throwable) = synchronized(monitor) {
            if (failures.none { it === failure }) failures.add(failure)
        }
        fun fatal(): Error? = synchronized(monitor) { failures.firstOrNull { it is Error } as? Error }
        fun hasFailures(): Boolean = synchronized(monitor) { failures.isNotEmpty() }
    }
    private class ServiceResult(
        override val keyword: String?,
        override val audioCleanup: WakeCaptureAdapter.Cleanup?,
        override val decoderCleanup: StreamCleanupReport?,
        override val audioLease: ServiceVoiceLeaseSettlement,
        override val inferenceLease: ServiceVoiceLeaseSettlement,
    ) : ServiceVoiceWakeResult

    /** Read actual retained owner state once; callback/type/registration alone is never proof. */
    fun takeServiceWakeOutcome(registration: ServiceVoiceRegistration): ServiceVoiceWakeResult? {
        onMain()
        if (service == null) return null
        val request = serviceRequests[registration]?.takeIf { it.registration === registration } ?: return null
        if (request.taken) return null
        val run = request.run
        val result = if (run == null) request.result ?: return null else run.serviceResult ?: return null
        val actual = if (!request.revoked.get() && run?.handoffCancelled != true) result
            else ServiceResult(null, result.audioCleanup, result.decoderCleanup,
                result.audioLease, result.inferenceLease)
        request.taken = true
        run?.serviceTaken = true
        serviceRequests.remove(registration)
        return actual
    }

    /** Actual admitted legacy request only; never a current==null fallback or authority grant. */
    fun isLegacyServiceStart(requestId: Long): Boolean {
        val run = current ?: return false
        return run.requestId == requestId && run.serviceRegistration == null &&
            !run.stopping && !run.fence.revoked
    }

    /** Defensive host identity read only, including released hosts awaiting onDestroy. */
    fun isAcceptedServiceHost(host: WakeServiceHost): Boolean =
        current?.host === host || handoff?.host === host || serviceRun?.host === host ||
            synchronized(hostMonitor) { host in acceptedHosts }

    /** Cancel this real pending/admitted request before a generation need exist. */
    fun stopService(registration: ServiceVoiceRegistration) {
        onMain()
        val request = serviceRequests[registration]?.takeIf { it.registration === registration } ?: return
        if (!request.revoked.compareAndSet(false, true)) return
        val run = request.run ?: return // Already queued admit observes this exact record.
        revokeHandoff(run)
        run.fence.revoke()
        if (current === run && !run.cleanupFinished)
            postControl(run) { stop(run, Policy.Event.Stop(run.start.session)) }
    }

    private fun finishServiceAdmission(request: ServiceRequest) {
        onControl()
        val registration = request.registration ?: return
        if (request.run != null) return // Only actual paired cleanup settles an attached Run.
        // Terminal finally path of original admit, not a main guess from absent generation.
        // No Run/claim/framework/resource dispatch can follow on this path.
        val result = ServiceResult(null, null, null,
            ServiceVoiceLeaseSettlement.RELEASED, ServiceVoiceLeaseSettlement.RELEASED)
        postLane(lanes.main, null) {
            if (request.run == null && serviceRequests[registration] === request && !request.taken) {
                request.result = result
                checkNotNull(service).observer.wakeSettled(registration)
            }
        } // Rejected/unknown dispatch never publishes a no-acquisition outcome.
    }

    init {
        require(lanes.main.looper === Looper.getMainLooper())
        require(lanes.audio === AudioRuntime.handler)
        require(setOf(lanes.main.looper, lanes.control.looper, lanes.audio.looper, lanes.decoder.looper).size == 4)
        onMain()
        routeOwner = checkNotNull(selections.openOwner())
        invocationBridge = WakeInvocationBridge(lanes.main, ports.clock, ports.platform, ports.navigation, selections)
    }
    private fun onMain() = check(Looper.myLooper() === lanes.main.looper) { "Wake entry requires main" }
    private fun onControl() = check(Looper.myLooper() === lanes.control.looper) { "Wake policy requires control" }
    private fun now(): Long = synchronized(timeMonitor) {
        val value = ports.clock()
        check(value >= 0 && lastTime?.let { value >= it } != false) { "Invalid wake clock" }
        lastTime = value
        value
    }
    private fun deadline(start: Long, duration: Long): Long {
        check(start >= 0 && start <= Long.MAX_VALUE - duration) { "Wake deadline overflow" }
        return start + duration
    }
    fun snapshot(): Policy.Snapshot { onMain(); return published }
    fun routes(): RouteEnumeration {
        onMain()
        if (published.phase != Policy.Phase.OFF || requestPending) return RouteEnumeration(emptyList(), emptyList())
        val found = ports.platform.routes()
        routeEpoch = selections.enumerate(routeOwner, found)
        return found
    }
    fun select(inputId: Int, outputId: Int): RouteSelectionResult {
        onMain()
        if (published.phase != Policy.Phase.OFF || requestPending)
            return RouteSelectionResult.Rejected(SelectionReason.STALE_EPOCH)
        val epoch = routeEpoch ?: return RouteSelectionResult.Rejected(SelectionReason.STALE_EPOCH)
        return selections.select(routeOwner, epoch, inputId, outputId)
    }
    fun enableFromVisibleUi(selection: RouteSelection, consentAccepted: Boolean): WakeEnableResult {
        onMain()
        if (requestPending || published.phase != Policy.Phase.OFF) return WakeEnableResult.BUSY
        if (!consentAccepted || !selections.isCurrent(selection) || RuntimeAdmission.isQuarantined())
            return WakeEnableResult.DENIED
        val requestedAt = try { now() } catch (_: RuntimeException) { return WakeEnableResult.DENIED }
        if (requestCounter == Long.MAX_VALUE) return WakeEnableResult.DENIED
        handoff?.let { revokeHandoff(it, selection) }
        val id = ++requestCounter
        // Snapshot once before post. Run reuses this SAME actual pending registration even
        // when Stop retires the cycle binding before control admission gets its first turn.
        val request = service?.let { ServiceRequest(id, requestedAt, selection, it.registration) }
        request?.registration?.let { serviceRequests[it] = request }
        pendingService = request
        requestPending = true
        if (!postControl(null) { admit(id, requestedAt, selection, request) }) {
            requestPending = false
            if (pendingService === request) pendingService = null
            request?.registration?.let { if (serviceRequests[it] === request) serviceRequests.remove(it) }
            return WakeEnableResult.DENIED
        }
        return WakeEnableResult.REQUESTED
    }
    fun stopFromUi(expectedGeneration: Long) {
        onMain()
        val run = current?.takeIf { it.generation == expectedGeneration }
            ?: handoff?.takeIf { it.generation == expectedGeneration }
            ?: serviceRun?.takeIf { service != null && it.generation == expectedGeneration } ?: return
        revokeHandoff(run)
        run.fence.revoke()
        if (current === run && !run.cleanupFinished)
            postControl(run) { stop(run, Policy.Event.Stop(run.start.session)) }
    }
    fun stopForMemory() {
        onMain()
        val pendingRequest = pendingService
        pendingRequest?.registration?.let { stopService(it) }
        val pending = handoff
        val active = current
        val servicePending = serviceRun
        if (service != null && servicePending != null && servicePending !== active) revokeHandoff(servicePending)
        if (pending != null) revokeHandoff(pending)
        if (active != null) {
            revokeHandoff(active)
            active.fence.revoke()
            if (!active.cleanupFinished)
                postControl(active) { stop(active, Policy.Event.Stop(active.start.session)) }
        }
    }
    fun serviceStarted(requestId: Long, host: WakeServiceHost) {
        onMain()
        val run = current
        if (run == null || run.requestId != requestId) { rejectHost(host); return }
        postControl(run) {
            if (!live(run) || run.host != null || !access(run).valid || now() - run.requestedAt > 3000) {
                if (current === run && run.host == null) stop(run, Policy.Event.StartFailed(run.start))
                postMain(run) { rejectHost(host) }
                return@postControl
            }
            run.host = host
            synchronized(hostMonitor) { acceptedHosts.add(host) }
            postMain(run) {
                if (!live(run) || run.host !== host || now() - run.requestedAt > 3000) {
                    postControl(run) { stop(run, Policy.Event.StartFailed(run.start)) }
                } else {
                    try {
                        host.promote(run.generation)
                        val timely = now() - run.requestedAt <= 3000
                        postControl(run) {
                            if (live(run) && timely && run.host === host && access(run).valid) {
                                run.promoted = true
                                acquire(run)
                            } else stop(run, Policy.Event.StartFailed(run.start))
                        }
                    } catch (failure: Throwable) { failFromAny(run, failure) }
                }
            }
        }
    }
    private fun rejectHost(host: WakeServiceHost) {
        onMain()
        if (isAcceptedServiceHost(host)) return
        try { host.stopForegroundAndSelf() }
        catch (failure: Throwable) {
            RuntimeAdmission.requestQuarantineUnknown()
            if (failure is Error) throw failure
        }
    }
    fun serviceStop(stopId: Long, host: WakeServiceHost) {
        onMain()
        val run = current?.takeIf { it.generation == stopId && it.host === host }
            ?: handoff?.takeIf { it.generation == stopId && it.host === host }
            ?: serviceRun?.takeIf { service != null && it.generation == stopId && it.host === host } ?: return
        revokeHandoff(run)
        run.fence.revoke()
        if (current === run && !run.cleanupFinished)
            postControl(run) { stop(run, Policy.Event.Stop(run.start.session)) }
    }
    fun serviceDestroyed(host: WakeServiceHost) {
        onMain()
        synchronized(hostMonitor) { acceptedHosts.remove(host) }
        val run = current?.takeIf { it.host === host } ?: handoff?.takeIf { it.host === host }
            ?: serviceRun?.takeIf { service != null && it.host === host } ?: return
        if (run.ownHostShutdown) return
        revokeHandoff(run)
        run.fence.revoke()
        if (current === run && !run.cleanupFinished)
            postControl(run) { stop(run, Policy.Event.Stop(run.start.session)) }
    }
    fun tick() { onControl(); heartbeat() }
    private fun publish() {
        published = policy.snapshot
        current?.let { run ->
            run.phase = published.phase
            published.deadlineElapsedMs?.let { run.phaseDeadline = it }
        }
    }
    private fun admit(requestId: Long, requestedAt: Long, selection: RouteSelection,
        request: ServiceRequest?) {
        onControl()
        try {
            check(request == null || (request.requestId == requestId && request.requestedAt == requestedAt &&
                request.selection === selection)) { "Mismatched pending wake request" }
            if (request?.revoked?.get() == true) return
            if (current != null || policy.snapshot.phase != Policy.Phase.OFF || !selections.isCurrent(selection)) return
            val facts = ports.platform.accessFacts()
            val catalog = ports.platform.routes()
            val at = now()
            if (!fresh(facts, at) || at - requestedAt > 3000) return
            if (request?.revoked?.get() == true) return
            val transition = policy.handle(Policy.Event.Start(Policy.AdmissionFacts(
                Policy.Action.EXPLICIT_ENABLE, Policy.Consent.SESSION_SCOPE_ACCEPTED,
                facts.foreground, facts.lock, facts.screen, facts.permissions, facts.notifications,
                if (contains(catalog, selection)) Policy.Headset.SELECTED_READY else Policy.Headset.MISSING,
                resources(null), facts.interruption, facts.observedAtMs)))
            publish()
            val effect = transition.effects.singleOrNull { it.kind == Policy.EffectKind.START_WAKE } ?: return
            val identity = StreamIdentity.issue()
            val run = Run(requestId, requestedAt, checkNotNull(transition.snapshot.generation), effect,
                selection, identity, StreamFence.issue(identity), request?.registration)
            run.phaseDeadline = checkNotNull(transition.snapshot.deadlineElapsedMs)
            current = run
            request?.run = run
            if (run.serviceRegistration != null) serviceRun = run
            else postMain(run) { invocationBridge.beginGeneration(run.generation) }
            if (request?.revoked?.get() == true) {
                run.handoffCancelled = true
                stop(run, Policy.Event.Stop(run.start.session))
                return
            }
            val claim = policy.claim(effect)
            publish()
            if (claim.result != Policy.ClaimResult.AUTHORIZED) {
                processEffects(run, claim.effects)
                stop(run, Policy.Event.StartFailed(effect))
                return
            }
            // Actual claim and framework start request share this stack, with no post/yield.
            if (request?.revoked?.get() == true) {
                run.handoffCancelled = true
                stop(run, Policy.Event.Stop(run.start.session))
                return
            }
            ports.platform.startService(requestId)
            scheduleHeartbeat(run)
        } catch (failure: Throwable) {
            request?.admissionFailure = failure
            val run = current
            if (run != null) {
                if (failure is Error) {
                    try { failFromAny(run, failure) }
                    catch (secondary: Throwable) { run.remember(secondary) }
                    finally { emergencyCleanup(run) }
                    throw failure
                } else failFromAny(run, failure)
            } else if (failure is Error) { RuntimeAdmission.requestQuarantineUnknown(); throw failure }
        } finally {
            requestPending = false
            if (pendingService === request) pendingService = null
            if (request != null && request.run == null) {
                try { finishServiceAdmission(request) }
                catch (secondary: Throwable) {
                    request.notificationFailure = secondary
                    val primary = request.admissionFailure
                    if (primary !is Error) throw secondary
                    if (secondary !== primary) try { primary.addSuppressed(secondary) } catch (_: Throwable) {
                        // Both original objects remain in their separate retained request slots.
                    }
                    // The original Error is still propagating from the original catch above.
                }
            }
        }
    }
    private fun acquire(run: Run) {
        onControl()
        if (!live(run) || !run.promoted) return
        val gate = InferenceRuntime.ownership
        val lease = gate.acquire(InferenceKind.VOICE_ACTIVATION)
        if (lease == null) { stop(run, Policy.Event.StartFailed(run.start)); return }
        run.inference = gate
        run.lease = lease
        val allocated = AudioRuntime.nextOwner()
        if (allocated !is OwnerAllocation.Granted || !AudioRuntime.ownership.acquire(allocated.owner, AudioKind.VOICE_ACTIVATION)) {
            stop(run, Policy.Event.StartFailed(run.start))
            return
        }
        run.owner = allocated.owner
        try {
            val observations = OwnedStreamObservations(run.identity, run.fence, lanes.decoder)
            run.observations = observations
            val checks = checks(run)
            val queue = OwnedWakeStreamQueue(run.identity, run.fence, checks, lanes.audio, lanes.decoder,
                lanes.control, object : StreamFailureSink {
                    override fun post(identity: StreamIdentity, code: StreamFailureCode): Boolean =
                        postControl(run) { if (identity === run.identity) stop(run, Policy.Event.Stop(run.start.session)) }
                }, observations)
            run.queue = queue
            val guard = timedGuard(run, OwnedWakeStreamGuard(run.identity, run.fence, gate, lease, checks))
            run.worker = OwnedWakeStreamFactory(run.identity, run.fence, ports.native, guard, observations, checks)
                .reserveWorker(lanes.decoder)
            val capture = WakeCaptureAdapter(context, lanes.audio, lanes.control, run.identity, run.fence,
                allocated.owner, run.generation, run.selection, ports.capture, queue, checks, ::now,
                onObservation = { if (current === run) maybeConstruct(run) },
                onBlock = { if (current === run) drain(run) },
                onFailure = { failure -> if (failure != null) failFromAny(run, failure)
                    else stop(run, Policy.Event.Stop(run.start.session)) })
            run.capture = capture
            run.routeDeadline = minOf(run.phaseDeadline, deadline(now(), 5000))
            postLane(lanes.audio, run) {
                if (live(run) && access(run).valid) capture.start()
                else failFromAny(run, IllegalStateException("Wake capture admission changed"))
            }
            postLane(lanes.decoder, run) {
                try {
                    check(access(run).valid) { "Wake model admission changed" }
                    val directory = ports.model.prepare { !live(run) }
                    if (live(run)) postControl(run) { run.model = directory; maybeConstruct(run) }
                } catch (failure: Throwable) { failFromAny(run, failure) }
            }
        } catch (failure: Throwable) { failFromAny(run, failure) }
    }
    /** One retained deadline per actual native operation, including each constructor. */
    private fun timedGuard(run: Run, delegate: WakeStreamGuard) = object : WakeStreamGuard {
        override fun begin(call: StreamCall): UseAttempt? {
            val attempt = delegate.begin(call) ?: return null
            try { run.nativeCallDeadline = deadline(now(), 5000) }
            catch (failure: Throwable) {
                try { delegate.finish(attempt) } catch (cleanup: Throwable) { run.remember(cleanup) }
                throw failure
            }
            return attempt
        }
        override fun finish(attempt: UseAttempt): UseCompletion {
            try {
                val result = delegate.finish(attempt)
                checkNativeReturn(run)
                return result
            } finally { run.nativeCallDeadline = null }
        }
    }
    private data class Access(val facts: WakeAccessFacts, val valid: Boolean,
        val routeReady: Boolean, val mode: WakeModeClassification, val observedNow: Long)
    private fun fresh(facts: WakeAccessFacts, at: Long) = facts.observedAtMs >= 0 &&
        facts.observedAtMs <= at && at - facts.observedAtMs <= 1000
    private fun contains(ports: RouteEnumeration, selection: RouteSelection): Boolean {
        fun direction(values: List<RoutePort>, role: RouteRole) = values.size <= 128 &&
            values.all { it.role == role } && values.map { it.id }.distinct().size == values.size
        return direction(ports.inputs, RouteRole.INPUT) && direction(ports.outputs, RouteRole.OUTPUT) &&
            selection.input.family != RouteFamily.OTHER && selection.output.family != RouteFamily.OTHER &&
            selection.input in ports.inputs && selection.output in ports.outputs
    }
    private fun routePort(port: CapturePort?, role: RouteRole): RoutePort? = port?.let {
        RoutePort(it.id, role, when (it.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> RouteFamily.SCO
            AudioDeviceInfo.TYPE_BLE_HEADSET -> RouteFamily.BLE_HEADSET
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> RouteFamily.WIRED_HEADSET
            AudioDeviceInfo.TYPE_USB_HEADSET -> RouteFamily.USB_HEADSET
            else -> RouteFamily.OTHER
        })
    }
    private fun access(run: Run): Access {
        // Observe the actual SAME immutable communication/capture tuple before catalog boundaries.
        val own = run.capture?.communicationSnapshot()
        val capture = own?.capture
        val catalogBegin = now()
        val catalog = ports.platform.routes()
        val catalogEnd = now()
        val configuration = capture?.configuration
        val route = capture?.let { report ->
            val matching = report.activeConfigurations.filter { it.sessionId == report.sessionId }
            val ownConfiguration = configuration != null && report.sessionId > 0 &&
                configuration.sessionId == report.sessionId &&
                matching.all { it == configuration }
            RouteObservation(run.selection, run.selection.epoch, minOf(report.beginMs, catalogBegin),
                catalogEnd, catalog, report.recording, ownConfiguration, configuration?.silenced,
                routePort(report.communicationOutput, RouteRole.OUTPUT), routePort(report.routedInput, RouteRole.INPUT),
                routePort(configuration?.input, RouteRole.INPUT))
        }
        val phaseDeadline = if (run.phase == Policy.Phase.STARTING)
            minOf(run.phaseDeadline, run.routeDeadline ?: run.phaseDeadline) else run.phaseDeadline
        val owner = run.owner
        val context = owner?.let { WakeOwnModeContext(run.generation, it, run.identity, run.fence,
            run.selection, selections, run.phase, phaseDeadline, own, route) }
        val platform = ports.platform
        val modeFacts = if (platform is WakeOwnModePlatformPort) platform.accessFacts(context)
            else WakeModeAccessFacts(platform.accessFacts(), WakeModeClassification.NORMAL)
        val at = now()
        val facts = modeFacts.access
        val routeReady = route != null && capture != null && capture.beginMs >= 0 &&
            capture.beginMs <= capture.endMs && capture.endMs <= at && at - capture.endMs <= 1000 &&
            SelectedRouteVerifier.verify(run.selection, route, at).status == RouteStatus.REPORTED_ROUTE_CONSISTENT
        val visible = run.phase != Policy.Phase.STARTING ||
            (facts.foreground == Policy.Foreground.RESUMED && facts.lock == Policy.Lock.UNLOCKED &&
                facts.screen == Policy.Screen.INTERACTIVE)
        val valid = live(run) && at < phaseDeadline && fresh(facts, at) && visible &&
            facts.permissions == Policy.Permissions.READY && facts.notifications == Policy.Notifications.READY &&
            facts.interruption == Policy.Interruption.CLEAR && contains(catalog, run.selection) &&
            resources(run) == Policy.Resources.IDLE && selections.isCurrent(run.selection)
        return Access(facts, valid, routeReady, modeFacts.mode, at)
    }
    private fun resources(run: Run?): Policy.Resources {
        if (RuntimeAdmission.isQuarantined() || AudioRuntime.ownership.snapshot.quarantined ||
            InferenceRuntime.ownership.snapshot.quarantined) return Policy.Resources.QUARANTINED
        val audio = AudioRuntime.ownership.snapshot
        val inference = InferenceRuntime.ownership
        val audioOwn = run?.owner?.let { audio.owner == it && AudioRuntime.ownership.canExecute(it) } ?: (audio.owner == null)
        val inferenceOwn = run?.lease?.let { run.inference === inference && inference.canExecute(it) } ?: !inference.snapshot.busy
        return if (audioOwn && inferenceOwn) Policy.Resources.IDLE else Policy.Resources.BUSY
    }
    private fun live(run: Run) = current === run && !run.stopping && !run.fence.revoked &&
        !RuntimeAdmission.isQuarantined() && run.phase in setOf(Policy.Phase.STARTING, Policy.Phase.LISTENING)
    private fun checks(run: Run) = object : WakeStreamChecks {
        override fun captureAdmission(identity: StreamIdentity): StreamCaptureAdmission {
            if (identity !== run.identity || !live(run)) return StreamCaptureAdmission.DENIED
            val facts = access(run)
            if (!facts.valid || !live(run)) return StreamCaptureAdmission.DENIED
            if (run.phase == Policy.Phase.STARTING) return StreamCaptureAdmission.PROBE
            return if (facts.routeReady && facts.mode != WakeModeClassification.OWN_STARTING)
                StreamCaptureAdmission.CURRENT else StreamCaptureAdmission.DENIED
        }
        override fun permits(identity: StreamIdentity, boundary: StreamBoundary): Boolean {
            if (identity !== run.identity || !live(run)) return false
            val facts = access(run)
            if (!facts.valid || !live(run)) return false
            return when (boundary) {
                StreamBoundary.NATIVE -> run.phase == Policy.Phase.STARTING ||
                    (facts.routeReady && facts.mode != WakeModeClassification.OWN_STARTING)
                StreamBoundary.READY -> facts.routeReady && facts.mode != WakeModeClassification.OWN_STARTING
                StreamBoundary.ENQUEUE, StreamBoundary.DEQUEUE, StreamBoundary.RESULT, StreamBoundary.PUBLICATION ->
                    run.phase == Policy.Phase.LISTENING && facts.routeReady &&
                        facts.mode != WakeModeClassification.OWN_STARTING
            }
        }
    }
    private fun maybeConstruct(run: Run) {
        onControl()
        if (!live(run) || run.constructionPosted || run.model == null) return
        val facts = access(run)
        if (!facts.valid) { stop(run, Policy.Event.Stop(run.start.session)); return }
        if (!facts.routeReady || facts.mode == WakeModeClassification.OWN_STARTING) return
        val model = checkNotNull(run.model)
        run.constructionPosted = true
        postLane(lanes.decoder, run) {
            try {
                if (!live(run)) return@postLane
                checkNotNull(run.worker).construct(model)
                postControl(run) {
                    val ready = run.observations?.snapshot()
                    val fresh = access(run)
                    if (live(run) && ready?.stage == StreamStage.READY && fresh.valid && fresh.routeReady &&
                        fresh.mode != WakeModeClassification.OWN_STARTING) {
                        val transition = policy.handle(Policy.Event.Started(run.start))
                        publish()
                        processEffects(run, transition.effects)
                    } else stop(run, Policy.Event.StartFailed(run.start))
                }
            } catch (failure: Throwable) { failFromAny(run, failure) }
        }
    }
    private fun drain(run: Run) {
        onControl()
        if (!live(run) || run.phase != Policy.Phase.LISTENING || run.decoderDrainPosted) return
        run.decoderDrainPosted = true
        postLane(lanes.decoder, run) {
            try {
                val queue = checkNotNull(run.queue)
                val worker = checkNotNull(run.worker)
                while (live(run) && run.phase == Policy.Phase.LISTENING) {
                    val block = queue.take(run.identity) ?: break
                    var matched = false
                    var keyword: String? = null
                    try {
                        val complete = worker.accept(block.bytes, block.byteCount)
                        if (complete) {
                            val result = worker.result()
                            val parsed = WakeResultParser.parse(result)
                            matched = parsed is WakeResultParser.Parsed &&
                                parsed.text.trim().lowercase(Locale.ROOT) == "саманта" &&
                                checks(run).permits(run.identity, StreamBoundary.PUBLICATION)
                            if (matched && parsed is WakeResultParser.Parsed) keyword = parsed.text
                        }
                    } finally {
                        run.nativeCallDeadline = null
                        queue.releaseDecoding(block)
                    }
                    if (matched) {
                        val actualKeyword = keyword
                        postControl(run) { match(run, actualKeyword) }
                        break
                    }
                }
            } catch (failure: Throwable) { failFromAny(run, failure) }
            finally { postControl(run) { run.decoderDrainPosted = false } }
        }
    }
    private fun match(run: Run, actualKeyword: String?) {
        onControl()
        if (!live(run) || run.matched || run.handoffCancelled || policy.snapshot.phase != Policy.Phase.LISTENING) return
        val facts = access(run)
        if (!facts.valid || !facts.routeReady || facts.mode == WakeModeClassification.OWN_STARTING) {
            stop(run, Policy.Event.Stop(run.start.session)); return
        }
        if (!live(run) || run.handoffCancelled) return
        run.matched = true
        run.keyword = actualKeyword
        if (run.serviceRegistration != null) {
            stop(run, Policy.Event.Match(run.start.session))
            return
        }
        val ceiling = if (facts.facts.foreground == Policy.Foreground.RESUMED &&
            facts.facts.lock == Policy.Lock.UNLOCKED && facts.facts.screen == Policy.Screen.INTERACTIVE)
            WakeInvocationPolicy.Ceiling.FOREGROUND_AUTO_CAPTURE else WakeInvocationPolicy.Ceiling.NOTIFICATION_ONLY
        postMain(run) {
            if (!run.handoffCancelled && selections.isCurrent(run.selection)) {
                invocationBridge.recordMatch(run.generation, ceiling, run.selection)
            } else invocationBridge.revoke(run.generation)
        }
        stop(run, Policy.Event.Match(run.start.session))
    }
    private fun checkNativeReturn(run: Run) {
        val limit = checkNotNull(run.nativeCallDeadline)
        if (now() >= limit) {
            quarantine(run)
            throw IllegalStateException("Wake native call exceeded retained deadline")
        }
    }
    private fun scheduleHandoffTick(generation: Long, limit: Long) {
        var failure: Throwable? = null
        val posted = try { lanes.main.postDelayed({
            try {
                invocationBridge.tick()
                val next = current
                if ((next == null || next.generation == generation) && now() < limit)
                    scheduleHandoffTick(generation, limit)
                else handoff?.takeIf { it.generation == generation }?.let { revokeHandoff(it) }
            } catch (problem: Throwable) { schedulerHandoffFailure(generation, problem) }
        }, 250) } catch (problem: Throwable) { failure = problem; false }
        if (!posted) schedulerHandoffFailure(generation, failure)
    }
    private fun schedulerHandoffFailure(generation: Long, failure: Throwable?) {
        onMain()
        val run = current?.takeIf { it.generation == generation }
            ?: handoff?.takeIf { it.generation == generation }
        if (run != null) {
            revokeHandoff(run)
            if (failure != null) run.remember(failure)
            quarantine(run)
            if (current === run && !run.cleanupFinished)
                postControl(run) { stop(run, Policy.Event.Stop(run.start.session)) }
        } else {
            invocationBridge.revoke(generation)
            RuntimeAdmission.requestQuarantineUnknown()
        }
        if (failure is Error) throw failure
    }
    private fun scheduleHeartbeat(run: Run) {
        var failure: Throwable? = null
        val posted = try { lanes.control.postDelayed({
            if (current === run && !run.cleanupFinished) {
                try { heartbeat() } catch (problem: Throwable) {
                    if (problem is Error && run.cleanupStarted) { quarantine(run); throw problem }
                    failFromAny(run, problem)
                }
                if (current === run && !run.cleanupFinished) scheduleHeartbeat(run)
            }
        }, 250) } catch (problem: Throwable) { run.remember(problem); failure = problem; false }
        if (!posted) {
            var secondary: Throwable? = null
            try {
                quarantine(run)
                if (Looper.myLooper() === lanes.control.looper) stop(run, Policy.Event.Stop(run.start.session))
            } catch (problem: Throwable) {
                run.remember(problem)
                secondary = problem
            } finally {
                // Policy/clock may fail before producing Stop. Resource-lane attempts must not
                // depend on that descriptor, and a secondary failure must not mask dispatch Error.
                emergencyCleanup(run)
            }
            if (failure is Error) throw failure
            if (secondary is Error) throw secondary
        }
    }
    private fun heartbeat() {
        onControl()
        val run = current ?: return
        val transition = policy.handle(Policy.Event.Tick)
        publish()
        processEffects(run, transition.effects)
        val at = now()
        if (run.stopping) {
            if (run.nativeCallDeadline?.let { at >= it } == true) quarantine(run)
            if (policy.snapshot.phase == Policy.Phase.ERROR || at >= run.phaseDeadline) {
                quarantine(run)
                run.fatal()?.let { throw it }
            }
            return
        }
        if (run.phase == Policy.Phase.STARTING && !run.promoted && at - run.requestedAt > 3000) {
            stop(run, Policy.Event.StartFailed(run.start)); return
        }
        if (run.nativeCallDeadline?.let { at >= it } == true) {
            quarantine(run)
            stop(run, Policy.Event.Stop(run.start.session)); return
        }
        if (run.phase == Policy.Phase.STARTING && run.routeDeadline?.let { at >= it } == true) {
            stop(run, Policy.Event.Stop(run.start.session)); return
        }
        val facts = access(run)
        val routeRequired = run.phase == Policy.Phase.LISTENING
        val transitionFacts = Policy.EnvironmentFacts(facts.facts.foreground, facts.facts.lock,
            facts.facts.screen, facts.facts.permissions, facts.facts.notifications,
            if (facts.valid && (!routeRequired || facts.routeReady)) Policy.Headset.SELECTED_READY else Policy.Headset.MISSING,
            resources(run), facts.facts.interruption, facts.facts.observedAtMs)
        val changed = policy.handle(Policy.Event.EnvironmentChanged(run.start.session, transitionFacts))
        publish()
        processEffects(run, changed.effects)
        if (!facts.valid && !run.stopping) stop(run, Policy.Event.Stop(run.start.session))
        if (run.phase == Policy.Phase.STARTING && !run.stopping) maybeConstruct(run)
        if (run.serviceRegistration == null) postMain(run) { invocationBridge.tick() }
    }
    private fun stop(run: Run, event: Policy.Event) {
        onControl()
        if (current !== run || run.cleanupFinished) return
        run.stopping = true
        run.fence.revoke()
        run.queue?.revoke(run.identity)
        val transition = policy.handle(event)
        publish()
        processEffects(run, transition.effects)
        if (!run.cleanupStarted && policy.snapshot.phase in setOf(Policy.Phase.STARTING, Policy.Phase.LISTENING)) {
            val fallback = policy.handle(Policy.Event.Stop(run.start.session))
            publish()
            processEffects(run, fallback.effects)
        }
        if (run.serviceRegistration == null && !run.matched) postMain(run) { invocationBridge.revoke(run.generation) }
    }
    private fun processEffects(run: Run, effects: List<Policy.Effect>) {
        onControl()
        for (effect in effects) {
            if (effect.kind != Policy.EffectKind.STOP_WAKE || effect.session !== run.start.session) continue
            run.stop = effect
            var claim = policy.claim(effect)
            publish()
            // Actual S81 ERROR branch permits this same retained descriptor once, without a clock read.
            if (claim.result != Policy.ClaimResult.AUTHORIZED && policy.snapshot.phase == Policy.Phase.ERROR) {
                quarantine(run)
                claim = policy.claim(effect)
                publish()
            }
            if (claim.result == Policy.ClaimResult.AUTHORIZED) beginCleanup(run)
            else { quarantine(run); emergencyCleanup(run) }
        }
    }
    private fun beginCleanup(run: Run) {
        onControl()
        if (run.cleanupStarted) return
        run.cleanupStarted = true
        run.stopping = true
        run.fence.revoke()
        run.queue?.revoke(run.identity)
        val capture = run.capture
        if (capture == null) {
            run.audioAck = true
            run.audioReleased = true
        } else {
            val posted = try { capture.requestStop { report ->
                // The actual adapter delivers this acknowledgement only after its audio FIFO barrier.
                if (current !== run || run.audioAck) return@requestStop
                report.failures.forEach(run::remember)
                run.audioReport = report
                run.audioAck = true
                run.audioReleased = report.release == CaptureRelease.CONFIRMED && report.failures.isEmpty()
                if (!run.audioReleased) quarantine(run)
                finishCleanup(run)
            } } catch (failure: Throwable) { run.remember(failure); false }
            if (!posted) quarantine(run)
        }
        val posted = postLane(lanes.decoder, run) {
            var released = run.worker == null
            var actualReport: StreamCleanupReport? = null
            try {
                val report = run.worker?.cleanup()
                actualReport = report
                if (report != null) released = report.release == StreamRelease.CONFIRMED
            } catch (failure: Throwable) {
                run.remember(failure)
                // Original operation cancellation may be rethrown after confirmed native close.
                released = run.observations?.snapshot()?.release == StreamRelease.CONFIRMED && failure !is Error
            }
            val observation = run.observations?.snapshot()
            val confirmed = released && observation?.dispatchFailed != true && observation?.cleanupPending != true
            postControl(run) {
                if (current !== run || run.decoderAck) return@postControl
                run.decoderReport = actualReport
                run.decoderAck = true
                run.decoderReleased = confirmed
                if (!confirmed) quarantine(run)
                finishCleanup(run)
            }
        }
        if (!posted) quarantine(run)
        finishCleanup(run)
    }
    private fun finishCleanup(run: Run) {
        onControl()
        if (current !== run || run.cleanupFinished || !run.audioAck || !run.decoderAck) return
        // An ACK arriving after the retained cleanup deadline cannot turn ERROR into OFF.
        try {
            if (now() >= run.phaseDeadline) {
                quarantine(run)
                val expired = policy.handle(Policy.Event.Tick)
                publish()
                processEffects(run, expired.effects)
            }
        } catch (failure: Throwable) { run.remember(failure); quarantine(run) }
        val audioReleased = run.owner?.let {
            AudioRuntime.ownership.completeCleanup(it, run.audioReleased)
        } ?: true
        val inferenceReleased = run.lease?.let {
            run.inference?.complete(it, run.decoderReleased) == true
        } ?: true
        val released = run.audioReleased && run.decoderReleased && audioReleased && inferenceReleased && !run.unknown &&
            !RuntimeAdmission.isQuarantined()
        if (!released) quarantine(run)
        val stop = run.stop
        if (stop != null) {
            val transition = policy.handle(Policy.Event.Cleanup(stop,
                if (released) Policy.CleanupOutcome.RELEASED else Policy.CleanupOutcome.UNKNOWN))
            publish()
            processEffects(run, transition.effects)
        }
        run.cleanupFinished = true
        if (run.serviceRegistration != null) {
            // Null owner/lease follows this Run's actual not-acquired ledger; no foreign release.
            // The paired ACKs above precede these actual lease settlement results.
            run.serviceResult = ServiceResult(
                run.keyword.takeIf { released && run.matched && !run.handoffCancelled && !run.hasFailures() },
                run.audioReport, run.decoderReport,
                if (audioReleased) ServiceVoiceLeaseSettlement.RELEASED else ServiceVoiceLeaseSettlement.UNKNOWN,
                if (inferenceReleased) ServiceVoiceLeaseSettlement.RELEASED else ServiceVoiceLeaseSettlement.UNKNOWN,
            )
            postMain(run) {
                val registration = run.serviceRegistration
                if (serviceRun === run && registration != null && !run.serviceNotified) {
                    run.serviceNotified = true
                    checkNotNull(service).observer.wakeSettled(registration)
                }
            }
            // Same FGS remains owned by the cycle. No069/105 navigation, offer or host teardown.
            if (!run.matched || run.handoffCancelled || !released) selections.revoke(run.selection)
            if (released && policy.snapshot.phase == Policy.Phase.OFF) current = null
            run.fatal()?.let { throw it }
            return
        }
        if (released && run.matched && !run.handoffCancelled) handoff = run
        postMain(run) {
            invocationBridge.cleanupConfirmed(run.generation, released && !run.handoffCancelled)
            // Core069 issued its own unchanged TTL above. This conservative scheduler bound is
            // sampled after issuance/navigation, so it cannot revoke an otherwise valid token early.
            if (released && run.matched && !run.handoffCancelled && handoff === run) {
                try { scheduleHandoffTick(run.generation, deadline(now(), 5000)) }
                catch (failure: Throwable) { schedulerHandoffFailure(run.generation, failure) }
            }
            val newer = current
            if (released && (newer == null || newer === run || newer.host !== run.host)) {
                try {
                    run.ownHostShutdown = true
                    run.host?.stopForegroundAndSelf()
                } catch (failure: Throwable) {
                    run.ownHostShutdown = false
                    revokeHandoff(run)
                    throw failure
                }
            }
        }
        if (!run.matched || run.handoffCancelled || !released) selections.revoke(run.selection)
        if (released && policy.snapshot.phase == Policy.Phase.OFF) current = null
        run.fatal()?.let { throw it }
    }
    private fun revokeHandoff(run: Run, preserve: RouteSelection? = null) {
        onMain()
        run.handoffCancelled = true
        if (run.serviceRegistration == null) invocationBridge.revoke(run.generation)
        val newer = current
        if (preserve !== run.selection &&
            (newer == null || newer === run || newer.selection !== run.selection)) selections.revoke(run.selection)
        if (handoff === run) handoff = null
    }
    private fun quarantine(run: Run) {
        run.unknown = true
        run.fence.revoke()
        RuntimeAdmission.requestQuarantineUnknown()
    }
    private fun failFromAny(run: Run, failure: Throwable) {
        run.remember(failure)
        run.fence.revoke()
        if (failure is Error) quarantine(run)
        if (Looper.myLooper() === lanes.control.looper) {
            stop(run, Policy.Event.Stop(run.start.session))
        } else postControl(run) { stop(run, Policy.Event.Stop(run.start.session)) }
    }
    /** Rejected control dispatch cannot claim release; still attempt both independent resource lanes. */
    private fun emergencyCleanup(run: Run) {
        if (!run.emergencyIssued.compareAndSet(false, true)) return
        run.fence.revoke()
        try { run.capture?.requestStop { /* No control ACK is fabricated. */ } }
        catch (failure: Throwable) { run.remember(failure) }
        try { lanes.decoder.post {
            try { run.worker?.cleanup() } catch (failure: Throwable) { run.remember(failure) }
        } } catch (failure: Throwable) { run.remember(failure) }
    }
    private fun postControl(run: Run?, action: () -> Unit): Boolean = postLane(lanes.control, run, action)
    private fun postMain(run: Run, action: () -> Unit): Boolean = postLane(lanes.main, run, action)
    private fun postLane(handler: Handler, run: Run?, action: () -> Unit): Boolean {
        var dispatchFailure: Throwable? = null
        val posted = try { handler.post {
            try { action() } catch (failure: Throwable) {
                if (run == null) {
                    RuntimeAdmission.requestQuarantineUnknown()
                    if (failure is Error) throw failure
                } else {
                    if (failure is Error && run.cleanupStarted) { quarantine(run); throw failure }
                    failFromAny(run, failure)
                }
            }
        } } catch (failure: Throwable) {
            dispatchFailure = failure
            run?.remember(failure)
            false
        }
        if (!posted) {
            RuntimeAdmission.requestQuarantineUnknown()
            if (run != null) { quarantine(run); emergencyCleanup(run) }
        }
        val fatal = dispatchFailure
        if (fatal is Error) throw fatal
        return posted
    }
}
