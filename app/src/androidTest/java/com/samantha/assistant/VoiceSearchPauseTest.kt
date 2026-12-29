package com.samantha.assistant

import android.Manifest
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.DictationProposal
import com.samantha.core.DictationSession
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VoiceSearchPauseTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun completed(): Pair<DictationSession, DictationProposal> {
        val owner = DictationSession(78002) { 0L }
        assertTrue(owner.confirmRoute(owner.token))
        assertTrue(owner.append(owner.token, shortArrayOf(10, -20), 2))
        assertTrue(owner.finishCapture(owner.token))
        val pcm = checkNotNull(owner.captureReleased(owner.token, true))
        return try { owner to checkNotNull(owner.complete(owner.token, "найди в интернете СЕКРЕТ78")) }
        finally { pcm.bytes.fill(0) }
    }
    @Test fun actualPauseWithoutStopClearsWebTranscriptAndLateProposalCannotRepopulateIt() {
        val packageName = instrumentation.targetContext.packageName
        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.POST_NOTIFICATIONS).forEach { instrumentation.uiAutomation.grantRuntimePermission(packageName, it) }
        ActivityScenario.launch(VoiceInputActivity::class.java).use { scenario ->
            lateinit var host: VoiceInputActivity
            webEventually {
                var focused = false
                scenario.onActivity { focused = it.hasWindowFocus() }
                focused
            }
            scenario.onActivity { activity ->
                host = activity
                val (source, proposal) = completed()
                host.bindSession(source); host.showProposal(source, proposal)
                assertTrue(host.findViewById<TextView>(R.id.voice_transcript).text.contains("СЕКРЕТ78"))
                instrumentation.callActivityOnPause(host)
                try {
                    assertEquals("", host.findViewById<TextView>(R.id.voice_transcript).text.toString())
                    assertEquals("", host.findViewById<TextView>(R.id.voice_intent).text.toString())
                    val (lateSource, lateProposal) = completed()
                    host.bindSession(lateSource); host.showProposal(lateSource, lateProposal)
                    assertEquals("", host.findViewById<TextView>(R.id.voice_transcript).text.toString())
                    assertEquals("", host.findViewById<TextView>(R.id.voice_search_argument).text.toString())
                } finally { instrumentation.callActivityOnResume(host) }
            }
        }
    }
}
