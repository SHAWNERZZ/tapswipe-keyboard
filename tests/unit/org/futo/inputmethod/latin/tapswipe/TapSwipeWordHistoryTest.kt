package org.futo.inputmethod.latin.tapswipe

import org.futo.inputmethod.latin.tapswipe.TapSwipeWordHistory.Option
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TapSwipeWordHistoryTest {
    private val h = TapSwipeWordHistory()
    private var field = ""

    private fun ring(vararg w: String) = w.map { Option(it) }

    private fun type(text: String, vararg readings: List<Option>) {
        field = text
        h.update(0, field)
        h.attach(readings.toList(), field.length)
    }

    private fun strip() = h.chips().joinToString(" ") { c ->
        val t = if (c.peck) "+" + c.text else c.text
        if (c.below == null) t else "${c.above ?: ""}/$t/${c.below}".replace(' ', '_')
    }

    /** Rolls the chip that reads [chip] and makes the change in the field, as the keyboard does. */
    private fun roll(chip: String, up: Boolean = true) {
        val w = h.chips().last { it.word?.text == chip }.word!!
        val e = h.roll(w, up)!!
        assertEquals(e.old, field.substring(e.start, e.end))
        field = field.replaceRange(e.start, e.end, e.text)
        h.applied(e)
        h.update(0, field)
    }

    private val chorizo = listOf(Option("do"), Option("chorizo", peck = true, covers = 3), Option("so"))

    @Test fun `three swipes up come back to the start`() {
        type("this but", ring("this", "thus"), ring("but", "bit", "buy"))
        assertEquals("/this/thus buy/but/bit", strip())
        roll("but"); assertEquals("this bit", field); assertEquals("/this/thus but/bit/buy", strip())
        roll("bit"); assertEquals("this buy", field)
        roll("buy"); assertEquals("this but", field); assertEquals("/this/thus buy/but/bit", strip())
        roll("but", up = false); assertEquals("this buy", field)
    }

    @Test fun `an earlier word rolls and later words keep their readings`() {
        type("a test, but no", ring("a"), ring("test", "tested"), ring("but", "bit"), ring("no", "on"))
        roll("test"); assertEquals("a tested, but no", field)
        assertEquals("a /tested,/test /but/bit /no/on", strip())
        roll("no"); roll("but"); assertEquals("a tested, bit on", field)
    }

    @Test fun `a Peck reading replaces the words it covers and gives them back`() {
        type("but or I do", ring("but", "bit"), ring("or", "of"), ring("I"), chorizo)
        assertEquals(listOf(false, true, true, true), h.chips().map { it.covered })
        roll("do"); assertEquals("but chorizo", field)
        assertEquals("/but/bit or_I_do/+chorizo/or_I_so", strip())
        roll("chorizo"); assertEquals("but or I so", field)
        roll("or"); assertEquals("but of I so", field)
        roll("so"); assertEquals("but of I do", field)
        roll("do"); roll("but"); assertEquals("bit chorizo", field)
        roll("chorizo", up = false); assertEquals("bit of I do", field)
        assertEquals("/bit/but /of/or I so/do/chorizo", strip())
    }

    @Test fun `readings that cover different numbers of words`() {
        type("we can any more", ring("we"), ring("can", "van"), ring("any", "an"),
            listOf(Option("more"), Option("canymore", true, 3), Option("anymore", covers = 2)))
        roll("more"); assertEquals("we canymore", field)
        roll("canymore"); assertEquals("we can anymore", field)
        roll("can"); assertEquals("we van anymore", field)
        roll("anymore"); assertEquals("we van any more", field)
        roll("more", up = false); assertEquals("we van anymore", field)
        roll("anymore", up = false); assertEquals("we canymore", field)
        roll("canymore", up = false); assertEquals("we van any more", field)
        assertEquals("we /van/can /any/an anymore/more/canymore", strip())
    }

    @Test fun `a reading of two words is one chip`() {
        type("i plans", ring("i"), listOf(Option("plans"), Option("plan b", true), Option("plane")))
        roll("plans"); assertEquals("i plan b", field); assertEquals("i plans/+plan_b/plane", strip())
        roll("plan b"); assertEquals("i plane", field)
    }

    @Test fun `typing on keeps readings, a hand edit drops only its word`() {
        type("this test", ring("this", "thus"), ring("test", "text"))
        type("this test, and", ring("and", "ans"))
        assertEquals("/this/thus /test,/text /and/ans", strip())
        type("this tent, and"); assertEquals("/this/thus tent, /and/ans", strip())
        type("so this tent, and"); assertEquals("so /this/thus tent, /and/ans", strip())
        type("so this tent, and1"); assertEquals("so /this/thus tent, and1", strip())
    }

    @Test fun `a cleared field forgets`() {
        type("this", ring("this", "thus")); type(""); assertTrue(h.isEmpty)
        type("this"); assertEquals("this", strip())
    }

    @Test fun `a window that moves keeps the words in it`() {
        h.update(100, "this is a test"); h.attach(listOf(ring("a", "s"), ring("test", "text")), 114)
        h.update(105, "is a test but"); assertEquals("is /a/s /test/text but", strip())
        h.update(100, "this is a test but"); assertEquals("this is /a/s /test/text but", strip())
    }

    @Test fun `attach stops where the text differs, and allows punctuation and capitals`() {
        type("Hello there. yes", ring("xx", "y"), ring("hello", "jello"), ring("there", "three"), ring("yes", "yea"))
        assertEquals("/Hello/jello /there./three /yes/yea", strip())
        type("nothere", ring("there", "three")); assertEquals("nothere", strip())
    }

    @Test fun `a reading that covers more words than there are is skipped`() {
        type("do", chorizo)
        roll("do"); assertEquals("so", field)
        assertNull(h.find(0, "do")); assertNotNull(h.find(0, "so"))
    }

    @Test fun `a finished word loses its Peck reading and gets the next one`() {
        val ring = chorizo + Option("to")
        type("or I do", ring("or"), ring("I"), ring)
        assertEquals("or I so/do/chorizo", strip())
        assertTrue(h.dropPecks()); assertEquals("or I to/do/so", strip())
        assertTrue(h.chips().none { it.covered })
        roll("do"); roll("so"); assertEquals("or I to", field)
        type("or I do", ring("or"), ring("I"), ring)
        roll("do"); roll("chorizo"); assertEquals("or I so", field)
        assertTrue(h.dropPecks()); assertEquals("or I do/so/to", strip())
    }

    @Test fun `a chosen Peck reading stays and can be undone`() {
        type("or I do", ring("or"), ring("I"), chorizo)
        roll("do"); assertEquals("chorizo", field)
        assertTrue(!h.dropPecks())
        roll("chorizo", up = false); assertEquals("or I do", field)
    }

    @Test fun `a banned word gives way to the next reading, and undo brings it back`() {
        type("test a test", ring("test", "text", "rest", "tent"), ring("a"), ring("test", "text", "rest", "tent"))
        val w = h.chips().last().word!!
        val was = w.shown
        val e = h.ban("Test", w)!!
        field = field.replaceRange(e.start, e.end, e.text); h.applied(e); h.update(0, field)
        assertEquals("test a text", field)
        assertEquals("rest/test/text a tent/text/rest", strip())
        val u = h.unban("Test", w, was)!!
        field = field.replaceRange(u.start, u.end, u.text); h.applied(u)
        assertEquals("test a test", field)
        assertEquals("rest/test/text a rest/test/text", strip())
    }

    @Test fun `a banned word with no other reading stays`() {
        type("test", ring("test"))
        assertNull(h.ban("test", h.chips()[0].word))
        assertEquals("test", strip())
    }

    @Test fun `words with their context`() {
        assertEquals(listOf("I" to null, "am" to "I", "Go" to null, "on" to "Go"),
            TapSwipeWordHistory.wordsWithContext("I am. Go on"))
    }
}
