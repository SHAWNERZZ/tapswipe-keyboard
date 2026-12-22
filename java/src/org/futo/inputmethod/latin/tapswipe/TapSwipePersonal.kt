package org.futo.inputmethod.latin.tapswipe

import kotlin.math.ln

/**
 * How often this user types a word, or a pair of words, from the learned history dictionary. A
 * bonus on top of the decoder's general frequency, so words you type often win close calls.
 *
 * The history keeps a use count per word and per word pair: up by one each time it is typed
 * (dynamic_language_model_probability_utils.h; the level stays 0 in this dictionary format). The
 * bonus grows with the logarithm of the count, so the first few uses count most, and it is full at
 * [FULL_COUNT] uses.
 *
 * Added 2026-11-14: "because" typed with two thumbs lost to "beaches" by 0.15, and then to the
 * split "be cage". The general model favored "because", but the shape cost cancelled it.
 */
object TapSwipePersonal {
    interface Source {
        /** How often [word] was typed, 0 when never. */
        fun wordCount(word: String): Int

        /** How often [word] was typed right after [prev], 0 when never. */
        fun pairCount(prev: String, word: String): Int

        /** Every word typed right after [prev], lower case, with its count. */
        fun nextWords(prev: String): Map<String, Int> = emptyMap()
    }

    @JvmStatic
    @Volatile
    var source: Source? = null

    /** Bonus for a whole word at [FULL_COUNT] uses. Tuned 2026-11-14 on "because" and "another". */
    @JvmField var WORD_WEIGHT = 6f

    /**
     * Bonus for a word pair at [FULL_COUNT] uses: "see you" after "see". Half the word bonus: a pair
     * is the stronger evidence, but a wrong one learned costs more, and both add up.
     */
    @JvmField var PAIR_WEIGHT = 3f

    /** Uses at which the bonus is full. */
    @JvmField var FULL_COUNT = 20

    /** 0 for never typed, 1 at [FULL_COUNT] uses or more. */
    @JvmStatic
    fun strength(count: Int): Float =
        ln((count.coerceIn(0, FULL_COUNT) + 1).toFloat()) / ln((FULL_COUNT + 1).toFloat())

    private fun forms(word: String): List<String> {
        val lower = word.lowercase()
        val cap = lower.replaceFirstChar { it.uppercaseChar() }
        return listOf(word, lower, cap).distinct()
    }

    @JvmStatic
    fun wordCount(word: String): Int {
        val s = source ?: return 0
        return try { forms(word).maxOf { s.wordCount(it) } } catch (t: Throwable) { 0 }
    }

    @JvmStatic
    fun pairCount(prev: String, word: String): Int {
        val s = source ?: return 0
        return try { forms(prev).maxOf { p -> s.pairCount(p, word) } } catch (t: Throwable) { 0 }
    }

    /** The words typed after [prev] in any of its forms, lower case, with their counts. */
    @JvmStatic
    fun nextWords(prev: String): Map<String, Int> {
        val s = source ?: return emptyMap()
        return try {
            val out = HashMap<String, Int>()
            for (f in forms(prev)) for ((w, c) in s.nextWords(f)) out[w] = maxOf(out[w] ?: 0, c)
            out
        } catch (t: Throwable) { emptyMap() }
    }

    /** Bonus for [word] after a previous word whose [next] words are given (see [nextWords]). */
    @JvmStatic
    fun pairBonus(next: Map<String, Int>, word: String): Float {
        val c = next[word.lowercase()] ?: return 0f
        return PAIR_WEIGHT * strength(c)
    }

    /** Bonus for one word, for choosing among the decoder's candidates: its use, and the user's votes. */
    @JvmStatic
    fun wordBonus(word: String): Float = if (source == null) 0f else
        WORD_WEIGHT * strength(wordCount(word)) + TapSwipeWordVotes.POINTS * TapSwipeWordVotes.steps(word)
}
