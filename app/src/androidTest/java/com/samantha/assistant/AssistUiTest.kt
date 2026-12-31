package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.KeyguardManager
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.samantha.core.AudioKind
import com.samantha.core.DictationProposal
import com.samantha.core.DictationSession
import com.samantha.core.MemoryNote
import com.samantha.core.OwnerAllocation
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Disposable API33 emulator only: role/keyguard changes are restored and verified in finally. */
@RunWith(AndroidJUnit4::class)
class AssistUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val monitor = ActivityLifecycleMonitorRegistry.getInstance()
    private val roleManager = context.getSystemService(RoleManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val permissions = listOf(Manifest.permission.RECORD_AUDIO,
        Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
    private val gateway = ComponentName(context.packageName, "${context.packageName}.AssistEntryActivity")

    @Before
    fun freshOrchestratorProcessHasNoAudioOrMemory() {
        permissions.forEach { assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(it)) }
        assertFalse(memoryFile().exists())
        assertNoAudio()
    }

    @Test
    fun settingsShowActualRoleAndOpenPublicChooserOnlyAfterTap() {
        val original = roleHolders()
        ActivityScenario.launch(SettingsActivity::class.java).use {
            waitScreen(SettingsActivity::class.java)
            assertRoleStatus()
            show(R.id.assistant_select_button)
            screenshot("assistant-settings.png")
            assertEquals("Rendering Settings must not assign the role", original, roleHolders())
            assertFalse(device.hasObject(By.pkg("com.android.settings")))
            click(R.id.assistant_select_button)
            assertTrue("The explicit button must reach Android assist settings",
                device.wait(Until.hasObject(By.pkg("com.android.settings")), WAIT_MS))
            assertEquals("Opening the chooser without selecting an app must not change its holder",
                original, roleHolders())
            back()
            waitScreen(SettingsActivity::class.java)
            assertRoleStatus()
            assertEquals(original, roleHolders())
            assertPermissionsDenied()
            assertNoAudio()
        }
    }

    @Test
    fun actualAssistantRoleAndSystemKeyOpenFreshStoppedVoiceWithHomeBack() {
        withRestoredRole {
            assertTrue("API33 CI must expose the actual assistant role", roleManager.isRoleAvailable(ROLE))
            roleCommand("add-role-holder", context.packageName)
            waitTrue("The actual RoleManager must report our role") { roleManager.isRoleHeld(ROLE) }
            ActivityScenario.launch(SettingsActivity::class.java).use {
                waitScreen(SettingsActivity::class.java)
                assertRoleStatus()
                device.pressHome()
                LifecycleProbe().use { probe ->
                    device.executeShellCommand("input keyevent KEYCODE_ASSIST")
                    waitScreen(VoiceInputActivity::class.java)
                    probe.waitForCompletedEntry()
                    assertFreshVoice()
                    assertStack(1, 1)
                    screenshot("assistant-voice-stopped.png")
                    assertPermissionsDenied()
                    assertNoAudio()
                    back()
                    waitScreen(HomeActivity::class.java)
                    assertStack(1, 0)
                    assertCleanInternalIntent(HomeActivity::class.java)
                    back()
                    assertTrue("Back from the rebuilt root must leave the app",
                        device.wait(Until.gone(By.pkg(context.packageName)), WAIT_MS))
                }
            }
        }
        ActivityScenario.launch(SettingsActivity::class.java).use { assertRoleStatus() }
    }

    @Test
    fun exportedAssistIgnoresTaintedDataAndKeepsPrivateActivitiesUnexported() {
        val handlers = context.packageManager.queryIntentActivities(
            Intent(Intent.ACTION_ASSIST).addCategory(Intent.CATEGORY_DEFAULT).setPackage(context.packageName),
            PackageManager.MATCH_DEFAULT_ONLY)
        assertEquals(listOf(gateway), handlers.map { ComponentName(it.activityInfo.packageName, it.activityInfo.name) })
        assertTrue(context.packageManager.getActivityInfo(gateway, 0).exported)
        listOf(VoiceInputActivity::class.java, MemoryActivity::class.java, SettingsActivity::class.java)
            .forEach { assertFalse(context.packageManager.getActivityInfo(ComponentName(context, it), 0).exported) }
        val before = privateFiles()
        ActivityScenario.launch(HomeActivity::class.java).use {
            LifecycleProbe().use { probe ->
                val tainted = assistIntent().apply {
                    data = Uri.parse("https://example.invalid/$SECRET")
                    clipData = ClipData.newPlainText("untrusted", SECRET)
                    putExtra(Intent.EXTRA_TEXT, SECRET)
                    putExtra(Intent.EXTRA_ASSIST_CONTEXT, Bundle().apply { putString("command", SECRET) })
                    putExtra(Intent.EXTRA_ASSIST_PACKAGE, "synthetic.untrusted.app")
                    putExtra(Intent.EXTRA_INTENT, Intent(context, MemoryActivity::class.java).putExtra("execute", SECRET))
                }
                start(tainted)
                waitScreen(VoiceInputActivity::class.java)
                probe.waitForCompletedEntry()
                assertFreshVoice()
                assertCleanInternalIntent(VoiceInputActivity::class.java)
                onResumed(VoiceInputActivity::class.java) { assertFalse(containsText(it.window.decorView, SECRET)) }
                back()
                waitScreen(HomeActivity::class.java)
                assertStack(1, 0)
                assertCleanInternalIntent(HomeActivity::class.java)
                onResumed(HomeActivity::class.java) { assertFalse(containsText(it.window.decorView, SECRET)) }
                assertEquals("Untrusted input must not create or alter private files", before, privateFiles())
                assertPermissionsDenied()
                assertNoAudio()
            }
        }
    }

    @Test
    fun repeatedAssistDestroysLegacyVoiceReviewAndStaleCallbacksCannotWriteNotes() {
        permissions.forEach { instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it) }
        val legacyIntent = Intent(context, VoiceInputActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        ActivityScenario.launch<VoiceInputActivity>(legacyIntent).use { scenario ->
            lateinit var old: VoiceInputActivity
            lateinit var staleButton: Button
            lateinit var owner: DictationSession
            lateinit var proposal: DictationProposal
            scenario.onActivity { activity ->
                old = activity
                owner = DictationSession(tokens.incrementAndGet()) { 0L }
                activity.bindSession(owner)
                assertTrue(owner.confirmRoute(owner.token))
                assertTrue(owner.append(owner.token, shortArrayOf(123, -456), 2))
                assertTrue(owner.finishCapture(owner.token))
                val pcm = checkNotNull(owner.captureReleased(owner.token, true))
                try {
                    proposal = checkNotNull(owner.complete(owner.token, "Запомни: $SECRET"))
                    activity.showProposal(owner, proposal)
                } finally { pcm.bytes.fill(0) }
                staleButton = activity.findViewById(R.id.voice_command_confirm)
                assertTrue(staleButton.isEnabled)
                assertEquals(SECRET, activity.findViewById<TextView>(R.id.voice_command_argument).text.toString())
            }
            assertStack(0, 1)
            assertFalse(memoryFile().exists())
            LifecycleProbe().use { probe ->
                start(assistIntent())
                waitTrue("Legacy Voice must actually be destroyed") { onMain { old.isDestroyed } }
                waitScreen(VoiceInputActivity::class.java)
                probe.waitForCompletedEntry()
                onResumed(VoiceInputActivity::class.java) { assertNotSame(old, it) }
                assertFreshVoice()
                assertStack(1, 1)
                instrumentation.runOnMainSync {
                    old.showProposal(owner, proposal)
                    staleButton.performClick()
                }
                assertFalse("A stale button must not enqueue a memory operation", VoiceMemoryActions.isWorkerBusy())
                assertFreshVoice()
                assertFalse("A stale review must not write memory", memoryFile().exists())
                repeat(2) {
                    val previous = onMain { monitor.getActivitiesInStage(Stage.RESUMED)
                        .filterIsInstance<VoiceInputActivity>().single() }
                    start(assistIntent())
                    waitTrue("Every accepted invocation destroys the previous Voice") { onMain { previous.isDestroyed } }
                    waitScreen(VoiceInputActivity::class.java)
                    probe.waitForCompletedEntry()
                    assertFreshVoice()
                    assertStack(1, 1)
                }
                assertFalse(memoryFile().exists())
                val saved = MemoryNote("00000000-0000-0000-0000-000000000023", 23L,
                    "Сохранённая тестовая заметка остаётся после системного вызова")
                val repository = AndroidMemoryStorage(context).repository()
                repository.save(saved)
                assertEquals(listOf(saved), repository.all())
                val filesBeforeInvocation = privateFiles()
                val completed = probe.entryCount()
                start(assistIntent())
                probe.waitForCompletedEntry(completed + 1)
                waitScreen(VoiceInputActivity::class.java)
                assertFreshVoice(expectExistingMemory = true)
                assertStack(1, 1)
                assertEquals("Navigation must not alter confirmed encrypted memory", filesBeforeInvocation, privateFiles())
                assertEquals(listOf(saved), repository.all())
                back()
                waitScreen(HomeActivity::class.java)
                assertStack(1, 0)
                back()
                assertTrue(device.wait(Until.gone(By.pkg(context.packageName)), WAIT_MS))
                assertEquals(filesBeforeInvocation, privateFiles())
                assertNoAudio()
            }
        }
    }

    @Test
    fun unsupportedAndNullActionsNeverCreateVoiceOrChangeFiles() {
        ActivityScenario.launch(HomeActivity::class.java).use { scenario ->
            var home: HomeActivity? = null
            scenario.onActivity { home = it }
            val before = privateFiles()
            LifecycleProbe().use { probe ->
                for (action in listOf<String?>("synthetic.invalid.ASSIST", null)) {
                    val count = probe.entryCount()
                    start(assistIntent(action))
                    probe.waitForCompletedEntry(count + 1)
                    waitScreen(HomeActivity::class.java)
                    scenario.onActivity { assertTrue(home === it) }
                    assertEquals(0, probe.voiceCount())
                    assertEquals(before, privateFiles())
                    assertPermissionsDenied()
                    assertNoAudio()
                }
            }
        }
    }

    @Test
    fun busyAndQuarantineRejectBeforeNewVoiceWithoutChangingOwnership() {
        ActivityScenario.launch(HomeActivity::class.java).use { scenario ->
            var home: HomeActivity? = null
            scenario.onActivity { home = it }
            val lease = (AudioRuntime.nextOwner() as? OwnerAllocation.Granted)?.owner ?: error("Unexpected Denied in audio owner test fixture")
            assertTrue(AudioRuntime.ownership.acquire(lease, AudioKind.DIAGNOSTIC))
            LifecycleProbe().use { probe ->
                val busy = AudioRuntime.ownership.snapshot
                start(assistIntent())
                probe.waitForCompletedEntry(1)
                waitScreen(HomeActivity::class.java)
                scenario.onActivity { assertTrue(home === it) }
                assertEquals(busy, AudioRuntime.ownership.snapshot)
                assertEquals(0, probe.voiceCount())
                assertFalse(AudioRuntime.ownership.completeCleanup(lease, false))
                val quarantine = AudioRuntime.ownership.snapshot
                assertTrue(quarantine.quarantined)
                start(assistIntent())
                probe.waitForCompletedEntry(2)
                waitScreen(HomeActivity::class.java)
                scenario.onActivity { assertTrue(home === it) }
                assertEquals(quarantine, AudioRuntime.ownership.snapshot)
                assertEquals(0, probe.voiceCount())
                assertFalse(AudioDiagnosticService.snapshot.running)
                assertFalse(DictationCoordinator.isBusy())
                assertFalse(memoryFile().exists())
                assertPermissionsDenied()
                // Quarantine deliberately lasts to this isolated Orchestrator process's end.
            }
        }
    }

    @Test
    fun actualInsecureKeyguardRejectsAndUnlockDoesNotResumeTheInvocation() {
        assertFalse("Never change an emulator with an existing PIN/password", keyguard.isDeviceSecure)
        val originalDisabled = lockScreenDisabled()
        ActivityScenario.launch(HomeActivity::class.java).use {
            LifecycleProbe().use { probe ->
                try {
                    device.executeShellCommand("locksettings set-disabled --user 0 false")
                    assertFalse(lockScreenDisabled())
                    device.sleep()
                    waitTrue("The actual emulator keyguard must be showing") { keyguard.isKeyguardLocked }
                    start(assistIntent())
                    probe.waitForCompletedEntry()
                    assertEquals("Locked invocation must not create a Voice Activity", 0, probe.voiceCount())
                    assertNoAudio()
                    assertFalse(memoryFile().exists())
                    device.wakeUp()
                    device.executeShellCommand("wm dismiss-keyguard")
                    waitTrue("Unlock the actual insecure keyguard") { !keyguard.isKeyguardLocked && !keyguard.isDeviceLocked }
                    waitScreen(HomeActivity::class.java)
                    instrumentation.waitForIdleSync()
                    assertEquals("Unlock must not resume a rejected invocation", 0, probe.voiceCount())
                    assertNoAudio()
                    assertFalse(memoryFile().exists())
                } finally {
                    device.wakeUp()
                    device.executeShellCommand("wm dismiss-keyguard")
                    device.executeShellCommand("locksettings set-disabled --user 0 $originalDisabled")
                    assertEquals("Restore the original keyguard flag", originalDisabled, lockScreenDisabled())
                    waitTrue("The test must leave the emulator unlocked") { !keyguard.isKeyguardLocked && !keyguard.isDeviceLocked }
                }
            }
        }
    }

    @Test
    fun assistantSelectionKeepsFullButtonGeometryAtFontTwoAndLandscape() {
        val font = setting("font_scale")
        val auto = setting("accelerometer_rotation")
        val rotation = setting("user_rotation")
        val originalRotation = device.displayRotation
        try {
            device.executeShellCommand("settings put system accelerometer_rotation 0")
            device.executeShellCommand("settings put system user_rotation 0")
            device.executeShellCommand("settings put system font_scale 2.0")
            ActivityScenario.launch(SettingsActivity::class.java).use {
                waitConfiguration(Configuration.ORIENTATION_PORTRAIT)
                assertRoleStatus()
                assertButtonGeometry()
                device.executeShellCommand("settings put system user_rotation 1")
                waitConfiguration(Configuration.ORIENTATION_LANDSCAPE)
                assertRoleStatus()
                assertButtonGeometry()
                assertPermissionsDenied()
                assertNoAudio()
            }
        } finally {
            restoreSetting("font_scale", font)
            restoreSetting("user_rotation", rotation)
            restoreSetting("accelerometer_rotation", auto)
            val expectedFont = font.toFloatOrNull() ?: 1f
            waitTrue("Restore the emulator's actual font scale") {
                kotlin.math.abs(context.resources.configuration.fontScale - expectedFont) < 0.01f
            }
            waitTrue("Restore the emulator's actual rotation") { device.displayRotation == originalRotation }
        }
    }

    private fun assistIntent(action: String? = Intent.ACTION_ASSIST): Intent = Intent(action)
        .setComponent(gateway).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun start(intent: Intent) { instrumentation.runOnMainSync { context.startActivity(intent) } }
    private fun back() { device.executeShellCommand("input keyevent KEYCODE_BACK") }
    private fun memoryFile() = File(context.noBackupFilesDir, AndroidMemoryStorage.FILE_NAME)
    private fun assertPermissionsDenied() = permissions.forEach {
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(it))
    }

    private fun assertNoAudio() {
        assertFalse(AudioDiagnosticService.snapshot.running)
        assertFalse(DictationCoordinator.isBusy())
        assertNull(AudioRuntime.ownership.snapshot.owner)
    }

    private fun assertFreshVoice(expectExistingMemory: Boolean = false) {
        val expected = if (permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED })
            R.string.voice_no_headset else R.string.permissions_required
        waitTrue("The real Voice initial refresh must finish before state assertions") {
            onMain {
                val activity = monitor.getActivitiesInStage(Stage.RESUMED).filterIsInstance<VoiceInputActivity>().firstOrNull()
                activity != null && activity.findViewById<TextView>(R.id.voice_status).text.toString() == context.getString(expected) &&
                    !activity.findViewById<Button>(R.id.voice_start_button).isEnabled &&
                    !activity.findViewById<Button>(R.id.voice_finish_button).isEnabled
            }
        }
        onResumed(VoiceInputActivity::class.java) { activity ->
            listOf(R.id.voice_transcript, R.id.voice_intent, R.id.voice_command_argument, R.id.voice_command_status)
                .forEach { assertEquals("A new invocation must have no private text", "",
                    activity.findViewById<TextView>(it).text.toString()) }
            assertEquals(0, activity.findViewById<ViewGroup>(R.id.voice_command_results).childCount)
            assertFalse(activity.findViewById<Button>(R.id.voice_command_confirm).isEnabled)
            assertEquals(View.GONE, activity.findViewById<Button>(R.id.voice_command_confirm).visibility)
            assertFalse(activity.findViewById<Button>(R.id.voice_finish_button).isEnabled)
            assertFalse(activity.findViewById<Button>(R.id.voice_start_button).isEnabled)
        }
        assertNoAudio()
        assertEquals("Existing memory is preserved; fresh invocation creates no new file",
            expectExistingMemory, memoryFile().exists())
    }

    private fun assertCleanInternalIntent(type: Class<out Activity>) = onResumed(type) {
        assertNull(it.intent.data)
        assertNull(it.intent.clipData)
        assertTrue("External extras must not be copied", it.intent.extras?.isEmpty != false)
    }

    private fun containsText(view: View, text: String): Boolean =
        (view is TextView && view.text.toString().contains(text)) ||
            (view is ViewGroup && (0 until view.childCount).any { containsText(view.getChildAt(it), text) })

    private fun privateFiles(): Map<String, String> = listOf(context.filesDir, context.noBackupFilesDir)
        .flatMap { root -> root.walkTopDown().filter(File::isFile).map { file ->
            "${root.name}/${file.relativeTo(root).path}" to MessageDigest.getInstance("SHA-256")
                .digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        }.toList() }.toMap()

    private fun assertRoleStatus() {
        val expected = when {
            !roleManager.isRoleAvailable(ROLE) -> R.string.assistant_role_unavailable
            roleManager.isRoleHeld(ROLE) -> R.string.assistant_role_held
            else -> R.string.assistant_role_not_held
        }
        show(R.id.assistant_status)
        assertTrue(device.wait(Until.hasObject(By.res(context.packageName, "assistant_status")
            .text(context.getString(expected))), WAIT_MS))
    }

    private fun withRestoredRole(action: () -> Unit) {
        val original = roleHolders() // Fail on unknown dump format before any mutation.
        try { action() } finally {
            if (roleHolders() != original) {
                if (original.isEmpty()) roleCommand("clear-role-holders")
                else roleCommand("add-role-holder", original.single())
            }
            waitTrue("Restore the exact original assistant role holders") { roleHolders() == original }
            assertEquals(original.contains(context.packageName), roleManager.isRoleHeld(ROLE))
        }
    }

    private fun roleCommand(command: String, packageName: String? = null) {
        require(command in setOf("add-role-holder", "remove-role-holder", "clear-role-holders"))
        packageName?.let { require(PACKAGE.matches(it)) }
        val suffix = packageName?.let { " $it" } ?: ""
        val output = device.executeShellCommand("cmd role $command --user 0 $ROLE$suffix 1").trim()
        assertTrue("Role shell command must succeed: $output", output.isEmpty())
    }

    /** AOSP13 DualDumpOutputStream prints name=value and balanced object/array blocks. */
    private fun roleHolders(): Set<String> {
        val dump = device.executeShellCommand("dumpsys role")
        require(dump.length in 1..131_072) { "Unexpected role dump length" }
        val lines = dump.lineSequence().map(String::trim).toList()
        val opened = ArrayDeque<Int>()
        val ranges = mutableListOf<IntRange>()
        for ((index, line) in lines.withIndex()) {
            if (line.endsWith("={") || line == "{") opened.addLast(index)
            if (line == "}") {
                require(opened.isNotEmpty()) { "Unexpected role dump close" }
                ranges.add(opened.removeLast()..index)
            }
        }
        require(opened.isEmpty()) { "Unclosed role dump object" }
        val userLine = lines.indices.filter { lines[it] == "user_id=0" }.single()
        val user = ranges.filter { userLine in it }.minBy { it.last - it.first }
        val roleLine = user.filter { lines[it] == "name=$ROLE" }.single()
        val role = ranges.filter { roleLine in it && it.first >= user.first && it.last <= user.last }
            .minBy { it.last - it.first }
        require(lines[role.first] == "{" || lines[role.first] == "roles={") { "Unknown role object" }
        val values = (role.first + 1 until role.last).map { lines[it] }
        require(values.count { it == "name=$ROLE" } == 1 &&
            values.all { it == "name=$ROLE" || it.startsWith("holders=") }) { "Unknown assistant role fields" }
        val holders = values.filter { it.startsWith("holders=") }.map { it.removePrefix("holders=") }
        require(holders.size <= 1 && holders.all { PACKAGE.matches(it) }) { "Unknown/multiple assistant holders" }
        return holders.toSet()
    }

    private fun lockScreenDisabled(): Boolean = when (device.executeShellCommand("locksettings get-disabled --user 0").trim()) {
        "true" -> true
        "false" -> false
        else -> error("Unknown keyguard state; refusing to mutate it")
    }

    private fun assertStack(homes: Int, voices: Int) = waitTrue("Only the rebuilt Home/Voice stack may remain") {
        onMain {
            val alive = Stage.values().filter { it != Stage.PRE_ON_CREATE && it != Stage.DESTROYED }
                .flatMap { monitor.getActivitiesInStage(it) }.distinct()
            // startActivities creates the Home task record before its Java instance is first visited.
            val homeInstances = alive.count { it is HomeActivity }
            val expectedTop = if (voices == 1) VoiceInputActivity::class.java else HomeActivity::class.java
            val resumed = monitor.getActivitiesInStage(Stage.RESUMED).singleOrNull { expectedTop.isInstance(it) }
                ?: return@onMain false
            if (alive.count { it is VoiceInputActivity } != voices || alive.any { it.componentName == gateway } ||
                (if (homes == 1 && voices == 1) homeInstances !in 0..1 else homeInstances != homes)) {
                return@onMain false
            }
            val task = try {
                context.getSystemService(ActivityManager::class.java).appTasks.map { it.taskInfo }
                    .singleOrNull { it.taskId == resumed.taskId }
            } catch (_: IllegalArgumentException) {
                // A just-removed AppTask can disappear while CLEAR_TASK is completing.
                null
            } ?: return@onMain false
            val expectedBase = if (homes == 1) HomeActivity::class.java else VoiceInputActivity::class.java
            task.baseActivity == ComponentName(context, expectedBase) &&
                task.topActivity == ComponentName(context, expectedTop) &&
                task.baseActivity?.packageName == context.packageName &&
                task.topActivity?.packageName == context.packageName && task.numActivities == homes + voices
        }
    }

    private fun waitScreen(type: Class<out Activity>) = waitTrue("Expected resumed ${type.simpleName}") {
        onMain { monitor.getActivitiesInStage(Stage.RESUMED).any(type::isInstance) }
    }

    private fun <T : Activity> onResumed(type: Class<T>, action: (T) -> Unit) {
        instrumentation.runOnMainSync {
            action(checkNotNull(type.cast(monitor.getActivitiesInStage(Stage.RESUMED).firstOrNull(type::isInstance))))
        }
    }

    private fun <T> onMain(action: () -> T): T {
        var result: T? = null
        instrumentation.runOnMainSync { result = action() }
        return checkNotNull(result)
    }

    private fun waitTrue(message: String, condition: () -> Boolean) {
        assertTrue(message, device.wait(Condition<UiDevice, Boolean> { condition() }, WAIT_MS))
    }

    private fun show(id: Int): UiObject2 {
        waitTrue("Expected laid out foreground control $id") {
            onMain {
                val view = monitor.getActivitiesInStage(Stage.RESUMED).firstOrNull()?.findViewById<View>(id)
                if (view == null || view.width == 0 || view.height == 0) false else {
                    view.requestRectangleOnScreen(Rect(0, 0, view.width, view.height), true)
                    true
                }
            }
        }
        return checkNotNull(device.wait(Until.findObject(By.res(context.packageName,
            context.resources.getResourceEntryName(id))), WAIT_MS))
    }

    private fun click(id: Int) { show(id).click() }

    private fun assertButtonGeometry() {
        show(R.id.assistant_select_button)
        onResumed(SettingsActivity::class.java) { activity ->
            val view = activity.findViewById<Button>(R.id.assistant_select_button)
            val visible = Rect()
            assertTrue(view.getGlobalVisibleRect(visible))
            assertTrue(visible.width() >= view.width - 1 && visible.height() >= view.height - 1)
            assertTrue(view.width >= UiStyle.dp(activity, 48) && view.height >= UiStyle.dp(activity, 48))
            assertTrue(view.isEnabled && view.isClickable && view.text.isNotBlank())
            val layout = checkNotNull(view.layout)
            assertTrue(layout.height <= view.height - view.compoundPaddingTop - view.compoundPaddingBottom)
            for (line in 0 until layout.lineCount) assertEquals(0, layout.getEllipsisCount(line))
            val minimum = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f, activity.resources.displayMetrics)
            assertTrue(view.textSize >= minimum - 0.5f)
        }
    }

    private fun waitConfiguration(orientation: Int) = waitTrue("Expected actual font2.0/orientation") {
        onMain {
            val activity = monitor.getActivitiesInStage(Stage.RESUMED).filterIsInstance<SettingsActivity>().firstOrNull()
            activity != null && activity.resources.configuration.orientation == orientation &&
                kotlin.math.abs(activity.resources.configuration.fontScale - 2f) < 0.01f
        }
    }

    private fun setting(name: String) = device.executeShellCommand("settings get system $name").trim()
    private fun restoreSetting(name: String, value: String) {
        if (value == "null") device.executeShellCommand("settings delete system $name")
        else {
            require(value.matches(Regex("[0-9.]+")))
            device.executeShellCommand("settings put system $name $value")
        }
    }

    private fun screenshot(name: String) {
        require(name in setOf("assistant-settings.png", "assistant-voice-stopped.png"))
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
                "assistant-voice-stopped.png" -> Triple("", "", listOf<String>())
                else -> error("Unapproved synthetic screenshot")
            }
            org.junit.Assert.assertEquals(expected.first, activity.findViewById<TextView>(R.id.voice_transcript).text.toString())
            org.junit.Assert.assertEquals(expected.second, activity.findViewById<TextView>(R.id.voice_command_argument).text.toString())
            val results = activity.findViewById<android.widget.LinearLayout>(R.id.voice_command_results)
            org.junit.Assert.assertEquals(expected.third, (0 until results.childCount).map { (results.getChildAt(it) as TextView).text.toString() })
            val notes = AndroidMemoryStorage(context).repository().all().map { it.text }.sorted()
            val expectedNotes = when (name) {
                "assistant-voice-stopped.png" -> listOf<String>()
                else -> error("Unapproved synthetic repository")
            }
            org.junit.Assert.assertEquals(expectedNotes.sorted(), notes)
            val commandStatus = when (name) {
                "assistant-voice-stopped.png" -> ""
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
            if (name == "assistant-voice-stopped.png") {
            instrumentation.runOnMainSync {
                val activity = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).filterIsInstance<VoiceInputActivity>().single()
                prepare(activity)
            }
            }
            instrumentation.waitForIdleSync()
            val path = "/sdcard/Download/samantha-ui/$name"
            device.executeShellCommand("mkdir -p /sdcard/Download/samantha-ui")
            device.executeShellCommand("rm -f $path")
            device.executeShellCommand("screencap -p $path")
            assertTrue((device.executeShellCommand("stat -c%s $path").trim().toLongOrNull() ?: 0L) >= 8L)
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

    private inner class LifecycleProbe : AutoCloseable {
        private val entries = mutableListOf<Activity>()
        private val destroyed = mutableSetOf<Activity>()
        private val voices = mutableListOf<Activity>()
        private val callback = ActivityLifecycleCallback { activity, stage ->
            if (stage == Stage.PRE_ON_CREATE) {
                if (activity.componentName == gateway) entries.add(activity)
                if (activity is VoiceInputActivity) voices.add(activity)
            }
            if (stage == Stage.DESTROYED) destroyed.add(activity)
        }
        init { instrumentation.runOnMainSync { monitor.addLifecycleCallback(callback) } }
        fun entryCount() = onMain { entries.size }
        fun voiceCount() = onMain { voices.size }
        fun waitForCompletedEntry(minimum: Int = 1) = waitTrue("Gateway must actually be created and destroyed") {
            onMain { entries.size >= minimum && entries.all { it in destroyed } }
        }
        override fun close() { instrumentation.runOnMainSync { monitor.removeLifecycleCallback(callback) } }
    }

    companion object {
        private const val WAIT_MS = 15_000L
        private const val ROLE = RoleManager.ROLE_ASSISTANT
        private const val SECRET = "Синтетическая личная заметка для проверки системного вызова"
        private val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
        private val tokens = AtomicLong(70_000)
    }
}
