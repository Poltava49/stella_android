package com.samantha.core

import java.util.Collections

enum class RouteRole { INPUT, OUTPUT }
enum class RouteFamily { SCO, BLE_HEADSET, WIRED_HEADSET, USB_HEADSET, OTHER }
data class RoutePort(val id: Int, val role: RouteRole, val family: RouteFamily)

/** Copies arbitrary caller lists before they can reach an authority monitor. */
class RouteEnumeration(inputs: List<RoutePort>, outputs: List<RoutePort>) {
    val inputs: List<RoutePort> = Collections.unmodifiableList(ArrayList(inputs))
    val outputs: List<RoutePort> = Collections.unmodifiableList(ArrayList(outputs))
}

// This identity is neither exposed by capabilities nor obtainable through a module API.
private val routeIssuanceSeal = Any()

private fun checkRouteIssuance(seal: Any) {
    check(seal === routeIssuanceSeal) { "Route issuance denied" }
}

class RouteOwner private constructor() {
    internal companion object {
        fun issue(seal: Any): RouteOwner {
            checkRouteIssuance(seal)
            return RouteOwner()
        }
    }
}
class RouteEpoch private constructor() {
    internal companion object {
        fun issue(seal: Any): RouteEpoch {
            checkRouteIssuance(seal)
            return RouteEpoch()
        }
    }
}
class RouteSelection private constructor(
    val owner: RouteOwner,
    val epoch: RouteEpoch,
    val generation: Long,
    val input: RoutePort,
    val output: RoutePort,
) {
    internal companion object {
        fun issue(seal: Any, owner: RouteOwner, epoch: RouteEpoch, generation: Long,
            input: RoutePort, output: RoutePort): RouteSelection {
            checkRouteIssuance(seal)
            return RouteSelection(owner, epoch, generation, input, output)
        }
    }
}
sealed interface RouteSelectionResult {
    data class Selected(val selection: RouteSelection) : RouteSelectionResult
    data class Rejected(val reason: SelectionReason) : RouteSelectionResult
}
enum class SelectionReason {
    STALE_OWNER, STALE_EPOCH, INVALID_ENUMERATION, PORT_UNAVAILABLE, UNSUPPORTED_PORT, EXHAUSTED
}

internal fun nextRouteGeneration(current: Long): Long? =
    if (current < 0 || current == Long.MAX_VALUE) null else current + 1

internal fun RouteEnumeration.valid(): Boolean {
    fun direction(ports: List<RoutePort>, role: RouteRole): Boolean {
        if (ports.size > 128) return false
        val ids = HashSet<Int>()
        return ports.all { it.role == role && ids.add(it.id) }
    }
    return direction(inputs, RouteRole.INPUT) && direction(outputs, RouteRole.OUTPUT)
}

/** Leaf monitor; only owned immutable snapshots are examined. No resource authority is issued. */
class RouteSelectionAuthority {
    private var counter = 0L
    private var owner: RouteOwner? = null
    private var epoch: RouteEpoch? = null
    private var ports: RouteEnumeration? = null
    private var selection: RouteSelection? = null

    @Synchronized
    fun openOwner(): RouteOwner? {
        if (nextRouteGeneration(counter) == null) return null
        val issued = RouteOwner.issue(routeIssuanceSeal)
        owner = issued
        epoch = null
        ports = null
        selection = null
        return issued
    }

    @Synchronized
    fun enumerate(owner: RouteOwner, ports: RouteEnumeration): RouteEpoch? {
        if (this.owner !== owner) return null
        val issued = RouteEpoch.issue(routeIssuanceSeal)
        epoch = issued
        this.ports = ports
        selection = null
        return issued
    }

    @Synchronized
    fun select(owner: RouteOwner, epoch: RouteEpoch, inputId: Int, outputId: Int): RouteSelectionResult {
        if (this.owner !== owner) return RouteSelectionResult.Rejected(SelectionReason.STALE_OWNER)
        if (this.epoch !== epoch) return RouteSelectionResult.Rejected(SelectionReason.STALE_EPOCH)
        val enumeration = ports
        if (enumeration == null || !enumeration.valid()) return reject(SelectionReason.INVALID_ENUMERATION)
        val input = enumeration.inputs.singleOrNull { it.id == inputId }
        val output = enumeration.outputs.singleOrNull { it.id == outputId }
        if (input == null || output == null) return reject(SelectionReason.PORT_UNAVAILABLE)
        if (input.family == RouteFamily.OTHER || output.family == RouteFamily.OTHER) return reject(SelectionReason.UNSUPPORTED_PORT)
        val next = nextRouteGeneration(counter) ?: return reject(SelectionReason.EXHAUSTED)
        // Both capability and result wrapper must allocate before any publication write.
        val issued = RouteSelection.issue(routeIssuanceSeal, owner, epoch, next, input, output)
        val result = RouteSelectionResult.Selected(issued)
        counter = next
        selection = issued
        return result
    }

    private fun reject(reason: SelectionReason): RouteSelectionResult.Rejected {
        val result = RouteSelectionResult.Rejected(reason)
        selection = null
        return result
    }

    @Synchronized
    fun isCurrent(selection: RouteSelection): Boolean = this.selection === selection &&
        owner === selection.owner && epoch === selection.epoch

    @Synchronized
    fun revoke(selection: RouteSelection): Boolean {
        if (this.selection !== selection) return false
        this.selection = null
        return true
    }

    @Synchronized
    fun closeOwner(owner: RouteOwner): Boolean {
        if (this.owner !== owner) return false
        this.owner = null
        epoch = null
        ports = null
        selection = null
        return true
    }
}
