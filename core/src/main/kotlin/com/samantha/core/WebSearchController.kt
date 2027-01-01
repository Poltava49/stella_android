package com.samantha.core

import java.util.Collections

/** Caller-serialized policy; supplied lifecycle/cleanup facts are not platform capabilities. */
class WebSearchController(private val clock: () -> Long, private val inputResultLimit: Int) {
    constructor(clock: () -> Long) : this(clock, 20)

    init { require(inputResultLimit == 20 || inputResultLimit == 100) }
    class Owner internal constructor()
    class ReviewToken internal constructor()
    class Request internal constructor(val query: WebSearchQuery, val generation: Long, val credentialRevision: Long) {
        override fun toString() = "WebSearchRequest"
    }
    enum class Code { InvalidQuery, SetupRequired, CredentialStorageError, AuthenticationFailed, RateLimited, ProviderUnavailable, RequestRejected, RedirectRejected, NetworkError, TlsError, Timeout, ResponseLimit, InvalidResponse, BrowserUnavailable, Busy, RestartRequired }
    enum class EmptyReason { Empty, NoSafe }
    sealed class State {
        data class Draft(val query: WebSearchQuery?) : State()
        data class Review(val query: WebSearchQuery, val reviewToken: ReviewToken) : State()
        data class Searching(val generation: Long, val deadlineElapsedMs: Long) : State()
        data class Results(val items: List<WebSearchResult>, val skipped: Int) : State()
        data class EmptyResults(val reason: EmptyReason) : State()
        data class Error(val code: Code) : State()
        data object Cancelled : State()
        data class Stopping(val generation: Long, val cleanupDeadlineElapsedMs: Long) : State()
        data object RestartRequired : State()
        final override fun toString() = "WebSearchState"
    }
    sealed class Outcome {
        data class Success(val items: List<WebSearchResult>, val skipped: Int) : Outcome()
        data object Empty : Outcome()
        data object NoSafe : Outcome()
        data class Failure(val code: Code) : Outcome()
        data object Cancelled : Outcome()
        final override fun toString() = "WebSearchOutcome"
    }
    sealed class Event {
        data class Attach(val configured: Boolean, val revision: Long) : Event()
        data class Edit(val owner: Owner, val input: String) : Event()
        data class Review(val owner: Owner) : Event()
        data class Confirm(val owner: Owner, val reviewToken: ReviewToken) : Event()
        data class Cancel(val owner: Owner) : Event()
        data class Detach(val owner: Owner) : Event()
        data class Credentials(val configured: Boolean, val revision: Long) : Event()
        data class Finished(val generation: Long, val credentialRevision: Long, val outcome: Outcome, val cleanupKnown: Boolean) : Event()
        data class Recheck(val request: Request) : Event()
        data object Tick : Event()
        final override fun toString() = "WebSearchEvent"
    }
    sealed class Effect {
        data class Start(val request: Request, val deadlineElapsedMs: Long) : Effect()
        data class CancelWorker(val generation: Long) : Effect()
        final override fun toString() = "WebSearchEffect"
    }
    class Snapshot internal constructor(val state: State, val owner: Owner?, val configured: Boolean, val revision: Long) {
        override fun toString() = "WebSearchSnapshot"
    }
    class Transition internal constructor(val snapshot: Snapshot, val effects: List<Effect>, val dispatchAllowed: Boolean) {
        override fun toString() = "WebSearchTransition"
    }
    private var state: State = State.Draft(null)
    private var owner: Owner? = null
    private var configured = false
    private var revision = 0L
    private var initialized = false
    private var lastGeneration = 0L
    private var generation: Long? = null
    private var request: Request? = null
    private var lastNow: Long? = null
    private var cancelled = false
    private var timedOut = false
    private var replacedOwner = false
    val snapshot: Snapshot get() = Snapshot(state, owner, configured, revision)

