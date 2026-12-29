package com.samantha.assistant

import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.samantha.core.DictationSession
import com.samantha.core.WebSearchController as Core
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VoiceSearchImportTest {
    private fun source(text: String): DictationSession {
        val owner = DictationSession(78001) { 0L }
        assertTrue(owner.confirmRoute(owner.token))
        assertTrue(owner.append(owner.token, shortArrayOf(10, -20), 2))
        assertTrue(owner.finishCapture(owner.token))
        val pcm = checkNotNull(owner.captureReleased(owner.token, true))
        try { checkNotNull(owner.complete(owner.token, text)) } finally { pcm.bytes.fill(0) }
        return owner
    }
    @Test fun explicitImportRequiresFreshReviewAndConfirmAndCannotRepeat() {
        val sends = AtomicInteger()
        val coordinator = webMain { WebSearchCoordinator(WebSearchTestStore(), SearchTransport { _, _, _, _ ->
            sends.incrementAndGet(); Core.Outcome.Success(emptyList(), 0)
        }) }
        var actions: VoiceSearchActions? = null
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    activity.setContentView(body)
                    val owner = source("найди в интернете погода завтра")
                    actions = VoiceSearchActions(activity, body, { it === owner && it.canPresent(it.token) }, { true }, coordinator)
                    actions!!.onResume(); actions!!.onFocusChanged(true)
                    actions!!.present(owner, "найди в интернете погода завтра")
                    assertEquals("", activity.findViewById<EditText>(R.id.web_query).text.toString())
                    assertEquals(0, sends.get())
                    assertTrue(actions!!.importCurrent() is VoiceSearchImportResult.Imported)
                    assertEquals("погода завтра", activity.findViewById<EditText>(R.id.web_query).text.toString())
                    assertEquals(0, sends.get())
                    assertEquals(VoiceSearchImportError.STALE_SOURCE,
                        (actions!!.importCurrent() as VoiceSearchImportResult.Rejected).error)
                }
                webEventually { webMain { !coordinator.state().busy } }
                scenario.onActivity { activity ->
                    activity.findViewById<Button>(R.id.web_review).performClick()
                    assertEquals(0, sends.get())
                    activity.findViewById<Button>(R.id.web_confirm).performClick()
                }
                webEventually { sends.get() == 1 && webMain { !coordinator.state().busy } }
                scenario.onActivity { actions!!.onPause() }
                assertEquals(1, sends.get())
            }
        } finally { webMain { actions?.onPause() }; webEventually { webMain { !coordinator.state().busy } } }
    }
    @Test fun identityFailurePrecedesAccessAndAccessPrecedesBusyWithoutCopy() {
        val current = AtomicBoolean(true)
        val access = AtomicBoolean(true)
        val coordinator = webMain { WebSearchCoordinator(WebSearchTestStore(), SearchTransport { _, _, _, _ -> error("No request") }) }
        var actions: VoiceSearchActions? = null
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    activity.setContentView(body)
                    val owner = source("найди в интернете погода")
                    actions = VoiceSearchActions(activity, body, { current.get() && it === owner }, access::get, coordinator)
                    actions!!.onResume(); actions!!.onFocusChanged(true)
                    actions!!.present(owner, "найди в интернете погода")
                    access.set(false)
                    assertEquals(VoiceSearchImportError.ACCESS_LOST,
                        (actions!!.importCurrent() as VoiceSearchImportResult.Rejected).error)
                    current.set(false)
                    assertEquals(VoiceSearchImportError.STALE_SOURCE,
                        (actions!!.importCurrent() as VoiceSearchImportResult.Rejected).error)
                    assertEquals("", activity.findViewById<EditText>(R.id.web_query).text.toString())
                }
            }
        } finally { webMain { actions?.onPause() }; webEventually { webMain { !coordinator.state().busy } } }
    }
    @Test fun busyPrecedesInvalidQueryAndDoesNotConsumeAnUnacceptedProposal() {
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val store = WebSearchTestStore().apply { statusEntered = entered; statusRelease = release }
        val coordinator = webMain { WebSearchCoordinator(store, SearchTransport { _, _, _, _ -> error("No request") }) }
        val oldSession = webMain { coordinator.attach {} }
        assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
        val text = "найди в интернете " + List(76) { "x" }.joinToString(" ")
        var actions: VoiceSearchActions? = null
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    activity.setContentView(body)
                    val owner = source(text)
                    actions = VoiceSearchActions(activity, body, { it === owner }, { true }, coordinator)
                    actions!!.onResume(); actions!!.onFocusChanged(true); actions!!.present(owner, text)
                    assertEquals(VoiceSearchImportError.BUSY,
                        (actions!!.importCurrent() as VoiceSearchImportResult.Rejected).error)
                    assertEquals("", activity.findViewById<EditText>(R.id.web_query).text.toString())
                }
                release.countDown()
                webEventually { webMain { !coordinator.state().busy } }
                scenario.onActivity { activity ->
                    assertEquals(VoiceSearchImportError.INVALID_QUERY,
                        (actions!!.importCurrent() as VoiceSearchImportResult.Rejected).error)
                    assertEquals("", activity.findViewById<EditText>(R.id.web_query).text.toString())
                }
            }
        } finally {
            release.countDown()
            webMain { actions?.onPause(); coordinator.detach(oldSession) }
            webEventually { webMain { !coordinator.state().busy } }
        }
    }
    @Test fun sourceFaultCleanupUnknownPrecedesInvalidQueryWithoutCopy() {
        val item = checkNotNull(com.samantha.core.WebSearchResult.validate("Источник", "https://example.com/", "Фрагмент"))
        val coordinator = webMain { WebSearchCoordinator(WebSearchTestStore(), SearchTransport { _, _, _, _ -> Core.Outcome.Success(listOf(item), 0) }) }
        val oldSession = webMain { coordinator.attach {} }
        webEventually { webMain { !coordinator.state().busy } }
        webMain { coordinator.edit(oldSession, "Запрос"); coordinator.review(oldSession); coordinator.confirm(oldSession) }
        webEventually { webMain { !coordinator.state().busy && coordinator.state().state is Core.State.Results } }
        webMain {
            checkNotNull(coordinator.registerSourceAuthority(oldSession, item) { throw IllegalStateException("synthetic callback failure") })
            try { coordinator.edit(oldSession, "Новый"); fail("Expected failed sweep") }
            catch (failure: SourceAuthorityException) { assertEquals(SourceAuthorityFailure.REVOCATION_FAILED, failure.reason) }
        }
        var actions: VoiceSearchActions? = null
        val text = "найди в интернете " + List(76) { "x" }.joinToString(" ")
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    activity.setContentView(body)
                    val owner = source(text)
                    actions = VoiceSearchActions(activity, body, { it === owner }, { true }, coordinator)
                    actions!!.onResume(); actions!!.onFocusChanged(true); actions!!.present(owner, text)
                    assertEquals(VoiceSearchImportError.CLEANUP_UNKNOWN,
                        (actions!!.importCurrent() as VoiceSearchImportResult.Rejected).error)
                    assertEquals("", activity.findViewById<EditText>(R.id.web_query).text.toString())
                }
            }
        } finally {
            webMain { actions?.onPause(); coordinator.detach(oldSession) }
            webEventually { webMain { !coordinator.state().busy } }
        }
    }

}
