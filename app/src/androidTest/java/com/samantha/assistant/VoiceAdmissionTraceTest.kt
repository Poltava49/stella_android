package com.samantha.assistant

import android.app.Application
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import com.samantha.core.InferenceOwnership
import com.samantha.core.InferenceKind
import com.samantha.core.LocalAnswerPolicy
import android.content.ComponentCallbacks2
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class VoiceAdmissionTraceTest {
    private fun observed(body: (VoiceAdmissionTraceContext) -> Unit) {
        val context = requireNotNull(VoiceAdmissionTrace.arm(VoiceAdmissionCase.RECORDER_CONTRACT_TEST))
        try { body(context) } finally { VoiceAdmissionTrace.disarm(context) }
    }
    private fun review(context: VoiceAdmissionTraceContext, host: Int = -7) {
        VoiceAdmissionTrace.bindHost(context, host)
        VoiceAdmissionTrace.mark(context, VoiceAdmissionEvent.REVIEW_READY, VoiceAdmissionOrigin.TEST, host = host)
    }
    private fun cancel(context: VoiceAdmissionTraceContext, reason: VoiceAdmissionReason? = null, host: Int? = -7, current: Boolean? = true) {
        VoiceAdmissionTrace.mark(context, VoiceAdmissionEvent.CANCEL, VoiceAdmissionOrigin.LLM, reason = reason, host = host, current = current)
    }
    private class TraceEngine(blocked: Boolean) : LocalLlmCoordinator.Engine {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(if (blocked) 1 else 0)
        val creates = AtomicInteger(); val loads = AtomicInteger(); val generates = AtomicInteger()
        val cancels = AtomicInteger(); val closes = AtomicInteger()
        override fun create(): Long { creates.incrementAndGet(); entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); return 7L }
        override fun load(handle: Long, path: String): Boolean { loads.incrementAndGet(); return true }
        override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int { generates.incrementAndGet(); callback("synthetic answer".toByteArray()); return 0 }
        override fun cancel(handle: Long) { cancels.incrementAndGet() }
        override fun close(handle: Long) { closes.incrementAndGet() }
    }
    private class LlmFixture(val coordinator: LocalLlmCoordinator, val engine: TraceEngine,
        val gate: InferenceOwnership, val prompts: AtomicInteger, val factories: AtomicInteger)
    private fun withLlmFixture(blocked: Boolean, broken: Boolean = false, body: (LlmFixture) -> Unit) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val dir = Files.createTempDirectory(app.cacheDir.toPath(), "admission55-").toFile()
        val bytes = byteArrayOf(1, 2, 3)
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val store = LocalModelStore(dir, LocalModelStore.Spec(3L, sha))
        store.modelFile.writeBytes(if (broken) byteArrayOf(4, 5, 6) else bytes)
        val engine = TraceEngine(blocked); val gate = InferenceOwnership()
        val prompts = AtomicInteger(); val factories = AtomicInteger()
        val coordinator = LocalLlmCoordinator(app, store, engineFactory = { factories.incrementAndGet(); engine },
            inference = gate, promptBuilder = { question ->
                prompts.incrementAndGet()
                if (question == "PRIVATE_INVALID_PROMPT") throw IllegalArgumentException()
                LocalAnswerPolicy.prompt(question)
            })
        try { body(LlmFixture(coordinator, engine, gate, prompts, factories)) }
        finally { engine.release.countDown(); try { coordinator.shutdownForTests() } finally { dir.deleteRecursively() } }
    }
    private class EdgeEngine(val edge: Int) : LocalLlmCoordinator.Engine {
        val factoryEntered = CountDownLatch(1); val factoryRelease = CountDownLatch(if (edge == 1) 1 else 0)
        val loadEntered = CountDownLatch(1); val loadRelease = CountDownLatch(if (edge == 2) 1 else 0)
        val generateEntered = CountDownLatch(1); val generateRelease = CountDownLatch(if (edge == 3) 1 else 0)
        val closeEntered = CountDownLatch(1); val closeRelease = CountDownLatch(if (edge == 2) 1 else 0)
        val cancelled = CountDownLatch(1)
        val factories = AtomicInteger(); val creates = AtomicInteger(); val loads = AtomicInteger()
        val generates = AtomicInteger(); val cancels = AtomicInteger(); val closes = AtomicInteger()
        override fun create(): Long { creates.incrementAndGet(); return 17L }
        override fun load(handle: Long, path: String): Boolean { loads.incrementAndGet(); loadEntered.countDown(); check(loadRelease.await(5, TimeUnit.SECONDS)); return true }
        override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int { generates.incrementAndGet(); generateEntered.countDown(); check(generateRelease.await(5, TimeUnit.SECONDS)); return 0 }
        override fun cancel(handle: Long) { cancels.incrementAndGet(); cancelled.countDown() }
        override fun close(handle: Long) { closes.incrementAndGet(); closeEntered.countDown(); check(closeRelease.await(5, TimeUnit.SECONDS)) }
        fun releaseAll() { factoryRelease.countDown(); loadRelease.countDown(); generateRelease.countDown(); closeRelease.countDown() }
    }
    private fun verifyWorkerCancellationEdges() {
        for (edge in 0..3) observed { trace ->
            review(trace)
            val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
            val dir = Files.createTempDirectory(app.cacheDir.toPath(), "admission55-edge-").toFile()
            val bytes = byteArrayOf(1, 2, 3)
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            val store = LocalModelStore(dir, LocalModelStore.Spec(3, hash))
            store.modelFile.writeBytes(bytes)
            val engine = EdgeEngine(edge)
            val coordinator = LocalLlmCoordinator(app, store, engineFactory = {
                engine.factories.incrementAndGet(); engine.factoryEntered.countDown()
                check(engine.factoryRelease.await(5, TimeUnit.SECONDS)); engine
            }, deadlineMillis = if (edge == 3) 40L else LocalAnswerPolicy.DEADLINE_MILLIS, inference = InferenceOwnership())
            val queueEntered = CountDownLatch(1); val queueRelease = CountDownLatch(1)
            val blockerFailure = java.util.concurrent.atomic.AtomicReference<Throwable?>()
            try {
                val owner = coordinator.subscribe { _, _ -> }
                if (edge == 0) {
                    // Test-only reflection queues before the actual request; no production seam.
                    val field = LocalLlmCoordinator::class.java.getDeclaredField("worker").apply { isAccessible = true }
                    val worker = field.get(coordinator) as java.util.concurrent.ExecutorService
                    worker.execute {
                        try { queueEntered.countDown(); check(queueRelease.await(5, TimeUnit.SECONDS)) }
                        catch (failure: Throwable) { blockerFailure.set(failure) }
                    }
                    assertTrue(queueEntered.await(5, TimeUnit.SECONDS))
                }
                if (edge == 3) {
                    // Admit on main, then let the engine reach generate before dispatching its queued deadline.
                    InstrumentationRegistry.getInstrumentation().runOnMainSync {
                        assertTrue(coordinator.answer(owner, "Синтетический вопрос", trace, -7))
                        assertTrue(engine.generateEntered.await(5, TimeUnit.SECONDS))
                    }
                    assertTrue(engine.cancelled.await(5, TimeUnit.SECONDS))
                    engine.generateRelease.countDown()
                } else {
                    assertTrue(coordinator.answer(owner, "Синтетический вопрос", trace, -7))
                    if (edge == 1) assertTrue(engine.factoryEntered.await(5, TimeUnit.SECONDS))
                    if (edge == 2) assertTrue(engine.loadEntered.await(5, TimeUnit.SECONDS))
                    coordinator.cancel(if (edge == 1) null else owner,
                        if (edge == 1) VoiceAdmissionReason.EXTERNAL_CANCEL else VoiceAdmissionReason.USER_CANCEL, trace, -7)
                    queueRelease.countDown(); engine.factoryRelease.countDown(); engine.loadRelease.countDown()
                    if (edge == 2) {
                        assertTrue(engine.closeEntered.await(5, TimeUnit.SECONDS))
                        assertTrue(coordinator.snapshot().busy)
                        assertFalse(coordinator.answer(owner, "Нельзя начать до close", trace, -7))
                        assertEquals(1, engine.closes.get())
                        assertEquals(0, engine.generates.get())
                        engine.closeRelease.countDown()
                    }
                }
                coordinator.workerBarrierForTests()
                assertNull(blockerFailure.get())
                assertFalse(coordinator.snapshot().busy)
                assertEquals(LocalLlmCoordinator.Status.CANCELLED, coordinator.snapshot().status)
                val records = VoiceAdmissionTrace.snapshot(trace).records
                fun at(event: VoiceAdmissionEvent, stage: VoiceAdmissionStage): Int = records.indexOfFirst { it.event == event && it.stage == stage }.also { assertTrue("Missing controlled milestone", it >= 0) }
                val reason = when (edge) { 1 -> VoiceAdmissionReason.EXTERNAL_CANCEL; 3 -> VoiceAdmissionReason.DEADLINE; else -> VoiceAdmissionReason.USER_CANCEL }
                val cancellation = records.single { it.event == VoiceAdmissionEvent.CANCEL && it.reason == reason && it.current == true }
                assertEquals(-7, cancellation.host)
                if (edge == 0) {
                    assertTrue(cancellation.seq < records[at(VoiceAdmissionEvent.WORKER, VoiceAdmissionStage.ENTER)].seq)
                    assertTrue(at(VoiceAdmissionEvent.WORKER, VoiceAdmissionStage.ENTER) < at(VoiceAdmissionEvent.VERIFY, VoiceAdmissionStage.BEGIN))
                    assertTrue(records.any { it.event == VoiceAdmissionEvent.VERIFY && it.reason == VoiceAdmissionReason.CANCELLED_CHECK && it.result == VoiceAdmissionResult.CANCELLED })
                    assertEquals(0, engine.factories.get()); assertEquals(0, engine.creates.get()); assertEquals(0, engine.closes.get())
                    assertFalse(records.any { it.event == VoiceAdmissionEvent.FACTORY || it.event == VoiceAdmissionEvent.CREATE })
                } else {
                    assertEquals(1, engine.factories.get()); assertEquals(1, engine.creates.get()); assertEquals(1, engine.closes.get())
                    assertTrue(engine.cancels.get() > 0)
                    if (edge == 1) {
                        assertTrue(records[at(VoiceAdmissionEvent.FACTORY, VoiceAdmissionStage.ENTER)].seq < cancellation.seq)
                        assertTrue(cancellation.seq < records[at(VoiceAdmissionEvent.FACTORY, VoiceAdmissionStage.EXIT)].seq)
                        assertTrue(at(VoiceAdmissionEvent.FACTORY, VoiceAdmissionStage.EXIT) < at(VoiceAdmissionEvent.CREATE, VoiceAdmissionStage.ENTER))
                        assertEquals(0, engine.loads.get())
                    } else {
                        assertEquals(1, engine.loads.get())
                        assertTrue(at(VoiceAdmissionEvent.LOAD, VoiceAdmissionStage.BEGIN) < at(VoiceAdmissionEvent.LOAD, VoiceAdmissionStage.END))
                    }
                    if (edge != 3) assertTrue(records.any { it.stage == VoiceAdmissionStage.CHECK_CANCEL && it.cancelled == true })
                }
                assertEquals(if (edge == 3) 1 else 0, engine.generates.get())
                assertEquals(0, VoiceAdmissionTrace.snapshot(trace).dropped)
            } finally {
                queueRelease.countDown(); engine.releaseAll()
                try { coordinator.shutdownForTests() } finally { dir.deleteRecursively() }
            }
        }
    }
    @Test fun debugOffDoesNotRetainOrEmit() {
        assertNull(VoiceAdmissionTrace.capture()); VoiceAdmissionTrace.mark(null, VoiceAdmissionEvent.CANCEL, VoiceAdmissionOrigin.TEST); assertNull(VoiceAdmissionTrace.capture())
    }
    @Test fun schemaRoundTripRejectsNonClosedRecords() {
        observed { c -> review(c); val record = VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.SUCCESS).records.last(); val line = VoiceAdmissionTraceAssertions.serialize(record); assertEquals(21, VoiceAdmissionTraceAssertions.validate(line).length()); for (bad in listOf(line.replace("\"v\":1", "\"v\":true"), line.replace("{", "{\"extra\":1,"), line.replace("{", "{\"v\":1,"))) { try { VoiceAdmissionTraceAssertions.validate(bad); fail("Invalid record accepted") } catch (_: IllegalArgumentException) {} } }
    }
    @Test fun recordAndGenerationBudgetsRemainBounded() {
        observed { c -> review(c); repeat(80) { cancel(c, VoiceAdmissionReason.OWNER_UNSUBSCRIBE) }; val s = VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.SUCCESS); val worst = s.records.last().copy(gen = Int.MAX_VALUE, seq = Int.MAX_VALUE, ms = Long.MAX_VALUE, pid = Int.MAX_VALUE, host = Int.MIN_VALUE, event = VoiceAdmissionEvent.NATIVE_CREATE, origin = VoiceAdmissionOrigin.VOICE_ACTIONS, stage = VoiceAdmissionStage.HANDLE_PUBLISHED, reason = VoiceAdmissionReason.OWNER_UNSUBSCRIBE, trim = 1000, phase = com.samantha.core.DictationPhase.WAITING_FOR_RELEASE, status = LocalLlmCoordinator.Status.INSTALLED, result = VoiceAdmissionResult.CANCELLED, current = false, submitted = false, cancelled = false, permissions = false, unlocked = false, dropped = Int.MAX_VALUE, first_cancel_seq = Int.MAX_VALUE); assertTrue(VoiceAdmissionTraceAssertions.serialize(worst).toByteArray().size <= 512); val lines = s.records.map(VoiceAdmissionTraceAssertions::serialize); assertTrue(lines.all { it.toByteArray().size <= 512 }); assertTrue(lines.sumOf { it.toByteArray().size } <= 32768); assertTrue(c.gen > 0) }
    }
    @Test fun firstPostReviewCancelSurvivesOrdinaryOverflow() {
        observed { c -> review(c); repeat(70) { VoiceAdmissionTrace.mark(c, VoiceAdmissionEvent.WORKER, VoiceAdmissionOrigin.LLM) }; cancel(c, VoiceAdmissionReason.DEADLINE); cancel(c, VoiceAdmissionReason.USER_CANCEL); val s = VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.SUCCESS); assertEquals(64, s.records.size); assertTrue(s.dropped > 0); val first = s.records.single { it.seq == s.records.last().first_cancel_seq }; assertEquals(VoiceAdmissionReason.DEADLINE, first.reason); assertEquals(VoiceAdmissionResult.UNKNOWN, s.records.last().result) }
    }
    @Test fun startupAndEmptyOwnerClearAreNotFirstCancel() {
        observed { c -> cancel(c); review(c); for (value in listOf(false, null)) VoiceAdmissionTrace.mark(c, VoiceAdmissionEvent.UI_CLEAR, VoiceAdmissionOrigin.VOICE_ACTIONS, host = -7, current = value); assertNull(VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.SUCCESS).records.last().first_cancel_seq) }
    }
    @Test fun snapshotIsImmutableAndFinishIsIdempotent() {
        observed { c -> review(c); val before = VoiceAdmissionTrace.snapshot(c); cancel(c); val first = VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.FAILED); val second = VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.SUCCESS); assertEquals(first, second); assertEquals(3, before.records.size); assertFalse(before.terminal); assertEquals(1, first.records.count { it.event == VoiceAdmissionEvent.TERMINAL }) }
    }
    @Test fun rearmAndStaleGenerationCannotContaminate() {
        var old: VoiceAdmissionTraceContext? = null; observed { c -> old = c; assertNull(VoiceAdmissionTrace.arm(VoiceAdmissionCase.RECORDER_CONTRACT_TEST)) }; observed { c -> review(c); cancel(requireNotNull(old)); val s = VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.SUCCESS); assertEquals(1, s.dropped); assertEquals(VoiceAdmissionResult.UNKNOWN, s.records.last().result); assertFalse(s.records.any { it.gen == old?.gen }) }
    }
    @Test fun hostBindingAndUnknownFieldsStayHonest() {
        observed { c -> review(c, Int.MIN_VALUE); cancel(c, host = null); cancel(c, host = 4); val prefix = VoiceAdmissionTrace.snapshot(c); assertNull(prefix.records.last().permissions); assertNull(VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.SUCCESS).records.last().first_cancel_seq) }; observed { c -> VoiceAdmissionTrace.bindHost(c, 1); VoiceAdmissionTrace.bindHost(c, 2); assertFalse(VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.SUCCESS).complete) }
    }
    @Test fun concurrentMarksKeepBoundedOrdering() {
        observed { c -> review(c); val start = CountDownLatch(1); val done = CountDownLatch(2); val threads = (1..2).map { Thread { try { check(start.await(2, TimeUnit.SECONDS)); repeat(20) { VoiceAdmissionTrace.mark(c, VoiceAdmissionEvent.WORKER, VoiceAdmissionOrigin.LLM) } } finally { done.countDown() } }.apply { start() } }; start.countDown(); assertTrue(done.await(5, TimeUnit.SECONDS)); threads.forEach { it.join(1000); assertFalse(it.isAlive) }; val s = VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.SUCCESS); assertEquals(s.records.size, s.records.map { it.seq }.toSet().size); assertEquals(s.records.map { it.seq }.sorted(), s.records.map { it.seq }) }
    }
    @Test fun ownMemoryOriginsKeepExistingGuards() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = context.applicationContext as SamanthaApplication
        listOf(android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.BLUETOOTH_CONNECT, android.Manifest.permission.POST_NOTIFICATIONS).forEach { instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it) }
        val low = ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
        for (global in listOf(true, false)) for (level in listOf<Int?>(low - 1, low, low + 1, null))
            for (question in listOf(false, true)) for (retained in listOf(false, true)) observed { trace ->
                var owner: com.samantha.core.DictationSession? = null
                val intent = android.content.Intent(context, VoiceInputActivity::class.java).putExtra(VoiceInputActivity.EXTRA_LOCAL_QUESTION, question)
                try {
                    androidx.test.core.app.ActivityScenario.launch<VoiceInputActivity>(intent).use { scenario ->
                        try {
                            scenario.onActivity { activity ->
                                val host = System.identityHashCode(activity)
                                VoiceAdmissionTrace.bindHost(trace, host)
                                if (retained) {
                                    owner = requireNotNull(DictationCoordinator.reserve(observation = trace, traceHost = host) { _, _ -> error("No capture in pressure fixture") })
                                    activity.bindSession(requireNotNull(owner))
                                    assertEquals(com.samantha.core.DictationPhase.CONNECTING, owner?.snapshot?.phase)
                                }
                                val before = VoiceAdmissionTrace.snapshot(trace)
                                if (global) { if (level == null) app.onLowMemory() else app.onTrimMemory(level) }
                                else { if (level == null) activity.onLowMemory() else activity.onTrimMemory(level) }
                                val acts = (level == null || level >= low) && (global || question)
                                if (retained) assertEquals(if (acts) com.samantha.core.DictationPhase.CANCELLED else com.samantha.core.DictationPhase.CONNECTING, owner?.snapshot?.phase)
                                val after = VoiceAdmissionTrace.snapshot(trace)
                                val delta = after.records.filter { it.seq > (before.records.lastOrNull()?.seq ?: 0) }
                                val reason = when {
                                    global && level == null -> VoiceAdmissionReason.APP_LOW_MEMORY
                                    global -> VoiceAdmissionReason.APP_TRIM
                                    level == null -> VoiceAdmissionReason.ACTIVITY_LOW_MEMORY
                                    else -> VoiceAdmissionReason.ACTIVITY_TRIM
                                }
                                val callbacks = delta.filter { it.event == VoiceAdmissionEvent.CALLBACK }
                                assertEquals(1, callbacks.size)
                                val callback = callbacks.single()
                                assertEquals(if (global) VoiceAdmissionOrigin.APPLICATION else VoiceAdmissionOrigin.ACTIVITY, callback.origin)
                                assertEquals(reason, callback.reason); assertEquals(level, callback.trim)
                                assertEquals(if (global) null else host, callback.host)
                                val cancellations = delta.filter { it.event == VoiceAdmissionEvent.CANCEL && it.origin == VoiceAdmissionOrigin.DICTATION }
                                assertEquals(if (retained && acts) 1 else 0, cancellations.size)
                                cancellations.forEach { assertEquals(reason, it.reason); assertEquals(host, it.host); assertEquals(true, it.current); assertEquals(true, it.cancelled); assertTrue(callback.seq < it.seq) }
                                val llmCancellations = delta.filter { it.event == VoiceAdmissionEvent.CANCEL && it.origin == VoiceAdmissionOrigin.LLM }
                                assertEquals(if (global && acts) 1 else 0, llmCancellations.size)
                                llmCancellations.forEach { assertEquals(reason, it.reason); assertEquals(false, it.current); assertNull(it.host); assertTrue(callback.seq < it.seq) }
                                val clears = delta.filter { it.event == VoiceAdmissionEvent.UI_CLEAR && it.origin == VoiceAdmissionOrigin.ACTIVITY }
                                assertEquals(if (!global && retained && acts) 1 else 0, clears.size)
                                clears.forEach { assertEquals(reason, it.reason); assertTrue(callback.seq < it.seq) }
                                assertEquals(0, after.dropped); assertFalse(after.terminal)
                            }
                        } finally {
                            // Cleanup/onStop follows evidence and cannot be attributed to pressure.
                            VoiceAdmissionTrace.disarm(trace)
                            instrumentation.runOnMainSync { owner?.let { DictationCoordinator.cancel(it) } }
                        }
                    }
                } finally {
                    VoiceAdmissionTrace.disarm(trace)
                    instrumentation.runOnMainSync { owner?.let { DictationCoordinator.cancel(it) } }
                }
            }
    }
    @Test fun admissionOutcomesDoNotCreateAuthority() {
        observed { context ->
            review(context)
            withLlmFixture(blocked = true) { f ->
                assertFalse(f.coordinator.answer(-1L, "Синтетический вопрос", context, -7))
                assertEquals(0, f.prompts.get())
                val owner = f.coordinator.subscribe { _, _ -> }
                assertFalse(f.coordinator.answer(owner, "PRIVATE_INVALID_PROMPT", context, -7))
                assertEquals(1, f.prompts.get()); assertEquals(0, f.factories.get())
                val held = requireNotNull(f.gate.acquire(InferenceKind.LLM))
                try {
                    assertFalse(f.coordinator.answer(owner, "Синтетический вопрос", context, -7))
                    assertEquals(0, f.factories.get())
                } finally { assertTrue(f.gate.complete(held, true)) }
                assertTrue(f.coordinator.answer(owner, "Синтетический вопрос", context, -7))
                assertTrue(f.engine.entered.await(5, TimeUnit.SECONDS))
                assertFalse(f.coordinator.answer(owner, "Второй синтетический вопрос", context, -7))
                assertEquals(4, f.prompts.get()); assertEquals(1, f.factories.get())
                f.coordinator.cancel(owner, VoiceAdmissionReason.USER_CANCEL, context, -7)
                f.engine.release.countDown(); f.coordinator.workerBarrierForTests()
                assertEquals(LocalLlmCoordinator.Status.CANCELLED, f.coordinator.snapshot().status)
                assertEquals(1, f.engine.creates.get()); assertEquals(0, f.engine.loads.get())
                assertEquals(0, f.engine.generates.get()); assertEquals(1, f.engine.closes.get())
                assertTrue(f.engine.cancels.get() > 0)
                val records = VoiceAdmissionTrace.snapshot(context).records
                assertEquals(listOf(VoiceAdmissionReason.NO_SUBSCRIBER, VoiceAdmissionReason.INVALID_PROMPT, VoiceAdmissionReason.INFERENCE_BUSY, VoiceAdmissionReason.BUSY),
                    records.filter { it.event == VoiceAdmissionEvent.ADMISSION && it.result == VoiceAdmissionResult.REJECTED }.map { it.reason })
                assertEquals(1, records.count { it.event == VoiceAdmissionEvent.ADMISSION && it.result == VoiceAdmissionResult.ACCEPTED })
                assertTrue(records.any { it.event == VoiceAdmissionEvent.CANCEL && it.reason == VoiceAdmissionReason.USER_CANCEL && it.current == true })
            }
        }
    }
    @Test fun workerMilestonesSeparateVerifyAndCreate() {
        observed { context ->
            review(context)
            withLlmFixture(blocked = false, broken = true) { f ->
                val owner = f.coordinator.subscribe { _, _ -> }
                assertTrue(f.coordinator.answer(owner, "Синтетический вопрос", context, -7))
                f.coordinator.workerBarrierForTests()
                assertEquals(LocalLlmCoordinator.Status.ERROR, f.coordinator.snapshot().status)
                assertEquals(0, f.factories.get()); assertEquals(0, f.engine.creates.get())
                assertEquals(0, f.engine.loads.get()); assertEquals(0, f.engine.generates.get()); assertEquals(0, f.engine.closes.get())
                val records = VoiceAdmissionTrace.snapshot(context).records
                assertTrue(records.any { it.event == VoiceAdmissionEvent.VERIFY && it.stage == VoiceAdmissionStage.BEGIN })
                assertTrue(records.any { it.event == VoiceAdmissionEvent.VERIFY && it.reason == VoiceAdmissionReason.VERIFY_FAILURE && it.result == VoiceAdmissionResult.FAILED })
                assertFalse(records.any { it.event == VoiceAdmissionEvent.FACTORY || it.event == VoiceAdmissionEvent.CREATE })
            }
        }
        for (blocked in listOf(true, false)) observed { context ->
            review(context)
            withLlmFixture(blocked) { f ->
                val owner = f.coordinator.subscribe { _, _ -> }
                assertTrue(f.coordinator.answer(owner, "Синтетический вопрос", context, -7))
                assertTrue(f.engine.entered.await(5, TimeUnit.SECONDS))
                if (blocked) {
                    val prefix = VoiceAdmissionTrace.snapshot(context).records
                    assertTrue(prefix.any { it.event == VoiceAdmissionEvent.VERIFY && it.stage == VoiceAdmissionStage.END })
                    assertTrue(prefix.any { it.event == VoiceAdmissionEvent.CREATE && it.stage == VoiceAdmissionStage.ENTER })
                    assertFalse(prefix.any { it.event == VoiceAdmissionEvent.LOAD || it.event == VoiceAdmissionEvent.GENERATE })
                    f.coordinator.cancel(owner, VoiceAdmissionReason.TEST_SHUTDOWN, context, -7)
                }
                f.engine.release.countDown(); f.coordinator.workerBarrierForTests()
                assertEquals(1, f.factories.get()); assertEquals(1, f.engine.creates.get()); assertEquals(1, f.engine.closes.get())
                val records = VoiceAdmissionTrace.snapshot(context).records
                fun at(event: VoiceAdmissionEvent, stage: VoiceAdmissionStage): Int = records.indexOfFirst { it.event == event && it.stage == stage }.also { assertTrue("Missing milestone", it >= 0) }
                assertTrue(at(VoiceAdmissionEvent.WORKER, VoiceAdmissionStage.ENTER) < at(VoiceAdmissionEvent.VERIFY, VoiceAdmissionStage.BEGIN))
                assertTrue(at(VoiceAdmissionEvent.VERIFY, VoiceAdmissionStage.END) < at(VoiceAdmissionEvent.FACTORY, VoiceAdmissionStage.ENTER))
                assertTrue(at(VoiceAdmissionEvent.FACTORY, VoiceAdmissionStage.EXIT) < at(VoiceAdmissionEvent.CREATE, VoiceAdmissionStage.ENTER))
                if (blocked) {
                    assertEquals(0, f.engine.loads.get()); assertEquals(0, f.engine.generates.get())
                    assertEquals(LocalLlmCoordinator.Status.CANCELLED, f.coordinator.snapshot().status)
                    assertTrue(records.any { it.stage == VoiceAdmissionStage.CHECK_CANCEL && it.cancelled == true })
                } else {
                    assertEquals(1, f.engine.loads.get()); assertEquals(1, f.engine.generates.get())
                    assertEquals(LocalLlmCoordinator.Status.DONE, f.coordinator.snapshot().status)
                    assertTrue(at(VoiceAdmissionEvent.CREATE, VoiceAdmissionStage.HANDLE_PUBLISHED) < at(VoiceAdmissionEvent.LOAD, VoiceAdmissionStage.BEGIN))
                    assertTrue(at(VoiceAdmissionEvent.LOAD, VoiceAdmissionStage.END) < at(VoiceAdmissionEvent.GENERATE, VoiceAdmissionStage.BEGIN))
                    assertTrue(at(VoiceAdmissionEvent.GENERATE, VoiceAdmissionStage.END) < at(VoiceAdmissionEvent.WORKER, VoiceAdmissionStage.FINALLY))
                }
            }
        }
        verifyWorkerCancellationEdges()
    }
    @Test fun firstCauseSequencesDoNotInventRootCause() {
        for (reason in listOf(VoiceAdmissionReason.APP_TRIM, VoiceAdmissionReason.AUTHORIZATION, VoiceAdmissionReason.DEADLINE, VoiceAdmissionReason.OWNER_CLEAR, null)) observed { c -> review(c); cancel(c, reason); cancel(c, VoiceAdmissionReason.USER_CANCEL); val s = VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.CANCELLED); assertEquals(reason, s.records.single { it.seq == s.records.last().first_cancel_seq }.reason) }
    }
    @Test fun passiveFacadeDoesNotCallProductOrObservers() {
        val methods = VoiceAdmissionTrace::class.java.declaredMethods.filter { it.name == "mark" }; assertTrue(methods.isNotEmpty()); assertTrue(methods.all { method -> method.parameterTypes.none { it == String::class.java || Throwable::class.java.isAssignableFrom(it) || it.name.startsWith("kotlin.jvm.functions") } }); observed { c -> repeat(10) { VoiceAdmissionTrace.mark(c, VoiceAdmissionEvent.SEND, VoiceAdmissionOrigin.VOICE_ACTIONS, result = VoiceAdmissionResult.REJECTED) }; assertFalse(VoiceAdmissionTrace.snapshot(c).records.any { it.event == VoiceAdmissionEvent.WORKER }) }
    }
    @Test fun diagnosticFailureKeepsOriginalFailureAndDisarms() {
        val original = AssertionError("private sentinel"); var caught: Throwable? = null; try { observed { c -> try { throw original } finally { val snapshot = VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.FAILED); try { VoiceAdmissionTraceAssertions.validate("{}\n") } catch (_: IllegalArgumentException) { assertFalse(snapshot.complete) } } } } catch (failure: AssertionError) { caught = failure }; assertSame(original, caught); assertNull(VoiceAdmissionTrace.capture())
    }
    @Test fun closedSerializationKeepsPrivateSentinelsOut() {
        observed { c -> review(c); val sentinel = "PRIVATE_PROMPT_PCM_PATH_TOKEN"; val snapshot = VoiceAdmissionTrace.finish(c, VoiceAdmissionResult.SUCCESS); assertFalse(snapshot.toString().contains(sentinel)); val lines = snapshot.records.map(VoiceAdmissionTraceAssertions::serialize); assertTrue(lines.none { it.contains(sentinel) }); assertTrue(lines.all { VoiceAdmissionTraceAssertions.validate(it).length() == 21 }) }
    }
}
