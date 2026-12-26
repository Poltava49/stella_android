package com.samantha.assistant

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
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
    @Volatile var factory: ((Activity) -> SpeechDriver)? = null
    @Volatile var headsetReader: ((Activity) -> List<FullSpeechHeadset>)? = null
    @Volatile var permissionReader: ((Activity, String) -> Int)? = null
    fun permission(activity: Activity, name: String): Int = try {
        permissionReader?.invoke(activity, name) ?: activity.checkSelfPermission(name)
    } catch (_: RuntimeException) { PackageManager.PERMISSION_DENIED }
    fun headsets(activity: Activity): List<FullSpeechHeadset> = headsetReader?.invoke(activity) ?: run {
        activity.getSystemService(AudioManager::class.java).availableCommunicationDevices.filter {
            it.isSink && it.type in setOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET)
        }.map { FullSpeechHeadset(it.id, it.productName.toString(), it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET) }
    }
}

/** Main-thread source cache; audio authorization never reads Views or mutable result buffers. */
internal class FullSpeechControls(private val activity: Activity, layout: LinearLayout, private val sourceKind: String, private val additionalAccess: () -> Boolean = { true }) {
    private class Offer(val generation: Any, val text: String)
    @Volatile private var source: Offer? = null
    @Volatile private var selected: FullSpeechHeadset? = null
    @Volatile private var resumed = false
    @Volatile private var focused = false
    @Volatile private var ownDialog = false
    @Volatile private var accessGranted = false
    private var dialog: AlertDialog? = null
    private var devices: List<FullSpeechHeadset> = emptyList()
    private val handler = Handler(Looper.getMainLooper())
    internal val coordinator = FullSpeechCoordinator(
        { FullSpeechEnvironment.factory?.invoke(activity) ?: AndroidSpeechDriver(activity, AudioRuntime.handler) },
        nativeAccess = { val device = selected; device != null && freshAccess(device) },
    )
    private val status = UiStyle.text(TextView(activity).apply { id = R.id.full_speech_status; isSaveEnabled = false }, 14f, Palette.MUTED)
    private val selector = Spinner(activity).apply { id = R.id.full_speech_headsets; isSaveEnabled = false }
    private val read = button(R.id.full_speech_read, "Прочитать") { consent() }
    private val stop = button(R.id.full_speech_stop, "Остановить") { cancel() }
    private val refreshDevices = button(R.id.full_speech_refresh, "Обновить наушники") { reloadHeadsets() }
    private val permission = button(R.id.full_speech_bluetooth, "Разрешить Bluetooth") {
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
        layout.addView(UiStyle.text(TextView(activity).apply { text = "Чтение в наушниках" }, 18f))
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
            override fun onNothingSelected(parent: AdapterView<*>?) { select(null) }
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) { select(devices.getOrNull(position - 1)) }
        }
        reloadHeadsets()
        render()
    }
    fun offer(generation: Any, text: String?) {
        if (text == null) { clear(); return }
        val previous = source
        if (previous != null && previous.generation === generation && previous.text == text) return
        clear()
        if (FullSpeechPolicy.prepare(text) is FullSpeechPreparation.Ready) source = Offer(generation, text)
        render()
    }
    fun clear() {
        source = null
        dialog?.dismiss(); dialog = null; ownDialog = false
        cancel()
    }
    fun onResume() {
        resumed = true; focused = activity.hasWindowFocus()
        accessGranted = selected?.let(::freshAccess) == true
        reloadHeadsets(); handler.removeCallbacks(refresh); handler.post(refresh)
    }
    fun onPause() {
        resumed = false; focused = false; accessGranted = false; handler.removeCallbacks(refresh); clear()
    }
    fun onFocusChanged(value: Boolean) {
        focused = value
        if (!value && !ownDialog) clear()
    }
    private fun select(device: FullSpeechHeadset?) {
        if (selected != device) {
            dialog?.dismiss(); dialog = null; ownDialog = false
            cancel(); selected = device
            accessGranted = device?.let(::freshAccess) == true
        }
        render()
    }
    internal fun reloadHeadsets() {
        val previous = selected
        try {
            devices = FullSpeechEnvironment.headsets(activity)
            selector.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Выберите наушники") + devices.map { it.label })
            val index = devices.indexOfFirst { it == previous } + 1
            selector.setSelection(index)
            select(devices.getOrNull(index - 1))
        } catch (_: RuntimeException) {
            devices = emptyList(); select(null)
            status.text = "Наушники недоступны. Проверьте подключение и разрешение Bluetooth."
        }
    }
    private fun consent() {
        val offer = source ?: return
        val device = selected ?: return
        focused = activity.hasWindowFocus()
        if (!freshAuthorized(offer, device) || AudioRuntime.isBusy()) return
        ownDialog = true
        var positive = false
        val prompt = AlertDialog.Builder(activity)
            .setTitle("Прочитать выбранный текст?")
            .setMessage("Установленный системный движок озвучивания получит выбранный текст. Локальный голос не изолирует движок от сети. Физический вывод звука не подтверждён: при смене маршрута звук может попасть в динамик.")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Прочитать") { _, _ -> positive = true }
            .create()
        dialog = prompt
        prompt.setOnDismissListener {
            dialog = null; ownDialog = false
            if (positive) handler.post {
                focused = activity.hasWindowFocus()
                if (freshAuthorized(offer, device)) coordinator.start(offer.text, device.id) { authorized(offer, device) }
                render()
            }
        }
        prompt.show()
    }
    /** Main watchdog guard: cached identities/flags only, no Android service call. */
    private fun authorized(offer: Offer, device: FullSpeechHeadset): Boolean = resumed && focused &&
        accessGranted && source === offer && selected == device && !InferenceRuntime.isBusy() &&
        !InferenceRuntime.isQuarantined() && !AudioRuntime.ownership.snapshot.quarantined
    private fun freshAccess(device: FullSpeechHeadset) = unlocked() && permitted(device) && additionalAccess()
    private fun freshAuthorized(offer: Offer, device: FullSpeechHeadset): Boolean {
        accessGranted = freshAccess(device)
        if (!authorized(offer, device)) return false
        val available = try { FullSpeechEnvironment.headsets(activity).any { it == device } }
            catch (_: RuntimeException) { false }
        accessGranted = freshAccess(device)
        return available && authorized(offer, device)
    }
    private fun permitted(device: FullSpeechHeadset) = !device.bluetooth ||
        FullSpeechEnvironment.permission(activity, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    private fun unlocked() = !activity.getSystemService(KeyguardManager::class.java).isDeviceLocked
    private fun cancel() { coordinator.currentToken?.let(coordinator::cancel) }
    private fun render() {
        val state = coordinator.snapshot
        val busy = state?.phase in setOf(SpeechPhase.INITIALIZING, SpeechPhase.CONNECTING, SpeechPhase.SPEAKING, SpeechPhase.STOPPING)
        val device = selected
        read.isEnabled = source != null && resumed && device != null && permitted(device) && !busy &&
            !AudioRuntime.isBusy() && !InferenceRuntime.isBusy() && !InferenceRuntime.isQuarantined() &&
            !AudioRuntime.ownership.snapshot.quarantined
        stop.isEnabled = busy
        permission.visibility = if (FullSpeechEnvironment.permission(activity, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) View.VISIBLE else View.GONE
        status.text = when {
            AudioRuntime.ownership.snapshot.quarantined -> "Ошибка очистки аудио. Перезапустите приложение."
            state?.error != null -> errorText(state.error)
            busy -> "Чтение: ${(state?.chunkIndex ?: 0) + 1} из ${state?.chunkCount ?: 0}."
            device == null -> "Подключите наушники и обновите список."
            !permitted(device) -> "Для выбранных Bluetooth-наушников нужно разрешение."
            source == null -> "Выберите заметку или дождитесь готового ответа."
            state?.phase == SpeechPhase.COMPLETED -> "Чтение завершено."
            state?.phase == SpeechPhase.CANCELLED -> "Чтение остановлено."
            else -> "Текст готов к чтению."
        }
    }
    private fun errorText(error: FullSpeechError): String = when (error) {
        FullSpeechError.INVALID_TEXT -> "Этот текст нельзя прочитать. Выберите другой текст."
        FullSpeechError.TEXT_LIMIT -> "Текст слишком большой для чтения."
        FullSpeechError.VOICE_UNAVAILABLE -> "Установите русский голос в настройках озвучивания Android."
        FullSpeechError.ROUTE_REJECTED -> "Не удалось подключить выбранные наушники. Обновите список."
        FullSpeechError.ROUTE_LOST -> "Подключение наушников потеряно. Проверьте гарнитуру."
        FullSpeechError.FOCUS_LOST -> "Чтение остановлено другим аудиоприложением."
        FullSpeechError.ACCESS_LOST -> "Чтение остановлено: экран или доступ изменён. Подтвердите чтение заново."
        FullSpeechError.INIT_TIMEOUT, FullSpeechError.ROUTE_TIMEOUT,
        FullSpeechError.CHUNK_TIMEOUT, FullSpeechError.TOTAL_TIMEOUT -> "Время чтения истекло. Попробуйте заново."
        FullSpeechError.ENGINE_LIMIT -> "Движок не поддерживает размер части текста. Выберите другой установленный русский голос."
        FullSpeechError.INIT_ERROR, FullSpeechError.ENGINE_ERROR -> "Движок не смог прочитать текст. Проверьте настройки озвучивания Android."
        FullSpeechError.CLEANUP_ERROR -> "Ошибка очистки аудио. Перезапустите приложение."
    }
    private fun button(viewId: Int, label: String, action: () -> Unit) = Button(activity).apply {
        id = viewId; text = label; isSaveEnabled = false; isAllCaps = false
        setOnClickListener { action() }; UiStyle.button(this)
    }
}
