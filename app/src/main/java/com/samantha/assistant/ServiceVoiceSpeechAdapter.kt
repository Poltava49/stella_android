package com.samantha.assistant

import android.os.Handler
import android.os.Looper
import com.samantha.core.FullSpeechSession
import com.samantha.core.RouteSelection
import com.samantha.core.RouteSelectionAuthority
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Same selected route authority, same actual FullSpeechCoordinator; construction performs no work. */
internal fun createServiceVoiceSpeechAdapter(
    coordinator: FullSpeechCoordinator,
    commit: ServiceVoiceEffectCommitGate,
    observer: ServiceVoicePhaseObserver,
    selections: RouteSelectionAuthority,
): ServiceVoiceSpeechAdapter = BoundServiceVoiceSpeechAdapter(coordinator, commit, observer, selections)

private class BoundServiceVoiceSpeechAdapter(
    private val coordinator: FullSpeechCoordinator,
    private val commit: ServiceVoiceEffectCommitGate,
    private val observer: ServiceVoicePhaseObserver,
    private val selections: RouteSelectionAuthority,
) : ServiceVoiceSpeechAdapter {
    private class Record(
        val registration: ServiceVoiceRegistration,
        val selection: RouteSelection,
        text: String,
        payload: (() -> String?)?,
        val permit: ServiceVoiceEffectPermit?,
    ) {
        val live = AtomicBoolean(true)
        var text: String? = text
        var payload: (() -> String?)? = payload
        var session: FullSpeechSession? = null
        var returned = false
        var pending: FullSpeechSession? = null
        var notified = false
        var taken = false
        var recoveredCleanup: FullSpeechCleanupResult? = null
        var committed = false
    }
    private class ModeBinding(private val record: Record) : ServiceVoiceOutputModeBinding {
        override val registration: ServiceVoiceRegistration get() = record.registration
        override val selection: RouteSelection get() = record.selection
    }
    private class OutputReceipt(
        override val session: FullSpeechSession,
        override val cleanup: FullSpeechCleanupResult,
    ) : ServiceVoiceOutputResult
    private val lock = Any()
    private val records = IdentityHashMap<ServiceVoiceRegistration, Record>()
    private val main = Handler(Looper.getMainLooper())

    override fun prompt(registration: ServiceVoiceRegistration, prompt: ServiceVoicePrompt, selection: RouteSelection) {
        val text = when (prompt) {
            ServiceVoicePrompt.ASK_PREVIEW -> "Чтобы прослушать запрос, скажите: повтори запрос."
            ServiceVoicePrompt.ASK_SEND -> "Чтобы выполнить поиск, скажите: отправить поиск."
            ServiceVoicePrompt.ASK_SPEAK -> "Результат готов. Озвучить?"
            ServiceVoicePrompt.NEUTRAL_ERROR -> "Не удалось завершить действие. Саманта остановлена."
        }
        check(text.length <= 256)
        enqueue(registration, selection, text, null, null)
    }
    override fun preview(registration: ServiceVoiceRegistration, query: ServiceVoiceQuery,
        permit: ServiceVoiceEffectPermit, selection: RouteSelection) {
        val text = query.readText() ?: return observer.interrupted(registration, ServiceVoiceStop.ADMISSION)
        if (!validPayload(text, query.utf8Length, query.utf8Sha256))
            return observer.interrupted(registration, ServiceVoiceStop.ADMISSION)
        enqueue(registration, selection, text, query::readText, permit)
    }
    override fun result(registration: ServiceVoiceRegistration, result: ServiceVoiceResult,
        permit: ServiceVoiceEffectPermit, selection: RouteSelection) {
        val text = result.readText() ?: return observer.interrupted(registration, ServiceVoiceStop.ADMISSION)
        if (!validPayload(text, result.utf8Length, result.utf8Sha256))
            return observer.interrupted(registration, ServiceVoiceStop.ADMISSION)
        enqueue(registration, selection, text, result::readText, permit)
    }
    private fun validPayload(text: String, length: Int, digest: String): Boolean {
        if (text.isBlank() || text.length > 2048) return false
        val bytes = try {
            val buffer = Charsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(text))
            ByteArray(buffer.remaining()).also { buffer.get(it) }
        } catch (_: RuntimeException) { return false }
        catch (_: java.nio.charset.CharacterCodingException) { return false }
        return try {
            bytes.size == length && MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) } == digest
        } finally { bytes.fill(0) }
    }
    private fun enqueue(registration: ServiceVoiceRegistration, selection: RouteSelection, text: String,
        payload: (() -> String?)?, permit: ServiceVoiceEffectPermit?) {
        val record = Record(registration, selection, text, payload, permit)
        val added = synchronized(lock) {
            if (records.containsKey(registration)) false
            else { records[registration] = record; true }
        }
        if (!added) return // Duplicate cannot replace a live or retained cleanup association.
        if (!main.post { begin(record) }) {
            record.live.set(false)
            observer.interrupted(registration, ServiceVoiceStop.ADMISSION)
        }
    }
    private fun authorized(record: Record): Boolean {
        if (!record.live.get() || !selections.isCurrent(record.selection)) return false
        val text = record.text ?: return false
        val payload = record.payload
        return payload == null || payload() == text
    }
    private fun begin(record: Record) {
        if (!authorized(record)) {
            record.live.set(false)
            observer.interrupted(record.registration, ServiceVoiceStop.ADMISSION)
            return
        }
        val text = checkNotNull(record.text)
        var session: FullSpeechSession? = null
        try {
            session = coordinator.start(text, record.selection.output.id, { authorized(record) },
                object : FullSpeechCommitHook {
                    override fun beforeSpeak(session: FullSpeechSession, chunk: String, utteranceId: String): Boolean {
                        // FullSpeech's private Work wrapper already checked the exact ordered plan/chunk/id.
                        if (synchronized(lock) { record.session !== session || !record.returned }) return false
                        if (!authorized(record)) return false
                        if (!record.committed) {
                            val permit = record.permit
                            if (permit != null && !commit.consumeSpeech(record.registration, text, permit)) return false
                            record.committed = true
                        }
                        return true
                    }
                }, FullSpeechCleanupObserver { actual -> cleanupArrived(record, actual) }, ModeBinding(record))
        } catch (failure: Throwable) {
            record.live.set(false)
            throw failure
        } finally {
            val pending = synchronized(lock) {
                record.returned = true
                record.session = session
                record.pending.also { record.pending = null }
            }
            if (pending != null) cleanupArrived(record, pending)
        }
        if (session == null) {
            record.live.set(false)
            observer.interrupted(record.registration, ServiceVoiceStop.ADMISSION)
        } else if (!record.live.get()) coordinator.cancel(session.token)
    }
    private fun cleanupArrived(record: Record, session: FullSpeechSession) {
        // A start that threw can still have produced an actual addressed cleanup. The
        // private owner reader, never this callback's argument alone, validates that case.
        val recover = synchronized(lock) { record.returned && record.session == null && !record.notified }
        if (recover) {
            val actual = coordinator.takeCleanupResult(session) ?: return
            synchronized(lock) {
                if (record.session == null) { record.session = session; record.recoveredCleanup = actual }
            }
        }
        val notify = synchronized(lock) {
            if (records[record.registration] !== record || record.notified) false
            else if (!record.returned) {
                if (record.pending == null) record.pending = session
                false
            } else if (record.session === session) { record.notified = true; true }
            else false
        }
        if (!notify) return
        record.live.set(false)
        record.text = null
        record.payload = null
        observer.outputSettled(record.registration)
    }
    override fun readMode(registration: ServiceVoiceRegistration): ServiceVoiceOutputModeObservation? {
        val read = synchronized(lock) {
            val record = records[registration] ?: return@synchronized null
            if (!record.live.get() || !record.returned || record.notified || record.taken) return@synchronized null
            val session = record.session ?: return@synchronized null
            Pair(record, session)
        } ?: return null
        val (record, session) = read
        if (!selections.isCurrent(record.selection)) return null
        val observed = coordinator.readServiceMode(session) ?: return null
        return synchronized(lock) {
            if (records[registration] !== record || record.session !== session || !record.live.get() ||
                !record.returned || record.notified || record.taken || observed.registration !== registration ||
                observed.selection !== record.selection || observed.session !== session ||
                !selections.isCurrent(record.selection)) null else observed
        }
    }
    override fun takeCleanup(registration: ServiceVoiceRegistration): ServiceVoiceOutputResult? {
        val read = synchronized(lock) {
            val record = records[registration] ?: return@synchronized null
            if (!record.notified || record.taken) return@synchronized null
            val session = record.session ?: return@synchronized null
            Triple(record, session, record.recoveredCleanup)
        } ?: return null
        val (record, session, recovered) = read
        val cleanup = recovered ?: coordinator.takeCleanupResult(session) ?: return null
        val result = OutputReceipt(session, cleanup)
        return synchronized(lock) {
            // The owner read occurs outside our lock. Only this atomic recheck may issue
            // the result, including when several readers observed the same recovered receipt.
            if (records[registration] !== record || record.session !== session || record.taken ||
                record.recoveredCleanup !== recovered) return@synchronized null
            record.taken = true
            record.recoveredCleanup = null
            record.text = null
            record.payload = null
            if (cleanup.known) records.remove(registration)
            result
        }
    }
    override fun stop(registration: ServiceVoiceRegistration) {
        val record = synchronized(lock) { records[registration] } ?: return
        record.live.set(false) // Revoke before any queued main/worker call.
        val session = synchronized(lock) { record.session }
        if (session != null) coordinator.cancel(session.token)
    }
}
