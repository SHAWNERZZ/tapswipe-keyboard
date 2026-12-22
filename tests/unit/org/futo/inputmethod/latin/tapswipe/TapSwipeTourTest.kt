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
        val mix = TapSwipeHowTo.strokes(Lesson.MIX.practice!!)
        assertTrue(mix.any { it.isSwipe } && mix.any { !it.isSwipe })
        val two = TapSwipeHowTo.strokes(Lesson.TWO.practice!!)
        assertEquals(setOf(true, false), two.filter { it.isSwipe }.map { it.left }.toSet())
        val during = TapSwipeHowTo.strokes(Lesson.DURING.practice!!)
        assertTrue(during.any { s -> during.any { t -> !t.isSwipe && t.left != s.left && t.at[0] > s.at.first() && t.at[0] < s.at.last() } })
    }

    @Test fun aLessonIsDoneWhenTheTextSaysSo() {
        assertTrue(Lesson.SENTENCE.reached("Oops this is what we want."))
        assertFalse(Lesson.SENTENCE.reached("This is what we"))
        assertTrue(Lesson.BACKSPACE_UP.reached("We like "))
        assertFalse(Lesson.BACKSPACE_UP.reached(Lesson.BACKSPACE_UP.start))
        assertTrue(Lesson.CAPITAL.reached("We met Rose"))
        assertTrue(Lesson.CAPITAL.reached("We met Rise"))
        assertFalse(Lesson.CAPITAL.reached("We met rose"))
        assertTrue(Lesson.PECK.reached("Zorbo "))
        assertFalse(Lesson.PECK.reached("Azorbo"))
        assertTrue(Lesson.COMMA.reached("Yes, we do"))
        assertTrue(Lesson.APOSTROPHE.reached("Rose's dog"))
        assertFalse(Lesson.APOSTROPHE.reached("Roses dog"))
        assertFalse(Lesson.ROLL.reached("We like this"))
    }
}
