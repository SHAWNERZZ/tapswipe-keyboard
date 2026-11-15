package org.futo.inputmethod.latin.tapswipe

/**
 * Where the words are in one TapSwipe stroke list, decided once, when the word is over.
 *
 * Short words (one to three letters) are often tapped. Longer words hold a swipe. So the tap runs at
 * the two ends of a stroke list are where a second or third word can hide: tap `I`, swipe `want`,
 * tap `a` is `I want a`, not `Intra`. And a tap run can also finish the swiped word: swipe `cat`, tap
 * `s` is `cats`. This compares every way of cutting the end tap runs into short words, and keeps the
 * reading that scores best.
 *
 * ### One score for every reading
 *
 * Each reading is a list of pieces. A swiped piece (the strokes from the first swipe to the last,
 * plus any taps that stayed attached) gets the decoder's own score for its best word, decoded with
 * the words before it as context. A tapped piece is exact text, so it has no shape to fit. It gets
 * the language part of the decoder's score instead: how likely the context model finds that word
 * next. Every extra word costs [EXTRA_WORD_COST], because a reading with more words always has more
 * chances to fit. On a near tie ([TIE]) the single-word reading wins: a wrong join is cheaper to fix
 * than a wrong split, and it is what the keyboard did before.
 *
 * Pure, so the rule is tested without a device. The decoder and the language model stay with the
 * caller through [Scorer]. See `docs/plans/AUTO_SPACING.md`, "Redesign: decide once, at the pause".
 */
object TapSwipeSegmenter {

    /** The longest tapped word considered. Longer words hold a swipe. */
    const val MAX_TAP_WORD = 3

    /** At most this many tapped words at each end of a stroke list (`this` + `is a`). */
    const val MAX_TAP_WORDS_PER_END = 2

    /**
     * What each word beyond the first costs. Needs calibration against `split_check.py` and the
     * user's recordings: too low splits real words (`cats`), too high never splits.
     */
    @JvmField var EXTRA_WORD_COST = 2.0f

    /**
     * What a one-letter word tapped in front of a swipe costs on top of [EXTRA_WORD_COST].
     *
     * Tapping the first letter and swiping the rest is also how the user types long words:
     * `another`, `actually`, `available`. The single-word reading pays for that tap in its shape
     * score, because the tap is a lone point far from where the swipe starts. The split reading
     * does not. So `a` + `bitter` beat `another` by 4.7 to 5.8 in the user's recordings, while
     * correct splits (`a lot`, `I think`, `I want a`) won by 9.3 or more. Set 2026-11-13.
     */
    @JvmField var LEAD_LETTER_COST = 5.0f

    /**
     * In a split, the swiped part must score above this. Below it the decoder found no good word
     * for the swipe on its own, and splitting only trades one bad word for another plus a stray
     * letter: `a` + `eponymy` (-67) for `appointment` (-110). Raised from 0 after the user's phone
     * test of 2026-11-13: the wrong splits `a bout` (for about) and `be via` (for because) read their
     * swipe at 1.6 and 3.2, the right ones at 15.2 and 15.5. Correct splits in the split test read
     * their swipe at 4.6 or more.
     */
    @JvmField var MIN_SPLIT_SWIPE_SCORE = 4f

    /**
     * A split must win by more than this, or the single word stays. Set from the split test on
     * 2026-11-13: correct splits won by 2.8 or more (most by over 9), and the wrong `may be` for
     * `maybe` won by 1.0.
     */
    @JvmField var TIE = 2.0f

    /**
     * One stroke as the segmenter sees it: a swipe, or a tap on a known letter. [gesture] is the
     * two-thumb gesture it came from, or -1 (see TapSwipeSession.Stroke.gesture).
     */
    class StrokeInfo @JvmOverloads constructor(
        @JvmField val isSwipe: Boolean, @JvmField val letter: Char, @JvmField val gesture: Int = -1)

    /** Whether a word may end between strokes [i] - 1 and [i]: not inside one two-thumb gesture. */
    private fun canCut(strokes: List<StrokeInfo>, i: Int): Boolean {
        val g = strokes[i].gesture
        return g < 0 || strokes[i - 1].gesture != g
    }

    /** One word of a reading: strokes [from] until [to], and its text. */
    data class Piece(val from: Int, val to: Int, val text: String, val tapped: Boolean, val score: Float)

