package com.samantha.assistant

import android.app.Activity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.samantha.core.DictationSession
import com.samantha.core.LocalAnswerPolicy

/** Private per-screen review. It has no memory repository, command executor or speech driver. */
internal class VoiceQuestionActions(
    private val activity: Activity,
    layout: LinearLayout,
    private val authorized: (DictationSession) -> Boolean,
    private val revoke: () -> Unit,
) {
    private val coordinator = LocalLlmCoordinator.get(activity.applicationContext)
    private var subscriber: Long? = null
    @Volatile private var owner: DictationSession? = null
    private var presented: DictationSession? = null
    private var submitted = false
    @Volatile private var active = false
    private var reviewIssue: Int? = null
    private val input = EditText(activity).apply {
        id = R.id.voice_question_input
        setHint(R.string.voice_question_hint)
        isSaveEnabled = false
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        minLines = 2
        maxLines = 5
        UiStyle.field(this)
    }
    private val ask = Button(activity).apply {
        id = R.id.voice_question_ask
        setText(R.string.voice_question_ask)
        isSaveEnabled = false
        setOnClickListener { if (!FullSpeechConfirmation.blocksUserActions(activity)) send() }
        UiStyle.button(this, primary = true)
    }
    private val stop = Button(activity).apply {
        id = R.id.voice_question_stop
        setText(R.string.llm_stop)
        isSaveEnabled = false
        setOnClickListener { if (!FullSpeechConfirmation.blocksUserActions(activity)) revoke() }
        UiStyle.button(this)
    }
    private val status = UiStyle.text(TextView(activity).apply {
        id = R.id.voice_question_status
        isSaveEnabled = false
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }, 14f, Palette.MUTED)
    private val answer = UiStyle.text(TextView(activity).apply {
        id = R.id.voice_question_answer
        isSaveEnabled = false
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    }, 18f)
    internal val fullSpeechControls: FullSpeechControls
    private var answerGeneration = Any()
    private var cachedAnswer = ""
    init {
        layout.addView(input)
        layout.addView(ask)
        layout.addView(stop)
        layout.addView(status)
        layout.addView(answer)
        fullSpeechControls = FullSpeechControls(activity, layout, "voice-answer") {
            val source = owner
            active && source != null && authorized(source)
        }
        clear()
    }
    fun start() {
        active = true
        subscriber = coordinator.subscribe { state, text ->
            val source = owner
            if (!active || source == null) return@subscribe
            if (!authorized(source)) { revoke(); return@subscribe }
            if (submitted && state.status in setOf(LocalLlmCoordinator.Status.STOPPING, LocalLlmCoordinator.Status.CANCELLED)) {
                revoke()
                return@subscribe
            }
            if (submitted) {
                status.setText(when (state.status) {
                    LocalLlmCoordinator.Status.BUSY -> R.string.llm_busy
                    LocalLlmCoordinator.Status.DONE -> R.string.llm_done
                    LocalLlmCoordinator.Status.LIMIT -> R.string.llm_limit
                    LocalLlmCoordinator.Status.OVERFLOW -> R.string.llm_overflow
                    LocalLlmCoordinator.Status.ERROR -> R.string.llm_error
                    else -> R.string.voice_question_sent
                })
                if (text != null) { cachedAnswer = text; answer.text = text }
                if (!state.busy && state.status in setOf(LocalLlmCoordinator.Status.DONE, LocalLlmCoordinator.Status.LIMIT)) {
                    fullSpeechControls.offer(answerGeneration, cachedAnswer)
                } else fullSpeechControls.clear()
            }
            refresh()
        }
    }
    fun onResume() = fullSpeechControls.onResume()
    fun onPause() = fullSpeechControls.onPause()
    fun onFocusChanged(value: Boolean) = fullSpeechControls.onFocusChanged(value)
    fun stop() {
        active = false
        clear()
        subscriber?.let { coordinator.unsubscribe(it) }
        subscriber = null
    }
    fun hasPresented(source: DictationSession): Boolean = presented === source
    fun present(source: DictationSession, text: String) {
        if (hasPresented(source) || !active || !authorized(source)) return
        clear()
        owner = source
        presented = source
        input.setText(text)
        input.visibility = View.VISIBLE
        ask.visibility = View.VISIBLE
        status.setText(R.string.voice_question_review)
        refresh()
        input.post { if (owner === source && authorized(source)) input.requestRectangleOnScreen(android.graphics.Rect(0, 0, input.width, input.height), true) }
    }
    fun refresh() {
        val source = owner
        if (source != null && !authorized(source)) { revoke(); return }
        val state = coordinator.snapshot()
        val available = source != null && active && !submitted
        input.isEnabled = available && !state.busy
        ask.isEnabled = available && !state.busy && state.installed && !InferenceRuntime.isBusy() &&
            !AudioRuntime.isBusy() && !AudioRuntime.ownership.snapshot.quarantined && !VoiceMemoryActions.isWorkerBusy()
        stop.visibility = if (submitted && state.busy) View.VISIBLE else View.GONE
        stop.isEnabled = submitted && state.busy
        when {
            InferenceRuntime.isQuarantined() -> status.setText(R.string.inference_cleanup_error)
            AudioRuntime.ownership.snapshot.quarantined -> status.setText(R.string.speech_cleanup_error)
            available && !state.installed -> status.setText(R.string.voice_question_model_missing)
            available && (state.busy || InferenceRuntime.isBusy() || AudioRuntime.isBusy()) -> status.setText(R.string.voice_busy)
            available -> status.setText(reviewIssue ?: R.string.voice_question_review)
        }
    }
    fun clear() {
        fullSpeechControls.clear()
        answerGeneration = Any(); cachedAnswer = ""
        subscriber?.let { coordinator.cancel(it) }
        owner = null
        submitted = false
        reviewIssue = null
        input.text.clear()
        answer.text = ""
        status.text = ""
        input.visibility = View.GONE
        ask.visibility = View.GONE
        ask.isEnabled = false
        stop.visibility = View.GONE
        // Keep presented identity consumed so repeated ASR delivery never restores private text.
    }
    private fun send() {
        val source = owner ?: return
        val token = subscriber ?: return
        if (!active || !authorized(source)) { revoke(); return }
        if (submitted) return
        if (InferenceRuntime.isQuarantined()) { status.setText(R.string.inference_cleanup_error); return }
        val state = coordinator.snapshot()
        if (!state.installed) { status.setText(R.string.voice_question_model_missing); return }
        if (state.busy || InferenceRuntime.isBusy() || AudioRuntime.isBusy() ||
            AudioRuntime.ownership.snapshot.quarantined || VoiceMemoryActions.isWorkerBusy()) {
            status.setText(R.string.voice_busy)
            return
        }
        val question = input.text.toString()
        try { LocalAnswerPolicy.prompt(question).fill(0) } catch (_: Exception) {
            reviewIssue = R.string.llm_invalid
            status.setText(R.string.llm_invalid)
            return
        }
        if (!authorized(source)) { revoke(); return }
        fullSpeechControls.clear(); answerGeneration = Any(); cachedAnswer = ""
        if (coordinator.answer(token, question)) {
            reviewIssue = null
            submitted = true
            ask.isEnabled = false
            input.isEnabled = false
            status.setText(R.string.llm_busy)
            answer.text = ""
            refresh()
        } else {
            status.setText(R.string.voice_busy)
            refresh()
        }
    }
}
