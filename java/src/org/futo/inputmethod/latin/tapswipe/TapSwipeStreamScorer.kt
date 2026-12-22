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
        /**
         * A tap's touch-down time. Its [seg] holds only the lift, so a pause measured to the lift
         * would include the tap's own hold (55 to 130 ms) and make a quick tap look like a new word.
         */
        @JvmField val downT: Float = Float.NaN,
        /** Shift state when typed: 0 none, [CAPS_FIRST] Shift (a capital), [CAPS_ALL] caps lock. */
        @JvmField val caps: Int = 0,
    ) {
        val letter: Char get() = if (code > 0) Character.toLowerCase(code.toChar()) else '?'
        fun withCaps(c: Int) = Stroke(swipe, code, right, group, seg, downT, c)

        /** When the finger touched down: for a pause before this stroke. */
        val startT: Float get() = if (!swipe && !downT.isNaN()) downT else seg.t.first()
    }

    private val strokes = ArrayList<Stroke>()
    /** Index of each group's first stroke, then the stroke count. */
    private val bounds = arrayListOf(0)
    private val cache = HashMap<String, List<Pair<String, Float>>>()
    private val predictions = HashMap<List<String>, List<SwipeDecoder.Result>>()
    /** The user's words after each previous word, read once per stretch (TapSwipePersonal.nextWords). */
    private val nextWords = HashMap<String, Map<String, Int>>()
    private fun pairBonus(context: List<String>, word: String): Float {
        if (TapSwipePersonal.PAIR_WEIGHT <= 0f || TapSwipePersonal.source == null) return 0f
        val prev = context.lastOrNull()?.takeIf { it.isNotEmpty() } ?: return 0f
        return TapSwipePersonal.pairBonus(nextWords.getOrPut(prev.lowercase()) { TapSwipePersonal.nextWords(prev) }, word)
    }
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

    /** True when group [g] is one tap. */
    fun isTapGroup(g: Int): Boolean = g in 0 until groupCount &&
        bounds[g + 1] - bounds[g] == 1 && !strokes[bounds[g]].swipe

    /** Shift state of group [g]: 0, [CAPS_FIRST] or [CAPS_ALL]. */
    fun groupCaps(g: Int): Int = if (g in 0 until groupCount) strokes[bounds[g]].caps else 0

    /** The tapped letter of group [g], which must be one tap ([isTapGroup]). */
    fun tapLetter(g: Int): Char = strokes[bounds[g]].letter

    /** Taps that left with [dropLeadingGroups] and directly precede the first group. */
    private var tapsDropped = 0

    /** The taps at the end of the stretch, back to the last swipe or the first open group. */
    fun openTapRun(): Int {
        var n = 0
        while (n < groupCount && isTapGroup(groupCount - 1 - n)) n++
        return n
    }

    /** The same run, with the taps of it that have already left the scorer. */
    fun tapRun(): Int = openTapRun().let { if (it == groupCount) it + tapsDropped else it }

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
        var t = 0
        while (t < k && isTapGroup(k - 1 - t)) t++
        tapsDropped = if (t == k) tapsDropped + t else t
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
        lastWords.clear()
        stripEnd = if (stripEnd > k) stripEnd - k else -1
        stripFrom -= k
        if (stripEnd < 0 || stripFrom < 0) { stripEnd = -1; stripWord = null }
    }

    /** Removes the last group, and the decodes that used it. */
    fun popGroup(): Boolean {
        if (groupCount == 0) return false
        bounds.removeAt(bounds.size - 1)
        while (strokes.size > bounds.last()) strokes.removeAt(strokes.size - 1)
        val n = groupCount
        cache.keys.removeAll { it.substringAfter(':').substringBefore(':').toInt() > n }
        if (stripEnd > n) { stripEnd = -1; stripWord = null }
        lastWords.keys.removeAll { it.substringAfter(':').toInt() > n }
        return true
    }

    /**
     * A word edge before group [i], weighed by the pause before it. In the user's typing tests a
     * pause inside a word was a median 42 ms (90% under 113 ms) and at a word edge 267 ms (97% over
     * 100 ms). [gapLlr] is the log of how much likelier an edge is than not, at that pause; a
     * soft weight, so other evidence can still win, as the user's pace varies.
     */
    override fun edgeBonus(i: Int): Float {
        if (i <= 0 || i >= groupCount) return 0f
        // Shift before a group starts a word there: the user asked for a capital.
        val shift = if (groupCaps(i) == CAPS_FIRST) SHIFT_EDGE_BONUS else 0f
        if (GAP_WEIGHT <= 0f) return shift
        return shift + pauseBonus(i)
    }

    private fun pauseBonus(i: Int): Float {
        val llr = if (GAP_CURVE == 2) gapLlrThumb(gapBefore(i), sameThumbBefore(i)) else gapLlr(gapBefore(i))
        // A quick continuation argues against an edge more firmly than a long pause argues for one:
        // a pause inside a word happens ("simplest"), a word edge under 50 ms almost never does.
        return (if (llr < 0f && GAP_WEIGHT_JOIN > 0f) GAP_WEIGHT_JOIN else GAP_WEIGHT) * llr
    }

    /** Whether each word read so far is blocked: the search asks about the same words many times. */
    private val blocked = HashMap<String, Boolean>()

    /**
     * The readings of groups [from] until [to], best first, without words the user or a setting
     * blocks. Only here: a blocked word may still be the stem of an allowed one ([withSuffix]).
     */
    override fun words(from: Int, to: Int, context: List<String>): List<Pair<String, Float>> =
        allWords(from, to, context)
            .filterNot { (w, _) -> blocked.getOrPut(w) { org.futo.inputmethod.latin.SuggestionBlacklist.isBlocked(w) } }
            .also { lastWords["$from:$to"] = it }

    private fun allWords(from: Int, to: Int, context: List<String>): List<Pair<String, Float>> {
        val ws = withSuffix(from, to, context, withCompounds(from, to, context, raw(from, to, context)))
        return if (to == stripEnd) stripped(from, ws) else ws
    }

    /** The last words read for groups [from] until [to], with any context; for the learner's margin. */
    private val lastWords = HashMap<String, List<Pair<String, Float>>>()
    fun lastWordsFor(from: Int, to: Int): List<Pair<String, Float>>? = lastWords["$from:$to"]

    /** The strokes of groups [from] until [to], in typing order. */
    fun strokesOf(from: Int, to: Int): List<Stroke> = ArrayList(strokes.subList(bounds[from], bounds[to]))

    /**
     * An s tapped after a word ends it: "cat" then a tap on s reads "cats", "John" then taps on '
     * and s reads "John's". The decoder often cannot see a lone tap after a swipe as part of the
     * word, and the search dropped it as a stray or read it as another word. A plain s needs the
     * plural in the language model's list and a word of 3 letters or more; 's is always allowed. A pause before the s does not matter: the
     * user may add it late.
     */
    private fun withSuffix(from: Int, to: Int, context: List<String>,
                           ws: List<Pair<String, Float>>): List<Pair<String, Float>> {
        if (!SUFFIX_S || to - from < 2 || !isTapGroup(to - 1) || tapLetter(to - 1) != 's') return ws
        val possessive = to - from >= 3 && isTapGroup(to - 2) && tapLetter(to - 2) == '\''
        val stemTo = if (possessive) to - 2 else to - 1
        // The s ends the word: a pause before it must not count as a word edge against it.
        val pause = maxOf(0f, edgeBonus(stemTo))
        val add = ArrayList<Pair<String, Float>>()
        for ((w, sc0) in allWords(from, stemTo, context).take(SUFFIX_STEMS)) {
            val sc = sc0 + pause + SUFFIX_BONUS
            if (w.isEmpty() || w.endsWith("'") || w.endsWith("'s")) continue
            val form = if (possessive) "$w's" else "${w}s"
            // A plain s needs a plural the language model knows, of a word of 3 letters or more:
            // the next word often starts with a tapped s ("we" then "should" is not "wes").
            if (!possessive && (w.length < 3 || form.lowercase() !in known)) continue
            add.add(form to sc)
        }
        if (add.isEmpty()) return ws
        return (ws + add).sortedByDescending { it.second }.distinctBy { it.first.lowercase() }
    }

    /**
     * Backspace took the s off the word ending at group [stripEnd]: its readings lose a final s
     * or 's when what is left is a word.
     */
    @JvmField var stripEnd = -1
    /** The word shown before the s came off, without it, and where it started: it keeps first place. */
    @JvmField var stripWord: String? = null
    @JvmField var stripFrom = -1

    /** The word without its final s or 's, if that leaves a word; else null. See [stripEnd]. */
    fun stem(word: String): String? {
        val w = word
        return when {
            w.endsWith("'s", ignoreCase = true) && w.length > 2 -> w.dropLast(2)
            w.length >= 4 && w.endsWith("s", ignoreCase = true) && !w.endsWith("ss", ignoreCase = true) &&
                isKnown(w.dropLast(1)) -> w.dropLast(1)
            else -> null
        }
    }

    private fun stripped(from: Int, ws: List<Pair<String, Float>>): List<Pair<String, Float>> {
        val out = ws.map { (w, sc) -> (stem(w) ?: w) to sc }.distinctBy { it.first.lowercase() }
        val keep = stripWord ?: return out
        if (from != stripFrom || out.isEmpty()) return out
        // Without its s the shown word lost its stickiness; a near tie ("car" for "cat") must not win.
        val top = out.maxOf { it.second } + 1f
        return (listOf(keep to top) + out.filter { !it.first.equals(keep, ignoreCase = true) })
    }

    /** The decoder's words for the groups, without the compound bonus. Cached. */
    private fun raw(from: Int, to: Int, context: List<String>): List<Pair<String, Float>> =
        cache.getOrPut("$from:$to:${context.joinToString(" ")}") {
            if (MAX_INNER_GAP_MS > 0f && (from + 1 until to).any { gapBefore(it) > MAX_INNER_GAP_MS }) emptyList()
            else score(from, to, context)
        }

    /**
     * Raises a closed compound ("anything", "anymore") read across two groups or more, where it
     * competes with its own split ("any thing"). One group needs no help: a split needs two.
     */
    private fun withCompounds(from: Int, to: Int, context: List<String>,
                              ws: List<Pair<String, Float>>): List<Pair<String, Float>> {
        if (to - from < 2 || (COMPOUND_BONUS <= 0f && COMPOUND_BONUS_USUALLY <= 0f)) return ws
        var changed = false
        val out = ws.map { (w, s) ->
            val k = w.lowercase()
            val b = when (k) {
                in TapSwipeCompounds.ALWAYS -> COMPOUND_BONUS
                in TapSwipeCompounds.USUALLY -> COMPOUND_BONUS_USUALLY
                else -> 0f
            }
            if (b != 0f && readsAsHalves(k, from, to, context)) { changed = true; w to s + b } else w to s
        }
        return if (changed) out.sortedByDescending { it.second } else ws
    }

    /**
     * Whether the strokes also read as [word] cut in two ("any" then "more"), each half among the
     * top candidates of its own groups. Without this the bonus lifts a compound on strokes that
     * do not spell it ("itself" for "is the").
     */
    private fun readsAsHalves(word: String, from: Int, to: Int, context: List<String>): Boolean {
        for (c in from + 1 until to) {
            val left = raw(from, c, context).take(COMPOUND_TOP)
            for ((w1, _) in left) {
                val a = w1.lowercase()
                if (a.length >= word.length || !word.startsWith(a)) continue
                val rest = word.substring(a.length)
                val ctx2 = (context + a).takeLast(TapSwipeStreamSearch.CONTEXT_WORDS)
                if (raw(c, to, ctx2).take(COMPOUND_TOP).any { it.first.equals(rest, ignoreCase = true) }) return true
            }
        }
        return false
    }

    /**
     * Whether group [i] starts on the same half of the keyboard where group [i] - 1 ended: the same
     * thumb, which has to travel. A guess, as thumbs cross the middle.
     */
    private fun sameThumbBefore(i: Int): Boolean {
        val prev = (bounds[i - 1] until bounds[i]).maxByOrNull { strokes[it].seg.t.last() } ?: return false
        val next = (bounds[i] until bounds[i + 1]).minByOrNull { strokes[it].startT } ?: return false
        val mid = midX()
        return (strokes[prev].seg.x.last() < mid) == (strokes[next].seg.x.first() < mid)
    }

    private var midXCache = Float.NaN
    private fun midX(): Float {
        if (midXCache.isNaN()) {
            val g = try { SwipeDecoderDictionary.normalizedKeyPosition('g'.code) } catch (_: Throwable) { null }
            val h = try { SwipeDecoderDictionary.normalizedKeyPosition('h'.code) } catch (_: Throwable) { null }
            midXCache = if (g != null && h != null) (g[0] + h[0]) / 2f else 0.5f
        }
        return midXCache
    }

    /** The pause (ms) between group [i] - 1 lifting and group [i] touching down. */
    private fun gapBefore(i: Int): Float {
        val prevEnd = (bounds[i - 1] until bounds[i]).maxOf { strokes[it].seg.t.last() }
        val start = (bounds[i] until bounds[i + 1]).minOf { if (TAP_DOWN_GAPS) strokes[it].startT else strokes[it].seg.t.first() }
        return start - prevEnd
    }

    private fun score(from: Int, to: Int, context: List<String>): List<Pair<String, Float>> {
        val part = strokes.subList(bounds[from], bounds[to])
        val left: MutableList<SwipeDecoder.SwipeSeg>
        val right: MutableList<SwipeDecoder.SwipeSeg>
        // Streams by keyboard side, one per thumb: a thumb types its own letters in order, so each
        // stream's time order is its letter order. SIDE_STREAMS 1 uses them alone, 2 decodes them
        // as well as the usual streams when they differ.
        val mid = if (SIDE_STREAMS > 0 && part.size > 1) sideSplit() else null
        val byTime = part.sortedBy { it.seg.t[0] }
        val thumbRight = if (mid != null && SIDE_STREAMS >= 4) thumbs(byTime, mid) else null
        val sideL = if (mid != null) byTime.filterIndexed { i, st -> thumbRight?.get(i)?.not() ?: (st.seg.x[0] < mid) } else null
        val sideR = if (mid != null) byTime.filterIndexed { i, st -> thumbRight?.get(i) ?: (st.seg.x[0] >= mid) } else null
        if (mid != null && (SIDE_STREAMS == 1 || SIDE_STREAMS == 4)) {
            left = sideL!!.map { it.seg }.toMutableList()
            right = sideR!!.map { it.seg }.toMutableList()
        } else {
            left = part.filter { !it.right }.map { it.seg }.toMutableList()
            right = part.filter { it.right }.map { it.seg }.toMutableList()
        }
        if (left.isEmpty()) { left.addAll(right); right.clear() }
        val sideOnly = HashSet<String>()
        val tapsOnly = part.none { it.swipe }
        val hasTap = part.any { !it.swipe }
        decodes++
        // A path through the apostrophe key, or a tap on it, is deliberate (the old fix in
        // SwipeDecoderDictionary, 2026-11-12). The language model rates contractions as nearly
        // impossible ("I'm" about -12, "in" about +7), so ask for more candidates, decode again with
        // no context to keep contractions in the list, and penalize readings without an apostrophe.
        val apostrophe = throughApostrophe(part)
        if (apostrophe) apostropheRuns++
        val topK = if (apostrophe) 8 else if (hasTap) TAP_TOP_K else 4
        // Runs with taps and more than one stroke: joining the strokes into one path loses that a
        // tap is exactly its key and where a swipe began (tap y then swipe from u to p read "yo";
        // apart it reads "yup"). TAP_RUNS_APART: 0 joined, 1 apart, 2 both (better score wins).
        // Longer runs too, up to 5 strokes, when one thumb hit a key twice (a double letter):
        // "apples" was tap a, tap p, then swipes p-l and e-s.
        val mixed = hasTap && part.size > 1 && (!APART_NEEDS_SWIPE || part.any { it.swipe }) &&
            (part.size <= APART_MAX_STROKES || (DOUBLE_APART && part.size <= 5 && repeats(part).isNotEmpty()))
        val units = to - from
        var raw = if (mixed && TAP_RUNS_APART == 1) timed("apart", units) { dict.labRecognize(left.toTypedArray(), right.toTypedArray(), context, topK, beamFor(units, true)) }
            else timed("main", units) { dict.labRecognize(joined(left), joined(right), context, topK, beamFor(units, false)) }
        if (mixed && TAP_RUNS_APART == 2) {
            decodes++
            val apart = timed("apart", units) { dict.labRecognize(left.toTypedArray(), right.toTypedArray(), context, topK, beamFor(units, true)) }
            raw = (raw.orEmpty() + apart.orEmpty()).sortedByDescending { it.score }.distinctBy { it.word }
        }
        // SIDE_STREAMS 3: only when finger order put every stroke in one stream, so strict time
        // order held across both thumbs.
        if (SIDE_STREAMS >= 2 && SIDE_STREAMS != 4 && sideL != null && sideR != null && sideL.isNotEmpty() && sideR.isNotEmpty() &&
            sideR.toSet() != part.filter { it.right }.toSet() && sideL.toSet() != part.filter { it.right }.toSet() &&
            (SIDE_STREAMS == 2 || SIDE_STREAMS == 5 || (SIDE_STREAMS == 3 && part.none { it.right }) ||
                (SIDE_STREAMS == 6 && mixesThumbs(part, byTime, thumbRight)))) {
            decodes++
            val side = timed("thumb", units) { dict.labRecognize(joined(sideL.map { it.seg }), joined(sideR.map { it.seg }), context, topK, beamFor(units, true)) }
            val had = raw.orEmpty().map { it.word }.toSet()
            side.orEmpty().forEach { if (it.word !in had) sideOnly.add(it.word) }
            raw = (raw.orEmpty() + side.orEmpty()).sortedByDescending { it.score }.distinctBy { it.word }
        }
        if (apostrophe) {
            decodes++
            val plain = timed("apostrophe", units) { dict.labRecognize(joined(left), joined(right), emptyList(), topK) }
            if (plain != null && plain.any { it.word.contains('\'') }) raw = plain
        }
        // Two thumbs: penalize readings whose letter order goes against when each thumb touched
        // each key (FUTO's TapSwipeTimingOrder), as the keyboard's normal decode does.
        val timing = if (TIMING_WEIGHT > 0f && right.isNotEmpty() && raw != null && raw.size > 1) {
            val tm = timings(part)
            val r = raw!!
            TapSwipeTimingOrder.rerank(r.map { it.word }, r.map { it.score }, tm,
                SwipeDecoderDictionary.timingGeometry()).second.let { pen -> r.indices.associate { r[it].word to pen[it] } }
        } else null
        val tapSets = anchors(part)
        val edges = edges(part)
        val shifted = part.firstOrNull()?.caps == CAPS_FIRST
        val out = ArrayList<Pair<String, Float>>()
        raw?.forEach {
            // A run of taps types one letter per tap: the decoder reads a lone tap on s as "as".
            // An apostrophe is also a tap when it is tapped; the decoder may supply it unasked.
            if (tapsOnly && it.word.count { ch -> ch != '\'' } != part.count { st -> st.letter != '\'' }) return@forEach
            // In a run of taps, a letter other than the one tapped costs: a lone tap on s read
            // as the word "a" (a neighbour key) all through the user's typing tests.
            val subst = if (tapsOnly) substitutions(it.word, part) else 0
            val unknown = !isKnown(it.word)
            // A dictionary word the language model's list lacks ("yup", "nope", "hmm") gets the
            // model's very low score for words it does not know; floor it, or it never wins.
            val lmEff = if (!unknown && it.word.lowercase() !in known) maxOf(it.lmScore, OOV_LM_FLOOR) else it.lmScore
            // A capitalized word that is not "I" is a name; mid-sentence it beat the common word
            // with the same path ("God" for "good").
            // Weekdays and months are always capitalized but are not names: "Friday" lost to "first"
            // by less than this cost in the user's mixed typing test.
            val proper = it.word.length > 1 && it.word[0].isUpperCase() && !it.word.startsWith("I'") &&
                it.word.lowercase().trimEnd('s') !in CALENDAR_WORDS
            val score = it.score - LM * it.lmScore + LM * LM_WEIGHT * lmEff -
                (if (unknown) UNKNOWN_WORD_COST else 0f) - skippedCost(it.word, tapSets) - TAP_SUBST_COST * subst -
                // After Shift the user asked for a capital: a name is likely, not a cost.
                (if (proper && shifted) -SHIFT_NAME_BONUS else if (proper && context.isNotEmpty()) PROPER_COST else 0f) +
                TapSwipePersonal.wordBonus(it.word) + pairBonus(context, it.word) - edgeCost(it.word, edges) -
                minOf(TIMING_CAP, TIMING_WEIGHT * (timing?.get(it.word) ?: 0f)) -
                (if (apostrophe && !it.word.contains('\'')) APOSTROPHE_COST else 0f) -
                (if (it.word in sideOnly) SIDE_ONLY_COST else 0f)
            out.add(it.word to score)
        }
        if (tapsOnly) exactTapped(part, context)?.let { out.add(it) }
        if (DOUBLE_BONUS > 0f) addDoubles(part, out)
        return out.sortedByDescending { it.second }.distinctBy { it.first.lowercase() }
    }

    private fun timings(part: List<Stroke>) = part.map { st ->
        val sx = st.seg.x; val sy = st.seg.y; val stt = st.seg.t
        if (!st.swipe) TapSwipeTimingOrder.Timing(true, st.code, st.right, stt[0], stt[0])
        else TapSwipeTimingOrder.Timing(false, 0, st.right, stt.first(), stt.last(),
            startKeys = SwipeDecoderDictionary.scoringNearLetters(sx.first(), sy.first()),
            endKeys = SwipeDecoderDictionary.scoringNearLetters(sx.last(), sy.last()), xs = sx, ys = sy, ts = stt)
    }

    /**
     * Which thumb made each stroke ([byTime], in time order): true for the right thumb. Strokes that
     * overlap in time (one group) come from different fingers, so finger order splits them; the side
     * of the keyboard decides which finger is which thumb, for the group as a whole. A stroke alone
     * goes by its side; near the middle, to the thumb that last ended nearer to where it starts.
     */
    private fun thumbs(byTime: List<Stroke>, mid: Float): BooleanArray {
        val out = BooleanArray(byTime.size)
        val keyW = SwipeDecoderDictionary.normalizedKeyWidth().takeIf { it > 0f } ?: 0.1f
        var lastL: Float? = null
        var lastR: Float? = null
        fun pull(st: Stroke): Float {
            val x0 = st.seg.x.first(); val x1 = st.seg.x.last()
            return ((x0 + x1) / 2f - mid) / keyW
        }
        for ((g, idx) in byTime.indices.groupBy { byTime[it].group }) {
            val firstFinger = idx.filter { !byTime[it].right }
            val second = idx.filter { byTime[it].right }
            if (second.isNotEmpty() && firstFinger.isNotEmpty()) {
                // Orientation: first finger left (sign +1 when its strokes pull left).
                val a = second.sumOf { pull(byTime[it]).toDouble() } - firstFinger.sumOf { pull(byTime[it]).toDouble() }
                val firstIsRight = a < 0
                for (i in idx) out[i] = byTime[i].right != firstIsRight
            } else {
                for (i in idx) {
                    val st = byTime[i]
                    val p = pull(st)
                    out[i] = if (Math.abs(p) >= MIDDLE_KEYS || lastL == null || lastR == null) p >= 0f
                        else Math.abs(st.seg.x.first() - lastR!!) < Math.abs(st.seg.x.first() - lastL!!)
                }
            }
            for (i in idx) if (out[i]) lastR = byTime[i].seg.x.last() else lastL = byTime[i].seg.x.last()
        }
        return out
    }

    /**
     * Whether finger order mixes the two thumbs inside a stream: some stream holds strokes of both
     * thumbs, so its joined path jumps across the keyboard between them.
     */
    private fun mixesThumbs(part: List<Stroke>, byTime: List<Stroke>, thumbRight: BooleanArray?): Boolean {
        if (thumbRight == null || part.none { it.right }) return false
        val thumbOf = byTime.indices.associate { byTime[it] to thumbRight[it] }
        val first = part.filter { !it.right }.map { thumbOf[it] }.toSet()
        val second = part.filter { it.right }.map { thumbOf[it] }.toSet()
        return first.size > 1 || second.size > 1
    }

    /**
     * The decoder's beam width for a run of [units] groups. The beam search is about 70% of decode
     * time. Long runs rarely make a word, and an extra decode (apart, per thumb) only adds candidates.
     */
    private fun beamFor(units: Int, extra: Boolean): Int = when {
        units >= LONG_RUN -> BEAM_LONG
        extra -> BEAM_EXTRA
        else -> BEAM_MAIN
    }

    /** Stream lab: decode count and milliseconds by kind and run length ("main:3"). Off by default. */
    val profile = HashMap<String, DoubleArray>()

    private inline fun <T> timed(kind: String, units: Int, f: () -> T): T {
        if (!PROFILE) return f()
        val t0 = System.nanoTime()
        val r = f()
        val e = profile.getOrPut("$kind:$units") { DoubleArray(2) }
        e[0] += 1.0; e[1] += (System.nanoTime() - t0) / 1e6
        dict.labLastTiming()?.let { tm ->
            val parts = profile.getOrPut("split") { DoubleArray(tm.size) }
            for (i in tm.indices) parts[i] += tm[i] / 1000.0
        }
        return r
    }

    /** Stream lab: whether units [from] until [to] hold a second-finger stroke. */
    fun twoFingers(from: Int, to: Int): Boolean = strokes.subList(bounds[from], bounds[to]).any { it.right }

    /** Stream lab: each word's time-order inversion (ms) over units [from] until [to]; null: no fit. */
    fun inversions(from: Int, to: Int, words: List<String>): List<Float?> {
        val tm = timings(strokes.subList(bounds[from], bounds[to]))
        val geo = SwipeDecoderDictionary.timingGeometry()
        return words.map { TapSwipeTimingOrder.inversionMs(it, tm, geo) }
    }

    /** Taps read as exactly their letters, when that is a word the language model expects. */
    private fun exactTapped(part: List<Stroke>, context: List<String>): Pair<String, Float>? {
        val w = part.map { it.letter }.joinToString("")
        val list = predictions.getOrPut(context) { dict.labPredict(context) }
        // predictNext puts the language score in `score`; its lmScore is 0.
        val lm = list.firstOrNull { it.word.equals(w, ignoreCase = true) }?.score
            ?: if (w in TapSwipeShortWords.COMMON_SHORT_WORDS || w in TapSwipeShortWords.ONE_LETTER_WORDS)
                (list.minOfOrNull { it.score } ?: 0f) - 1f else return null
        val half = SwipeDecoderDictionary.normalizedKeyHalfExtent() ?: return null
        var miss = 0f
        for (s in part) {
            val k = SwipeDecoderDictionary.scoringKeyPosition(s.code) ?: continue
            val dx = (s.seg.x[0] - k[0]) / (half[0] * 2f)
            val dy = (s.seg.y[0] - k[1]) / (half[1] * 2f)
            miss += 4f * (dx * dx + dy * dy)
        }
        return w to LM * LM_WEIGHT * lm + PER_LETTER * w.length - miss + TapSwipePersonal.wordBonus(w) +
            pairBonus(context, w)
    }

    /**
     * One thumb hitting the same key twice in a row (tap then tap, tap then a swipe from that key,
     * a swipe ending on it then a tap) is how the user types a double letter. The decoder learned
     * from swipes, which pass a double letter once, so it often offers only the single-letter word.
     * Here a word with that letter doubled gets [DOUBLE_BONUS], and the doubled form of a candidate
     * is offered too when it is a known word ("god" -> "good", "son" -> "soon"). Only a bonus, never
     * a cost: the same key twice across a word edge ("meeting ran") must not hurt.
     */
    private fun addDoubles(part: List<Stroke>, out: ArrayList<Pair<String, Float>>) {
        val repeats = repeats(part)
        if (repeats.isEmpty()) return
        addDoubled(repeats, out)
    }

    /** Letters one thumb hit twice in a row (see [addDoubles]). */
    private fun repeats(part: List<Stroke>): Set<Char> {
        fun letterAt(x: Float, y: Float): Char? =
            SwipeDecoderDictionary.nearestLetter(x, y).let { if (it > 0) Character.toLowerCase(it.toChar()) else null }
        val repeats = HashSet<Char>()
        for (r in listOf(false, true)) {
            val ss = part.filter { it.right == r }.sortedBy { it.seg.t[0] }
            for (i in 1 until ss.size) {
                val a = ss[i - 1]; val b = ss[i]
                if (a.swipe && b.swipe) {
                    // Two swipes meeting on one key: swipe u to n, then swipe n to t ("funniest").
                    val end = letterAt(a.seg.x.last(), a.seg.y.last())
                    if (end != null && end in SwipeDecoderDictionary.scoringNearLetters(b.seg.x.first(), b.seg.y.first())) repeats.add(end)
                    continue
                }
                // A swipe that ends a little off its key (on k for l) still counts: the tap says
                // which key was meant, and the swipe's end only has to be near it.
                val ka = if (a.swipe) SwipeDecoderDictionary.scoringNearLetters(a.seg.x.last(), a.seg.y.last()) else setOf(a.letter)
                val kb = if (b.swipe) SwipeDecoderDictionary.scoringNearLetters(b.seg.x.first(), b.seg.y.first()) else setOf(b.letter)
                val meant = when {
                    !a.swipe && b.swipe -> a.letter.takeIf { it in kb }
                    a.swipe && !b.swipe -> b.letter.takeIf { it in ka }
                    else -> a.letter.takeIf { it == b.letter }
                }
                if (meant != null && meant.isLetter()) repeats.add(meant)
            }
        }
        return repeats
    }

    private fun addDoubled(repeats: Set<Char>, out: ArrayList<Pair<String, Float>>) {
        val have = out.associate { it.first.lowercase() to it.second }.toMutableMap()
        for ((w, sc) in out.toList()) {
            val lw = w.lowercase()
            for (c in repeats) {
                if (lw.contains("$c$c")) {
                    have[lw] = maxOf(have[lw] ?: sc, sc + DOUBLE_BONUS)
                    continue
                }
                var i = lw.indexOf(c)
                while (i >= 0) {
                    val v = lw.substring(0, i + 1) + c + lw.substring(i + 1)
                    if (isKnown(v)) have[v] = maxOf(have[v] ?: Float.NEGATIVE_INFINITY, sc + DOUBLE_BONUS)
                    i = lw.indexOf(c, i + 1)
                }
            }
        }
        out.clear()
        for ((w, sc) in have) out.add(w to sc)
    }

    /**
     * A tap on the apostrophe key, or a swipe whose path enters it (not its last point). Stricter
     * than TapSwipeApostrophe.visited, whose zone reached the delete key below it: a swipe of
     * "plants" from l down to the delete key read "plant's".
     */
    private fun throughApostrophe(part: List<Stroke>): Boolean {
        val c = SwipeDecoderDictionary.scoringKeyPosition('\''.code) ?: return false
        val half = SwipeDecoderDictionary.normalizedKeyHalfExtent() ?: return false
        for (st in part) {
            if (!st.swipe) { if (st.letter == '\'') return true; continue }
            for (i in 0 until st.seg.x.size - 1) {
                if (Math.abs(st.seg.x[i] - c[0]) < half[0] && Math.abs(st.seg.y[i] - c[1]) < half[1]) return true
            }
        }
        return false
    }

    /** Letters of [word] that differ from the tapped letters, in order (apostrophes aside). */
    private fun substitutions(word: String, part: List<Stroke>): Int {
        val w = word.lowercase().filter { it != '\'' }
        val t = part.map { it.letter }.filter { it != '\'' }
        if (w.length != t.size) return 0
        return w.indices.count { w[it] != t[it] }
    }

    /** Known: in the language model's list, the main dictionary, or the user's own words. */
    private val knownCache = HashMap<String, Boolean>()
    private fun isKnown(word: String): Boolean {
        val w = word.lowercase()
        if (w in known) return true
        return knownCache.getOrPut(w) {
            org.futo.inputmethod.latin.inputlogic.InputLogic.latest()?.spacelessIsKnownWord(word) ?: false
        }
    }

    /**
     * The letters each stroke pins down, in time order: a tap its key, a swipe the key it starts on
     * and the key it ends on (each with the keys next to it). Joining a run into one path, for
     * speed, loses these: tap y then swipe from u to p read as "you", because nothing said the
     * swipe began on u. Each anchor carries the cost of a word that skips it.
     */
    private fun anchors(part: List<Stroke>): List<Anchor> {
        val out = ArrayList<Anchor>()
        for (st in part) {
            if (!st.swipe) {
                out.add(Anchor(st.seg.t[0], SwipeDecoderDictionary.scoringNearLetters(st.seg.x[0], st.seg.y[0]) + st.letter, TAP_MISS_COST))
            } else if (SWIPE_END_COST > 0f && st.seg.x.isNotEmpty() && part.size > 1 && part.any { !it.swipe }) {
                val n = st.seg.x.size - 1
                out.add(Anchor(st.seg.t[0], SwipeDecoderDictionary.scoringNearLetters(st.seg.x[0], st.seg.y[0]), SWIPE_END_COST))
                out.add(Anchor(st.seg.t[n], SwipeDecoderDictionary.scoringNearLetters(st.seg.x[n], st.seg.y[n]), SWIPE_END_COST))
            }
        }
        out.sortBy { it.t }
        return out.filter { it.keys.isNotEmpty() }
    }

    class Anchor(val t: Float, val keys: Set<Char>, val cost: Float)

    /**
     * The keys a word must start and end on: near where the run's first stroke began and its last
     * stroke ended. The decoder does not hold a word to its ends, so a run split in the wrong place
     * read as two words that do not fit the strokes: swipe w-a then swipe g-o-n as "was on"
     * ("was" ends on s, the swipe on a; "on" starts with o, the swipe on g). Only the two ends,
     * unlike [anchors] in full order, which two thumbs typing slightly out of order failed.
     */
    private fun edges(part: List<Stroke>): Pair<Set<Char>, Set<Char>>? {
        if (EDGE_COST <= 0f || part.isEmpty()) return null
        val first = part.minByOrNull { it.seg.t.first() } ?: return null
        val last = part.maxByOrNull { it.seg.t.last() } ?: return null
        fun keysAt(st: Stroke, end: Boolean): Set<Char> {
            val i = if (end) st.seg.x.size - 1 else 0
            val near = SwipeDecoderDictionary.scoringNearLetters(st.seg.x[i], st.seg.y[i])
            return if (st.swipe) near else near + st.letter
        }
        return keysAt(first, false) to keysAt(last, true)
    }

    private fun edgeCost(word: String, edges: Pair<Set<Char>, Set<Char>>?): Float {
        if (edges == null) return 0f
        val w = word.lowercase().filter { it != '\'' }
        if (w.isEmpty()) return 0f
        var cost = 0f
        if (edges.first.isNotEmpty() && w.first() !in edges.first) cost += EDGE_COST
        if (EDGE_END && edges.second.isNotEmpty() && w.last() !in edges.second) cost += EDGE_COST
        return cost
    }

    private fun skippedCost(word: String, anchors: List<Anchor>): Float {
        var at = 0
        var cost = 0f
        val w = word.lowercase()
        for (a in anchors) {
            // A swipe's end may share its letter with the next anchor's (a double letter, or a
            // tap on the key the swipe ended on), so an anchor may reuse the letter just matched.
            var k = maxOf(0, at - if (a.cost == SWIPE_END_COST) 1 else 0)
            while (k < w.length && w[k] !in a.keys) k++
            if (k < w.length) at = k + 1 else cost += a.cost
        }
        return cost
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
        /**
         * A reading with no apostrophe when the strokes went through the apostrophe key. The
         * language model rates contractions about 20 points below "In" ("I'm" read "In" at 6).
         */
        @JvmField var APOSTROPHE_COST = 14f

        /** Lowest language score for a dictionary word outside the model's list. Very low: off. */
        @JvmField var OOV_LM_FLOOR = -100f

        const val CAPS_FIRST = 1
        const val CAPS_ALL = 2

        /** A tapped s (or ' then s) after a word ends that word. See withSuffix. */
        @JvmField var SUFFIX_S = true
        /** How many readings of the word before the s get the s. */
        @JvmField var SUFFIX_STEMS = 3
        /** Bonus for the word with the tapped s, over the word and a dropped tap. */
        @JvmField var SUFFIX_BONUS = 2f

        /** Bonus for a capitalized dictionary word (a name) typed after Shift. */
        @JvmField var SHIFT_NAME_BONUS = 3f

        /** Bonus for a word edge before a group typed after Shift. */
        @JvmField var SHIFT_EDGE_BONUS = 20f

        /** Bonus for a word of [TapSwipeCompounds.ALWAYS] read across two groups or more. */
        @JvmField var COMPOUND_BONUS = 16f

        /** How deep in each half's candidates [readsAsHalves] looks. */
        @JvmField var COMPOUND_TOP = 5

        /** Bonus for a word of [TapSwipeCompounds.USUALLY] read across two groups or more. */
        @JvmField var COMPOUND_BONUS_USUALLY = 8f

        /** Weight on the pause before a word edge. 0 turns it off. */
        @JvmField var GAP_WEIGHT = 2f

        /** Weight when the pause argues against an edge (a quick continuation). 0: same as [GAP_WEIGHT]. */
        @JvmField var GAP_WEIGHT_JOIN = 3f

        /**
         * Which pause curve [gapLlr] uses. 0: the 2026-12-07 curve. 1: refitted 2026-12-12 on the
         * correct sentences of the 8 recordings (835 gaps): an edge is rare under 125 ms (1 of 114
         * under 50 ms) and 81 to 98% likely over it.
         */
        @JvmField var GAP_CURVE = 1

        /** Measure the pause before a tap from its touch-down, not its lift. Off: the old way. */
        @JvmField var TAP_DOWN_GAPS = true

        /**
         * [gapLlr] with the thumb known ([GAP_CURVE] 2). Fitted 2026-12-12 on the correct sentences
         * of the 8 recordings. When the other thumb goes on, a pause of 125 ms or more is a word
         * edge almost always. When the same thumb goes on it must travel, and 125 to 175 ms is a coin
         * flip: "any" then "more" swiped by the right thumb from y down to m.
         */
        @JvmStatic
        fun gapLlrThumb(gapMs: Float, sameThumb: Boolean): Float {
            val xs = if (sameThumb) floatArrayOf(0f, 100f, 125f, 140f, 165f, 190f, 225f)
                else floatArrayOf(0f, 40f, 60f, 90f, 115f, 135f, 175f)
            val ys = if (sameThumb) floatArrayOf(-4f, -3.5f, -2f, -0.3f, 0.5f, 1.7f, 3.0f)
                else floatArrayOf(-5f, -4f, -2f, -0.8f, -0.2f, 2.5f, 3.0f)
            return interp(xs, ys, gapMs)
        }

        private fun interp(xs: FloatArray, ys: FloatArray, v: Float): Float {
            if (v <= xs[0]) return ys[0]
            for (k in 1 until xs.size) if (v <= xs[k]) {
                val f = (v - xs[k - 1]) / (xs[k] - xs[k - 1])
                return ys[k - 1] + f * (ys[k] - ys[k - 1])
            }
            return ys.last()
        }

        /** Log-likelihood ratio of a word edge against none, by the pause before it (ms). */
        @JvmStatic
        fun gapLlr(gapMs: Float): Float {
            val xs = if (GAP_CURVE == 1) floatArrayOf(0f, 40f, 60f, 100f, 125f, 140f, 175f, 200f)
                else floatArrayOf(0f, 50f, 100f, 150f, 175f, 225f, 300f)
            val ys = if (GAP_CURVE == 1) floatArrayOf(-5.5f, -4.5f, -2.4f, -2.0f, -1.0f, 1.0f, 2.5f, 3.0f)
                else floatArrayOf(-4f, -3f, -2f, -1.8f, -0.6f, 1.0f, 2.6f)
            if (gapMs <= xs[0]) return ys[0]
            for (k in 1 until xs.size) if (gapMs <= xs[k]) {
                val f = (gapMs - xs[k - 1]) / (xs[k] - xs[k - 1])
                return ys[k - 1] + f * (ys[k] - ys[k - 1])
            }
            return ys.last()
        }

        /** Most the two-thumb timing penalty can take: it tips close calls only. */
        @JvmField var TIMING_CAP = 1000f

        /** Weight on the two-thumb timing penalty. 0 turns it off. */
        @JvmField var TIMING_WEIGHT = 0f

        /** Each letter of a tapped word that is not the key tapped. */
        @JvmField var TAP_SUBST_COST = 5f

        /** A word that does not start or end near where its strokes did. 0 turns it off. */
        @JvmField var EDGE_COST = 3f
        /** Also the end. A lifting finger overshoots, so ends are less sure than starts. */
        @JvmField var EDGE_END = true

        /** Bonus for a word whose double letter matches a key hit twice in a row. 0 turns it off. */
        @JvmField var DOUBLE_BONUS = 3f

        /** Only runs of at most this many strokes are also decoded apart: apart decodes are slow. */
        @JvmField var APART_MAX_STROKES = 2

        /** The apart decode only for runs that hold a swipe too (taps alone are read exactly). */
        @JvmField var APART_NEEDS_SWIPE = false

        /** Also decode apart runs of 4 or 5 strokes that show a double letter. */
        @JvmField var DOUBLE_APART = false

        /** How runs that mix taps and other strokes are decoded: 0 joined, 1 apart, 2 both. */
        @JvmField var TAP_RUNS_APART = 2

        /** Each swipe start or end the word has no letter for, in order. */
        @JvmField var SWIPE_END_COST = 0f
        /** A capitalized word (a name) after the first word of a sentence. */
        /**
         * Streams per thumb instead of per finger order. 0 off; by keyboard side: 1 instead, 2 both,
         * 3 both only when finger order made one stream; by thumb tracking ([thumbs]): 4 instead, 5 both,
         * 6 both only when a finger-order stream mixes the two thumbs.
         */
        @JvmField var SIDE_STREAMS = 6
        /** Stream lab: fill [profile]. */
        @JvmField var PROFILE = false
        /** Decoder beam widths: see [beamFor]. */
        @JvmField var BEAM_MAIN = 300
        @JvmField var BEAM_EXTRA = 150
        @JvmField var BEAM_LONG = 32
        @JvmField var LONG_RUN = 4
        /** A run with a longer pause inside is not one word, and is not decoded. 0: off. */
        @JvmField var MAX_INNER_GAP_MS = 1200f
        /** Within this many keys of the middle, a lone stroke goes to the nearer thumb. */
        @JvmField var MIDDLE_KEYS = 0.6f
        /** Cost of a word only the per-thumb decode offered: a wrong thumb split also reads well. */
        @JvmField var SIDE_ONLY_COST = 4f

        /** The x between the g and h keys, in the decoder's normalized space. */
        fun sideSplit(): Float? {
            val g = SwipeDecoderDictionary.normalizedKeyPosition('g'.code) ?: return null
            val h = SwipeDecoderDictionary.normalizedKeyPosition('h'.code) ?: return null
            return (g[0] + h[0]) / 2f
        }

        @JvmField var PROPER_COST = 3f
        // Not "may" or "march": as common lowercase words they must keep the cost.
        private val CALENDAR_WORDS = setOf("monday", "tuesday", "wednesday", "thursday", "friday",
            "saturday", "sunday", "january", "february", "april", "june", "july",
            "august", "september", "october", "november", "december")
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
