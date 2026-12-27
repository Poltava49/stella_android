package com.samantha.assistant

import android.app.Activity
import android.app.Application
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.UiDevice
import com.samantha.core.MemoryNote
import com.samantha.core.SpeechMessage
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic text through actual host paths; no permission/lifecycle/consent bypass. */
@RunWith(AndroidJUnit4::class)
class FullSpeechIndependentUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private class Driver : SpeechDriver {
        lateinit var events: SpeechDriver.Listener
        val chunks = CopyOnWriteArrayList<String>()
        val ids = CopyOnWriteArrayList<String>()
        var automaticDone = true
        override fun initialize(listener: SpeechDriver.Listener) { events = listener; listener.onInitialized(null) }
        override fun configureRoute(deviceId: Int) = deviceId == 4919
        override fun routeMatches() = true
        override fun maxTextLength() = 512
        override fun speak(message: SpeechMessage, utteranceId: String): Boolean = error("not generic")
        override fun speakText(chunk: String, utteranceId: String): Boolean {
            chunks.add(chunk); ids.add(utteranceId); events.onStarted(utteranceId); if (automaticDone) events.onDone(utteranceId); return true
        }
        override fun stop() = true
        override fun shutdown() = true
        override fun releaseRoute() = true
    }
    private data class SafeDiagnostic(
        val factoryCalls: Int, val chunkCalls: Int,
        val phase: com.samantha.core.SpeechPhase?, val error: com.samantha.core.FullSpeechError?,
        val focused: Boolean?, val lifecycle: androidx.lifecycle.Lifecycle.State?, val hostObserved: Boolean,
        val llmStatus: LocalLlmCoordinator.Status?,
        val audioBusy: Boolean, val audioQuarantined: Boolean,
        val inferenceBusy: Boolean, val inferenceQuarantined: Boolean,
    )
    private fun <A : Activity> diagnostic(
        scenario: ActivityScenario<A>, driver: Driver, factories: AtomicInteger,
        llm: LocalLlmCoordinator? = null,
    ): SafeDiagnostic {
        var phase: com.samantha.core.SpeechPhase? = null
        var error: com.samantha.core.FullSpeechError? = null
        var focused: Boolean? = null
        var lifecycle: androidx.lifecycle.Lifecycle.State? = null
        var observed = false
        try {
            lifecycle = scenario.state
            scenario.onActivity { activity ->
                focused = activity.hasWindowFocus()
                val state = when (activity) {
                    is MemoryActivity -> activity.fullSpeechControls.coordinator.snapshot
                    is LocalAnswerActivity -> activity.fullSpeechControls.coordinator.snapshot
                    else -> null
                }
                phase = state?.phase; error = state?.error; observed = true
            }
        } catch (_: RuntimeException) { /* Closed/unavailable host: no exception text in diagnostics. */ }
        return SafeDiagnostic(factories.get(), driver.chunks.size, phase, error, focused, lifecycle,
            observed, llm?.snapshot()?.status, AudioRuntime.isBusy(), AudioRuntime.ownership.snapshot.quarantined,
            InferenceRuntime.isBusy(), InferenceRuntime.isQuarantined())
    }
    private fun until(diagnostic: (() -> SafeDiagnostic)? = null, predicate: () -> Boolean) {
        val matched = device.wait(object : Condition<UiDevice, Boolean> {
            override fun apply(device: UiDevice) = predicate()
        }, 15000)
        assertTrue(if (matched) "condition" else diagnostic?.invoke()?.toString() ?: "condition", matched)
    }
    private fun install(d: Driver, factories: AtomicInteger) {
        FullSpeechEnvironment.headsetReader = { listOf(FullSpeechHeadset(4919, "Synthetic wired", false)) }
        FullSpeechEnvironment.factory = { factories.incrementAndGet(); d }
    }
    private fun reset() { FullSpeechEnvironment.factory = null; FullSpeechEnvironment.headsetReader = null; FullSpeechEnvironment.permissionReader = null; FullSpeechEnvironment.unlockedReader = null }
    private fun <A : Activity> openConsent(s: ActivityScenario<A>) {
        s.onActivity { it.findViewById<Spinner>(R.id.full_speech_headsets).setSelection(1) }
        UiTestViewport.reveal(R.id.full_speech_read)
        until { var ready = false; s.onActivity { ready = it.findViewById<Button>(R.id.full_speech_read).isEnabled }; ready }
        s.onActivity { it.findViewById<Button>(R.id.full_speech_read).performClick() }
        until { device.hasObject(By.res(context.packageName, "full_speech_consent_confirm")) }
    }
    @Test fun selected4000UnitNoteSurvivesNegativeConsentThenReadsExactAllChunks() {
        val text = "С".repeat(3998) + "\uD83D\uDE00"
        val repository = AndroidMemoryStorage(context).repository()
        val note = MemoryNote("49000000-0000-4000-8000-000000000001", 1, text); repository.save(note)
        val before = repository.all()
        val d = Driver(); val factories = AtomicInteger(); install(d, factories)
        try {
            ActivityScenario.launch(MemoryActivity::class.java).use { s ->
                until {
                    s.onActivity { activity ->
                        activity.findViewById<Button>(R.id.full_speech_note_read)?.let { view ->
                            if (view.isLaidOut && view.width > 0 && view.height > 0 && view.isShown) {
                                view.requestRectangleOnScreen(android.graphics.Rect(0, 0, view.width, view.height), true)
                            }
                        }
                    }
                    device.hasObject(By.res(context.packageName, "full_speech_note_read"))
                }
                s.onActivity { it.findViewById<Button>(R.id.full_speech_note_read).performClick() }
                openConsent(s)
                assertEquals(0, factories.get()); assertTrue(d.chunks.isEmpty()); assertFalse(AudioRuntime.isBusy())
                device.findObject(By.res(context.packageName, "full_speech_consent_cancel")).click()
                instrumentation.waitForIdleSync()
                assertEquals(0, factories.get())
                openConsent(s) // New consent is required; a positive must preserve this exact source for one start.
                assertEquals(0, factories.get())
                device.findObject(By.res(context.packageName, "full_speech_consent_confirm")).click()
                until({ diagnostic(s, d, factories) }) { d.chunks.size == 8 && !AudioRuntime.isBusy() }
                assertEquals(1, factories.get())
                assertEquals(text, d.chunks.joinToString(""))
                assertEquals(before, repository.all())
                s.recreate(); instrumentation.waitForIdleSync()
                assertEquals(1, factories.get()); assertEquals(8, d.chunks.size)
            }
        } finally { reset() }
    }
    @Test fun limitAnswerWithSeparateNullFinalCallbackReadsExactTextAfterFreshConsent() {
        val text = "a".repeat(65536)
        val bytes = byteArrayOf(49, 9, 1)
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val store = LocalModelStore(File(context.noBackupFilesDir, "independent49-model"), LocalModelStore.Spec(bytes.size.toLong(), digest))
        store.install(bytes.inputStream(), null) { false }
        val engine = object : LocalLlmCoordinator.Engine {
            override fun create() = 1L
            override fun load(handle: Long, path: String) = true
            override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
                callback(text.toByteArray(Charsets.UTF_8)); return 1
            }
            override fun cancel(handle: Long) {}
            override fun close(handle: Long) {}
        }
        val llm = LocalLlmCoordinator(context.applicationContext as Application, store, { engine })
        LocalLlmCoordinator.setForTests(llm)
        val d = Driver(); val factories = AtomicInteger(); install(d, factories)
        FullSpeechEnvironment.permissionReader = { _, _ -> android.content.pm.PackageManager.PERMISSION_DENIED }
        try {
            ActivityScenario.launch(LocalAnswerActivity::class.java).use { s ->
                s.onActivity {
                    it.findViewById<EditText>(R.id.llm_question).setText("Different private question not speech input")
                    it.findViewById<Button>(R.id.llm_ask).performClick()
                }
                until { llm.snapshot().status == LocalLlmCoordinator.Status.LIMIT && !llm.snapshot().busy }
                openConsent(s)
                assertEquals(0, factories.get())
                device.findObject(By.res(context.packageName, "full_speech_consent_confirm")).click()
                until({ diagnostic(s, d, factories, llm) }) { d.chunks.size == 128 && !AudioRuntime.isBusy() }
                assertEquals(text, d.chunks.joinToString(""))
                assertEquals(1, factories.get())
            }
        } finally { reset(); LocalLlmCoordinator.setForTests(null); llm.shutdownForTests() }
    }
    @Test fun memorySearchAndHeadsetRemovalInvalidatePendingConsentWithoutFactory() {
        AndroidMemoryStorage(context).repository().save(MemoryNote("49000000-0000-4000-8000-000000000002", 1, "Synthetic selected note"))
        val d = Driver(); val factories = AtomicInteger(); install(d, factories)
        try {
            ActivityScenario.launch(MemoryActivity::class.java).use { s ->
                until {
                    s.onActivity { activity ->
                        activity.findViewById<Button>(R.id.full_speech_note_read)?.let { view ->
                            if (view.isLaidOut && view.width > 0 && view.height > 0 && view.isShown) {
                                view.requestRectangleOnScreen(android.graphics.Rect(0, 0, view.width, view.height), true)
                            }
                        }
                    }
                    device.hasObject(By.res(context.packageName, "full_speech_note_read"))
                }
                s.onActivity { it.findViewById<Button>(R.id.full_speech_note_read).performClick() }
                openConsent(s)
                FullSpeechEnvironment.headsetReader = { emptyList() }
                s.onActivity { it.fullSpeechControls.reloadHeadsets() }
                instrumentation.waitForIdleSync()
                assertFalse(device.hasObject(By.res(context.packageName, "full_speech_consent_confirm")))
                assertEquals(0, factories.get()); assertTrue(d.chunks.isEmpty())
                FullSpeechEnvironment.headsetReader = { listOf(FullSpeechHeadset(4919, "Synthetic wired", false)) }
                s.onActivity { it.fullSpeechControls.reloadHeadsets() }
                lateinit var search: Button
                lateinit var positive: Button
                s.onActivity { search = it.findViewById(R.id.memory_search_button) }
                openConsent(s)
                s.onActivity {
                    positive = it.findViewById(R.id.full_speech_consent_confirm)
                    search.performClick()
                    search.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK, null)
                }
                instrumentation.waitForIdleSync()
                assertTrue(device.hasObject(By.res(context.packageName, "full_speech_consent_panel")))
                assertEquals(0, factories.get()); assertTrue(d.chunks.isEmpty())
                // The shared production refresh, rather than a blocked USER listener, changes generation.
                s.onActivity { it.refreshNotes() }
                until {
                    var rendered = false
                    s.onActivity {
                        rendered = it.findViewById<android.widget.TextView>(R.id.memory_status).text ==
                            it.getString(R.string.memory_count, AndroidMemoryStorage(context).repository().all().size)
                    }
                    rendered
                }
                assertFalse(device.hasObject(By.res(context.packageName, "full_speech_consent_panel")))
                s.onActivity { positive.performClick(); assertFalse(it.findViewById<Button>(R.id.full_speech_read).isEnabled) }
                instrumentation.waitForIdleSync()
                assertEquals(0, factories.get()); assertTrue(d.chunks.isEmpty()); assertFalse(AudioRuntime.isBusy())
            }
        } finally { reset() }
    }

    @Test fun currentVoiceOwnerReplacementRevokesItsPendingConsent() {
        listOf(android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.BLUETOOTH_CONNECT,
            android.Manifest.permission.POST_NOTIFICATIONS).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
        }
        val bytes = byteArrayOf(49, 8)
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val store = LocalModelStore(File(context.noBackupFilesDir, "independent49-voice"), LocalModelStore.Spec(bytes.size.toLong(), hash))
        store.install(bytes.inputStream(), null) { false }
        val engine = object : LocalLlmCoordinator.Engine {
            override fun create() = 1L
            override fun load(handle: Long, path: String) = true
            override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
                callback("Synthetic voice LIMIT answer".toByteArray()); return 1
            }
            override fun cancel(handle: Long) {}
            override fun close(handle: Long) {}
        }
        val llm = LocalLlmCoordinator(context.applicationContext as Application, store, { engine })
        LocalLlmCoordinator.setForTests(llm)
        val d = Driver(); val factories = AtomicInteger(); install(d, factories)
        try {
            val intent = android.content.Intent(context, VoiceInputActivity::class.java)
                .putExtra(VoiceInputActivity.EXTRA_LOCAL_QUESTION, true)
            ActivityScenario.launch<VoiceInputActivity>(intent).use { s ->
                s.onActivity { a ->
                    val source = com.samantha.core.DictationSession(49911) { 0L }
                    a.bindSession(source)
                    assertTrue(source.confirmRoute(source.token))
                    assertTrue(source.append(source.token, shortArrayOf(1, -1), 2))
                    assertTrue(source.finishCapture(source.token))
                    val pcm = checkNotNull(source.captureReleased(source.token, true))
                    try { a.showProposal(source, checkNotNull(source.complete(source.token, "Different synthetic question"))) }
                    finally { pcm.bytes.fill(0) }
                    a.findViewById<Button>(R.id.voice_question_ask).performClick()
                }
                until { llm.snapshot().status == LocalLlmCoordinator.Status.LIMIT && !llm.snapshot().busy }
                openConsent(s)
                assertEquals(0, factories.get())
                device.findObject(By.res(context.packageName, "full_speech_consent_cancel")).click()
                instrumentation.waitForIdleSync(); assertEquals(0, factories.get())
                openConsent(s); device.pressBack(); instrumentation.waitForIdleSync()
                assertEquals(0, factories.get())
                openConsent(s); device.findObject(By.res(context.packageName, "full_speech_consent_confirm")).click()
                until({ diagnostic(s, d, factories, llm) }) { d.chunks.isNotEmpty() && !AudioRuntime.isBusy() }
                assertEquals(listOf("Synthetic voice LIMIT answer"), d.chunks.toList())
                assertEquals(1, factories.get())
                lateinit var positive: Button
                openConsent(s)
                s.onActivity {
                    positive = it.findViewById(R.id.full_speech_consent_confirm)
                    it.bindSession(com.samantha.core.DictationSession(49912) { 0L })
                }
                instrumentation.waitForIdleSync()
                assertFalse(device.hasObject(By.res(context.packageName, "full_speech_consent_panel")))
                s.onActivity { positive.performClick() }
                instrumentation.waitForIdleSync()
                assertEquals(1, factories.get()); assertEquals(listOf("Synthetic voice LIMIT answer"), d.chunks.toList())
            }
        } finally { reset(); LocalLlmCoordinator.setForTests(null); llm.shutdownForTests() }
    }

    @Test fun newAskInvalidatesConsentBusyAndErrorCannotReplayOldAnswer() {
        val data = byteArrayOf(49, 7)
        val hash = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
        val store = LocalModelStore(File(context.noBackupFilesDir, "independent49-generations"), LocalModelStore.Spec(data.size.toLong(), hash))
        store.install(data.inputStream(), null) { false }
        val secondEntered = java.util.concurrent.CountDownLatch(1)
        val secondRelease = java.util.concurrent.CountDownLatch(1)
        val count = AtomicInteger()
        val engine = object : LocalLlmCoordinator.Engine {
            override fun create() = 1L
            override fun load(handle: Long, path: String) = true
            override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
                val n = count.incrementAndGet()
                callback("Synthetic answer generation $n".toByteArray())
                if (n == 2) { secondEntered.countDown(); check(secondRelease.await(10, java.util.concurrent.TimeUnit.SECONDS)); return 4 }
                return 0
            }
            override fun cancel(handle: Long) { secondRelease.countDown() }
            override fun close(handle: Long) {}
        }
        val llm = LocalLlmCoordinator(context.applicationContext as Application, store, { engine })
        LocalLlmCoordinator.setForTests(llm)
        val d = Driver(); val factories = AtomicInteger(); install(d, factories)
        try {
            ActivityScenario.launch(LocalAnswerActivity::class.java).use { a ->
                fun ask() { a.onActivity { it.findViewById<EditText>(R.id.llm_question).setText("Different question"); it.findViewById<Button>(R.id.llm_ask).performClick() } }
                fun unreadable(): Boolean { var disabled = false; a.onActivity { disabled = !it.findViewById<Button>(R.id.full_speech_read).isEnabled }; return disabled }
                ask(); until { llm.snapshot().status == LocalLlmCoordinator.Status.DONE && !llm.snapshot().busy }
                openConsent(a); device.findObject(By.res(context.packageName, "full_speech_consent_cancel")).click()
                instrumentation.waitForIdleSync(); assertEquals(0, factories.get())
                openConsent(a); device.pressBack(); instrumentation.waitForIdleSync()
                assertEquals(0, factories.get())
                lateinit var cachedAsk: Button
                lateinit var stalePositive: Button
                a.onActivity { cachedAsk = it.findViewById(R.id.llm_ask) }
                openConsent(a)
                a.onActivity {
                    stalePositive = it.findViewById(R.id.full_speech_consent_confirm)
                    cachedAsk.performClick()
                    cachedAsk.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK, null)
                }
                instrumentation.waitForIdleSync()
                assertEquals(1, count.get())
                assertTrue(device.hasObject(By.res(context.packageName, "full_speech_consent_panel")))
                assertEquals(0, factories.get()); assertTrue(d.chunks.isEmpty())
                // This is the ordinary production Ask body with the original subscription/busy guards.
                a.onActivity {
                    it.submitQuestion("Different second question")
                    assertNull(it.findViewById<android.view.View>(R.id.full_speech_consent_panel))
                }
                assertTrue(secondEntered.await(5, java.util.concurrent.TimeUnit.SECONDS))
                until { !device.hasObject(By.res(context.packageName, "full_speech_consent_panel")) }
                assertFalse(device.hasObject(By.res(context.packageName, "full_speech_consent_panel")))
                a.onActivity {
                    assertTrue(llm.snapshot().busy)
                    stalePositive.performClick()
                }
                instrumentation.waitForIdleSync()
                assertTrue(unreadable()); assertEquals(0, factories.get()); assertTrue(d.chunks.isEmpty())
                secondRelease.countDown()
                until { llm.snapshot().status == LocalLlmCoordinator.Status.ERROR && !llm.snapshot().busy }
                instrumentation.waitForIdleSync(); assertTrue(unreadable()); assertEquals(0, factories.get())
                ask(); until { llm.snapshot().status == LocalLlmCoordinator.Status.DONE && !llm.snapshot().busy }
                openConsent(a); device.findObject(By.res(context.packageName, "full_speech_consent_confirm")).click()
                until({ diagnostic(a, d, factories, llm) }) { d.chunks.isNotEmpty() && !AudioRuntime.isBusy() }
                assertEquals(listOf("Synthetic answer generation 3"), d.chunks.toList())
                assertEquals(1, factories.get())
            }
        } finally { secondRelease.countDown(); reset(); LocalLlmCoordinator.setForTests(null); llm.shutdownForTests() }
    }

    private fun permissionNote(
        bluetooth: Boolean,
        permission: (Activity, String) -> Int,
        body: (ActivityScenario<MemoryActivity>, Driver, AtomicInteger) -> Unit,
    ) {
        AndroidMemoryStorage(context).repository().save(MemoryNote("49000000-0000-4000-8000-000000000003", 1, "Permission synthetic note"))
        val d = Driver(); val factories = AtomicInteger(); install(d, factories)
        FullSpeechEnvironment.headsetReader = { listOf(FullSpeechHeadset(4919, "Synthetic selected", bluetooth)) }
        FullSpeechEnvironment.permissionReader = permission
        try {
            ActivityScenario.launch(MemoryActivity::class.java).use { a ->
                until {
                    a.onActivity { activity ->
                        activity.findViewById<Button>(R.id.full_speech_note_read)?.let { view ->
                            if (view.isLaidOut && view.width > 0 && view.height > 0 && view.isShown) {
                                view.requestRectangleOnScreen(android.graphics.Rect(0, 0, view.width, view.height), true)
                            }
                        }
                    }
                    device.hasObject(By.res(context.packageName, "full_speech_note_read"))
                }
                a.onActivity { it.findViewById<Button>(R.id.full_speech_note_read).performClick(); it.findViewById<Spinner>(R.id.full_speech_headsets).setSelection(1) }
                instrumentation.waitForIdleSync(); body(a, d, factories)
            }
        } finally { reset() }
    }
    @Test fun wiredPlaybackDoesNotRequireAnyRuntimeAudioGrant() {
        val names = CopyOnWriteArrayList<String>()
        permissionNote(false, { _, name -> names.add(name); android.content.pm.PackageManager.PERMISSION_DENIED }) { a, d, f ->
            openConsent(a); assertEquals(0, f.get())
            device.findObject(By.res(context.packageName, "full_speech_consent_confirm")).click()
            until({ diagnostic(a, d, f) }) { d.chunks.isNotEmpty() && !AudioRuntime.isBusy() }
            assertEquals(listOf("Permission synthetic note"), d.chunks.toList())
            assertFalse(names.contains(android.Manifest.permission.RECORD_AUDIO))
            assertFalse(names.contains(android.Manifest.permission.POST_NOTIFICATIONS))
        }
    }
    @Test fun bluetoothGrantIsNecessaryAndGrantAloneDoesNotImplyConsent() {
        val grant = AtomicInteger(android.content.pm.PackageManager.PERMISSION_DENIED)
        permissionNote(true, { _, _ -> grant.get() }) { a, d, f ->
            a.onActivity { assertFalse(it.findViewById<Button>(R.id.full_speech_read).isEnabled) }
            assertEquals(0, f.get())
            grant.set(android.content.pm.PackageManager.PERMISSION_GRANTED)
            a.onActivity { it.fullSpeechControls.reloadHeadsets() }
            assertEquals(0, f.get()); assertTrue(d.chunks.isEmpty())
            // Grant cannot restore an offer cleared while access was denied; select a fresh source.
            a.onActivity { it.findViewById<Button>(R.id.full_speech_note_read).performClick() }
            openConsent(a); assertEquals(0, f.get()); assertTrue(d.chunks.isEmpty())
            device.findObject(By.res(context.packageName, "full_speech_consent_confirm")).click()
            until({ diagnostic(a, d, f) }) { d.chunks.isNotEmpty() && !AudioRuntime.isBusy() }
            assertEquals(listOf("Permission synthetic note"), d.chunks.toList())
        }
    }
    @Test fun permissionSecurityExceptionAndDeviceEnumerationExceptionFailClosed() {
        permissionNote(true, { _, _ -> throw SecurityException("synthetic denial") }) { a, d, f ->
            a.onActivity { assertFalse(it.findViewById<Button>(R.id.full_speech_read).isEnabled) }
            assertEquals(0, f.get())
            FullSpeechEnvironment.permissionReader = { _, _ -> android.content.pm.PackageManager.PERMISSION_GRANTED }
            FullSpeechEnvironment.headsetReader = { throw SecurityException("synthetic device list") }
            a.onActivity { it.fullSpeechControls.reloadHeadsets() }
            a.onActivity { assertFalse(it.findViewById<Button>(R.id.full_speech_read).isEnabled) }
            assertTrue(d.chunks.isEmpty()); assertEquals(0, f.get())
            assertTrue(AndroidMemoryStorage(context).repository().all().any { it.id == "49000000-0000-4000-8000-000000000003" })
        }
    }

    @Test fun consentAndTextAreNotSavedAndBackgroundRequiresAWholeNewOffer() {
        permissionNote(false, { _, _ -> android.content.pm.PackageManager.PERMISSION_DENIED }) { a, d, f ->
            openConsent(a)
            val bundle = android.os.Bundle()
            a.onActivity { instrumentation.callActivityOnSaveInstanceState(it, bundle) }
            for (key in bundle.keySet()) {
                @Suppress("DEPRECATION") val value = bundle.get(key)
                assertFalse("Private payload must not enter saved state", value.toString().contains("Permission synthetic note"))
                assertFalse("Consent must not enter saved state", key.contains("consent", ignoreCase = true))
            }
            a.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
            instrumentation.waitForIdleSync()
            assertFalse(device.hasObject(By.res(context.packageName, "full_speech_consent_confirm")))
            a.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            instrumentation.waitForIdleSync()
            assertEquals(0, f.get()); assertTrue(d.chunks.isEmpty())
            a.recreate(); instrumentation.waitForIdleSync()
            assertEquals(0, f.get()); assertTrue(d.chunks.isEmpty())
        }
    }

    @Test fun syntheticLockPolicyRevokesActiveReadingAndDoesNotResumeAfterUnlock() {
        val unlocked = java.util.concurrent.atomic.AtomicBoolean(true)
        FullSpeechEnvironment.unlockedReader = { unlocked.get() }
        permissionNote(false, { _, _ -> android.content.pm.PackageManager.PERMISSION_DENIED }) { a, d, f ->
            d.automaticDone = false
            openConsent(a); device.findObject(By.res(context.packageName, "full_speech_consent_confirm")).click()
            until({ diagnostic(a, d, f) }) { d.chunks.isNotEmpty() }
            unlocked.set(false)
            until { !AudioRuntime.isBusy() }
            val count = d.chunks.size
            unlocked.set(true)
            d.events.onDone(d.ids.single())
            instrumentation.waitForIdleSync()
            assertEquals(count, d.chunks.size); assertEquals(1, f.get())
            a.recreate(); instrumentation.waitForIdleSync()
            assertEquals(count, d.chunks.size); assertEquals(1, f.get())
        }
    }
    @Test fun lockPolicyExceptionBeforeConsentHasNoExternalSideEffects() {
        FullSpeechEnvironment.unlockedReader = { throw SecurityException("synthetic lock query") }
        permissionNote(false, { _, _ -> android.content.pm.PackageManager.PERMISSION_GRANTED }) { a, d, f ->
            a.onActivity { it.findViewById<Button>(R.id.full_speech_read).performClick() }
            instrumentation.waitForIdleSync()
            assertEquals(0, f.get()); assertTrue(d.chunks.isEmpty())
            assertFalse(device.hasObject(By.res(context.packageName, "full_speech_consent_confirm")))
        }
    }

    @Test fun cancelledOverflowErrorAndInvalidQuestionNeverOfferPartialText() {
        val data = byteArrayOf(49, 6)
        val hash = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
        val store = LocalModelStore(File(context.noBackupFilesDir, "independent49-invalidstates"), LocalModelStore.Spec(data.size.toLong(), hash))
        store.install(data.inputStream(), null) { false }
        val result = AtomicInteger(2)
        val engine = object : LocalLlmCoordinator.Engine {
            override fun create() = 1L
            override fun load(handle: Long, path: String) = true
            override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
                callback("Partial synthetic result must not be read".toByteArray()); return result.get()
            }
            override fun cancel(handle: Long) {}
            override fun close(handle: Long) {}
        }
        val llm = LocalLlmCoordinator(context.applicationContext as Application, store, { engine })
        LocalLlmCoordinator.setForTests(llm)
        val d = Driver(); val factories = AtomicInteger(); install(d, factories)
        try {
            ActivityScenario.launch(LocalAnswerActivity::class.java).use { a ->
                for ((code, status) in listOf(2 to LocalLlmCoordinator.Status.CANCELLED, 3 to LocalLlmCoordinator.Status.OVERFLOW, 4 to LocalLlmCoordinator.Status.ERROR)) {
                    result.set(code)
                    a.onActivity { it.findViewById<EditText>(R.id.llm_question).setText("Synthetic question"); it.findViewById<Button>(R.id.llm_ask).performClick() }
                    until { llm.snapshot().status == status && !llm.snapshot().busy }
                    instrumentation.waitForIdleSync()
                    a.onActivity { assertFalse(it.findViewById<Button>(R.id.full_speech_read).isEnabled) }
                    assertEquals(0, factories.get()); assertTrue(d.chunks.isEmpty())
                }
                a.onActivity { it.findViewById<EditText>(R.id.llm_question).setText("q".repeat(2049)); it.findViewById<Button>(R.id.llm_ask).performClick() }
                until { llm.snapshot().status == LocalLlmCoordinator.Status.INVALID && !llm.snapshot().busy }
                instrumentation.waitForIdleSync()
                a.onActivity { assertFalse(it.findViewById<Button>(R.id.full_speech_read).isEnabled) }
                assertEquals(0, factories.get()); assertTrue(d.chunks.isEmpty())
            }
        } finally { reset(); LocalLlmCoordinator.setForTests(null); llm.shutdownForTests() }
    }

    @Test fun repeatedReadTapsCannotCreateTwoNativeRequestsFromOneConfirmation() {
        permissionNote(false, { _, _ -> android.content.pm.PackageManager.PERMISSION_DENIED }) { a, d, f ->
            lateinit var cachedRead: Button
            a.onActivity { cachedRead = it.findViewById(R.id.full_speech_read) }
            openConsent(a)
            a.onActivity {
                cachedRead.performClick()
                cachedRead.performClick()
            }
            assertEquals(0, f.get())
            device.findObject(By.res(context.packageName, "full_speech_consent_confirm")).click()
            until({ diagnostic(a, d, f) }) { d.chunks.isNotEmpty() && !AudioRuntime.isBusy() }
            instrumentation.waitForIdleSync()
            assertEquals(1, f.get()); assertEquals(listOf("Permission synthetic note"), d.chunks.toList())
            if (device.hasObject(By.res(context.packageName, "full_speech_consent_confirm"))) {
                device.pressBack(); instrumentation.waitForIdleSync()
            }
            assertEquals(1, f.get())
        }
    }

}
