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

    /** True while the setting is on and the field takes ordinary text. */
    @Volatile
    @JvmStatic
    var enabled = false
        private set

    private var imeRef: WeakReference<InputMethodService>? = null
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "TapSwipeSpaceless") }

    // ---- Gesture state, main thread ----
    private enum class Mode { NONE, STREAM, DELETE, PASS }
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
    private var capitalize = false
    private var contextWords: List<String> = emptyList()
    @Volatile private var generation = 0

    // ---- Worker state ----
    private var scorer: TapSwipeStreamScorer? = null
    private var latest = ""
    /** How many groups [latest] read. */
    private var latestGroups = 0

    @JvmStatic
    fun attach(ime: InputMethodService) {
        imeRef = WeakReference(ime)
    }

    @JvmStatic
    fun onStartInputView(info: EditorInfo?) {
        resetStretch()
        val on = try { DataStoreHelper.getSetting(TapSwipeSpacelessSetting) } catch (e: Exception) { false }
        enabled = on && info != null && plainText(info.inputType)
    }

    @JvmStatic
    fun onFinishInputView() {
        if (stretchOpen) commitStretch()
        resetStretch()
    }

    /** The editor dropped the composing text: the user moved the cursor, or the app reset it. */
    @JvmStatic
    fun onUpdateSelection(candidatesStart: Int) {
        if (stretchOpen && shown.isNotEmpty() && candidatesStart < 0) resetStretch()
    }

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
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val key = keyAt(view, keyboard, e.x, e.y)
                val code = key?.code ?: 0
                mode = when {
                    isLetter(code) -> Mode.STREAM
                    code == Constants.CODE_DELETE && stretchOpen -> Mode.DELETE
                    else -> {
                        // A key that types something ends the stretch first. Shift, the layout
                        // keys and delete (with no stretch) do not.
                        if (code > 0 && stretchOpen) commitStretch()
                        Mode.PASS
                    }
                }
                when (mode) {
                    Mode.STREAM -> { open.clear(); finished.clear(); track(e, e.actionIndex, true) }
                    Mode.DELETE -> popGroup()
                    else -> {}
                }
                return mode != Mode.PASS
            }
        }
        return when (mode) {
            Mode.PASS -> { if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) mode = Mode.NONE; false }
            Mode.DELETE -> { if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) mode = Mode.NONE; true }
            Mode.STREAM -> { stream(view, keyboard, e); true }
            Mode.NONE -> false
        }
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
                commitStretch()
                ime()?.currentInputConnection?.commitText(",", 1)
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
                        floatArrayOf((p.ts.last() - stretchT0).toFloat()))))
            } else {
                strokes.add(TapSwipeStreamScorer.Stroke(true, 0, right, group, SwipeDecoder.SwipeSeg(
                    FloatArray(p.xs.size) { norm.x(p.xs[it]) },
                    FloatArray(p.ys.size) { norm.y(p.ys[it]) },
                    FloatArray(p.ts.size) { (p.ts[it] - stretchT0).toFloat() })))
            }
        }
        if (strokes.isEmpty()) return
        groupCount++
        val gen = ++generation
        val keyboard = kb
        worker.execute {
            scorer?.addGroup(strokes)
            // A newer group is already queued: skip this read, the next one covers both.
            if (gen == generation) decode(gen, keyboard)
        }
    }

    private fun openStretch(t0: Long) {
        stretchOpen = true
        stretchT0 = t0
        groupCount = 0
        shown = ""
        val before = ime()?.currentInputConnection?.getTextBeforeCursor(200, 0)?.toString() ?: ""
        val trimmed = before.trimEnd()
        capitalize = trimmed.isEmpty() || trimmed.last() in ".!?\n"
        prefix = if (before.isNotEmpty() && !before.last().isWhitespace()) " " else ""
        val line = before.substringAfterLast('\n')
        contextWords = TapSwipeContext.words(line).takeLast(3)
        val gen = ++generation
        worker.execute {
            scorer = SwipeDecoderDictionary.latest?.get()?.let { TapSwipeStreamScorer(it) }
            latest = ""
            latestGroups = 0
            if (scorer == null) Log.w(TAG, "no swipe decoder yet (gen $gen)")
        }
    }

    private fun popGroup() {
        if (!stretchOpen) return
        groupCount--
        val gen = ++generation
        if (groupCount <= 0) {
            ime()?.currentInputConnection?.setComposingText("", 1)
            resetStretch()
            return
        }
        val kb = imeKeyboard()
        worker.execute {
            scorer?.popGroup()
            if (gen == generation) decode(gen, kb)
        }
    }

    /** Worker thread: reads the stretch and shows the best reading, if the strokes are unchanged. */
    private fun decode(gen: Int, kb: Keyboard?) {
        val sc = scorer ?: return
        try {
            if (!DictionaryFacilitatorImpl.prepareSwipeDecoder(kb)) return
            val started = SystemClock.uptimeMillis()
            val best = TapSwipeStreamSearch.search(sc.groups(), contextWords, sc).firstOrNull() ?: return
            latest = format(best.words)
            latestGroups = sc.groupCount
            val text = latest
            if (BuildConfig_DEBUG) Log.d(TAG, "read ${sc.groupCount} groups in ${SystemClock.uptimeMillis() - started} ms: $text")
            main.post { if (gen == generation && stretchOpen) show(text) }
        } catch (t: Throwable) {
            Log.e(TAG, "decode failed", t)
        }
    }

    private fun format(words: List<String>): String {
        val ws = words.filter { it.isNotEmpty() }.map { if (it == "i" || it.startsWith("i'")) "I" + it.substring(1) else it }
        if (ws.isEmpty()) return ""
        val first = if (capitalize) ws[0].replaceFirstChar { it.uppercaseChar() } else ws[0]
        return prefix + (listOf(first) + ws.drop(1)).joinToString(" ")
    }

    private fun show(text: String) {
        val ic = ime()?.currentInputConnection ?: return
        shown = text
        ic.setComposingText(text, 1)
    }

    /** Commits the stretch as it reads with all its strokes, waiting briefly for the last read. */
    private fun commitStretch() {
        if (!stretchOpen) return
        val kb = imeKeyboard()
        val text = try {
            // Queued after every stroke, so it sees them all. If the last read skipped some, read now.
            worker.submit<String> {
                val sc = scorer
                if (sc != null && latestGroups != sc.groupCount) decode(-1, kb)
                latest
            }.get(1500, TimeUnit.MILLISECONDS)
        } catch (e: Exception) { shown }
        val gen = ++generation
        val ic = ime()?.currentInputConnection
        if (ic != null && text.isNotEmpty()) {
            ic.setComposingText(text, 1)
            ic.finishComposingText()
        } else ic?.finishComposingText()
        Log.d(TAG, "committed (gen $gen): $text")
        resetStretch()
    }

    private fun resetStretch() {
        stretchOpen = false
        groupCount = 0
        nextGroup = 0
        shown = ""
        generation++
        worker.execute { scorer = null; latest = ""; latestGroups = 0 }
    }

    private fun ime(): InputMethodService? = imeRef?.get()

    private fun imeKeyboard(): Keyboard? = lastKeyboard?.get()
    private var lastKeyboard: WeakReference<Keyboard>? = null

    @JvmStatic
    fun onKeyboardSet(keyboard: Keyboard?) {
        lastKeyboard = keyboard?.let { WeakReference(it) }
    }

    private val BuildConfig_DEBUG = org.futo.inputmethod.latin.BuildConfig.DEBUG
}
