package com.samantha.core

import com.samantha.core.ActivationLifecycle.*
import org.junit.Assert.*
import org.junit.Test

class ActivationLifecycleTest {
    private class Clock(var now: Long = 1000) {
        var reads = 0
        var step = 0L
        fun read(): Long { reads++; return now.also { now += step } }
    }
    private class Fixture {
        val clock = Clock()
        val controller = ActivationLifecycle(clock::read)
        fun start(): Long = (controller.start(facts()) as StartResult.ACCEPTED).generation
    }
    companion object {
        private fun facts() = StartFacts(true, true, true, true, true, true, true, true, true, true, false, false)
    }
    private fun snapshot(f: Fixture, phase: Phase, g: Long?, reason: Reason?, deadline: Long?) =
        assertEquals(Snapshot(phase, g, reason, deadline), f.controller.snapshot)
    private fun unchanged(f: Fixture, action: () -> Unit) {
        val previous = f.controller.snapshot; val reads = f.clock.reads
        action(); assertEquals(previous, f.controller.snapshot); assertEquals(reads, f.clock.reads)
    }
    private fun failed(f: Fixture, g: Long?) {
        snapshot(f, Phase.ERROR, g, Reason.CLEANUP_UNKNOWN, null)
        unchanged(f) { assertEquals(StartResult.DENIED(Reason.CLEANUP_UNKNOWN), f.controller.start(facts())) }
    }

