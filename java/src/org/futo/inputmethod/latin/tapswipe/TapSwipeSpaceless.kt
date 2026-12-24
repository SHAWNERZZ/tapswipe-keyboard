package org.futo.inputmethod.latin.tapswipe

import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.util.Log
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import org.futo.inputmethod.keyboard.Key
import org.futo.inputmethod.keyboard.Keyboard
import org.futo.inputmethod.keyboard.MainKeyboardView
import org.futo.inputmethod.latin.DictionaryFacilitatorImpl
import org.futo.inputmethod.latin.SwipeDecoderDictionary
import org.futo.inputmethod.latin.TapSwipeSpacelessSetting
import org.futo.inputmethod.latin.common.Constants
import org.futo.inputmethod.latin.uix.DataStoreHelper
import org.futo.ml.inference.SwipeDecoder
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Spaceless typing (experimental, a setting). Type a whole stretch of text with taps and swipes and
 * no spaces; the keyboard finds the words and the spaces. See `docs/decisions.md`, 2026-11-29 on.
 *
 * ## How it sits beside the keyboard
 *
 * It does not go through InputLogic. MainKeyboardView hands it every touch first:
 * - A gesture that starts on a letter key (or the apostrophe) is taken here: its strokes join the
 *   open stretch, [TapSwipeStreamSearch] reads the whole stretch again, and the best reading is
 *   shown as composing text. Nothing is final while the stretch is open.
 * - Backspace while a stretch is open removes its last stroke group and reads again.
 * - A slide from c, v, b or n onto the space bar is the comma gesture: the stretch is committed,
 *   then a comma.
 * - Any other key that types a character (space, Enter, punctuation, a symbol) first commits the
 *   stretch as it reads now, then works as normal. So a double space still ends a sentence, and a
 *   slide up from Enter still types its question mark. Shift and layout keys do not commit.
 *
 * Threads: touches and the editor on the main thread; the scorer and the search on one worker
 * thread. A generation number drops readings that arrive after the strokes changed.
 */
object TapSwipeSpaceless {
    private const val TAG = "TapSwipeSpaceless"

    /** How far below the split a joined word may score and still be offered as a choice. */
    @JvmField var JOIN_MARGIN = 10f

    /** True while the setting is on and the field takes ordinary text. */
    @Volatile
    @JvmStatic
    var enabled = false
        private set

