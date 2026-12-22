package org.futo.inputmethod.latin.tapswipe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Keys are 100 by 150, as on a phone. */
class TapSwipePracticeTest {
    private val keys = HashMap<Char, TapSwipePractice.Point>().apply {
        listOf("qwertyuiop" to 0, "asdfghjkl" to 50, "zxcvbnm" to 150).forEachIndexed { row, (letters, indent) ->
            letters.forEachIndexed { i, c -> put(c, TapSwipePractice.Point(indent + 100f * i, 150f * row)) }
        }
    }

    private fun practice(word: String) = TapSwipePractice(TapSwipeHowTo.strokes(word), keys, 100f, 150f)
    private fun TapSwipePractice.down(id: Long, key: Char, dx: Float = 0f) = keys.getValue(key).let { down(id, it.x + dx, it.y) }
    private fun TapSwipePractice.move(id: Long, key: Char) = keys.getValue(key).let { move(id, it.x, it.y) }

    /** Types the word as shown, letter by letter in order. */
    private fun type(p: TapSwipePractice) {
        val letters = p.strokes.flatMapIndexed { s, st -> st.at.mapIndexed { k, i -> Triple(i, s, k) } }.sortedBy { it.first }
        for ((_, s, k) in letters) {
            if (k == 0) p.down(s.toLong(), p.strokes[s].keys[k]) else p.move(s.toLong(), p.strokes[s].keys[k])
            if (k == p.strokes[s].keys.length - 1) p.up(s.toLong())
        }
    }

    @Test fun `every word can be typed as shown`() {
        for (w in listOf("this", "what", "world", "garbage", "chorizo", "coffee", "little", "a", "internationalization")) {
            val p = practice(w)
            type(p)
            assertTrue(w, p.isDone)
            assertEquals(w, 0, p.mistakes)
        }
    }

    @Test fun `a pause keeps the place and shows what is next`() {
        val p = practice("garbage")
        p.down(1, 'g'); p.down(2, 'a')
        assertEquals(2, p.next)
        val a = keys.getValue('a'); val r = keys.getValue('r')
        p.move(2, (a.x + r.x) / 2, (a.y + r.y) / 2)
        assertEquals(1.5f, p.typed(p.strokes.indexOfFirst { it.keys == "arae" }), 0.01f)
        assertEquals(2, p.next)
        p.move(2, 'r')
        assertEquals(3, p.next)
        assertFalse(p.isDone)
    }

    @Test fun `a lift in the middle of a swipe starts again`() {
        val p = practice("what")
        p.down(1, 'w'); p.up(1)
        assertEquals(1, p.mistakes)
        assertEquals(0, p.next)
        type(p)
        assertTrue(p.isDone)
    }

    @Test fun `a wrong key starts again, but not before the first letter`() {
        val p = practice("this")
        p.down(1, 'm'); p.up(1)
        assertEquals(0, p.mistakes)
        p.down(1, 't'); p.down(2, 'm')
        assertEquals(1, p.mistakes)
        // The finger still down from the failed try counts for nothing.
        p.move(1, 'h'); p.move(1, 'i'); p.up(1)
        assertEquals(0, p.next)
        assertEquals(1, p.mistakes)
    }

    @Test fun `the order counts, with one letter of slack`() {
        val p = practice("world")
        p.down(2, 'o')
        assertEquals(0, p.next)
        p.down(1, 'w')
        // l waits for r, though the finger is there already.
        p.move(2, 'l')
        assertEquals(2, p.next)
        p.move(1, 'r')
        assertEquals(4, p.next)
        p.move(1, 'd'); p.up(1)
        assertFalse(p.isDone)
        p.up(2)
        assertTrue(p.isDone)
    }

    @Test fun `a near miss counts, the next key over does not`() {
        val p = practice("a")
        p.down(1, 'a', 95f); p.up(1)
        assertFalse(p.isDone)
        p.down(1, 'a', 70f); p.up(1)
        assertTrue(p.isDone)
    }
}
