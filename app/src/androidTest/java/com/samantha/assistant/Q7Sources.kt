package com.samantha.assistant

import android.app.Instrumentation
import com.samantha.core.WebSearchController as Core
import com.samantha.core.WebSearchResult
import java.util.concurrent.atomic.AtomicReference

/** One frozen real Results snapshot, retaining original ordinal gaps with inert placeholders. */
internal class Q7Sources(private val instrumentation: Instrumentation, private val fixture: Q7Protocol.Fixture, private val remaining: () -> Long) {
    // Construction acquires no coordinator/session: execute owns this holder before prepare.
    private var coordinator: WebSearchCoordinator? = null
    private var session: WebSearchCoordinator.Session? = null
    private var selected: List<Pair<Int, WebSearchResult>> = emptyList()
    private val store = object : WebSearchCredentialStore {
        override fun status(): CredentialResult<CredentialStatus> = CredentialResult.Success(CredentialStatus(true, 0))
        override fun replace(value: CharArray): CredentialResult<CredentialStatus> = error("No Q7 mutation")
        override fun delete(): CredentialResult<CredentialStatus> = error("No Q7 mutation")
        override fun readForRevision(expectedRevision: Long, use: (CharArray) -> Core.Outcome): Core.Outcome = error("Unused Q7 synthetic port")
    }
    private lateinit var results: Core.State.Results
    lateinit var access: SummaryAccess
        private set
    fun prepare(query: String) {
        check(coordinator == null && session == null)
        val itemList = (1..fixture.sources.maxOf { it.ordinal }).map { ordinal ->
            val source = fixture.sources.singleOrNull { it.ordinal == ordinal }
            checkNotNull(WebSearchResult.validate(source?.title ?: "Не выбран", "https://example.com/q7/${fixture.id}/$ordinal", source?.excerpt))
        }
        selected = fixture.sources.map { it.ordinal to itemList[it.ordinal - 1] }
        val currentCoordinator = main {
            WebSearchCoordinator(store, SearchTransport { request, _, _, gate ->
                check(gate.allowed(request)); Core.Outcome.Success(itemList, 0)
            }).also { coordinator = it }
        }
        val currentSession = main { currentCoordinator.attach {}.also { session = it } }
        waitUntil { main { !currentCoordinator.state().busy } }
        main { currentCoordinator.edit(currentSession, query); currentCoordinator.review(currentSession); currentCoordinator.confirm(currentSession) }
        waitUntil { main { !currentCoordinator.state().busy && currentCoordinator.state().state is Core.State.Results } }
        main {
            results = currentCoordinator.state().state as Core.State.Results
            check(results.items.size == itemList.size && results.items.indices.all { results.items[it] === itemList[it] })
            selected.forEach { (_, item) -> check(currentCoordinator.sourceUri(currentSession, item) == item.url) }
            val lease = checkNotNull(currentCoordinator.registerSourceAuthority(currentSession, selected.first().second) { if (::access.isInitialized) access.revoke() })
            access = SummaryAccess.issueForBinding(lease)
            check(current())
        }
    }
    fun current(): Boolean {
        val currentCoordinator = coordinator ?: return false
        val currentSession = session ?: return false
        return ::access.isInitialized && access.allowed() && currentCoordinator.state().state === results &&
            selected.all { (ordinal, item) -> results.items[ordinal - 1] === item && currentCoordinator.sourceUri(currentSession, item) == item.url }
    }
    fun detach() {
        var primary: Throwable? = null
        fun cleanup(action: () -> Unit) {
            try { action() } catch (failure: Throwable) {
                val previous = primary
                if (previous == null) primary = failure else if (previous !== failure) previous.addSuppressed(failure)
            }
        }
        cleanup { main { if (::access.isInitialized) access.revoke() } }
        val currentCoordinator = coordinator
        val currentSession = session
        if (currentCoordinator != null) {
            cleanup { main { if (currentSession != null) currentCoordinator.detach(currentSession) } }
            cleanup { waitUntil { main { !currentCoordinator.state().busy } } }
            // A throwing attach may not return its handle. Never claim confirmed cleanup then.
            cleanup { check(currentSession != null) }
        }
        primary?.let { throw it }
    }
    private fun waitUntil(condition: () -> Boolean) {
        while (!condition()) { check(remaining() > 0) { "Q7 outer budget exhausted" }; Thread.sleep(20) }
    }
    private fun <T> main(action: () -> T): T {
        val result = AtomicReference<T>(); val failure = AtomicReference<Throwable>()
        instrumentation.runOnMainSync { try { result.set(action()) } catch (caught: Throwable) { failure.set(caught) } }
        failure.get()?.let { throw it }; return result.get()
    }
}
