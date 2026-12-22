package org.futo.inputmethod.latin.tapswipe

/**
 * How to type a word with two thumbs, for "Show me how" in the word menu: the cheapest way to share its
 * letters between the thumbs. There are no rules per word, only costs:
 * - Each stroke costs, so swipes win over taps. A third stroke costs more: two swipes are the fastest.
 * - A swipe is cheap while the other thumb rests. When the thumbs take turns, each hop costs by its
 *   length and by the wait. So letters close together join up ("wa" and "ht" of "what"), and
 *   letters far apart are taps ("c", "r", "z" of "chorizo").
 * - A thumb that has swiped pays extra to start again, so its short swipes nearby become one ("arae" of
 *   "garbage").
 * - A thumb may cross the middle a little ("thi" of "this").
 *
 * The costs were fitted to examples and recorded typing tests: docs/decisions.md, 2026-12-22.
 */
object TapSwipeHowTo {
    /** [at]: the places of [keys] in the typed letters, which is also when each is reached. */
    class Stroke(@JvmField val left: Boolean, @JvmField val keys: String, @JvmField val at: List<Int>) {
        val isSwipe: Boolean get() = keys.length > 1
    }

    /** Times the square of the keys past the middle of the keyboard. */
    private const val REACH = 1f
    /** Times the square of the keys to the next letter, while the other thumb rests. */
    private const val HOP = 0.08f
    /** The same, when the other thumb typed in between. */
    private const val HOP_BETWEEN = 0.12f
    /** Per letter the other thumb typed in between. */
    private const val WAIT = 0.4f
    /** A thumb lifts and lands again, though it could have swiped on. */
    private const val SAME_THUMB = 1f
    /** A thumb starts another stroke after a swipe. */
    private const val AFTER_SWIPE = 0.4f
    /** The word needs more than two strokes. */
    private const val THIRD_STROKE = 0.3f

    private const val MIDDLE = 4.5f
    private val PLACES: Map<Char, Pair<Float, Float>> = buildMap {
        listOf("qwertyuiop" to 0f, "asdfghjkl'" to 0.5f, "zxcvbnm" to 1.5f).forEachIndexed { row, (keys, indent) ->
            keys.forEachIndexed { i, c -> put(c, i + indent to row.toFloat()) }
        }
    }

    /** What a thumb did last: a key, and the stroke it was part of. [swiped]: it has made a swipe. */
    private data class Thumb(val key: Char, val stroke: Int, val swiped: Boolean)
    /** [last]: the thumb of the last letter (0 left, 1 right). [run]: letters that thumb typed in a row. */
    private data class State(val last: Int, val left: Thumb?, val right: Thumb?, val run: Int, val strokes: Int)
    private class Plan(val cost: Float, val strokes: List<Stroke>)

    fun strokes(word: String): List<Stroke> {
        val letters = word.lowercase().filter { it in PLACES }
        if (letters.isEmpty()) return emptyList()
        var plans = mapOf(State(-1, null, null, 0, 0) to Plan(0f, emptyList()))
        letters.forEachIndexed { i, c ->
            val next = LinkedHashMap<State, Plan>()
            for ((s, plan) in plans) for (thumb in 0..1) {
                val same = thumb == s.last
                val mine = if (thumb == 0) s.left else s.right
                val other = if (thumb == 0) s.right else s.left
                fun add(stroke: Int, swiped: Boolean, cost: Float, strokes: List<Stroke>) {
                    val now = Thumb(c, stroke, swiped)
                    val state = State(thumb, if (thumb == 0) now else other, if (thumb == 0) other else now,
                        if (same) s.run + 1 else 1, minOf(strokes.size, 3))
                    val best = next[state]
                    if (best == null || cost < best.cost - 1e-5f) next[state] = Plan(cost, strokes)
                }
                val cost = plan.cost + REACH * square(maxOf(0f, past(c, thumb)))
                val swiped = mine?.swiped == true
                add(plan.strokes.size, swiped, cost + 1 + (if (same) SAME_THUMB else 0f) + (if (swiped) AFTER_SWIPE else 0f) +
                    (if (plan.strokes.size == 2) THIRD_STROKE else 0f),
                    plan.strokes + Stroke(thumb == 0, c.toString(), listOf(i)))
                // A double letter needs a second stroke: the decoder reads one pass over a key as one letter.
                if (mine == null || mine.key == c) continue
                // Both thumbs are down: they must not cross.
                if (!same && other != null && maxOf(past(mine.key, thumb), past(c, thumb)) >= past(other.key, thumb)) continue
                val old = plan.strokes[mine.stroke]
                val longer = plan.strokes.toMutableList()
                longer[mine.stroke] = Stroke(old.left, old.keys + c, old.at + i)
                val hop = hopSquared(mine.key, c)
                add(mine.stroke, true, cost + if (same) HOP * hop else HOP_BETWEEN * hop + WAIT * s.run, longer)
            }
            plans = next
        }
        return plans.values.minByOrNull { it.cost }!!.strokes
    }

    private fun square(x: Float) = x * x

    /** How far [c] is past the middle for this thumb; less than 0 on its own side. */
    private fun past(c: Char, thumb: Int): Float =
        (PLACES.getValue(c).first - MIDDLE) * (if (thumb == 0) 1 else -1)

    private fun hopSquared(a: Char, b: Char): Float {
        val (ax, ay) = PLACES.getValue(a)
        val (bx, by) = PLACES.getValue(b)
        return square(ax - bx) + square(ay - by)
    }

    /** "Left taps c, right swipes h-o-i-o while left taps r, z"; "left swipes w-a while right swipes h-t". */
    fun describe(strokes: List<Stroke>): String {
        val told = HashSet<Stroke>()
        return strokes.mapNotNull { s ->
            if (!told.add(s)) return@mapNotNull null
            val during = strokes.filter { it !in told && it.at[0] > s.at.first() && it.at[0] < s.at.last() }
            told.addAll(during)
            say(s) + if (during.isEmpty()) "" else " while " + if (during.none { it.isSwipe })
                thumb(during[0]) + " taps " + during.joinToString(", ") { it.keys } else during.joinToString(" and ") { say(it) }
        }.joinToString(", ").replaceFirstChar { it.uppercaseChar() }
    }

    private fun thumb(s: Stroke) = if (s.left) "left" else "right"
    private fun say(s: Stroke) = thumb(s) + (if (s.isSwipe) " swipes " else " taps ") + s.keys.toList().joinToString("-")
}
