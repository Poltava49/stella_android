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
    private fun review(f: Fixture, owner: Owner, input: String): ReviewToken {
        val draft = f.c.step(Event.Edit(owner, input))
        assertTrue(draft.effects.isEmpty()); assertFalse(draft.dispatchAllowed)
        val reviewed = f.c.step(Event.Review(owner))
        assertTrue(reviewed.effects.isEmpty()); assertFalse(reviewed.dispatchAllowed)
        return (reviewed.snapshot.state as State.Review).reviewToken
    }

    @Test fun exactBoundaryQueriesReachRequestsOnlyAfterConsent() {
        val foreign = Fixture().attach()
        val fresh = Fixture()
        for (event in listOf(Event.Edit(foreign,"a"), Event.Review(foreign), Event.Cancel(foreign), Event.Detach(foreign))) {
            assertTrue(fresh.c.step(event).effects.isEmpty()); assertEquals(0,fresh.reads)
        }
        for (input in listOf("a".repeat(256), "😀".repeat(128), List(75){"a"}.joinToString(" "), "\u00A0a  b\u00A0")) {
            val f=Fixture(); val o=f.attach(true,7); val token=review(f,o,input)
            val t=f.c.step(Event.Confirm(o,token)); val effect=t.effects.single() as Effect.Start
            assertEquals(input.trim { it.isWhitespace() },effect.request.query.value)
            assertEquals(7L,effect.request.credentialRevision); assertEquals(1L,effect.request.generation)
            assertEquals(21000L,effect.deadlineElapsedMs); assertFalse(t.dispatchAllowed)
        }
    }

    @Test fun bootstrapDeletionLowerRevisionAndWrapRevokeAuthority() {
        val f=Fixture(); f.c.step(Event.Credentials(true,0)); val o=f.attach()
        val old=review(f,o,"a"); f.c.step(Event.Credentials(true,1))
        assertTrue(f.c.step(Event.Confirm(o,old)).effects.isEmpty())
        val r=f.start(o); f.done(r,Outcome.Success(listOf(item()),0))
        val deleted=f.c.step(Event.Credentials(false,2)).snapshot
        assertFalse(deleted.configured); assertEquals(2L,deleted.revision); assertTrue(deleted.state is State.Draft)
        f.c.step(Event.Edit(o,"a"))
        assertEquals(Code.SetupRequired,(f.c.step(Event.Review(o)).snapshot.state as State.Error).code)
        assertEquals(State.RestartRequired,f.c.step(Event.Credentials(false,1)).snapshot.state)
        val g=Fixture(); g.attach(true,Long.MAX_VALUE)
        val wrap=g.c.step(Event.Credentials(true,Long.MIN_VALUE))
        assertEquals(State.RestartRequired,wrap.snapshot.state); assertTrue(wrap.effects.isEmpty()); assertFalse(wrap.dispatchAllowed)
    }

    @Test fun retainedAndForeignConsentCannotAuthorizeAndRetryNeedsFreshReview() {
        for (invalidate in 0..4) {
            val f=Fixture(); val o=f.attach(); val token=review(f,o,"a")
            when(invalidate) {
                0 -> f.c.step(Event.Edit(o,"a"))
                1 -> f.c.step(Event.Credentials(true,0))
                2 -> f.c.step(Event.Attach(true,0))
                3 -> f.c.step(Event.Detach(o))
                else -> f.c.step(Event.Credentials(true,1))
            }
            val n=f.reads; assertTrue(f.c.step(Event.Confirm(o,token)).effects.isEmpty()); assertEquals(n,f.reads)
        }
        val f=Fixture(); val o=f.attach(); val token=review(f,o,"a")
        val g=Fixture(); val foreign=review(g,g.attach(),"a")
        val n=f.reads; assertTrue(f.c.step(Event.Confirm(o,foreign)).effects.isEmpty()); assertEquals(n,f.reads)
        val r=(f.c.step(Event.Confirm(o,token)).effects.single() as Effect.Start).request
        f.done(r,Outcome.Failure(Code.NetworkError)); assertTrue(f.c.step(Event.Confirm(o,token)).effects.isEmpty())
        val next=review(f,o,"a"); assertTrue((f.c.step(Event.Confirm(o,next)).effects.single() as Effect.Start).request.generation>r.generation)
    }

    @Test fun everyBusyEligibilityBranchLeavesClockBarrierAndStateUntouched() {
        for (stopping in listOf(false,true)) {
            val f=Fixture(); val o=f.attach(); val token=review(f,o,"a")
            val a=(f.c.step(Event.Confirm(o,token)).effects.single() as Effect.Start).request
            if(stopping) f.c.step(Event.Cancel(o))
            f.now=50000; val state=f.c.snapshot.state; val n=f.reads
            for(e in listOf(Event.Edit(o,"b"),Event.Review(o),Event.Confirm(o,token))) {
                val t=f.c.step(e); assertTrue(t.effects.isEmpty()); assertFalse(t.dispatchAllowed); assertSame(state,t.snapshot.state); assertEquals(n,f.reads)
            }
            assertEquals(a.generation,if(stopping)(state as State.Stopping).generation else (state as State.Searching).generation)
        }
        val f=Fixture(); val o=f.attach(); val foreign=Fixture().attach(); val token=review(f,o,"a"); val n=f.reads
        for(e in listOf(Event.Edit(foreign,"b"),Event.Review(foreign))) { assertTrue(f.c.step(e).effects.isEmpty()); assertEquals(n,f.reads) }
        assertTrue(f.c.step(Event.Confirm(o,token)).effects.single() is Effect.Start)
    }

    @Test fun recheckAtDeadlineRevokesDispatchAndOnlyRecheckMayAllowIt() {
        val f=Fixture(); val o=f.attach(); val r=f.start(o); f.now=20999
        assertTrue(f.c.step(Event.Recheck(r)).dispatchAllowed)
        assertFalse(f.c.step(Event.Tick).dispatchAllowed)
        f.now=21000; val t=f.c.step(Event.Recheck(r))
        assertFalse(t.dispatchAllowed); assertEquals(1,t.effects.size)
        assertEquals(26000L,(t.snapshot.state as State.Stopping).cleanupDeadlineElapsedMs)
        assertFalse(f.done(r).dispatchAllowed)
    }

    @Test fun oldRequestAndAllStaleCompletionKindsCannotMutateNewWorker() {
        val f=Fixture(); val o=f.attach(); val a=f.start(o); f.c.step(Event.Cancel(o))
        assertEquals(State.Cancelled,f.c.step(Event.Finished(a.generation,99,Outcome.Success(listOf(item()),0),true)).snapshot.state)
        val b=f.start(o); val state=f.c.snapshot.state; val n=f.reads
        assertFalse(f.c.step(Event.Recheck(a)).dispatchAllowed)
        for(outcome in listOf(Outcome.Success(listOf(item()),0),Outcome.Failure(Code.NetworkError))) {
            assertTrue(f.done(a,outcome).effects.isEmpty())
            assertTrue(f.c.step(Event.Finished(999,0,outcome,true)).effects.isEmpty())
        }
        assertEquals(n,f.reads); assertSame(state,f.c.snapshot.state); assertTrue(f.c.step(Event.Recheck(b)).dispatchAllowed)
    }

    @Test fun repeatedOwnerAndStatusEventsDoNotExtendCleanupOrDuplicateCancel() {
        val f=Fixture(); val a=f.start(); f.now=2000
        val first=f.c.step(Event.Attach(true,0)); assertEquals(1,first.effects.size)
        for(time in listOf(3000L,4000L)) {
            f.now=time
            for(e in listOf(Event.Attach(true,0),Event.Credentials(true,0))) {
                val t=f.c.step(e); assertTrue(t.effects.isEmpty()); assertEquals(7000L,(t.snapshot.state as State.Stopping).cleanupDeadlineElapsedMs)
            }
        }
        assertEquals(State.RestartRequired,f.done(a,known=false).snapshot.state)
        val g=Fixture(); val o=g.attach(); val b=g.start(o); g.c.step(Event.Detach(o)); g.done(b)
        assertNull(g.c.snapshot.owner); assertEquals(State.Cancelled,g.c.snapshot.state)
        val h=Fixture(); val c=h.start(); h.c.step(Event.Credentials(true,1)); assertEquals(State.RestartRequired,h.done(c,known=false).snapshot.state)
    }

    @Test fun acceptedEventsReadExactlyOnceAndGettersReadNothingAtSameNow() {
        val f=Fixture()
        fun once(e: Event): Transition { val n=f.reads; val t=f.c.step(e); assertEquals(n+1,f.reads); return t }
        val o=once(Event.Attach(true,0)).snapshot.owner!!
        once(Event.Credentials(true,0)); once(Event.Edit(o,"a")); val token=(once(Event.Review(o)).snapshot.state as State.Review).reviewToken
        val r=(once(Event.Confirm(o,token)).effects.single() as Effect.Start).request
        once(Event.Tick); once(Event.Recheck(r)); once(Event.Cancel(o)); once(Event.Cancel(o)); once(Event.Detach(o))
        once(Event.Finished(r.generation,0,Outcome.Empty,true))
        val n=f.reads; repeat(3){ f.c.snapshot.state; f.c.snapshot.owner }; assertEquals(n,f.reads)
    }

    @Test fun fatalClockFailureDropsDraftAndReviewPayloadBeforeRethrow() {
        for(reviewed in listOf(false,true)) {
            val f=Fixture(); val o=f.attach(); f.c.step(Event.Edit(o,"PRIVATE_QUERY_68"))
            if(reviewed) f.c.step(Event.Review(o))
            val fatal=AssertionError("PRIVATE_CLOCK_68"); f.failure=fatal
            try { f.c.step(Event.Tick); fail() } catch(actual: Error) { assertSame(fatal,actual) }
            assertEquals(State.RestartRequired,f.c.snapshot.state)
            assertNull(f.c.javaClass.getDeclaredField("request").apply { isAccessible=true }.get(f.c))
            assertFalse(f.c.snapshot.toString().contains("PRIVATE_"))
            assertTrue(f.c.javaClass.declaredFields.none { Throwable::class.java.isAssignableFrom(it.type) })
        }
    }

    @Test fun retentionInvalidationMatrixDropsOldControllerPayloadButNotCallerSnapshots() {
        for(source in 0..2) for(action in 0..3) {
            val f=Fixture(); val o=f.attach(); f.c.step(Event.Edit(o,"PRIVATE_QUERY_68"))
            if(source==1) f.c.step(Event.Review(o))
            if(source==2) { val r=f.start(o); f.done(r,Outcome.Success(listOf(item("PRIVATE_RESULT_68")),0)) }
            val old=f.c.snapshot
            val e=when(action) { 0->Event.Cancel(o); 1->Event.Edit(o,""); 2->Event.Detach(o); else->Event.Credentials(true,1) }
            f.c.step(e)
            assertTrue(old.state is State.Draft || old.state is State.Review || old.state is State.Results)
            val state=f.c.snapshot.state
            assertFalse(state is State.Review); assertFalse(state is State.Results)
            if(state is State.Draft) assertNull(state.query)
            assertNull(f.c.javaClass.getDeclaredField("request").apply { isAccessible=true }.get(f.c))
        }
        val f=Fixture(); val r=f.start(); f.now=21000; f.c.step(Event.Tick)
        assertTrue(f.c.snapshot.state is State.Stopping)
        assertNull(f.c.javaClass.getDeclaredField("request").apply { isAccessible=true }.get(f.c))
        assertFalse(f.c.step(Event.Recheck(r)).dispatchAllowed)
    }

    @Test fun malformedTypedResultsAreRevalidatedAndValidOrderPreserved() {
        val constructor=WebSearchResult::class.java.getDeclaredConstructor(String::class.java,String::class.java,String::class.java).apply { isAccessible=true }
        // Reflection deliberately bypasses the existing factory only in this negative fixture.
        for(fields in listOf(arrayOf("","https://example.com/a",null),arrayOf("title","http://example.com/a",null),arrayOf("title","https://example.com/a",""))) {
            val bad=constructor.newInstance(*fields)
            val f=Fixture(); val r=f.start()
            assertEquals(Code.InvalidResponse,(f.done(r,Outcome.Success(listOf(item(),bad),0)).snapshot.state as State.Error).code)
        }
        val f=Fixture(); val expected=listOf(item("b"),item("a")); val r=f.start()
        assertEquals(expected,(f.done(r,Outcome.Success(expected,0)).snapshot.state as State.Results).items)
    }

    @Test fun payloadTypeDiagnosticsAndImmutableEffectsExposeNoSecretsOrDefaultAction() {
        val f=Fixture(); val o=f.attach(); val token=review(f,o,"PRIVATE_QUERY_68")
        val start=f.c.step(Event.Confirm(o,token)); val effect=start.effects.single() as Effect.Start
        val values=mutableListOf<Any>(token,o,effect.request,start,start.snapshot,start.snapshot.state,effect)
        val cancelled=f.c.step(Event.Cancel(o)); values.addAll(cancelled.effects); values.add(cancelled.snapshot.state)
        values.add(Event.Finished(effect.request.generation,0,Outcome.Success(listOf(item("PRIVATE_RESULT_68")),0),true))
        values.add(f.done(effect.request).snapshot.state)
        val g=Fixture(); val p=g.attach(); g.c.step(Event.Edit(p,"PRIVATE_QUERY_68")); values.add(g.c.step(Event.Review(p)).snapshot.state)
        val request=(g.c.step(Event.Confirm(p,(g.c.snapshot.state as State.Review).reviewToken)).effects.single() as Effect.Start).request
        values.add(g.done(request,Outcome.Success(listOf(item("PRIVATE_RESULT_68")),0)).snapshot.state)
        g.failure=IllegalStateException("PRIVATE_ERROR_68",IllegalArgumentException("PRIVATE_CAUSE_68")); values.add(g.c.step(Event.Tick).snapshot.state)
        for(value in values) assertFalse(value.toString().contains("PRIVATE_"))
        try { (start.effects as MutableList<Effect>).clear(); fail() } catch(_: UnsupportedOperationException) { }
        for(type in listOf(Event.Attach::class.java,Event.Edit::class.java,Event.Confirm::class.java,Event.Finished::class.java)) {
            assertTrue(type.declaredConstructors.none { it.parameterCount==0 })
            assertTrue(type.declaredConstructors.none { constructor -> constructor.parameterTypes.any { it.name=="kotlin.jvm.internal.DefaultConstructorMarker" } })
        }
    }


    @Test fun rawUnicodeTypedResultIsRejectedDespiteValidCanonicalUri() {
        val raw = "https://example.com/é"
        val ascii = "https://example.com/%C3%A9"
        assertEquals(ascii, WebSearchUri.validate(raw)?.ascii)
        val constructor = WebSearchResult::class.java.getDeclaredConstructor(String::class.java, String::class.java, String::class.java).apply { isAccessible = true }
        val malformed = constructor.newInstance("title", raw, null)
        val f = Fixture(); val r = f.start()
        assertEquals(Code.InvalidResponse, (f.done(r, Outcome.Success(listOf(malformed), 0)).snapshot.state as State.Error).code)
    }

    @Test fun unicodeAndAsciiTypedPairCannotBypassCanonicalDuplicatePolicy() {
        val raw = "https://example.com/é"
        val ascii = "https://example.com/%C3%A9"
        val constructor = WebSearchResult::class.java.getDeclaredConstructor(String::class.java, String::class.java, String::class.java).apply { isAccessible = true }
        val malformed = constructor.newInstance("title", raw, null)
        val canonical = WebSearchResult.validate("title", ascii, null)!!
        assertEquals(canonical.url, WebSearchUri.validate(malformed.url)?.ascii)
        val f = Fixture(); val r = f.start()
        assertEquals(Code.InvalidResponse, (f.done(r, Outcome.Success(listOf(malformed, canonical), 0)).snapshot.state as State.Error).code)
    }

    @Test fun factoryCanonicalizedUnicodeResultRemainsValid() {
        val canonical = WebSearchResult.validate("title", "https://example.com/é", null)!!
        assertEquals("https://example.com/%C3%A9", canonical.url)
        val f = Fixture(); val r = f.start()
        val results = f.done(r, Outcome.Success(listOf(canonical), 0)).snapshot.state as State.Results
        assertEquals(listOf(canonical), results.items)
        assertEquals("https://example.com/%C3%A9", results.items.single().url)
    }

}
