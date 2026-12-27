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
import java.util.concurrent.atomic.AtomicReference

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
    private val core = Core(clock)
    private var current: Session? = null
    private var search: Search? = null
    private var storeWork: StoreWork? = null
    private var pendingMutation: StoreWork? = null
    private var credential: CredentialStatus? = null
    private var storageError = false
    private var sticky = false
    private var pumpPosted = false
    private val statusObservers = LinkedHashSet<(SettingsStatus) -> Unit>()
    private fun main() = check(Looper.myLooper() === Looper.getMainLooper())
    private fun blocked() = sticky || core.snapshot.state === Core.State.RestartRequired
    private fun busy() = search != null || storeWork != null || pendingMutation != null
    fun state(): ViewState {
        main()
        val state = when {
            blocked() -> Core.State.RestartRequired
            storageError -> Core.State.Error(Core.Code.CredentialStorageError)
            else -> core.snapshot.state
        }
        return ViewState(state, busy())
    }
    fun settingsStatus(): SettingsStatus {
        main()
        return SettingsStatus(credential?.configured == true, credential?.revision ?: 0, busy(),
            if (blocked()) Core.Code.RestartRequired else if (storageError) Core.Code.CredentialStorageError else null)
    }
    fun observeStatus(listener: (SettingsStatus) -> Unit): () -> Unit {
        main(); statusObservers.add(listener); ensureStatus(); listener(settingsStatus())
        return { main(); statusObservers.remove(listener) }
    }
    fun attach(listener: (ViewState) -> Unit): Session {
        main(); current?.let { detach(it) }
        val session = Session(listener); current = session
        credential?.let { apply(Core.Event.Attach(it.configured, it.revision)); session.owner = core.snapshot.owner }
        ensureStatus(); publish()
        return session
    }
    fun detach(session: Session) {
        main()
        if (current !== session) { session.listener = null; session.owner = null; return }
        session.owner?.let { apply(Core.Event.Detach(it)) }
        session.owner = null; session.listener = null; current = null
        publish()
    }
    private fun owner(session: Session): Core.Owner? =
        if (current === session && !blocked() && !storageError && storeWork == null && pendingMutation == null) session.owner else null
    fun edit(session: Session, value: String) { main(); owner(session)?.let { apply(Core.Event.Edit(it, value)); publish() } }
    fun review(session: Session) { main(); owner(session)?.let { apply(Core.Event.Review(it)); publish() } }
    fun confirm(session: Session) {
        main()
        val token = (core.snapshot.state as? Core.State.Review)?.reviewToken ?: return
        owner(session)?.let { apply(Core.Event.Confirm(it, token)); publish() }
    }
    fun cancel(session: Session) { main(); if (current === session) session.owner?.let { apply(Core.Event.Cancel(it)); publish() } }
    fun sourceUri(session: Session, item: WebSearchResult): String? {
        main()
        if (owner(session) == null) return null
        val items = (core.snapshot.state as? Core.State.Results)?.items ?: return null
        if (items.none { it === item }) return null
        return WebSearchUri.validate(item.url)?.ascii?.takeIf { it == item.url }
    }
    fun replaceKey(value: CharArray): Boolean {
        main()
        if (value.size !in 1..512 || value.any { it.code !in 0x21..0x7e }) { value.fill('\u0000'); storageError = true; publish(); return false }
        return mutate(StoreWork({ store.replace(value) }, value, true))
    }
    fun deleteKey(): Boolean { main(); return mutate(StoreWork({ store.delete() }, mutation = true)) }
    private fun mutate(work: StoreWork): Boolean {
        if (blocked() || storeWork != null || pendingMutation != null || credential == null) {
            work.secret?.fill('\u0000'); return false
        }
        val status = checkNotNull(credential)
        apply(Core.Event.Credentials(status.configured, status.revision))
        pendingMutation = work
        advance(); publish(); return true
    }
    private fun ensureStatus() {
        if (credential == null && storeWork == null && search == null && !blocked()) startStore(StoreWork({ store.status() }))
    }
    private fun apply(event: Core.Event): Core.Transition {
        val transition = try { core.step(event) } catch (_: Throwable) {
            sticky = true; search?.cancellation?.cancel(); return core.step(Core.Event.Tick)
        }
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
            pumpPosted = false; advance()
            if (!blocked()) apply(Core.Event.Tick)
            publish(); schedulePump()
        }
    }
    private fun schedulePump() {
        if (!pumpPosted && (search != null || storeWork != null || pendingMutation != null)) {
            pumpPosted = true; handler.postDelayed(pump, 50)
        }
    }
    private fun publish() {
        current?.listener?.invoke(state())
        val status = settingsStatus(); statusObservers.toList().forEach { it(status) }
    }
    companion object {
        @Volatile private var instance: WebSearchCoordinator? = null
        fun get(context: Context): WebSearchCoordinator = instance ?: synchronized(this) {
            instance ?: run {
                val store = AndroidWebSearchCredentialStore(context.applicationContext)
                WebSearchCoordinator(store, BraveWebSearchAdapter(store)).also { instance = it }
            }
        }
    }
}
