package org.futo.inputmethod.latin.tapswipe

/**
 * How to type a word with two thumbs, for "Show me how" in the word menu. Keys left of the middle
 * belong to the left thumb. Letters in a row for one thumb are one swipe; a single letter is a tap. A
 * letter twice in a row starts a new stroke.
 */
object TapSwipeHowTo {
    class Stroke(@JvmField val left: Boolean, @JvmField val keys: String)

    private const val LEFT = "qwertasdfgzxcvb"

    fun strokes(word: String): List<Stroke> {
        val out = ArrayList<Stroke>()
        for (c in word.lowercase()) {
            if (c !in 'a'..'z' && c != '\'') continue
            val left = c in LEFT
            val last = out.lastOrNull()
            if (last != null && last.left == left && last.keys.last() != c) out[out.size - 1] = Stroke(left, last.keys + c)
            else out.add(Stroke(left, c.toString()))
        }
        return out
    }

    /** "Left taps t, right swipes h-o". */
    fun describe(strokes: List<Stroke>): String = strokes.joinToString(", ") {
        (if (it.left) "left" else "right") + (if (it.keys.length > 1) " swipes " else " taps ") + it.keys.toList().joinToString("-")
    }.replaceFirstChar { it.uppercaseChar() }
}
