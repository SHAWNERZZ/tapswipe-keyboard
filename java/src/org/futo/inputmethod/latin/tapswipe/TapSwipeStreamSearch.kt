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
    @JvmField var CONTEXTS_PER_UNIT = 1

    /**
     * Runs of up to [SHORT_RUN] units get [CONTEXTS_SHORT] contexts instead: short words lean on
     * context ("an" for "and" with one context). 2026-12-19: 2 contexts everywhere 909 of 988 at 9.0
     * decodes a group; 1 everywhere 906 at 5.2; this 909 at 6.5.
     */
    @JvmField var SHORT_RUN = 1
    @JvmField var CONTEXTS_SHORT = 2

    /**
     * Bonus for a word the keyboard already shows, on the same units, with a word shown after it:
     * the user has typed past it. A new reading must beat the shown one by this much to change it.
     */
    @JvmField var STICK = 6f

    /**
     * Bonus for the last word shown, on the same units: a word the user may have finished. It
     * resists the next word's first stroke being pulled into it ("the" then "then").
     */
    @JvmField var STICK_LAST = 6f

    /** [longer] is [word] grown into a closed compound ("any" into "anymore"). */
    private fun grows(word: String, longer: String): Boolean {
        val l = longer.lowercase()
        return l.length > word.length && l.startsWith(word) &&
            (l in TapSwipeCompounds.ALWAYS || l in TapSwipeCompounds.USUALLY)
    }

    /** Key of a shown word for [search]'s shown set. */
    @JvmStatic
    fun shownKey(word: String, from: Int, to: Int): String = "${word.lowercase()}:$from:$to"

    /** The shown set for a reading: its words by [shownKey], the last marked "last:". */
    @JvmStatic
    fun passedKeys(r: Reading, shift: Int = 0): Set<String> {
        val real = r.words.indices.filter { r.words[it].isNotEmpty() }
        return real.mapIndexedNotNull { n, k ->
            val a = r.spans[k][0] - shift; val b = r.spans[k][1] - shift
            if (a < 0) null else (if (n == real.size - 1) "last:" else "") + shownKey(r.words[k], a, b)
        }.toSet()
    }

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
        shown: Set<String> = emptySet(),
        onUnit: (Int, List<Reading>) -> Unit = { _, _ -> }
    ): List<Reading> {
        val n = units.size
        // The last word shown: it may grow into a compound that starts with it ("any" then "anymore").
        val last = shown.firstOrNull { it.startsWith("last:") }?.removePrefix("last:")?.split(':')
        val lastWord = last?.getOrNull(0); val lastFrom = last?.getOrNull(1)?.toIntOrNull() ?: -1
        val lastTo = last?.getOrNull(2)?.toIntOrNull() ?: -1
        val beams = ArrayList<List<Reading>>(n + 1)
        beams.add(listOf(Reading(emptyList(), emptyList(), 0f)))
        for (j in 1..n) {
            val next = ArrayList<Reading>()
            for (i in maxOf(0, j - MAX_UNITS) until j) {
                val lead = beams[i].firstOrNull()
                for ((rank, r) in beams[i].withIndex()) {
                    val contexts = if (j - i <= SHORT_RUN) CONTEXTS_SHORT else CONTEXTS_PER_UNIT
                    val own = if (rank < contexts || lead == null) r else lead
                    val ctx = (context + own.words.filter { it.isNotEmpty() }).takeLast(CONTEXT_WORDS)
                    val edge = if (i > 0) scorer.edgeBonus(i) else 0f
                    for ((w, s) in scorer.words(i, j, ctx).take(PER_SPAN)) {
                        val keep = if (shown.isEmpty()) 0f else {
                            val key = shownKey(w, i, j)
                            if (key in shown) STICK else if ("last:$key" in shown) STICK_LAST
                            else if (i == lastFrom && j > lastTo && lastWord != null && grows(lastWord, w)) STICK_LAST else 0f
                        }
                        next.add(Reading(r.words + w, r.spans + intArrayOf(i, j), r.score + s - WORD_COST + edge + keep))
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
