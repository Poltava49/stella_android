package com.samantha.assistant

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.AlertDialog
import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Rect
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.UiDevice
import com.samantha.core.AudioKind
import com.samantha.core.DictationSession
import com.samantha.core.MemoryNote
import com.samantha.core.OwnerAllocation
import com.samantha.core.SpeechMessage
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Independent API33 UI oracles. Only synthetic strings and fake speech cross the production hosts. */
@RunWith(AndroidJUnit4::class)
class FullSpeechConsentModalIndependentTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)

    private class Driver : SpeechDriver {
        val initialized = AtomicInteger()
        val chunks = CopyOnWriteArrayList<String>()
        val configuredOutputs = CopyOnWriteArrayList<Int>()
        @Volatile var acceptedOutput = HEADSET
        private lateinit var listener: SpeechDriver.Listener
        override fun initialize(listener: SpeechDriver.Listener) {
            initialized.incrementAndGet(); this.listener = listener; listener.onInitialized(null)
        }
        override fun configureRoute(deviceId: Int): Boolean {
            configuredOutputs.add(deviceId)
            return deviceId == acceptedOutput
        }
        override fun routeMatches() = true
        override fun maxTextLength() = 512
        override fun speak(message: SpeechMessage, utteranceId: String): Boolean = error("Separate generic path")
        override fun speakText(chunk: String, utteranceId: String): Boolean {
            chunks.add(chunk); listener.onStarted(utteranceId); listener.onDone(utteranceId); return true
        }
        override fun stop() = true
        override fun shutdown() = true
        override fun releaseRoute() = true
    }

    private inner class Fixture : AutoCloseable {
        val driver = Driver()
        val factories = AtomicInteger()
        val generations = AtomicInteger()
        private val previousNote = AndroidMemoryStorage(context).repository().all().firstOrNull { it.id == NOTE_ID }
        private val data = byteArrayOf(49, 11, 2)
        private val hash = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
        private val store = LocalModelStore(File(context.noBackupFilesDir, "independent49-consent-modal"),
            LocalModelStore.Spec(data.size.toLong(), hash))
        val llm: LocalLlmCoordinator
        init {
            assertFalse(AudioRuntime.isBusy()); assertFalse(InferenceRuntime.isBusy())
            assertFalse(AudioRuntime.ownership.snapshot.quarantined); assertFalse(InferenceRuntime.isQuarantined())
            store.install(data.inputStream(), null) { false }
            val engine = object : LocalLlmCoordinator.Engine {
                override fun create() = 1L
                override fun load(handle: Long, path: String) = true
                override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
                    generations.incrementAndGet(); callback(ANSWER.toByteArray()); return 0
                }
                override fun cancel(handle: Long) {}
                override fun close(handle: Long) {}
            }
            llm = LocalLlmCoordinator(context.applicationContext as Application, store, { engine })
            LocalLlmCoordinator.setForTests(llm)
            FullSpeechEnvironment.headsetReader = { listOf(FullSpeechHeadset(HEADSET, "Synthetic modal wired", false)) }
            FullSpeechEnvironment.factory = { factories.incrementAndGet(); driver }
        }
        fun noSpeech() {
            assertEquals(0, factories.get()); assertEquals(0, driver.initialized.get()); assertTrue(driver.chunks.isEmpty())
        }
        override fun close() {
            FullSpeechEnvironment.factory = null; FullSpeechEnvironment.headsetReader = null
            FullSpeechEnvironment.permissionReader = null; FullSpeechEnvironment.unlockedReader = null
            FullSpeechEnvironment.consentObserver = null
            LocalLlmCoordinator.setForTests(null); llm.shutdownForTests(); store.delete()
            if (previousNote == null) AndroidMemoryStorage(context).repository().delete(NOTE_ID)
        }
    }

    private data class Child(
        val view: View, val params: ViewGroup.LayoutParams,
        val accessibility: Int = view.importantForAccessibility,
        val enabled: Boolean = view.isEnabled,
        val focusable: Boolean = view.isFocusable,
        val focusableInTouchMode: Boolean = view.isFocusableInTouchMode,
        val visibility: Int = view.visibility,
    )
    private data class Modal(
        val window: Window, val root: ViewGroup, val children: List<Child>,
        val panel: View, val positive: Button, val negative: Button,
    )

    private fun until(predicate: () -> Boolean) {
        assertTrue("Expected bounded UI state", device.wait(object : Condition<UiDevice, Boolean> {
            override fun apply(device: UiDevice) = predicate()
        }, 15_000L))
    }

    private fun <A : Activity> open(scenario: ActivityScenario<A>, position: Int = 1): Modal {
        scenario.onActivity { it.findViewById<Spinner>(R.id.full_speech_headsets).setSelection(position) }
        UiTestViewport.reveal(R.id.full_speech_read)
        until {
            var ready = false
            scenario.onActivity { ready = it.findViewById<Button>(R.id.full_speech_read).isEnabled && it.hasWindowFocus() }
            ready
        }
        lateinit var window: Window
        lateinit var root: ViewGroup
        lateinit var children: List<Child>
        scenario.onActivity { activity ->
            window = activity.window; root = activity.findViewById(R.id.os1_root)
            children = (0 until root.childCount).map { Child(root.getChildAt(it), root.getChildAt(it).layoutParams) }
            activity.findViewById<Button>(R.id.full_speech_read).performClick()
        }
        until { device.hasObject(By.res(context.packageName, "full_speech_consent_panel")) }
        lateinit var panel: View
        lateinit var positive: Button
        lateinit var negative: Button
        scenario.onActivity { activity ->
            assertSame(window, activity.window); assertSame(root, activity.findViewById<ViewGroup>(R.id.os1_root))
            assertTrue("Same-window panel must keep actual focus", activity.hasWindowFocus())
            assertTrue(children.isNotEmpty()); children.forEach { assertNull(it.view.parent) }
            panel = activity.findViewById(R.id.full_speech_consent_panel)
            positive = activity.findViewById(R.id.full_speech_consent_confirm)
            negative = activity.findViewById(R.id.full_speech_consent_cancel)
            assertEquals(activity.getString(R.string.full_speech_consent_title), activity.findViewById<TextView>(R.id.full_speech_consent_title).text)
            assertEquals(activity.getString(R.string.full_speech_consent_message), activity.findViewById<TextView>(R.id.full_speech_consent_warning).text)
            assertEquals(activity.getString(R.string.full_speech_read), positive.text)
            assertEquals(activity.getString(R.string.full_speech_cancel), negative.text)
            assertTrue(activity.findViewById<TextView>(R.id.full_speech_consent_title).isAccessibilityHeading)
            assertEquals(activity.getString(R.string.full_speech_consent_title), panel.accessibilityPaneTitle?.toString())
            assertTrue(descendants(panel).none { it is EditText })
            assertEquals(root.windowToken, panel.windowToken)
        }
        return Modal(window, root, children, panel, positive, negative)
    }

    private fun <A : Activity> restored(scenario: ActivityScenario<A>, modal: Modal) {
        until { !device.hasObject(By.res(context.packageName, "full_speech_consent_panel")) }
        scenario.onActivity { activity ->
            assertSame(modal.window, activity.window); assertSame(modal.root, activity.findViewById<ViewGroup>(R.id.os1_root))
            assertEquals(modal.children.size, modal.root.childCount)
            modal.children.forEachIndexed { index, child ->
                assertSame(child.view, modal.root.getChildAt(index)); assertSame(child.params, child.view.layoutParams)
                assertEquals(child.accessibility, child.view.importantForAccessibility)
                assertEquals(child.enabled, child.view.isEnabled); assertEquals(child.focusable, child.view.isFocusable)
                assertEquals(child.focusableInTouchMode, child.view.isFocusableInTouchMode); assertEquals(child.visibility, child.view.visibility)
            }
            assertNull(modal.panel.parent)
        }
    }

    private fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup) {
        (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) }
    } else emptyList()

    private fun selectMemory(scenario: ActivityScenario<MemoryActivity>) {
        until {
            var selected = false
            scenario.onActivity { activity ->
                val root = activity.findViewById<View>(R.id.os1_root)
                val text = descendants(root).filterIsInstance<TextView>().firstOrNull { it.text.toString() == NOTE }
                val card = text?.parent as? ViewGroup
                val button = card?.findViewById<Button>(R.id.full_speech_note_read)
                if (button != null) { button.performClick(); selected = true }
            }
            selected
        }
    }

    private fun memory(): ActivityScenario<MemoryActivity> {
        AndroidMemoryStorage(context).repository().save(MemoryNote(NOTE_ID, 1, NOTE))
        return ActivityScenario.launch(MemoryActivity::class.java).also(::selectMemory)
    }

    private fun local(fixture: Fixture): ActivityScenario<LocalAnswerActivity> {
        val before = fixture.generations.get()
        return ActivityScenario.launch(LocalAnswerActivity::class.java).also { scenario ->
            scenario.onActivity {
                it.findViewById<EditText>(R.id.llm_question).setText(QUESTION)
                it.findViewById<Button>(R.id.llm_ask).performClick()
            }
            until { fixture.generations.get() == before + 1 && fixture.llm.snapshot().status == LocalLlmCoordinator.Status.DONE && !fixture.llm.snapshot().busy }
        }
    }

    private fun voice(fixture: Fixture): ActivityScenario<VoiceInputActivity> {
        val before = fixture.generations.get()
        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
        }
        val scenario = ActivityScenario.launch<VoiceInputActivity>(Intent(context, VoiceInputActivity::class.java)
            .putExtra(VoiceInputActivity.EXTRA_LOCAL_QUESTION, true))
        scenario.onActivity { activity ->
            val source = DictationSession(49_110_001) { 0L }
            activity.bindSession(source)
            assertTrue(source.confirmRoute(source.token)); assertTrue(source.append(source.token, shortArrayOf(1, -1), 2))
            assertTrue(source.finishCapture(source.token))
            val pcm = checkNotNull(source.captureReleased(source.token, true))
            try { activity.showProposal(source, checkNotNull(source.complete(source.token, QUESTION))) }
            finally { pcm.bytes.fill(0) }
            activity.findViewById<Button>(R.id.voice_question_ask).performClick()
        }
        until { fixture.generations.get() == before + 1 && fixture.llm.snapshot().status == LocalLlmCoordinator.Status.DONE && !fixture.llm.snapshot().busy }
        return scenario
    }

    @Test fun memoryDetachesWholeScreenAndBlocksRetainedUserCommands() {
        Fixture().use { fixture ->
            memory().use { scenario ->
                val before = AndroidMemoryStorage(context).repository().all()
                lateinit var buttons: List<Button>
                scenario.onActivity { buttons = descendants(it.findViewById<ViewGroup>(R.id.os1_root)).filterIsInstance<Button>() }
                assertTrue(buttons.any { it.id == R.id.os1_nav_home })
                val modal = open(scenario)
                scenario.onActivity {
                    buttons.forEach { button ->
                        button.performClick()
                        button.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)
                    }
                }
                instrumentation.waitForIdleSync()
                assertEquals(Lifecycle.State.RESUMED, scenario.state)
                assertTrue(device.hasObject(By.res(context.packageName, "full_speech_consent_panel")))
                assertEquals(before, AndroidMemoryStorage(context).repository().all())
                fixture.noSpeech(); assertFalse(AudioRuntime.isBusy()); assertEquals(0, fixture.generations.get())
                UiTestViewport.reveal(R.id.full_speech_consent_cancel)
                device.findObject(By.res(context.packageName, "full_speech_consent_cancel")).click()
                restored(scenario, modal)
                scenario.onActivity { assertTrue(it.hasWindowFocus()) }
                assertEquals(before, AndroidMemoryStorage(context).repository().all())
                fixture.noSpeech()
            }
        }
    }

    private fun <A : Activity> selectorsBlockUserButAcceptTrustedDeviceChange(
        scenario: ActivityScenario<A>, fixture: Fixture, voice: Boolean,
    ) {
        lateinit var selected: Spinner
        lateinit var selectors: List<Spinner>
        scenario.onActivity {
            selected = it.findViewById(R.id.full_speech_headsets)
            selectors = if (voice) listOf(selected, it.findViewById(R.id.voice_devices)) else listOf(selected)
        }
        val modal = open(scenario)
        scenario.onActivity { activity ->
            selectors.forEach {
                assertFalse("Cached selector USER activation must be rejected", it.performClick())
                it.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)
            }
            assertSame(modal.panel, activity.findViewById<View>(R.id.full_speech_consent_panel))
            assertTrue(activity.hasWindowFocus())
        }
        instrumentation.waitForIdleSync()
        fixture.noSpeech()
        assertTrue(device.hasObject(By.res(context.packageName, "full_speech_consent_panel")))
        scenario.onActivity { activity ->
            selected.setSelection(2)
            assertEquals(2, selected.selectedItemPosition)
            assertNull("Trusted output selection must revoke in the same main turn",
                activity.findViewById<View>(R.id.full_speech_consent_panel))
        }
        until { !device.hasObject(By.res(context.packageName, "full_speech_consent_panel")) }
        scenario.onActivity { modal.positive.performClick(); assertEquals(2, selected.selectedItemPosition) }
        fixture.noSpeech(); assertFalse(AudioRuntime.isBusy())
    }

    @Test fun cachedHeadsetAndVoiceSelectorsBlockUserButTrustedSelectionRevokesConsent() {
        Fixture().use { fixture ->
            FullSpeechEnvironment.headsetReader = { listOf(
                FullSpeechHeadset(HEADSET, "Synthetic first wired", false),
                FullSpeechHeadset(HEADSET + 1, "Synthetic second wired", false),
            ) }
            memory().use { selectorsBlockUserButAcceptTrustedDeviceChange(it, fixture, false) }
            voice(fixture).use { selectorsBlockUserButAcceptTrustedDeviceChange(it, fixture, true) }
        }
    }

    /** M09: every host and overload uses the real detached OUTPUT Spinner, never a private clear. */
    private fun <A : Activity> synchronousOutputSelection(
        scenario: ActivityScenario<A>, fixture: Fixture, animated: Boolean, expectedText: String,
    ) {
        fun change(selector: Spinner, position: Int) {
            if (animated) selector.setSelection(position, false) else selector.setSelection(position)
        }
        lateinit var selector: Spinner
        lateinit var retainedListener: AdapterView.OnItemSelectedListener
        scenario.onActivity {
            selector = it.findViewById(R.id.full_speech_headsets)
            retainedListener = checkNotNull(selector.onItemSelectedListener)
            assertEquals(3, selector.adapter.count)
            assertEquals("Synthetic first wired", selector.adapter.getItem(1).toString())
            assertEquals("Synthetic second wired", selector.adapter.getItem(2).toString())
            assertEquals("Initialization must retain the placeholder", 0, selector.selectedItemPosition)
            assertFalse(it.findViewById<Button>(R.id.full_speech_read).isEnabled)
            assertNull(it.findViewById<View>(R.id.full_speech_consent_panel))
        }
        fixture.noSpeech(); assertFalse(AudioRuntime.isBusy())
        val first = open(scenario)
        scenario.onActivity { activity ->
            assertFalse(selector.performClick())
            selector.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)
            assertSame(first.panel, activity.findViewById<View>(R.id.full_speech_consent_panel))
            assertTrue(activity.hasWindowFocus())
            change(selector, 2)
            assertEquals(2, selector.selectedItemPosition)
            assertNull("No layout/reattach/poll is allowed before trusted revoke",
                activity.findViewById<View>(R.id.full_speech_consent_panel))
            first.positive.performClick()
        }
        fixture.noSpeech(); assertFalse(AudioRuntime.isBusy())
        // A later restore/listener notification must not roll the real output back to1.
        instrumentation.waitForIdleSync()
        scenario.onActivity { assertEquals(2, selector.selectedItemPosition) }
        for (invalid in listOf(0, -1, 3)) {
            val pending = open(scenario, 2)
            scenario.onActivity { activity ->
                change(selector, invalid)
                assertNull("Placeholder/invalid output must revoke immediately",
                    activity.findViewById<View>(R.id.full_speech_consent_panel))
                pending.positive.performClick()
                assertFalse(activity.findViewById<Button>(R.id.full_speech_read).isEnabled)
            }
            fixture.noSpeech(); assertFalse(AudioRuntime.isBusy())
            instrumentation.waitForIdleSync()
            scenario.onActivity {
                // The normal adapter remains authoritative; invalid input cannot install a stale device.
                assertEquals(3, selector.adapter.count)
                assertFalse(it.findViewById<Button>(R.id.full_speech_read).isEnabled)
            }
        }
        val current = open(scenario, 2)
        scenario.onActivity { activity ->
            change(selector, 2)
            change(selector, 2)
            // Exercise the existing duplicate listener path without inventing a domain API.
            val originalListener = retainedListener
            originalListener.onItemSelected(selector, selector.selectedView, 2, selector.adapter.getItemId(2))
            // Controlled adversarial callback replay, not a claim that Android queued these events.
            // The real setSelection above already exercised close/restore on the same objects.
            originalListener.onItemSelected(selector, selector.selectedView, 1, selector.adapter.getItemId(1))
            originalListener.onNothingSelected(selector)
            assertEquals(2, selector.selectedItemPosition)
            assertSame("Idempotence must retain fresh consent", current.panel,
                activity.findViewById<View>(R.id.full_speech_consent_panel))
            first.positive.performClick(); first.negative.performClick()
            assertSame(current.panel, activity.findViewById<View>(R.id.full_speech_consent_panel))
        }
        fixture.noSpeech()
        fixture.driver.acceptedOutput = HEADSET + 1
        scenario.onActivity { current.positive.performClick(); current.positive.performClick() }
        until { fixture.driver.chunks.isNotEmpty() && !AudioRuntime.isBusy() }
        assertEquals("Same-position and duplicate callbacks must leave consent usable exactly once", 1, fixture.factories.get())
        assertEquals(listOf(expectedText), fixture.driver.chunks.toList())
        assertTrue(fixture.driver.configuredOutputs.isNotEmpty())
        assertTrue(fixture.driver.configuredOutputs.all { it == HEADSET + 1 })
        scenario.onActivity { assertEquals(2, selector.selectedItemPosition) }
    }

    /** Independent fixture: replacement cannot mask an unusable idempotent consent attempt. */
    private fun <A : Activity> currentOutputListReplacement(
        scenario: ActivityScenario<A>, fixture: Fixture, animated: Boolean, expectedText: String,
    ) {
        fun change(selector: Spinner, position: Int) {
            if (animated) selector.setSelection(position, false) else selector.setSelection(position)
        }
        lateinit var selector: Spinner
        lateinit var retainedListener: AdapterView.OnItemSelectedListener
        scenario.onActivity {
            selector = it.findViewById(R.id.full_speech_headsets)
            retainedListener = checkNotNull(selector.onItemSelectedListener)
            assertEquals(3, selector.adapter.count)
            assertEquals("Synthetic second wired", selector.adapter.getItem(2).toString())
        }
        val first = open(scenario)
        scenario.onActivity { activity ->
            change(selector, 2)
            assertEquals(2, selector.selectedItemPosition)
            assertNull(activity.findViewById<View>(R.id.full_speech_consent_panel))
            first.positive.performClick()
        }
        fixture.noSpeech(); assertFalse(AudioRuntime.isBusy())
        val current = open(scenario, 2)
        // Real trusted refresh replaces the device at the SAME adapter index, not just its label.
        FullSpeechEnvironment.headsetReader = { listOf(
            FullSpeechHeadset(HEADSET, "Synthetic first wired", false),
            FullSpeechHeadset(HEADSET + 2, "Synthetic replacement wired", false),
        ) }
        scenario.onActivity { activity ->
            productionControls(activity).reloadHeadsets()
            assertNull("Removing the selected real output revokes synchronously",
                activity.findViewById<View>(R.id.full_speech_consent_panel))
            assertEquals(3, selector.adapter.count)
            assertEquals("Synthetic replacement wired", selector.adapter.getItem(2).toString())
            assertEquals(0, selector.selectedItemPosition)
            assertFalse(activity.findViewById<Button>(R.id.full_speech_read).isEnabled)
            current.positive.performClick(); first.positive.performClick()
            // Repeated same-list initialization must not select a random output or revive authority.
            productionControls(activity).reloadHeadsets()
            productionControls(activity).reloadHeadsets()
            assertEquals(0, selector.selectedItemPosition)
            assertFalse(activity.findViewById<Button>(R.id.full_speech_read).isEnabled)
            change(selector, 2)
            productionControls(activity).reloadHeadsets()
            assertEquals(2, selector.selectedItemPosition)
            assertEquals("Synthetic replacement wired", selector.selectedItem.toString())
            assertNull(activity.findViewById<View>(R.id.full_speech_consent_panel))
        }
        fixture.noSpeech(); assertFalse(AudioRuntime.isBusy())
        val replacement = open(scenario, 2)
        scenario.onActivity { activity ->
            // The retained production listener must read the current list, not an old device payload.
            retainedListener.onItemSelected(selector, selector.selectedView, 1, selector.adapter.getItemId(1))
            retainedListener.onNothingSelected(selector)
            assertEquals(2, selector.selectedItemPosition)
            assertSame(replacement.panel, activity.findViewById<View>(R.id.full_speech_consent_panel))
            current.positive.performClick(); current.negative.performClick()
            assertSame(replacement.panel, activity.findViewById<View>(R.id.full_speech_consent_panel))
        }
        fixture.noSpeech()
        fixture.driver.acceptedOutput = HEADSET + 2
        scenario.onActivity { replacement.positive.performClick(); replacement.positive.performClick() }
        until { fixture.driver.chunks.isNotEmpty() && !AudioRuntime.isBusy() }
        assertEquals(1, fixture.factories.get())
        assertEquals(listOf(expectedText), fixture.driver.chunks.toList())
        assertTrue(fixture.driver.configuredOutputs.isNotEmpty())
        assertTrue("Only the actually selected current-list output may reach the driver",
            fixture.driver.configuredOutputs.all { it == HEADSET + 2 })
        scenario.onActivity { assertEquals(2, selector.selectedItemPosition) }
    }

    /** Readonly access to an existing app-owned field; never Android internals or a domain mutation. */
    private fun productionControls(activity: Activity): FullSpeechControls = when (activity) {
        is MemoryActivity -> activity.fullSpeechControls
        is LocalAnswerActivity -> activity.fullSpeechControls
        is VoiceInputActivity -> {
            val holder = VoiceInputActivity::class.java.declaredFields.single { it.type == VoiceQuestionActions::class.java }
            holder.isAccessible = true
            try { (holder.get(activity) as VoiceQuestionActions).fullSpeechControls }
            finally { holder.isAccessible = false }
        }
        else -> error("Unexpected full-speech host")
    }

    private fun twoOutputs() {
        FullSpeechEnvironment.headsetReader = { listOf(
            FullSpeechHeadset(HEADSET, "Synthetic first wired", false),
            FullSpeechHeadset(HEADSET + 1, "Synthetic second wired", false),
        ) }
    }

    @Test fun bothOutputSelectionOverloadsRevokeSynchronouslyOnMemory() {
        for (animated in listOf(false, true)) Fixture().use { fixture ->
            twoOutputs()
            memory().use { synchronousOutputSelection(it, fixture, animated, NOTE) }
        }
        for (animated in listOf(false, true)) Fixture().use { fixture ->
            twoOutputs()
            memory().use { currentOutputListReplacement(it, fixture, animated, NOTE) }
        }
    }

    @Test fun bothOutputSelectionOverloadsRevokeSynchronouslyOnLocalAnswer() {
        for (animated in listOf(false, true)) Fixture().use { fixture ->
            twoOutputs()
            local(fixture).use { synchronousOutputSelection(it, fixture, animated, ANSWER) }
        }
        for (animated in listOf(false, true)) Fixture().use { fixture ->
            twoOutputs()
            local(fixture).use { currentOutputListReplacement(it, fixture, animated, ANSWER) }
        }
    }

    @Test fun bothOutputSelectionOverloadsRevokeSynchronouslyOnVoiceAnswer() {
        for (animated in listOf(false, true)) Fixture().use { fixture ->
            twoOutputs()
            voice(fixture).use { synchronousOutputSelection(it, fixture, animated, ANSWER) }
        }
        for (animated in listOf(false, true)) Fixture().use { fixture ->
            twoOutputs()
            voice(fixture).use { currentOutputListReplacement(it, fixture, animated, ANSWER) }
        }
    }

    /** Source-supported AbsSpinner old-position edge; no idle/layout between the two calls. */
    private fun <A : Activity> crossOverloadBeforeLayout(
        scenario: ActivityScenario<A>, fixture: Fixture, expectedText: String,
    ) {
        lateinit var selector: Spinner
        lateinit var originalListener: AdapterView.OnItemSelectedListener
        scenario.onActivity {
            selector = it.findViewById(R.id.full_speech_headsets)
            selector.setSelection(1)
            originalListener = checkNotNull(selector.onItemSelectedListener)
        }
        UiTestViewport.reveal(R.id.full_speech_read)
        until {
            var laidOut = false
            scenario.onActivity {
                laidOut = selector.isLaidOut && selector.selectedItemPosition == 1 &&
                    (selector.selectedView as? TextView)?.text?.toString() == "Synthetic first wired"
            }
            laidOut
        }
        val first = open(scenario)
        scenario.onActivity { activity ->
            assertEquals(1, selector.selectedItemPosition)
            selector.setSelection(2)
            assertEquals(2, selector.selectedItemPosition)
            selector.setSelection(1, false)
            assertEquals("The final real request must win without a layout turn", 1, selector.selectedItemPosition)
            assertNull(activity.findViewById<View>(R.id.full_speech_consent_panel))
            first.positive.performClick()
        }
        fixture.noSpeech(); assertFalse(AudioRuntime.isBusy())
        val current = open(scenario, 1)
        scenario.onActivity { activity ->
            // Explicit controlled old-payload replay, not an asserted OS-queued callback.
            originalListener.onItemSelected(selector, selector.selectedView, 2, selector.adapter.getItemId(2))
            originalListener.onNothingSelected(selector)
            assertEquals(1, selector.selectedItemPosition)
            assertSame(current.panel, activity.findViewById<View>(R.id.full_speech_consent_panel))
            first.positive.performClick(); first.negative.performClick()
            assertSame(current.panel, activity.findViewById<View>(R.id.full_speech_consent_panel))
        }
        fixture.noSpeech()
        scenario.onActivity { current.positive.performClick() }
        until { fixture.driver.chunks.isNotEmpty() && !AudioRuntime.isBusy() }
        assertEquals(1, fixture.factories.get()); assertEquals(listOf(expectedText), fixture.driver.chunks.toList())
        assertTrue(fixture.driver.configuredOutputs.isNotEmpty())
        assertTrue(fixture.driver.configuredOutputs.all { it == HEADSET })
    }

    @Test fun crossOverloadBeforeLayoutKeepsFinalOutputOnMemory() {
        Fixture().use { fixture ->
            twoOutputs(); memory().use { crossOverloadBeforeLayout(it, fixture, NOTE) }
        }
    }

    @Test fun crossOverloadBeforeLayoutKeepsFinalOutputOnLocalAnswer() {
        Fixture().use { fixture ->
            twoOutputs(); local(fixture).use { crossOverloadBeforeLayout(it, fixture, ANSWER) }
        }
    }

    @Test fun crossOverloadBeforeLayoutKeepsFinalOutputOnVoiceAnswer() {
        Fixture().use { fixture ->
            twoOutputs(); voice(fixture).use { crossOverloadBeforeLayout(it, fixture, ANSWER) }
        }
    }

    private fun systemNode(viewId: Int): AccessibilityNodeInfo {
        val id = context.resources.getResourceName(viewId)
        val nodes = instrumentation.uiAutomation.windows.flatMap { it.root?.findAccessibilityNodeInfosByViewId(id) ?: emptyList() }
        assertTrue("System accessibility node is required before detach", nodes.isNotEmpty())
        return nodes.first()
    }

    private fun clickableImeKey(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (root.isClickable && (root.text ?: root.contentDescription)?.toString()?.matches(Regex("[A-Za-zА-Яа-я]")) == true) return root
        for (index in 0 until root.childCount) {
            val child = root.getChild(index) ?: continue
            val key = clickableImeKey(child)
            if (key != null) return key
        }
        return null
    }

    private inline fun <T> setting(namespace: String, name: String, value: String, body: () -> T): T {
        val previous = device.executeShellCommand("settings get $namespace $name").trim()
        require(previous == "null" || previous.toFloatOrNull() != null)
        try {
            device.executeShellCommand("settings put $namespace $name $value")
            assertEquals(value.toFloat(), device.executeShellCommand("settings get $namespace $name").trim().toFloat(), 0.001f)
            return body()
        } finally {
            if (previous == "null") device.executeShellCommand("settings delete $namespace $name")
            else device.executeShellCommand("settings put $namespace $name $previous")
            assertEquals(previous, device.executeShellCommand("settings get $namespace $name").trim())
        }
    }

    @Test fun systemCachedNodesKeysAndImeCannotEditDetachedQuestion() {
        val automation = instrumentation.uiAutomation
        val previousInfo = automation.serviceInfo
        val info = automation.serviceInfo
        info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        automation.serviceInfo = info
        try {
            setting("secure", "show_ime_with_hard_keyboard", "1") {
                Fixture().use { fixture ->
                    local(fixture).use { scenario ->
                        lateinit var field: EditText
                        UiTestViewport.reveal(R.id.llm_question)
                        scenario.onActivity { activity ->
                            field = activity.findViewById(R.id.llm_question)
                            field.requestFocus()
                            activity.getSystemService(InputMethodManager::class.java).showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
                        }
                        until {
                            var visible = false
                            scenario.onActivity { visible = it.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true }
                            visible && automation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                        }
                        var original = ""
                        scenario.onActivity { original = field.text.toString() }
                        val cachedField = systemNode(R.id.llm_question)
                        UiTestViewport.reveal(R.id.full_speech_read)
                        val cachedRead = systemNode(R.id.full_speech_read)
                        var imeKey: AccessibilityNodeInfo? = null
                        until {
                            imeKey = automation.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.root?.let(::clickableImeKey)
                            imeKey != null
                        }
                        val modal = open(scenario)
                        val replacement = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Synthetic blocked replacement") }
                        cachedField.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, replacement)
                        cachedRead.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        // This goes through the system IME window node, not an EditText InputConnection created by the test.
                        checkNotNull(imeKey).performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        listOf(KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_TAB,
                            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP).forEach { device.pressKeyCode(it) }
                        instrumentation.waitForIdleSync()
                        scenario.onActivity {
                            assertEquals(original, field.text.toString())
                            val focus = it.window.decorView.findFocus()
                            assertNotNull("Panel must retain keyboard focus", focus)
                            assertTrue(descendants(modal.panel).any { candidate -> candidate === focus })
                        }
                        assertTrue(device.hasObject(By.res(context.packageName, "full_speech_consent_panel")))
                        assertEquals(1, fixture.generations.get()); fixture.noSpeech()
                        scenario.onActivity { modal.negative.performClick() }
                        restored(scenario, modal)
                        scenario.onActivity { assertEquals(original, field.text.toString()) }
                    }
                }
            }
        } finally { automation.serviceInfo = previousInfo }
    }

    private fun bounds(view: View): Rect = Rect().also { assertTrue(view.getGlobalVisibleRect(it)) }

    @Test fun outsideTouchAndNegativeClosingSequenceCannotActivateBackground() {
        Fixture().use { fixture ->
            local(fixture).use { scenario ->
                UiTestViewport.reveal(R.id.llm_question)
                lateinit var originalBounds: Rect
                scenario.onActivity { originalBounds = bounds(it.findViewById(R.id.llm_question)) }
                val modal = open(scenario)
                lateinit var positive: Rect
                lateinit var negative: Rect
                scenario.onActivity { positive = bounds(modal.positive); negative = bounds(modal.negative) }
                val candidates = listOf(originalBounds.left + 1 to originalBounds.top + 1,
                    originalBounds.centerX() to originalBounds.centerY(), originalBounds.right - 1 to originalBounds.bottom - 1)
                val point = candidates.firstOrNull { (x, y) -> !positive.contains(x, y) && !negative.contains(x, y) }
                assertNotNull("Old target needs a point outside the current legitimate panel buttons", point)
                val (x, y) = checkNotNull(point)
                device.click(x, y); instrumentation.waitForIdleSync()
                assertTrue(device.hasObject(By.res(context.packageName, "full_speech_consent_panel")))
                assertEquals(1, fixture.generations.get()); fixture.noSpeech()
                UiTestViewport.reveal(R.id.full_speech_consent_cancel)
                scenario.onActivity { negative = bounds(modal.negative) }
                device.click(negative.centerX(), negative.centerY())
                restored(scenario, modal)
                scenario.onActivity { assertEquals(QUESTION, it.findViewById<EditText>(R.id.llm_question).text.toString()) }
                assertEquals(Lifecycle.State.RESUMED, scenario.state)
                assertTrue(fixture.llm.snapshot().installed); assertEquals(1, fixture.generations.get()); fixture.noSpeech()
            }
        }
    }

    @Test fun retainedButtonsFromPreviousPanelCannotConsumeNewConsent() {
        Fixture().use { fixture ->
            local(fixture).use { scenario ->
                val old = open(scenario)
                scenario.onActivity { old.negative.performClick() }
                restored(scenario, old); fixture.noSpeech()
                val current = open(scenario)
                scenario.onActivity {
                    old.positive.performClick(); old.negative.performClick()
                    assertSame(current.panel, it.findViewById<View>(R.id.full_speech_consent_panel))
                }
                fixture.noSpeech()
                scenario.onActivity { current.positive.performClick(); current.positive.performClick() }
                until { fixture.driver.chunks.isNotEmpty() && !AudioRuntime.isBusy() }
                assertEquals(listOf(ANSWER), fixture.driver.chunks.toList()); assertEquals(1, fixture.factories.get())
                scenario.onActivity { old.positive.performClick(); current.positive.performClick() }
                instrumentation.waitForIdleSync()
                assertEquals(1, fixture.factories.get()); assertEquals(listOf(ANSWER), fixture.driver.chunks.toList())
            }
        }
    }

    private fun <A : Activity> externalFocus(scenario: ActivityScenario<A>, fixture: Fixture) {
        val modal = open(scenario)
        var external: AlertDialog? = null
        try {
            scenario.onActivity {
                // A test-only foreign window probes real OS focus delivery; this is never the consent implementation.
                external = AlertDialog.Builder(it).setMessage("Synthetic external focus probe").setPositiveButton("Close", null).create().also { window -> window.show() }
            }
            until {
                var lost = false
                scenario.onActivity { lost = !it.hasWindowFocus() }
                lost && !device.hasObject(By.res(context.packageName, "full_speech_consent_panel"))
            }
            fixture.noSpeech()
            scenario.onActivity { external?.dismiss() }
            until { var focused = false; scenario.onActivity { focused = it.hasWindowFocus() }; focused }
            restored(scenario, modal)
            scenario.onActivity { modal.positive.performClick() }
            instrumentation.waitForIdleSync()
            fixture.noSpeech(); assertFalse(AudioRuntime.isBusy())
            assertFalse(device.hasObject(By.res(context.packageName, "full_speech_consent_panel")))
        } finally { scenario.onActivity { external?.dismiss() } }
    }

    @Test fun actualExternalWindowFocusLossRevokesAllThreeHostConsents() {
        Fixture().use { fixture ->
            memory().use { externalFocus(it, fixture) }
            local(fixture).use { externalFocus(it, fixture) }
            voice(fixture).use { externalFocus(it, fixture) }
        }
    }

    private fun <A : Activity> backThenFinish(scenario: ActivityScenario<A>, fixture: Fixture) {
        val modal = open(scenario)
        device.pressBack(); restored(scenario, modal)
        assertEquals(Lifecycle.State.RESUMED, scenario.state); fixture.noSpeech()
        device.pressBack()
        until { scenario.state == Lifecycle.State.DESTROYED }
        instrumentation.runOnMainSync { modal.positive.performClick(); modal.negative.performClick() }
        fixture.noSpeech()
    }

    @Test fun ordinaryBackCancelsPanelThenNormalHostNavigationWorksOnThreeHosts() {
        Fixture().use { fixture ->
            memory().use { backThenFinish(it, fixture) }
            local(fixture).use { backThenFinish(it, fixture) }
            voice(fixture).use { backThenFinish(it, fixture) }
        }
    }

    @Test fun livePermissionPresentationIsNotRolledBackWhenDetachedScreenReturns() {
        Fixture().use { fixture ->
            val permission = AtomicInteger(android.content.pm.PackageManager.PERMISSION_GRANTED)
            FullSpeechEnvironment.permissionReader = { _, _ -> permission.get() }
            local(fixture).use { scenario ->
                lateinit var request: Button
                scenario.onActivity { request = it.findViewById(R.id.full_speech_bluetooth); assertEquals(View.GONE, request.visibility) }
                val modal = open(scenario)
                // Wired playback has no Bluetooth gate. The production periodic render still updates the permission button.
                permission.set(android.content.pm.PackageManager.PERMISSION_DENIED)
                until { var updated = false; scenario.onActivity { updated = request.visibility == View.VISIBLE }; updated }
                assertTrue(device.hasObject(By.res(context.packageName, "full_speech_consent_panel")))
                scenario.onActivity {
                    modal.negative.performClick()
                    // Observe before the next periodic render could repair a stale snapshot restore.
                    assertEquals(View.VISIBLE, request.visibility)
                    assertEquals(ANSWER, it.findViewById<TextView>(R.id.llm_answer).text.toString())
                }
                restored(scenario, modal); fixture.noSpeech()
            }
        }
    }

    @Test fun negativeConsentNeverReleasesAnotherAudioOwner() {
        Fixture().use { fixture ->
            local(fixture).use { scenario ->
                val modal = open(scenario)
                val foreignOwner = (AudioRuntime.nextOwner() as? OwnerAllocation.Granted)?.owner ?: error("Unexpected Denied in audio owner test fixture")
                assertTrue(AudioRuntime.ownership.acquire(foreignOwner, AudioKind.DIAGNOSTIC))
                try {
                    scenario.onActivity { modal.negative.performClick() }
                    assertEquals(foreignOwner, AudioRuntime.ownership.snapshot.owner)
                    fixture.noSpeech()
                } finally { assertTrue(AudioRuntime.ownership.completeCleanup(foreignOwner, true)) }
            }
        }
    }

    @Test fun recreateCannotCarryOldConsentButtonsIntoNewSource() {
        Fixture().use { fixture ->
            local(fixture).use { scenario ->
                val old = open(scenario)
                val state = Bundle()
                scenario.onActivity { instrumentation.callActivityOnSaveInstanceState(it, state) }
                assertFalse(state.toString().contains(QUESTION)); assertFalse(state.toString().contains(ANSWER))
                scenario.recreate()
                until { var focused = false; scenario.onActivity { focused = it.hasWindowFocus() }; focused }
                scenario.onActivity {
                    assertNotSame(old.window, it.window)
                    assertNotSame(old.root, it.findViewById<ViewGroup>(R.id.os1_root))
                    assertNull(it.findViewById<View>(R.id.full_speech_consent_panel))
                    assertNull(old.panel.parent); assertNull(old.positive.windowToken)
                    old.positive.performClick(); old.negative.performClick()
                    it.findViewById<EditText>(R.id.llm_question).setText("Synthetic fresh question after recreate")
                    it.findViewById<Button>(R.id.llm_ask).performClick()
                }
                until { fixture.generations.get() == 2 && !fixture.llm.snapshot().busy }
                fixture.noSpeech()
                val current = open(scenario)
                scenario.onActivity {
                    old.positive.performClick(); old.negative.performClick()
                    assertSame(current.panel, it.findViewById<View>(R.id.full_speech_consent_panel))
                }
                fixture.noSpeech()
                scenario.onActivity { current.positive.performClick() }
                until { fixture.driver.chunks.isNotEmpty() && !AudioRuntime.isBusy() }
                assertEquals(listOf(ANSWER), fixture.driver.chunks.toList()); assertEquals(1, fixture.factories.get())
            }
        }
    }

    private fun <A : Activity> visibleEdge(scenario: ActivityScenario<A>, id: Int, bottom: Boolean) {
        scenario.onActivity { activity ->
            val view = activity.findViewById<TextView>(id)
            val edge = minOf(view.height, view.lineHeight.coerceAtLeast(1))
            val top = if (bottom) view.height - edge else 0
            assertTrue(view.requestRectangleOnScreen(Rect(0, top, view.width, top + edge), true) || view.isShown)
        }
        instrumentation.waitForIdleSync()
        scenario.onActivity { activity ->
            val view = activity.findViewById<TextView>(id)
            val visible = Rect(); assertTrue(view.getLocalVisibleRect(visible))
            val edge = minOf(view.height, view.lineHeight.coerceAtLeast(1))
            if (bottom) assertTrue(visible.bottom >= view.height && visible.top <= view.height - edge)
            else assertTrue(visible.top <= 0 && visible.bottom >= edge)
        }
    }

    @Test fun fontScaleTwoActuallyRendersScrollableWarningAndBothButtons() {
        val previousFont = context.resources.configuration.fontScale
        try {
            setting("system", Settings.System.FONT_SCALE, "2.0") {
                until { kotlin.math.abs(context.resources.configuration.fontScale - 2f) < 0.01f }
                Fixture().use { fixture ->
                    memory().use { scenario ->
                        scenario.onActivity {
                            assertEquals(2f, it.resources.configuration.fontScale, 0.01f)
                            val root = it.findViewById<View>(R.id.os1_root)
                            assertTrue("Small CI viewport is required", root.width / it.resources.displayMetrics.density <= 600f)
                        }
                        val modal = open(scenario)
                        visibleEdge(scenario, R.id.full_speech_consent_warning, false)
                        visibleEdge(scenario, R.id.full_speech_consent_warning, true)
                        for (id in listOf(R.id.full_speech_consent_confirm, R.id.full_speech_consent_cancel)) {
                            UiTestViewport.reveal(id)
                            scenario.onActivity {
                                val button = it.findViewById<Button>(id)
                                val actual = bounds(button)
                                assertEquals(button.width, actual.width()); assertEquals(button.height, actual.height())
                            }
                        }
                        fixture.noSpeech()
                        var secure = false
                        scenario.onActivity {
                            assertTrue(it.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
                            secure = it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
                            it.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                        }
                        try {
                            instrumentation.waitForIdleSync()
                            device.executeShellCommand("mkdir -p /sdcard/Download/samantha-ui")
                            val path = "/sdcard/Download/samantha-ui/full-speech-large-font-consent.png"
                            device.executeShellCommand("screencap -p $path")
                            assertTrue((device.executeShellCommand("stat -c%s $path").trim().toLongOrNull() ?: 0) > 8)
                        } finally { if (secure) scenario.onActivity { it.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) } }
                        // A real delivered click, after the bounds/scroll checks, must still be a negative.
                        device.findObject(By.res(context.packageName, "full_speech_consent_cancel")).click()
                        restored(scenario, modal); fixture.noSpeech()
                    }
                }
            }
        } finally { until { kotlin.math.abs(context.resources.configuration.fontScale - previousFont) < 0.01f } }
    }

    companion object {
        private const val HEADSET = 49_111
        private const val NOTE_ID = "49000000-0000-4000-8000-000000000011"
        private const val NOTE = "Синтетическая заметка независимой проверки модального окна."
        private const val QUESTION = "Synthetic modal question kept private to this test"
        private const val ANSWER = "Синтетический ответ независимой проверки модального окна."
    }
}