    data class Reading(val pieces: List<Piece>, val score: Float) {
        val words: List<String> get() = pieces.map { it.text }
        val isSplit: Boolean get() = pieces.size > 1
        override fun toString(): String =
            pieces.joinToString(" + ") { "${it.text}(${"%.1f".format(it.score)})" } +
                " = ${"%.1f".format(score)}"
    }

    data class Result(val best: Reading, val single: Reading?, val considered: List<Reading>)

    /** The decoder and language model, supplied by the caller so the rule stays pure. */
    interface Scorer {
        /**
         * The best word for strokes [from] until [to], decoded with [context] as the words before
         * it, and the decoder's score for it. Null when no word fits.
         */
        fun decode(from: Int, to: Int, context: List<String>): Pair<String, Float>?

        /**
         * The score of [word] typed exactly, after [context]. Null when [word] may not stand alone
         * as a tapped word (not a word, or a single letter that is not `a` or `I`).
         */
        fun tappedWord(word: String, context: List<String>): Float?

        /** A bonus for how often the user types these words in this order. See TapSwipePersonal. */
        fun personal(words: List<String>): Float = 0f

        /**
         * The cost of reading taps [from] until [to] as exactly their letters: how far they landed
         * from the key centres. A whole-word decode already pays for this in its shape score; a
         * tapped word must pay too, or a split gets a perfect shape for free.
         */
        fun tapCost(from: Int, to: Int): Float = 0f
    }

    /**
     * The best reading of [strokes], or null when there is nothing to judge: no swipe, or no taps
     * at either end.
     *
     * @param context the words before this stroke list
     */
    @JvmStatic
    fun segment(strokes: List<StrokeInfo>, context: List<String>, scorer: Scorer): Result? {
        val n = strokes.size
        val first = strokes.indexOfFirst { it.isSwipe }
        if (first < 0) return null
        val last = strokes.indexOfLast { it.isSwipe }
        val leadTaps = first
        val trailTaps = n - 1 - last
        val swipes = strokes.count { it.isSwipe }
        if (leadTaps == 0 && trailTaps == 0 && (swipes < 2 || !SHORT_SWIPE_WORDS)) return null

        val considered = ArrayList<Reading>()
        // A short swipe at either end may be a word of its own ("my" + "friend"), like a short
        // tapped word. Only with another swipe left for the middle.
        val canSwipeLead = SHORT_SWIPE_WORDS && swipes >= 2 && strokes[0].isSwipe
        val canSwipeTrail = SHORT_SWIPE_WORDS && swipes >= 2 && strokes[n - 1].isSwipe
        for (swipeLead in listOf(false, true)) {
            if (swipeLead && !canSwipeLead) continue
            for (swipeTrail in listOf(false, true)) {
                if (swipeTrail && !canSwipeTrail) continue
                // How many leading taps leave the swiped word, and how many trailing ones.
                val aMax = if (swipeLead) 0 else minOf(leadTaps, MAX_TAP_WORD * MAX_TAP_WORDS_PER_END)
                val bMax = if (swipeTrail) 0 else minOf(trailTaps, MAX_TAP_WORD * MAX_TAP_WORDS_PER_END)
                for (a in 0..aMax) {
                    for (b in 0..bMax) {
                        for (lead in partitions(strokes, 0, a)) {
                            for (trail in partitions(strokes, n - b, n)) {
                                reading(strokes, a, n - b, lead, trail, context, scorer, swipeLead, swipeTrail)
                                    ?.let { considered.add(it) }
                            }
                        }
                    }
                }
            }
        }
        if (considered.isEmpty()) return null
        val single = considered.firstOrNull { !it.isSplit }
        var best = considered.maxByOrNull { it.score }!!
        if (single != null && best.isSplit && best.score - single.score <= TIE) best = single
        return Result(best, single, considered)
    }

    /**
     * How far the joined reading must beat the two words apart before a rejoin. Above [TIE],
     * because the pause before the second part is itself evidence of a word boundary. Set
     * 2026-11-14; see [rejoin].
     */
    @JvmField var REJOIN_MARGIN = 1.0f

    /**
     * A previous word read below this is likely a fragment of a longer word (`Celle` for `cele`,
     * `Evey` for `every`). Then the second part often reads as a real word of its own (`creation`,
     * `thing`), which makes "apart" look good, so [rejoin] accepts a joined reading that is a real
     * word ([FRAGMENT_JOINED_MIN]) and at most [FRAGMENT_SLACK] behind. Set 2026-11-14 from the
     * rejoin test: fragments trailed by 4.5 and 7.5; real pairs with a weak first word trailed by 14
     * and 25.
     */
    @JvmField var FRAGMENT_SCORE = 6.0f
    @JvmField var FRAGMENT_JOINED_MIN = 6.0f
    @JvmField var FRAGMENT_SLACK = 8.0f

