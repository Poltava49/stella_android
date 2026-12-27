package com.samantha.assistant

import android.app.Activity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.samantha.core.DictationSession
import com.samantha.core.SpeechError
import com.samantha.core.SpeechMessage
import com.samantha.core.SpeechPhase

/** Receives only a confirmed generic outcome; it has no API accepting private note text. */
internal class SpeechControls(
    activity: Activity,
    layout: LinearLayout,
    private val authorized: (DictationSession) -> Boolean,
    private val selectedHeadsetId: () -> Int?,
    driverFactory: () -> SpeechDriver,
) {
    private data class Offer(val source: DictationSession, val message: SpeechMessage)
    @Volatile private var offer: Offer? = null
    private val coordinator = SpeechCoordinator(driverFactory)
    private var activeToken: Long? = null
    private val container = LinearLayout(activity).apply {
        id = R.id.speech_controls
        orientation = LinearLayout.VERTICAL
        isSaveEnabled = false
    }
    private val status = TextView(activity).apply {
        id = R.id.speech_status
        isSaveEnabled = false
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val start = Button(activity).apply {
        id = R.id.speech_start_button
        setText(R.string.speech_start)
        isAllCaps = false
        setOnClickListener { begin() }
    }
    private val stop = Button(activity).apply {
        id = R.id.speech_stop_button
        setText(R.string.speech_stop)
        isAllCaps = false
        setOnClickListener { activeToken?.let(coordinator::cancel); refresh() }
    }

    init {
        UiStyle.text(status, 14f, Palette.MUTED)
        UiStyle.button(start, primary = true)
        UiStyle.button(stop)
        container.addView(UiStyle.text(TextView(activity).apply { setText(R.string.speech_intro) }))
        container.addView(status)
        container.addView(start)
        container.addView(stop)
        layout.addView(container)
        clear()
    }

    fun setOffer(source: DictationSession, message: SpeechMessage) {
        clear()
        offer = Offer(source, message)
        refresh()
    }

    fun clear() {
        offer = null
        activeToken?.let(coordinator::cancel)
        activeToken = null
        status.text = ""
        start.isEnabled = false
        stop.isEnabled = false
        container.visibility = View.GONE
    }

    fun refresh() {
        val current = offer ?: return
        if (!authorized(current.source)) return clear()
        container.visibility = View.VISIBLE
        val state = coordinator.snapshot.takeIf { coordinator.currentToken == activeToken }
        val busy = AudioRuntime.isBusy()
        val selected = selectedHeadsetId() != null
        start.isEnabled = selected && !busy
        stop.isEnabled = activeToken != null && busy && state?.phase !in
            setOf(SpeechPhase.COMPLETED, SpeechPhase.CANCELLED, SpeechPhase.FAILED)
        status.setText(when {
            AudioRuntime.ownership.snapshot.quarantined || state?.error == SpeechError.CLEANUP_ERROR ->
                R.string.speech_cleanup_error
            state?.phase == SpeechPhase.INITIALIZING -> R.string.speech_initializing
            state?.phase == SpeechPhase.CONNECTING -> R.string.speech_connecting
            state?.phase == SpeechPhase.SPEAKING -> R.string.speech_speaking
            state?.phase == SpeechPhase.STOPPING -> R.string.speech_stopping
            state?.phase == SpeechPhase.COMPLETED -> R.string.speech_completed
            state?.phase == SpeechPhase.CANCELLED -> R.string.speech_cancelled
            state?.phase == SpeechPhase.FAILED -> errorMessage(state.error)
            !selected -> R.string.speech_no_headset
            busy -> R.string.speech_busy
            else -> R.string.speech_ready
        })
    }

    private fun begin() {
        val current = offer ?: return
        if (!authorized(current.source)) return clear()
        val selected = selectedHeadsetId() ?: return refresh()
        val session = coordinator.start(current.message, selected) {
            offer === current && authorized(current.source)
        }
        if (session != null) activeToken = session.token
        refresh()
    }

    private fun errorMessage(error: SpeechError?): Int = when (error) {
        SpeechError.VOICE_UNAVAILABLE -> R.string.speech_voice_unavailable
        SpeechError.INIT_TIMEOUT, SpeechError.PLAYBACK_TIMEOUT -> R.string.speech_timeout
        SpeechError.ROUTE_REJECTED, SpeechError.ROUTE_TIMEOUT, SpeechError.ROUTE_LOST -> R.string.speech_route_error
        SpeechError.FOCUS_LOST -> R.string.speech_focus_error
        SpeechError.ACCESS_LOST -> R.string.speech_access_lost
        else -> R.string.speech_engine_error
    }
}
