package org.futo.inputmethod.latin.tapswipe

/** Short words that a run of taps may spell on its own. Used by the spaceless scorer. */
object TapSwipeShortWords {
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
