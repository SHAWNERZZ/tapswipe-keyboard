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
}
