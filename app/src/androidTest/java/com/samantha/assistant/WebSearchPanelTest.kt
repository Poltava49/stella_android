package com.samantha.assistant

import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.samantha.core.WebSearchController as Core
import com.samantha.core.WebSearchResult
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WebSearchPanelTest {
    private val first = checkNotNull(WebSearchResult.validate("Первый синтетический", "https://example.com/first", "Фрагмент один"))
    private val second = checkNotNull(WebSearchResult.validate("Второй синтетический", "https://example.org/second", null))
    private fun fixture(store: WebSearchTestStore, calls: AtomicInteger) = webMain {
        WebSearchCoordinator(store, SearchTransport { request, _, _, gate ->
            if (gate.allowed(request)) {
                calls.incrementAndGet()
                Core.Outcome.Success(listOf(first, second), 0)
            } else Core.Outcome.Cancelled
        })
    }
    private fun ready(c: WebSearchCoordinator) = webEventually { webMain { !c.state().busy } }
    private fun search(activity: HomeActivity) {
        activity.findViewById<EditText>(R.id.web_query).setText("Синтетический запрос")
        activity.findViewById<Button>(R.id.web_review).performClick()
        activity.findViewById<Button>(R.id.web_confirm).performClick()
    }
    private fun readButtons(activity: HomeActivity): List<Button> {
        val results = activity.findViewById<ViewGroup>(R.id.web_results)
        return (0 until results.childCount).map { results.getChildAt(it) }.filterIsInstance<Button>()
            .filter { it.text.toString() == activity.getString(R.string.web_read_source) }
    }

    @Test fun selectedSourceIsCurrentOnlyForItsExactSelectionAndRevokesBeforeKeyWrite() {
        val store = WebSearchTestStore()
        val calls = AtomicInteger()
        val c = fixture(store, calls)
        val selected = AtomicReference<WebSearchPanel.Source>()
        val revocations = AtomicInteger()
        val keyMutation = AtomicBoolean()
        lateinit var panel: WebSearchPanel
        ActivityScenario.launch(HomeActivity::class.java).use { scenario ->
            try {
                scenario.onActivity { activity ->
                    activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    panel = WebSearchPanel(activity, body, c, { true }, {}, selected::set, {
                        if (keyMutation.get()) selected.get()?.let { assertFalse(it.authority.isValid) }
                        revocations.incrementAndGet()
                    })
                    UiStyle.install(activity, body)
                    panel.onResume()
                    assertTrue(panel.openDraft(""))
                }
                ready(c)
                scenario.onActivity(::search)
                ready(c)
                assertEquals(1, calls.get())
                scenario.onActivity { activity ->
                    assertEquals(2, readButtons(activity).size)
                    readButtons(activity)[0].performClick()
                    val old = selected.get()
                    assertTrue(panel.isCurrent(old))
                    assertSame(first, old.item)
                    assertEquals(1, old.ordinal)
                    assertEquals("WebSearchSource", old.toString())
                    // Current Results controls remain usable after a selection generation changes.
                    readButtons(activity)[1].performClick()
                    val current = selected.get()
                    assertNotSame(old, current)
                    assertFalse(old.authority.isValid)
                    assertFalse(panel.isCurrent(old))
                    assertTrue(panel.isCurrent(current))
                    assertSame(second, current.item)
                    assertEquals(2, current.ordinal)
                    val before = revocations.get()
                    keyMutation.set(true)
                    try { assertTrue(c.replaceKey(charArrayOf('t'))) } finally { keyMutation.set(false) }
                    assertFalse(current.authority.isValid)
                    assertFalse(panel.isCurrent(current))
                    assertEquals(before + 1, revocations.get())
                }
                ready(c)
                assertEquals(1, store.writes.get())
                assertEquals(1, calls.get())
            } finally { scenario.onActivity { panel.onPause() } }
        }
    }

    @Test fun modalBlocksRetainedActionsWithoutRevokingTheSelectedReadAuthority() {
        val calls = AtomicInteger()
        val c = fixture(WebSearchTestStore(), calls)
        val selected = AtomicReference<WebSearchPanel.Source>()
        lateinit var panel: WebSearchPanel
        ActivityScenario.launch(HomeActivity::class.java).use { scenario ->
            try {
                scenario.onActivity { activity ->
                    activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    panel = WebSearchPanel(activity, body, c, { true }, {}, selected::set)
                    UiStyle.install(activity, body)
                    panel.onResume()
                    assertTrue(panel.openDraft(""))
                }
                ready(c)
                scenario.onActivity(::search)
                ready(c)
                scenario.onActivity { activity ->
                    val reads = readButtons(activity)
                    reads[0].performClick()
                    val current = selected.get()
                    val modal = FullSpeechConfirmation(activity)
                    try {
                        modal.show({}, {})
                        assertTrue(modal.visible)
                        assertTrue(panel.isCurrent(current))
                        reads[1].performClick()
                        assertSame(current, selected.get())
                        assertFalse(panel.openDraft("Запрещённый импорт"))
                        assertTrue(panel.isCurrent(current))
                        assertEquals(1, calls.get())
                    } finally { modal.close() }
                    assertTrue(panel.isCurrent(current))
                    reads[1].performClick()
                    assertNotSame(current, selected.get())
                    assertFalse(current.authority.isValid)
                }
            } finally { scenario.onActivity { panel.onPause() } }
        }
    }

    @Test fun pauseAndNewDraftDropPrivateFieldsAndRejectOldViewsWithoutAutomaticResume() {
        val calls = AtomicInteger()
        val c = fixture(WebSearchTestStore(), calls)
        val selected = AtomicReference<WebSearchPanel.Source>()
        lateinit var panel: WebSearchPanel
        ActivityScenario.launch(HomeActivity::class.java).use { scenario ->
            try {
                scenario.onActivity { activity ->
                    activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    panel = WebSearchPanel(activity, body, c, { true }, {}, selected::set)
                    UiStyle.install(activity, body)
                    panel.onResume()
                    assertTrue(panel.openDraft(""))
                }
                ready(c)
                scenario.onActivity(::search)
                ready(c)
                scenario.onActivity { activity ->
                    val heldRead = readButtons(activity)[0]
                    heldRead.performClick()
                    val old = selected.get()
                    val oldReview = activity.findViewById<Button>(R.id.web_review)
                    val oldField = activity.findViewById<EditText>(R.id.web_query)
                    panel.onPause()
                    assertFalse(old.authority.isValid)
                    assertFalse(panel.isCurrent(old))
                    assertEquals("", oldField.text.toString())
                    assertEquals(0, activity.findViewById<ViewGroup>(R.id.web_results).childCount)
                    panel.onResume()
                    assertEquals(View.GONE, activity.findViewById<View>(R.id.web_panel).visibility)
                    heldRead.performClick()
                    assertTrue(panel.openDraft("Новый синтетический"))
                    assertNotSame(oldField, activity.findViewById<EditText>(R.id.web_query))
                    oldReview.performClick()
                    heldRead.performClick()
                    assertTrue(c.state().state is Core.State.Draft)
                    assertEquals(1, calls.get())
                }
            } finally { scenario.onActivity { panel.onPause() } }
        }
    }

    @Test fun manualResumeDuringHeldCleanupOffersFreshDraftWithoutAutomaticRequest() {
        val closing = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val c = webMain {
            WebSearchCoordinator(WebSearchTestStore(), SearchTransport { request, _, cancellation, gate ->
                if (gate.allowed(request)) calls.incrementAndGet()
                cancellation.registerClose {
                    closing.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                }
                Core.Outcome.Empty
            })
        }
        var primaryFailure: Throwable? = null
        val retainedEntry = AtomicReference<Button>()
        try {
            ActivityScenario.launch(WebSearchActivity::class.java).use { scenario ->
                scenario.onActivity { it.bindForTest(c) }
                ready(c)
                scenario.onActivity { activity ->
                    activity.findViewById<EditText>(R.id.web_query).setText("Синтетический запрос")
                    activity.findViewById<Button>(R.id.web_review).performClick()
                    activity.findViewById<Button>(R.id.web_confirm).performClick()
                }
                assertTrue(closing.await(5, TimeUnit.SECONDS))
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
                scenario.onActivity { activity ->
                    assertTrue(c.state().busy)
                    assertEquals(View.GONE, activity.findViewById<View>(R.id.web_panel).visibility)
                    assertEquals("", activity.findViewById<EditText>(R.id.web_query).text.toString())
                    val entry = activity.findViewById<Button>(R.id.web_resume_query)
                    retainedEntry.set(entry)
                    assertTrue(entry.isShown)
                    // A busy click is consumed locally; it does not queue a fresh session or request.
                    entry.performClick()
                    assertTrue(activity.findViewById<Button>(R.id.web_resume_query).isShown)
                    assertEquals(1, calls.get())
                }
                release.countDown()
                ready(c)
                scenario.onActivity { activity ->
                    assertEquals(View.GONE, activity.findViewById<View>(R.id.web_panel).visibility)
                    assertTrue(activity.findViewById<Button>(R.id.web_resume_query).isShown)
                    assertEquals(1, calls.get())
                    activity.findViewById<Button>(R.id.web_resume_query).performClick()
                    assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.web_panel).visibility)
                    assertEquals("", activity.findViewById<EditText>(R.id.web_query).text.toString())
                    val fresh = c.state().state
                    assertTrue(fresh is Core.State.Draft)
                    retainedEntry.get().performClick()
                    assertSame(fresh, c.state().state)
                    assertNull(activity.findViewById<Button>(R.id.web_confirm))
                    assertNull(activity.findViewById<Button>(R.id.web_resume_query))
                    assertEquals(1, calls.get())
                }
            }
        } catch (failure: Throwable) {
            primaryFailure = failure
            throw failure
        } finally {
            release.countDown()
            try { ready(c) } catch (cleanupFailure: Throwable) {
                val primary = primaryFailure
                if (primary != null) primary.addSuppressed(cleanupFailure) else throw cleanupFailure
            }
        }
    }

    private fun failedSourceCoordinator(): Pair<WebSearchCoordinator, WebSearchTestStore> {
        val store = WebSearchTestStore()
        val c = fixture(store, AtomicInteger())
        val session = webMain { c.attach {} }
        ready(c)
        webMain { c.edit(session, "Синтетический"); c.review(session); c.confirm(session) }
        ready(c)
        webMain {
            checkNotNull(c.registerSourceAuthority(session, first) { throw IllegalStateException("synthetic callback failure") })
        }
        return c to store
    }

    @Test fun settingsSaveContainsTypedRevocationFailureAndClearsSecretWithoutAWrite() {
        val (c, store) = failedSourceCoordinator()
        ActivityScenario.launch(WebSearchSettingsActivity::class.java).use { scenario ->
            scenario.onActivity { it.bindForTest(c) }
            scenario.onActivity { activity ->
                activity.findViewById<EditText>(R.id.web_key).setText("SyntheticOnly")
                activity.findViewById<Button>(R.id.web_save_key).performClick()
                assertEquals("", activity.findViewById<EditText>(R.id.web_key).text.toString())
                assertEquals(activity.getString(R.string.web_restart_required), activity.findViewById<TextView>(R.id.web_key_status).text.toString())
                assertFalse(activity.findViewById<Button>(R.id.web_save_key).isEnabled)
                assertFalse(activity.findViewById<Button>(R.id.web_delete_key).isEnabled)
                assertSame(Core.State.RestartRequired, c.state().state)
            }
            assertEquals(0, store.writes.get())
        }
    }

    @Test fun alreadyFailedCoordinatorDoesNotCrashManualAttachOrSettingsSubscription() {
        val (c, store) = failedSourceCoordinator()
        webMain {
            try {
                c.deleteKey()
                fail("Expected a failed revocation sweep")
            } catch (expected: SourceAuthorityException) {
                assertEquals(SourceAuthorityFailure.REVOCATION_FAILED, expected.reason)
            }
        }
        ActivityScenario.launch(WebSearchActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.bindForTest(c)
                assertEquals(activity.getString(R.string.web_restart_required), activity.findViewById<TextView>(R.id.web_status).text.toString())
                assertEquals("", activity.findViewById<EditText>(R.id.web_query).text.toString())
                assertEquals(View.GONE, activity.findViewById<EditText>(R.id.web_query).visibility)
            }
        }
        ActivityScenario.launch(WebSearchSettingsActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.bindForTest(c)
                assertEquals(activity.getString(R.string.web_restart_required), activity.findViewById<TextView>(R.id.web_key_status).text.toString())
                assertEquals("", activity.findViewById<EditText>(R.id.web_key).text.toString())
                assertFalse(activity.findViewById<Button>(R.id.web_save_key).isEnabled)
            }
        }
        assertEquals(0, store.writes.get())
    }
}
