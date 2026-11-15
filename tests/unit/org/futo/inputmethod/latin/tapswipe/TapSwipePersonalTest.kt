package org.futo.inputmethod.latin.tapswipe

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TapSwipePersonalTest {
    private class Counts(val words: Map<String, Int>, val pairs: Map<Pair<String, String>, Int>) :
        TapSwipePersonal.Source {
        override fun wordCount(word: String) = words[word] ?: 0
        override fun pairCount(prev: String, word: String) = pairs[prev to word] ?: 0
    }

    @After fun clear() { TapSwipePersonal.source = null }

    @Test fun noHistoryNoBonus() {
        assertEquals(0f, TapSwipePersonal.readingBonus(listOf("because")), 0f)
    }

    @Test fun theFirstUsesCountMost() {
        val one = TapSwipePersonal.strength(1)
        val three = TapSwipePersonal.strength(3)
        val twenty = TapSwipePersonal.strength(20)
        assertTrue(one > 0f && three > one && twenty > three)
        assertTrue(three - one > TapSwipePersonal.strength(20) - TapSwipePersonal.strength(18))
        assertEquals(1f, twenty, 1e-4f)
        assertEquals(1f, TapSwipePersonal.strength(500), 1e-4f)
    }

    @Test fun aSplitCountsItsPairsNotItsWords() {
        TapSwipePersonal.source = Counts(mapOf("be" to 20, "cage" to 0, "because" to 9), emptyMap())
        assertEquals(0f, TapSwipePersonal.readingBonus(listOf("be", "cage")), 0f)
        assertTrue(TapSwipePersonal.readingBonus(listOf("because")) > 0.5f * TapSwipePersonal.WORD_WEIGHT)
    }

    @Test fun caseDoesNotHideAWord() {
        TapSwipePersonal.source = Counts(mapOf("because" to 5), mapOf(("I" to "want") to 4))
        assertTrue(TapSwipePersonal.wordBonus("Because") > 0f)
        assertTrue(TapSwipePersonal.readingBonus(listOf("i", "want")) > 0f)
    }
}
