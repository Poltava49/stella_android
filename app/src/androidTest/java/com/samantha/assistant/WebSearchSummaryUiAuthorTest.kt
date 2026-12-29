package com.samantha.assistant

import android.app.Application
import android.content.pm.PackageManager
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.InferenceOwnership
import com.samantha.core.WebSearchController as Core
import com.samantha.core.WebSearchResult
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

private fun summaryUiDescendants(view: View): List<View> = listOf(view) +
    if (view is ViewGroup) (0 until view.childCount).flatMap { summaryUiDescendants(view.getChildAt(it)) } else emptyList()

/** Author UI fixtures: real coordinator, issued leases and controlled engines; no JNI/Qwen evaluation. */
@RunWith(AndroidJUnit4::class)
class WebSearchSummaryUiAuthorTest {
    private fun item(title: String, description: String?, number: Int) =
        checkNotNull(WebSearchResult.validate(title, "https://example.com/source/$number", description))
    private class Engine(val output: String, holdClose: Boolean = false) : LocalLlmCoordinator.Engine {
        val closing = CountDownLatch(1)
        val releaseClose = CountDownLatch(if (holdClose) 1 else 0)
        val cancellations = AtomicInteger()
        override fun create() = 92L
        override fun load(handle: Long, path: String) = true
        override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
            callback(output.toByteArray(Charsets.UTF_8)); return 0
        }
        override fun cancel(handle: Long) { cancellations.incrementAndGet() }
        override fun close(handle: Long) { closing.countDown(); check(releaseClose.await(10, TimeUnit.SECONDS)) }
    }
    private class Fixture(val items: List<WebSearchResult>, val engine: Engine) : AutoCloseable {
        private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        private val directory = File(app.noBackupFilesDir, "summary-ui-author-${UUID.randomUUID()}")
        val factories = AtomicInteger()
        val speechFactories = AtomicInteger()
        private val oldFactory = FullSpeechEnvironment.factory
        private val oldHeadsets = FullSpeechEnvironment.headsetReader
        private val oldPermission = FullSpeechEnvironment.permissionReader
        private val oldUnlocked = FullSpeechEnvironment.unlockedReader
        lateinit var search: WebSearchCoordinator
            private set
        lateinit var llm: LocalLlmCoordinator
            private set
        lateinit var scenario: ActivityScenario<MainActivity>
            private set
        lateinit var panel: WebSearchPanel
        lateinit var binding: WebSearchSummaryBinding
        var literal: WebSearchPanel.Source? = null
        init {
            try {
                search = webMain { WebSearchCoordinator(WebSearchTestStore(), SearchTransport { _, _, _, _ -> Core.Outcome.Success(items, 0) }) }
                val bytes = byteArrayOf(1, 2, 3)
                val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
                val store = LocalModelStore(directory, LocalModelStore.Spec(3, digest))
                store.install(bytes.inputStream(), 3L) { false }
                llm = LocalLlmCoordinator(app, store, { factories.incrementAndGet(); engine }, inference = InferenceOwnership())
                FullSpeechEnvironment.unlockedReader = { true }
                FullSpeechEnvironment.permissionReader = { _, _ -> PackageManager.PERMISSION_GRANTED }
                FullSpeechEnvironment.headsetReader = { emptyList() }
                FullSpeechEnvironment.factory = { speechFactories.incrementAndGet(); error("No speech before separate consent") }
                scenario = ActivityScenario.launch(MainActivity::class.java)
                scenario.onActivity { activity ->
                    val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    panel = WebSearchPanel(activity, body, search, { true }, {}, { literal = it })
                    binding = WebSearchSummaryBinding(activity, body, panel, { true }, llm)
                    UiStyle.install(activity, body)
                    panel.onResume(); binding.onResume(); binding.onFocusChanged(true)
                    assertTrue(panel.openDraft(""))
                }
                webEventually { webMain { !search.state().busy } }
                scenario.onActivity { activity ->
                    activity.findViewById<EditText>(R.id.web_query).setText("Когда открыт зал?")
                    activity.findViewById<Button>(R.id.web_review).performClick()
                    activity.findViewById<Button>(R.id.web_confirm).performClick()
                }
                webEventually { webMain { !search.state().busy && search.state().state is Core.State.Results } }
            } catch (primary: Throwable) {
                try { close() } catch (cleanup: Throwable) { if (primary !== cleanup) primary.addSuppressed(cleanup) }
                throw primary
            }
        }
        fun review() = scenario.onActivity { it.findViewById<Button>(R.id.web_summary_open).performClick() }
        fun generate() = scenario.onActivity { it.findViewById<Button>(R.id.web_summary_generate).performClick() }
        fun ready() = webEventually {
            var ready = false
            scenario.onActivity { ready = it.findViewById<TextView>(R.id.web_summary_claim)?.text?.isNotEmpty() == true }
            ready
        }
        fun literalButtons(activity: MainActivity) = summaryUiDescendants(activity.findViewById<View>(R.id.web_results)).filterIsInstance<Button>()
            .filter { it.text.toString() == activity.getString(R.string.web_read_source) }
        override fun close() {
            engine.releaseClose.countDown()
            var failure: Throwable? = null
            var shutdownSucceeded = !::llm.isInitialized
            fun cleanup(action: () -> Unit) { try { action() } catch (caught: Throwable) {
                if (failure == null) failure = caught else if (failure !== caught) failure!!.addSuppressed(caught)
            } }
            try {
                cleanup { if (::binding.isInitialized) webMain { binding.onPause() } }
                cleanup { if (::panel.isInitialized) webMain { panel.onPause() } }
                cleanup {
                    if (::llm.isInitialized) llm.shutdownForTests()
                    shutdownSucceeded = true
                }
                cleanup { if (::scenario.isInitialized) scenario.close() }
                cleanup { if (::search.isInitialized) webEventually { webMain { !search.state().busy } } }
                cleanup {
                    check(shutdownSucceeded) { "Model directory retained because worker shutdown was not confirmed" }
                    check(!directory.exists() || directory.deleteRecursively())
                }
            } finally {
                FullSpeechEnvironment.factory = oldFactory; FullSpeechEnvironment.headsetReader = oldHeadsets
                FullSpeechEnvironment.permissionReader = oldPermission; FullSpeechEnvironment.unlockedReader = oldUnlocked
            }
            failure?.let { throw it }
        }
    }
    private val readyJson = "{\"status\":\"READY\",\"claims\":[{\"text\":\"Зал открыт в среду.\",\"sources\":[3]}]}"
    private fun sources() = listOf(item("Зал", "Открыт в среду.", 1), item("Пустой", null, 2), item("Время работы", "Открыт в среду.", 3))

    @Test fun fullOriginalEligibilitySafePrefixesAndOwnLeasePreserveLiteralSelection() {
        val title = "a".repeat(95) + "\uD83D\uDE00" + "z"
        val excerpt = "б".repeat(255) + "\uD83D\uDE00" + "z"
        Fixture(listOf(item("a".repeat(96) + "<|", "Не пригоден", 1), item(title, excerpt, 2),
            item("Без фрагмента", null, 3), item("Четыре", "Четвёртый", 4), item("Пять", "Пятый", 5)), Engine(readyJson)).use { f ->
            f.scenario.onActivity { activity ->
                f.literalButtons(activity)[0].performClick()
                val literal = checkNotNull(f.literal)
                val selection = checkNotNull(f.panel.captureSummarySelection(f.panel.defaultSummaryOrdinals()))
                assertEquals(listOf(2, 4, 5), selection.items.map { it.ordinal })
                assertEquals("a".repeat(95), selection.items[0].title)
                assertEquals("б".repeat(255), selection.items[0].excerpt)
                assertTrue(selection.items[0].shortened)
                assertEquals("Когда открыт зал?", selection.query.value)
                assertNotSame(literal.authority, selection.authority)
                assertTrue(f.panel.isCurrent(literal)); assertTrue(f.panel.isCurrentSummary(selection))
                f.panel.clearSummarySelection()
                assertFalse(selection.authority.isValid); assertTrue(literal.authority.isValid)
                val next = checkNotNull(f.panel.captureSummarySelection(listOf(2, 4)))
                f.literalButtons(activity)[4].performClick()
                assertFalse(next.authority.isValid); assertTrue(checkNotNull(f.literal).authority.isValid)
                assertEquals(0, f.factories.get()); assertEquals(0, f.speechFactories.get())
            }
        }
    }

    @Test fun explicitReviewUsesExactQueryAndOwnFinalSurvivesUnrelatedModelDeletion() {
        Fixture(sources(), Engine(readyJson)).use { f ->
            f.review()
            f.scenario.onActivity { activity ->
                assertEquals("Когда открыт зал?", activity.findViewById<TextView>(R.id.web_summary_query).text.toString())
                assertEquals(0, f.factories.get()); assertEquals(0, f.speechFactories.get())
                activity.findViewById<Button>(R.id.web_summary_generate).performClick()
                f.llm.workerBarrierForTests() // A is settled; keep its main final queued.
                val unrelated = f.llm.subscribe { _, _ -> }
                try { assertTrue(f.llm.delete(unrelated)); f.llm.workerBarrierForTests(); assertFalse(f.llm.snapshot().installed) }
                finally { f.llm.unsubscribe(unrelated) }
            }
            f.ready()
            f.scenario.onActivity { activity ->
                assertEquals("Сводка по найденным фрагментам", activity.findViewById<TextView>(R.id.web_summary_status).text.toString())
                val texts = summaryUiDescendants(activity.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }
                assertTrue(texts.contains("Сводка может содержать ошибки. Проверьте источники."))
                assertTrue(texts.contains("Источники: 3")); assertFalse(texts.any { it.contains("\"status\"") })
                val retained = activity.findViewById<TextView>(R.id.web_summary_claim)
                assertEquals("Зал открыт в среду.", retained.text.toString())
                assertEquals(1, f.factories.get()); assertEquals(0, f.speechFactories.get())
                assertTrue(f.panel.openDraft("Новый запрос"))
                assertEquals("", retained.text.toString())
                assertEquals(View.GONE, activity.findViewById<View>(R.id.web_summary_body).visibility)
            }
        }
    }

    @Test fun ownStopDuringHeldCloseShowsStoppingUntilActualSettlementAndNeverRestoresOutput() {
        val engine = Engine(readyJson, holdClose = true)
        Fixture(sources(), engine).use { f ->
            f.review(); f.generate()
            assertTrue(engine.closing.await(5, TimeUnit.SECONDS))
            f.scenario.onActivity { activity ->
                assertNull(activity.findViewById<View>(R.id.web_summary_claim))
                activity.findViewById<Button>(R.id.web_summary_stop).performClick()
                assertTrue(f.llm.snapshot().busy)
                assertEquals("Останавливаю сводку…", activity.findViewById<TextView>(R.id.web_summary_status).text.toString())
                assertEquals(0, f.speechFactories.get())
            }
            engine.releaseClose.countDown()
            webEventually { webMain { !f.llm.snapshot().busy } }
            webEventually {
                var cancelled = false
                f.scenario.onActivity { cancelled = it.findViewById<TextView>(R.id.web_summary_status).text.toString() == "Сводка отменена." }
                cancelled
            }
            f.scenario.onActivity { assertNull(it.findViewById<View>(R.id.web_summary_claim)); assertEquals(1, f.factories.get()) }
        }
    }


    @Test fun queuedOldFinalAndProgressCannotDestroyFreshReview() {
        Fixture(sources(), Engine(readyJson)).use { f ->
            lateinit var freshGenerate: Button
            f.review()
            f.scenario.onActivity { activity ->
                activity.findViewById<Button>(R.id.web_summary_generate).performClick()
                f.llm.workerBarrierForTests() // A settled, but main delivery remains queued.
                assertFalse(f.llm.snapshot().busy)
                activity.findViewById<Button>(R.id.web_summary_open).performClick()
                freshGenerate = activity.findViewById(R.id.web_summary_generate)
                assertEquals("Когда открыт зал?", activity.findViewById<TextView>(R.id.web_summary_query).text.toString())
                assertEquals(1, f.factories.get())
            }
            // A's final/progress run before this next main callback.
            f.scenario.onActivity { activity ->
                assertSame(freshGenerate, activity.findViewById<Button>(R.id.web_summary_generate))
                assertTrue(freshGenerate.isShown)
                assertEquals("Проверьте фрагменты для сводки", activity.findViewById<TextView>(R.id.web_summary_status).text.toString())
                freshGenerate.performClick()
            }
            f.ready()
            assertEquals(2, f.factories.get()); assertEquals(0, f.speechFactories.get())
        }
    }
    @Test fun changedPermissionClearsReadyAndOldViewsBeforeAnotherAction() {
        Fixture(sources(), Engine(readyJson)).use { f ->
            f.review(); f.generate(); f.ready()
            f.scenario.onActivity { activity ->
                val old = activity.findViewById<TextView>(R.id.web_summary_claim)
                FullSpeechEnvironment.permissionReader = { _, _ -> PackageManager.PERMISSION_DENIED }
                f.binding.onSearchChanged()
                assertEquals("", old.text.toString())
                assertEquals(View.GONE, activity.findViewById<View>(R.id.web_summary_body).visibility)
                assertEquals(0, f.speechFactories.get())
            }
        }
    }
}
