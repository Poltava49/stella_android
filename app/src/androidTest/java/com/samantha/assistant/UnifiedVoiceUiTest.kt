package com.samantha.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.AudioKind
import com.samantha.core.DictationProposal
import com.samantha.core.DictationSession
import com.samantha.core.InferenceKind
import com.samantha.core.OwnerAllocation
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic completed ASR exercises the route boundary without microphone/native execution. */
@RunWith(AndroidJUnit4::class)
class UnifiedVoiceUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val permissions = listOf(Manifest.permission.RECORD_AUDIO,
        Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
    private data class Proposal(val owner: DictationSession, val value: DictationProposal)

    private fun grant() {
        permissions.forEach { instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it) }
    }

    private fun propose(scenario: ActivityScenario<VoiceInputActivity>, text: String): Proposal {
        lateinit var result: Proposal
        scenario.onActivity { activity ->
            val source = DictationSession(tokens.incrementAndGet()) { 0L }
            activity.bindSession(source)
            assertTrue(source.confirmRoute(source.token))
            assertTrue(source.append(source.token, shortArrayOf(10, -20), 2))
            assertTrue(source.finishCapture(source.token))
            val pcm = checkNotNull(source.captureReleased(source.token, true))
            try {
                val value = checkNotNull(source.complete(source.token, text))
                result = Proposal(source, value)
                activity.showProposal(source, value)
            } finally { pcm.bytes.fill(0) }
        }
        return result
    }

    private fun assertRoute(activity: VoiceInputActivity, question: Boolean) {
        assertEquals(!question, activity.findViewById<Button>(R.id.voice_route_memory).isSelected)
        assertEquals(question, activity.findViewById<Button>(R.id.voice_route_question).isSelected)
        assertEquals(!question, activity.findViewById<View>(R.id.voice_command_confirm) != null)
        assertEquals(question, activity.findViewById<View>(R.id.voice_question_ask) != null)
        assertEquals(context.getString(R.string.voice_route_stop),
            activity.findViewById<Button>(R.id.voice_cancel_button).text.toString())
    }

    private fun noCapture() {
        assertFalse(AudioDiagnosticService.snapshot.running)
        assertFalse(DictationCoordinator.isBusy())
        assertFalse(AudioRuntime.isBusy())
        assertFalse(InferenceRuntime.isBusy())
    }

    @Test fun passiveSelectionWithoutPermissionsKeepsBothRoutesSecureAndStopped() {
        permissions.forEach { assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(it)) }
        ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertRoute(activity, false)
                assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                listOf(R.id.voice_route_memory, R.id.voice_route_question).forEach { id ->
                    val button = activity.findViewById<Button>(id)
                    assertTrue(button.minimumHeight >= UiStyle.dp(activity, 48))
                    assertTrue(button.minimumWidth >= UiStyle.dp(activity, 48))
                }
                activity.findViewById<Button>(R.id.voice_route_question).performClick()
                assertRoute(activity, true)
                assertFalse(activity.findViewById<EditText>(R.id.voice_question_input).isSaveEnabled)
                activity.findViewById<Button>(R.id.voice_route_memory).performClick()
                assertRoute(activity, false)
            }
        }
        permissions.forEach { assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(it)) }
        noCapture()
    }

    @Test fun directQuestionEntryStillStartsQuestionAndCanReturnToMemory() {
        val entry = Intent(context, VoiceInputActivity::class.java)
            .putExtra(VoiceInputActivity.EXTRA_LOCAL_QUESTION, true)
        ActivityScenario.launch<VoiceInputActivity>(entry).use { scenario ->
            scenario.onActivity { activity ->
                assertRoute(activity, true)
                assertFalse(activity.findViewById<Button>(R.id.voice_question_ask).isEnabled)
                activity.findViewById<Button>(R.id.voice_route_memory).performClick()
                assertRoute(activity, false)
            }
        }
        noCapture()
    }

    @Test fun selectingCurrentRoutePreservesReviewInBothModes() {
        grant()
        ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            val memory = propose(scenario, "Запомни: $NOTE")
            scenario.onActivity { activity ->
                val confirm = activity.findViewById<Button>(R.id.voice_command_confirm)
                activity.findViewById<Button>(R.id.voice_route_memory).performClick()
                assertSame(confirm, activity.findViewById<Button>(R.id.voice_command_confirm))
                assertEquals(NOTE, activity.findViewById<TextView>(R.id.voice_command_argument).text.toString())
                assertTrue(memory.owner.canPresent(memory.owner.token))
                activity.findViewById<Button>(R.id.voice_route_question).performClick()
            }
            val question = propose(scenario, QUESTION)
            scenario.onActivity { activity ->
                val ask = activity.findViewById<Button>(R.id.voice_question_ask)
                activity.findViewById<Button>(R.id.voice_route_question).performClick()
                assertSame(ask, activity.findViewById<Button>(R.id.voice_question_ask))
                assertEquals(QUESTION, activity.findViewById<EditText>(R.id.voice_question_input).text.toString())
                assertTrue(question.owner.canPresent(question.owner.token))
            }
        }
        assertTrue(AndroidMemoryStorage(context).repository().all().isEmpty())
        noCapture()
    }

    @Test fun switchingRevokesOldReviewAndRetainedMemoryActionCannotWrite() {
        grant()
        ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            val old = propose(scenario, "Запомни: $NOTE")
            scenario.onActivity { activity ->
                val heldConfirm = activity.findViewById<Button>(R.id.voice_command_confirm)
                activity.findViewById<Button>(R.id.voice_route_question).performClick()
                assertRoute(activity, true)
                assertFalse(old.owner.canPresent(old.owner.token))
                heldConfirm.performClick()
                activity.showProposal(old.owner, old.value)
                assertEquals("", activity.findViewById<EditText>(R.id.voice_question_input).text.toString())
            }
            propose(scenario, QUESTION)
            scenario.onActivity { activity ->
                assertEquals(QUESTION, activity.findViewById<EditText>(R.id.voice_question_input).text.toString())
            }
        }
        assertTrue(AndroidMemoryStorage(context).repository().all().isEmpty())
        noCapture()
    }

    @Test fun retainedOldQuestionStopCannotCancelNewMemoryReview() {
        grant()
        ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            lateinit var heldStop: Button
            scenario.onActivity { activity ->
                activity.findViewById<Button>(R.id.voice_route_question).performClick()
                heldStop = activity.findViewById(R.id.voice_question_stop)
                activity.findViewById<Button>(R.id.voice_route_memory).performClick()
            }
            val current = propose(scenario, "Запомни: $NOTE")
            scenario.onActivity { activity ->
                val confirm = activity.findViewById<Button>(R.id.voice_command_confirm)
                heldStop.performClick()
                assertRoute(activity, false)
                assertSame(confirm, activity.findViewById<Button>(R.id.voice_command_confirm))
                assertEquals(NOTE, activity.findViewById<TextView>(R.id.voice_command_argument).text.toString())
                assertTrue(confirm.isEnabled)
                assertTrue(current.owner.canPresent(current.owner.token))
            }
        }
        assertTrue(AndroidMemoryStorage(context).repository().all().isEmpty())
        noCapture()
    }

    @Test fun heldAudioAndInferenceLeasesRejectSynchronousSwitchWithoutClearingReview() {
        grant()
        ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            val current = propose(scenario, "Запомни: $NOTE")
            fun denied() = scenario.onActivity { activity ->
                val confirm = activity.findViewById<Button>(R.id.voice_command_confirm)
                activity.findViewById<Button>(R.id.voice_route_question).performClick()
                assertRoute(activity, false)
                assertSame(confirm, activity.findViewById<Button>(R.id.voice_command_confirm))
                assertEquals(NOTE, activity.findViewById<TextView>(R.id.voice_command_argument).text.toString())
                assertTrue(current.owner.canPresent(current.owner.token))
            }
            val gate = InferenceRuntime.ownership
            val inference = checkNotNull(gate.acquire(InferenceKind.DICTATION))
            try { denied() } finally { assertTrue(gate.complete(inference, true)) }
            val audio = (AudioRuntime.nextOwner() as? OwnerAllocation.Granted)?.owner ?: error("Unexpected Denied in audio owner test fixture")
            assertTrue(AudioRuntime.ownership.acquire(audio, AudioKind.DIAGNOSTIC))
            try { denied() } finally { assertTrue(AudioRuntime.ownership.completeCleanup(audio, true)) }
            scenario.onActivity { activity ->
                activity.findViewById<Button>(R.id.voice_route_question).performClick()
                assertRoute(activity, true)
            }
        }
        noCapture()
    }

    @Test fun pendingCaptureCleanupRequiresAcknowledgementBeforeFreshSwitch() {
        val source = checkNotNull(DictationCoordinator.reserve { _, _ -> error("No capture") })
        val audioOwner = (AudioRuntime.nextOwner() as? OwnerAllocation.Granted)?.owner ?: error("Unexpected Denied in audio owner test fixture")
        assertTrue(DictationCoordinator.captureEnqueued(source, audioOwner))
        try {
            DictationCoordinator.cancel(source)
            ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.findViewById<Button>(R.id.voice_route_question).performClick()
                    assertRoute(activity, false)
                    assertTrue(DictationCoordinator.isBusy())
                    assertTrue(DictationCoordinator.captureCleanupComplete(source.token, audioOwner, true))
                    activity.findViewById<Button>(R.id.voice_route_question).performClick()
                    assertRoute(activity, true)
                }
            }
        } finally {
            DictationCoordinator.cancel(source)
            DictationCoordinator.captureCleanupComplete(source.token, audioOwner, true)
        }
        noCapture()
    }

    @Test fun stopAndRecreationDoNotRestoreSelectedRouteOrPrivateQuestion() {
        grant()
        ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            scenario.onActivity { it.findViewById<Button>(R.id.voice_route_question).performClick() }
            val old = propose(scenario, QUESTION)
            scenario.onActivity { activity ->
                activity.findViewById<Button>(R.id.voice_cancel_button).performClick()
                assertFalse(old.owner.canPresent(old.owner.token))
                assertEquals("", activity.findViewById<EditText>(R.id.voice_question_input).text.toString())
            }
            propose(scenario, QUESTION)
            scenario.recreate()
            scenario.onActivity { activity ->
                assertRoute(activity, false)
                activity.showProposal(old.owner, old.value)
                assertEquals("", activity.findViewById<TextView>(R.id.voice_transcript).text.toString())
                assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
            }
        }
        noCapture()
    }

    companion object {
        private val tokens = AtomicLong(8_900_000L)
        private const val NOTE = "Синтетическая заметка 89."
        private const val QUESTION = "Синтетический вопрос 89"
    }
}
