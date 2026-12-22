package org.futo.inputmethod.latin.tapswipe

import kotlin.math.hypot

/**
 * How to type a word with two thumbs, for "Show me how" in the word menu: the cheapest way to share its
 * letters between the thumbs. A stroke costs 1, so swipes win over taps. A thumb may cross the middle
 * a little ("thi" of "this"), and may tap while the other swipes ("r" and "z" of "chorizo").
 *
 * The costs were fitted to the strokes of recorded typing tests: docs/decisions.md, 2026-12-22.
 */
object TapSwipeHowTo {
    /** [at]: the places of [keys] in the typed letters, which is also when each is reached. */
    class Stroke(@JvmField val left: Boolean, @JvmField val keys: String, @JvmField val at: List<Int>) {
        val isSwipe: Boolean get() = keys.length > 1
    }

    /** Per key past the middle of the keyboard. */
    private const val REACH = 0.8f
    /** Per key of swiping. */
    private const val TRAVEL = 0.2f
    /** Per tap the other thumb makes during a swipe. */
    private const val TAP_DURING = 0.6f
    /** A thumb starts a stroke right after its own last one, though it could have swiped on. */
    private const val SAME_THUMB = 0.2f

    private const val MIDDLE = 4.5f
    private val PLACES: Map<Char, Pair<Float, Float>> = buildMap {
        listOf("qwertyuiop" to 0f, "asdfghjkl'" to 0.5f, "zxcvbnm" to 1.5f).forEachIndexed { row, (keys, indent) ->
            keys.forEachIndexed { i, c -> put(c, i + indent to row.toFloat()) }
        }
    }

    /** What a thumb did last: a key, the stroke it was part of. */
    private data class Thumb(val key: Char, val stroke: Int)
    /** [last]: the thumb of the last letter (0 left, 1 right). [taps]: taps since the other thumb's letter. */
    private data class State(val last: Int, val left: Thumb?, val right: Thumb?, val taps: Int)
    private class Plan(val cost: Float, val strokes: List<Stroke>)

    fun strokes(word: String): List<Stroke> {
        val letters = word.lowercase().filter { it in PLACES }
        if (letters.isEmpty()) return emptyList()
        var plans = mapOf(State(-1, null, null, 0) to Plan(0f, emptyList()))
        letters.forEachIndexed { i, c ->
            val next = LinkedHashMap<State, Plan>()
            fun add(thumb: Int, mine: Thumb, other: Thumb?, taps: Int, cost: Float, strokes: List<Stroke>) {
                val state = if (thumb == 0) State(0, mine, other, taps) else State(1, other, mine, taps)
                if (cost < (next[state]?.cost ?: Float.MAX_VALUE)) next[state] = Plan(cost, strokes)
            }
            for ((s, plan) in plans) for (thumb in 0..1) {
                val same = thumb == s.last
                val mine = if (thumb == 0) s.left else s.right
                val other = if (thumb == 0) s.right else s.left
                val cost = plan.cost + reach(c, thumb)
                add(thumb, Thumb(c, plan.strokes.size), other, if (same) s.taps + 1 else 1,
                    cost + 1 + (if (same) SAME_THUMB else 0f), plan.strokes + Stroke(thumb == 0, c.toString(), listOf(i)))
                // A double letter needs a second stroke: the decoder reads one pass over a key as one letter.
                if (mine == null || mine.key == c) continue
                val old = plan.strokes[mine.stroke]
                val longer = plan.strokes.toMutableList()
                longer[mine.stroke] = Stroke(old.left, old.keys + c, old.at + i)
                // The other thumb only taps during a swipe, so its own stroke ends here.
                add(thumb, Thumb(c, mine.stroke), null, 0,
                    cost + travel(mine.key, c) + (if (same) 0f else TAP_DURING * s.taps), longer)
            }
            plans = next
        }
        return plans.values.minByOrNull { it.cost }!!.strokes
    }

    private fun reach(c: Char, thumb: Int): Float {
        val x = PLACES.getValue(c).first
        return REACH * maxOf(0f, if (thumb == 0) x - MIDDLE else MIDDLE - x)
    }

    private fun travel(a: Char, b: Char): Float {
        val (ax, ay) = PLACES.getValue(a)
        val (bx, by) = PLACES.getValue(b)
        return TRAVEL * hypot(ax - bx, ay - by)
    }

    /** "Left taps c, right swipes h-o-i-o while left taps r, z". */
    fun describe(strokes: List<Stroke>): String {
        val told = HashSet<Stroke>()
        return strokes.mapNotNull { s ->
            if (!told.add(s)) return@mapNotNull null
            val during = strokes.filter { !it.isSwipe && it.at[0] > s.at.first() && it.at[0] < s.at.last() }
            told.addAll(during)
            say(s) + if (during.isEmpty()) "" else
                " while " + thumb(during[0]) + " taps " + during.joinToString(", ") { it.keys }
        }.joinToString(", ").replaceFirstChar { it.uppercaseChar() }
    }

    private fun thumb(s: Stroke) = if (s.left) "left" else "right"
    private fun say(s: Stroke) = thumb(s) + (if (s.isSwipe) " swipes " else " taps ") + s.keys.toList().joinToString("-")
}
