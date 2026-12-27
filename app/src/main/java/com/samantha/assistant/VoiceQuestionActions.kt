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
    private val revoke: (VoiceAdmissionReason) -> Unit,
) {
    private val coordinator = LocalLlmCoordinator.get(activity.applicationContext)
    private val traceContext = VoiceAdmissionTrace.capture()
    private val traceHost: Int? = traceContext?.let { System.identityHashCode(activity) }
    private fun trace(event: VoiceAdmissionEvent, stage: VoiceAdmissionStage? = null,
        reason: VoiceAdmissionReason? = null, result: VoiceAdmissionResult? = null,
        status: LocalLlmCoordinator.Status? = null) {
        VoiceAdmissionTrace.mark(traceContext, event, VoiceAdmissionOrigin.VOICE_ACTIONS,
            stage = stage, reason = reason, host = traceHost, result = result,
            current = owner != null, submitted = submitted, status = status)
    }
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
        setOnClickListener {
            if (!FullSpeechConfirmation.blocksUserActions(activity)) send()
            else trace(VoiceAdmissionEvent.SEND, VoiceAdmissionStage.REJECT,
                VoiceAdmissionReason.MODAL_BLOCKED, VoiceAdmissionResult.REJECTED)
        }
        UiStyle.button(this, primary = true)
    }
    private val stop = Button(activity).apply {
        id = R.id.voice_question_stop
        setText(R.string.llm_stop)
        isSaveEnabled = false
        setOnClickListener { if (!FullSpeechConfirmation.blocksUserActions(activity)) revoke(VoiceAdmissionReason.USER_CANCEL) }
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
            if (!authorized(source)) { revoke(VoiceAdmissionReason.AUTHORIZATION); return@subscribe }
            if (submitted && state.status in setOf(LocalLlmCoordinator.Status.STOPPING, LocalLlmCoordinator.Status.CANCELLED)) {
                revoke(VoiceAdmissionReason.OWNER_CLEAR)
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
        clear(VoiceAdmissionReason.OWNER_UNSUBSCRIBE)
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
        if (source != null && !authorized(source)) { revoke(VoiceAdmissionReason.AUTHORIZATION); return }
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
    fun clear(reason: VoiceAdmissionReason = VoiceAdmissionReason.OWNER_CLEAR) {
        val wasCurrent = owner != null
        val wasSubmitted = submitted
        fullSpeechControls.clear()
        answerGeneration = Any(); cachedAnswer = ""
        subscriber?.let { coordinator.cancel(it, traceReason = reason, observation = if (wasCurrent) traceContext else null, traceHost = traceHost) }
        owner = null
        if (wasCurrent) VoiceAdmissionTrace.mark(traceContext, VoiceAdmissionEvent.UI_CLEAR,
            VoiceAdmissionOrigin.VOICE_ACTIONS, stage = VoiceAdmissionStage.EXIT, reason = reason,
            host = traceHost, current = true, submitted = wasSubmitted)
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
        trace(VoiceAdmissionEvent.SEND, VoiceAdmissionStage.ENTER)
        val source = owner ?: run {
            trace(VoiceAdmissionEvent.SEND, VoiceAdmissionStage.REJECT, VoiceAdmissionReason.NO_OWNER, VoiceAdmissionResult.REJECTED)
            return
        }
        val token = subscriber ?: run {
            trace(VoiceAdmissionEvent.SEND, VoiceAdmissionStage.REJECT, VoiceAdmissionReason.NO_SUBSCRIBER, VoiceAdmissionResult.REJECTED)
            return
        }
        if (!active) {
            trace(VoiceAdmissionEvent.SEND, VoiceAdmissionStage.REJECT, VoiceAdmissionReason.INACTIVE, VoiceAdmissionResult.REJECTED)
            revoke(VoiceAdmissionReason.INACTIVE); return
        }
        if (!authorized(source)) {
            trace(VoiceAdmissionEvent.SEND, VoiceAdmissionStage.REJECT, VoiceAdmissionReason.AUTHORIZATION, VoiceAdmissionResult.REJECTED)
            revoke(VoiceAdmissionReason.AUTHORIZATION); return
        }
        if (submitted) {
            trace(VoiceAdmissionEvent.SEND, VoiceAdmissionStage.REJECT, VoiceAdmissionReason.SUBMITTED, VoiceAdmissionResult.REJECTED)
            return
        }
        if (InferenceRuntime.isQuarantined()) {
            trace(VoiceAdmissionEvent.SEND, VoiceAdmissionStage.REJECT, VoiceAdmissionReason.QUARANTINE, VoiceAdmissionResult.REJECTED)
            status.setText(R.string.inference_cleanup_error); return
        }
        val state = coordinator.snapshot()
        if (!state.installed) {
            trace(VoiceAdmissionEvent.SEND, VoiceAdmissionStage.REJECT, VoiceAdmissionReason.MODEL_MISSING, VoiceAdmissionResult.REJECTED, state.status)
            status.setText(R.string.voice_question_model_missing); return
        }
        if (state.busy || InferenceRuntime.isBusy() || AudioRuntime.isBusy() ||
            AudioRuntime.ownership.snapshot.quarantined || VoiceMemoryActions.isWorkerBusy()) {
            trace(VoiceAdmissionEvent.SEND, VoiceAdmissionStage.REJECT, VoiceAdmissionReason.BUSY, VoiceAdmissionResult.REJECTED, state.status)
            status.setText(R.string.voice_busy)
            return
        }
        val question = input.text.toString()
        try { LocalAnswerPolicy.prompt(question).fill(0) } catch (_: Exception) {
            trace(VoiceAdmissionEvent.SEND, VoiceAdmissionStage.REJECT, VoiceAdmissionReason.INVALID_PROMPT, VoiceAdmissionResult.REJECTED)
            reviewIssue = R.string.llm_invalid
            status.setText(R.string.llm_invalid)
            return
        }
        if (!authorized(source)) {
            trace(VoiceAdmissionEvent.SEND, VoiceAdmissionStage.REJECT, VoiceAdmissionReason.AUTHORIZATION, VoiceAdmissionResult.REJECTED)
            revoke(VoiceAdmissionReason.AUTHORIZATION); return
        }
        fullSpeechControls.clear(); answerGeneration = Any(); cachedAnswer = ""
        if (coordinator.answer(token, question, observation = traceContext, traceHost = traceHost)) {
            trace(VoiceAdmissionEvent.SEND, VoiceAdmissionStage.ACCEPT, result = VoiceAdmissionResult.ACCEPTED)
            reviewIssue = null
            submitted = true
            ask.isEnabled = false
            input.isEnabled = false
            status.setText(R.string.llm_busy)
            answer.text = ""
            refresh()
        } else {
            trace(VoiceAdmissionEvent.SEND, VoiceAdmissionStage.REJECT, VoiceAdmissionReason.UNKNOWN, VoiceAdmissionResult.REJECTED)
            status.setText(R.string.voice_busy)
            refresh()
        }
    }
}
