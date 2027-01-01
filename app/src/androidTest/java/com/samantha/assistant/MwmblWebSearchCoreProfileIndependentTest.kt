package com.samantha.assistant

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.samantha.core.WebSearchController as C
import com.samantha.core.WebSearchResult
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual parser and actual core. Trusted profile is constructor configuration, never response data. */
@RunWith(AndroidJUnit4::class)
class MwmblWebSearchCoreProfileIndependentTest {
    private fun finish(controller: C, outcome: C.Outcome): C.State {
        val owner = checkNotNull(controller.step(C.Event.Attach(true, 0)).snapshot.owner)
        controller.step(C.Event.Edit(owner, "Синтетический запрос"))
        val review = controller.step(C.Event.Review(owner)).snapshot.state as C.State.Review
        val request = (controller.step(C.Event.Confirm(owner, review.reviewToken)).effects.single() as C.Effect.Start).request
        return controller.step(C.Event.Finished(request.generation, request.credentialRevision, outcome, true)).snapshot.state
    }

    private fun outcome(items: Int, skipped: Int): C.Outcome.Success = C.Outcome.Success(
        List(items) { checkNotNull(WebSearchResult.validate("A$it", "https://example.com/$it", "B")) }, skipped,
    )

    private fun assertInvalid(state: C.State) = assertEquals(C.Code.InvalidResponse, (state as C.State.Error).code)

    @Test fun legacyTrailingPositionalAndNamedClockConstructorsRetainLimit20() {
        fun now() = 1000L
        val factories = listOf<() -> C>({ C { now() } }, { C(::now) }, { C(clock = ::now) })
        for (factory in factories) {
            val valid = finish(factory(), outcome(5, 15)) as C.State.Results
            assertEquals(5, valid.items.size); assertEquals(15, valid.skipped)
            assertInvalid(finish(factory(), outcome(5, 16)))
        }
    }

    @Test fun onlyClosed20And100ProfilesConstructAndInvalidValuesHaveNoClockEffects() {
        for (limit in listOf(20, 100)) C({ error("Constructor cannot dispatch or read clock") }, limit)
        for (limit in listOf(0, 19, 21, 99, 101, Int.MIN_VALUE, Int.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) {
                C({ error("Invalid profile must fail before clock") }, limit)
            }
        }
    }

    @Test fun exactSkippedTruthIsAcceptedOnlyWithinTrustedProfileWithoutClamp() {
        for ((items, skipped) in listOf(5 to 95, 1 to 99)) {
            val actual = outcome(items, skipped)
            val accepted = finish(C({ 1000L }, 100), actual) as C.State.Results
            assertEquals(items, accepted.items.size); assertEquals(skipped, accepted.skipped)
            assertInvalid(finish(C({ 1000L }, 20), actual))
        }
        for ((items, skipped) in listOf(5 to 96, 1 to 100)) {
            for (limit in listOf(20, 100)) assertInvalid(finish(C({ 1000L }, limit), outcome(items, skipped)))
        }
    }

    @Test fun naturalParser100ResultsReachActualCoreAndMetadataCannotSelectProfile() {
        for (safe in listOf(1, 5)) {
            val entries = (0 until 100).map {
                val scheme = if (it < safe) "https" else "http"
                "{\"title\":\"A$it\",\"url\":\"$scheme://example.com/$it\",\"content\":\"B\"}"
            }
            // Provider metadata cannot authorize a larger core profile or allocate candidate slots.
            val bytes = "{\"results\":[${entries.joinToString(",")}],\"number_of_results\":20,\"monthly_limit\":100}".toByteArray()
            val parsed = MwmblWebSearchResponseParser().parse(bytes) as C.Outcome.Success
            assertEquals(safe, parsed.items.size); assertEquals(100 - safe, parsed.skipped)
            val accepted = finish(C({ 1000L }, 100), parsed) as C.State.Results
            assertEquals(parsed.items.map { it.url }, accepted.items.map { it.url })
            assertEquals(100 - safe, accepted.skipped)
            assertInvalid(finish(C({ 1000L }, 20), parsed))
        }
    }
}
