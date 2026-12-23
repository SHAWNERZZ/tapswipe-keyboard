package org.futo.inputmethod.latin.tapswipe

import org.futo.inputmethod.latin.tapswipe.TapSwipeTour.Feature
import org.futo.inputmethod.latin.tapswipe.TapSwipeTour.Lesson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TapSwipeTourTest {
    /** The pages a user sees who says yes only to [yes]. */
    private fun walk(yes: Set<Feature>): List<TapSwipeTour.Page> {
        val seen = ArrayList<TapSwipeTour.Page>()
        var i = 0
        while (i < TapSwipeTour.PAGES.size) { seen.add(TapSwipeTour.PAGES[i]); i = TapSwipeTour.next(i) { it in yes } }
        return seen
    }

    @Test fun yesToAllShowsEveryPage() = assertEquals(TapSwipeTour.PAGES, walk(Feature.entries.toSet()))

    @Test fun noToTheInputModelEndsTheTour() = assertEquals(1, walk(emptySet()).size)

    @Test fun noSkipsTheLessonButNotTheNextQuestion() {
        val pages = walk(setOf(Feature.MODE, Feature.SPACELESS))
        assertFalse(pages.any { it.lesson in listOf(Lesson.ROLL, Lesson.COMMA, Lesson.BACKSPACE_UP, Lesson.APOSTROPHE, Lesson.ENTER) || it.assign })
        assertEquals(Feature.entries.toSet(), pages.mapNotNull { it.ask }.toSet())
        assertTrue(pages.any { it.lesson == Lesson.SENTENCE })
    }

    @Test fun theStripIsNotOfferedWithoutSpacelessTyping() =
        assertFalse(walk(Feature.entries.toSet() - Feature.SPACELESS).any { it.ask == Feature.STRIP || it.lesson == Lesson.ROLL })

    @Test fun eachFeatureIsAskedBeforeItsLessons() = TapSwipeTour.PAGES.forEachIndexed { i, p ->
        assertTrue(p.needs.all { f -> TapSwipeTour.PAGES.take(i).any { it.ask == f } || i == 0 })
    }

    @Test fun backGoesTheSameWay() {
        val on = { f: Feature -> f != Feature.ENTER }
        var i = 0
        while (true) { val n = TapSwipeTour.next(i, on); if (n >= TapSwipeTour.PAGES.size) break
            assertEquals(i, TapSwipeTour.previous(n, on)); i = n }
    }

    @Test fun eachPracticeWordShowsWhatItsLessonSays() {
        val mix = Lesson.MIX.steps().single().strokes
        assertTrue(mix.any { it.isSwipe } && mix.any { !it.isSwipe })
        assertEquals(listOf("ni", "ce"), Lesson.TWO.steps().single().strokes.map { it.keys })
        val during = Lesson.DURING.steps().single().strokes
        assertTrue(during.any { s -> during.any { t -> !t.isSwipe && t.left != s.left && t.at[0] > s.at.first() && t.at[0] < s.at.last() } })
    }

    @Test fun theRepliesReadAsMeant() {
        val replies = Lesson.entries.associateWith { it.steps(0 to "?").last().after }
        assertEquals("Party", replies[Lesson.MIX])
        assertEquals("How are you", replies[Lesson.SENTENCE])
        assertEquals("On Friday", replies[Lesson.CAPITAL])
        assertEquals("Jaxon", replies[Lesson.PECK])
        assertEquals("See you soon", replies[Lesson.ROLL])
        assertEquals("Here", replies[Lesson.BACKSPACE])
        assertEquals("See you there", replies[Lesson.BACKSPACE_UP])
        assertEquals("Yes, please", replies[Lesson.COMMA])
        assertEquals("Let's go", replies[Lesson.APOSTROPHE])
        assertEquals("Lunch?", replies[Lesson.ENTER])
    }

    /** The keyboard takes the comma pull only near V (NintypeGestures). */
    @Test fun theCommaIsPulledFromV() = assertEquals('v', Lesson.COMMA.steps()[1].strokes.single().keys[0])

    @Test fun eachStepGoesOnFromTheOneBefore() = Lesson.entries.forEach { l ->
        for (spaces in listOf(false, true)) l.steps(0 to "?", spaces).zipWithNext { a, b -> assertEquals(a.after, b.before) }
    }

    @Test fun theTextGrowsLetterByLetter() {
        val friday = Lesson.CAPITAL.steps().last()
        assertEquals(listOf("On", "On F", "On Fr", "On Friday"), listOf(0, 1, 2, 6).map { friday.text(it) })
        val slip = Lesson.BACKSPACE.steps()
        assertEquals(listOf("Hete", "Hete", "H"), listOf(slip[0].text(4), slip[1].text(0), slip[1].text(1)))
    }

    @Test fun theSpaceBarIsShownOnlyWithoutSpacelessTyping() {
        fun taps(spaces: Boolean) = Lesson.APOSTROPHE.steps(spaces = spaces).count { it.strokes[0].keys == " " }
        assertEquals(0, taps(false))
        assertEquals(1, taps(true))
        assertEquals("Let's go", Lesson.APOSTROPHE.steps(spaces = true).last().after)
    }

    /** A tap must not count as the flick, and a tap at the end of a wide key is on the key. */
    @Test fun aFlickIsNotATap() {
        val step = Lesson.PECK.steps().first()
        val keys = mapOf(' ' to TapSwipePractice.Point(500f, 0f, 150f), TapSwipeScript.SPACE_DOWN to TapSwipePractice.Point(500f, 100f, 150f))
        val p = TapSwipePractice(step.strokes, keys, 100f, 100f)
        p.down(1, 640f, 0f); p.up(1)
        assertFalse(p.isDone)
        assertEquals(1, p.mistakes)
        p.down(1, 640f, 0f); p.move(1, 645f, 80f); p.up(1)
        assertTrue(p.isDone)
    }
}
