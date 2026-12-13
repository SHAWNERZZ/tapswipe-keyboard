package org.futo.inputmethod.latin.tapswipe

import org.junit.Assert.assertTrue
import org.junit.Test

class TapSwipeCompoundsTest {
    @Test
    fun tiersDoNotOverlap() {
        assertTrue((TapSwipeCompounds.ALWAYS intersect TapSwipeCompounds.USUALLY).isEmpty())
    }

    @Test
    fun commonBothWaysStayOut() {
        // Both forms are common: the language model and the next word decide.
        for (w in listOf("maybe", "everyday", "sometime", "away", "along", "upon", "belong", "below")) {
            assertTrue(w, w !in TapSwipeCompounds.ALWAYS && w !in TapSwipeCompounds.USUALLY)
        }
    }

    @Test
    fun entriesAreLowercaseWords() {
        for (w in TapSwipeCompounds.ALWAYS + TapSwipeCompounds.USUALLY) assertTrue(w, w.matches(Regex("[a-z]+")))
    }
}
