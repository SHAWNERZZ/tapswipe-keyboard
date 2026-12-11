package org.futo.inputmethod.latin.tapswipe

/**
 * Finds the words, and the word edges, in a stream of taps and swipes typed with no spaces.
 * The search behind spaceless typing (TapSwipeSpaceless), and the stream lab (TapSwipeStreamLab)
 * on recordings. See `docs/decisions.md`, 2026-11-29.
 *
 * The stream is a list of units. A unit is one stroke, or several strokes that overlapped in time
 * (one two-thumb gesture). A word edge can fall between any two units, never inside one: in the
 * user's stream test no overlapping group crossed a word.
 *
 * Every run of up to [MAX_UNITS] units can be one word. The caller's [Scorer] says which words fit
 * a run after given words, and their scores. A beam search keeps the [BEAM] best readings that end
 * at each unit. The search pulls: the readings that end at unit j are built when unit j arrives, from
 * the readings at earlier units. So the result after each new unit is the answer the keyboard would
 * show at that moment, and the cost of one new unit is the work done for it.
 *
 * Each word costs [WORD_COST]. The language model's scores are mostly positive, so without it every
 * extra word adds credit and splits win ("a mother" for "another"). Over both stream tests (246
 * words) 12 was best: 8 gave 229, 10 gave 231, 12 gave 233, 14 gave 229. A lone tap can be dropped for
 * [SKIP_TAP_COST]: a stray tap should not force a wrong word.
 */
object TapSwipeStreamSearch {
    @JvmField var MAX_UNITS = 6
    @JvmField var BEAM = 8
    @JvmField var WORD_COST = 12f
    @JvmField var SKIP_TAP_COST = 10f
    /** Candidates kept per run and context. */
    @JvmField var PER_SPAN = 3
    /** Words of context passed to the scorer. */
    @JvmField var CONTEXT_WORDS = 2
    /**
     * Only the best this many readings at a unit get their own context. The rest reuse the best
     * reading's context, so a run is decoded at most this many times. Each decode is the cost.
     */
    @JvmField var CONTEXTS_PER_UNIT = 2

    class Group(@JvmField val loneTap: Boolean)

    interface Scorer {
        /** Words that fit units [from] until [to] after [context], best first, with scores. */
        fun words(from: Int, to: Int, context: List<String>): List<Pair<String, Float>>

        /** Points for a word edge just before unit [i] (1 or more). See TapSwipeStreamScorer.edgeBonus. */
        fun edgeBonus(i: Int): Float = 0f
    }

    /** One reading of the stream so far. A dropped tap has an empty word. */
    data class Reading(val words: List<String>, val spans: List<IntArray>, val score: Float) {
        val text: String get() = words.filter { it.isNotEmpty() }.joinToString(" ")
        override fun toString(): String = "$text (${"%.1f".format(score)})"
    }

    /**
     * Runs the search. [onUnit] is called after each unit with the best readings that end there,
     * best first.
     */
    @JvmStatic
    fun search(
        units: List<Group>, context: List<String>, scorer: Scorer,
        onUnit: (Int, List<Reading>) -> Unit = { _, _ -> }
    ): List<Reading> {
        val n = units.size
        val beams = ArrayList<List<Reading>>(n + 1)
        beams.add(listOf(Reading(emptyList(), emptyList(), 0f)))
        for (j in 1..n) {
            val next = ArrayList<Reading>()
            for (i in maxOf(0, j - MAX_UNITS) until j) {
                val lead = beams[i].firstOrNull()
                for ((rank, r) in beams[i].withIndex()) {
                    val own = if (rank < CONTEXTS_PER_UNIT || lead == null) r else lead
                    val ctx = (context + own.words.filter { it.isNotEmpty() }).takeLast(CONTEXT_WORDS)
                    val edge = if (i > 0) scorer.edgeBonus(i) else 0f
                    for ((w, s) in scorer.words(i, j, ctx).take(PER_SPAN)) {
                        next.add(Reading(r.words + w, r.spans + intArrayOf(i, j), r.score + s - WORD_COST + edge))
                    }
                    if (i == j - 1 && units[i].loneTap) {
                        next.add(Reading(r.words + "", r.spans + intArrayOf(i, j), r.score - SKIP_TAP_COST))
                    }
                }
            }
            val kept = next.sortedByDescending { it.score }.distinctBy { it.text }.take(BEAM)
            beams.add(kept)
            onUnit(j, kept)
        }
        return beams[n]
    }
}
