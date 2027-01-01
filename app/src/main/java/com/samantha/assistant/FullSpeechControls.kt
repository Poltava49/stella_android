package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.*
import com.samantha.core.FullSpeechError
import com.samantha.core.FullSpeechPolicy
import com.samantha.core.FullSpeechPreparation
import com.samantha.core.SpeechPhase

internal data class FullSpeechHeadset(val id: Int, val label: String, val bluetooth: Boolean)

/** Internal, nonpersistent dependency seams. No intent or exported component can set these. */
internal object FullSpeechEnvironment {
    @Volatile var consentObserver: ((FullSpeechConsentTrace) -> Unit)? = null
    @Volatile var factory: ((Activity) -> SpeechDriver)? = null
    @Volatile var headsetReader: ((Activity) -> List<FullSpeechHeadset>)? = null
    @Volatile var permissionReader: ((Activity, String) -> Int)? = null
    @Volatile var unlockedReader: ((Activity) -> Boolean)? = null
    fun unlocked(activity: Activity): Boolean = try {
        unlockedReader?.invoke(activity) ?: !activity.getSystemService(KeyguardManager::class.java).isDeviceLocked
    } catch (_: RuntimeException) { false }
    fun permission(activity: Activity, name: String): Int = try {
        permissionReader?.invoke(activity, name) ?: activity.checkSelfPermission(name)
    } catch (_: RuntimeException) { PackageManager.PERMISSION_DENIED }
    fun headsets(activity: Activity): List<FullSpeechHeadset> = headsetReader?.invoke(activity) ?: run {
        activity.getSystemService(AudioManager::class.java).availableCommunicationDevices.map {
            VoiceDeviceFact(it.id, it.type, it.isSink, it.productName.toString())
        }.filter { it.isCaptureCandidate() }.map { FullSpeechHeadset(it.id, it.displayLabel(activity), it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET) }
    }
}

