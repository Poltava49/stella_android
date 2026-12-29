package com.samantha.assistant

import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.EditText
import android.widget.Spinner
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.samantha.core.WebSearchController as Core
import com.samantha.core.WebSearchNarrationError
import com.samantha.core.WebSearchResult
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real panel/binding/Controls and retained modal Views, without a TTS engine. */
@RunWith(AndroidJUnit4::class)
class WebSearchBindingIndependentTest {
    private fun descendants(v: View): List<View> = listOf(v) +
        if (v is ViewGroup) (0 until v.childCount).flatMap { descendants(v.getChildAt(it)) } else emptyList()

    @Test fun replacementKeyChangeAndHeadsetChangeRevokeHeldConsentAndStaleSourceOffer() {
        val first = checkNotNull(WebSearchResult.validate("Первый", "https://example.com/first", "Фрагмент"))
        val second = checkNotNull(WebSearchResult.validate("Второй", "https://example.org/second", null))
        for (cause in listOf("replacement", "key", "headset", "headset-loss")) {
            val c = webMain { WebSearchCoordinator(WebSearchTestStore(), SearchTransport { request, _, _, gate ->
                check(gate.allowed(request)); Core.Outcome.Success(listOf(first, second), 0)
            }) }
            val selected = AtomicReference<WebSearchPanel.Source>()
            val factories = AtomicInteger()
            val oldFactory = FullSpeechEnvironment.factory
            val oldHeads = FullSpeechEnvironment.headsetReader
            val oldUnlocked = FullSpeechEnvironment.unlockedReader
            FullSpeechEnvironment.factory = { factories.incrementAndGet(); error("Stale consent must not create driver") }
            val availableHeadsets = AtomicReference<List<FullSpeechHeadset>>(
                listOf(FullSpeechHeadset(78143, "Synthetic USB", false)))
            FullSpeechEnvironment.headsetReader = { availableHeadsets.get() }
            FullSpeechEnvironment.unlockedReader = { true }
            var panel: WebSearchPanel? = null
            var binding: WebSearchSpeechBinding? = null
            var primary: Throwable? = null
            try {
                ActivityScenario.launch(HomeActivity::class.java).use { s ->
                    try {
                        s.onActivity { a ->
                            a.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                            val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
                            panel = WebSearchPanel(a, body, c, { true }, { binding?.onSearchChanged() }, {
                                selected.set(it); assertNull(binding!!.select(it))
                            }, { binding?.onSourceRevoked() })
                            binding = WebSearchSpeechBinding(a, body, panel!!)
                            UiStyle.install(a, body)
                            panel!!.onResume(); binding!!.onResume()
                            assertTrue(panel!!.openDraft("Синтетический запрос"))
                        }
                        webEventually { webMain { !c.state().busy } }
                        s.onActivity { a -> a.findViewById<Button>(R.id.web_review).performClick(); a.findViewById<Button>(R.id.web_confirm).performClick() }
                        webEventually { webMain { !c.state().busy && c.state().state is Core.State.Results } }
                        webEventually { var focused = false; s.onActivity { a -> focused = a.hasWindowFocus(); binding!!.onFocusChanged(focused) }; focused }
                        lateinit var heldPositive: Button
                        s.onActivity { a ->
                            val reads = descendants(a.window.decorView).filterIsInstance<Button>().filter { it.text.toString() == a.getString(R.string.web_read_source) }
                            reads[0].performClick()
                            assertSame(first, selected.get().item)
                            val heldSelector = a.findViewById<Spinner>(R.id.full_speech_headsets)
                            heldSelector.setSelection(1)
                            a.findViewById<Button>(R.id.full_speech_read).performClick()
                            heldPositive = checkNotNull(a.findViewById(R.id.full_speech_consent_confirm))
                            assertTrue(heldPositive.isShown); assertEquals(0, factories.get())
                            val oldSource = selected.get()
                            when (cause) {
                                "replacement" -> {
                                    // Modal actions remain blocked; trusted owner clears it before source replacement.
                                    binding!!.onSourceRevoked()
                                    reads[1].performClick()
                                    assertSame(second, selected.get().item)
                                    assertFalse(oldSource.authority.isValid)
                                    assertEquals(WebSearchNarrationError.INVALID_SOURCE, binding!!.select(oldSource))
                                }
                                "key" -> { assertTrue(c.replaceKey(charArrayOf('t'))); assertFalse(oldSource.authority.isValid) }
                                "headset" -> heldSelector.setSelection(0)
                                "headset-loss" -> {
                                    val previousSelection = heldSelector.selectedItemPosition
                                    assertFalse("Modal blocks opening the output chooser", heldSelector.performClick())
                                    assertEquals("Blocked chooser does not change selection", previousSelection,
                                        heldSelector.selectedItemPosition)
                                    assertTrue(heldPositive.isShown)
                                    assertTrue("Headset loss does not replace the search source", oldSource.authority.isValid)
                                    // Trusted device observation changes independently of the blocked UI selector.
                                    // Positive must refresh the real catalog and refuse the vanished output.
                                    availableHeadsets.set(emptyList())
                                }
                            }
                            heldPositive.performClick()
                            assertEquals("Retained positive cannot authorize new source/output", 0, factories.get())
                        }
                        val workerObserved = CountDownLatch(1)
                        AudioRuntime.handler.post { workerObserved.countDown() }
                        assertTrue(workerObserved.await(5, TimeUnit.SECONDS))
                        webEventually { !AudioRuntime.isBusy() && webMain { !c.state().busy } }
                        assertEquals(0, factories.get())
                    } catch (failure: Throwable) { primary = failure; throw failure }
                    finally {
                        try { s.onActivity { binding?.onPause(); panel?.onPause() } }
                        catch (cleanup: Throwable) { if (primary != null) primary.addSuppressed(cleanup) else throw cleanup }
                    }
                }
            } catch (failure: Throwable) { primary = failure; throw failure }
            finally {
                // Restore every environment even if the bounded cleanup observation fails.
                try { webEventually { !AudioRuntime.isBusy() && webMain { !c.state().busy } } }
                catch (cleanup: Throwable) { if (primary != null) primary.addSuppressed(cleanup) else throw cleanup }
                finally {
                    FullSpeechEnvironment.factory = oldFactory
                    FullSpeechEnvironment.headsetReader = oldHeads
                    FullSpeechEnvironment.unlockedReader = oldUnlocked
                }
            }
        }
    }
}