    /**
     * Whether the previous word and this one are really one word that a pause split.
     *
     * [strokes] holds the previous word's strokes (the first [prefixCount]) followed by this word's.
     * [prefixWord] is the previous word as committed. [context] is the text before the previous
     * word. The joined reading is a decode of every stroke. The apart reading is the previous word
     * as decoded on its own, plus this word decoded with it as context (or, for taps only, scored as
     * a tapped word), less [EXTRA_WORD_COST]. Join only when joined wins by more than
     * [REJOIN_MARGIN].
     *
     * @return the joined word, or null to keep the two words
     */
    @JvmStatic
    fun rejoin(strokes: List<StrokeInfo>, prefixCount: Int, prefixWord: String, context: List<String>,
               scorer: Scorer): String? {
        val n = strokes.size
        if (prefixCount <= 0 || prefixCount >= n || !canCut(strokes, prefixCount)) return null
        val (joined, joinedScore) = scorer.decode(0, n, context) ?: return null
        if (joined.isEmpty() || joined.equals(prefixWord, ignoreCase = true)) return null
        val (_, leftScore) = scorer.decode(0, prefixCount, context) ?: return joined
        val ctx = context + contextForm(prefixWord)
        val rightHasSwipe = (prefixCount until n).any { strokes[it].isSwipe }
        val rightScore = if (rightHasSwipe) {
            scorer.decode(prefixCount, n, ctx)?.second
        } else {
            val letters = buildString { for (i in prefixCount until n) append(strokes[i].letter) }
            scorer.tappedWord(letters, ctx)
        }
        // This part reads as no word at all on its own: strong evidence it belongs to the word before.
        if (rightScore == null) {
            lastRejoinDetail = "$joined %.1f vs $prefixWord %.1f + (no word)".format(joinedScore, leftScore)
            return if (joinedScore > leftScore) joined else null
        }
        val apart = leftScore + rightScore - EXTRA_WORD_COST
        lastRejoinDetail = "$joined %.1f vs apart %.1f (%.1f + %.1f - %.1f)".format(
            joinedScore, apart, leftScore, rightScore, EXTRA_WORD_COST)
        if (joinedScore - apart > REJOIN_MARGIN) return joined
        val fragment = leftScore < FRAGMENT_SCORE && joinedScore >= FRAGMENT_JOINED_MIN &&
            joinedScore >= apart - FRAGMENT_SLACK
        return if (fragment) joined else null
    }

    /** The scores behind the last [rejoin] verdict, for the typing test recorder. */
    @JvmStatic
    @Volatile
    var lastRejoinDetail: String = ""

    /** Ways to cut taps [from] until [to] into one or two words of 1 to [MAX_TAP_WORD] letters. */
    private fun partitions(strokes: List<StrokeInfo>, from: Int, to: Int): List<List<String>> {
        val len = to - from
        if (len == 0) return listOf(emptyList())
        val text = buildString { for (i in from until to) append(strokes[i].letter) }
        val out = ArrayList<List<String>>()
        if (len <= MAX_TAP_WORD) out.add(listOf(text))
        if (MAX_TAP_WORDS_PER_END >= 2) {
            for (cut in 1 until len) {
                if (cut <= MAX_TAP_WORD && len - cut <= MAX_TAP_WORD) {
                    out.add(listOf(text.substring(0, cut), text.substring(cut)))
                }
            }
        }
        return out
    }

