package com.samantha.assistant

import android.view.WindowManager
import android.widget.EditText
import android.widget.TextView
import android.widget.Button
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalAnswerUiTest {
    @Test fun homeOpensEmptyLocalScreenWithoutAudioAndCapturesSyntheticUi() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val device = androidx.test.uiautomator.UiDevice.getInstance(instrumentation)
        ActivityScenario.launch(HomeActivity::class.java).use { home ->
            UiTestViewport.reveal(R.id.llm_open_button)
            home.onActivity { it.findViewById<Button>(R.id.llm_open_button).performClick() }
            assertTrue(device.wait(androidx.test.uiautomator.Until.hasObject(
                androidx.test.uiautomator.By.res(context.packageName, "llm_question")), 15_000))
            var screen: LocalAnswerActivity? = null
            instrumentation.runOnMainSync {
                screen = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)
                    .filterIsInstance<LocalAnswerActivity>().single()
                val activity = checkNotNull(screen)
                assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                assertEquals("", activity.findViewById<EditText>(R.id.llm_question).text.toString())
                assertEquals("", activity.findViewById<TextView>(R.id.llm_answer).text.toString())
                assertFalse(activity.findViewById<Button>(R.id.llm_ask).isEnabled)
                assertFalse(LocalLlmCoordinator.get(context).snapshot().busy)
                assertFalse(AudioRuntime.isBusy())
                assertTrue(context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0)
                // Instrumentation only: capture an empty synthetic screen, restore privacy in finally.
                // No production path disables FLAG_SECURE.
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            try {
                device.waitForIdle()
                val path = "/sdcard/Download/samantha-ui/local-answer-empty.png"
                device.executeShellCommand("mkdir -p /sdcard/Download/samantha-ui")
                device.executeShellCommand("rm -f $path")
                device.executeShellCommand("screencap -p $path")
                assertTrue(device.executeShellCommand("stat -c%s $path").trim().toLong() >= 8)
            } finally {
                instrumentation.runOnMainSync { screen?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE) }
                device.pressBack()
            }
        }
    }

    @Test fun secureScreenClearsQuestionOnBackgroundAndRotation() {
        ActivityScenario.launch(LocalAnswerActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                val question = activity.findViewById<EditText>(R.id.llm_question)
                assertFalse(question.isSaveEnabled)
                question.setText("Синтетический вопрос")
                assertEquals("", activity.findViewById<TextView>(R.id.llm_answer).text.toString())
            }
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            scenario.onActivity { assertEquals("", it.findViewById<EditText>(R.id.llm_question).text.toString()) }
            scenario.onActivity { it.findViewById<EditText>(R.id.llm_question).setText("Поворот") }
            scenario.recreate()
            scenario.onActivity { assertEquals("", it.findViewById<EditText>(R.id.llm_question).text.toString()) }
        }
    }
    @Test fun actualScreenStreamsAndRecreatedActivityCannotReceiveLateCallback() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val bytes = byteArrayOf(7, 8, 9)
        val directory = File(context.noBackupFilesDir, "llm-ui-test").apply { deleteRecursively(); mkdirs() }
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val store = LocalModelStore(directory, LocalModelStore.Spec(3, hash))
        store.install(bytes.inputStream(), null) { false }
        val streaming = CountDownLatch(1)
        val release = CountDownLatch(1)
        val engine = object : LocalLlmCoordinator.Engine {
            override fun create() = 1L
            override fun load(handle: Long, path: String) = true
            override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
                callback("Синтетический ответ".toByteArray())
                streaming.countDown()
                check(release.await(10, TimeUnit.SECONDS))
                callback("Поздний ответ".toByteArray())
                return 0
            }
            override fun cancel(handle: Long) { }
            override fun close(handle: Long) { }
        }
        val coordinator = LocalLlmCoordinator(context.applicationContext as android.app.Application, store, { engine })
        LocalLlmCoordinator.setForTests(coordinator)
        try {
            ActivityScenario.launch(LocalAnswerActivity::class.java).use { scenario ->
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    activity.findViewById<EditText>(R.id.llm_question).setText("Тест")
                    assertTrue(activity.findViewById<Button>(R.id.llm_ask).isEnabled)
                    activity.findViewById<Button>(R.id.llm_ask).performClick()
                }
                assertTrue(streaming.await(5, TimeUnit.SECONDS))
                instrumentation.waitForIdleSync()
                scenario.onActivity { assertEquals("Синтетический ответ", it.findViewById<TextView>(R.id.llm_answer).text.toString()) }
                scenario.recreate()
                scenario.onActivity { activity ->
                    assertEquals("", activity.findViewById<TextView>(R.id.llm_answer).text.toString())
                    assertFalse(activity.findViewById<Button>(R.id.llm_ask).isEnabled)
                }
                release.countDown()
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (coordinator.snapshot().busy && System.nanoTime() < deadline) Thread.sleep(10)
                instrumentation.waitForIdleSync()
                scenario.onActivity { assertEquals("", it.findViewById<TextView>(R.id.llm_answer).text.toString()) }
                assertFalse(coordinator.snapshot().busy)
            }
        } finally { release.countDown(); LocalLlmCoordinator.setForTests(null); coordinator.shutdownForTests() }
    }

}
