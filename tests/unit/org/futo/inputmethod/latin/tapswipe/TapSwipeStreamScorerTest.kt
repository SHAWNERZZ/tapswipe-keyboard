package org.futo.inputmethod.latin.tapswipe

import org.junit.Assert.assertEquals
import org.junit.Test

class TapSwipeStreamScorerTest {
    private fun taps(vararg keys: String) = keys.map { it.toSet() }

    @Test
    fun aWordThatHoldsEveryTapInOrderSkipsNone() {
        // Taps s, i, t, t (each with a neighbour key allowed): "sitting" holds them in order.
        assertEquals(0, TapSwipeStreamScorer.skippedTaps("sitting", taps("sa", "iu", "tr", "tr")))
    }

    @Test
    fun aWordMissingTheTappedLettersPaysForEach() {
        // "during" was what the joined path read for those taps: it has no s and only one t.
        assertEquals(2, TapSwipeStreamScorer.skippedTaps("during", taps("sa", "iu", "tr", "tr")))
    }

    @Test
    fun aQuickPauseIsUnlikelyToBeAWordEdge() {
        // The user's typing tests: inside a word a median 42 ms, at a word edge 267 ms.
        assertEquals(true, TapSwipeStreamScorer.gapLlr(40f) < -2f)
        assertEquals(true, TapSwipeStreamScorer.gapLlr(270f) > 1.5f)
        assertEquals(true, TapSwipeStreamScorer.gapLlr(150f) < TapSwipeStreamScorer.gapLlr(200f))
    }
}
