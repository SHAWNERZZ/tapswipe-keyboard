package org.futo.inputmethod.latin.tapswipe

/**
 * The words behind the word history strip (docs/strip/DESIGN.md): the text around the cursor, and the
 * other readings the keyboard remembers for words in it.
 *
 * The text itself says which words there are; this class only remembers readings, by position. A
 * change of the text moves the words after it and forgets those it touched, so hand edits,
 * punctuation and words typed without spaceless typing need no care of their own.
 *
 * Positions are absolute in the field. Plain Kotlin, main thread only; see TapSwipeWordHistoryTest.
 */
class TapSwipeWordHistory {
    /**
     * One reading. [covers]: how many words it replaces, counting back from its own word: the
     * Peck reading "chorizo" covers the three words "or I do".
     */
    class Option(@JvmField val text: String, @JvmField val peck: Boolean = false, @JvmField val covers: Int = 1)

    /**
     * A word (or the words of one reading) with its [readings], best first. The first [RING] turn as
     * a ring; the rest fill in when the Peck reading goes ([dropPecks]) or the user bans one ([ban]).
     */
    class Word(@JvmField var start: Int, private val readings: List<Option>) {
        @JvmField var ring = readings.take(RING)
        @JvmField var at = 0
        /** The text as it stands in the field: the reading with the capital it was written with. */
        @JvmField var text = ring[0].text
        /** What the shown reading replaced besides its own word ("or I "), and the words in it. */
        @JvmField var under = ""
        @JvmField var underWords: List<Word> = emptyList()
        val end: Int get() = start + text.length
        val shown: Option get() = ring[at]

        private var peckGone = false

        internal fun dropPeck(): Boolean {
            if (shown.peck || ring.none { it.peck }) return false
            peckGone = true
            refill(emptySet())
            return true
        }

        internal fun allowed(banned: Set<String>) =
            readings.filter { !(peckGone && it.peck) && it.text.lowercase() !in banned }.take(RING)

        /** The ring without [banned] readings. The one in the text stays, whatever it is. */
        internal fun refill(banned: Set<String>) {
            val now = shown
            val left = allowed(banned)
            ring = if (now in left) left else (listOf(now) + left).take(RING)
            at = ring.indexOf(now)
        }
    }

    /** A change to make in the field: [start] until [end], which reads [old], becomes [text]. */
    class Edit(@JvmField val start: Int, @JvmField val end: Int, @JvmField val old: String, @JvmField val text: String,
               internal val word: Word, internal val ring: List<Option>, internal val at: Int, internal val wordStart: Int,
               internal val under: String, internal val underWords: List<Word>, internal val restored: List<Word>)

    /** One place in the strip. [above] and [below] are null when there is no such reading. */
    class Chip(@JvmField val start: Int, @JvmField val end: Int, @JvmField val text: String,
               @JvmField val above: String?, @JvmField val below: String?,
               @JvmField val peck: Boolean, @JvmField val abovePeck: Boolean, @JvmField val belowPeck: Boolean,
               /** A reading offered by a later word would replace this one too. */
               @JvmField val covered: Boolean, @JvmField val word: Word?)

    private var base = 0
    private var text = ""
    private val words = ArrayList<Word>()

    val windowStart: Int get() = base
    val windowText: String get() = text

    /** Whether any word has readings: nothing to undo or learn otherwise. */
    val isEmpty: Boolean get() = words.isEmpty()

    fun clear() { base = 0; text = ""; words.clear(); banned.clear() }

