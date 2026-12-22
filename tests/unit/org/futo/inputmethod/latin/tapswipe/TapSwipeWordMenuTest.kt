package org.futo.inputmethod.latin.tapswipe

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class TapSwipeWordMenuTest {
    @After fun clear() { TapSwipePersonal.source = null; TapSwipeWordVotes.set(null, "test", 0) }

    private fun how(word: String) = TapSwipeHowTo.strokes(word).joinToString(" ") { (if (it.left) "L" else "R") + it.keys }

    @Test fun `each thumb types its own half`() {
        assertEquals("Lt Rh Les", how("thes"))
        assertEquals("Ls Rhoul Ld", how("Should"))
        assertEquals("Rjohn' Ls", how("John's"))
    }

    @Test fun `a double letter is a new stroke`() = assertEquals("Rm Le Let", how("meet"))

    @Test fun `strength adds use and votes and stays on the scale`() {
        assertEquals(50, TapSwipeWordVotes.strength(0, 0))
        assertEquals(80, TapSwipeWordVotes.strength(20, 0))
        assertEquals(75, TapSwipeWordVotes.strength(50, -1))
        assertEquals(100, TapSwipeWordVotes.strength(20, 9))
        // At the end of the scale, a press changes nothing, and the other button works at once.
        assertEquals(4, TapSwipeWordVotes.press(20, 4, true))
        assertEquals(3, TapSwipeWordVotes.press(20, 4, false))
        assertEquals(-10, TapSwipeWordVotes.press(0, -10, false))
    }

    @Test fun `a vote changes the word's bonus in any capitals`() {
        TapSwipePersonal.source = object : TapSwipePersonal.Source {
            override fun wordCount(word: String) = 0
            override fun pairCount(prev: String, word: String) = 0
        }
        TapSwipeWordVotes.set(null, "Test", -2)
        assertEquals(-2f, TapSwipePersonal.wordBonus("test"), 0f)
        assertEquals(-2f, TapSwipePersonal.wordBonus("TEST"), 0f)
        assertEquals(0f, TapSwipePersonal.wordBonus("tests"), 0f)
    }
}
