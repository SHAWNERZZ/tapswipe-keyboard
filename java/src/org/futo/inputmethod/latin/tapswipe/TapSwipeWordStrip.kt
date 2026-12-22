package org.futo.inputmethod.latin.tapswipe

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.mutableStateOf
import org.futo.inputmethod.latin.TapSwipeWordStripSetting
import org.futo.inputmethod.latin.inputlogic.InputLogic
import org.futo.inputmethod.latin.uix.DataStoreHelper

/**
 * The word history strip (docs/strip/DESIGN.md): keeps [TapSwipeWordHistory] in step with the field,
 * and makes the changes the strip asks for. The strip itself is drawn by uix/WordStrip.kt from
 * [state]. Shown while its setting is on and spaceless typing works in the field; other fields keep
 * FUTO's strip. Nothing here is saved. Main thread.
 */
object TapSwipeWordStrip {
    private const val TAG = "TapSwipeWordStrip"
    /** Characters read on each side of the cursor: more than the strip can show. */
    private const val WINDOW = 300

    /** [cursor]: the chip the cursor is in or after, or -1. [loose]: taps that read as no word. */
    class State(@JvmField val chips: List<TapSwipeWordHistory.Chip>, @JvmField val cursor: Int, @JvmField val loose: String?)

    /** Null: the strip is not in use here. */
    val state = mutableStateOf<State?>(null)
    @JvmStatic val shown: Boolean get() = state.value != null

    /** For the worker thread: whether readings are worth collecting. */
    @Volatile var active = false
        private set

    private val history = TapSwipeWordHistory()
    private val main = Handler(Looper.getMainLooper())
    private val refreshTask = Runnable { refresh() }
    private var cursor = 0
    private var textEnd = 0
    private var after = ""
    private var loose: String? = null

    /** The text before the first roll that is not learned yet, and the same text now. See [finishRolls]. */
    private var rolledFrom: String? = null
    private var rolledNow = ""
    private var rolledBase = 0
    private val rolledPecks = HashSet<String>()

    fun onStartInputView(spaceless: Boolean, restarting: Boolean) {
        finishRolls()
        active = spaceless && try { DataStoreHelper.getSetting(TapSwipeWordStripSetting) } catch (e: Exception) { false }
        if (!restarting) history.clear()
        loose = null
        after = ""
        if (active) { state.value = State(emptyList(), -1, null); changed() } else state.value = null
    }

    fun onFinishInputView() {
        finishRolls()
        main.removeCallbacks(refreshTask)
        history.clear()
        loose = null
        if (active) state.value = State(emptyList(), -1, null)
    }

    /** The text or the cursor may have changed. Several calls in a row make one refresh. */
    @JvmStatic
    fun changed() {
        if (!active) return
        main.removeCallbacks(refreshTask)
        main.post(refreshTask)
    }

    /** No taps wait without a word any more. */
    fun clearLoose() { loose = null; changed() }

    /**
     * Spaceless typing wrote words: [readings] of the words before the cursor, oldest first, and the
     * taps that read as no word yet ([looseTaps]). [finished]: the user typed on, so the words lose
     * their Peck reading.
     */
    fun attach(readings: List<List<TapSwipeWordHistory.Option>>, looseTaps: String?, finished: Boolean = false) {
        if (!active) return
        loose = looseTaps
        if (!read()) return
        history.attach(readings, cursor)
        if (finished) history.dropPecks()
        publish()
    }

    private fun refresh() {
        if (active && read()) publish()
    }

    /** Reads the text around the cursor into [history]. */
    private fun read(): Boolean {
        val il = InputLogic.latest() ?: return false
        val before = il.spacelessTextBefore(WINDOW)?.toString() ?: return false
        // Spaceless typing's own writes do not change the text after the cursor, so an open stretch
        // does not ask the app for it on every stroke.
        if (!TapSwipeSpaceless.isStretchOpen) after = il.spacelessTextAfter(WINDOW)?.toString() ?: ""
        cursor = il.spacelessCursor().let { if (it < 0) before.length else it }
        textEnd = cursor + after.length
        if (TapSwipeDebug.logText) Log.d(TAG, "field at $cursor: [$before|$after]")
        history.update(cursor - before.length, before + after)
        return true
    }