    /** The field reads [newText] from position [newBase]. Words move with their text. */
    fun update(newBase: Int, newText: String) {
        val oldEnd = base + text.length
        val newEnd = newBase + newText.length
        if (newText.isEmpty() && newBase == 0) words.clear()
        val from = maxOf(base, newBase)
        if (words.isNotEmpty() && from <= minOf(oldEnd, newEnd)) {
            var p = from
            while (p < oldEnd && p < newEnd && text[p - base] == newText[p - newBase]) p++
            if (p < oldEnd && p < newEnd || oldEnd != newEnd) {
                var s = 0
                while (oldEnd - s > p && newEnd - s > p && text[oldEnd - s - 1 - base] == newText[newEnd - s - 1 - newBase]) s++
                val keepFrom = oldEnd - s
                val it = words.iterator()
                while (it.hasNext()) {
                    val w = it.next()
                    if (w.end <= p) continue
                    if (w.start >= keepFrom) move(w, newEnd - oldEnd) else it.remove()
                }
            }
        }
        base = newBase
        text = newText
    }

    private fun move(w: Word, by: Int) {
        w.start += by
        w.underWords.forEach { move(it, by) }
    }

    /**
     * The words just before [cursor] have these [readings], oldest first; each word's first reading
     * is the word as written. Stops at the first word that does not match the text.
     */
    fun attach(readings: List<List<Option>>, cursor: Int) {
        var p = cursor
        for (ring in readings.asReversed()) {
            while (p > base && p - base <= text.length && !isWordChar(text[p - base - 1])) p--
            val w = ring.firstOrNull()?.text ?: continue
            val s = p - w.length
            if (s < base || p - base > text.length || !text.regionMatches(s - base, w, 0, w.length, ignoreCase = true)) return
            if (s > base && isWordChar(text[s - base - 1])) return
            words.removeAll { it.start < p && it.end > s }
            words.add(Word(s, ring).also { it.text = text.substring(s - base, p - base) })
            p = s
        }
    }

    /**
     * The words are finished: the taps as typed are no longer a reading to pick. A word that shows
     * them keeps its ring, so the choice can still be undone. True when a word changed.
     */
    fun dropPecks(): Boolean = words.count { it.dropPeck() } > 0

    /** The word that starts at [start] and reads [shown], if it still does. */
    fun find(start: Int, shown: String): Word? =
        words.firstOrNull { it.start == start && it.text == shown && stands(it) }

    private fun stands(w: Word): Boolean = w.start >= base && w.end - base <= text.length &&
        text.startsWith(w.text, w.start - base) && (w.end - base == text.length || !isWordChar(text[w.end - base])) &&
        (w.start == base || !isWordChar(text[w.start - base - 1]))

    /** The words in the text, oldest first. */
    fun chips(): List<Chip> {
        val byStart = HashMap<Int, Word>()
        for (w in words) if (stands(w)) byStart[w.start] = w
        val out = ArrayList<Chip>()
        var i = 0
        while (i < text.length) {
            if (text[i].isWhitespace()) { i++; continue }
            var e = i
            while (e < text.length && !text[e].isWhitespace()) e++
            // The token without the punctuation around it.
            var a = i
            while (a < e && !isWordChar(text[a])) a++
            val w = byStart[base + a] ?: byStart[base + i]
            if (w != null) while (e < text.length && base + e < w.end) {
                while (e < text.length && text[e].isWhitespace()) e++
                while (e < text.length && !text[e].isWhitespace()) e++
            }
            var b = e
            while (b > a && !isWordChar(text[b - 1])) b--
            val n = w?.ring?.size ?: 1
            val down = if (w != null && n > 1) (w.at + 1) % n else -1
            val up = if (w != null && n > 2) (w.at + n - 1) % n else -1
            fun shown(k: Int) = if (k < 0) null else w!!.run {
                // What the reading would restore is part of it: "or I do" beside "chorizo".
                val o = ring[k]
                val words = if (under.isEmpty()) emptyList() else under.trim().split(Regex("\\s+"))
                (words.dropLast(minOf(o.covers - 1, words.size)) + o.text).joinToString(" ")
            }
            out.add(Chip(base + i, base + (if (b > a) b else e), text.substring(i, e), shown(up), shown(down),
                w?.shown?.peck == true, up >= 0 && w!!.ring[up].peck, down >= 0 && w!!.ring[down].peck, false, w))
            i = e
        }
        // A reading that would replace several words marks them all.
        for (k in out.indices.reversed()) {
            val w = out[k].word ?: continue
            if (w.shown.covers > 1) continue
            val covers = w.ring.maxOf { it.covers }
            if (covers > 1) for (j in maxOf(0, k - covers + 1)..k)
                out[j] = out[j].run { Chip(start, end, text, above, below, peck, abovePeck, belowPeck, true, word) }
        }
        return out
    }

