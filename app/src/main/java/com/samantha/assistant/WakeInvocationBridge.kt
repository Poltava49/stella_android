package com.samantha.assistant

import android.os.Handler
import android.os.Looper
import com.samantha.core.RouteFamily
import com.samantha.core.RouteRole
import com.samantha.core.RoutePort
import com.samantha.core.RouteSelection
import com.samantha.core.RouteSelectionAuthority
import com.samantha.core.WakeInvocationPolicy
import com.samantha.core.WakeServiceSessionPolicy

/** Main-lane handoff. Lookup IDs locate a pending capability; they never authorize capture. */
internal class WakeInvocationBridge(
    private val main: Handler,
    private val clock: () -> Long,
    private val platform: WakePlatformPort,
    private val navigation: WakeNavigationPort,
    private val selections: RouteSelectionAuthority,
) {
    private val policy = WakeInvocationPolicy { observeTime() }
    private var generation: Long? = null
    private var selection: RouteSelection? = null
    private var invocation: WakeInvocationPolicy.Invocation? = null
    private var target: VoiceInputActivity? = null
    private var lookupCounter = 0L
    private var lookupId: Long? = null
    private var ackDeadline: Long? = null
    private var lastTime: Long? = null

    fun beginGeneration(generation: Long) {
        onMain()
        // A delayed observation must not revoke a newer coordinator generation.
        if (this.generation?.let { generation <= it } == true) return
        guarded {
            clearHandoff()
            if (policy.beginGeneration(generation) == WakeInvocationPolicy.Admission.ACCEPTED) {
                this.generation = generation
            }
        }
    }

    fun recordMatch(generation: Long, ceiling: WakeInvocationPolicy.Ceiling, selection: RouteSelection) {
        onMain()
        if (this.generation != generation) return
        guarded {
            if (!selections.isCurrent(selection)) {
                revokeCurrent()
                return@guarded
            }
            if (policy.recordMatch(generation, ceiling, listening = true) == WakeInvocationPolicy.Admission.ACCEPTED) {
                this.selection = selection
            }
        }
    }

    fun cleanupConfirmed(generation: Long, success: Boolean) {
        onMain()
        if (this.generation != generation || selection == null ||
            policy.snapshot.phase != WakeInvocationPolicy.Phase.WAIT_CLEANUP) return
        guarded {
            val result = policy.cleanupConfirmed(generation, success, freshSnapshot().facts)
            if (result !is WakeInvocationPolicy.CleanupResult.ISSUED) {
                clearHandoff()
                return@guarded
            }
            invocation = result.invocation
            val now = observeTime()
            if (lookupCounter == Long.MAX_VALUE || now > Long.MAX_VALUE - ACK_MS) {
                revokeCurrent()
                return@guarded
            }
            lookupCounter += 1
            lookupId = lookupCounter
            ackDeadline = now + ACK_MS
            navigation.openVoiceInput(lookupCounter)
        }
    }

    fun targetResumed(lookupId: Long, target: VoiceInputActivity) {
        onMain()
        if (this.lookupId != lookupId || this.target != null) return
        val current = invocation ?: return
        guarded {
            this.target = target
            val snapshot = freshSnapshot()
            if (snapshot.now >= (ackDeadline ?: return@guarded)) {
                revokeCurrent()
                return@guarded
            }
            if (policy.consume(current, snapshot.facts) != WakeInvocationPolicy.ConsumeResult.RESERVED) {
                revokeCurrent()
                return@guarded
            }
            target.beginFromWake(current)
        }
    }

    fun targetLost(target: VoiceInputActivity) {
        onMain()
        if (this.target === target) revokeCurrent()
    }

    fun authorizeBegin(
        invocation: WakeInvocationPolicy.Invocation,
        target: VoiceInputActivity,
        begin: (RouteSelection) -> Unit,
    ): Boolean {
        onMain()
        if (this.invocation !== invocation || this.target !== target) return false
        val selected = selection ?: return false
        return guarded(false) {
            if (policy.authorizeBegin(invocation, freshSnapshot().facts) != WakeInvocationPolicy.BeginResult.AUTHORIZED) {
                revokeCurrent()
                return@guarded false
            }
            // Spend identity before entering the common guarded body, including a rejected begin.
            clearHandoff()
            begin(selected)
            true
        }
    }

    fun revoke(generation: Long) {
        onMain()
        if (this.generation == generation) revokeCurrent()
    }

    fun tick() {
        onMain()
        guarded {
            policy.tick()
            if (target == null && ackDeadline?.let { observeTime() >= it } == true) revokeCurrent()
            if (policy.snapshot.phase !in setOf(WakeInvocationPolicy.Phase.READY, WakeInvocationPolicy.Phase.CONSUMED,
                    WakeInvocationPolicy.Phase.WAIT_CLEANUP, WakeInvocationPolicy.Phase.ARMED)) clearHandoff()
        }
    }

    private data class FreshSnapshot(val facts: WakeInvocationPolicy.FreshFacts, val now: Long)

    private fun freshSnapshot(): FreshSnapshot {
        val access = platform.accessFacts()
        val selected = selection
        val routes = platform.routes()
        fun validPorts(ports: List<RoutePort>, role: RouteRole): Boolean =
            ports.size <= 128 && ports.all { it.role == role } && ports.map { it.id }.distinct().size == ports.size
        val headset = selected != null && validPorts(routes.inputs, RouteRole.INPUT) &&
            validPorts(routes.outputs, RouteRole.OUTPUT) && selected.input.family != RouteFamily.OTHER &&
            selected.output.family != RouteFamily.OTHER && routes.inputs.singleOrNull { it.id == selected.input.id } == selected.input &&
            routes.outputs.singleOrNull { it.id == selected.output.id } == selected.output
        val ownTarget = target
        val acknowledged = ownTarget != null && !ownTarget.isFinishing && !ownTarget.isDestroyed && ownTarget.hasWindowFocus()
        val audioIdle = !AudioRuntime.isBusy()
        val inferenceIdle = !InferenceRuntime.isBusy()
        val quarantined = RuntimeAdmission.isQuarantined() || InferenceRuntime.isQuarantined()
        val currentSelection = selected != null && selections.isCurrent(selected)
        // Boundaries may block or invalidate the route. Sample time only after all observations.
        val now = observeTime()
        val fresh = access.observedAtMs >= 0 && access.observedAtMs <= now && now - access.observedAtMs <= FACTS_MS
        return FreshSnapshot(WakeInvocationPolicy.FreshFacts(
            resumed = fresh && access.foreground == WakeServiceSessionPolicy.Foreground.RESUMED,
            unlocked = fresh && access.lock == WakeServiceSessionPolicy.Lock.UNLOCKED,
            interactive = fresh && access.screen == WakeServiceSessionPolicy.Screen.INTERACTIVE,
            permissionsReady = fresh && access.permissions == WakeServiceSessionPolicy.Permissions.READY,
            notificationsReady = fresh && access.notifications == WakeServiceSessionPolicy.Notifications.READY,
            headsetReady = headset && currentSelection,
            audioIdle = audioIdle,
            inferenceIdle = inferenceIdle,
            quarantined = quarantined,
            knownInterruption = !fresh || access.interruption != WakeServiceSessionPolicy.Interruption.CLEAR,
            targetResumed = acknowledged,
            trustedTargetAck = acknowledged,
        ), now)
    }

    private fun observeTime(): Long {
        val now = clock()
        check(now >= 0 && lastTime?.let { now >= it } != false) { "Invalid wake handoff clock" }
        lastTime = now
        return now
    }

    private fun revokeCurrent() {
        generation?.let { policy.revoke(it) }
        clearHandoff()
    }

    private fun clearHandoff() {
        selection = null
        invocation = null
        target = null
        lookupId = null
        ackDeadline = null
    }

    private fun onMain() {
        check(Looper.myLooper() === main.looper) { "Wake handoff requires its main lane" }
    }

    private fun guarded(action: () -> Unit) {
        guarded(Unit, action)
    }

    private fun <T> guarded(denied: T, action: () -> T): T = try {
        action()
    } catch (problem: Throwable) {
        revokeCurrent()
        if (problem is Error) throw problem
        denied
    }

    private companion object {
        const val ACK_MS = 1000L
        const val FACTS_MS = 1000L
    }
}
