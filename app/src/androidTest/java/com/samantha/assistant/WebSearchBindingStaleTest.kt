package com.samantha.assistant

import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.samantha.core.WebSearchController as Core
import com.samantha.core.WebSearchNarrationError
import com.samantha.core.WebSearchResult
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WebSearchBindingStaleTest {
    private fun descendants(view: View): List<View> = listOf(view) +
        if (view is ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
    @Test fun realSelectedSourceOffersLiteralTextButCannotBeReselectedAfterPanelRevocation() {
        val item = checkNotNull(WebSearchResult.validate("Источник", "https://example.com/", "Фрагмент"))
        val coordinator = webMain { WebSearchCoordinator(WebSearchTestStore(), SearchTransport { _, _, _, _ -> Core.Outcome.Success(listOf(item), 0) }) }
        var panel: WebSearchPanel? = null
        var binding: WebSearchSpeechBinding? = null
        var selected: WebSearchPanel.Source? = null
        var selectionResult: WebSearchNarrationError? = WebSearchNarrationError.INVALID_SOURCE
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val body = LinearLayout(activity).apply { id = R.id.os1_root; orientation = LinearLayout.VERTICAL }
                    activity.setContentView(body)
                    panel = WebSearchPanel(activity, body, coordinator, { true }, {}, { source ->
                        selected = source
                        selectionResult = binding!!.select(source)
                    }, { binding?.onSourceRevoked() })
                    binding = WebSearchSpeechBinding(activity, body, panel!!)
                    panel!!.onResume(); binding!!.onResume(); binding!!.onFocusChanged(true)
                    assertTrue(panel!!.openDraft("Запрос"))
                }
                webEventually { webMain { !coordinator.state().busy } }
                scenario.onActivity { activity ->
                    activity.findViewById<EditText>(R.id.web_query).setText("Запрос")
                    activity.findViewById<Button>(R.id.web_review).performClick()
                    activity.findViewById<Button>(R.id.web_confirm).performClick()
                }
                webEventually { webMain { !coordinator.state().busy && coordinator.state().state is Core.State.Results } }
                scenario.onActivity { activity ->
                    descendants(activity.window.decorView).filterIsInstance<Button>().single {
                        it.text.toString() == activity.getString(R.string.web_read_source)
                    }.performClick()
                    assertNotNull(selected)
                    assertNull("Current source is accepted before its revocation", selectionResult)
                    assertTrue(panel!!.isCurrent(selected!!))
                    panel!!.cancelAndClear()
                    assertFalse(selected!!.authority.isValid)
                    assertFalse(panel!!.isCurrent(selected!!))
                    assertEquals(WebSearchNarrationError.INVALID_SOURCE, binding!!.select(selected!!))
                }
            }
        } finally {
            webMain { binding?.onPause(); panel?.onPause() }
            webEventually { webMain { !coordinator.state().busy } }
        }
    }
}
