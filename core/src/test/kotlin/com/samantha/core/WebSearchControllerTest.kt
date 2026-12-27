package com.samantha.core

import org.junit.Assert.*
import org.junit.Test
import com.samantha.core.WebSearchController.*

class WebSearchControllerTest {
    private class Fixture {
        var now = 1000L
        var reads = 0
        var failure: Throwable? = null
        val c = WebSearchController { reads++; failure?.let { throw it }; now }
        fun attach(configured: Boolean = true, revision: Long = 0): Owner = c.step(Event.Attach(configured, revision)).snapshot.owner!!
        fun start(owner: Owner = attach()): Request {
            c.step(Event.Edit(owner, "  Саманта  поиск  "))
            val review = c.step(Event.Review(owner)).snapshot.state as State.Review
            return (c.step(Event.Confirm(owner, review.reviewToken)).effects.single() as Effect.Start).request
        }
        fun done(r: Request, outcome: Outcome = Outcome.Empty, known: Boolean = true) = c.step(Event.Finished(r.generation, r.credentialRevision, outcome, known))
    }
    private fun item(path: String = "a") = WebSearchResult.validate("title", "https://example.com/$path", null)!!

    @Test fun case001QueryAndNoAutomaticStart() {
        val f = Fixture(); assertEquals(0, f.reads); assertNull(f.c.snapshot.owner)
        val o = f.attach()
        for (invalid in listOf("", "a".repeat(257), "a\tb", "\uD800")) assertEquals(Code.InvalidQuery, (f.c.step(Event.Edit(o, invalid)).snapshot.state as State.Error).code)
        assertEquals("a  b", (f.c.step(Event.Edit(o, "\u00A0a  b\u00A0")).snapshot.state as State.Draft).query?.value)
    }
    @Test fun case002BootstrapAndRevisions() {
        for (n in listOf(Long.MIN_VALUE, -1)) {
            for (event in listOf(Event.Attach(true,n), Event.Credentials(true,n))) assertEquals(State.RestartRequired, WebSearchController { 0 }.step(event).snapshot.state)
        }
        for (n in listOf(0L, Long.MAX_VALUE)) assertNotNull(Fixture().attach(true,n))
        val f = Fixture(); f.attach(); f.c.step(Event.Credentials(true,1)); assertEquals(1L,f.c.snapshot.revision)
        assertEquals(State.RestartRequired,f.c.step(Event.Credentials(false,1)).snapshot.state)
        val g = Fixture(); val o = g.attach(false); g.c.step(Event.Edit(o,"a")); assertEquals(Code.SetupRequired,(g.c.step(Event.Review(o)).snapshot.state as State.Error).code)
    }
    @Test fun case003ConsentSingleUse() {
        val f=Fixture(); val o=f.attach(); f.c.step(Event.Edit(o,"a")); val t=(f.c.step(Event.Review(o)).snapshot.state as State.Review).reviewToken
        assertEquals(1,f.c.step(Event.Confirm(o,t)).effects.size); assertTrue(f.c.step(Event.Confirm(o,t)).effects.isEmpty())
    }
    @Test fun case004BusyAndForeignOwnersAreInert() {
        val f=Fixture(); val o=f.attach(); val r=f.start(o); val reads=f.reads; f.now=21000
        assertTrue(f.c.step(Event.Edit(o,"b")).effects.isEmpty()); assertEquals(reads,f.reads)
        assertTrue(f.c.step(Event.Cancel(Fixture().attach())).effects.isEmpty()); assertEquals(reads,f.reads)
        assertEquals(r.generation,(f.c.snapshot.state as State.Searching).generation)
    }
    @Test fun case005DelayedDispatchRevoked() {
        val f=Fixture(); val o=f.attach(); val r=f.start(o)
        assertTrue(f.c.step(Event.Recheck(r)).dispatchAllowed)
        assertEquals(1,f.c.step(Event.Cancel(o)).effects.size)
        assertFalse(f.c.step(Event.Recheck(r)).dispatchAllowed)
    }
    @Test fun case006ForeignRequestsDoNotReadClock() {
        val f=Fixture(); f.start(); val foreign=Fixture().start(); val n=f.reads
        assertFalse(f.c.step(Event.Recheck(foreign)).dispatchAllowed); assertEquals(n,f.reads)
    }
    @Test fun case007BarrierAndLateAAfterB() {
        val f=Fixture(); val o=f.attach(); val a=f.start(o); f.now=2000
        assertEquals(1,f.c.step(Event.Cancel(o)).effects.size); f.now=3000
        assertTrue(f.c.step(Event.Cancel(o)).effects.isEmpty()); assertEquals(7000L,(f.c.snapshot.state as State.Stopping).cleanupDeadlineElapsedMs)
        f.now=6999; assertEquals(State.Cancelled,f.done(a).snapshot.state)
        val b=f.start(o); assertTrue(b.generation>a.generation); val reads=f.reads
        f.done(a,known=false); assertEquals(reads,f.reads); assertTrue(f.c.step(Event.Recheck(b)).dispatchAllowed)
    }
    @Test fun case008OwnerReplacementAndCredentialsStop() {
        val f=Fixture(); val a=f.start(); val o=f.attach(); assertTrue(f.c.snapshot.state is State.Stopping)
        assertTrue(f.done(a).snapshot.state is State.Draft); assertSame(o,f.c.snapshot.owner)
        val b=f.start(o); f.c.step(Event.Credentials(true,1)); assertFalse(f.c.step(Event.Recheck(b)).dispatchAllowed)
        f.done(b); f.c.step(Event.Detach(o)); assertNull(f.c.snapshot.owner)
    }
    @Test fun case009SearchDeadlineAndTerminalOrdering() {
        for (time in listOf(20999L,21000L,21001L)) {
            val f=Fixture(); val r=f.start(); f.now=time; val end=f.done(r)
            if(time<21000) assertTrue(end.snapshot.state is State.EmptyResults) else assertEquals(Code.Timeout,(end.snapshot.state as State.Error).code)
            assertTrue(end.effects.isEmpty())
        }
        val f=Fixture(); val r=f.start(); f.now=21000; assertEquals(1,f.c.step(Event.Tick).effects.size)
        assertEquals(Code.Timeout,(f.done(r).snapshot.state as State.Error).code)
    }
    @Test fun case010CleanupDeadlineAndUnknownAreSticky() {
        for(time in listOf(6999L,7000L,7001L)) {
            val f=Fixture(); val o=f.attach(); val r=f.start(o); f.now=2000; f.c.step(Event.Cancel(o)); f.now=time
            val s=f.done(r).snapshot.state
            if(time<7000) assertEquals(State.Cancelled,s) else { assertEquals(State.RestartRequired,s); assertEquals(State.RestartRequired,f.c.step(Event.Attach(true,1)).snapshot.state) }
        }
        val f=Fixture(); val r=f.start(); assertEquals(State.RestartRequired,f.done(r,known=false).snapshot.state)
    }
    @Test fun case011ClockFaultAndFatalIdentity() {
        for(problem in listOf(IllegalStateException("clock"), AssertionError("clock"))) {
            val f=Fixture(); val r=f.start(); f.failure=problem
            if(problem is Error) { try { f.c.step(Event.Tick); fail() } catch(actual: Error) { assertSame(problem,actual) } }
            else assertEquals(State.RestartRequired,f.c.step(Event.Tick).snapshot.state)
            assertFalse(f.c.step(Event.Recheck(r)).dispatchAllowed)
        }
        for(time in listOf(-1L,999L)) { val f=Fixture(); f.attach(); f.now=time; assertEquals(State.RestartRequired,f.c.step(Event.Tick).snapshot.state) }
    }
    @Test fun case012ArithmeticAndCounterOverflow() {
        val f=Fixture(); f.now=Long.MAX_VALUE-100; val o=f.attach(); f.c.step(Event.Edit(o,"a")); val t=(f.c.step(Event.Review(o)).snapshot.state as State.Review).reviewToken
        assertEquals(State.RestartRequired,f.c.step(Event.Confirm(o,t)).snapshot.state)
        val g=Fixture(); val p=g.attach(); g.c.javaClass.getDeclaredField("lastGeneration").apply { isAccessible=true; setLong(g.c,Long.MAX_VALUE) }
        g.c.step(Event.Edit(p,"a")); val v=(g.c.step(Event.Review(p)).snapshot.state as State.Review).reviewToken
        assertEquals(State.RestartRequired,g.c.step(Event.Confirm(p,v)).snapshot.state)
    }
    @Test fun case013SuccessBoundsAndCopies() {
        for(size in listOf(0,1,5,6)) {
            val f=Fixture(); val r=f.start(); val source=MutableList(size){item(it.toString())}
            val s=f.done(r,Outcome.Success(source,0)).snapshot.state
            if(size in 1..5) { source.clear(); assertEquals(size,(s as State.Results).items.size) } else assertEquals(Code.InvalidResponse,(s as State.Error).code)
        }
        for(skipped in listOf(-1,20,21)) { val f=Fixture(); val r=f.start(); assertEquals(Code.InvalidResponse,(f.done(r,Outcome.Success(listOf(item()),skipped)).snapshot.state as State.Error).code) }
        val f=Fixture(); val r=f.start(); assertEquals(Code.InvalidResponse,(f.done(r,Outcome.Success(listOf(item(),item()),0)).snapshot.state as State.Error).code)
    }
    @Test fun case014OutcomeErrorTable() {
        val allowed=setOf(Code.CredentialStorageError,Code.AuthenticationFailed,Code.RateLimited,Code.ProviderUnavailable,Code.RequestRejected,Code.RedirectRejected,Code.NetworkError,Code.TlsError,Code.Timeout,Code.ResponseLimit,Code.InvalidResponse)
        for(code in Code.entries) { val f=Fixture(); val r=f.start(); assertEquals(if(code in allowed)code else Code.InvalidResponse,(f.done(r,Outcome.Failure(code)).snapshot.state as State.Error).code) }
        for(outcome in listOf(Outcome.Empty,Outcome.NoSafe,Outcome.Cancelled)) { val f=Fixture(); assertTrue(f.done(f.start(),outcome).effects.isEmpty()) }
    }
    @Test fun case015WrongRevisionReleasesWithoutPublishing() {
        val f=Fixture(); val o=f.attach(); val r=f.start(o)
        assertEquals(State.Cancelled,f.c.step(Event.Finished(r.generation,1,Outcome.Success(listOf(item()),0),true)).snapshot.state)
        assertTrue(f.start(o).generation>r.generation)
    }
    @Test fun case016RetainedReferencesDropped() {
        val f=Fixture(); val o=f.attach(); val r=f.start(o); f.c.step(Event.Cancel(o))
        assertNull(f.c.javaClass.getDeclaredField("request").apply { isAccessible=true }.get(f.c))
        assertFalse(f.c.step(Event.Recheck(r)).dispatchAllowed)
    }
    @Test fun case017PayloadDiagnosticsAreRedacted() {
        val f=Fixture(); val o=f.attach(); val e=Event.Edit(o,"PRIVATE_QUERY_68"); val t=f.c.step(e)
        for(value in listOf(e,t,t.snapshot,t.snapshot.state,Outcome.Success(listOf(item("PRIVATE_RESULT_68")),0))) assertFalse(value.toString().contains("PRIVATE_"))
    }
    @Test fun case018ExistingValidatorsRemainValuesOnly() {
        assertNull(WebSearchQuery.validate("\uD800")); assertNull(WebSearchUri.validate("https://example.com/\uD800"))
        assertEquals(CommandIntent.SearchWeb("a"),CommandParser.parse("найди в интернете a"))
        assertTrue(Fixture().c.step(Event.Tick).effects.isEmpty())
    }
    @Test fun case019EffectsAreOnceAndSnapshotsImmutable() {
        val f=Fixture(); val o=f.attach(); val r=f.start(o); val snapshot=f.c.snapshot
        f.c.step(Event.Cancel(o)); assertTrue(snapshot.state is State.Searching)
        assertTrue(f.c.step(Event.Tick).effects.isEmpty()); assertFalse(f.c.step(Event.Recheck(r)).dispatchAllowed)
    }
    @Test fun case020NoRestartByActivityOrLateCleanup() {
        val f=Fixture(); val r=f.start(); f.done(r,known=false)
        for(e in listOf(Event.Attach(true,1),Event.Credentials(true,2),Event.Tick,Event.Finished(r.generation,0,Outcome.Empty,true))) {
            val t=f.c.step(e); assertEquals(State.RestartRequired,t.snapshot.state); assertTrue(t.effects.isEmpty()); assertFalse(t.dispatchAllowed)
        }
    }
}
