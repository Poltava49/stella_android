package com.samantha.assistant

import android.app.Activity
import android.content.pm.PackageManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/** New cached predicate failures at real Controls action boundary, without reflection or engine calls. */
@RunWith(AndroidJUnit4::class)
class WebSearchCachedPredicateTest {
    private fun controls(predicate: () -> Boolean, verify: (Activity, AtomicInteger) -> Unit) {
        val oldFactory = FullSpeechEnvironment.factory
        val oldHeadsets = FullSpeechEnvironment.headsetReader
        val oldPermission = FullSpeechEnvironment.permissionReader
        val oldUnlocked = FullSpeechEnvironment.unlockedReader
        val factories = AtomicInteger()
        var controls: FullSpeechControls? = null
        var primaryFailure: Throwable? = null
        FullSpeechEnvironment.factory = { factories.incrementAndGet(); error("No driver may be constructed") }
        FullSpeechEnvironment.headsetReader = { listOf(FullSpeechHeadset(7804, "Synthetic USB", false)) }
        FullSpeechEnvironment.permissionReader = { _, _ -> PackageManager.PERMISSION_GRANTED }
        FullSpeechEnvironment.unlockedReader = { true }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                webEventually { var focused = false; scenario.onActivity { focused = it.hasWindowFocus() }; focused }
                scenario.onActivity { activity ->
                    val body = LinearLayout(activity).apply { id = R.id.os1_root; orientation = LinearLayout.VERTICAL }
                    activity.setContentView(body)
                    controls = FullSpeechControls(activity, body, "web-search-result", cachedSourceAccess = predicate)
                    controls!!.onResume()
                    controls!!.onFocusChanged(activity.hasWindowFocus())
                    controls!!.offer(Any(), "Синтетический фрагмент")
                    activity.findViewById<Spinner>(R.id.full_speech_headsets).setSelection(1)
                    assertTrue("Earlier UI guards must permit attempting consent", activity.findViewById<Button>(R.id.full_speech_read).isEnabled)
                    verify(activity, factories)
                    controls!!.onPause()
                }
            }
        } catch (failure: Throwable) {
            primaryFailure = failure
            throw failure
        } finally {
            try {
                webMain { controls?.onPause() }
                webEventually { !AudioRuntime.isBusy() }
            } catch (cleanupFailure: Throwable) {
                val primary = primaryFailure
                if (primary != null) primary.addSuppressed(cleanupFailure) else throw cleanupFailure
            } finally {
                FullSpeechEnvironment.factory = oldFactory
                FullSpeechEnvironment.headsetReader = oldHeadsets
                FullSpeechEnvironment.permissionReader = oldPermission
                FullSpeechEnvironment.unlockedReader = oldUnlocked
            }
        }
    }
    @Test fun cachedRuntimeExceptionRefusesEveryFreshAttemptWithoutFactoryOrPrivateErrorText() {
        val calls = AtomicInteger()
        controls({ calls.incrementAndGet(); throw IllegalStateException("PRIVATE_CACHED_FAILURE_78") }) { activity, factories ->
            val read = activity.findViewById<Button>(R.id.full_speech_read)
            read.performClick()
            assertEquals(1, calls.get())
            assertEquals(0, factories.get())
            assertFalse(FullSpeechConfirmation.blocksUserActions(activity))
            assertFalse(activity.findViewById<TextView>(R.id.full_speech_status).text.contains("PRIVATE_CACHED_FAILURE_78"))
            read.performClick()
            assertEquals("The cached guard is evaluated again, not memoized", 2, calls.get())
            assertEquals(0, factories.get())
        }
    }
    @Test fun fatalErrorFromNewCachedPredicateIsNotConvertedToPermissionOrRefusal() {
        val failure = AssertionError("Synthetic fatal cached predicate")
        controls({ throw failure }) { activity, factories ->
            try {
                activity.findViewById<Button>(R.id.full_speech_read).performClick()
                fail("Fatal Error must propagate to the caller")
            } catch (actual: AssertionError) { assertSame(failure, actual) }
            assertEquals(0, factories.get())
            assertFalse(FullSpeechConfirmation.blocksUserActions(activity))
        }
    }
}