    private fun <T> frozen(values: List<T>): List<T> = Collections.unmodifiableList(ArrayList(values))
    private fun transition(effects: List<Effect>, allowed: Boolean = false) = Transition(snapshot, frozen(effects), allowed)
    private fun cancelEffect(effects: MutableList<Effect>) {
        generation?.let { if (!cancelled) { effects.add(Effect.CancelWorker(it)); cancelled = true } }
    }
    private fun restart(effects: MutableList<Effect>) {
        request = null
        state = State.RestartRequired
        cancelEffect(effects)
    }
    private fun stop(now: Long, effects: MutableList<Effect>, timeout: Boolean = false) {
        request = null
        if (state is State.Stopping) return
        timedOut = timeout
        val active = generation
        if (active == null) { state = State.Cancelled; return }
        if (now > Long.MAX_VALUE - 5000) { restart(effects); return }
        state = State.Stopping(active, now + 5000)
        cancelEffect(effects)
    }
    private fun eligible(event: Event): Boolean = when (event) {
        is Event.Edit -> event.owner === owner && generation == null
        is Event.Review -> event.owner === owner && state is State.Draft && (state as State.Draft).query != null
        is Event.Confirm -> event.owner === owner && state is State.Review && event.reviewToken === (state as State.Review).reviewToken
        is Event.Cancel -> event.owner === owner
        is Event.Detach -> event.owner === owner
        is Event.Finished -> event.generation == generation
        is Event.Recheck -> event.request === request && state is State.Searching
        else -> true
    }
    private fun credentials(value: Boolean, number: Long, effects: MutableList<Effect>): Boolean {
        if (number < 0 || initialized && (number < revision || number == revision && value != configured)) {
            restart(effects); return false
        }
        configured = value; revision = number; initialized = true
        return true
    }
    private fun release() { generation = null; request = null; cancelled = false }
    private fun result(outcome: Outcome): State = when (outcome) {
        Outcome.Empty -> State.EmptyResults(EmptyReason.Empty)
        Outcome.NoSafe -> State.EmptyResults(EmptyReason.NoSafe)
        Outcome.Cancelled -> State.Cancelled
        is Outcome.Failure -> State.Error(if (outcome.code in transportCodes) outcome.code else Code.InvalidResponse)
        is Outcome.Success -> {
            val items = outcome.items
            if (items.size !in 1..5 || outcome.skipped !in 0..inputResultLimit || items.size + outcome.skipped > inputResultLimit ||
                items.map { it.url }.toSet().size != items.size || items.any { WebSearchResult.validate(it.title, it.url, it.description)?.url != it.url }) State.Error(Code.InvalidResponse)
            else State.Results(frozen(items), outcome.skipped)
        }
    }
    fun step(event: Event): Transition {
        val effects = mutableListOf<Effect>()
        if (state == State.RestartRequired || !eligible(event)) return transition(effects)
        val now = try { clock() } catch (failure: Throwable) {
            restart(effects)
            if (failure is Error) throw failure
            return transition(effects)
        }
        if (now < 0 || lastNow?.let { now < it } == true) { restart(effects); return transition(effects) }
        lastNow = now
        val before = state
        if (before is State.Stopping && now >= before.cleanupDeadlineElapsedMs) { restart(effects); return transition(effects) }
        if (before is State.Searching && now >= before.deadlineElapsedMs) {
            if (event is Event.Finished && event.cleanupKnown) {
                release(); state = State.Error(Code.Timeout); return transition(effects)
            }
            stop(now, effects, true)
            if (state == State.RestartRequired) return transition(effects)
        }
        var allowed = false
        when (event) {
            is Event.Attach -> {
                if (!credentials(event.configured, event.revision, effects)) return transition(effects)
                owner = Owner(); replacedOwner = generation != null
                if (generation != null) stop(now, effects) else state = State.Draft(null)
            }
            is Event.Credentials -> {
                if (!credentials(event.configured, event.revision, effects)) return transition(effects)
                if (generation != null) stop(now, effects) else state = State.Draft(null)
            }
            is Event.Edit -> { val query = WebSearchQuery.validate(event.input); state = if (query == null) State.Error(Code.InvalidQuery) else State.Draft(query) }
            is Event.Review -> {
                val query = (state as State.Draft).query!!
                state = if (configured) State.Review(query, ReviewToken()) else State.Error(Code.SetupRequired)
            }
            is Event.Confirm -> {
                if (lastGeneration == Long.MAX_VALUE || now > Long.MAX_VALUE - 20000) { restart(effects); return transition(effects) }
                val query = (state as State.Review).query
                val next = ++lastGeneration
                val created = Request(query, next, revision)
                generation = next; request = created; cancelled = false; timedOut = false; replacedOwner = false
                state = State.Searching(next, now + 20000)
                effects.add(Effect.Start(created, now + 20000))
            }
            is Event.Cancel -> stop(now, effects)
            is Event.Detach -> { stop(now, effects); owner = null }
            is Event.Recheck -> allowed = state is State.Searching && request === event.request && configured && event.request.credentialRevision == revision && owner != null
            is Event.Finished -> {
                if (!event.cleanupKnown) restart(effects)
                else {
                    state = if (state is State.Stopping) {
                        if (replacedOwner) State.Draft(null) else if (timedOut) State.Error(Code.Timeout) else State.Cancelled
                    } else if (owner == null || !configured || event.credentialRevision != revision || event.credentialRevision != request?.credentialRevision) State.Cancelled
                    else result(event.outcome)
                    release()
                }
            }
            Event.Tick -> Unit
        }
        return transition(effects, allowed)
    }
    private val transportCodes = setOf(Code.CredentialStorageError, Code.AuthenticationFailed, Code.RateLimited, Code.ProviderUnavailable, Code.RequestRejected, Code.RedirectRejected, Code.NetworkError, Code.TlsError, Code.Timeout, Code.ResponseLimit, Code.InvalidResponse)
}
