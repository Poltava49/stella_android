package com.samantha.assistant

import android.app.Instrumentation
import com.samantha.core.WebSearchController as Core
import com.samantha.core.WebSearchResult
import java.util.concurrent.atomic.AtomicReference

/** One frozen real Results snapshot, retaining original ordinal gaps with inert placeholders. */
internal class Q7Sources(private val instrumentation: Instrumentation, fixture: Q7Protocol.Fixture, private val remaining: () -> Long) {
    private val itemList = (1..fixture.sources.maxOf { it.ordinal }).map { ordinal ->
        val source = fixture.sources.singleOrNull { it.ordinal == ordinal }
        checkNotNull(WebSearchResult.validate(source?.title ?: "Не выбран", "https://example.com/q7/${fixture.id}/$ordinal", source?.excerpt))
    }
    private val store = object : WebSearchCredentialStore {
        override fun status(): CredentialResult<CredentialStatus> = CredentialResult.Success(CredentialStatus(true, 0))
        override fun replace(value: CharArray): CredentialResult<CredentialStatus> = error("No Q7 mutation")
        override fun delete(): CredentialResult<CredentialStatus> = error("No Q7 mutation")
        override fun readForRevision(expectedRevision: Long, use: (CharArray) -> Core.Outcome): Core.Outcome = error("Unused Q7 synthetic port")
    }
    private val coordinator = main { WebSearchCoordinator(store, SearchTransport { request, _, _, gate ->
        check(gate.allowed(request)); Core.Outcome.Success(itemList, 0)
    }) }
    private val session = main { coordinator.attach {} }
    private val selected = fixture.sources.map { it.ordinal to itemList[it.ordinal - 1] }
    private lateinit var results: Core.State.Results
    lateinit var access: SummaryAccess
        private set
    fun prepare(query: String) {
        waitUntil { main { !coordinator.state().busy } }
        main { coordinator.edit(session, query); coordinator.review(session); coordinator.confirm(session) }
        waitUntil { main { !coordinator.state().busy && coordinator.state().state is Core.State.Results } }
        main {
            results = coordinator.state().state as Core.State.Results
            check(results.items.size == itemList.size && results.items.indices.all { results.items[it] === itemList[it] })
            selected.forEach { (_, item) -> check(coordinator.sourceUri(session, item) == item.url) }
            val lease = checkNotNull(coordinator.registerSourceAuthority(session, selected.first().second) { if (::access.isInitialized) access.revoke() })
            access = SummaryAccess.issueForBinding(lease)
            check(current())
        }
    }
    fun current(): Boolean = access.allowed() && coordinator.state().state === results &&
        selected.all { (ordinal, item) -> results.items[ordinal - 1] === item && coordinator.sourceUri(session, item) == item.url }
    fun detach() { main { if (::access.isInitialized) access.revoke(); coordinator.detach(session) }; waitUntil { main { !coordinator.state().busy } } }
    private fun waitUntil(condition: () -> Boolean) {
        while (!condition()) { check(remaining() > 0) { "Q7 outer budget exhausted" }; Thread.sleep(20) }
    }
    private fun <T> main(action: () -> T): T {
        val result = AtomicReference<T>(); val failure = AtomicReference<Throwable>()
        instrumentation.runOnMainSync { try { result.set(action()) } catch (caught: Throwable) { failure.set(caught) } }
        failure.get()?.let { throw it }; return result.get()
    }
}
