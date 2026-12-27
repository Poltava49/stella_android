package com.samantha.core

/** A lifecycle owner passes a fresh ticket to each asynchronous memory request. */
class MemoryAccessGate {
    private var generation = 0L
    private var active = false

    @Synchronized
    fun enter(unlocked: Boolean): Long? {
        generation++
        active = unlocked
        return if (active) generation else null
    }

    @Synchronized
    fun leave() {
        generation++
        active = false
    }

    @Synchronized
    fun accepts(ticket: Long, unlocked: Boolean): Boolean =
        active && unlocked && ticket == generation
}