    @Test fun defaultAdmissionAndRetryAreExplicit() {
        val denied = listOf(
            facts().copy(userAction = false) to Reason.STALE,
            facts().copy(consent = false) to Reason.STALE,
            facts().copy(resumed = false) to Reason.STALE,
            facts().copy(unlocked = false) to Reason.LOCKED,
            facts().copy(interactive = false) to Reason.LOCKED,
            facts().copy(permissionsReady = false) to Reason.PERMISSION,
            facts().copy(notificationsReady = false) to Reason.NOTIFICATIONS,
            facts().copy(headsetReady = false) to Reason.HEADSET,
            facts().copy(audioIdle = false) to Reason.BUSY,
            facts().copy(inferenceIdle = false) to Reason.BUSY,
            facts().copy(quarantined = true) to Reason.QUARANTINED,
            facts().copy(knownInterruption = true) to Reason.AUDIO_INTERRUPTED,
        )
        for ((input, reason) in denied) {
            val f = Fixture(); snapshot(f, Phase.OFF, null, null, null)
            assertEquals(StartResult.DENIED(reason), f.controller.start(input))
            snapshot(f, Phase.BLOCKED, null, reason, null)
            val g = f.start(); assertTrue(g > 0); snapshot(f, Phase.STARTING, g, null, 31000)
        }
        // Suffixes of the priority chain verify every priority, rather than one arbitrary pair.
        val modifiers: List<Pair<(StartFacts) -> StartFacts, Reason>> = listOf(
            { x: StartFacts -> x.copy(userAction = false) } to Reason.STALE,
            { x: StartFacts -> x.copy(unlocked = false) } to Reason.LOCKED,
            { x: StartFacts -> x.copy(permissionsReady = false) } to Reason.PERMISSION,
            { x: StartFacts -> x.copy(notificationsReady = false) } to Reason.NOTIFICATIONS,
            { x: StartFacts -> x.copy(headsetReady = false) } to Reason.HEADSET,
            { x: StartFacts -> x.copy(knownInterruption = true) } to Reason.AUDIO_INTERRUPTED,
            { x: StartFacts -> x.copy(quarantined = true) } to Reason.QUARANTINED,
            { x: StartFacts -> x.copy(audioIdle = false) } to Reason.BUSY,
        )
        for (i in modifiers.indices) {
            val f = Fixture(); val input = modifiers.drop(i).fold(facts()) { value, item -> item.first(value) }
            assertEquals(StartResult.DENIED(modifiers[i].second), f.controller.start(input))
            snapshot(f, Phase.BLOCKED, null, modifiers[i].second, null)
        }
    }
    @Test fun busyAndForeignCallbacksNeverReadClock() {
        val f = Fixture(); val g = f.start()
        for (phase in 0..2) {
            f.clock.now = -1
            unchanged(f) {
                assertEquals(StartResult.BUSY, f.controller.start(facts()))
                for (other in listOf(g - 1, g + 1)) {
                    f.controller.ready(other); f.controller.stop(other, Reason.USER_STOP); f.controller.cleanup(other, true)
                }
                if (phase < 2) f.controller.cleanup(g, true)
            }
            f.clock.now = 2000
            when (phase) {
                0 -> { f.controller.ready(g); snapshot(f, Phase.LISTENING, g, null, 602000) }
                1 -> { unchanged(f) { f.controller.ready(g) }; f.controller.stop(g, Reason.USER_STOP) }
                2 -> unchanged(f) { f.controller.stop(g, Reason.MODEL); f.controller.ready(g) }
            }
        }
    }
    @Test fun readyAndListeningDeadlinesHaveInclusiveExpiry() {
        for (now in listOf(30999L, 31000L, 31001L)) {
            val f = Fixture(); val g = f.start(); f.clock.now = now; f.controller.ready(g)
            if (now < 31000) snapshot(f, Phase.LISTENING, g, null, now + 600000)
            else snapshot(f, Phase.STOPPING, g, Reason.TIMEOUT, now + 5000)
        }
        for (now in listOf(601000L, 601001L, 601002L)) {
            val f = Fixture(); val g = f.start(); f.clock.now = 1001; f.controller.ready(g)
            f.clock.now = now; unchanged(f) { f.controller.ready(g) }; f.controller.tick()
            if (now < 601001) snapshot(f, Phase.LISTENING, g, null, 601001)
            else snapshot(f, Phase.STOPPING, g, Reason.TIMEOUT, now + 5000)
        }
        for (readyFirst in listOf(false, true)) {
            val f = Fixture(); val g = f.start(); f.clock.now = 31000
            if (readyFirst) { f.controller.ready(g); f.controller.tick() } else { f.controller.tick(); unchanged(f) { f.controller.ready(g) } }
            snapshot(f, Phase.STOPPING, g, Reason.TIMEOUT, 36000)
        }
    }
    @Test fun cleanupAndStopAreIdempotentAndUnknownIsSticky() {
        for (success in listOf(false, true)) for (now in listOf(6999L, 7000L, 7001L)) {
            val f = Fixture(); val g = f.start(); f.clock.now = 2000; f.controller.stop(g, Reason.USER_STOP)
            snapshot(f, Phase.STOPPING, g, Reason.USER_STOP, 7000)
            unchanged(f) { f.controller.stop(g, Reason.TIMEOUT); f.controller.ready(g); assertEquals(StartResult.BUSY, f.controller.start(facts())) }
            f.clock.now = now; f.controller.cleanup(g, success)
            if (success && now < 7000) {
                snapshot(f, Phase.OFF, null, null, null)
                unchanged(f) { f.controller.tick(); f.controller.ready(g); f.controller.stop(g, Reason.USER_STOP); f.controller.cleanup(g, true) }
                val next = f.start(); assertTrue(next > g)
                unchanged(f) { f.controller.ready(g); f.controller.cleanup(g, true); f.controller.stop(g, Reason.USER_STOP) }
            } else {
                failed(f, g)
                unchanged(f) { f.controller.ready(g); f.controller.cleanup(g, true); f.controller.stop(g, Reason.USER_STOP); f.controller.tick() }
            }
        }
        for (cleanupFirst in listOf(false, true)) {
            val f = Fixture(); val g = f.start(); f.clock.now = 2000; f.controller.stop(g, Reason.USER_STOP)
            f.clock.now = 7000
            if (cleanupFirst) { f.controller.cleanup(g, true); f.controller.tick() } else { f.controller.tick(); f.controller.cleanup(g, true) }
            failed(f, g)
        }
        val f = Fixture(); val g = f.start(); f.clock.now = 2000; f.controller.stop(g, Reason.USER_STOP)
        f.clock.now = 6999; f.controller.tick(); snapshot(f, Phase.STOPPING, g, Reason.USER_STOP, 7000)
    }
    @Test fun eligibleOperationsUseOneClockSnapshot() {
        val f = Fixture(); f.clock.step = 1
        var before = f.clock.reads; val g = f.start(); assertEquals(before + 1, f.clock.reads)
        snapshot(f, Phase.STARTING, g, null, 31000)
        before = f.clock.reads; f.controller.ready(g); assertEquals(before + 1, f.clock.reads)
        snapshot(f, Phase.LISTENING, g, null, 601001)
        before = f.clock.reads; f.controller.tick(); assertEquals(before + 1, f.clock.reads)
        before = f.clock.reads; f.controller.stop(g, Reason.NAVIGATION); assertEquals(before + 1, f.clock.reads)
        snapshot(f, Phase.STOPPING, g, Reason.NAVIGATION, 6003)
        before = f.clock.reads; f.controller.cleanup(g, true); assertEquals(before + 1, f.clock.reads)
        snapshot(f, Phase.OFF, null, null, null)
    }
    @Test fun invalidClocksAndCheckedArithmeticFailClosed() {
        val negative = Fixture(); negative.clock.now = -1
        assertEquals(StartResult.DENIED(Reason.CLEANUP_UNKNOWN), negative.controller.start(facts())); failed(negative, null)
        val backwards = Fixture(); val g = backwards.start(); backwards.clock.now = 999; backwards.controller.ready(g); failed(backwards, g)
        for (safe in listOf(true, false)) {
            val f = Fixture(); f.clock.now = Long.MAX_VALUE - 30000 + if (safe) 0 else 1
            if (safe) { val next = f.start(); snapshot(f, Phase.STARTING, next, null, Long.MAX_VALUE) }
            else { assertEquals(StartResult.DENIED(Reason.CLEANUP_UNKNOWN), f.controller.start(facts())); failed(f, null) }
            val ready = Fixture(); ready.clock.now = Long.MAX_VALUE - 600000 - 1
            val rg = ready.start(); ready.clock.now = Long.MAX_VALUE - 600000 + if (safe) 0 else 1
            ready.controller.ready(rg)
            if (safe) snapshot(ready, Phase.LISTENING, rg, null, Long.MAX_VALUE) else failed(ready, rg)
            val stop = Fixture(); stop.clock.now = Long.MAX_VALUE - 30000
            val sg = stop.start(); stop.clock.now = Long.MAX_VALUE - 5000 + if (safe) 0 else 1
            stop.controller.stop(sg, Reason.USER_STOP)
            if (safe) snapshot(stop, Phase.STOPPING, sg, Reason.USER_STOP, Long.MAX_VALUE) else failed(stop, sg)
        }
        for (operation in listOf("ready", "stop", "cleanup", "tick")) for (badNow in listOf(-1L, 999L)) {
            val f = Fixture(); val token = f.start()
            if (operation == "cleanup") f.controller.stop(token, Reason.USER_STOP)
            f.clock.now = badNow
            when (operation) {
                "ready" -> f.controller.ready(token)
                "stop" -> f.controller.stop(token, Reason.MEMORY)
                "cleanup" -> f.controller.cleanup(token, true)
                else -> f.controller.tick()
            }
            failed(f, token)
        }
        val timeoutOverflow = Fixture(); timeoutOverflow.clock.now = Long.MAX_VALUE - 30000
        val timeoutGeneration = timeoutOverflow.start(); timeoutOverflow.clock.now = Long.MAX_VALUE
        timeoutOverflow.controller.tick(); failed(timeoutOverflow, timeoutGeneration)
        val exhausted = Fixture()
        ActivationLifecycle::class.java.getDeclaredField("generationCounter").apply { isAccessible = true }.setLong(exhausted.controller, Long.MAX_VALUE)
        assertEquals(StartResult.DENIED(Reason.CLEANUP_UNKNOWN), exhausted.controller.start(facts())); failed(exhausted, null)
    }
}
