package org.futo.inputmethod.latin.tapswipe

import org.junit.Assert.assertEquals
import org.junit.Test

class LearnedHistoryTest {
    private val history = LearnedHistory.of("test", listOf(
        Triple("I", 12, listOf("want" to 5, "think" to 3)),
        Triple("want", 6, listOf("to" to 4)),
        Triple("to", 9, emptyList()),
        Triple("think", 3, listOf("so" to 0)),
        Triple("cage", 0, emptyList()),
    ))

    @Test fun wordsAreSortedByUseAndForgottenOnesDropped() {
        assertEquals(listOf("I", "to", "want", "think"), history.words.map { it.word })
        assertEquals(30, history.totalUses)
    }

    @Test fun pairsAreSortedAndEmptyOnesDropped() {
        assertEquals(listOf("I want", "want to", "I think"),
            history.pairs.map { "${it.first} ${it.second}" })
    }

    @Test fun neighboursBothWays() {
        assertEquals(listOf("want", "think"), history.typedAfter("I").map { it.second })
        assertEquals(listOf("want"), history.typedBefore("to").map { it.first })
        assertEquals(emptyList<LearnedHistory.Pair>(), history.typedBefore("I"))
    }
}
