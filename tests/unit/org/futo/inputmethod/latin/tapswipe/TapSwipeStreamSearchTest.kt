package org.futo.inputmethod.latin.tapswipe

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class TapSwipeStreamSearchTest {
    private var savedCost = 0f

    // The scores below are written for a word cost of 2, whatever the tuned default is.
    @Before fun pinCost() { savedCost = TapSwipeStreamSearch.WORD_COST; TapSwipeStreamSearch.WORD_COST = 2f }
    @After fun restoreCost() { TapSwipeStreamSearch.WORD_COST = savedCost }

    private fun scorer(table: Map<String, Pair<String, Float>>) = object : TapSwipeStreamSearch.Scorer {
        override fun words(from: Int, to: Int, context: List<String>): List<Pair<String, Float>> =
            listOfNotNull(table["$from:$to"])
    }

    private fun groups(n: Int, loneTaps: Set<Int> = emptySet()) =
        (0 until n).map { TapSwipeStreamSearch.Group(it in loneTaps) }

    @Test
    fun picksTheBestWordEdges() {
        // Units 0-1 read "word" as one word, or "w" + "ord" as two weaker ones.
        val s = scorer(mapOf("0:2" to ("word" to 20f), "0:1" to ("w" to 5f), "1:2" to ("ord" to 5f),
            "2:3" to ("start" to 15f)))
        val best = TapSwipeStreamSearch.search(groups(3), emptyList(), s).first()
        assertEquals("word start", best.text)
    }

    @Test
    fun dropsAStrayTapWhenNothingFitsIt() {
        val s = scorer(mapOf("0:1" to ("friend" to 20f), "2:3" to ("said" to 20f)))
        val best = TapSwipeStreamSearch.search(groups(3, loneTaps = setOf(1)), emptyList(), s).first()
        assertEquals("friend said", best.text)
    }

    @Test
    fun reportsTheBestReadingAfterEachUnit() {
        val s = scorer(mapOf("0:1" to ("I" to 5f), "1:2" to ("think" to 15f), "0:2" to ("this" to 8f)))
        val seen = ArrayList<String>()
        TapSwipeStreamSearch.search(groups(2), emptyList(), s) { _, kept -> seen.add(kept.first().text) }
        assertEquals(listOf("I", "I think"), seen)
    }
}
