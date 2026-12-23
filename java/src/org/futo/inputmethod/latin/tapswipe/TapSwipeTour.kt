package org.futo.inputmethod.latin.tapswipe

/**
 * The tour for new users: for each feature a page that shows it and asks whether to turn it on, then the
 * lessons that need it. "No" skips those lessons. Drawn by uix/settings/pages/TapSwipeTutorial.kt.
 */
object TapSwipeTour {
    /** What the tour offers. Each is one setting; the page file names it. */
    enum class Feature { MODE, TRAILS, SPACELESS, STRIP, BACKSPACE_UP, COMMA, APOSTROPHE, ENTER, GEOMETRY, MASTER }

    /**
     * One reply in a chat with a friend, typed on the real keys as the player shows it. [said]: what the
     * friend wrote. The examples are English, as spaceless typing is.
     */
    enum class Lesson(@JvmField val said: String, private val script: TapSwipeScript.Builder.() -> Unit, private val start: String = "") {
        /** A tap and a swipe in one word. */
        MIX("What shall we do on Saturday?", { word("party") }),
        /** Both thumbs swipe. */
        TWO("I can make a cake!", { word("nice") }),
        /** One thumb taps while the other swipes. */
        DURING("Want to meet before that?", { word("lunch") }),
        /** Three words, no space. */
        SENTENCE("Hey!", { word("how"); word("are"); word("you") }),
        CAPITAL("When can I call you?", { word("on"); shift(); word("friday") }),
        /** A name the dictionary may not have. */
        PECK("Who else is coming?", { peckMode(); peck("Jaxon") }),
        /** The keyboard read "son". */
        ROLL("I have to go now.", { word("see"); word("you"); word("son"); roll(listOf("sun", "son", "soon")) }),
        /** A slip on t, taken back. */
        BACKSPACE("Where are you?", { word("hete"); backspace("H"); word("ere", glue = true) }),
        BACKSPACE_UP("The party starts at eight.", { deleteWord("See you there") }, start = "See you there maybe"),
        COMMA("Shall I bring some music?", { word("yes"); comma(); word("please") }),
        APOSTROPHE("I'm ready!", { word("let's"); word("go") }),
        ENTER("I'm so hungry.", { word("lunch") });

        /** [sign]: for [ENTER], a slot of [EnterFlicks.SLOT_ORDER] and the sign the user has there. */
        fun steps(sign: Pair<Int, String>? = null, spaces: Boolean = false): List<TapSwipeScript.Step> = TapSwipeScript.build(start, spaces) {
            script()
            if (this@Lesson == ENTER && sign != null) enterFlick(sign.first, sign.second)
        }
    }

    /** One page: a question ([ask]), a [lesson], the choice of what the enter key swipes type, or free typing. */
    class Page(@JvmField val ask: Feature? = null, @JvmField val lesson: Lesson? = null, @JvmField val assign: Boolean = false, @JvmField val free: Boolean = false,
               @JvmField val needs: Set<Feature> = setOf(Feature.MODE))

    private fun ask(f: Feature, vararg needs: Feature) = Page(ask = f, needs = needs.toSet())
    private fun lesson(l: Lesson, vararg needs: Feature) = Page(lesson = l, needs = needs.toSet() + Feature.MODE)

    /** The friend's last message, answered with no help. */
    const val LAST_SAID = "How do you like your new keyboard?"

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
        Page(free = true),
    )

    /** The page after [from], or the one before it, that fits what is [on]. [PAGES].size: the end. */
    fun next(from: Int, on: (Feature) -> Boolean): Int =
        (from + 1 until PAGES.size).firstOrNull { i -> PAGES[i].needs.all(on) } ?: PAGES.size
    fun previous(from: Int, on: (Feature) -> Boolean): Int =
        (from - 1 downTo 0).firstOrNull { i -> PAGES[i].needs.all(on) } ?: 0
}
