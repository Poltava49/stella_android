package com.samantha.assistant

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import com.samantha.core.RouteFamily
import com.samantha.core.RouteSelection
import com.samantha.core.RouteSelectionAuthority
import com.samantha.core.SummarySourceData
import com.samantha.core.WebSearchController as Core
import com.samantha.core.WebSearchQuery
import com.samantha.core.WebSearchResult
import com.samantha.core.WebSearchSummaryParseResult
import com.samantha.core.WebSearchSummaryPolicy
import com.samantha.core.WebSearchSummaryPreparation
import com.samantha.core.WebSummaryPrompt
import java.security.MessageDigest
import java.util.IdentityHashMap
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

/** Inert construction; the actual current owner grants every external effect separately. */
internal fun createServiceVoiceSearchAdapter(
    context: Context, web: WebSearchCoordinator, local: LocalLlmCoordinator,
    commit: ServiceVoiceEffectCommitGate, observer: ServiceVoicePhaseObserver,
    selections: RouteSelectionAuthority,
): ServiceVoiceSearchAdapter = ActualServiceVoiceSearchAdapter(context, web, local, commit, observer, selections)

private class ActualServiceVoiceSearchAdapter(
    private val context: Context,
    private val web: WebSearchCoordinator,
    private val local: LocalLlmCoordinator,
    private val commit: ServiceVoiceEffectCommitGate,
    private val observer: ServiceVoicePhaseObserver,
    private val selections: RouteSelectionAuthority,
) : ServiceVoiceSearchAdapter {
    private class Record(
        val registration: ServiceVoiceRegistration, val query: ServiceVoiceQuery,
        val selection: RouteSelection, val permit: ServiceVoiceEffectPermit,
        val text: String, val digest: String, val byteLength: Int, val revision: Long,
    ) {
        @Volatile var active = true
        @Volatile var settingsCurrent = true
        @Volatile var request: Core.Request? = null
        val dispatched = AtomicBoolean()
        var session: WebSearchCoordinator.Session? = null
        var stopStatus: (() -> Unit)? = null
        var io: WebSearchServiceResult? = null
        var handling = false
        var summaryStarting = false
        var summaryStarted = false
        var owner: Long? = null
        var ticket: SummaryTicket? = null
        var access: SummaryAccess? = null
        @Volatile var source: WebSearchCoordinator.SourceAuthority? = null
        var results: Core.State.Results? = null
        var items: List<WebSearchResult> = emptyList()
        var prompt: WebSummaryPrompt? = null
        val pending = ArrayList<Pair<SummaryTicket, SummaryEvent>>()
        var summaryDone = false
        var summaryKnown = true
        var ackPending = false
        var textResult: String? = null
        var ready = false
        var taken = false
        var stopped = false
        var firstFailure: Throwable? = null
        val failures = ArrayList<Throwable>()
        var finishedEvent: SummaryEvent.Finished? = null
    }
    private class ActualResult(private val record: Record, override val text: String?) : ServiceVoiceSearchResult {
        // Retains the exact IO result, summary ticket/event and original failure ledger privately.
        override val session: WebSearchCoordinator.Session get() = checkNotNull(record.io).session
        override val request: Core.Request get() = checkNotNull(record.io).request
        override val cleanup: ServiceVoiceIoSettlement get() =
            if (record.io?.io == ServiceVoiceIoSettlement.SETTLED && record.summaryDone &&
                record.summaryKnown && !record.ackPending) ServiceVoiceIoSettlement.SETTLED
            else ServiceVoiceIoSettlement.UNKNOWN
        override fun toString() = "ServiceVoiceSearchResult"
    }
    private val main = Handler(Looper.getMainLooper())
    private val records = IdentityHashMap<ServiceVoiceRegistration, Record>()
    @Volatile private var current: Record? = null
    private fun main() = check(Looper.myLooper() === Looper.getMainLooper())

    override fun start(registration: ServiceVoiceRegistration, query: ServiceVoiceQuery,
        selection: RouteSelection, permit: ServiceVoiceEffectPermit) {
        main()
        check(current == null && !records.containsKey(registration)) { "Search already retained" }
        val text = checkNotNull(query.readText()) { "Search payload retired" }
        check(WebSearchQuery.validate(text)?.value == text) { "Invalid search payload" }
        check(queryMatches(query, text, query.utf8Sha256, query.utf8Length)) { "Search bytes differ" }
        val status = web.settingsStatus()
        check(status.configured && !status.busy && status.error == null) { "Search is unavailable" }
        val record = Record(registration, query, selection, permit, text, query.utf8Sha256,
            query.utf8Length, status.revision)
        check(routeCurrent(record) && !RuntimeAdmission.isQuarantined()) { "Search route unavailable" }
        records[registration] = record
        current = record // Pending association precedes attach's synchronous callback.
        try {
            record.stopStatus = web.observeStatus { fresh ->
                record.settingsCurrent = fresh.configured && fresh.revision == record.revision && fresh.error == null
                if (record.session != null) onWeb(record)
            }
            record.session = web.attach { onWeb(record) }
            if (!fresh(record)) throw CancellationException("Search association retired")
            val session = checkNotNull(record.session)
            web.edit(session, text)
            web.review(session)
            check(web.confirmService(session, SearchCommitHook { request ->
                if (!fresh(record) || request.query.value != record.text ||
                    request.credentialRevision != record.revision ||
                    !record.dispatched.compareAndSet(false, true)) false
                else {
                    record.request = request
                    // Transport worker, AFTER original blocking recheck and credential read.
                    // No posted hop or platform read follows the consuming call here.
                    commit.consumeSearch(record.registration, request, record.permit)
                }
            })) { "Search not admitted" }
            onWeb(record)
        } catch (failure: Throwable) { fail(record, failure, notify = false) }
    }
    private fun queryMatches(query: ServiceVoiceQuery, text: String, digest: String, length: Int): Boolean {
        if (query.readText() != text || query.utf8Sha256 != digest || query.utf8Length != length) return false
        val bytes = text.toByteArray(Charsets.UTF_8)
        return try {
            bytes.size == length && MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) } == digest
        } finally { bytes.fill(0) }
    }
    private fun routeCurrent(record: Record): Boolean {
        if (!selections.isCurrent(record.selection)) return false
        val audio = context.getSystemService(AudioManager::class.java) ?: return false
        fun family(device: AudioDeviceInfo): RouteFamily = when (device.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> RouteFamily.SCO
            AudioDeviceInfo.TYPE_BLE_HEADSET -> RouteFamily.BLE_HEADSET
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> RouteFamily.WIRED_HEADSET
            AudioDeviceInfo.TYPE_USB_HEADSET -> RouteFamily.USB_HEADSET
            else -> RouteFamily.OTHER
        }
        val inputs = audio.getDevices(AudioManager.GET_DEVICES_INPUTS)
        val outputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return inputs.count { it.isSource && it.id == record.selection.input.id && family(it) == record.selection.input.family } == 1 &&
            outputs.count { it.isSink && it.id == record.selection.output.id && family(it) == record.selection.output.family } == 1 &&
            selections.isCurrent(record.selection)
    }
    private fun fresh(record: Record): Boolean = try {
        current === record && record.active && record.settingsCurrent && !RuntimeAdmission.isQuarantined() &&
            queryMatches(record.query, record.text, record.digest, record.byteLength) && routeCurrent(record) &&
            (record.source?.isValid != false)
    } catch (failure: RuntimeException) { remember(record, failure); false }

    private fun onWeb(record: Record) {
        main()
        val session = record.session ?: return
        if (record.handling || record.ready) return
        record.handling = true
        try {
            if (record.io == null) {
                val actual = web.takeServiceResult(session) ?: return
                if (actual.session !== session || actual.request.query.value != record.text ||
                    actual.request.credentialRevision != record.revision ||
                    record.request?.let { it !== actual.request } == true) {
                    stop(record.registration)
                    observer.interrupted(record.registration, ServiceVoiceStop.ADMISSION)
                    return
                }
                record.request = actual.request
                record.io = actual
                if (actual.io != ServiceVoiceIoSettlement.SETTLED) {
                    stop(record.registration)
                    observer.interrupted(record.registration, ServiceVoiceStop.ADMISSION)
                    return
                }
            }
            val actual = checkNotNull(record.io)
            if (!record.summaryStarted && !record.summaryDone) {
                val results = actual.state as? Core.State.Results
                if (!fresh(record) || results == null) {
                    record.summaryDone = true // This branch never acquired a summary owner.
                    settle(record)
                    return
                }
                startSummary(record, results)
            }
        } catch (failure: Throwable) { fail(record, failure, notify = true) }
        finally { record.handling = false }
    }
    private fun startSummary(record: Record, results: Core.State.Results) {
        val session = checkNotNull(record.session)
        val selected = results.items.take(3)
        check(selected.isNotEmpty() && selected.all { web.sourceUri(session, it) == it.url })
        check((web.state().state as? Core.State.Results) === results && fresh(record))
        val query = checkNotNull(WebSearchQuery.validate(record.text))
        val preparation = WebSearchSummaryPolicy.prepare(query, selected.mapIndexed { index, item ->
            SummarySourceData(index + 1, item.title, item.description)
        })
        if (preparation is WebSearchSummaryPreparation.Rejected) {
            // A frozen policy rejection has acquired no summary owner or native work.
            record.summaryDone = true
            settle(record)
            return
        }
        val prepared = preparation as WebSearchSummaryPreparation.Prepared
        record.results = results
        record.items = selected.toList()
        record.prompt = prepared.prompt
        record.source = checkNotNull(web.registerSourceAuthority(session, selected.first()) {
            // No reentry into WebSearchCoordinator during its source sweep.
            record.active = false
            record.access?.revoke()
            check(main.post {
                attemptAll(record, listOf(
                    { stop(record.registration) },
                    { observer.interrupted(record.registration, ServiceVoiceStop.ADMISSION) },
                ))
            }) { "Source cleanup delivery refused" }
        })
        record.access = SummaryAccess.issueForBinding(checkNotNull(record.source)) { fresh(record) }
        record.owner = local.subscribe { _, _ -> Unit } // Status is not cleanup/result proof.
        record.summaryStarting = true
        record.summaryStarted = true
        val admission = try {
            local.summarize(checkNotNull(record.owner), prepared.prompt, checkNotNull(record.access),
                { ticket, event ->
                    if (record.summaryStarting) record.pending.add(ticket to event)
                    else summaryEvent(record, ticket, event)
                })
        } finally { record.summaryStarting = false }
        when (admission) {
            is SummaryAdmission.Accepted -> {
                record.ticket = admission.ticket
                val queued = record.pending.toList()
                record.pending.clear()
                queued.forEach { (ticket, event) -> summaryEvent(record, ticket, event) }
            }
            is SummaryAdmission.Rejected -> {
                check(record.pending.isEmpty()) { "Rejected summary issued an event" }
                record.summaryDone = true // No accepted ticket/native summary operation exists.
                record.textResult = null
                releaseSummaryOwner(record)
                settle(record)
            }
        }
    }
    private fun summaryEvent(record: Record, ticket: SummaryTicket, event: SummaryEvent) {
        main()
        if (record.ticket !== ticket || record.summaryDone || record.ackPending) return
        when (event) {
            SummaryEvent.WithdrawalRequested -> record.textResult = null // Not settlement.
            is SummaryEvent.Finished -> {
                record.finishedEvent = event
                record.summaryKnown = event.terminal !== SummaryTerminal.CleanupUnknown
                val terminal = event.terminal
                record.textResult = if (terminal is SummaryTerminal.Generated && fresh(record)) {
                    render(record, WebSearchSummaryPolicy.parseFinal(checkNotNull(record.prompt), terminal.finalText))
                } else null
                record.ackPending = true
                // Finished is INSIDE guarded summary delivery. Next main turn follows its
                // synchronous finally/ACK; no observer is invoked before that boundary.
                if (!main.post {
                    record.ackPending = false
                    record.summaryDone = true
                    try { releaseSummaryOwner(record) }
                    catch (failure: Throwable) { record.summaryKnown = false; fail(record, failure, notify = true) }
                    if (!record.summaryKnown) observer.interrupted(record.registration, ServiceVoiceStop.ADMISSION)
                    settle(record)
                }) {
                    record.summaryKnown = false
                    record.textResult = null
                    observer.interrupted(record.registration, ServiceVoiceStop.ADMISSION)
                }
            }
        }
    }
    private fun render(record: Record, result: WebSearchSummaryParseResult): String? {
        val text = when (result) {
            // Same fixed abstention as frozen92 UI, never a fallback for an error.
            WebSearchSummaryParseResult.Insufficient -> "Недостаточно данных в найденных фрагментах"
            is WebSearchSummaryParseResult.Ready -> result.claims.joinToString("\n") { claim ->
                claim.text + " Источники: " + claim.sources.joinToString(", ") { ordinal ->
                    record.items[ordinal - 1].title
                }
            }
            is WebSearchSummaryParseResult.Rejected -> return null
        }
        return text.takeIf { it.isNotEmpty() && it.length <= 2048 }
    }
    private fun releaseSummaryOwner(record: Record) {
        record.owner?.let { owner -> local.unsubscribe(owner); record.owner = null }
    }
    private fun settle(record: Record) {
        if (record.ready || record.io?.io != ServiceVoiceIoSettlement.SETTLED ||
            !record.summaryDone || !record.summaryKnown || record.ackPending) return
        record.ready = true
        observer.searchSettled(record.registration)
    }
    override fun takeOutcome(registration: ServiceVoiceRegistration): ServiceVoiceSearchResult? {
        main()
        val record = records[registration] ?: return null
        if (!record.ready || record.taken || record.ackPending || !record.summaryKnown) return null
        val actual = record.io ?: return null
        if (actual.io != ServiceVoiceIoSettlement.SETTLED || actual.session !== record.session ||
            actual.request !== record.request) return null
        val session = checkNotNull(record.session)
        val sourcesCurrent = record.results?.let { results ->
            web.state().state === results && record.items.all { web.sourceUri(session, it) == it.url }
        } ?: false
        val text = record.textResult?.takeIf { sourcesCurrent && fresh(record) }
        val result = ActualResult(record, text)
        record.taken = true
        record.textResult = null
        // The one-use take returns the real view before callback-capable cleanup can throw.
        if (record.stopped && !main.post { retireIfTaken(record) }) record.summaryKnown = false
        return result
    }
    override fun stop(registration: ServiceVoiceRegistration) {
        main()
        val record = records[registration] ?: return
        record.active = false // Revoke before any callback-capable cleanup leaf.
        record.textResult = null
        record.access?.revoke()
        if (record.stopped) { retireIfTaken(record); return }
        record.stopped = true
        attemptAll(record, listOf(
            { record.owner?.let { owner ->
                val ticket = record.ticket
                if (ticket != null) local.cancelSummary(owner, ticket)
                else if (record.summaryStarted) local.unsubscribe(owner)
            }; Unit },
            { record.source?.let { source -> web.unregisterSourceAuthority(source) }; Unit },
            { record.session?.let { session -> web.cancel(session) }; Unit },
            { retireIfTaken(record) },
        ))
    }
    private fun retireIfTaken(record: Record) {
        if (!record.stopped || !record.ready || !record.taken) return
        attemptAll(record, listOf(
            { releaseSummaryOwner(record) },
            { record.session?.let { session -> web.detach(session) }; Unit },
            { record.stopStatus?.invoke(); record.stopStatus = null },
        ))
        records.remove(record.registration)
        if (current === record) current = null
    }
    private fun attemptAll(record: Record, actions: List<() -> Unit>) {
        var first: Throwable? = null
        actions.forEach { action ->
            try { action() } catch (failure: Throwable) {
                remember(record, failure)
                record.summaryKnown = false
                if (first == null || failure is Error && first !is Error) first = failure
            }
        }
        first?.let { throw it }
    }
    private fun fail(record: Record, failure: Throwable, notify: Boolean): Nothing {
        remember(record, failure)
        var primary = failure
        val cleanup = arrayListOf<() -> Unit>({ stop(record.registration) })
        if (notify) cleanup.add { observer.interrupted(record.registration, ServiceVoiceStop.ADMISSION) }
        cleanup.forEach { action ->
            try { action() } catch (other: Throwable) {
                remember(record, other)
                if (primary !is Error && other is Error) primary = other
            }
        }
        throw primary
    }
    private fun remember(record: Record, failure: Throwable) {
        synchronized(record.failures) {
            if (record.failures.none { it === failure }) record.failures.add(failure)
            val original = record.firstFailure
            if (original == null) record.firstFailure = failure
            else if (original !== failure) try { original.addSuppressed(failure) } catch (_: Throwable) { }
        }
    }
}
