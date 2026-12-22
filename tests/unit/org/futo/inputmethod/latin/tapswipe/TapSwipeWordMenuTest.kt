package org.futo.inputmethod.latin.tapswipe

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TapSwipeWordMenuTest {
    @After fun clear() { TapSwipePersonal.source = null; TapSwipeWordVotes.set(null, "test", 0) }

    private fun how(word: String) = TapSwipeHowTo.strokes(word).joinToString(" ") { (if (it.left) "L" else "R") + it.keys }

    @Test fun `a thumb crosses the middle a little to swipe on`() {
        assertEquals("Rthi Ls", how("This"))
        assertEquals("Lw Rithout", how("without"))
        assertEquals("Rjohn' Ls", how("John's"))
    }

    @Test fun `letters close together are swipes, also for both thumbs at once`() {
        assertEquals("Lwa Rht", how("what"))
        assertEquals("Lwrd Rol", how("world"))
        assertEquals("Ldw Ron", how("down"))
        assertEquals("Lwr Rok", how("work"))
        assertEquals("Lgreat", how("great"))
        assertEquals("Left swipes w-a while right swipes h-t", TapSwipeHowTo.describe(TapSwipeHowTo.strokes("what")))
    }

    @Test fun `short swipes of one thumb nearby become one`() {
        assertEquals("Rgbg Larae", how("garbage"))
        assertEquals("Rbg La Lgage", how("baggage"))
        assertEquals("Lsetes Romim", how("sometimes"))
    }


    @Test fun `letters far apart are taps while the other thumb swipes`() {
        assertEquals("Lc Rhoio Lr Lz", how("chorizo"))
        assertEquals("Left taps c, right swipes h-o-i-o while left taps r, z",
            TapSwipeHowTo.describe(TapSwipeHowTo.strokes("chorizo")))
    }

    @Test fun `a double letter is never one stroke`() {
        for (w in listOf("meet", "coffee", "little", "aardvark", "tomorrow")) {
            val typed = TapSwipeHowTo.strokes(w)
            assertEquals(w, typed.flatMap { s -> s.at.mapIndexed { k, i -> i to s.keys[k] } }
                .sortedBy { it.first }.joinToString("") { it.second.toString() })
            for (s in typed) for (k in 1 until s.keys.length) assertNotEquals(s.keys[k - 1], s.keys[k])
        }
    }

    @Test fun `nothing to show for a word with no letters here`() = assertEquals("", how("42"))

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