/** Main-thread source cache; audio authorization never reads Views or mutable result buffers. */
internal class FullSpeechControls(private val activity: Activity, layout: LinearLayout, private val sourceKind: String, private val cachedSourceAccess: () -> Boolean = { true }, private val additionalAccess: () -> Boolean = { true }) {
    private class Offer(val generation: Any, val text: String,
        val memory: ServiceMemoryReadBinding? = null, val selection: ServiceMemorySelection? = null)
    private class MemoryConsent(val controls: FullSpeechControls, val offer: Offer,
        val device: FullSpeechHeadset) : ServiceMemoryReadConsent { var consumed = false }
    private var memoryConsent: MemoryConsent? = null
    @Volatile private var source: Offer? = null
    @Volatile private var selected: FullSpeechHeadset? = null
    @Volatile private var resumed = false
    @Volatile private var focused = false
    private val confirmation = FullSpeechConfirmation(activity)
    @Volatile private var accessGranted = false
    private var devices: List<FullSpeechHeadset> = emptyList()
    private var headsetCatalogUnavailable = false
    private val handler = Handler(Looper.getMainLooper())
    internal val coordinator = FullSpeechCoordinator(
        { FullSpeechEnvironment.factory?.invoke(activity) ?: AndroidSpeechDriver(activity, AudioRuntime.handler) },
        nativeAccess = { val device = selected; device != null && freshAccess(device) },
    )
    private val status = UiStyle.text(TextView(activity).apply { id = R.id.full_speech_status; isSaveEnabled = false }, 14f, Palette.MUTED)
    private var selectionReady = false
    private var selectionDepth = 0
    private var headsetAdapter: ArrayAdapter<String>? = null
    private val selector = object : Spinner(activity) {
        override fun setSelection(position: Int) {
            if (!selectionReady) { super.setSelection(position); return }
            changeSelection(position) { super.setSelection(it) }
        }
        override fun setSelection(position: Int, animate: Boolean) {
            if (!selectionReady) { super.setSelection(position, animate); return }
            changeSelection(position) {
                // AbsSpinner may skip the two-arg write when position equals its old layout position.
                super.setSelection(it)
                super.setSelection(it, animate)
            }
        }
        override fun performClick(): Boolean =
            if (FullSpeechConfirmation.blocksUserActions(activity)) false else super.performClick()
    }.apply { id = R.id.full_speech_headsets; isSaveEnabled = false }
    private val read = button(R.id.full_speech_read, activity.getString(R.string.full_speech_read)) { consent() }
    private val stop = button(R.id.full_speech_stop, activity.getString(R.string.full_speech_stop)) { cancel() }
    private val refreshDevices = button(R.id.full_speech_refresh, activity.getString(R.string.full_speech_refresh)) { reloadHeadsets() }
    private val permission = button(R.id.full_speech_bluetooth, activity.getString(R.string.full_speech_bluetooth_permission)) {
        clear()
        activity.requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 4901)
    }
    private val refresh = object : Runnable {
        override fun run() {
            if (!resumed) return
            val accessible = unlocked() && additionalAccess()
            val device = selected
            accessGranted = accessible && device != null && permitted(device)
            if (!accessible || (device != null && !accessGranted)) clear()
            render()
            handler.postDelayed(this, 100)
        }
    }
    init {
        layout.addView(UiStyle.text(TextView(activity).apply { text = activity.getString(R.string.full_speech_heading) }, 18f))
        layout.addView(selector)
        fun row(first: View, second: View) = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(first, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(second, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        layout.addView(row(refreshDevices, permission))
        layout.addView(row(read, stop))
        layout.addView(status)
        selector.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) { syncOutputSelection() }
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) { syncOutputSelection() }
        }
        selectionReady = true
        reloadHeadsets()
        render()
    }
    private fun changeSelection(position: Int, platform: (Int) -> Unit) {
        check(Looper.myLooper() == Looper.getMainLooper())
        val normalized = if (position in 0..devices.size) position else 0
        selectionDepth++
        try { platform(normalized) } finally { selectionDepth-- }
        if (selectionDepth == 0) syncOutputSelection()
    }
    private fun syncOutputSelection() {
        if (!selectionReady || selectionDepth != 0) return
        check(Looper.myLooper() == Looper.getMainLooper())
        // Callback positions may precede an adapter replacement or normalization.
        val position = selector.selectedItemPosition
        val consistent = selector.adapter === headsetAdapter && headsetAdapter?.count == devices.size + 1
        select(if (consistent && position in 1..devices.size) devices[position - 1] else null)
    }
    fun offer(generation: Any, text: String?) {
        if (text == null) { clear(); return }
        val previous = source
        if (previous != null && previous.generation === generation && previous.text == text) return
        clear()
        if (FullSpeechPolicy.prepare(text) is FullSpeechPreparation.Ready) source = Offer(generation, text)
        render()
    }
    internal fun offerMemory(binding: ServiceMemoryReadBinding, selection: ServiceMemorySelection, text: String) {
        check(Looper.myLooper() === Looper.getMainLooper())
        clear()
        if (FullSpeechPolicy.prepare(text) is FullSpeechPreparation.Ready)
            source = Offer(binding, text, binding, selection)
        render()
    }
    internal fun startMemoryRead(consent: ServiceMemoryReadConsent, commit: FullSpeechCommitHook,
        cleanup: FullSpeechCleanupObserver, mode: ServiceVoiceOutputModeBinding): com.samantha.core.FullSpeechSession? {
        check(Looper.myLooper() === Looper.getMainLooper())
        val own = consent as? MemoryConsent ?: return null
        if (memoryConsent !== own || own.controls !== this || own.consumed || source !== own.offer ||
            own.offer.memory == null || own.offer.selection == null || selected != own.device ||
            own.device.id != mode.selection.output.id || !freshAuthorized(own.offer, own.device)) return null
        own.consumed = true; memoryConsent = null
        return coordinator.start(own.offer.text, own.device.id, { authorized(own.offer, own.device) }, commit, cleanup, mode)
    }
    fun clear() {
        trace(FullSpeechConsentEvent.CLEAR)
        val previous = source
        source = null
        memoryConsent = null
        cancel()
        if (!confirmation.visible) previous?.memory?.dismissed()
    }
    fun onResume() {
        resumed = true; focused = activity.hasWindowFocus()
        accessGranted = selected?.let(::freshAccess) == true
        reloadHeadsets(); handler.removeCallbacks(refresh); handler.post(refresh)
    }
    fun onPause() {
        trace(FullSpeechConsentEvent.PAUSE)
        resumed = false; focused = false; accessGranted = false; handler.removeCallbacks(refresh); clear()
    }
    fun onFocusChanged(value: Boolean) {
        focused = value
        trace(FullSpeechConsentEvent.FOCUS)
        if (!value) clear()
        render()
    }
    private fun select(device: FullSpeechHeadset?) {
        if (selected != device) {
            trace(FullSpeechConsentEvent.SELECT)
            cancel(); selected = device
            accessGranted = device?.let(::freshAccess) == true
        }
        render()
    }
    internal fun reloadHeadsets() {
        val previous = selected
        try {
            devices = FullSpeechEnvironment.headsets(activity)
            headsetCatalogUnavailable = false
            val adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item,
                listOf(activity.getString(R.string.full_speech_choose_headset)) + devices.map { it.label })
            headsetAdapter = adapter
            selector.adapter = adapter
            val index = devices.indexOfFirst { it == previous } + 1
            selector.setSelection(index)
        } catch (_: RuntimeException) {
            headsetCatalogUnavailable = true
            devices = emptyList()
            val adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item,
                listOf(activity.getString(R.string.full_speech_choose_headset)))
            headsetAdapter = adapter
            selector.adapter = adapter
            selector.setSelection(0)
            select(null)
            status.text = activity.getString(R.string.full_speech_headsets_unavailable)
        }
    }
    private fun consent() {
        val offer = source ?: return
        val device = selected ?: return
        focused = activity.hasWindowFocus()
        trace(FullSpeechConsentEvent.OPEN, offer, device)
        if (!freshAuthorized(offer, device) || AudioRuntime.isBusy()) {
            trace(FullSpeechConsentEvent.OPEN_REJECT, offer, device)
            return
        }
        confirmation.show(confirm = {
            trace(FullSpeechConsentEvent.POSITIVE, offer, device, positive = true)
            focused = activity.hasWindowFocus()
            val accepted = freshAuthorized(offer, device)
            confirmation.close()
            if (accepted) {
                val binding = offer.memory
                if (binding == null) {
                    val started = coordinator.start(offer.text, device.id) { authorized(offer, device) }
                    trace(FullSpeechConsentEvent.START_RETURN, offer, device, startAccepted = started != null)
                } else {
                    val consent = MemoryConsent(this, offer, device)
                    memoryConsent = consent
                    binding.confirmed(consent)
                }
            } else trace(FullSpeechConsentEvent.REJECTED, offer, device)
            render()
        }, cancel = {
            confirmation.close()
            if (!confirmation.visible && source === offer) offer.memory?.dismissed()
            render()
        })
        render()
    }
    private fun trace(
        event: FullSpeechConsentEvent, expected: Offer? = null, device: FullSpeechHeadset? = null,
        positive: Boolean? = null, startAccepted: Boolean? = null,
    ) {
        if (Looper.myLooper() != Looper.getMainLooper()) return
        val observer = FullSpeechEnvironment.consentObserver ?: return
        val observation = FullSpeechConsentTrace(event, resumed, focused, confirmation.visible, source != null,
            expected?.let { source === it }, device?.let { selected == it }, accessGranted, positive, startAccepted)
        try { observer(observation) } catch (_: Throwable) { /* Observation cannot change control flow. */ }
    }
    /** Cached boundary guard: identities/flags only, no Android service call. */
    private fun authorized(offer: Offer, device: FullSpeechHeadset): Boolean = resumed && focused &&
        accessGranted && source === offer && selected == device && !InferenceRuntime.isBusy() &&
        !InferenceRuntime.isQuarantined() && !AudioRuntime.ownership.snapshot.quarantined && cachedSourceAllowed()
    private fun cachedSourceAllowed(): Boolean = try { cachedSourceAccess() } catch (_: RuntimeException) { false }
    private fun freshAccess(device: FullSpeechHeadset) = unlocked() && permitted(device) && additionalAccess()
    private fun freshAuthorized(offer: Offer, device: FullSpeechHeadset): Boolean {
        accessGranted = freshAccess(device)
        if (!authorized(offer, device)) return false
        val available = try { FullSpeechEnvironment.headsets(activity).any { it == device } }
            catch (_: RuntimeException) { false }
        accessGranted = freshAccess(device)
        if (!available) trace(FullSpeechConsentEvent.HEADSET_UNAVAILABLE, offer, device)
        return available && authorized(offer, device)
    }
    private fun permitted(device: FullSpeechHeadset) = !device.bluetooth ||
        FullSpeechEnvironment.permission(activity, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    private fun unlocked() = FullSpeechEnvironment.unlocked(activity)
    private fun cancel() {
        confirmation.close()
        coordinator.currentToken?.let(coordinator::cancel)
    }
    private fun render() {
        val state = coordinator.snapshot
        val error = state?.error
        val busy = state?.phase in setOf(SpeechPhase.INITIALIZING, SpeechPhase.CONNECTING, SpeechPhase.SPEAKING, SpeechPhase.STOPPING)
        val device = selected
        read.isEnabled = source != null && resumed && focused && !confirmation.visible && device != null && permitted(device) && !busy &&
            !AudioRuntime.isBusy() && !InferenceRuntime.isBusy() && !InferenceRuntime.isQuarantined() &&
            !AudioRuntime.ownership.snapshot.quarantined
        stop.isEnabled = busy
        permission.visibility = if (FullSpeechEnvironment.permission(activity, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) View.VISIBLE else View.GONE
        status.text = when {
            AudioRuntime.ownership.snapshot.quarantined -> activity.getString(R.string.full_speech_cleanup_error)
            error != null -> errorText(error)
            busy -> activity.getString(R.string.full_speech_progress, (state?.chunkIndex ?: 0) + 1, state?.chunkCount ?: 0)
            headsetCatalogUnavailable -> activity.getString(R.string.full_speech_headsets_unavailable)
            device == null -> activity.getString(R.string.full_speech_headset_missing)
            !permitted(device) -> activity.getString(R.string.full_speech_bluetooth_required)
            source == null -> activity.getString(R.string.full_speech_source_missing)
            state?.phase == SpeechPhase.COMPLETED -> activity.getString(R.string.full_speech_completed)
            state?.phase == SpeechPhase.CANCELLED -> activity.getString(R.string.full_speech_cancelled)
            else -> activity.getString(R.string.full_speech_ready)
        }
    }
    private fun errorText(error: FullSpeechError): String = when (error) {
        FullSpeechError.INVALID_TEXT -> activity.getString(R.string.full_speech_invalid_text)
        FullSpeechError.TEXT_LIMIT -> activity.getString(R.string.full_speech_text_limit)
        FullSpeechError.VOICE_UNAVAILABLE -> activity.getString(R.string.full_speech_voice_missing)
        FullSpeechError.ROUTE_REJECTED -> activity.getString(R.string.full_speech_route_rejected)
        FullSpeechError.ROUTE_LOST -> activity.getString(R.string.full_speech_route_lost)
        FullSpeechError.FOCUS_LOST -> activity.getString(R.string.full_speech_focus_lost)
        FullSpeechError.ACCESS_LOST -> activity.getString(R.string.full_speech_access_lost)
        FullSpeechError.INIT_TIMEOUT, FullSpeechError.ROUTE_TIMEOUT,
        FullSpeechError.CHUNK_TIMEOUT, FullSpeechError.TOTAL_TIMEOUT -> activity.getString(R.string.full_speech_timeout)
        FullSpeechError.ENGINE_LIMIT -> activity.getString(R.string.full_speech_engine_limit)
        FullSpeechError.INIT_ERROR, FullSpeechError.ENGINE_ERROR -> activity.getString(R.string.full_speech_engine_error)
        FullSpeechError.CLEANUP_ERROR -> activity.getString(R.string.full_speech_cleanup_error)
    }
    private fun button(viewId: Int, label: String, action: () -> Unit) = Button(activity).apply {
        id = viewId; text = label; isSaveEnabled = false; isAllCaps = false
        setOnClickListener { if (!FullSpeechConfirmation.blocksUserActions(activity)) action() }; UiStyle.button(this)
    }
}
