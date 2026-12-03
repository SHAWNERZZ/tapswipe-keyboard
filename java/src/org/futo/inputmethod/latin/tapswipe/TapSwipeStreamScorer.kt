package org.futo.inputmethod.latin.tapswipe

import android.content.Context
import org.futo.inputmethod.latin.SwipeDecoderDictionary
import org.futo.ml.inference.SwipeDecoder

/**
 * Scores runs of stroke groups as words, for [TapSwipeStreamSearch]: the decoder proposes words, and
 * each gets one score on the decoder's own scale. Used by spaceless typing (TapSwipeSpaceless) and by
 * the stream lab. Every setting here was tuned on the user's two stream tests (234 of 246 words, see
 * `docs/decisions.md`, 2026-11-29 and 2026-11-30).
 *
 * Holds the strokes of one open stretch of text. Strokes are only added at the end or removed from
 * the end, so the decodes of earlier runs stay valid and are cached.
 *
 * Not thread-safe: one thread at a time.
 */
class TapSwipeStreamScorer(private val dict: SwipeDecoderDictionary) : TapSwipeStreamSearch.Scorer {

    /** One stroke, its points already in the decoder's normalized space. */
    class Stroke(
        @JvmField val swipe: Boolean,
        /** The tapped key's code, or 0 for a swipe. */
        @JvmField val code: Int,
        /** Made by a second finger while the first was down (pointer 1). */
        @JvmField val right: Boolean,
        /** Overlap group: strokes made with fingers down at the same time share it. */
        @JvmField val group: Int,
        @JvmField val seg: SwipeDecoder.SwipeSeg,
    ) {
        val letter: Char get() = if (code > 0) Character.toLowerCase(code.toChar()) else '?'
    }

    private val strokes = ArrayList<Stroke>()
    /** Index of each group's first stroke, then the stroke count. */
    private val bounds = arrayListOf(0)
    private val cache = HashMap<String, List<Pair<String, Float>>>()
    private val predictions = HashMap<List<String>, List<SwipeDecoder.Result>>()
    private val known: Set<String> = vocabulary(dict.context)

    var decodes = 0
        private set
    var apostropheRuns = 0
        private set

    val groupCount: Int get() = bounds.size - 1

    /** The groups for the search: a lone tap may be dropped as a stray. */
    fun groups(): List<TapSwipeStreamSearch.Group> = (0 until groupCount).map { g ->
        val n = bounds[g + 1] - bounds[g]
        TapSwipeStreamSearch.Group(n == 1 && !strokes[bounds[g]].swipe)
    }

    /** Adds one finished group of strokes. */
    fun addGroup(group: List<Stroke>) {
        if (group.isEmpty()) return
        strokes.addAll(group)
        bounds.add(strokes.size)
    }

    /**
     * Removes the first [n] groups: their words are final, and the search no longer reads them. The
     * cached decodes are keyed by group index, so they are dropped. Predictions stay: they are
     * keyed by the words before, not by index.
     */
    fun dropLeadingGroups(n: Int) {
        val k = minOf(n, groupCount)
        if (k <= 0) return
        val cut = bounds[k]
        repeat(cut) { strokes.removeAt(0) }
        val rest = bounds.drop(k).map { it - cut }
        bounds.clear(); bounds.addAll(rest)
        // Renumber the cached decodes instead of dropping them: a run that starts after the cut is
        // the same strokes under a new index. Clearing the cache made every freeze cost a full
        // re-decode of the window (60 to 150 decodes a read).
        val kept = HashMap<String, List<Pair<String, Float>>>()
        for ((key, value) in cache) {
            val a = key.indexOf(':')
            val b = key.indexOf(':', a + 1)
            val from = key.substring(0, a).toInt()
            if (from < k) continue
            val to = key.substring(a + 1, b).toInt()
            kept["${from - k}:${to - k}${key.substring(b)}"] = value
        }
        cache.clear()
        cache.putAll(kept)
    }

    /** Removes the last group, and the decodes that used it. */
    fun popGroup(): Boolean {
        if (groupCount == 0) return false
        bounds.removeAt(bounds.size - 1)
        while (strokes.size > bounds.last()) strokes.removeAt(strokes.size - 1)
        val n = groupCount
        cache.keys.removeAll { it.substringAfter(':').substringBefore(':').toInt() > n }
        return true
    }

    override fun words(from: Int, to: Int, context: List<String>): List<Pair<String, Float>> =
        cache.getOrPut("$from:$to:${context.joinToString(" ")}") { score(from, to, context) }

