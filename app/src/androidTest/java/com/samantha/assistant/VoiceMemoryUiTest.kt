package com.samantha.assistant

import android.Manifest
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.util.Base64
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.samantha.core.CommandIntent
import com.samantha.core.DictationProposal
import com.samantha.core.DictationSession
import com.samantha.core.MemoryNote
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic completed sessions exercise production review and encrypted memory, without capture. */
@RunWith(AndroidJUnit4::class)
class VoiceMemoryUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val repository get() = AndroidMemoryStorage(context).repository()
    private val permissions = listOf(Manifest.permission.RECORD_AUDIO,
        Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)

    @Before
    fun freshOrchestratorDataHasNoAudioPermissionsOrNotes() {
        permissions.forEach { assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(it)) }
        assertFalse(File(context.noBackupFilesDir, AndroidMemoryStorage.FILE_NAME).exists())
        assertFalse(AudioDiagnosticService.snapshot.running)
    }

    @Test
    fun saveRequiresConfirmationAndDoubleTapAndRepeatedCallbackCreateOneNote() {
        grantPermissions()
        ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            val result = propose(scenario, "Запомни: $NOTE")
            assertArgument(scenario, NOTE)
            assertFalse("Review must not create a memory snapshot", memoryFile().exists())
            assertEquals(emptyList<MemoryNote>(), repository.all())
            captureScreenshot(scenario, "voice-review-note.png")
            scenario.onActivity { activity ->
                // Two taps in one main-thread turn also test the synchronous confirmation gate.
                val confirm = activity.findViewById<Button>(R.id.voice_command_confirm)
                assertTrue(confirm.isShown && confirm.isEnabled)
                confirm.performClick()
                confirm.performClick()
                activity.showProposal(result.owner, result.proposal)
            }
            assertCommandStatus(context.getString(R.string.voice_command_saved))
            val saved = repository.all()
            assertEquals(1, saved.size)
            assertEquals(NOTE, saved.single().text)
            deliver(scenario, result)
            assertNoExecutableAction(scenario)
            assertEquals("Repeated delivery must retain the one original ID", saved, repository.all())
            captureScreenshot(scenario, "voice-note-saved.png")
        }
        ActivityScenario.launch(MemoryActivity::class.java).use {
            assertTrue(device.wait(Until.hasObject(By.res(context.packageName, "memory_results")
                .hasDescendant(By.text(NOTE))), WAIT_MS))
            assertEquals(1, repository.all().size)
        }
        assertCaptureStopped()
    }

    @Test
    fun searchNeedsConfirmationReturnsOnlyLocalMatchesAndDoesNotMutateNotes() {
        grantPermissions()
        val first = MemoryNote("00000000-0000-0000-0000-000000000001", 10, NOTE)
        val second = MemoryNote("00000000-0000-0000-0000-000000000002", 20, OTHER_NOTE)
        repository.save(first)
        repository.save(second)
        val before = repository.all()
        ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            val matched = propose(scenario, "Моя память: ФИЛЬТР")
            assertArgument(scenario, "ФИЛЬТР")
            assertResults(scenario, emptyList())
            confirm(scenario)
            assertCommandStatus(context.getString(R.string.voice_command_count, 1))
            assertResults(scenario, listOf(NOTE))
            deliver(scenario, matched)
            assertNoExecutableAction(scenario)
            captureScreenshot(scenario, "voice-memory-results.png")
            assertEquals(before, repository.all())

            propose(scenario, "Моя память: отсутствующий маркер")
            assertResults(scenario, emptyList())
            confirm(scenario)
            assertCommandStatus(context.getString(R.string.voice_command_count, 0))
            assertResults(scenario, emptyList())

            propose(scenario, "Моя память")
            confirm(scenario)
            assertCommandStatus(context.getString(R.string.voice_command_count, 2))
            assertResults(scenario, before.map { it.text })
            assertEquals(before, repository.all())
        }
        assertCaptureStopped()
    }

    @Test
    fun cancellationNewOwnerAndCancelledSourceRejectStaleProposals() {
        grantPermissions()
        ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            val cancelled = propose(scenario, "Запомни: $NOTE")
            clickCancel(scenario)
            deliver(scenario, cancelled)
            assertCleared(scenario)
            assertFalse(memoryFile().exists())

            val old = propose(scenario, "Запомни: $NOTE")
            val current = propose(scenario, "Запомни: $OTHER_NOTE")
            deliver(scenario, old)
            assertArgument(scenario, OTHER_NOTE)
            current.owner.cancel(current.owner.token)
            deliver(scenario, current)
            assertTrue(device.wait(Until.gone(By.res(context.packageName, "voice_command_argument")
                .text(OTHER_NOTE)), WAIT_MS))
            assertCleared(scenario)
            assertFalse(memoryFile().exists())
        }
        assertCaptureStopped()
    }

    @Test
    fun stopAndRecreationClearReviewAndLateCallbacksCannotRestoreIt() {
        grantPermissions()
        ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            val stopped = propose(scenario, "Запомни: $NOTE")
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            deliver(scenario, stopped)
            assertCleared(scenario)
            val recreated = propose(scenario, "Запомни: $OTHER_NOTE")
            scenario.recreate()
            deliver(scenario, recreated)
            assertCleared(scenario)
            assertEquals(emptyList<MemoryNote>(), repository.all())
        }
        assertCaptureStopped()
    }

    @Test
    fun recreatedSearchDoesNotRestorePrivateResultsOrAcceptOldCallback() {
        grantPermissions()
        repository.save(MemoryNote("00000000-0000-0000-0000-000000000003", 30, NOTE))
        val before = repository.all()
        ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            val searched = propose(scenario, "Моя память: фильтр")
            confirm(scenario)
            assertCommandStatus(context.getString(R.string.voice_command_count, 1))
            assertResults(scenario, listOf(NOTE))
            scenario.recreate()
            deliver(scenario, searched)
            assertCleared(scenario)
            assertEquals(before, repository.all())
        }
        assertCaptureStopped()
    }

    @Test
    fun simulatedPermissionLossAfterReviewRejectsOldButtonAndStaleResultAfterRecovery() {
        grantPermissions()
        val denyNotifications = AtomicBoolean(false)
        ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                // Simulate a changing platform answer; this test does not revoke an OS permission.
                activity.permissionReader = { permission ->
                    if (permission == Manifest.permission.POST_NOTIFICATIONS && denyNotifications.get()) {
                        PackageManager.PERMISSION_DENIED
                    } else {
                        context.checkSelfPermission(permission)
                    }
                }
            }
            val result = propose(scenario, "Запомни: $NOTE")
            assertArgument(scenario, NOTE)
            assertFalse(memoryFile().exists())
            lateinit var oldButton: Button
            scenario.onActivity { activity ->
                oldButton = activity.findViewById(R.id.voice_command_confirm)
                assertTrue(oldButton.isShown && oldButton.isEnabled)
                // The old listener must recheck authorization before the next 100 ms UI poll.
                denyNotifications.set(true)
                oldButton.performClick()
            }
            assertTrue(device.wait(Until.hasObject(By.res(context.packageName, "voice_status")
                .text(context.getString(R.string.permissions_required))), WAIT_MS))
            assertCleared(scenario)
            assertFalse(memoryFile().exists())
            assertEquals("Only the injected permission answer changed; Android permission remains granted",
                PackageManager.PERMISSION_GRANTED, context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS))
            scenario.onActivity { activity ->
                activity.showProposal(result.owner, result.proposal)
                oldButton.performClick()
            }
            assertCleared(scenario)
            assertFalse(memoryFile().exists())
            scenario.onActivity { activity ->
                denyNotifications.set(false)
                activity.showProposal(result.owner, result.proposal)
                oldButton.performClick()
            }
            assertCleared(scenario)
            assertFalse("Restoring permission must not authorize an old proposal", memoryFile().exists())
            assertEquals(emptyList<MemoryNote>(), repository.all())
        }
        assertCaptureStopped()
    }

    @Test
    fun missingPermissionsRejectEvenAValidCompletedSession() {
        ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            propose(scenario, "Запомни: $NOTE")
            assertCleared(scenario)
            assertFalse(memoryFile().exists())
        }
        assertCaptureStopped()
    }

    @Test
    fun webUnknownInvalidAndStopNeverExposeMemoryExecution() {
        grantPermissions()
        ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            listOf("Найди в интернете: погода", "Пожалуйста расскажи сказку", "Запомни:").forEach { text ->
                val result = propose(scenario, text, CommandIntent.SaveNote(NOTE))
                assertTrue(device.wait(Until.hasObject(By.res(context.packageName, "voice_transcript")
                    .text(text)), WAIT_MS))
                assertNoExecutableAction(scenario)
                assertResults(scenario, emptyList())
                deliver(scenario, result)
                assertNoExecutableAction(scenario)
                assertFalse(memoryFile().exists())
            }
            captureScreenshot(scenario, "voice-unsupported.png")
            propose(scenario, "Стоп")
            assertCleared(scenario)
            assertFalse(memoryFile().exists())
        }
        assertCaptureStopped()
    }

    private data class Result(val owner: DictationSession, val proposal: DictationProposal)

    private fun propose(
        scenario: ActivityScenario<VoiceInputActivity>,
        text: String,
        suppliedIntent: CommandIntent? = null,
    ): Result {
        var result: Result? = null
        scenario.onActivity { activity ->
            val owner = DictationSession(tokens.incrementAndGet()) { 0L }
            activity.bindSession(owner)
            assertTrue(owner.confirmRoute(owner.token))
            assertTrue(owner.append(owner.token, shortArrayOf(123, -456), 2))
            assertTrue(owner.finishCapture(owner.token))
            val pcm = checkNotNull(owner.captureReleased(owner.token, true))
            try {
                val completed = checkNotNull(owner.complete(owner.token, text))
                // Only final text is trusted as parser input, never a caller-supplied intent.
                val proposal = suppliedIntent?.let { completed.copy(intent = it) } ?: completed
                result = Result(owner, proposal)
                activity.showProposal(owner, proposal)
            } finally {
                pcm.bytes.fill(0)
            }
        }
        return checkNotNull(result)
    }

    private fun deliver(scenario: ActivityScenario<VoiceInputActivity>, result: Result) {
        scenario.onActivity { it.showProposal(result.owner, result.proposal) }
    }

    private fun grantPermissions() {
        permissions.forEach { instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it) }
    }

    private fun confirm(scenario: ActivityScenario<VoiceInputActivity>) {
        scenario.onActivity { activity ->
            val button = activity.findViewById<Button>(R.id.voice_command_confirm)
            assertTrue(button.isShown && button.isEnabled)
            button.performClick()
        }
    }

    private fun clickCancel(scenario: ActivityScenario<VoiceInputActivity>) {
        scenario.onActivity { it.findViewById<Button>(R.id.voice_cancel_button).performClick() }
    }

    private fun assertArgument(scenario: ActivityScenario<VoiceInputActivity>, text: String) {
        scenario.onActivity { assertEquals(text,
            it.findViewById<TextView>(R.id.voice_command_argument).text.toString()) }
    }

    private fun assertCommandStatus(text: String) {
        UiTestViewport.reveal(R.id.voice_command_status)
        assertTrue("Expected command status: $text", device.wait(Until.hasObject(
            By.res(context.packageName, "voice_command_status").text(text)), WAIT_MS))
    }

    private fun assertNoExecutableAction(scenario: ActivityScenario<VoiceInputActivity>) {
        scenario.onActivity { activity ->
            listOf(R.id.voice_command_confirm, R.id.voice_open_memory_button).forEach { id ->
                val button = activity.findViewById<Button>(id)
                assertFalse("No execution/navigation action is available", button.isShown && button.isEnabled)
            }
        }
    }

    private fun assertResults(scenario: ActivityScenario<VoiceInputActivity>, expected: List<String>) {
        scenario.onActivity { activity ->
            val results = activity.findViewById<LinearLayout>(R.id.voice_command_results)
            val texts = (0 until results.childCount).map { (results.getChildAt(it) as TextView).text.toString() }
            assertEquals(expected, texts)
        }
    }

    private fun assertCleared(scenario: ActivityScenario<VoiceInputActivity>) {
        scenario.onActivity { activity ->
            listOf(R.id.voice_transcript, R.id.voice_intent, R.id.voice_command_argument).forEach { id ->
                assertEquals("Private review must be cleared", "", activity.findViewById<TextView>(id).text.toString())
            }
        }
        assertResults(scenario, emptyList())
        assertNoExecutableAction(scenario)
    }

    private fun memoryFile() = File(context.noBackupFilesDir, AndroidMemoryStorage.FILE_NAME)

    private fun assertCaptureStopped() {
        assertFalse(AudioDiagnosticService.snapshot.running)
        assertFalse(DictationCoordinator.isBusy())
    }

    private fun captureScreenshot(scenario: ActivityScenario<VoiceInputActivity>, name: String) {
        val anchorId = when (name) {
            "voice-review-note.png" -> R.id.voice_command_confirm
            "voice-memory-results.png" -> R.id.voice_command_results
            else -> R.id.voice_command_status
        }
        scenario.onActivity { activity ->
            val anchor = activity.findViewById<android.view.View>(anchorId)
            anchor.requestRectangleOnScreen(Rect(0, 0, anchor.width, anchor.height), true)
        }
        device.waitForIdle()
        assertTrue(context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
        require(name in setOf("voice-review-note.png", "voice-note-saved.png",
            "voice-memory-results.png", "voice-unsupported.png"))
        var screenshotHost: VoiceInputActivity? = null
        fun prepare(activity: VoiceInputActivity) {
            org.junit.Assert.assertEquals(context.packageName, activity.packageName)
            org.junit.Assert.assertEquals(VoiceInputActivity::class.java.name, activity.componentName.className)
            org.junit.Assert.assertTrue(activity.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0)
            val resumed = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).filterIsInstance<VoiceInputActivity>().single()
            org.junit.Assert.assertSame(activity, resumed)
            org.junit.Assert.assertTrue(activity.findViewById<Button>(R.id.voice_route_memory).isSelected)
            org.junit.Assert.assertTrue(activity.findViewById<android.view.View>(R.id.voice_question_input) == null)
            org.junit.Assert.assertTrue(activity.findViewById<android.view.View>(R.id.voice_question_answer) == null)
            val expected = when (name) {
                "voice-review-note.png" -> Triple("Запомни: Купить фильтр для воды.", "Купить фильтр для воды.", listOf<String>())
                "voice-note-saved.png" -> Triple("Запомни: Купить фильтр для воды.", "Купить фильтр для воды.", listOf<String>())
                "voice-memory-results.png" -> Triple("Моя память: ФИЛЬТР", "ФИЛЬТР", listOf<String>("Купить фильтр для воды."))
                "voice-unsupported.png" -> Triple("Запомни:", "", listOf<String>())
                else -> error("Unapproved synthetic screenshot")
            }
            org.junit.Assert.assertEquals(expected.first, activity.findViewById<TextView>(R.id.voice_transcript).text.toString())
            org.junit.Assert.assertEquals(expected.second, activity.findViewById<TextView>(R.id.voice_command_argument).text.toString())
            val results = activity.findViewById<android.widget.LinearLayout>(R.id.voice_command_results)
            org.junit.Assert.assertEquals(expected.third, (0 until results.childCount).map { (results.getChildAt(it) as TextView).text.toString() })
            val notes = AndroidMemoryStorage(context).repository().all().map { it.text }.sorted()
            val expectedNotes = when (name) {
                "voice-review-note.png" -> listOf<String>()
                "voice-note-saved.png" -> listOf<String>("Купить фильтр для воды.")
                "voice-memory-results.png" -> listOf<String>("Заказать книгу в субботу.", "Купить фильтр для воды.")
                "voice-unsupported.png" -> listOf<String>()
                else -> error("Unapproved synthetic repository")
            }
            org.junit.Assert.assertEquals(expectedNotes.sorted(), notes)
            val commandStatus = when (name) {
                "voice-review-note.png" -> context.getString(R.string.voice_command_review_note)
                "voice-note-saved.png" -> context.getString(R.string.voice_command_saved)
                "voice-memory-results.png" -> context.getString(R.string.voice_command_count, 1)
                "voice-unsupported.png" -> context.getString(R.string.voice_intent_invalid)
                else -> error("Unapproved synthetic status")
            }
            org.junit.Assert.assertEquals(commandStatus, activity.findViewById<TextView>(R.id.voice_command_status).text.toString())
            org.junit.Assert.assertTrue(activity.findViewById<TextView>(R.id.voice_status).text.toString() in setOf("",
                context.getString(R.string.permissions_required), context.getString(R.string.voice_no_headset),
                context.getString(R.string.voice_ready), context.getString(R.string.voice_review)))
            org.junit.Assert.assertFalse(AudioDiagnosticService.snapshot.running)
            org.junit.Assert.assertFalse(DictationCoordinator.isBusy())
            org.junit.Assert.assertFalse(AudioRuntime.isBusy())
            org.junit.Assert.assertFalse(InferenceRuntime.isBusy())
            org.junit.Assert.assertTrue(activity.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE != 0)
            screenshotHost = activity
            activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        }
        var captureFailure: Throwable? = null
        try {
            scenario.onActivity { prepare(it) }
            instrumentation.waitForIdleSync()
            val path = "/sdcard/Download/samantha-ui/$name"
            device.executeShellCommand("mkdir -p /sdcard/Download/samantha-ui")
            device.executeShellCommand("rm -f $path")
            device.executeShellCommand("screencap -p $path")
            val png = Base64.decode(device.executeShellCommand("base64 $path"), Base64.DEFAULT)
            assertTrue("Screenshot must have a PNG signature", png.size >= 8 &&
                png.copyOfRange(0, 8).contentEquals(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)))
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(png, 0, png.size, bounds)
            assertTrue("Screenshot must decode to nonzero dimensions", bounds.outWidth > 0 && bounds.outHeight > 0)
        } catch (failure: Throwable) {
            captureFailure = failure
            throw failure
        } finally {
            try {
                screenshotHost?.let { host ->
                    instrumentation.runOnMainSync {
                        host.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                        org.junit.Assert.assertTrue(host.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE != 0)
                    }
                }
            } catch (restoration: Throwable) {
                val primary = captureFailure
                if (primary != null) primary.addSuppressed(restoration) else throw restoration
            }
        }
    }

    companion object {
        private const val WAIT_MS = 15_000L
        private const val NOTE = "Купить фильтр для воды."
        private const val OTHER_NOTE = "Заказать книгу в субботу."
        private val tokens = AtomicLong(100_000L)
    }
}
