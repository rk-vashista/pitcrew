package dev.pitcrew.runtime.llama

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrefixCacheTest {
    private fun tokens(vararg ids: Int) = ids

    @Test
    fun commonPrefixLengthStopsAtTheFirstDifference() {
        assertEquals(0, commonPrefixLength(tokens(), tokens(1, 2)))
        assertEquals(0, commonPrefixLength(tokens(1), tokens(2)))
        assertEquals(2, commonPrefixLength(tokens(1, 2, 3), tokens(1, 2, 9, 3)))
        assertEquals(3, commonPrefixLength(tokens(1, 2, 3), tokens(1, 2, 3, 4)))
        assertEquals(3, commonPrefixLength(tokens(1, 2, 3, 4), tokens(1, 2, 3)))
    }

    @Test
    fun anEmptyCacheKeepsNothingAndRetainsThePrefix() {
        val cache = PrefixCache()
        val plan = cache.plan(prompt = tokens(1, 2, 3, 4, 5), prefix = tokens(1, 2, 3))
        assertEquals(PrefixCache.Plan(keep = 0, retain = 3), plan)
    }

    @Test
    fun withoutAPrefixNothingIsRetained() {
        val cache = PrefixCache()
        assertEquals(PrefixCache.Plan(keep = 0, retain = 0), cache.plan(tokens(1, 2, 3), prefix = null))
        cache.record(tokens(1, 2, 3), residentTokens = 0)
        assertEquals(PrefixCache.Plan(keep = 0, retain = 0), cache.plan(tokens(1, 2, 3), prefix = null))
    }

    @Test
    fun theSecondRequestReusesThePrefixAndRetainsItAgain() {
        val cache = PrefixCache()
        val prefix = tokens(1, 2, 3)
        val first = tokens(1, 2, 3, 10, 11)
        val plan1 = cache.plan(first, prefix)
        cache.record(first, residentTokens = plan1.retain)
        assertEquals(3, cache.residentCount)

        val second = tokens(1, 2, 3, 20, 21, 22)
        assertEquals(PrefixCache.Plan(keep = 3, retain = 3), cache.plan(second, prefix))
    }

    @Test
    fun aDifferentPrefixInvalidatesFromTheFirstChangedToken() {
        val cache = PrefixCache()
        val prompt = tokens(1, 2, 3, 10)
        cache.record(prompt, residentTokens = 3)

        // Changed in the middle: only what precedes the change is reusable.
        val edited = tokens(1, 2, 7, 10)
        assertEquals(PrefixCache.Plan(keep = 2, retain = 3), cache.plan(edited, prefix = tokens(1, 2, 7)))
        // Changed at the very first token: nothing is reusable.
        val other = tokens(9, 2, 3, 10)
        assertEquals(PrefixCache.Plan(keep = 0, retain = 3), cache.plan(other, prefix = tokens(9, 2, 3)))
    }

    @Test
    fun atLeastOneTokenIsLeftToEvaluate() {
        val cache = PrefixCache()
        val prompt = tokens(1, 2, 3)
        cache.record(prompt, residentTokens = 3)
        // The same prompt again: the last token is evaluated anyway, because its logits start the reply.
        assertEquals(2, cache.plan(prompt, prefix = prompt).keep)
        assertEquals(0, cache.plan(tokens(1), prefix = null).keep)
    }

    @Test
    fun aPrefixThatDisagreesWithThePromptIsCutBackToWhereTheyAgree() {
        val cache = PrefixCache()
        // The prefix alone tokenised its last token differently from the whole prompt.
        val plan = cache.plan(prompt = tokens(1, 2, 30, 4), prefix = tokens(1, 2, 3))
        assertEquals(2, plan.retain)
    }

    @Test
    fun coversIsTrueOnlyWhenEverythingIsAlreadyThere() {
        val cache = PrefixCache()
        cache.record(tokens(1, 2, 3, 4), residentTokens = 4)
        assertTrue(cache.covers(tokens(1, 2, 3)))
        assertTrue(cache.covers(tokens(1, 2, 3, 4)))
        assertFalse(cache.covers(tokens(1, 2, 3, 4, 5)))
        assertFalse(cache.covers(tokens(1, 2, 9)))
    }

    @Test
    fun recordKeepsOnlyWhatTheNativeSideSaysIsResident() {
        val cache = PrefixCache()
        cache.record(tokens(1, 2, 3, 4, 5), residentTokens = 2)
        assertEquals(2, cache.residentCount)
        assertEquals(1, cache.plan(tokens(1, 2, 3), prefix = null).keep.coerceAtMost(1))
        assertEquals(2, cache.plan(tokens(1, 2, 3, 4), prefix = null).keep)
        // A count out of range is clamped, never an exception.
        cache.record(tokens(1, 2), residentTokens = 99)
        assertEquals(2, cache.residentCount)
        cache.record(tokens(1, 2), residentTokens = -4)
        assertEquals(0, cache.residentCount)
    }

    @Test
    fun resetForgetsEverything() {
        val cache = PrefixCache()
        cache.record(tokens(1, 2, 3), residentTokens = 3)
        cache.reset()
        assertEquals(0, cache.residentCount)
        assertEquals(PrefixCache.Plan(keep = 0, retain = 2), cache.plan(tokens(1, 2, 3), prefix = tokens(1, 2)))
    }
}
