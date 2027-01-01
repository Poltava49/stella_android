package com.samantha.assistant

import android.app.Activity
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher

/** Local answers and explicit pinned-model acquisition; no access to private notes. */
class LocalAnswerActivity : Activity() {
    private lateinit var question: EditText
    private lateinit var answer: TextView
    private lateinit var status: TextView
    private lateinit var ask: Button
    private lateinit var download: Button
    private lateinit var downloadSpace: TextView
    private lateinit var downloadConsentHost: LinearLayout
    private var downloadConsentPanel: LinearLayout? = null
    private var downloadNotice: Int? = null
    private lateinit var install: Button
    private lateinit var delete: Button
    private lateinit var stop: Button
    private lateinit var voiceQuestion: Button
    private lateinit var modelHelpHost: LinearLayout
    private var modelHelpPanel: LinearLayout? = null
    private var resumed = false
    private val modelHelpBack = OnBackInvokedCallback { closeModelHelp() }
    private val uiHandler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            if (subscription == null) return
            render(coordinator.snapshot(subscription), null)
            uiHandler.postDelayed(this, 100)
        }
    }
    private val coordinator by lazy { LocalLlmCoordinator.get(applicationContext) }
    private var subscription: Long? = null
    internal lateinit var fullSpeechControls: FullSpeechControls
    private var answerGeneration = Any()
    private var cachedAnswer = ""
    private fun clearReading() {
        fullSpeechControls.clear(); answerGeneration = Any(); cachedAnswer = ""; downloadNotice = null
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(null)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        UiStyle.card(layout)
        layout.addView(UiStyle.heading(TextView(this).apply { setText(R.string.llm_title) }))
        layout.addView(UiStyle.text(TextView(this).apply { setText(R.string.llm_intro) }))
        layout.addView(UiStyle.text(TextView(this).apply { setText(R.string.llm_model_instruction) }, 14f))
        voiceQuestion = button(R.id.llm_voice_question, R.string.voice_question_title) {
            if (canStart()) startActivity(Intent(this, VoiceInputActivity::class.java)
                .putExtra(VoiceInputActivity.EXTRA_LOCAL_QUESTION, true))
        }
        layout.addView(voiceQuestion)
        downloadSpace = UiStyle.text(TextView(this).apply {
            id = R.id.llm_download_space
            isSaveEnabled = false
        }, 14f)
        layout.addView(downloadSpace)
        layout.addView(UiStyle.text(TextView(this).apply { setText(R.string.llm_download_details) }, 14f))
        download = button(R.id.llm_download, R.string.llm_download) { requestDownload() }
        UiStyle.button(download, primary = true)
        layout.addView(download)
        downloadConsentHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; isSaveEnabled = false }
        layout.addView(downloadConsentHost)
        install = button(R.id.llm_install, R.string.llm_install) {
            if (canStart()) {
                clearReading()
                try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }, DOCUMENT) } catch (_: android.content.ActivityNotFoundException) {
                    status.setText(R.string.llm_error)
                }
            }
        }
        layout.addView(install)
        layout.addView(button(R.id.llm_model_help, R.string.llm_model_help) { showModelHelp() })
        modelHelpHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isSaveEnabled = false
        }
        layout.addView(modelHelpHost)
        delete = button(R.id.llm_delete, R.string.llm_delete) { if (canStart()) subscription?.let { clearReading(); coordinator.delete(it) } }
        layout.addView(delete)
        question = EditText(this).apply {
            id = R.id.llm_question
            setHint(R.string.llm_question_hint)
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            maxLines = 5
            UiStyle.field(this)
        }
        layout.addView(question)
        ask = button(R.id.llm_ask, R.string.llm_ask) {
            submitQuestion(question.text.toString())
        }
        UiStyle.button(ask, primary = true)
        layout.addView(ask)
        stop = button(R.id.llm_stop, R.string.llm_stop) { coordinator.cancel() }
        layout.addView(stop)
        status = UiStyle.text(TextView(this).apply {
            id = R.id.llm_status
            isSaveEnabled = false
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }, 14f, Palette.MUTED)
        layout.addView(status)
        answer = UiStyle.text(TextView(this).apply {
            id = R.id.llm_answer
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            setTextIsSelectable(false)
        }, 18f)
        layout.addView(answer)
        fullSpeechControls = FullSpeechControls(this, layout, "local-answer")
        UiStyle.install(this, layout)
    }
    override fun onStart() {
        super.onStart()
        subscription = coordinator.subscribe { state, text -> render(state, text) }
        uiHandler.post(refresh)
    }
    private fun render(state: LocalLlmCoordinator.State, text: String?) {
        if (subscription == null || !unlocked()) return
        val idle = canStart()
        ask.isEnabled = idle && state.installed
        install.isEnabled = idle
        download.isEnabled = idle
        delete.isEnabled = idle && state.installed
        voiceQuestion.isEnabled = idle
        stop.isEnabled = state.busy && state.status != LocalLlmCoordinator.Status.STOPPING
        question.isEnabled = !state.busy
        status.setText(when {
            InferenceRuntime.isQuarantined() -> R.string.inference_cleanup_error
            AudioRuntime.ownership.snapshot.quarantined -> R.string.speech_cleanup_error
            !state.busy && (InferenceRuntime.isBusy() || AudioRuntime.isBusy()) -> R.string.voice_busy
            else -> when (state.status) {
                LocalLlmCoordinator.Status.IDLE -> if (state.installed) R.string.llm_ready else R.string.llm_missing
                LocalLlmCoordinator.Status.BUSY -> R.string.llm_busy
                LocalLlmCoordinator.Status.STOPPING -> R.string.llm_stopping
                LocalLlmCoordinator.Status.DONE -> R.string.llm_done
                LocalLlmCoordinator.Status.LIMIT -> R.string.llm_limit
                LocalLlmCoordinator.Status.CANCELLED -> R.string.llm_cancelled
                LocalLlmCoordinator.Status.OVERFLOW -> R.string.llm_overflow
                LocalLlmCoordinator.Status.ERROR -> R.string.llm_error
                LocalLlmCoordinator.Status.INSTALLED -> R.string.llm_installed
                LocalLlmCoordinator.Status.DELETED -> R.string.llm_deleted
                LocalLlmCoordinator.Status.INVALID -> R.string.llm_invalid
            }
        })
        if (!state.busy && downloadNotice != null) status.setText(downloadNotice!!)
        state.downloadError?.let { error ->
            status.setText(when (error) {
                LocalLlmCoordinator.DownloadError.NETWORK -> R.string.llm_download_offline
                LocalLlmCoordinator.DownloadError.METERED -> R.string.llm_download_metered_changed
                LocalLlmCoordinator.DownloadError.STORAGE -> R.string.llm_download_storage
                LocalLlmCoordinator.DownloadError.DEADLINE -> R.string.llm_download_deadline
                LocalLlmCoordinator.DownloadError.TRANSFER -> R.string.llm_download_error
            })
        }
        if (state.status != LocalLlmCoordinator.Status.STOPPING) state.download?.let { progress ->
            status.text = when (progress.phase) {
                LocalLlmCoordinator.DownloadPhase.CONNECTING -> getString(R.string.llm_download_connecting)
                LocalLlmCoordinator.DownloadPhase.RECEIVING -> getString(R.string.llm_download_receiving, progress.bytes, progress.total)
                LocalLlmCoordinator.DownloadPhase.VERIFYING -> getString(R.string.llm_download_verifying)
            }
        }
        stop.setText(if (state.download != null) R.string.llm_download_cancel else R.string.llm_stop)
        if (text != null) { cachedAnswer = text; answer.text = text }
        if (!state.busy && state.status in setOf(LocalLlmCoordinator.Status.DONE, LocalLlmCoordinator.Status.LIMIT)) {
            fullSpeechControls.offer(answerGeneration, cachedAnswer)
        } else fullSpeechControls.clear()
    }
    internal fun submitQuestion(text: String) {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (canStart()) subscription?.let {
            clearReading()
            answer.text = ""
            coordinator.answer(it, text)
        }
    }
    private fun canStart(): Boolean = unlocked() && !coordinator.snapshot().busy &&
        !InferenceRuntime.isBusy() && !AudioRuntime.isBusy() && !AudioRuntime.ownership.snapshot.quarantined
    override fun onResume() {
        super.onResume(); resumed = true; fullSpeechControls.onResume()
        downloadSpace.text = coordinator.downloadAvailableSpace()?.let { getString(R.string.llm_download_space, it) }
            ?: getString(R.string.llm_download_space_unknown)
    }
    override fun onPause() {
        resumed = false
        closeDownloadConsent()
        closeModelHelp()
        fullSpeechControls.onPause()
        super.onPause()
    }
    override fun onDestroy() {
        resumed = false
        closeDownloadConsent()
        closeModelHelp()
        super.onDestroy()
    }
    @Deprecated("Platform back compatibility")
    override fun onBackPressed() {
        if (downloadConsentPanel != null) closeDownloadConsent()
        else if (modelHelpPanel != null) closeModelHelp() else super.onBackPressed()
    }
    override fun onStop() {
        closeDownloadConsent()
        clearReading()
        uiHandler.removeCallbacks(refresh)
        subscription?.let { coordinator.unsubscribe(it) }
        subscription = null
        question.text.clear()
        answer.text = ""
        super.onStop()
    }
    override fun onSaveInstanceState(outState: Bundle) { /* Deliberately save no private screen state. */ }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (::fullSpeechControls.isInitialized) fullSpeechControls.onFocusChanged(hasFocus)
        if (!hasFocus && !unlocked() && ::question.isInitialized) {
            closeModelHelp()
            closeDownloadConsent()
            subscription?.let { coordinator.cancel(it) }
            question.text.clear()
            answer.text = ""
        }
    }
    @Deprecated("Platform document picker compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == DOCUMENT) {
            val uri = data?.data
            // Result may arrive before onStart; defer only this explicit selection, never inference.
            if (resultCode == RESULT_OK && uri != null && unlocked()) window.decorView.post {
                if (!isFinishing && canStart()) subscription?.let { coordinator.install(it, uri) }
            }
        }
    }
    private fun canDownloadVisible(): Boolean = resumed && !isFinishing && !isDestroyed &&
        hasWindowFocus() && subscription != null && !FullSpeechConfirmation.blocksUserActions(this) && canStart()
    private fun requestDownload() {
        if (!canDownloadVisible() || downloadConsentPanel != null) return
        val owner = subscription ?: return
        downloadSpace.text = coordinator.downloadAvailableSpace()?.let { getString(R.string.llm_download_space, it) }
            ?: getString(R.string.llm_download_space_unknown)
        downloadNotice = null
        when (coordinator.downloadNetwork()) {
            DeviceModelNetwork.OFFLINE -> { downloadNotice = R.string.llm_download_offline; status.setText(R.string.llm_download_offline) }
            DeviceModelNetwork.UNMETERED -> startDownload(owner, false)
            DeviceModelNetwork.METERED -> {
                val panel = LinearLayout(this).apply {
                    id = R.id.llm_download_consent
                    orientation = LinearLayout.VERTICAL
                    isSaveEnabled = false
                }
                panel.addView(UiStyle.text(TextView(this).apply { setText(R.string.llm_download_metered) }, 14f))
                panel.addView(button(R.id.llm_download_confirm, R.string.llm_download_confirm) {
                    if (downloadConsentPanel === panel && panel.parent === downloadConsentHost && subscription == owner) {
                        closeDownloadConsent()
                        if (canDownloadVisible()) startDownload(owner, true)
                    }
                })
                panel.addView(button(R.id.llm_download_decline, R.string.llm_download_decline) {
                    if (downloadConsentPanel === panel) closeDownloadConsent()
                })
                downloadConsentPanel = panel
                downloadConsentHost.addView(panel)
            }
        }
    }
    private fun startDownload(owner: Long, allowMetered: Boolean) {
        if (subscription != owner || !canDownloadVisible()) return
        clearReading()
        downloadNotice = null
        coordinator.download(owner, allowMetered)
    }
    private fun closeDownloadConsent() {
        if (downloadConsentPanel == null) return
        downloadConsentPanel = null
        downloadConsentHost.removeAllViews()
    }
    private fun showModelHelp() {
        if (!resumed || isFinishing || isDestroyed || !hasWindowFocus() ||
            !unlocked() || FullSpeechConfirmation.blocksUserActions(this) || modelHelpPanel != null) return
        val panel = LinearLayout(this).apply {
            id = R.id.llm_model_help_panel
            orientation = LinearLayout.VERTICAL
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        panel.addView(UiStyle.text(TextView(this).apply {
            id = R.id.llm_model_help_text
            isSaveEnabled = false
            text = getString(R.string.llm_model_help_details, MODEL_DOWNLOAD_URL)
        }, 14f))
        val error = UiStyle.text(TextView(this).apply {
            id = R.id.llm_model_help_error
            isSaveEnabled = false
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }, 14f)
        panel.addView(button(R.id.llm_model_help_open, R.string.llm_model_help_open) {
            // Bind the action to this actual panel; a retained old button cannot act after reopening.
            if (modelHelpPanel === panel && panel.parent === modelHelpHost && resumed &&
                !isFinishing && !isDestroyed && hasWindowFocus() && subscription != null &&
                !FullSpeechConfirmation.blocksUserActions(this) && canStart()) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(MODEL_DOWNLOAD_URL)))
                } catch (_: ActivityNotFoundException) {
                    error.setText(R.string.llm_model_help_error)
                } catch (_: SecurityException) {
                    error.setText(R.string.llm_model_help_error)
                }
            }
        })
        panel.addView(error)
        panel.addView(button(R.id.llm_model_help_close, R.string.llm_model_help_close) {
            if (modelHelpPanel === panel) closeModelHelp()
        })
        modelHelpPanel = panel
        modelHelpHost.addView(panel)
        onBackInvokedDispatcher.registerOnBackInvokedCallback(
            OnBackInvokedDispatcher.PRIORITY_DEFAULT, modelHelpBack)
    }
    private fun closeModelHelp() {
        if (modelHelpPanel == null) return
        modelHelpPanel = null
        modelHelpHost.removeAllViews()
        onBackInvokedDispatcher.unregisterOnBackInvokedCallback(modelHelpBack)
    }
    private fun unlocked() = !getSystemService(KeyguardManager::class.java).isKeyguardLocked
    private fun button(viewId: Int, title: Int, action: () -> Unit) = Button(this).apply {
        id = viewId
        setText(title)
        isSaveEnabled = false
        setOnClickListener { if (!FullSpeechConfirmation.blocksUserActions(this@LocalAnswerActivity) && unlocked()) action() }
        UiStyle.button(this)
    }
    companion object {
        private const val DOCUMENT = 2501
        private const val MODEL_DOWNLOAD_URL = "https://huggingface.co/ggml-org/Qwen3-1.7B-GGUF/resolve/daeb8e2d528a760970442092f6bf1e55c3b659eb/Qwen3-1.7B-Q4_K_M.gguf"
    }
}