    private fun score(from: Int, to: Int, context: List<String>): List<Pair<String, Float>> {
        val part = strokes.subList(bounds[from], bounds[to])
        val left = part.filter { !it.right }.map { it.seg }.toMutableList()
        val right = part.filter { it.right }.map { it.seg }.toMutableList()
        if (left.isEmpty()) { left.addAll(right); right.clear() }
        val tapsOnly = part.none { it.swipe }
        val hasTap = part.any { !it.swipe }
        decodes++
        // A path through the apostrophe key, or a tap on it, is deliberate (the old fix in
        // SwipeDecoderDictionary, 2026-11-12). The language model rates contractions as nearly
        // impossible ("I'm" about -12, "in" about +7), so ask for more candidates, decode again with
        // no context to keep contractions in the list, and penalize readings without an apostrophe.
        val half = SwipeDecoderDictionary.normalizedKeyHalfExtent()
        val apostrophe = half != null && TapSwipeApostrophe.visited(
            part.map { it.seg.x to it.seg.y }, SwipeDecoderDictionary.normalizedKeyPosition('\''.code),
            half[0] * 2f, half[1] * 2f)
        if (apostrophe) apostropheRuns++
        val topK = if (apostrophe) 8 else if (hasTap) TAP_TOP_K else 4
        var raw = dict.labRecognize(joined(left), joined(right), context, topK)
        if (apostrophe) {
            decodes++
            val plain = dict.labRecognize(joined(left), joined(right), emptyList(), topK)
            if (plain != null && plain.any { it.word.contains('\'') }) raw = plain
        }
        val tapSets = part.filter { !it.swipe }
            .map { SwipeDecoderDictionary.nearLetters(it.seg.x[0], it.seg.y[0]) + it.letter }
        val out = ArrayList<Pair<String, Float>>()
        raw?.forEach {
            // A run of taps types one letter per tap: the decoder reads a lone tap on s as "as".
            // An apostrophe is also a tap when it is tapped; the decoder may supply it unasked.
            if (tapsOnly && it.word.count { ch -> ch != '\'' } != part.count { st -> st.letter != '\'' }) return@forEach
            val unknown = it.word.lowercase() !in known
            val score = it.score + LM * (LM_WEIGHT - 1f) * it.lmScore -
                (if (unknown) UNKNOWN_WORD_COST else 0f) - TAP_MISS_COST * skippedTaps(it.word, tapSets) -
                (if (apostrophe && !it.word.contains('\'')) TapSwipeApostrophe.PENALTY else 0f)
            out.add(it.word to score)
        }
        if (tapsOnly) exactTapped(part, context)?.let { out.add(it) }
        return out.sortedByDescending { it.second }.distinctBy { it.first.lowercase() }
    }

    /** Taps read as exactly their letters, when that is a word the language model expects. */
    private fun exactTapped(part: List<Stroke>, context: List<String>): Pair<String, Float>? {
        val w = part.map { it.letter }.joinToString("")
        val list = predictions.getOrPut(context) { dict.labPredict(context) }
        // predictNext puts the language score in `score`; its lmScore is 0.
        val lm = list.firstOrNull { it.word.equals(w, ignoreCase = true) }?.score
            ?: if (w in TapSwipeSegmenter.COMMON_SHORT_WORDS || w in TapSwipeSegmenter.ONE_LETTER_WORDS)
                (list.minOfOrNull { it.score } ?: 0f) - 1f else return null
        val half = SwipeDecoderDictionary.normalizedKeyHalfExtent() ?: return null
        var miss = 0f
        for (s in part) {
            val k = SwipeDecoderDictionary.normalizedKeyPosition(s.code) ?: continue
            val dx = (s.seg.x[0] - k[0]) / (half[0] * 2f)
            val dy = (s.seg.y[0] - k[1]) / (half[1] * 2f)
            miss += 4f * (dx * dx + dy * dy)
        }
        return w to LM * LM_WEIGHT * lm + PER_LETTER * w.length - miss
    }

    companion object {
        /** The decoder's own score is about shape + LM x language + PER_LETTER x letters (fitted). */
        const val LM = 0.82f
        const val PER_LETTER = 3.5f
        /** Language weight on top of the decoder's: rare words ("ting") lose to the obvious word. */
        @JvmField var LM_WEIGHT = 1.5f
        /** A word the language model does not know. */
        @JvmField var UNKNOWN_WORD_COST = 4f
        /** Each tap the word has no letter for, in order. */
        @JvmField var TAP_MISS_COST = 8f
        /** Decoder candidates for a run with taps. */
        @JvmField var TAP_TOP_K = 8

        /**
         * Each thumb's strokes in a run as one path, taps included. As accurate as separate
         * segments, and 2.4 times faster: the decoder's cost grows with the segment count.
         */
        private fun joined(segs: List<SwipeDecoder.SwipeSeg>): Array<SwipeDecoder.SwipeSeg> =
            if (segs.size < 2) segs.toTypedArray() else arrayOf(SwipeDecoder.SwipeSeg(
                segs.flatMap { it.x.toList() }.toFloatArray(),
                segs.flatMap { it.y.toList() }.toFloatArray(),
                segs.flatMap { it.t.toList() }.toFloatArray()))

        /**
         * Taps the word has no letter for. Joined into one path, taps lose that each meant exactly
         * its key (s, i, t read as a swipe through d, f, g, h, u). Each tap, in time order, takes the
         * next letter of the word it could have typed: its key or one next to it.
         */
        @JvmStatic
        fun skippedTaps(word: String, tapSets: List<Set<Char>>): Int {
            var at = 0
            var skipped = 0
            val w = word.lowercase()
            for (set in tapSets) {
                var k = at
                while (k < w.length && w[k] !in set) k++
                if (k < w.length) at = k + 1 else skipped++
            }
            return skipped
        }

        @Volatile private var vocab: Set<String>? = null

        /** The language model's words, from the swipe model assets. */
        @JvmStatic
        fun vocabulary(c: Context): Set<String> = vocab ?: synchronized(this) {
            vocab ?: c.assets.open("futo-swipe/hungry_jellyfish/vocab.txt").bufferedReader()
                .readLines().map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toHashSet()
                .also { vocab = it }
        }
    }
}