    private fun publish() {
        val chips = history.chips()
        state.value = State(chips, chips.indexOfLast { it.start < cursor }, loose)
        if (TapSwipeDebug.logText) Log.d(TAG, "strip " + chips.takeLast(8).joinToString(" | ") {
            "${it.above ?: ""}/${if (it.peck) "+" else ""}${it.text}/${it.below ?: ""}" } + (loose?.let { " loose $it" } ?: ""))
    }

    /** A swipe on [chip]: [up] brings the reading below into the text. False when nothing changed. */
    fun roll(chip: TapSwipeWordHistory.Chip, up: Boolean): Boolean {
        val was = chip.word ?: return false
        val shownText = was.text
        // The open words are final now: later strokes must not change what the user chose.
        TapSwipeSpaceless.commitForStrip()
        if (!read()) return false
        val word = history.find(was.start, shownText)
        val edit = word?.let { history.roll(it, up) }
        val il = InputLogic.latest()
        // The strokes of a word the user rolls away are no evidence for its key positions.
        TapSwipeSpaceless.dropReopen(edit?.old?.split(' ') ?: emptyList())
        // One batch: the field reports the cursor once, not at every step to an older word and back.
        val done = edit != null && il != null && TapSwipeSpaceless.inBatch {
            il.spacelessReplace(edit.start, edit.end, edit.old, edit.text, cursor) }
        if (edit == null || !done) {
            publish()
            return false
        }
        if (rolledFrom == null) {
            rolledBase = history.windowStart
            rolledFrom = history.windowText
            rolledNow = history.windowText
        }
        val at = edit.start - rolledBase
        if (at >= 0 && at + edit.old.length <= rolledNow.length)
            rolledNow = rolledNow.replaceRange(at, at + edit.old.length, edit.text)
        history.applied(edit)
        if (word.shown.peck) rolledPecks.add(word.text.substringAfterLast(' '))
        if (TapSwipeDebug.logText) Log.d(TAG, "rolled ${edit.old} to ${edit.text}")
        refresh()
        return true
    }

    /** A tap on [chip]: the cursor goes to the end of its word; for the last word, to the end of the text. */
    fun tap(chip: TapSwipeWordHistory.Chip) {
        finishRolls()
        TapSwipeSpaceless.commitForStrip()
        TapSwipeSpaceless.dropReopen()
        history.dropPecks()
        if (!read()) return
        val now = history.chips()
        val i = now.indexOfFirst { it.start == chip.start && it.text == chip.text }
        if (i < 0) return publish()
        TapSwipeSpaceless.moveCursor(if (i == now.lastIndex && after.length < WINDOW) textEnd else now[i].end)
        // The keyboard learns of the move when the field reports it, and that refreshes the strip.
        // Until then the text before the old cursor and after the new one would overlap.
        main.removeCallbacks(refreshTask)
    }

    /** A swipe on taps that read as no word: they are typed as they are. */
    fun pickLoose() {
        TapSwipeSpaceless.pickSuggestion(loose ?: return, peck = true)
        changed()
    }

    /** A key went down. With no open words, the words before are finished: see [attach]. */
    fun onKeyDown() {
        finishRolls()
        if (active && !TapSwipeSpaceless.isStretchOpen && history.dropPecks()) publish()
    }

    /**
     * The user goes on after rolling words: what stands is learned, and the words rolled away give
     * their use back. Not at each roll: rolling past a word must not teach it.
     */
    fun finishRolls() {
        val from = rolledFrom ?: return
        rolledFrom = null
        val gone = TapSwipeWordHistory.wordsWithContext(from).toMutableList()
        val added = TapSwipeWordHistory.wordsWithContext(rolledNow).filter { (w, _) ->
            val i = gone.indexOfFirst { it.first == w }
            if (i >= 0) gone.removeAt(i)
            i < 0
        }
        val pecks = HashSet(rolledPecks)
        rolledPecks.clear()
        val il = InputLogic.latest() ?: return
        if (TapSwipeDebug.logText && (gone.isNotEmpty() || added.isNotEmpty()))
            Log.d(TAG, "learn ${added.map { it.first }} instead of ${gone.map { it.first }}")
        for ((w, prev) in gone) il.spacelessForget(w, prev)
        for ((w, prev) in added) il.spacelessLearn(listOf(w), prev, w.takeIf { it in pecks })
    }
}
