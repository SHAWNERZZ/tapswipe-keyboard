package org.futo.inputmethod.latin.tapswipe

import android.content.Context
import org.futo.inputmethod.latin.BinaryDictionary
import org.futo.inputmethod.latin.Dictionary
import java.io.File
import java.util.Locale

/**
 * What the keyboard learned from your typing: each word's use count, and how often each word
 * followed another. Read from the learned history dictionary (the one TapSwipePersonal scores
 * with), for the "Learned from your typing" settings screen.
 */
data class LearnedHistory(
    val name: String,
    /** Words by use count, most used first. Words with no uses left are not listed. */
    val words: List<Entry>,
    /** Word pairs by use count, most used first. */
    val pairs: List<Pair>,
    /** True when the file could not be read. */
    val failed: Boolean = false,
) {
    data class Entry(val word: String, val count: Int)
    data class Pair(val first: String, val second: String, val count: Int)

    val totalUses: Int get() = words.sumOf { it.count }

    private val byWord: Map<String, Entry> by lazy { words.associateBy { it.word } }
    private val after: Map<String, List<Pair>> by lazy { pairs.groupBy { it.first } }
    private val before: Map<String, List<Pair>> by lazy { pairs.groupBy { it.second } }

    fun entry(word: String): Entry? = byWord[word]

    /** Words typed right after [word], most often first. */
    fun typedAfter(word: String): List<Pair> = after[word].orEmpty()

    /** Words typed right before [word], most often first. */
    fun typedBefore(word: String): List<Pair> = before[word].orEmpty()

    companion object {
        /**
         * Builds the lists from raw entries: (word, count, words typed after it with counts).
         * Drops entries with no uses, which forgetting can leave behind.
         */
        fun of(name: String, raw: List<Triple<String, Int, List<kotlin.Pair<String, Int>>>>): LearnedHistory {
            val words = raw.filter { it.second > 0 }
                .map { Entry(it.first, it.second) }
                .sortedWith(compareByDescending<Entry> { it.count }.thenBy { it.word.lowercase() })
            val pairs = raw.flatMap { (first, _, next) ->
                next.filter { it.second > 0 }.map { Pair(first, it.first, it.second) }
            }.sortedWith(compareByDescending<Pair> { it.count }.thenBy { it.first.lowercase() })
            return LearnedHistory(name, words, pairs)
        }
    }
}

object LearnedHistoryReader {
    private const val PREFIX = "UserHistoryDictionary"

    /** The learned history folders, one per language: `UserHistoryDictionary.en_US.dict`. */
    @JvmStatic
    fun folders(context: Context): List<File> =
        context.filesDir.listFiles()?.filter { it.isDirectory && it.name.startsWith(PREFIX) }
            ?.sortedBy { it.name }.orEmpty()

    /** The language of a history folder, for display: `en_US` from `UserHistoryDictionary.en_US.dict`. */
    @JvmStatic
    fun localeOf(folder: File): Locale? {
        val tag = folder.name.removePrefix("$PREFIX.").removeSuffix(".dict")
        if (tag.isEmpty() || tag == folder.name) return null
        val parts = tag.split('_')
        return if (parts.size >= 2) Locale(parts[0], parts[1]) else Locale(parts[0])
    }

    /**
     * Reads a history folder. Works on a copy in the cache, so the keyboard can keep writing the
     * real one. The keyboard saves about 5 seconds after typing stops; words newer than that are
     * not in the file yet.
     */
    @JvmStatic
    fun read(context: Context, folder: File): LearnedHistory? {
        val copy = File(context.cacheDir, "learned-history/${folder.name}")
        copy.deleteRecursively()
        copy.mkdirs()
        folder.listFiles()?.forEach { it.copyTo(File(copy, it.name), overwrite = true) }
        val dict = BinaryDictionary(copy.absolutePath, 0, copy.length(), true,
            localeOf(folder) ?: Locale.ROOT, Dictionary.TYPE_USER_HISTORY, false)
        dict.setFeedsSwipeDecoder(false)
        try {
            if (!dict.isValidDictionary) {
                android.util.Log.e("LearnedWords", "not a valid dictionary: ${folder.name}, files " +
                    copy.listFiles()?.joinToString { "${it.name}=${it.length()}" })
                return null
            }
            val raw = ArrayList<Triple<String, Int, List<kotlin.Pair<String, Int>>>>()
            var token = 0
            var guard = 0
            do {
                val r = dict.getNextWordProperty(token)
                val p = r.mWordProperty
                if (p != null && !p.mIsBeginningOfSentence && !p.mIsNotAWord && p.mProbabilityInfo != null) {
                    val next = p.mNgrams.orEmpty()
                        .filter { it.mNgramContext.prevWordCount == 1 && it.mTargetWord?.mProbabilityInfo != null }
                        .map { it.mTargetWord.mWord to unwrap(it.mTargetWord.mProbabilityInfo.mCount) }
                    raw.add(Triple(p.mWord, unwrap(p.mProbabilityInfo.mCount), next))
                }
                token = r.mNextToken
            } while (token != 0 && ++guard < 200_000)
            return LearnedHistory.of(folder.name, raw)
        } finally {
            dict.close()
            copy.deleteRecursively()
        }
    }

    /** A count that wrapped from 0 to 65535 (a forget on a zero count, fixed 2026-12-19) shows as 0. */
    private fun unwrap(c: Int): Int =
        if (c >= org.futo.inputmethod.latin.ExpandableBinaryDictionary.WRAPPED_COUNT) 0 else c
}
