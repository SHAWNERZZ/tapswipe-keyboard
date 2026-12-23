package org.futo.inputmethod.latin.tapswipe

/**
 * What a lesson of the tour types, step by step, for the player of "Show me how". A step is a word, or one
 * press, flick or roll. Keys without a letter have a sign of their own here.
 */
object TapSwipeScript {
    const val SHIFT = '⇧'
    const val SPACE = ' '
    const val DELETE = '⌫'
    const val ENTER = '↵'
    /** Not keys but places: where a flick down off the space bar, a flick up off backspace and a pull from V end. */
    const val SPACE_DOWN = '▽'
    const val DELETE_UP = '△'
    const val COMMA_END = '▾'
    private const val ENTER_OUT = 0xE010
    /** The place next to the enter key in the direction at [slot] of [EnterFlicks.SLOT_ORDER]. */
    fun enterOut(slot: Int): Char = (ENTER_OUT + slot).toChar()

    /**
     * [strokes]: as in [TapSwipeHowTo]. The text goes from [before] to [after]: letter by letter when it
     * types a word, else at its end. [ring]: no strokes, but a roll of the last word on the strip, from the
     * second reading to the last.
     */
    class Step(@JvmField val strokes: List<TapSwipeHowTo.Stroke>, @JvmField val before: String, @JvmField val after: String,
               @JvmField val isWord: Boolean = false, @JvmField val ring: List<String>? = null) {
        private val letters = strokes.sumOf { it.keys.length }

        /** The text when [n] keys are reached. */
        fun text(n: Int): String = when {
            n >= letters && ring == null -> after
            isWord && n > 0 -> after.dropLast(letters - n)
            else -> before
        }
    }

    /** [spaces]: spaceless typing is off, so the space bar comes between words. */
    class Builder(start: String, private val spaces: Boolean) {
        val steps = ArrayList<Step>()
        private var text = start
        private var shift = false

        /** Types [word] with the strokes of the guide. [glue]: goes on in the last word. */
        fun word(word: String, glue: Boolean = false) {
            if (spaces && !glue && text.lastOrNull()?.isLetter() == true) press(false, "$SPACE", "$text ")
            val shown = if (shift || text.isEmpty()) word.replaceFirstChar { it.uppercaseChar() } else word
            shift = false
            add(TapSwipeHowTo.strokes(word), text + (if (glue || text.isEmpty() || text.endsWith(" ")) "" else " ") + shown, isWord = true)
        }
        /** Every letter its own tap, each thumb on its side: Peck mode. */
        fun peck(word: String) {
            val shown = if (text.isEmpty()) word else " $word"
            add(word.lowercase().mapIndexed { i, c -> TapSwipeHowTo.Stroke(c in "qwertasdfgzxcvb", c.toString(), listOf(i)) },
                text + shown, isWord = true)
        }
        fun shift() { shift = true; press(true, "$SHIFT", text) }
        fun backspace(after: String) = press(false, "$DELETE", after)
        fun deleteWord(after: String) = press(false, "$DELETE$DELETE_UP", after)
        fun peckMode() = press(false, "$SPACE$SPACE_DOWN", text)
        fun comma() = press(true, "v$COMMA_END", "$text,")
        fun enterFlick(slot: Int, sign: String) = press(false, "$ENTER${enterOut(slot)}", text + sign)
        fun roll(ring: List<String>) {
            val before = text
            text = text.dropLast(ring[1].length) + ring.last()
            steps.add(Step(emptyList(), before, text, ring = ring))
        }

        private fun press(left: Boolean, keys: String, after: String) =
            add(listOf(TapSwipeHowTo.Stroke(left, keys, keys.indices.toList())), after, false)
        private fun add(strokes: List<TapSwipeHowTo.Stroke>, after: String, isWord: Boolean) {
            steps.add(Step(strokes, text, after, isWord))
            text = after
        }
    }

    fun build(start: String, spaces: Boolean, script: Builder.() -> Unit): List<Step> = Builder(start, spaces).apply(script).steps
}
