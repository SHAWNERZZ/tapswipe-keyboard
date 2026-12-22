package org.futo.inputmethod.latin.tapswipe

/**
 * The tour for new users: for each feature a page that shows it and asks whether to turn it on, then the
 * lessons that need it. "No" skips those lessons. Drawn by uix/settings/pages/TapSwipeTutorial.kt.
 */
object TapSwipeTour {
    /** What the tour offers. Each is one setting; the page file names it. */
    enum class Feature { MODE, TRAILS, SPACELESS, STRIP, BACKSPACE_UP, COMMA, APOSTROPHE, ENTER, GEOMETRY, MASTER }

    /**
     * [practice]: the word to type as "Show me how" shows it. Otherwise [prompt] is the text to type, and
     * [start] what the field holds at first.
     */
    enum class Lesson(@JvmField val practice: String? = null, @JvmField val prompt: String? = null, @JvmField val start: String = "") {
        /** A swipe and a tap in one word. */
        MIX(practice = "this"),
        /** Both thumbs swipe. */
        TWO(practice = "what"),
        /** One thumb taps while the other swipes. */
        DURING(practice = "chorizo"),
        CAPITAL(prompt = "we met Rose"),
        /** A word no dictionary has. */
        PECK(prompt = "zorbo"),
        /** A word of the user's own, typed and taken back stroke by stroke. */
        BACKSPACE,
        SENTENCE(prompt = "this is what we want"),
        /** Another reading from the strip. */
        ROLL(prompt = "we like this"),
        BACKSPACE_UP(prompt = "We like", start = "We like chocolate"),
        COMMA(prompt = "yes, we do"),
        APOSTROPHE(prompt = "Rose's dog"),
        /** Not one text: whatever the user put on the enter key. */
        ENTER;

        /** Whether [text] does what the lesson asks. [practice], [ROLL], [BACKSPACE] and [ENTER] are not told by it alone. */
        fun reached(text: String): Boolean = when (this) {
            // About Shift, not about the name: "Rise" is as good. The first word gets its capital by itself.
            CAPITAL -> Regex("\\w \\p{Lu}") in text
            // A slip before the right words does not matter.
            SENTENCE, PECK -> (" " + plain(text)).endsWith(" $prompt")
            BACKSPACE_UP -> text.trim() == prompt
            COMMA -> ',' in text
            APOSTROPHE -> Regex("\\w['’]s\\b") in text
            else -> false
        }
    }

    /** One page: a question ([ask]), a [lesson], or the choice of what the enter key swipes type. */
    class Page(@JvmField val ask: Feature? = null, @JvmField val lesson: Lesson? = null, @JvmField val assign: Boolean = false,
               @JvmField val needs: Set<Feature> = setOf(Feature.MODE))

    private fun ask(f: Feature, vararg needs: Feature) = Page(ask = f, needs = needs.toSet())
    private fun lesson(l: Lesson, vararg needs: Feature) = Page(lesson = l, needs = needs.toSet() + Feature.MODE)

    @JvmField val PAGES: List<Page> = listOf(
        ask(Feature.MODE),
        lesson(Lesson.MIX), lesson(Lesson.TWO), lesson(Lesson.DURING),
        ask(Feature.SPACELESS, Feature.MODE), lesson(Lesson.SENTENCE, Feature.SPACELESS),
        lesson(Lesson.CAPITAL), lesson(Lesson.PECK),
        ask(Feature.STRIP, Feature.MODE, Feature.SPACELESS), lesson(Lesson.ROLL, Feature.STRIP, Feature.SPACELESS),
        lesson(Lesson.BACKSPACE),
        ask(Feature.BACKSPACE_UP, Feature.MODE), lesson(Lesson.BACKSPACE_UP, Feature.BACKSPACE_UP),
        ask(Feature.TRAILS, Feature.MODE),
        ask(Feature.COMMA, Feature.MODE), lesson(Lesson.COMMA, Feature.COMMA),
        ask(Feature.APOSTROPHE, Feature.MODE), lesson(Lesson.APOSTROPHE, Feature.APOSTROPHE),
        ask(Feature.ENTER, Feature.MODE), Page(assign = true, needs = setOf(Feature.MODE, Feature.ENTER)),
        lesson(Lesson.ENTER, Feature.ENTER),
        ask(Feature.GEOMETRY, Feature.MODE),
        ask(Feature.MASTER, Feature.MODE),
    )

    /** The page after [from], or the one before it, that fits what is [on]. [PAGES].size: the end. */
    fun next(from: Int, on: (Feature) -> Boolean): Int =
        (from + 1 until PAGES.size).firstOrNull { i -> PAGES[i].needs.all(on) } ?: PAGES.size
    fun previous(from: Int, on: (Feature) -> Boolean): Int =
        (from - 1 downTo 0).firstOrNull { i -> PAGES[i].needs.all(on) } ?: 0

    private fun plain(text: String) = text.lowercase().map { if (it.isLetter() || it == '\'') it else ' ' }
        .joinToString("").trim().replace(Regex(" +"), " ")
}