    private fun reading(
        strokes: List<StrokeInfo>, midFrom0: Int, midTo0: Int,
        lead: List<String>, trail: List<String>, context: List<String>, scorer: Scorer,
        swipeLead: Boolean = false, swipeTrail: Boolean = false
    ): Reading? {
        val n = strokes.size
        val pieces = ArrayList<Piece>()
        val ctx = ArrayList(context)
        var at = 0
        for (w in lead) {
            val s = scorer.tappedWord(w, ctx) ?: return null
            pieces.add(Piece(at, at + w.length, w, true, s))
            at += w.length
            ctx.add(contextForm(w))
        }
        var midFrom = midFrom0
        var midTo = midTo0
        if (swipeLead) {
            val piece = shortSwipeWord(0, 1, ctx, scorer) ?: return null
            pieces.add(piece)
            ctx.add(contextForm(piece.text))
            midFrom = 1
        }
        if (swipeTrail) midTo = n - 1
        if (midFrom >= midTo || (midFrom until midTo).none { strokes[it].isSwipe }) return null
        val split = lead.isNotEmpty() || trail.isNotEmpty() || swipeLead || swipeTrail
        val (word, s) = scorer.decode(midFrom, midTo, ctx) ?: return null
        if (word.isEmpty()) return null
        if (split && s <= MIN_SPLIT_SWIPE_SCORE) return null
        pieces.add(Piece(midFrom, midTo, word, false, s))
        ctx.add(word)
        if (swipeTrail) {
            val piece = shortSwipeWord(n - 1, n, ctx, scorer) ?: return null
            pieces.add(piece)
            ctx.add(contextForm(piece.text))
        }
        at = midTo
        for (w in trail) {
            val ts = scorer.tappedWord(w, ctx) ?: return null
            pieces.add(Piece(at, at + w.length, w, true, ts))
            at += w.length
            ctx.add(contextForm(w))
        }
        // Fingers that were down at the same time are one word.
        for (k in 1 until pieces.size) if (!canCut(strokes, pieces[k].from)) return null
        val leadLetter = if (lead.firstOrNull()?.length == 1) LEAD_LETTER_COST else 0f
        val tapCost = pieces.filter { it.tapped }.sumOf { scorer.tapCost(it.from, it.to).toDouble() }.toFloat()
        val total = pieces.sumOf { it.score.toDouble() }.toFloat() -
            EXTRA_WORD_COST * (pieces.size - 1) - leadLetter - tapCost +
            scorer.personal(pieces.map { it.text })
        return Reading(pieces, total)
    }

    /**
     * Whether a short swipe at either end may be a word of its own. Off by default (2026-11-14):
     * in the user's real typing all 10 such splits were wrong ("its" -> "it as", "house" -> "you
     * see"), because a two-thumb typist swipes one word as two strokes. The setting
     * TapSwipeShortSwipeSplitSetting turns it on, for testing.
     */
    @JvmField @Volatile var SHORT_SWIPE_WORDS = false

    /**
     * A swipe at the end of a stroke list read as a word of its own: only when it reads as a short
     * word ([MAX_TAP_WORD] letters or fewer) with a confident score. Longer pieces stay with the
     * word, so a word swiped in two parts ("every" + "thing") is never split here. Added
     * 2026-11-14: "my" + "friend" swiped in one burst read as "Mysteries".
     */
    private fun shortSwipeWord(from: Int, to: Int, ctx: List<String>, scorer: Scorer): Piece? {
        val (word, score) = scorer.decode(from, to, ctx) ?: return null
        if (word.isEmpty() || word.length > MAX_TAP_WORD || score <= MIN_SPLIT_SWIPE_SCORE) return null
        return Piece(from, to, word, false, score)
    }

    /**
     * A tapped word as the language model should see it. A lowercase `i` reads to the model as a
     * different word from the pronoun, and it pulled `think` after it down to `tink`.
     */
    @JvmStatic
    fun contextForm(word: String): String = if (word == "i") "I" else word

    /**
     * Short words that may stand alone when tapped. A single letter must be on this list, because
     * every dictionary holds every letter. Two and three letter words need the caller's dictionary
     * check as well; this list only keeps junk entries (`th`, `wh`) out.
     */
    @JvmField val ONE_LETTER_WORDS = setOf("a", "i")

    /**
     * Common English words of two and three letters. A tapped word on this list may stand alone even
     * when the context model does not rank it among the likely next words; it then gets a low score
     * instead of none. Without this, `we` after `in the` could never be a word of its own.
     */
    @JvmField val COMMON_SHORT_WORDS = setOf(
        "am", "an", "as", "at", "be", "by", "do", "go", "he", "hi", "if", "in", "is", "it", "me",
        "my", "no", "of", "oh", "ok", "on", "or", "so", "to", "up", "us", "we", "ya", "ye", "yo",
        "all", "and", "any", "are", "ask", "bad", "big", "but", "buy", "can", "car", "day", "did",
        "dog", "eat", "end", "far", "few", "for", "fun", "get", "got", "had", "has", "her", "him",
        "his", "hot", "how", "its", "job", "let", "lot", "man", "may", "men", "new", "nor", "not",
        "now", "off", "old", "one", "our", "out", "own", "pay", "put", "ran", "red", "run", "saw",
        "say", "see", "set", "she", "sit", "six", "son", "ten", "the", "too", "top", "try", "two",
        "use", "via", "war", "was", "way", "who", "why", "win", "yes", "yet", "you")
}