    private var imeRef: WeakReference<InputMethodService>? = null
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "TapSwipeSpaceless") }

    // ---- Gesture state, main thread ----
    private enum class Mode { NONE, STREAM, DELETE, SPACE, PASS }
    private var mode = Mode.NONE
    private class Path(val pointer: Int) {
        val xs = ArrayList<Float>(); val ys = ArrayList<Float>(); val ts = ArrayList<Long>()
    }
    private val open = HashMap<Int, Path>()
    private val finished = ArrayList<Path>()

    // ---- Stretch state, main thread ----
    private var stretchOpen = false
    private var stretchT0 = 0L
    private var groupCount = 0
    private var nextGroup = 0
    private var shown = ""
    private var prefix = ""
    /** A space after the open words, when they are typed right before an existing word. */
    private var suffix = ""
    private var capitalize = false
    private var contextWords: List<String> = emptyList()
    @Volatile private var generation = 0
    /** Lengths of recent readings: the editor reports selections late, for an older reading. */
    private val recentLengths = ArrayDeque<Int>()
    /** The cursor is inside existing text: letters type normally, for fixing words. */
    private var editing = false
    private var spaceStartY = 0f
    /** Where and with which pointer the current touch began, for handing a held key back. */
    private var downX = 0f
    private var downY = 0f
    private var downPointer = 0
    private var holdTask: Runnable? = null
    private var spaceKeyHeight = 0
    private var viewRef: WeakReference<MainKeyboardView>? = null
    private var showWpm = false
    /** Characters of the open stretch already counted for the speed readout. */
    private var wpmCounted = 0
    /** Characters of this stretch already committed (frozen words). */
    private var committedChars = 0
    /** Words of this stretch are final in the field, before the open words. */
    private var finalWords = false
    /** The word before the next word to learn; null at the start of a sentence. */
    private var learnPrev: String? = null

    /**
     * Committed words go into the user history, as typed words do, so the personal bonus knows
     * them. A word picked from the suggestion strip is learned as picked.
     */
    /** Frozen words committed during this stretch, learned when it ends. Main thread. */
    private val frozenToLearn = StringBuilder()

    /**
     * The stretch's frozen words are learned when it ends, not as they freeze: everything a
     * stretch teaches is learned at one moment, and a delete right after can still take it back.
     */
    /**
     * [standing]: the words of this stretch are being committed. Words that froze moments ago may
     * not have reached [frozenToLearn] yet; the caller learns them with the commit, and their key
     * evidence is learned here.
     */
    private fun learnFrozen(standing: Boolean = false) {
        val keys = ArrayList<TapSwipeLearner.SpacelessWord>()
        while (true) keys.add(frozenKeys.poll() ?: break)
        if (frozenToLearn.isEmpty()) {
            if (standing) learnKeyPositions(keys)
            return
        }
        val t = frozenToLearn.toString()
        frozenToLearn.setLength(0)
        learn(t)
        learnKeyPositions(keys)
    }

    private fun learn(text: String, peckWord: String? = null) {
        val words = Regex("[\\p{L}']+").findAll(text).map { it.value }.toList()
        if (words.isEmpty()) return
        if (logText) Log.d(TAG, "learn $words after $learnPrev")
        org.futo.inputmethod.latin.inputlogic.InputLogic.latest()?.spacelessLearn(words, learnPrev, peckWord)
        learnPrev = words.last()
    }

    // ---- Worker state ----
    /**
     * Words kept final out of the rolling window, in order, and the groups they came from (dropped
     * from the scorer). The search reads only the newest [wordWindow] words.
     */
    private val frozen = ArrayList<String>()
    /** How many of [frozen] have been handed to the main thread to commit. */
    private var emitted = 0
    private var scorer: TapSwipeStreamScorer? = null
    /** The open (not yet final) words as they read now. */
    private var latest = ""
    /** The same, as words, and whether they start the stretch (prefix and capital). */
    private var latestWords: List<String> = emptyList()
    /** The taps after the last word that read as no word ("b"), as typed. The space bar keeps them. */
    private var latestLoose = ""
    private var latestStart = true
    /**
     * A Peck choice: [word], the letters of the last [taps] tap groups of the stretch, typed exactly.
     * [whole]: they are exactly the last word (and strays), so a pick replaces it.
     */
    private class Peck(val word: String, val taps: Int, val whole: Boolean)

    /**
     * The last reading ends in a word with a final s (or 's) that came from a swipe, not a tapped
     * s, and backspace may take off just the s. A tapped s is its own group: backspace removes it.
     */
    @Volatile private var stripReady = false

    /**
     * Worker thread: the last word of the last reading, where it starts, and the group count it
     * was read with, in the scorer's group numbers after any freeze.
     */
    private var lastWord = ""
    private var lastWordFrom = -1
    private var lastWordGroups = -1

    /** Worker thread: groups typed before the swipe model loaded, added once it has. */
    private val waiting = ArrayList<List<TapSwipeStreamScorer.Stroke>>()

    /** Worker thread: makes the scorer once the swipe model is loaded, with the groups that waited. */
    private fun newScorer(): TapSwipeStreamScorer? {
        val s = SwipeDecoderDictionary.latest?.get()?.let { TapSwipeStreamScorer(it) } ?: return null
        scorer = s
        for (g in waiting) s.addGroup(g)
        waiting.clear()
        return s
    }

    /** Main thread: the generation whose choices the strip shows. A pick from an older one is ignored. */
    private var stripGen = -1

    /** Worker thread: the passed words of the last reading, for [TapSwipeStreamSearch.STICK]. */
    private var shownKeys: Set<String> = emptySet()

    /** The Peck choice of the last reading. */
    private var peckChoice: Peck? = null

    /**
     * The join choice of the last reading: the last two words read as one ("any more" as
     * "anymore"). A pick replaces both.
     */
    @Volatile private var joinChoice: String? = null
    /**
     * Frozen words formatted and waiting for the main thread to commit. A reading can be dropped as
     * stale, but its frozen words must still reach the screen, so they travel here, not in the
     * reading.
     */
    private val pendingCommit = java.util.concurrent.atomic.AtomicReference("")

    /** Worker: the last committed stretch, kept so a backspace right after can reopen it. */
    private class Saved(val scorer: TapSwipeStreamScorer, val frozen: List<String>, val emitted: Int,
                        val latest: String, val words: List<String>, val loose: String, val start: Boolean, val groups: Int,
                        val frozenReadings: List<List<TapSwipeWordHistory.Option>>,
                        val readings: List<List<TapSwipeWordHistory.Option>>)
    private var saved: Saved? = null

    /** Main: what a backspace right after a commit restores. */
    private class Reopen(val open: String, val groupCount: Int, val nextGroup: Int, val prefix: String,
                         val suffix: String, val capitalize: Boolean, val context: List<String>,
                         val t0: Long,
                         /** Characters the commit wrote. */ val committed: Int,
                         /** The open words, learned once a reopen is no longer possible. */ val learnText: String,
                         /** The word before them, for learning. */ val learnCtx: String?,
                         /** Their strokes, for the key positions. */ val learnKeys: List<TapSwipeLearner.SpacelessWord>,
                         /** See [finalWords]. */ val finalWords: Boolean)
    private var reopen: Reopen? = null

    /**
     * A reopen ends without being used: the user moved on, so the words stand and are learned now.
     * Learning waits until then: a misread the user fixes with a reopen is never learned.
     */
    /** [notEvidence]: words whose strokes teach nothing about the keys: the user swapped them away. */
    internal fun dropReopen(notEvidence: List<String> = emptyList()) {
        val r = reopen ?: return
        reopen = null
        if (r.learnText.isEmpty()) return
        learnPrev = r.learnCtx
        learn(r.learnText)
        learnKeyPositions(r.learnKeys.filter { k -> notEvidence.none { it.equals(k.word, ignoreCase = true) } })
    }

    // ---- The word history strip (TapSwipeWordStrip) ----

    internal val context: android.content.Context? get() = ime()

    internal val isStretchOpen: Boolean get() = stretchOpen

    /** The strip changes a word or moves the cursor: the open words are final. */
    internal fun commitForStrip() {
        if (stretchOpen) commitStretch(forStrip = true)
    }

    /** Moves the cursor as a tap in the text does; the field reports it back like one. */
    internal fun moveCursor(to: Int) {
        ime()?.currentInputConnection?.setSelection(to, to)
    }

    /**
     * Worker thread: the readings of the stretch's words for the strip, the final ones and those of
     * the last reading, oldest first. Empty while the strip is off.
     */
    private val frozenReadings = ArrayList<List<TapSwipeWordHistory.Option>>()
    private var latestReadings: List<List<TapSwipeWordHistory.Option>> = emptyList()

    private fun capitalI(w: String) = if (w == "i" || w.startsWith("i'")) "I" + w.substring(1) else w

    /**
     * Worker thread: up to four readings (one more than the strip shows) of each word of [best], the word as it stands first. The
     * last word also gets the Peck reading of its [taps] last taps ([typed]) and the [join] reading,
     * which may replace several words. Call before the freeze renumbers the groups.
     */
    private fun stripReadings(sc: TapSwipeStreamScorer, best: TapSwipeStreamSearch.Reading, words: List<String>,
                              peck: Peck?, join: String?): List<List<TapSwipeWordHistory.Option>> {
        val real = words.indices.filter { words[it].isNotEmpty() }
        // The first word of a sentence has a capital, in every reading.
        fun cap(w: String, i: Int) = capitalI(w).let {
            if (capitalize && frozen.isEmpty() && i == real.first()) it.replaceFirstChar { c -> c.uppercaseChar() } else it }
        val before = lmContext(contextWords + frozen).takeLast(3)
        return real.map { i ->
            val sp = best.spans[i]
            val ctx = (before + lmContext(real.filter { it < i }.map { words[it] })).takeLast(TapSwipeStreamSearch.CONTEXT_WORDS)
            val out = arrayListOf(TapSwipeWordHistory.Option(cap(words[i], i)))
            if (i == real.last()) {
                if (peck != null) {
                    // The words the taps reach into. Strokes of the first of them before the taps are
                    // read again on their own: "plans" is "plan" and a tapped "b".
                    val head = sc.groupCount - peck.taps
                    val hit = real.filter { best.spans[it][1] > head }.ifEmpty { listOf(i) }
                    val f = hit.first()
                    val from = best.spans[f][0]
                    val rest = when {
                        best.spans[f][1] <= head -> words[f]
                        from < head -> sc.words(from, head, (before + lmContext(real.filter { it < f }.map { words[it] }))
                            .takeLast(TapSwipeStreamSearch.CONTEXT_WORDS)).firstOrNull()?.first?.let { withCaps(it, sc.groupCaps(from)) }
                        else -> null
                    }
                    out.add(TapSwipeWordHistory.Option(cap(if (rest == null) peck.word else "$rest ${peck.word}", f), true, hit.size))
                }
                if (join != null && real.size > 1) out.add(TapSwipeWordHistory.Option(cap(join, real[real.size - 2]), covers = 2))
            }
            for ((w, _) in sc.words(sp[0], sp[1], ctx)) {
                if (out.size >= TapSwipeWordHistory.RING + 1) break
                val o = cap(withCaps(w, sc.groupCaps(sp[0])), i)
                if (out.none { it.text.equals(o, ignoreCase = true) }) out.add(TapSwipeWordHistory.Option(o))
            }
            out
        }
    }

    /** Key positions are learned on this stretch's words (TapSwipeLearner); read once per stretch. */
    @Volatile private var learnKeys = false

    /**
     * Worker thread: evidence for the key positions from frozen words, waiting for the stretch to
     * end ([learnFrozen]); and from the open words of the last reading, taken at the commit.
     */
    private val frozenKeys = java.util.concurrent.ConcurrentLinkedQueue<TapSwipeLearner.SpacelessWord>()
    private var latestKeys: List<TapSwipeLearner.SpacelessWord> = emptyList()

    private fun learnKeyPositions(words: List<TapSwipeLearner.SpacelessWord>) {
        if (words.isEmpty()) return
        val ime = ime() ?: return
        TapSwipeLearner.onSpacelessWords(ime, words,
            org.futo.inputmethod.latin.settings.Settings.getInstance().current)
    }

    /**
     * Worker thread: the key-position evidence in word [k] of [best]: its strokes, if the scorer's
     * last read of them put this word first, with its lead over the next word.
     */
    private fun keyEvidence(sc: TapSwipeStreamScorer, best: TapSwipeStreamSearch.Reading, k: Int): TapSwipeLearner.SpacelessWord? {
        val w = best.words[k]
        if (w.isEmpty()) return null
        val sp = best.spans[k]
        val cands = sc.lastWordsFor(sp[0], sp[1]) ?: return null
        val top = cands.maxByOrNull { it.second } ?: return null
        if (!top.first.equals(w, ignoreCase = true)) return null
        val next = cands.filter { !it.first.equals(w, ignoreCase = true) }.maxOfOrNull { it.second }
        return TapSwipeLearner.spacelessWord(w, sc.strokesOf(sp[0], sp[1]), if (next == null) 99f else top.second - next)
    }
    /** How many groups [latest] read. */
    private var latestGroups = 0

    /** How many of the newest words the search may still change. 0 reads the whole stretch. */
    @Volatile
    @JvmStatic
    var wordWindow = 2

    @JvmStatic
    fun attach(ime: InputMethodService) {
        imeRef = WeakReference(ime)
    }

    @JvmStatic
    fun onStartInputView(info: EditorInfo?, restarting: Boolean = false) {
        // A restart in the same field (a chat app clears it after a send) drops the open stretch
        // without writing it: the app has replaced the text, and committing the open words would
        // put the end of the sent message back. Tried on 2026-12-19 and reverted for that reason.
        resetStretch()
        dropReopen()
        // Part of the TapSwipe input model: off whenever the input model is off.
        val on = try {
            DataStoreHelper.getSetting(TapSwipeSpacelessSetting) &&
                DataStoreHelper.getSetting(org.futo.inputmethod.latin.TapSwipeModeSetting)
        } catch (e: Exception) { false }
        enabled = on && info != null && plainText(info.inputType) && english()
        showWpm = try { DataStoreHelper.getSetting(org.futo.inputmethod.latin.TapSwipeWpmSetting) } catch (e: Exception) { false }
        wordWindow = try { DataStoreHelper.getSetting(org.futo.inputmethod.latin.TapSwipeSpacelessWindowSetting) } catch (e: Exception) { 2 }
        editing = false
        TapSwipeWordStrip.onStartInputView(enabled, restarting)
    }

    @JvmStatic
    fun onFinishInputView() {
        reopenable = false
        if (stretchOpen) commitStretch(phantomSpace = false)
        reopenable = true
        dropReopen()
        resetStretch()
        TapSwipeWordStrip.onFinishInputView()
    }

    /**
     * The cursor moved. If it left the open words (the user tapped back into the text), they are
     * committed as they read, and the stretch ends. While the cursor sits inside existing text,
     * letters type normally, so words can be fixed letter by letter; back at the end, spaceless
     * typing resumes.
     */
    @JvmStatic
    fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
                          candidatesStart: Int, candidatesEnd: Int) {
        if (!enabled) return
        if (logText) Log.d(TAG, "cursor $oldSelStart to $newSelStart")
        if (stretchOpen && shown.isNotEmpty()) {
            val il = org.futo.inputmethod.latin.inputlogic.InputLogic.latest()
            val ours = if (il != null) il.spacelessIsOwnUpdate(oldSelStart, newSelStart, oldSelEnd, newSelEnd,
                    candidatesStart, candidatesEnd)
                else candidatesStart >= 0 && newSelStart == newSelEnd && newSelEnd == candidatesEnd &&
                    (candidatesEnd - candidatesStart) in recentLengths
            if (ours) return
            val ic = ime()?.currentInputConnection
            if (candidatesStart >= 0) ic?.finishComposingText()
            countWpm(committedChars + shown.length)
            resetStretch()
            dropReopen()
        }
        if (!stretchOpen) {
            // A reopen is for a backspace right after the commit. A selection, or a cursor that
            // went back or jumped further than the commit and a space or two, is the user moving
            // elsewhere: a later backspace there must not reopen text that only looks the same.
            val r = reopen
            if (r != null && candidatesStart < 0 && (newSelStart != newSelEnd || newSelStart < oldSelStart ||
                    newSelStart - oldSelStart > r.committed + 2)) dropReopen()
            // Fixing mode only inside a word: letters on both sides of the cursor. Between words
            // (the user came back to add a thought mid-paragraph) spaceless typing works as usual.
            // The keyboard's cached text is read first; the field is asked only after a letter.
            fun wordChar(c: Char?) = c != null && (c.isLetterOrDigit() || c == '\'')
            editing = newSelStart != newSelEnd || run {
                val il = org.futo.inputmethod.latin.inputlogic.InputLogic.latest()
                val before = if (il != null) il.spacelessCharBeforeCursor()
                    else ime()?.currentInputConnection?.getTextBeforeCursor(1, 0)?.lastOrNull()
                wordChar(before) && wordChar(ime()?.currentInputConnection?.getTextAfterCursor(1, 0)?.firstOrNull())
            }
        }
    }

    /** The Peck key was pressed or pressed again. Open words are committed as they read. */
    @JvmStatic
    fun onPeckChanged(requested: Boolean) {
        if (enabled && requested && stretchOpen) commitStretch()
    }

    /**
     * Spaceless typing knows English only: its word list, "i" to "I", the s rule, the compounds,
     * and letters a to z. Another language types as usual.
     */
    private fun english(): Boolean = try {
        org.futo.inputmethod.latin.RichInputMethodManager.getInstance().currentSubtypeLocale.language == "en"
    } catch (e: Exception) { false }

    private fun plainText(type: Int): Boolean {
        if (type and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT) return false
        return when (type and InputType.TYPE_MASK_VARIATION) {
            InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_URI -> false
            else -> true
        }
    }

    /**
     * A touch on the keyboard. Returns true when it was taken here, and the keyboard must not see it.
     */
    @JvmStatic
    fun onTouch(view: MainKeyboardView, e: MotionEvent): Boolean {
        if (!enabled) return false
        val keyboard = view.keyboard ?: return false
        viewRef = WeakReference(view)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                TapSwipeWordStrip.onKeyDown()
                val key = keyAt(view, keyboard, e.x, e.y)
                val code = key?.code ?: 0
                // The Peck key asks for the traditional peck mode for one word: letters go to the
                // keyboard's normal typing, which types them exactly and learns the word. Typing a
                // space or punctuation ends the word and spaceless typing resumes.
                val peck = TapSwipePeckRequest.requested
                // Only spaces (the period's double space) keep the last commit reopenable.
                // Any other key: the words stand, and are learned now.
                if (code != Constants.CODE_SPACE && code != Constants.CODE_DELETE) dropReopen()
                val reopened = code == Constants.CODE_DELETE && !stretchOpen && reopen != null && tryReopen()
                if (code == Constants.CODE_DELETE) dropReopen()
                mode = when {
                    reopened -> Mode.DELETE
                    isLetter(code) && !editing && !peck -> Mode.STREAM
                    code == Constants.CODE_DELETE && stretchOpen -> Mode.DELETE
                    // Open words and the space bar: a slide up commits them with no space, a tap
                    // commits them and types the space.
                    code == Constants.CODE_SPACE && stretchOpen -> Mode.SPACE
                    else -> {
                        // A key that types something ends the stretch first. Shift, the layout
                        // keys and delete (with no stretch) do not.
                        // The commit leaves FUTO's phantom space armed, so FUTO itself puts a space
                        // before a digit, an opening quote or a peck word, and none before
                        // punctuation, as it does after a swipe.
                        // A closing quote follows its word directly.
                        if (code > 0 && stretchOpen) commitStretch(phantomSpace = !(code == '"'.code && insideQuote()))
                        Mode.PASS
                    }
                }
                cancelHold()
                downX = e.x; downY = e.y; downPointer = e.getPointerId(e.actionIndex)
                when (mode) {
                    Mode.STREAM -> { open.clear(); finished.clear(); track(e, e.actionIndex, true) }
                    // A reopen is all this press does; held, it repeats like any delete.
                    Mode.DELETE -> if (!reopened) popGroup()
                    Mode.SPACE -> { spaceStartY = e.y; spaceKeyHeight = key?.height ?: 100 }
                    else -> {}
                }
                if (mode != Mode.PASS) armHold(view, key)
                return mode != Mode.PASS
            }
        }
        // A second finger, or a finger that moves, is not a hold.
        if (e.actionMasked == MotionEvent.ACTION_POINTER_DOWN || e.actionMasked == MotionEvent.ACTION_UP ||
            e.actionMasked == MotionEvent.ACTION_CANCEL) cancelHold()
        if (e.actionMasked == MotionEvent.ACTION_MOVE && holdTask != null &&
            Math.hypot((e.x - downX).toDouble(), (e.y - downY).toDouble()) > holdSlop) cancelHold()
        return when (mode) {
            Mode.PASS -> { if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) mode = Mode.NONE; false }
            Mode.DELETE -> { if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) mode = Mode.NONE; true }
            Mode.SPACE -> {
                // A flick down on the space bar: Peck the next word. Fired while moving, because a
                // flick past the bottom edge may never deliver a clean lift.
                if (e.actionMasked == MotionEvent.ACTION_MOVE && org.futo.inputmethod.keyboard.internal.BackspaceSwipeUp
                        .isTriggered((e.x - downX).toInt(), -(e.y - spaceStartY).toInt(), spaceKeyHeight)) {
                    mode = Mode.DELETE  // swallows the rest of the touch
                    TapSwipePeckRequest.toggle()
                    return true
                }
                // A slide sideways finishes the open words; the keyboard gets the touch from where it
                // began and moves the cursor, as it does with no open words.
                val dx = Math.abs(e.x - downX)
                if (e.actionMasked == MotionEvent.ACTION_MOVE && e.pointerCount == 1 &&
                    dx > holdSlop && dx > Math.abs(e.y - downY)) {
                    commitStretch(phantomSpace = false, spaceBar = true)
                    handOff(view, held = false)
                    return false
                }
                if (e.actionMasked == MotionEvent.ACTION_UP) {
                    mode = Mode.NONE
                    val up = spaceStartY - e.y > spaceKeyHeight * 0.4f
                    // A slide up commits with no space, but a space still comes before the next word.
                    // Typed in front of an existing word, the open words already end with a space.
                    val spaced = suffix.isNotEmpty()
                    commitStretch(phantomSpace = up && !spaced, spaceBar = true)
                    if (!up && !spaced) view.typeKeyForSpaceless(Constants.CODE_SPACE)
                } else if (e.actionMasked == MotionEvent.ACTION_CANCEL) mode = Mode.NONE
                true
            }
            Mode.STREAM -> { stream(view, keyboard, e); true }
            Mode.NONE -> false
        }
    }

    private var holdSlop = 40f

    private fun cancelHold() {
        holdTask?.let { main.removeCallbacks(it) }
        holdTask = null
    }

    /**
     * Spaceless typing takes the touch from the moment a finger lands, so the keyboard never starts
     * its long-press timer. A finger that stays put for the keyboard's long-press time is not a tap
     * or a swipe: the open words are committed, and the keyboard is given the touch as a fresh press
     * at the same spot, so a long press (accents, symbols, holding delete, the space bar) works.
     */
    private var holdCode = 0

    private fun armHold(view: MainKeyboardView, key: Key?) {
        // The space bar is wide: a slide along it must not count as holding still.
        holdSlop = (key?.let { minOf(it.width, it.height) }?.toFloat() ?: 100f) * 0.35f
        holdCode = key?.code ?: 0
        // The keyboard's own long-press time for this key: half for keys marked fast.
        var timeout = org.futo.inputmethod.latin.settings.Settings.getInstance().current.mKeyLongpressTimeout.toLong()
        if (key?.isFastLongPress == true) timeout /= 2
        val task = Runnable {
            holdTask = null
            if (mode == Mode.NONE || mode == Mode.PASS) return@Runnable
            val wasStream = mode == Mode.STREAM
            if (wasStream && open.size != 1) return@Runnable
            // A held letter types its digit or accent: a digit after a word gets its space, as a
            // typed digit does ("have 3", not "have3").
            // A held delete goes on into these words: no reopen, so they are learned now and each
            // word the delete reaches gives its use back.
            reopenable = mode != Mode.DELETE
            if (stretchOpen) commitStretch(phantomSpace = wasStream)
            reopenable = true
            open.clear(); finished.clear()
            handOff(view, held = true)
        }
        holdTask = task
        main.postDelayed(task, timeout)
    }

    /** Gives the rest of this touch to the keyboard, as a fresh press where the finger went down. */
    private fun handOff(view: MainKeyboardView, held: Boolean) {
        mode = Mode.PASS
        val now = SystemClock.uptimeMillis()
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = downPointer; toolType = MotionEvent.TOOL_TYPE_FINGER })
        val coords = arrayOf(MotionEvent.PointerCoords().apply { x = downX; y = downY; pressure = 1f; size = 1f })
        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 1, props, coords, 0, 0, 1f, 1f, 0, 0, 0, 0)
        try { view.handOffTouch(down, holdCode, held) } finally { down.recycle() }
    }

    /** The cursor is inside an open double quote: an odd number of them before it on the line. */
    private fun insideQuote(): Boolean {
        val before = ime()?.currentInputConnection?.getTextBeforeCursor(500, 0)?.toString() ?: return false
        return before.substringAfterLast('\n').count { it == '"' } % 2 == 1
    }

    private fun isLetter(code: Int) = code == '\''.code || (code in 'a'.code..'z'.code) || (code in 'A'.code..'Z'.code)

    private fun keyAt(view: MainKeyboardView, kb: Keyboard, x: Float, y: Float): Key? {
        val kx = (x - view.paddingLeft).toInt()
        val ky = (y - view.paddingTop).toInt()
        var best: Key? = null
        var bd = Float.MAX_VALUE
        for (k in kb.sortedKeys) {
            if (k.hitBox.contains(kx, ky)) return k
            val dx = k.x + k.width / 2f - kx
            val dy = k.y + k.height / 2f - ky
            val d = dx * dx + dy * dy
            if (d < bd) { bd = d; best = k }
        }
        return best
    }

    private fun track(e: MotionEvent, index: Int, down: Boolean) {
        val id = e.getPointerId(index)
        val p = if (down) Path(id).also { open[id] = it } else open[id] ?: return
        p.xs.add(e.getX(index)); p.ys.add(e.getY(index)); p.ts.add(e.eventTime)
    }

    private fun stream(view: MainKeyboardView, kb: Keyboard, e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> track(e, e.actionIndex, true)
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) {
                val p = open[e.getPointerId(i)] ?: continue
                for (h in 0 until e.historySize) {
                    p.xs.add(e.getHistoricalX(i, h)); p.ys.add(e.getHistoricalY(i, h)); p.ts.add(e.getHistoricalEventTime(h))
                }
                p.xs.add(e.getX(i)); p.ys.add(e.getY(i)); p.ts.add(e.eventTime)
            }
            MotionEvent.ACTION_POINTER_UP -> {
                track(e, e.actionIndex, false)
                open.remove(e.getPointerId(e.actionIndex))?.let { finished.add(it) }
            }
            MotionEvent.ACTION_UP -> {
                track(e, e.actionIndex, false)
                open.remove(e.getPointerId(e.actionIndex))?.let { finished.add(it) }
                open.clear()
                mode = Mode.NONE
                endGesture(view, kb)
            }
            MotionEvent.ACTION_CANCEL -> { open.clear(); finished.clear(); mode = Mode.NONE }
        }
    }

    /** All fingers are up: the gesture's strokes become one group of the stretch. */
    private fun endGesture(view: MainKeyboardView, kb: Keyboard) {
        val paths = finished.sortedBy { it.ts.first() }
        finished.clear()
        if (paths.isEmpty()) return
        val keyW = kb.sortedKeys.firstOrNull { isLetter(it.code) }?.width?.toFloat() ?: 100f
        // The comma gesture: one slide from c, v, b or n onto the space bar.
        if (paths.size == 1) {
            val p = paths[0]
            val start = keyAt(view, kb, p.xs.first(), p.ys.first())?.code ?: 0
            val end = keyAt(view, kb, p.xs.last(), p.ys.last())?.code ?: 0
            if (end == Constants.CODE_SPACE && start in listOf('c'.code, 'v'.code, 'b'.code, 'n'.code)) {
                commitStretch(phantomSpace = false)
                val il = org.futo.inputmethod.latin.inputlogic.InputLogic.latest()
                if (il != null) il.spacelessCommitText(",", true) else ime()?.currentInputConnection?.commitText(",", 1)
                org.futo.inputmethod.keyboard.internal.WpmTracker.onCharsProduced(1)
                return
            }
        }
        val norm = SwipeDecoderDictionary.currentNormalizers() ?: return
        if (!stretchOpen) openStretch(paths.first().ts.first())
        val group = nextGroup++
        val strokes = ArrayList<TapSwipeStreamScorer.Stroke>()
        for (p in paths) {
            var len = 0f
            for (i in 1 until p.xs.size) len += Math.hypot((p.xs[i] - p.xs[i - 1]).toDouble(), (p.ys[i] - p.ys[i - 1]).toDouble()).toFloat()
            val right = p.pointer == 1
            if (len < keyW * 0.5f) {
                val code = keyAt(view, kb, p.xs.first(), p.ys.first())?.code ?: 0
                if (!isLetter(code)) continue
                val pos = SwipeDecoderDictionary.normalizedTapPosition(
                    (p.xs.first() - view.paddingLeft).toInt(), (p.ys.first() - view.paddingTop).toInt())
                    ?: SwipeDecoderDictionary.normalizedKeyPosition(code) ?: continue
                strokes.add(TapSwipeStreamScorer.Stroke(false, Character.toLowerCase(code), right, group,
                    SwipeDecoder.SwipeSeg(floatArrayOf(pos[0]), floatArrayOf(pos[1]),
                        floatArrayOf((p.ts.last() - stretchT0).toFloat())), (p.ts.first() - stretchT0).toFloat()))
            } else {
                strokes.add(TapSwipeStreamScorer.Stroke(true, 0, right, group, SwipeDecoder.SwipeSeg(
                    FloatArray(p.xs.size) { norm.x(p.xs[it]) },
                    FloatArray(p.ys.size) { norm.y(p.ys[it]) },
                    FloatArray(p.ts.size) { (p.ts[it] - stretchT0).toFloat() })))
            }
        }
        if (strokes.isEmpty()) return
        // Shift (or caps lock) before this gesture: its word gets a capital, and starts here.
        val element = kb.mId.mElementId
        val caps = when (element) {
            org.futo.inputmethod.keyboard.KeyboardId.ELEMENT_ALPHABET_MANUAL_SHIFTED -> TapSwipeStreamScorer.CAPS_FIRST
            // Caps lock. This keyboard shows it as SHIFT_LOCK_SHIFTED (element 4) after a double tap
            // on Shift, not SHIFT_LOCKED; both are caps lock (the accessibility text says "locked").
            // Mapped to one capital until 2026-12-21: caps lock typed "Urgent", not "URGENT".
            org.futo.inputmethod.keyboard.KeyboardId.ELEMENT_ALPHABET_SHIFT_LOCKED,
            org.futo.inputmethod.keyboard.KeyboardId.ELEMENT_ALPHABET_SHIFT_LOCK_SHIFTED -> TapSwipeStreamScorer.CAPS_ALL
            else -> 0
        }
        if (caps != 0) for (i in strokes.indices) strokes[i] = strokes[i].withCaps(caps)
        if (logText) Log.d(TAG, "gesture: keyboard element $element, caps $caps")
        // A one-shot Shift ends with its gesture, as after a typed letter. The automatic Shift of a
        // sentence start ends too: the stretch capitalizes its first word itself.
        if (element == org.futo.inputmethod.keyboard.KeyboardId.ELEMENT_ALPHABET_MANUAL_SHIFTED ||
            element == org.futo.inputmethod.keyboard.KeyboardId.ELEMENT_ALPHABET_AUTOMATIC_SHIFTED) {
            org.futo.inputmethod.keyboard.KeyboardSwitcher.getInstance()
                .requestUpdatingShiftState(Constants.TextUtils.CAP_MODE_OFF)
        }
        groupCount++
        stripReady = false
        val gen = ++generation
        val keyboard = kb
        worker.execute {
            val sc = scorer ?: newScorer()
            if (sc == null) {
                // The swipe model is still loading: the group waits for it, nothing is lost.
                waiting.add(strokes)
                return@execute
            }
            sc.addGroup(strokes)
            // A newer group is already queued: skip this read, the next one covers both.
            if (gen == generation) decode(gen, keyboard)
        }
    }

    private fun openStretch(t0: Long) {
        stretchOpen = true
        stretchT0 = t0
        groupCount = 0
        shown = ""
        // A word the keyboard was composing (typed while fixing text) is finished first, or the
        // first reading would replace it.
        committedChars = 0
        val il = org.futo.inputmethod.latin.inputlogic.InputLogic.latest()
        if (il != null) il.spacelessBegin() else ime()?.currentInputConnection?.finishComposingText()
        val before = ime()?.currentInputConnection?.getTextBeforeCursor(200, 0)?.toString() ?: ""
        val trimmed = before.trimEnd()
        capitalize = trimmed.isEmpty() || trimmed.last() in ".!?\n"
        // No space after an opening quote or bracket.
        val opener = before.isNotEmpty() && (before.last() in "([{" ||
            (before.last() == '"' && before.count { it == '"' } % 2 == 1))
        prefix = if (before.isNotEmpty() && !before.last().isWhitespace() && !opener) " " else ""
        val after = ime()?.currentInputConnection?.getTextAfterCursor(1, 0)?.firstOrNull()
        suffix = if (after != null && (after.isLetterOrDigit() || after == '"' || after == '(')) " " else ""
        val line = before.substringAfterLast('\n')
        contextWords = TapSwipeContext.words(line).takeLast(3)
        learnPrev = if (capitalize) null else contextWords.lastOrNull()
        // The words of the last commit stand now; learned before this stretch's own words. Then the
        // fresh words end: a delete in this stretch is a fix of this stretch.
        dropReopen()
        org.futo.inputmethod.latin.inputlogic.InputLogic.latest()?.spacelessClearFresh()
        learnPrev = if (capitalize) null else contextWords.lastOrNull()
        learnKeys = try { TapSwipeLearner.isEnabled() } catch (e: Exception) { false }
        val gen = ++generation
        worker.execute {
            scorer = null
            waiting.clear()
            newScorer()
            frozen.clear()
            frozenReadings.clear()
            latestReadings = emptyList()
            shownKeys = emptySet()
            emitted = 0
            pendingCommit.set("")
            latest = ""
            latestGroups = 0
            if (scorer == null) Log.w(TAG, "no swipe decoder yet (gen $gen)")
        }
    }

    private fun popGroup() {
        if (!stretchOpen) return
        // The typing test counts backspace presses; this one never reaches the keyboard.
        TypingTestEvents.backspaces.incrementAndGet()
        // The last word ends in an s its strokes read: this backspace takes off just the s.
        if (stripReady) {
            stripReady = false
            val gen = ++generation
            val kb = imeKeyboard()
            worker.execute {
                val sc = scorer ?: return@execute
                // The flag came from the reading of exactly these groups (see applyReading).
                if (lastWordGroups != sc.groupCount || lastWordFrom < 0) return@execute
                sc.stripEnd = sc.groupCount
                sc.stripFrom = lastWordFrom
                sc.stripWord = sc.stem(lastWord)
                if (gen == generation) decode(gen, kb)
            }
            return
        }
        groupCount--
        val gen = ++generation
        // Nothing left at all. With final words before the open ones, the worker finds no open group
        // and this is an ordinary backspace (below).
        if (groupCount <= 0 && !finalWords) {
            val il = org.futo.inputmethod.latin.inputlogic.InputLogic.latest()
            if (il != null) il.spacelessSetComposing("") else ime()?.currentInputConnection?.setComposingText("", 1)
            resetStretch()
            return
        }
        val kb = imeKeyboard()
        worker.execute {
            if (scorer == null) {
                // Still waiting for the swipe model: the newest waiting group goes.
                if (waiting.isNotEmpty()) waiting.removeAt(waiting.size - 1)
                return@execute
            }
            if (scorer?.popGroup() == true) {
                if (gen == generation) decode(gen, kb)
            } else {
                // Every group left is already final: backspace is an ordinary backspace.
                main.post {
                    if (gen == generation) {
                        commitStretch(phantomSpace = false)
                        viewRef?.get()?.typeKeyForSpaceless(Constants.CODE_DELETE)
                    }
                }
            }
        }
    }

    /** Worker thread: reads the stretch and shows the best reading, if the strokes are unchanged. */
    private fun decode(gen: Int, kb: Keyboard?) {
        val sc = scorer ?: return
        try {
            if (!DictionaryFacilitatorImpl.prepareSwipeDecoder(kb)) return
            val started = SystemClock.uptimeMillis()
            val best = TapSwipeStreamSearch.search(sc.groups(), lmContext(contextWords + frozen).takeLast(3), sc, shownKeys)
                .firstOrNull() ?: return
            // Words the user has now typed past: they keep a bonus for staying as they are.
            shownKeys = TapSwipeStreamSearch.passedKeys(best)
            // Rolling window: words older than the newest few freeze below, and their groups
            // leave the scorer. Groups before [dropAt] are those. Everything kept for later
            // (the last word, Peck and join choices) must not reach into them.
            val window = wordWindow
            val real0 = best.words.indices.filter { best.words[it].isNotEmpty() }
            val freezeN = freezeCount(sc, best, window)
            val dropAt = if (freezeN > 0) best.spans[real0[freezeN - 1]][1] else 0
            val lastI = best.words.indexOfLast { it.isNotEmpty() }
            val strip = lastI >= 0 && best.spans[lastI][1] == sc.groupCount && sc.stripEnd != sc.groupCount &&
                !sc.isTapGroup(sc.groupCount - 1) && sc.stem(best.words[lastI]) != null
            lastWord = if (lastI >= 0) best.words[lastI] else ""
            lastWordFrom = if (lastI >= 0) best.spans[lastI][0] - dropAt else -1
            lastWordGroups = sc.groupCount - dropAt
            // Shift: a word whose first group was typed after Shift gets a capital (caps lock: all).
            var words = best.words.mapIndexed { k, w -> withCaps(w, sc.groupCaps(best.spans[k][0])) }
            // Choices for the last word: the next best words for its strokes, already scored.
            val li = words.indexOfLast { it.isNotEmpty() }
            // The last [k] taps, exactly as typed: each letter with its own Shift.
            fun typedTaps(k: Int): String = (sc.groupCount - k until sc.groupCount).map { g ->
                sc.tapLetter(g).let { if (sc.groupCaps(g) != 0) it.uppercaseChar() else it }
            }.joinToString("")
            // The strip's Peck reading: every tap back to the last swipe, also those the search gave to
            // a swiped word ("some" and a tapped "ch" read as "speech", before "orizo").
            val run = sc.openTapRun()
            val fullPeck = if (li >= 0 && sc.tapRun() in 1..PECK_RUN_MAX) typedTaps(run)
                .takeIf { t -> t.any { it.isLetter() } &&
                    !(t.equals(words[li], ignoreCase = true) && best.spans[li][0] >= sc.groupCount - run) }
                ?.let { Peck(it, run, false) } else null
            val choices = if (li >= 0) {
                val ctx = (lmContext(contextWords + frozen).takeLast(3) + lmContext(words.take(li).filter { it.isNotEmpty() }))
                    .takeLast(TapSwipeStreamSearch.CONTEXT_WORDS)
                val sp = best.spans[li]
                val cur = words[li]
                val cands = sc.words(sp[0], sp[1], ctx)
                if (logText) Log.d(TAG, "last word after $ctx: " +
                    cands.take(5).joinToString { "${it.first} %.1f".format(it.second) })
                // Peck choice: every tap back to the last swipe, as typed, a Peck word without the Peck
                // key ("b", "hmm"). They may end the last word or follow it as taps the search
                // dropped as strays (a lone "b" after "plan"). Taps in groups that freeze now are
                // committed words: not part of it. Past [PECK_RUN_MAX] taps the run is a tapped
                // sentence, not a word being spelled.
                val k = minOf(run, sc.groupCount - dropAt)
                val typed = if (k > 0 && sc.tapRun() <= PECK_RUN_MAX) typedTaps(k) else ""
                val from = sc.groupCount - k
                // Whole: the taps are exactly the last word and strays around it, so the pick
                // replaces that word. Otherwise the strokes before the taps are read again.
                val whole = sp[0] >= from && (0 until li).none { words[it].isNotEmpty() && best.spans[it][1] > from }
                peckChoice = if (typed.any { it.isLetter() } && typed.all { it.isLetter() || it == '\'' } &&
                    !(whole && typed.equals(cur, ignoreCase = true))) Peck(typed, k, whole) else null
                // The joined word starts where the first of the two words does: that word's Shift.
                val pi = (li - 1 downTo 0).firstOrNull { words[it].isNotEmpty() }
                joinChoice = joinedLast(sc, best, li, cands, dropAt)
                    ?.let { if (pi == null) it else withCaps(it, sc.groupCaps(best.spans[pi][0])) }
                val caps = sc.groupCaps(sp[0])
                val others = (listOfNotNull(joinChoice) + cands.map { it.first })
                    .filter { o -> !o.equals(cur, ignoreCase = true) && !o.equals(peckChoice?.word, ignoreCase = true) }
                    .distinctBy { it.lowercase() }
                // Slot order: the middle shows the reading, the left the Peck choice, the right the
                // next best word.
                val peckWord = listOfNotNull(peckChoice?.word)
                listOf(cur) + peckWord + others.take(2 - peckWord.size).map { if (it == joinChoice) it else withCaps(it, caps) }
            } else {
                // No word at all: every tap was dropped as a stray ("b", "hm" at the start of a
                // stretch). They may still be meant, so they are offered as typed, in the middle
                // slot. Until 2026-12-21 the strip stayed empty until the taps read as some word.
                joinChoice = null
                val k = sc.openTapRun()
                val typed = if (k == sc.groupCount && sc.tapRun() in 1..PECK_RUN_MAX) typedTaps(k) else ""
                peckChoice = if (typed.any { it.isLetter() }) Peck(typed, k, true) else null
                listOfNotNull(peckChoice?.word)
            }
            val readings = if (TapSwipeWordStrip.active) stripReadings(sc, best, words, fullPeck, joinChoice) else emptyList()
            val looseTaps = if (li < 0) peckChoice?.word else null
            val looseCount = sc.groupCount - (if (li >= 0) best.spans[li][1] else 0)
            val loose = if (looseCount in 1..minOf(sc.openTapRun(), PECK_RUN_MAX)) typedTaps(looseCount)
                .takeIf { t -> t.any { it.isLetter() } && t.all { it.isLetter() || it == '\'' } } ?: "" else ""
            // Read before the freeze renumbers the groups and clears the scorer's last reads.
            val openKeys = if (learnKeys) best.words.indices.filter { best.spans[it][0] >= dropAt }
                .mapNotNull { keyEvidence(sc, best, it) } else emptyList()
            // Rolling window: words older than the newest few are final. They stay on screen, but
            // their strokes leave the search, so a late stroke cannot change them and a read costs
            // the same at any sentence length.
            val real = words.indices.filter { words[it].isNotEmpty() }
            if (freezeN > 0) {
                val keep = freezeN
                val lastFrozen = real[keep - 1]
                frozen.addAll(real.take(keep).map { words[it] })
                frozenReadings.addAll(readings.take(keep))
                // Their strokes leave the scorer now: the key-position evidence is taken first.
                if (learnKeys) for (k in real.take(keep)) keyEvidence(sc, best, k)?.let { frozenKeys.add(it) }
                sc.dropLeadingGroups(best.spans[lastFrozen][1])
                shownKeys = TapSwipeStreamSearch.passedKeys(best, best.spans[lastFrozen][1])
                words = words.drop(lastFrozen + 1)
            }
            // Frozen words are committed for real, so only the open words stay underlined and a
            // suggestion can only replace an open word.
            if (frozen.size > emitted) {
                val fresh = format(frozen.subList(emitted, frozen.size), emitted == 0) + " "
                emitted = frozen.size
                pendingCommit.accumulateAndGet(fresh) { a, b -> a + b }
            }
            latest = format(words, frozen.isEmpty()).let { if (it.isNotEmpty()) it + suffix else it }
            latestWords = words
            latestLoose = loose
            latestReadings = frozenReadings + readings.drop(freezeN)
            latestKeys = openKeys
            latestStart = frozen.isEmpty()
            latestGroups = sc.groupCount
            val text = latest
            if (logText) Log.d(TAG, "read ${sc.groupCount} groups in ${SystemClock.uptimeMillis() - started} ms, ${sc.decodes} decodes, ${sc.apostropheRuns} apostrophe runs: $text")
            val shownChoices = choices.map { if (it == "i" || it.startsWith("i'")) "I" + it.substring(1) else it }
            // Bit i set: choice i is a Peck word.
            val peckMask = if (peckChoice == null) 0 else if (li >= 0) 2 else 1
            if (logText) Log.d(TAG, "choices $shownChoices pecks=$peckMask spans " +
                best.words.indices.joinToString { "'${best.words[it]}'${best.spans[it].toList()}" } +
                " taps " + (0 until sc.groupCount).joinToString("") { if (sc.isTapGroup(it)) sc.tapLetter(it).toString() else "~" })
            val all = latestReadings
            main.post { applyReading(gen, text, shownChoices, peckMask, strip, all, looseTaps) }
        } catch (t: Throwable) {
            Log.e(TAG, "decode failed", t)
        }
    }

    /**
     * The last two words of [best] read as one word, when that scores within [JOIN_MARGIN] of the
     * split. Pauses alone cannot settle "any more" against "anymore": one thumb travelling from y
     * down to m takes as long as a pause between words (125 to 175 ms in the user's typing).
     */
    private fun joinedLast(sc: TapSwipeStreamScorer, best: TapSwipeStreamSearch.Reading, li: Int,
                           lastCands: List<Pair<String, Float>>, dropAt: Int): String? {
        val words = best.words
        val pi = (li - 1 downTo 0).firstOrNull { words[it].isNotEmpty() } ?: return null
        // The first word freezes in this reading: it is committed, a join cannot replace it.
        if (best.spans[pi][0] < dropAt) return null
        val from = best.spans[pi][0]; val mid = best.spans[li][0]; val to = best.spans[li][1]
        // Only neighbours: a dropped stray tap between them is a stroke the join would not explain.
        if (best.spans[pi][1] != mid || to - from > TapSwipeStreamSearch.MAX_UNITS) return null
        val ctx = (lmContext(contextWords + frozen).takeLast(3) + words.take(pi).filter { it.isNotEmpty() })
            .takeLast(TapSwipeStreamSearch.CONTEXT_WORDS)
        val joined = sc.words(from, to, ctx).firstOrNull { (w, _) ->
            !w.equals(words[pi], ignoreCase = true) && !w.equals(words[li], ignoreCase = true) } ?: return null
        val a = sc.words(from, mid, ctx).firstOrNull { it.first.equals(words[pi], ignoreCase = true) }?.second ?: return null
        val b = lastCands.firstOrNull { it.first.equals(words[li], ignoreCase = true) }?.second ?: return null
        val split = a + b - TapSwipeStreamSearch.WORD_COST + sc.edgeBonus(mid)
        if (logText) Log.d(TAG, "join ${words[pi]} ${words[li]} %.1f vs ${joined.first} %.1f".format(split, joined.second))
        return joined.first.takeIf { joined.second >= split - JOIN_MARGIN }
    }

    /**
     * Context for the language model: a word in all capitals (caps lock, "CALL ME") goes in lower
     * case. The model scores capitals as rare words, so "later" after "CAL ME" scored 6.3 against
     * 9.8 after "cal me". "I" and names keep their capital.
     */
    private fun lmContext(ws: List<String>): List<String> =
        ws.map { w -> if (w.length > 1 && w.any { it.isLetter() } && w.none { it.isLowerCase() }) w.lowercase() else w }

    private fun withCaps(w: String, caps: Int): String = when (caps) {
        TapSwipeStreamScorer.CAPS_ALL -> w.uppercase()
        TapSwipeStreamScorer.CAPS_FIRST -> w.replaceFirstChar { it.uppercaseChar() }
        else -> w
    }

    /** [start]: these are the first words of the stretch, which get its prefix and capital. */
    private fun format(words: List<String>, start: Boolean): String {
        val ws = words.filter { it.isNotEmpty() }.map { if (it == "i" || it.startsWith("i'")) "I" + it.substring(1) else it }
        if (ws.isEmpty()) return ""
        if (!start) return ws.joinToString(" ")
        val first = if (capitalize) ws[0].replaceFirstChar { it.uppercaseChar() } else ws[0]
        return prefix + (listOf(first) + ws.drop(1)).joinToString(" ")
    }

    /** Main thread: commits words that froze, then shows the open words if the reading is current. */
    private fun applyReading(gen: Int, open: String, choices: List<String>, peckMask: Int, strip: Boolean,
                             readings: List<List<TapSwipeWordHistory.Option>>, looseTaps: String?) {
        if (!stretchOpen) return
        // An older reading (a group was added or removed since) sets nothing: its strip flag and
        // choices are for strokes that changed.
        if (gen == generation) stripReady = strip
        if (gen == generation) {
            val il = org.futo.inputmethod.latin.inputlogic.InputLogic.latest()
            // No open word: the choices on the strip are for strokes that are gone.
            if (choices.isEmpty()) il?.spacelessClearSuggestions()
            else il?.spacelessShowSuggestions(choices, peckMask)
            stripGen = gen
        }
        val fresh = pendingCommit.getAndSet("")
        if (fresh.isNotEmpty()) {
            val il = org.futo.inputmethod.latin.inputlogic.InputLogic.latest()
            if (il != null) il.spacelessCommit(fresh, open, false)
            else ime()?.currentInputConnection?.let { it.setComposingText(fresh, 1); it.finishComposingText(); it.setComposingText(open, 1) }
            committedChars += fresh.length
            finalWords = true
            // Learned when the stretch ends, with the rest of its words (see learnFrozen).
            frozenToLearn.append(fresh)
            remember(open)
            countWpm(committedChars + open.length)
        } else if (gen == generation) show(open)
        if (gen == generation) TapSwipeWordStrip.attach(readings, looseTaps)
    }

    private fun remember(open: String) {
        shown = open
        recentLengths.addLast(open.length)
        while (recentLengths.size > 8) recentLengths.removeFirst()
    }

    private fun show(text: String) {
        val il = org.futo.inputmethod.latin.inputlogic.InputLogic.latest()
        if (il != null) il.spacelessSetComposing(text) else ime()?.currentInputConnection?.setComposingText(text, 1) ?: return
        remember(text)
        countWpm(committedChars + text.length)
    }

    /**
     * The speed readout counts the stretch's characters as they appear, so it moves while a
     * sentence is open instead of waiting for the commit. A reading that gets shorter takes nothing
     * back.
     */
    private fun countWpm(length: Int) {
        if (length > wpmCounted) {
            org.futo.inputmethod.keyboard.internal.WpmTracker.onCharsProduced(length - wpmCounted)
            wpmCounted = length
            if (showWpm) viewRef?.get()?.invalidateAllKeys()
        }
    }

    /** The [generation] of a reopen: until the next stroke, the field shows its loose taps too. */
    private var reopenGen = -1

    /**
     * Commits the stretch as it reads with all its strokes, waiting briefly for the last read.
     * [spaceBar]: the user ended it with the space bar, so taps at its end that read as no word are
     * meant, and stay as typed ("plan b"). They are not learned: only a Peck pick teaches a word.
     */
    private fun commitStretch(phantomSpace: Boolean = true, forStrip: Boolean = false, spaceBar: Boolean = false) {
        if (!stretchOpen) return
        val keepLoose = spaceBar || reopenGen == generation
        val kb = imeKeyboard()
        // Queued after every stroke, so it sees them all. If the last read skipped some, read now.
        // Pending frozen words and the open words come from the same reading, so they are taken
        // together on the worker.
        var open = ""
        var words = ""  // [open] without the loose taps
        var fresh = ""
        var openKeys: List<TapSwipeLearner.SpacelessWord> = emptyList()
        var readings: List<List<TapSwipeWordHistory.Option>> = emptyList()
        // Whoever claims first owns the pending words: the worker task, or the main thread after a
        // timeout. A task that loses does nothing, so a late one cannot take words or set [saved].
        val claim = AtomicBoolean(false)
        val task = worker.submit<String?> {
            val sc = scorer ?: newScorer()
            if (sc != null && latestGroups != sc.groupCount) decode(-1, kb)
            if (!claim.compareAndSet(false, true)) return@submit null
            val loose = if (keepLoose) latestLoose else ""
            saved = if (sc != null && (latest.isNotEmpty() || loose.isNotEmpty()))
                Saved(sc, ArrayList(frozen), emitted, latest, latestWords, latestLoose, latestStart, latestGroups,
                    ArrayList(frozenReadings), latestReadings) else null
            words = latest
            open = if (loose.isEmpty()) latest else format(latestWords + loose, latestStart) + suffix
            readings = if (loose.isEmpty()) latestReadings
                else latestReadings + listOf(listOf(TapSwipeWordHistory.Option(loose)))
            openKeys = latestKeys
            fresh = pendingCommit.getAndSet("")
            fresh + open
        }
        val all = try {
            task.get(3000, TimeUnit.MILLISECONDS) ?: shown
        } catch (e: Exception) {
            if (!claim.compareAndSet(false, true)) {
                // The task claimed just now: its result is moments away.
                try { task.get(500, TimeUnit.MILLISECONDS) ?: shown } catch (e2: Exception) { shown }
            } else {
                // The read did not finish in time: commit what is on screen. Words that froze
                // since are still part of it, so the pending ones are dropped, or they would
                // appear twice.
                // Not reopenable: [saved] does not hold these strokes.
                pendingCommit.set("")
                worker.execute { saved = null }
                open = ""
                shown
            }
        }
        val gen = ++generation
        val il = org.futo.inputmethod.latin.inputlogic.InputLogic.latest()
        // An empty stretch (a stray tap read as nothing) writes nothing. It must not touch the
        // space state either: after the comma gesture, that would drop the comma's space ("dogs,2").
        if (all.isEmpty()) Unit
        else if (il != null) il.spacelessCommit(all, "", phantomSpace)
        else ime()?.currentInputConnection?.let { it.setComposingText(all, 1); it.finishComposingText() }
        committedChars += all.length
        countWpm(committedChars)
        if (logText) Log.d(TAG, "committed (gen $gen): $all")
        val canReopen = open.isNotEmpty() && reopenable && all.endsWith(open)
        // Frozen words cannot come back: learned now. The open words wait (see dropReopen).
        learnFrozen(standing = all.isNotEmpty())
        val head = if (all.endsWith(open)) all.dropLast(open.length) else null
        learn(if (canReopen) all.dropLast(open.length) else if (head != null) head + words else all)
        if (!canReopen && open.isNotEmpty()) learnKeyPositions(openKeys)
        val keep = if (canReopen) Reopen(open, groupCount, nextGroup, prefix, suffix,
            capitalize, contextWords, stretchT0, all.length, words, learnPrev, openKeys,
            finalWords || fresh.isNotEmpty()) else null
        resetStretch()
        reopen = keep
        // A swipe on the strip commits first; the Peck reading must still be there for it.
        TapSwipeWordStrip.attach(readings, null, finished = !forStrip)
    }

    /** Set false by commits that must not be reopened (a cursor move, leaving the field). */
    private var reopenable = true

    /**
     * A backspace right after a commit, with only spaces or end punctuation typed since: the
     * committed open words come back, strokes and all, so a misread is fixed with backspaces on
     * strokes instead of deleting through committed text. Words that froze earlier stay.
     */
    private fun tryReopen(): Boolean {
        val had = reopen ?: return false
        val ok = reopenNow()
        // No reopen: the words stand, and are learned now (a delete into them gives the use back).
        if (!ok) { reopen = had; dropReopen() }
        return ok
    }

    private fun reopenNow(): Boolean {
        val r = reopen ?: return false
        reopen = null
        val ic = ime()?.currentInputConnection ?: return false
        val before = ic.getTextBeforeCursor(r.open.length + 12, 0)?.toString() ?: return false
        val at = before.lastIndexOf(r.open)
        if (at < 0) return false
        val extra = before.substring(at + r.open.length)
        if (extra.any { !it.isWhitespace() && it !in ".,?!" }) return false
        val il = org.futo.inputmethod.latin.inputlogic.InputLogic.latest() ?: return false
        il.spacelessReopen(r.open.length + extra.length, r.open)
        stretchOpen = true
        groupCount = r.groupCount
        nextGroup = r.nextGroup
        prefix = r.prefix
        suffix = r.suffix
        capitalize = r.capitalize
        contextWords = r.context
        stretchT0 = r.t0
        // Words that froze before were learned at the commit: the open words follow the last of them.
        learnPrev = r.learnCtx
        finalWords = r.finalWords
        committedChars = 0
        wpmCounted = r.open.length
        remember(r.open)
        val gen = ++generation
        reopenGen = gen
        worker.execute {
            val s = saved ?: return@execute
            saved = null
            scorer = s.scorer; frozen.clear(); frozen.addAll(s.frozen); emitted = s.emitted; shownKeys = emptySet()
            latest = s.latest; latestWords = s.words; latestLoose = s.loose; latestStart = s.start; latestGroups = s.groups
            frozenReadings.clear(); frozenReadings.addAll(s.frozenReadings); latestReadings = s.readings
            pendingCommit.set("")
        }
        if (logText) Log.d(TAG, "reopened (gen $gen): ${r.open}")
        return true
    }

    /**
     * A choice from the suggestion strip for the last open word: that word is replaced, and the
     * open words are committed, with a space to come before the next word.
     *
     * [peck]: the crosshair choice, the word's last taps typed exactly. When those taps are only the
     * end of the word ("plan" swiped, "b" tapped, read as "plans"), the strokes before them are read
     * again on their own and the taps become a word of their own. The word is learned as a Peck word.
     */
    @JvmStatic
    fun pickSuggestion(word: String, peck: Boolean = false): Boolean {
        if (!stretchOpen) return false
        // The strip still shows choices for strokes that have changed since (the user started the
        // next word, or deleted one): the pick would land on another word. It is ignored; the strip
        // shows the new choices in a moment. True: the stock pick must not run on an open stretch.
        if (stripGen != generation) return true
        val kb = imeKeyboard()
        // As in commitStretch: whoever claims first owns the pending words.
        val claim = AtomicBoolean(false)
        val task = worker.submit<Triple<String, List<String>, Boolean>?> {
                val sc = scorer
                if (sc != null && latestGroups != sc.groupCount) decode(-1, kb)
                var ws: List<String> = latestWords
                // A join pick replaces the last two words: drop the first, the second is replaced below.
                if (!peck && joinChoice != null && word.equals(joinChoice, ignoreCase = true)) {
                    val real = ws.indices.filter { ws[it].isNotEmpty() }
                    if (real.size >= 2) ws = ws.filterIndexed { i, _ -> i != real[real.size - 2] }
                }
                val pk = if (peck) peckChoice?.takeIf { it.word.equals(word, ignoreCase = true) } else null
                if (pk != null && sc != null && !pk.whole) {
                    val head = sc.groupCount - pk.taps
                    val ctx = lmContext(contextWords + frozen).takeLast(3)
                    val r = if (head > 0) TapSwipeStreamSearch.search(sc.groups().take(head), ctx, sc).firstOrNull() else null
                    val before = r?.words?.mapIndexed { k, w -> withCaps(w, sc.groupCaps(r.spans[k][0])) } ?: emptyList()
                    // The last word stands for the taps; it is replaced below.
                    ws = before.filter { it.isNotEmpty() } + "?"
                }
                // Taps that read as no word: the pick is the only word.
                if (pk != null && pk.whole && ws.none { it.isNotEmpty() }) ws = listOf("?")
                if (!claim.compareAndSet(false, true)) return@submit null
                Triple(pendingCommit.getAndSet(""), ws, latestStart)
            }
        val got = try { task.get(1500, TimeUnit.MILLISECONDS) } catch (e: Exception) {
            if (claim.compareAndSet(false, true)) null
            else try { task.get(500, TimeUnit.MILLISECONDS) } catch (e2: Exception) { null }
        }
        // Too slow: the pick is dropped and the stretch stays open as it was. Returning false would
        // let the stock pick replace the whole stretch with this one word.
        val (pending, words, start) = got ?: return true
        val ws = words.toMutableList()
        val li = ws.indexOfLast { it.isNotEmpty() }
        if (li < 0) {
            // No open word to replace: nothing changes, and the frozen words go back to waiting.
            pendingCommit.updateAndGet { pending + it }
            return true
        }
        ws[li] = word
        val text = pending + format(ws, start) + suffix
        ++generation
        val il = org.futo.inputmethod.latin.inputlogic.InputLogic.latest()
        if (il != null) il.spacelessCommit(text, "", suffix.isEmpty())
        else ime()?.currentInputConnection?.let { it.setComposingText(text, 1); it.finishComposingText() }
        committedChars += text.length
        countWpm(committedChars)
        learnFrozen(standing = true)
        learn(text, if (peck) word else null)
        if (logText) Log.d(TAG, "picked $word${if (peck) " (peck)" else ""}: $text")
        resetStretch()
        return true
    }

    private fun resetStretch() {
        // Frozen words are in the field for good (a cursor move, a restart): they are learned.
        learnFrozen()
        stripReady = false
        org.futo.inputmethod.latin.inputlogic.InputLogic.latest()?.spacelessClearSuggestions()
        stretchOpen = false
        wpmCounted = 0
        recentLengths.clear()
        groupCount = 0
        nextGroup = 0
        shown = ""
        generation++
        committedChars = 0
        finalWords = false
        TapSwipeWordStrip.clearLoose()
        worker.execute { frozenReadings.clear(); latestReadings = emptyList(); frozenKeys.clear(); latestKeys = emptyList(); scorer = null; peckChoice = null; frozen.clear(); emitted = 0; pendingCommit.set(""); latest = ""; latestWords = emptyList(); latestLoose = ""; latestStart = true; latestGroups = 0 }
    }

    private fun ime(): InputMethodService? = imeRef?.get()

    private fun imeKeyboard(): Keyboard? = lastKeyboard?.get()
    private var lastKeyboard: WeakReference<Keyboard>? = null

    @JvmStatic
    fun onKeyboardSet(keyboard: Keyboard?) {
        lastKeyboard = keyboard?.let { WeakReference(it) }
    }

    private val logText get() = TapSwipeDebug.logText

    /**
     * The longest run of taps kept open for a Peck choice (see [freezeCount]). Covers any real word
     * ("internationalization" is 20); past it, a sentence tapped with no swipe freezes again.
     */
    const val PECK_RUN_MAX = 32

    /**
     * How many of [best]'s words freeze now: those older than the newest [window] words. Words of
     * a run of taps at the end of the stretch never freeze while it lasts: the run may be one word
     * the user is spelling out ("chorizo" read "or I do"), and the long Peck choice offers every tap
     * back to the last swipe. Without this, the window froze "or" and the choice offered only "izo"
     * (2026-12-21). The keyboard and the lab's live replay share this rule.
     */
    @JvmStatic
    fun freezeCount(sc: TapSwipeStreamScorer, best: TapSwipeStreamSearch.Reading, window: Int): Int {
        val real = best.words.indices.filter { best.words[it].isNotEmpty() }
        var n = if (window > 0 && real.size > window) real.size - window else 0
        val tapRunFrom = sc.groupCount - sc.openTapRun()
        if (sc.tapRun() in 1..PECK_RUN_MAX)
            while (n > 0 && best.spans[real[n - 1]][1] > tapRunFrom) n--
        return n
    }
}
