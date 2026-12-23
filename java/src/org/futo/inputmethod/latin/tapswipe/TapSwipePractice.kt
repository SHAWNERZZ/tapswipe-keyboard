package org.futo.inputmethod.latin.tapswipe

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Follows the fingers while the user types a word as [strokes] show it ("Show me how", and the
 * lessons of the tour). Nothing is typed into the field. A pause is fine. A wrong key, or a lift in the middle of a
 * swipe, starts the word again.
 *
 * [keys]: the middle of each letter key; [keyWidth] and [keyHeight] in the same unit.
 */
class TapSwipePractice(@JvmField val strokes: List<TapSwipeHowTo.Stroke>, private val keys: Map<Char, Point>,
                       private val keyWidth: Float, private val keyHeight: Float) {
    /** [slack]: how far to each side of the middle still counts as the middle, for wide keys. */
    data class Point(@JvmField val x: Float, @JvmField val y: Float, @JvmField val slack: Float = 0f)

    private val total = strokes.sumOf { it.keys.length }
    /** Keys reached in each stroke. */
    private val reached = IntArray(strokes.size)
    /** The finger on each stroke that is under way: its id and place. */
    private val fingers = HashMap<Long, Pair<Int, Point>>()

    /** Times the word was started again. */
    var mistakes = 0; private set

    /** The first letter that is not reached yet, or the number of letters. */
    val next: Int get() = strokes.indices.filter { reached[it] < strokes[it].keys.length }
        .minOfOrNull { strokes[it].at[reached[it]] } ?: total

    /** Every letter is reached and every finger is up. */
    val isDone: Boolean get() = next == total && fingers.isEmpty()

    /** How much of a stroke is typed: 0 is nothing, 1 its first key, 1.5 half way to the second. */
    fun typed(stroke: Int): Float {
        val n = reached[stroke]
        val keysHere = strokes[stroke].keys
        val finger = fingers.values.find { it.first == stroke }?.second
        if (n == 0 || n == keysHere.length || finger == null) return n.toFloat()
        val a = keys.getValue(keysHere[n - 1])
        val b = keys.getValue(keysHere[n])
        val dx = b.x - a.x
        val dy = b.y - a.y
        val part = ((finger.x - a.x) * dx + (finger.y - a.y) * dy) / (dx * dx + dy * dy)
        return n + part.coerceIn(0f, 1f)
    }

    fun down(finger: Long, x: Float, y: Float) {
        val p = Point(x, y)
        val stroke = strokes.indices.filter { s ->
            reached[s] == 0 && mayReach(strokes[s].at[0]) && distance(p, strokes[s].keys[0]) <= START
        }.minByOrNull { strokes[it].at[0] }
        // Before the first letter, a wrong key loses nothing.
        if (stroke == null) return if (next == 0) Unit else startAgain()
        fingers[finger] = stroke to p
        reached[stroke] = 1
        advance()
    }

    /** Points can be far apart in a quick swipe, so the way between them counts too. */
    fun move(finger: Long, x: Float, y: Float) {
        val (stroke, from) = fingers[finger] ?: return
        val steps = (hypot((x - from.x) / keyWidth, (y - from.y) / keyHeight) / 0.2f).toInt() + 1
        for (i in 1..steps) {
            fingers[finger] = stroke to Point(from.x + (x - from.x) * i / steps, from.y + (y - from.y) * i / steps)
            advance()
        }
    }

    fun up(finger: Long) {
        val (stroke, at) = fingers.remove(finger) ?: return
        val s = strokes[stroke]
        // The last key may be a near miss, as in real typing.
        if (reached[stroke] == s.keys.length - 1 && mayReach(s.at.last()) && distance(at, s.keys.last()) <= START) reached[stroke]++
        if (reached[stroke] < s.keys.length) startAgain()
    }

    /** Back to the first letter. Fingers still down count for nothing until they lift. */
    fun restart() {
        fingers.clear()
        reached.fill(0)
    }

    private fun startAgain() {
        restart()
        mistakes++
    }

    /** Two thumbs are never exactly in turn: a letter may come one early. */
    private fun mayReach(letter: Int) = letter <= next + 1

    /** Moves each stroke on to the keys its finger is on; one stroke can make way for the other. */
    private fun advance() {
        do {
            var moved = false
            for ((stroke, p) in fingers.values) {
                val s = strokes[stroke]
                val n = reached[stroke]
                if (n < s.keys.length && mayReach(s.at[n]) && distance(p, s.keys[n]) <= PASS) {
                    reached[stroke]++
                    moved = true
                }
            }
        } while (moved)
    }

    private fun distance(p: Point, key: Char): Float {
        val k = keys.getValue(key)
        return hypot(maxOf(0f, abs(p.x - k.x) - k.slack) / keyWidth, (p.y - k.y) / keyHeight)
    }

    private companion object {
        /** How far from the middle of a key, in keys, a finger may land or lift, and may pass it. */
        const val START = 0.85f
        const val PASS = 0.55f
    }
}
