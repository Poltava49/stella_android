package com.samantha.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.samantha.core.WebSearchController as Core
import com.samantha.core.WebSearchResult
import com.samantha.core.WebSearchUri
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal enum class SourceAuthorityFailure { REENTRANT_ACCESS, REVOCATION_FAILED }

internal class SourceAuthorityException(val reason: SourceAuthorityFailure) : IllegalStateException(reason.name) {
    override fun toString() = "SourceAuthorityException(${reason.name})"
}

/** Main owns policy; only observed termination of both IO owners releases the barrier. */
internal class WebSearchCoordinator internal constructor(
    private val store: WebSearchCredentialStore,
    private val transport: SearchTransport,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    class Session internal constructor(internal var listener: ((ViewState) -> Unit)?) {
        internal var owner: Core.Owner? = null
        override fun toString() = "WebSearchSession"
    }
    class ViewState(val state: Core.State, val busy: Boolean) {
        override fun toString() = "WebSearchViewState"
    }
    class SettingsStatus(val configured: Boolean, val revision: Long, val busy: Boolean, val error: Core.Code?) {
        override fun toString() = "WebSearchSettingsStatus"
    }
    class SourceAuthority private constructor() {
        private val active = AtomicBoolean(true)
        val isValid: Boolean get() = active.get()
        internal fun retire(key: Any) {
            check(key === authorityKey)
            active.set(false)
        }
        override fun toString() = "WebSearchSourceAuthority"
        companion object {
            internal fun issue(key: Any): SourceAuthority {
                check(key === authorityKey)
                return SourceAuthority()
            }
        }
    }
    private class SourceRegistration(
        val authority: SourceAuthority,
        val session: Session,
        val results: Core.State.Results,
        val item: WebSearchResult,
        val revision: Long,
        val onRevoked: () -> Unit,
    )
    private class Search(val effect: Core.Effect.Start) {
        val cancellation = SearchCancellation()
        val outcome = AtomicReference<Core.Outcome>()
        lateinit var thread: Thread
    }
    private class StoreWork(val action: () -> CredentialResult<CredentialStatus>, val secret: CharArray? = null, val mutation: Boolean = false) {
        val result = AtomicReference<CredentialResult<CredentialStatus>>()
        val reconciled = AtomicReference<CredentialStatus>()
        @Volatile var fatal = false
        lateinit var thread: Thread
    }
    private val handler = Handler(Looper.getMainLooper())
    private val core = Core(::policyNow)
    private var current: Session? = null
    private var search: Search? = null
    private var storeWork: StoreWork? = null
    private var pendingMutation: StoreWork? = null
    private var credential: CredentialStatus? = null
    private var storageError = false
    private var sticky = false
    private var pumpPosted = false
    private var lastPolicyNow: Long? = null
    private val sources = LinkedHashMap<SourceAuthority, SourceRegistration>()
    private var sweeping = false
    private var sweepFault = false
    private var sourceFault = false
    private var publishedFaultBusy: Boolean? = null
    private val statusObservers = LinkedHashSet<(SettingsStatus) -> Unit>()
    private fun main() = check(Looper.myLooper() === Looper.getMainLooper())
    private fun blocked() = sticky || core.snapshot.state === Core.State.RestartRequired
    private fun busy() = search != null || storeWork != null || pendingMutation != null
    /** Every public instance entry checks the sweep before even a stale/read-only path. */
    private fun entry(allowSourceFault: Boolean = false, secret: CharArray? = null) {
        main()
        if (sweeping) {
            sweepFault = true
            secret?.fill('\u0000')
            throw SourceAuthorityException(SourceAuthorityFailure.REENTRANT_ACCESS)
        }
        if (sourceFault && !allowSourceFault) {
            secret?.fill('\u0000')
            throw SourceAuthorityException(SourceAuthorityFailure.REVOCATION_FAILED)
        }
    }
    private fun policyNow(): Long {
        val value = try { clock() } catch (failure: Throwable) {
            // Core's clock failure is an invalidation, even for an otherwise idle Tick.
            revokeSources()
            throw failure
        }
        if (value < 0 || lastPolicyNow?.let { value < it } == true) revokeSources()
        else lastPolicyNow = value
        return value
    }
    private fun revokeSources() {
        if (sources.isEmpty()) return
        val retired = sources.values.toList()
        sources.clear()
        retired.forEach { it.authority.retire(authorityKey) }
        sweepFault = false
        sweeping = true
        try {
            retired.forEach { registration ->
                try { registration.onRevoked() } catch (_: Throwable) { sweepFault = true }
            }
        } finally { sweeping = false }
        if (sweepFault) {
            // Distinct from legacy sticky failures: only a failed new sweep sets this latch.
            sourceFault = true
            sticky = true
            pendingMutation?.secret?.fill('\u0000')
            pendingMutation = null
            search?.cancellation?.cancel()
            publish()
            schedulePump()
            throw SourceAuthorityException(SourceAuthorityFailure.REVOCATION_FAILED)
        }
    }
    private fun invalidatesSources(event: Core.Event): Boolean {
        if (sources.isEmpty()) return false
        val snapshot = core.snapshot
        return when (event) {
            is Core.Event.Attach, is Core.Event.Credentials -> true
            is Core.Event.Edit -> event.owner === snapshot.owner && snapshot.state is Core.State.Results
            is Core.Event.Cancel -> event.owner === snapshot.owner
            is Core.Event.Detach -> event.owner === snapshot.owner
            else -> false
        }
    }
    fun state(): ViewState {
        entry(allowSourceFault = true)
        val state = when {
            blocked() -> Core.State.RestartRequired
            storageError -> Core.State.Error(Core.Code.CredentialStorageError)
            else -> core.snapshot.state
        }
        return ViewState(state, busy())
    }
    fun settingsStatus(): SettingsStatus {
        entry(allowSourceFault = true)
        return SettingsStatus(credential?.configured == true, credential?.revision ?: 0, busy(),
            if (blocked()) Core.Code.RestartRequired else if (storageError) Core.Code.CredentialStorageError else null)
    }
    fun observeStatus(listener: (SettingsStatus) -> Unit): () -> Unit {
        entry(); statusObservers.add(listener); ensureStatus(); listener(settingsStatus())
        return { entry(allowSourceFault = true); statusObservers.remove(listener) }
    }
    fun attach(listener: (ViewState) -> Unit): Session {
        entry()
        // Revoke before old owner/listener mutation, including nonnullable attach failure.
        revokeSources()
        current?.let { detach(it) }
        val session = Session(listener); current = session
        credential?.let { apply(Core.Event.Attach(it.configured, it.revision)); session.owner = core.snapshot.owner }
        ensureStatus(); publish()
        return session
    }
    fun detach(session: Session) {
        entry(allowSourceFault = true)
        if (current !== session) { session.listener = null; session.owner = null; return }
        if (sourceFault) search?.cancellation?.cancel()
        else session.owner?.let { apply(Core.Event.Detach(it)) }
        session.owner = null; session.listener = null; current = null
        publish(); schedulePump()
    }
    private fun owner(session: Session): Core.Owner? =
        if (current === session && !blocked() && !storageError && storeWork == null && pendingMutation == null) session.owner else null
    fun edit(session: Session, value: String) { entry(); owner(session)?.let { apply(Core.Event.Edit(it, value)); publish() } }
    fun review(session: Session) { entry(); owner(session)?.let { apply(Core.Event.Review(it)); publish() } }
    fun confirm(session: Session) {
        entry()
        val token = (core.snapshot.state as? Core.State.Review)?.reviewToken ?: return
        owner(session)?.let { apply(Core.Event.Confirm(it, token)); publish() }
    }
    fun cancel(session: Session) {
        entry(allowSourceFault = true)
        if (current === session) {
            if (sourceFault) search?.cancellation?.cancel()
            else session.owner?.let { apply(Core.Event.Cancel(it)) }
            publish(); schedulePump()
        }
    }
    fun sourceUri(session: Session, item: WebSearchResult): String? {
        entry(allowSourceFault = true)
        if (sourceFault || owner(session) == null) return null
        val items = (core.snapshot.state as? Core.State.Results)?.items ?: return null
        if (items.none { it === item }) return null
        return WebSearchUri.validate(item.url)?.ascii?.takeIf { it == item.url }
    }
    fun registerSourceAuthority(session: Session, item: WebSearchResult, onRevoked: () -> Unit): SourceAuthority? {
        entry(allowSourceFault = true)
        if (sourceFault || busy() || owner(session) == null) return null
        val results = core.snapshot.state as? Core.State.Results ?: return null
        val revision = credential?.revision ?: return null
        if (core.snapshot.revision != revision || results.items.none { it === item } || sourceUri(session, item) == null) return null
        val authority = SourceAuthority.issue(authorityKey)
        sources[authority] = SourceRegistration(authority, session, results, item, revision, onRevoked)
        return authority
    }
    fun unregisterSourceAuthority(authority: SourceAuthority) {
        entry(allowSourceFault = true)
        // An unknown/foreign lease cannot invalidate its issuing coordinator's source.
        val registration = sources[authority] ?: return
        registration.authority.retire(authorityKey)
        sources.remove(authority)
    }
    fun replaceKey(value: CharArray): Boolean {
        entry(secret = value)
        if (value.size !in 1..512 || value.any { it.code !in 0x21..0x7e }) {
            value.fill('\u0000'); revokeSources(); storageError = true; publish(); return false
        }
        return mutate(StoreWork({ store.replace(value) }, value, true))
    }
    fun deleteKey(): Boolean { entry(); return mutate(StoreWork({ store.delete() }, mutation = true)) }
    private fun mutate(work: StoreWork): Boolean {
        if (blocked() || storeWork != null || pendingMutation != null || credential == null) {
            work.secret?.fill('\u0000'); return false
        }
        val status = checkNotNull(credential)
        try { revokeSources() } catch (failure: SourceAuthorityException) {
            work.secret?.fill('\u0000'); throw failure
        }
        apply(Core.Event.Credentials(status.configured, status.revision))
        pendingMutation = work
        advance(); publish(); return true
    }
    private fun ensureStatus() {
        if (credential == null && storeWork == null && search == null && !blocked()) startStore(StoreWork({ store.status() }))
    }
    private fun apply(event: Core.Event): Core.Transition {
        if (sourceFault) throw SourceAuthorityException(SourceAuthorityFailure.REVOCATION_FAILED)
        if (invalidatesSources(event)) revokeSources()
        val transition = try { core.step(event) } catch (failure: SourceAuthorityException) {
            throw failure
        } catch (_: Throwable) {
            revokeSources(); sticky = true; search?.cancellation?.cancel(); return core.step(Core.Event.Tick)
        }
        // Core contains RuntimeException from its clock; never hide a failed clock sweep.
        if (sourceFault) throw SourceAuthorityException(SourceAuthorityFailure.REVOCATION_FAILED)
        transition.effects.forEach { effect -> when (effect) {
            is Core.Effect.CancelWorker -> search?.takeIf { it.effect.request.generation == effect.generation }?.cancellation?.cancel()
            is Core.Effect.Start -> startSearch(effect)
        } }
        if (core.snapshot.state === Core.State.RestartRequired) {
            search?.cancellation?.cancel(); pendingMutation?.secret?.fill('\u0000'); pendingMutation = null
        }
        schedulePump()
        return transition
    }
    private fun startSearch(effect: Core.Effect.Start) {
        if (busy() || blocked()) { sticky = true; return }
        val work = Search(effect); search = work
        work.thread = Thread({
            try {
                work.cancellation.throwIfCancelled()
                if (clock() >= effect.deadlineElapsedMs) work.outcome.set(Core.Outcome.Failure(Core.Code.Timeout))
                else work.outcome.set(transport.execute(effect.request, effect.deadlineElapsedMs, work.cancellation,
                    DispatchGate { request -> recheck(work, request) }))
            } catch (_: SearchCancelled) { work.outcome.set(Core.Outcome.Cancelled)
            } catch (_: Exception) { work.outcome.set(Core.Outcome.Failure(Core.Code.NetworkError))
            } catch (_: Throwable) { work.outcome.set(null)
            } finally { work.cancellation.closeResources() }
        }, "samantha-web-search").apply { isDaemon = true }
        try { work.thread.start() } catch (_: Throwable) { sticky = true; work.cancellation.cancel() }
        schedulePump()
    }
    private fun recheck(work: Search, request: Core.Request): Boolean {
        if (Looper.myLooper() === Looper.getMainLooper() || work.cancellation.isCancelled) return false
        val done = CountDownLatch(1)
        val allowed = java.util.concurrent.atomic.AtomicBoolean()
        handler.post {
            try {
                if (search === work && !blocked() && !work.cancellation.isCancelled && pendingMutation == null)
                    allowed.set(apply(Core.Event.Recheck(request)).dispatchAllowed)
            } catch (_: SourceAuthorityException) {
                // A failed new sweep is terminal, never an exception escaping the Looper.
                publish(); schedulePump()
            } finally { done.countDown() }
        }
        return try {
            val remaining = (work.effect.deadlineElapsedMs - clock()).coerceIn(0, 20000)
            done.await(remaining, TimeUnit.MILLISECONDS) && allowed.get() && !work.cancellation.isCancelled
        } catch (_: InterruptedException) { Thread.currentThread().interrupt(); false }
    }
    private fun startStore(work: StoreWork) {
        check(search == null && storeWork == null)
        storeWork = work
        work.thread = Thread({
            try {
                val result = work.action()
                work.result.set(result)
                // A failed mutation may have committed; reconcile read-only, never repeat a write.
                if (result === CredentialResult.Failure && work.mutation) {
                    val status = store.status()
                    if (status is CredentialResult.Success) work.reconciled.set(status.value)
                }
            }
            catch (_: Exception) { work.result.set(CredentialResult.Failure) }
            catch (_: Throwable) { work.fatal = true }
            finally { work.secret?.fill('\u0000') }
        }, "samantha-web-credentials").apply { isDaemon = true }
        try { work.thread.start() } catch (_: Throwable) { work.secret?.fill('\u0000'); sticky = true }
        schedulePump()
    }
    private fun advance() {
        main()
        if (sourceFault) {
            // Observe the original owners' real exits; no new policy owner, IO, or retry.
            search?.let { work ->
                if (work.thread.state === Thread.State.TERMINATED && work.cancellation.cleanupTerminated) {
                    work.outcome.set(null); search = null
                }
            }
            storeWork?.let { work ->
                if (work.thread.state === Thread.State.TERMINATED) {
                    work.secret?.fill('\u0000'); work.result.set(null); work.reconciled.set(null); storeWork = null
                }
            }
            pendingMutation?.secret?.fill('\u0000'); pendingMutation = null
            schedulePump()
            return
        }
        search?.let { work ->
            if (work.thread.state === Thread.State.TERMINATED && work.cancellation.cleanupTerminated) {
                search = null
                val outcome = work.outcome.getAndSet(null)
                apply(Core.Event.Finished(work.effect.request.generation, work.effect.request.credentialRevision,
                    outcome ?: Core.Outcome.Cancelled, outcome != null && !work.cancellation.cleanupFailed))
            }
        }
        storeWork?.let { work ->
            if (work.thread.state === Thread.State.TERMINATED) {
                storeWork = null
                if (work.fatal) sticky = true
                when (val result = work.result.getAndSet(null)) {
                    is CredentialResult.Success -> {
                        credential = result.value; storageError = false
                        apply(Core.Event.Credentials(result.value.configured, result.value.revision))
                        current?.let { session ->
                            apply(Core.Event.Attach(result.value.configured, result.value.revision)); session.owner = core.snapshot.owner
                        }
                    }
                    else -> {
                        val reconciled = work.reconciled.getAndSet(null)
                        reconciled?.let { status ->
                            credential = status; apply(Core.Event.Credentials(status.configured, status.revision))
                        }
                        if (work.mutation && reconciled == null && !work.fatal) {
                            // Re-read failures do not authorize a second write from an old revision.
                            credential = null
                        }
                        storageError = true
                        current?.owner?.let { apply(Core.Event.Detach(it)) }; current?.owner = null
                    }
                }
            }
        }
        if (!blocked() && search == null && storeWork == null) pendingMutation?.let { pendingMutation = null; startStore(it) }
        if (blocked()) { pendingMutation?.secret?.fill('\u0000'); pendingMutation = null }
        schedulePump()
    }
    private val pump = object : Runnable {
        override fun run() {
            pumpPosted = false
            try {
                advance()
                if (!blocked()) apply(Core.Event.Tick)
            } catch (_: SourceAuthorityException) {
                // The sweep already retired sources and requested only scoped cleanup.
            }
            publish(); schedulePump()
        }
    }
    private fun schedulePump() {
        if (!pumpPosted && (search != null || storeWork != null || pendingMutation != null)) {
            pumpPosted = true; handler.postDelayed(pump, 50)
        }
    }
    private fun publish() {
        if (sourceFault) {
            val view = state()
            if (publishedFaultBusy == view.busy) return
            // Mark before delivery: a terminal listener may request scoped cleanup.
            publishedFaultBusy = view.busy
            val session = current
            val listener = session?.listener
            val observers = statusObservers.toList()
            val status = settingsStatus()
            if (listener != null) try { listener(view) } catch (_: Throwable) {
                if (session.listener === listener) session.listener = null
            }
            observers.forEach { observer ->
                try { observer(status) } catch (_: Throwable) { statusObservers.remove(observer) }
            }
            return
        }
        current?.listener?.invoke(state())
        val status = settingsStatus(); statusObservers.toList().forEach { it(status) }
    }
    companion object {
        private val authorityKey = Any()
        @Volatile private var instance: WebSearchCoordinator? = null
        fun get(context: Context): WebSearchCoordinator = instance ?: synchronized(this) {
            instance ?: run {
                val store = AndroidWebSearchCredentialStore(context.applicationContext)
                WebSearchCoordinator(store, BraveWebSearchAdapter(store)).also { instance = it }
            }
        }
    }
}
