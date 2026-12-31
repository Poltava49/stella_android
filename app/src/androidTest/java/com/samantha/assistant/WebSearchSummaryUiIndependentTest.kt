package com.samantha.assistant

import android.app.Application
import android.content.pm.PackageManager
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.InferenceOwnership
import com.samantha.core.SpeechMessage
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

/** Controlled summary UI/source/consent checks; synthetic MainActivity, not ASUS or Qwen evaluation. */
@RunWith(AndroidJUnit4::class)
class WebSearchSummaryUiIndependentTest {
    private class Driver : SpeechDriver {
        val sent = CountDownLatch(1); val sends = AtomicInteger()
        @Volatile var text: String? = null
        override fun initialize(listener: SpeechDriver.Listener) = listener.onInitialized(null)
        override fun configureRoute(deviceId: Int) = true
        override fun routeMatches() = true
        override fun maxTextLength() = 512
        override fun speak(message: SpeechMessage, utteranceId: String) = false
        override fun speakText(chunk: String, utteranceId: String): Boolean { text = chunk; sends.incrementAndGet(); sent.countDown(); return true }
        override fun stop() = true
        override fun shutdown() = true
        override fun releaseRoute() = true
    }
    private class Ui(val scenario: ActivityScenario<MainActivity>, val panel: WebSearchPanel, val binding: WebSearchSummaryBinding,
        val factories: AtomicInteger, val speechFactories: AtomicInteger, val driver: Driver) {
        fun on(action: (MainActivity) -> Unit) { scenario.onActivity { action(it) } }
        fun generate() { on { it.findViewById<Button>(R.id.web_summary_open).performClick(); assertEquals(0, factories.get()); it.findViewById<Button>(R.id.web_summary_generate).performClick() }; webEventually { var ok = false; on { ok = it.findViewById<TextView>(R.id.web_summary_claim)?.text?.isNotEmpty() == true }; ok } }
        fun consent() { on { it.findViewById<Spinner>(R.id.full_speech_headsets).setSelection(1) }; webEventually { var ok = false; on { ok = it.findViewById<Button>(R.id.full_speech_read)?.isEnabled == true }; ok }; on { it.findViewById<Button>(R.id.full_speech_read).performClick() } }
    }
    private fun fixture(action: (Ui) -> Unit) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val dir = File(app.noBackupFilesDir, "summary-independent-ui-${UUID.randomUUID()}")
        val oldFactory = FullSpeechEnvironment.factory; val oldHeads = FullSpeechEnvironment.headsetReader
        val oldPermission = FullSpeechEnvironment.permissionReader; val oldUnlocked = FullSpeechEnvironment.unlockedReader
        var scenario: ActivityScenario<MainActivity>? = null; var panel: WebSearchPanel? = null
        var binding: WebSearchSummaryBinding? = null; var search: WebSearchCoordinator? = null; var llm: LocalLlmCoordinator? = null
        var primary: Throwable? = null
        try {
            val bytes = byteArrayOf(1, 2, 3); val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            val store = LocalModelStore(dir, LocalModelStore.Spec(3, digest)); store.install(bytes.inputStream(), 3L) { false }
            val factories = AtomicInteger(); val speechFactories = AtomicInteger(); val driver = Driver()
            val model = LocalLlmCoordinator(app, store, { factories.incrementAndGet(); object : LocalLlmCoordinator.Engine {
                override fun create() = 92L
                override fun load(handle: Long, path: String) = true
                override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int { callback("{\"status\":\"READY\",\"claims\":[{\"text\":\"Зал открыт в среду.\",\"sources\":[1]}]}".toByteArray()); return 0 }
                override fun cancel(handle: Long) {}
                override fun close(handle: Long) {}
            } }, inference = InferenceOwnership()); llm = model
            FullSpeechEnvironment.factory = { speechFactories.incrementAndGet(); driver }
            FullSpeechEnvironment.headsetReader = { listOf(FullSpeechHeadset(9291, "Synthetic USB", false)) }
            FullSpeechEnvironment.permissionReader = { _, _ -> PackageManager.PERMISSION_GRANTED }; FullSpeechEnvironment.unlockedReader = { true }
            val items = listOf(checkNotNull(WebSearchResult.validate("Зал", "https://example.com/1", "Открыт в среду.")), checkNotNull(WebSearchResult.validate("Другой", "https://example.com/2", "Вход со двора.")))
            val coordinator = webMain { WebSearchCoordinator(WebSearchTestStore(), SearchTransport { _, _, _, _ -> Core.Outcome.Success(items, 0) }) }; search = coordinator
            val host = ActivityScenario.launch(MainActivity::class.java); scenario = host
            host.onActivity { a ->
                val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
                val p = WebSearchPanel(a, body, coordinator, { true }, {}, {}) ; panel = p
                val b = WebSearchSummaryBinding(a, body, p, { true }, model); binding = b
                UiStyle.install(a, body); p.onResume(); b.onResume(); b.onFocusChanged(true); assertTrue(p.openDraft(""))
            }
            webEventually { webMain { !coordinator.state().busy } }
            host.onActivity { a -> a.findViewById<EditText>(R.id.web_query).setText("PRIVATE_SUMMARY_QUERY_92"); a.findViewById<Button>(R.id.web_review).performClick(); a.findViewById<Button>(R.id.web_confirm).performClick() }
            webEventually { webMain { !coordinator.state().busy && coordinator.state().state is Core.State.Results } }
            action(Ui(host, checkNotNull(panel), checkNotNull(binding), factories, speechFactories, driver))
        } catch (failure: Throwable) { primary = failure; throw failure }
        finally {
            var secondary: Throwable? = null
            var shutdownSucceeded = false
            for (cleanup in listOf<() -> Unit>(
                { webMain { binding?.onPause() } }, { webMain { panel?.onPause() } },
                { llm?.shutdownForTests(); shutdownSucceeded = true }, { scenario?.close() },
                { search?.let { c -> webEventually { !AudioRuntime.isBusy() && webMain { !c.state().busy } } } },
                {
                    check(shutdownSucceeded) { "Owned synthetic model directory retained because coordinator shutdown did not complete" }
                    check(!dir.exists() || dir.deleteRecursively())
                },
                { FullSpeechEnvironment.factory = oldFactory }, { FullSpeechEnvironment.headsetReader = oldHeads },
                { FullSpeechEnvironment.permissionReader = oldPermission }, { FullSpeechEnvironment.unlockedReader = oldUnlocked },
            )) try { cleanup() } catch (failure: Throwable) {
                if (primary != null) { if (primary !== failure) primary.addSuppressed(failure) }
                else if (secondary == null) secondary = failure else if (secondary !== failure) secondary!!.addSuppressed(failure)
            }
            if (primary == null) secondary?.let { throw it }
        }
    }
    @Test fun summaryRequiresItsOwnCancelledThenFreshConsentAndSpeaksExactLiteral() = fixture { f ->
        f.generate(); assertEquals(0, f.speechFactories.get()); assertEquals(0, f.driver.sends.get())
        f.consent(); f.on { it.findViewById<Button>(R.id.full_speech_consent_cancel).performClick() }
        assertEquals(0, f.speechFactories.get()); assertEquals(0, f.driver.sends.get())
        f.consent(); f.on { it.findViewById<Button>(R.id.full_speech_consent_confirm).performClick() }
        assertTrue(f.driver.sent.await(5, TimeUnit.SECONDS)); assertEquals(1, f.driver.sends.get())
        assertEquals("Сводка. Зал открыт в среду. Источники: 1.", f.driver.text)
    }
    @Test fun heldSummaryConsentCannotSpeakAfterWholeSourceOrHeadsetCatalogRevocation() {
        for (cause in listOf("source", "headset")) fixture { f ->
            f.generate()
            lateinit var old: TextView
            f.on { a ->
                old = checkNotNull(a.findViewById<TextView>(R.id.web_summary_claim))
                assertEquals("Зал открыт в среду.", old.text.toString())
            }
            // Same-window consent detaches the existing content tree until it closes.
            f.consent()
            f.on { a ->
                val held = checkNotNull(a.findViewById<Button>(R.id.full_speech_consent_confirm))
                if (cause == "source") { f.panel.onPause(); f.binding.onPause() }
                else { FullSpeechEnvironment.headsetReader = { emptyList() }; f.binding.onSearchChanged() }
                assertEquals("", old.text.toString()); held.performClick()
                assertEquals(View.GONE, a.findViewById<View>(R.id.web_summary_body).visibility)
                assertEquals(0, f.speechFactories.get()); assertEquals(0, f.driver.sends.get())
            }
        }
    }
    @Test fun ownedWholeResultsLeaseRejectsRetiredSelectionAndOldAppLinkAfterQueryChange() = fixture { f ->
        var retained: WebSearchPanel.SummarySelection? = null
        f.on { a ->
            retained = checkNotNull(f.panel.captureSummarySelection(listOf(1, 2)))
            assertEquals(listOf(1, 2), retained!!.items.map { it.ordinal })
            assertTrue(f.panel.isCurrentSummary(retained!!)); f.panel.clearSummarySelection()
            assertFalse(retained!!.authority.isValid)
            assertFalse(f.panel.isCurrentSummary(retained!!))
            assertEquals(0, f.factories.get()); assertEquals(0, f.speechFactories.get())
            assertFalse(a.findViewById<EditText>(R.id.web_query).isSaveEnabled)
        }
        f.generate()
        f.on { a ->
            fun children(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { children(v.getChildAt(it)) } else emptyList()
            val link = children(a.findViewById(R.id.web_summary_content)).filterIsInstance<Button>().single { it.contentDescription == "Источник 1" }
            assertTrue(f.panel.openDraft("Другая строка")); assertFalse(retained!!.authority.isValid)
            link.performClick(); assertNull(a.findViewById<View>(R.id.web_summary_claim))
            assertEquals(0, f.speechFactories.get()); assertEquals(0, f.driver.sends.get())
        }
    }
}
