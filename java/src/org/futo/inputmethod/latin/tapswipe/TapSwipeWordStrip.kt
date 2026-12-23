package org.futo.inputmethod.latin.tapswipe

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.futo.inputmethod.latin.SuggestionBlacklist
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
    /** One at a time, so a quick Undo cannot be overtaken by the change it takes back. */
    private val settings = CoroutineScope(Dispatchers.IO.limitedParallelism(1))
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
        if (!teaching) endMenu()
        TapSwipeSpaceless.context?.let { TapSwipeWordVotes.load(it) }
        finishRolls()
        active = spaceless && try { DataStoreHelper.getSetting(TapSwipeWordStripSetting) } catch (e: Exception) { false }
        if (!restarting) history.clear()
        loose = null
        after = ""
        if (active) { state.value = State(emptyList(), -1, null); changed() } else state.value = null
        lesson.value?.let { showLesson(it) }
    }

    fun onFinishInputView() {
        endMenu()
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
        // The strip shows the lesson's words, not the field's.
        if (teaching) return
        val chips = history.chips()
        state.value = State(chips, chips.indexOfLast { it.start < cursor }, loose)
        if (TapSwipeDebug.logText) Log.d(TAG, "strip " + chips.takeLast(8).joinToString(" | ") {
            "${it.above ?: ""}/${if (it.peck) "+" else ""}${it.text}/${it.below ?: ""}" } + (loose?.let { " loose $it" } ?: ""))
    }

    /** A swipe on [chip]: [up] brings the reading below into the text. False when nothing changed. */
    fun roll(chip: TapSwipeWordHistory.Chip, up: Boolean): Boolean {
        if (teaching) return rollInLesson(chip, up)
        val was = chip.word ?: return false
        return change(was.start, was.text) { word -> word?.let { history.roll(it, up) } }
    }

    /**
     * Makes the change [plan] gives for the word at [start] that reads [shownText] (null: it is
     * gone), in the field and in the strip. False when nothing changed.
     */
    private fun change(start: Int, shownText: String?, plan: (TapSwipeWordHistory.Word?) -> TapSwipeWordHistory.Edit?): Boolean {
        // The open words are final now: later strokes must not change what the user chose.
        TapSwipeSpaceless.commitForStrip()
        if (!read()) return false
        val edit = plan(shownText?.let { history.find(start, it) })
        val il = InputLogic.latest()
        // The strokes of a word the user rolls away are no evidence for its key positions.
        TapSwipeSpaceless.dropReopen(edit?.old?.split(' ') ?: emptyList())
        val done = edit != null && il != null && il.spacelessReplace(edit.start, edit.end, edit.old, edit.text, cursor)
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
        if (edit.word.shown.peck) rolledPecks.add(edit.word.text.substringAfterLast(' '))
        if (TapSwipeDebug.logText) Log.d(TAG, "rolled ${edit.old} to ${edit.text}")
        refresh()
        return true
    }

    /** A tap on [chip]: the cursor goes to the end of its word; for the last word, to the end of the text. */
    fun tap(chip: TapSwipeWordHistory.Chip) {
        if (teaching) return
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

    // ---- The word menu (a hold on a word; drawn by uix/WordMenu.kt) ----

    /**
     * [count], [steps]: how often the word was typed, and the user's presses of More (less than 0: Less).
     * [undo]: the menu before the last Reset. [forget]: Reset history was pressed; the history goes
     * when the menu closes, so Undo has nothing to rebuild. [banned]: Never was pressed. [demo]: Show me
     * how is playing.
     */
    data class Menu(val word: String, val count: Int, val steps: Int, val undo: Menu? = null,
                    val forget: Boolean = false, val banned: Boolean = false, val demo: Boolean = false,
                    /** A lesson of the tour: only the player, there is no menu to go back to. */
                    internal val lesson: List<TapSwipeScript.Step>? = null,
                    internal val start: Int = -1, internal val shown: String? = null)

    val menu = mutableStateOf<Menu?>(null)

    // ---- The lessons of the tour. The player (uix/WordMenu.kt) tells the page and the strip where it is. ----

    enum class Phase { WATCH, TRY, AGAIN, DONE }
    class Lesson(@JvmField val step: TapSwipeScript.Step, @JvmField val text: String, @JvmField val phase: Phase)

    /** Null: no lesson is on the keys. */
    val lesson = mutableStateOf<Lesson?>(null)
    /** The reading the user has rolled to in a step with a ring. */
    val ringAt = mutableIntStateOf(1)
    /** The player's finger on the strip, 0 at the start of its swipe to 1; less than 0: none. [rollShift]: how far the word follows. */
    val rollFinger = mutableFloatStateOf(-1f)
    val rollShift = mutableFloatStateOf(0f)
    private val teaching get() = menu.value?.lesson != null

    fun teach(steps: List<TapSwipeScript.Step>) { endMenu(); menu.value = Menu("", 0, 0, demo = true, lesson = steps) }
    fun replay() { menu.value?.lesson?.let { menu.value = Menu("", 0, 0, demo = true, lesson = it.toList()) } }
    fun endLesson() {
        if (!teaching) return
        menu.value = null
        lesson.value = null
        rollFinger.floatValue = -1f
        rollShift.floatValue = 0f
        if (active) { state.value = State(emptyList(), -1, null); changed() }
    }

    fun showLesson(now: Lesson) {
        if (!teaching) return
        lesson.value = now
        if (!active) return
        val words = now.text.split(' ').filter { it.isNotEmpty() }
        val ring = now.step.ring
        state.value = State(words.mapIndexed { i, w ->
            val at = if (ring != null && i == words.lastIndex) ringAt.intValue else -1
            TapSwipeWordHistory.Chip(i, i, w, if (at < 0) null else ring!!.getOrNull(at - 1), if (at < 0) null else ring!!.getOrNull(at + 1),
                false, false, false, false, null)
        }, words.lastIndex, null)
    }

    private fun rollInLesson(chip: TapSwipeWordHistory.Chip, up: Boolean): Boolean {
        val now = lesson.value ?: return false
        val ring = now.step.ring ?: return false
        val to = ringAt.intValue + if (up) 1 else -1
        if (now.phase == Phase.WATCH || now.phase == Phase.DONE || chip.start != state.value?.chips?.lastIndex || to !in ring.indices) return false
        ringAt.intValue = to
        return true
    }

    /** The word Never replaced, and the reading it had, for Undo. */
    private var bannedWord: TapSwipeWordHistory.Word? = null
    private var bannedReading: TapSwipeWordHistory.Option? = null

    private fun show(m: Menu?) {
        menu.value = m
        if (m != null && TapSwipeDebug.logText) Log.d(TAG, "menu ${m.word} strength " +
            "${TapSwipeWordVotes.strength(m.count, m.steps)} count ${m.count} steps ${m.steps} " +
            "pairs ${TapSwipeWordHistory.wordsWithContext(history.windowText).filter { it.first == m.word }
                .sumOf { (w, prev) -> if (prev == null) 0 else TapSwipePersonal.pairCount(prev, w) }}")
    }

    fun openMenu(chip: TapSwipeWordHistory.Chip) {
        if (teaching) return
        // "test," is about "test"; "plan b" about its last word.
        val word = (chip.word?.text ?: chip.text).split(' ').last().trim { !TapSwipeWordHistory.isWordChar(it) }
        if (word.none { it.isLetter() }) return
        TapSwipeSpaceless.context?.let { TapSwipeWordVotes.load(it) }
        show(Menu(word, TapSwipePersonal.wordCount(word), TapSwipeWordVotes.steps(word),
            start = chip.word?.start ?: -1, shown = chip.word?.text))
    }

    private fun setSteps(m: Menu, steps: Int) = TapSwipeWordVotes.set(TapSwipeSpaceless.context, m.word, steps)

    fun vote(up: Boolean) {
        val m = menu.value ?: return
        val steps = TapSwipeWordVotes.press(m.count, m.steps, up)
        setSteps(m, steps)
        show(m.copy(steps = steps, undo = null))
    }

    /** First the user's changes; when there are none, the learned history. */
    fun reset() {
        val m = menu.value ?: return
        if (m.steps != 0) { setSteps(m, 0); show(m.copy(steps = 0, undo = m)) }
        else show(m.copy(count = 0, forget = true, undo = m))
    }

    fun undoReset() {
        val old = menu.value?.undo ?: return
        setSteps(old, old.steps)
        show(old)
    }

    fun showHow() { show(menu.value?.copy(demo = true)) }
    /** The user typed the word as shown: back to the keys. */
    fun finishHow() = endMenu()
    fun endHow() { if (teaching) endLesson() else show(menu.value?.copy(demo = false)) }

    /** Never suggest: the word is blocked, and the next best reading takes its place in the text. */
    fun ban() {
        val m = menu.value ?: return
        setBlocked(m.word, true)
        bannedWord = null
        change(m.start, m.shown) { w ->
            bannedWord = w
            bannedReading = w?.shown
            history.ban(m.word, w)
        }
        show(m.copy(banned = true))
    }

    fun undoBan() {
        val m = menu.value ?: return
        setBlocked(m.word, false)
        val w = bannedWord
        change(w?.start ?: -1, w?.text) { history.unban(m.word, it, bannedReading) }
        closeMenu()
    }

    private fun setBlocked(word: String, blocked: Boolean) {
        val context = TapSwipeSpaceless.context ?: return
        settings.launch {
            if (blocked) SuggestionBlacklist.addToBlacklistSetting(context, word.lowercase())
            else SuggestionBlacklist.removeFromBlacklistSetting(context, word.lowercase())
        }
    }

    private fun endMenu() {
        if (menu.value?.demo == true) endHow()
        closeMenu()
    }

    /** A tap beside the menu, or the keyboard goes away. While the demo plays, only the demo ends. */
    fun closeMenu() {
        val m = menu.value ?: return
        if (m.demo) return endHow()
        menu.value = null
        bannedWord = null
        if (m.forget) {
            // Words typed just now are learned first, or they would come back after the reset.
            TapSwipeSpaceless.commitForStrip()
            TapSwipeSpaceless.dropReopen()
            finishRolls()
            InputLogic.latest()?.spacelessForgetWord(m.word)
        }
    }
}
