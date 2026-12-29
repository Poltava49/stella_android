package com.samantha.assistant

import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.samantha.core.WebSearchController as Core
import com.samantha.core.WebSearchResult
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WebSearchSourceAuthorityTest {
    private class Store : WebSearchCredentialStore {
        val events = ConcurrentLinkedQueue<String>()
        val writes = AtomicInteger()
        @Volatile var revision = 0L
        @Volatile var configured = true
        @Volatile var beforeWrite: () -> Unit = {}
        override fun status(): CredentialResult<CredentialStatus> {
            assertNotSame(Looper.getMainLooper(), Looper.myLooper())
            return CredentialResult.Success(CredentialStatus(configured, revision))
        }
        private fun write(available: Boolean): CredentialResult<CredentialStatus> {
            assertNotSame(Looper.getMainLooper(), Looper.myLooper())
            beforeWrite()
            events.add("store")
            writes.incrementAndGet()
            configured = available; revision++
            return CredentialResult.Success(CredentialStatus(configured, revision))
        }
        override fun replace(value: CharArray) = write(true)
        override fun delete() = write(false)
        override fun readForRevision(expectedRevision: Long, use: (CharArray) -> Core.Outcome): Core.Outcome =
            error("Unused synthetic port")
    }
    private class Fixture(
        val coordinator: WebSearchCoordinator,
        val session: WebSearchCoordinator.Session,
        val item: WebSearchResult,
        val store: Store,
        val now: AtomicLong,
        val listener: AtomicReference<(WebSearchCoordinator.ViewState) -> Unit>,
    ) {
        fun register(callback: () -> Unit = {}): WebSearchCoordinator.SourceAuthority = webMain {
            checkNotNull(coordinator.registerSourceAuthority(session, item, callback))
        }
        fun close() {
            webMain { coordinator.detach(session) }
            webEventually { webMain { !coordinator.state().busy } }
        }
    }
    private fun results(): Fixture {
        val store = Store()
        val now = AtomicLong(1000)
        val item = checkNotNull(WebSearchResult.validate("Синтетический источник", "https://example.com/source", "Синтетический фрагмент"))
        val listener = AtomicReference<(WebSearchCoordinator.ViewState) -> Unit>({})
        val coordinator = webMain {
            WebSearchCoordinator(store, SearchTransport { request, _, _, gate ->
                assertTrue(gate.allowed(request))
                Core.Outcome.Success(listOf(item), 0)
            }, now::get)
        }
        val session = webMain { coordinator.attach { listener.get().invoke(it) } }
        webEventually { webMain { !coordinator.state().busy } }
        webMain { coordinator.edit(session, "Синтетический запрос"); coordinator.review(session); coordinator.confirm(session) }
        webEventually { webMain { !coordinator.state().busy && coordinator.state().state is Core.State.Results } }
        return Fixture(coordinator, session, item, store, now, listener)
    }
    private fun assertFault(reason: SourceAuthorityFailure, action: () -> Unit) {
        try { action(); fail("Expected typed source authority refusal") }
        catch (failure: SourceAuthorityException) {
            assertSame(reason, failure.reason)
            assertEquals(reason.name, failure.message)
            assertNull(failure.cause)
            assertTrue(failure.suppressed.isEmpty())
            assertEquals("SourceAuthorityException(${reason.name})", failure.toString())
        }
    }
    @Test fun allLeasesAreRetiredBeforeEveryCallbackAndBeforeAcceptedCredentialIo() {
        for (delete in listOf(false, true)) {
            val f = results(); val c = f.coordinator
            val leases = ArrayList<WebSearchCoordinator.SourceAuthority>()
            val cache = java.util.concurrent.atomic.AtomicBoolean(true)
            try {
                leases += f.register {
                    assertTrue(leases.all { !it.isValid })
                    assertEquals(0, f.store.writes.get())
                    cache.set(false); f.store.events.add("first")
                }
                leases += f.register {
                    assertTrue(leases.all { !it.isValid })
                    assertEquals(0, f.store.writes.get())
                    f.store.events.add("second")
                }
                f.store.beforeWrite = {
                    assertFalse(cache.get())
                    assertTrue(leases.all { !it.isValid })
                    assertEquals(setOf("first", "second"), f.store.events.toSet())
                }
                val secret = charArrayOf('t')
                webMain { assertTrue(if (delete) c.deleteKey() else c.replaceKey(secret)) }
                webEventually { webMain { !c.state().busy } }
                assertEquals(1, f.store.writes.get())
                assertEquals(listOf("first", "second", "store"), f.store.events.toList())
                if (!delete) assertTrue(secret.all { it == '\u0000' })
                assertTrue(leases.all { !it.isValid })
            } finally { f.close() }
        }
    }
    @Test fun exactIdentityReadOnlyIneligibleAndForeignUnregisterCannotRetireFreshAuthority() {
        val f = results(); val other = results(); val c = f.coordinator
        val callbacks = AtomicInteger(); val authority = f.register { callbacks.incrementAndGet() }
        val foreign = other.register()
        try {
            webMain {
                assertEquals("WebSearchSourceAuthority", authority.toString())
                val equal = checkNotNull(WebSearchResult.validate(f.item.title, f.item.url, f.item.description))
                assertNull(c.registerSourceAuthority(f.session, equal) {})
                assertNull(c.sourceUri(f.session, equal))
                assertEquals(f.item.url, c.sourceUri(f.session, f.item))
                c.state(); c.settingsStatus(); val unsubscribe = c.observeStatus {}; unsubscribe()
                c.review(f.session); c.confirm(f.session)
                c.unregisterSourceAuthority(foreign)
                assertTrue(authority.isValid); assertTrue(foreign.isValid)
                c.unregisterSourceAuthority(authority); c.unregisterSourceAuthority(authority)
                assertFalse(authority.isValid); assertTrue(foreign.isValid)
            }
            assertEquals(0, callbacks.get())
        } finally { f.close(); other.close() }
    }
    @Test fun acceptedEditCancelDetachAndNewAttachRevokeOnceWhileStaleOwnersDoNothing() {
        val operations: List<(WebSearchCoordinator, WebSearchCoordinator.Session) -> Unit> = listOf(
            { c, s -> c.edit(s, "Новый запрос") }, { c, s -> c.cancel(s) },
            { c, s -> c.detach(s) }, { c, _ -> val replacement = c.attach {}; c.detach(replacement) },
        )
        for (operation in operations) {
            val f = results(); val calls = AtomicInteger(); val lease = f.register { calls.incrementAndGet() }
            try {
                webMain { operation(f.coordinator, f.session) }
                assertFalse(lease.isValid); assertEquals(1, calls.get())
                webMain { f.coordinator.edit(f.session, "Старый"); f.coordinator.cancel(f.session) }
                assertEquals(1, calls.get())
            } finally { f.close() }
        }
    }
    @Test fun caughtReentryAtEveryInstanceEntryStillFailsOuterSweepAndWipesSecrets() {
        val attemptedSecret = charArrayOf('r')
        val entries: List<(Fixture, () -> Unit, WebSearchCoordinator.SourceAuthority) -> Unit> = listOf(
            { f, _, _ -> f.coordinator.state() },
            { f, _, _ -> f.coordinator.settingsStatus() },
            { f, _, _ -> f.coordinator.observeStatus {} },
            { _, unsubscribe, _ -> unsubscribe() },
            { f, _, _ -> f.coordinator.attach {} },
            { f, _, _ -> f.coordinator.detach(f.session) },
            { f, _, _ -> f.coordinator.edit(f.session, "Не применять") },
            { f, _, _ -> f.coordinator.review(f.session) },
            { f, _, _ -> f.coordinator.confirm(f.session) },
            { f, _, _ -> f.coordinator.cancel(f.session) },
            { f, _, _ -> f.coordinator.sourceUri(f.session, f.item) },
            { f, _, _ -> f.coordinator.replaceKey(attemptedSecret) },
            { f, _, _ -> f.coordinator.deleteKey() },
            { f, _, _ -> f.coordinator.registerSourceAuthority(f.session, f.item) {} },
            { f, _, authority -> f.coordinator.unregisterSourceAuthority(authority) },
        )
        for (entry in entries) {
            val f = results(); val c = f.coordinator
            val unsubscribe = webMain { c.observeStatus {} }
            val leases = ArrayList<WebSearchCoordinator.SourceAuthority>()
            val remaining = AtomicInteger()
            val callbackFailure = AtomicReference<Throwable>()
            val incoming = charArrayOf('s')
            try {
                leases += f.register {
                    try {
                        assertTrue(leases.all { !it.isValid })
                        assertFault(SourceAuthorityFailure.REENTRANT_ACCESS) { entry(f, unsubscribe, leases.first()) }
                    } catch (failure: Throwable) { callbackFailure.set(failure) }
                }
                leases += f.register { assertTrue(leases.all { !it.isValid }); remaining.incrementAndGet() }
                webMain { assertFault(SourceAuthorityFailure.REVOCATION_FAILED) { c.replaceKey(incoming) } }
                assertNull(callbackFailure.get())
                assertTrue(incoming.all { it == '\u0000' }); assertEquals(1, remaining.get())
                assertEquals(0, f.store.writes.get()); assertTrue(leases.all { !it.isValid })
                assertSame(Core.State.RestartRequired, webMain { c.state().state })
            } finally { webMain { unsubscribe() }; f.close() }
        }
        assertTrue(attemptedSecret.all { it == '\u0000' })
    }
    @Test fun throwingCallbackRejectsNonnullableAttachAndPostFaultMatrixPreservesOnlyStatusAndScopedCleanup() {
        val f = results(); val foreign = results(); val c = f.coordinator
        val unsubscribe = webMain { c.observeStatus {} }
        val lease = f.register { throw AssertionError("Synthetic private callback") }
        val foreignLease = foreign.register()
        try {
            webMain { assertFault(SourceAuthorityFailure.REVOCATION_FAILED) { c.attach { fail("No new owner") } } }
            assertFalse(lease.isValid)
            webMain {
                assertSame(Core.State.RestartRequired, c.state().state)
                val status = c.settingsStatus()
                assertSame(Core.Code.RestartRequired, status.error); assertEquals(0L, status.revision)
                assertTrue(status.configured); assertFalse(status.busy)
                for (action in listOf<() -> Unit>(
                    { c.observeStatus {} }, { c.attach {} }, { c.edit(f.session, "Не применять") },
                    { c.review(f.session) }, { c.confirm(f.session) }, { c.deleteKey() },
                )) assertFault(SourceAuthorityFailure.REVOCATION_FAILED, action)
                for (secret in listOf(charArrayOf('v'), charArrayOf('\n'))) {
                    assertFault(SourceAuthorityFailure.REVOCATION_FAILED) { c.replaceKey(secret) }
                    assertTrue(secret.all { it == '\u0000' })
                }
                assertNull(c.sourceUri(f.session, f.item))
                assertNull(c.registerSourceAuthority(f.session, f.item) { fail("No new authority") })
                c.unregisterSourceAuthority(lease); c.unregisterSourceAuthority(foreignLease)
                assertTrue(foreignLease.isValid)
                unsubscribe(); c.cancel(f.session); c.detach(f.session); c.cancel(f.session); c.detach(f.session)
                assertSame(Core.State.RestartRequired, c.state().state)
            }
            assertEquals(0, f.store.writes.get())
        } finally { f.close(); foreign.close() }
    }
    @Test fun terminalListenerFailuresAreContainedAndRemainingObserversGetOneRedactedTransition() {
        val f = results(); val c = f.coordinator
        val viewCalls = AtomicInteger(); val badCalls = AtomicInteger(); val goodCalls = AtomicInteger()
        f.listener.set { if (it.state === Core.State.RestartRequired) { viewCalls.incrementAndGet(); throw AssertionError("Synthetic private view") } }
        val bad = webMain { c.observeStatus { if (it.error == Core.Code.RestartRequired) { badCalls.incrementAndGet(); throw AssertionError("Synthetic private observer") } } }
        val good = webMain { c.observeStatus { if (it.error == Core.Code.RestartRequired) goodCalls.incrementAndGet() } }
        f.register { throw AssertionError("Synthetic private source") }
        try {
            webMain { assertFault(SourceAuthorityFailure.REVOCATION_FAILED) { c.deleteKey() }; c.cancel(f.session); c.detach(f.session) }
            assertEquals(1, viewCalls.get()); assertEquals(1, badCalls.get()); assertEquals(1, goodCalls.get())
            assertEquals(0, f.store.writes.get())
        } finally { webMain { bad(); good() }; f.close() }
    }
    @Test fun invalidKeyInvalidatesBeforeStorageErrorAndLegacyStickyKeepsItsOriginalEntryOutcomes() {
        val f = results(); val c = f.coordinator; val calls = AtomicInteger()
        val lease = f.register { calls.incrementAndGet() }
        try {
            val invalid = charArrayOf('\n')
            webMain { assertFalse(c.replaceKey(invalid)) }
            assertTrue(invalid.all { it == '\u0000' }); assertFalse(lease.isValid)
            assertEquals(1, calls.get()); assertEquals(0, f.store.writes.get())
            assertEquals(Core.Code.CredentialStorageError, webMain { c.settingsStatus().error })
        } finally { f.close() }
        val legacy = results(); val old = legacy.coordinator
        try {
            legacy.now.set(0)
            webMain { old.edit(legacy.session, "Изменённый запрос") }
            assertSame(Core.State.RestartRequired, webMain { old.state().state })
            webMain {
                val next = old.attach {}
                val unsubscribe = old.observeStatus {}
                val invalid = charArrayOf('\n')
                assertFalse(old.replaceKey(invalid)); assertTrue(invalid.all { it == '\u0000' })
                assertEquals(Core.Code.RestartRequired, old.settingsStatus().error)
                assertNull(old.registerSourceAuthority(next, legacy.item) {})
                unsubscribe(); old.detach(next)
            }
            assertEquals(0, legacy.store.writes.get())
        } finally { legacy.close() }
    }
}