    /**
     * Turns [w] one reading on: [up] brings the reading below into the text. Returns the change to
     * make in the field, or null when there is no other reading that fits. Nothing changes here
     * until [applied].
     */
    fun roll(w: Word, up: Boolean): Edit? {
        val n = w.ring.size
        for (step in 1 until n) {
            val at = Math.floorMod(w.at + if (up) step else -step, n)
            edit(w, w.ring, at)?.let { return it }
        }
        return null
    }

    /** Readings the user banned from the strip while it is open: lower case. */
    private val banned = HashSet<String>()

    /**
     * No word offers [text] any more. Returns the change that puts the best other reading of [w] in
     * its place, or null when [w] has none, or is null.
     */
    fun ban(text: String, w: Word?): Edit? {
        banned.add(text.lowercase())
        words.forEach { it.refill(banned) }
        if (w == null) return null
        val ring = w.allowed(banned).filter { it !== w.shown && !it.peck }
        return ring.indices.firstNotNullOfOrNull { edit(w, ring, it) }
    }

    /** Takes [ban] back. Returns the change that puts [was] back in [w], if it had been replaced. */
    fun unban(text: String, w: Word?, was: Option?): Edit? {
        banned.remove(text.lowercase())
        words.forEach { it.refill(banned) }
        if (w == null || was == null || w.shown === was) return null
        val at = w.ring.indexOf(was)
        return if (at < 0) null else edit(w, w.ring, at)
    }

    private fun edit(w: Word, ring: List<Option>, at: Int): Edit? {
        if (!stands(w)) return null
        val next = ring[at]
        // The line before the word as it was before any reading replaced several words.
        val before = text.substring(0, w.start - base) + w.under
        var q = before.length
        repeat(next.covers - 1) {
            var e = q
            while (e > 0 && before[e - 1] == ' ') e--
            var s = e
            while (s > 0 && !before[s - 1].isWhitespace()) s--
            if (s == e) return null
            q = s
        }
        val from = minOf(q, w.start - base)
        val inUnder = w.underWords.partition { it.start - base >= q }
        val outside = words.filter { it !== w && it.start - base >= q && it.start < w.start }
        return Edit(base + from, w.end, text.substring(from, w.end - base), before.substring(from, q) + next.text,
            w, ring, at, base + q, before.substring(q), outside + inUnder.first, inUnder.second)
    }

    /** The field took [e]. */
    fun applied(e: Edit) {
        val by = e.text.length - (e.end - e.start)
        text = text.replaceRange(e.start - base, e.end - base, e.text)
        words.removeAll { it !== e.word && it in e.underWords }
        for (o in words) if (o !== e.word && o.start >= e.end) move(o, by)
        words.addAll(e.restored)
        e.word.run {
            ring = e.ring
            at = e.at
            start = e.wordStart
            text = ring[e.at].text
            under = e.under
            underWords = e.underWords
        }
    }

    companion object {
        const val RING = 3

        fun isWordChar(c: Char) = c.isLetterOrDigit() || c == '\''

        /** The words in [text] with the word before each on its line and sentence, or null. */
        fun wordsWithContext(text: String): List<Pair<String, String?>> {
            var prev: String? = null
            var last = 0
            return Regex("[\\p{L}']+").findAll(text).map { m ->
                if (text.substring(last, m.range.first).any { it in ".!?\n" }) prev = null
                last = m.range.last + 1
                (m.value to prev).also { prev = m.value }
            }.toList()
        }
    }
}
