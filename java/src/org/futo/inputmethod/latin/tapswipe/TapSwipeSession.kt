package org.futo.inputmethod.latin.tapswipe

import android.util.Log
import org.futo.inputmethod.latin.common.InputPointers
import org.futo.ml.inference.SwipeDecoder

/**
 * Word-scoped accumulator of input evidence for the TapSwipe re-architecture.
 *
 * A "session" is one word being built. It is opened by the first letter input and closed only
 * by a finalizer (space / punctuation / Enter), never by a finger lift.
 *
 * ## Statelessness contract (see TAPSWIPE_PLAN.md §5.5)
 *
 * The known failure mode for this design is accumulated state outliving the word it belongs to,
 * producing runaway word growth. Rather than trying to enumerate every event that should clear
 * the accumulator (invalidate-on-write, which leaks the moment one path is missed), this class is
 * **validate-on-read**: it carries an identity, and [validateOrReset] re-verifies that identity
 * against live editor state before every use. Anything unanticipated drops the session.
 *
 * Invariants:
 *  - No composing word in the editor ⇒ no session.
 *  - The cursor must still be where our last composing write left it.
 *  - Results computed for an older [generation] are stale and must be discarded.
 *  - The candidate is always a pure function of [strokes]; nothing is applied incrementally.
 */
class TapSwipeSession {
    enum class Kind { TAP, SWIPE }
    enum class Hand { LEFT, RIGHT }

    /**
     * One continuous finger-down period. A tap is just a very short stroke; the decoder resamples
     * every segment to a fixed 64 points, so a single point is sufficient (Phase 0 / S4).
     */
    class Stroke(
        val kind: Kind,
        val hand: Hand,
        val x: FloatArray,
        val y: FloatArray,
        val t: FloatArray,
        /** Code point, for TAP strokes where the key identity is known. */
        val codePoint: Int,
        /**
         * The same points in keyboard view pixels, for drawing.
         *
         * Carried here rather than collected separately by the touch layer. The drawing has to
         * agree with this list about which strokes exist, in what order, and how many there are,
         * and the only way to guarantee that is for both to come from the same place. A parallel
         * copy assembled from touch events drifted on all three counts: it ordered two-thumb swipes
         * by which finger lifted while this list orders them by which went down, and it applied
         * different tests for whether a stroke happened at all.
         *
         * Empty when the caller had no view coordinates, which happens for a key with no proximity
         * correction. Such a stroke simply is not drawn.
         */
        val viewX: FloatArray = EMPTY_POINTS,
        val viewY: FloatArray = EMPTY_POINTS,
        /**
         * For a tap, when the finger went down, on the same timeline as [t]. [t] holds the moment
         * the keyboard registered the tap, which is the lift. Ordering across the two thumbs needs
         * the touch, not the lift. NaN when unknown.
         */
        val downT: Float = Float.NaN,
        /**
         * Which two-thumb gesture this stroke came from, or -1. Strokes of one gesture had fingers
         * down at the same time, so they are one word: the segmenter never splits between them.
         */
        val gesture: Int = -1
    ) {
        val isEmpty: Boolean get() = x.isEmpty()
        val hasViewPoints: Boolean get() = viewX.isNotEmpty() && viewX.size == viewY.size
        fun toSeg(): SwipeDecoder.SwipeSeg = SwipeDecoder.SwipeSeg(x, y, t)

        /** The same stroke, moved by [dtMs] on the timeline. */
        fun shifted(dtMs: Float): Stroke = Stroke(kind, hand, x, y,
            FloatArray(t.size) { t[it] + dtMs }, codePoint, viewX, viewY,
            if (downT.isNaN()) downT else downT + dtMs, gesture)
    }

    /**
     * The word before this one, when this word started right after that word's auto space.
     *
     * A pause inside a word lets the auto space timer end it early (`celeb` + `ration`). The
     * decoder then judges, in the background, whether [strokes] plus this word's strokes read
     * better as one word. [strokes] are already on this word's timeline. See
     * `InputLogic.applyTapSwipeRejoin` and `docs/plans/AUTO_SPACING.md`, "Rejoin".
     */
    class Prefix(val strokes: List<Stroke>, val word: String)

    /** See [Prefix]. Cleared by [reset], so it never outlives the word it was attached to. */
    @Volatile
    var prefix: Prefix? = null

    companion object {
        const val TAG = "TapSwipeSession"

        /**
         * Observer for resets of an open session: reason, stroke count, generation. Set by the
         * typing test recorder. Observation only: it must not touch the session.
         */
        @JvmField
        var resetListener: ((String, Int, Int) -> Unit)? = null

        private val EMPTY_POINTS = FloatArray(0)

        /**
         * Fail-safe cap. Past this many strokes something has leaked; we log loudly and reset
         * rather than letting the word grow without bound. A canary, not a fix.
         */
        const val MAX_STROKES = 12

        /** Anchor value meaning "no anchor established yet". */
        private const val NO_ANCHOR = -1
    }

    private val strokesInternal = ArrayList<Stroke>()
    /**
     * A copy, taken under the lock. The decode input is built on a background thread while the main
     * thread adds strokes, so handing out the live list allowed a concurrent modification.
     */
    val strokes: List<Stroke> get() = synchronized(strokesInternal) { ArrayList(strokesInternal) }

    /**
     * Bumped on every [reset]. Async decode results carry the generation they were computed for;
     * see [isCurrent]. Guards against an in-flight decode on the InputLogicHandler thread
     * resurrecting a session cleared on the UI thread.
     */
    var generation: Int = 0
        private set

    /** Expected selection start immediately after our last composing write. */
    private var anchorSelStart: Int = NO_ANCHOR

    /** Last candidate text we wrote to the composing region. */
    var lastComposedText: String = ""
        private set

    /**
     * What each decode read, indexed by how many strokes it covered.
     *
     * An automatic split needs a reading of the strokes in front of each candidate boundary, and the
     * decode covering exactly those strokes already produced one. Kept here rather than in
     * `InputLogic` so it dies with the word it describes: [validateOrReset] calls [reset] from five
     * places, and none of those go through the caller's own teardown. Held outside this class, the
     * readings survived into the next word - a gesture over t, h, i plus tapped `s`, `i`, `s` was
     * split using `Cats`, left over from the word before it.
     */
    private val readings = arrayOfNulls<String>(MAX_STROKES + 2)

    /** Records what a decode covering [strokeCount] strokes read. */
    fun noteReading(strokeCount: Int, text: String) {
        if (strokeCount < 1 || strokeCount >= readings.size) return
        readings[strokeCount] = text
    }

    /** What the decode covering [strokeCount] strokes read, or null when none has. */
    fun readingFor(strokeCount: Int): String? {
        if (strokeCount < 1 || strokeCount >= readings.size) return null
        return readings[strokeCount]
    }

    val isOpen: Boolean get() = strokesInternal.isNotEmpty()

    /**
     * Whether this session has already written a composing region, i.e. at least one stroke has
     * been decoded and applied. Distinguishes a *continuation* stroke (must not finalize the
     * previous composing region, must not auto-space) from the *first* stroke of a word (which
     * should behave exactly like stock: finish the previous word, insert any phantom space).
     */
    val hasComposed: Boolean get() = anchorSelStart != NO_ANCHOR

    /** Swipe mode iff any stroke was a real gesture; otherwise peck mode. */
    val hasSwipe: Boolean get() = synchronized(strokesInternal) { strokesInternal.any { it.kind == Kind.SWIPE } }

    /** Number of taps recorded for this word. */
    val tapCount: Int get() = strokesInternal.count { it.kind == Kind.TAP }

    /**
     * Absolute (uptime) times of every tap in this word, recorded unconditionally on each key
     * press - unlike TAP strokes, which are only added when the layout can place the code point.
     * Cadence has to be measured even for keys the decoder cannot use, or a word containing one
     * would be misclassified.
     */
    private val tapTimesMs = ArrayList<Long>()

    fun noteTapTime(uptimeMs: Long) {
        if (tapTimesMs.size >= MAX_STROKES * 4) return
        tapTimesMs.add(uptimeMs)
    }

    /**
     * Median interval between taps in this word, or -1 when fewer than two taps have been seen.
     *
     * Median rather than mean so one pause - reaching for a far key, or a moment's thought - does
     * not by itself make fluent typing look deliberate.
     */
    fun medianTapGapMs(): Int {
        if (tapTimesMs.size < 2) return -1
        val gaps = ArrayList<Long>(tapTimesMs.size - 1)
        for (i in 1 until tapTimesMs.size) gaps.add(tapTimesMs[i] - tapTimesMs[i - 1])
        gaps.sort()
        val mid = gaps.size / 2
        val median = if (gaps.size % 2 == 1) gaps[mid] else (gaps[mid - 1] + gaps[mid]) / 2
        return median.toInt()
    }

    /**
     * The mode this word was classified as, or null while still undecided. Latched so the display
     * cannot flicker between dots and letters mid-word; cleared only by [reset].
     */
    var latchedMode: TapSwipeMode? = null
        private set

    fun latchMode(value: TapSwipeMode) {
        latchedMode = value
    }

    /**
     * Peck-mode literal text, *derived* from tap strokes rather than accumulated separately,
     * so it cannot drift out of sync with [strokes].
     */
    val literalText: String
        get() = buildString {
            for (s in strokesInternal) {
                if (s.kind == Kind.TAP && s.codePoint > 0) appendCodePoint(s.codePoint)
            }
        }

    fun isCurrent(gen: Int): Boolean = gen == generation

    // ------------------------------------------------------------------ word boundaries

    /**
     * The one stroke index where the kind changes between tap and swipe, or -1 when there is not
     * exactly one such place.
     *
     * A word can only break where the user changed how they were typing, so these indices are the
     * complete set of candidate word boundaries. Returning -1 for two or more changes keeps the
     * automatic split to one decision per word, which is all that can arise while every confident
     * boundary commits at once. See [TapSwipeWordSplit].
     */
    fun soleKindChange(): Int {
        var found = -1
        for (i in 1 until strokesInternal.size) {
            if (strokesInternal[i].kind != strokesInternal[i - 1].kind) {
                if (found >= 0) return -1
                found = i
            }
        }
        return found
    }

    /** True when [index] starts a run of taps, so the leading part of the word was tapped. */
    fun tapRunLeadsAt(index: Int): Boolean =
        index in 1..strokesInternal.size && strokesInternal[0].kind == Kind.TAP

    /**
     * How many strokes at the start of the word are gestures.
     *
     * The word can break anywhere in the run of taps that follows them, not only where the kind
     * changes. `this` typed as a gesture over t, h, i plus a tapped `s` leaves the taps `s`, `i`,
     * `s`, and the first of those belongs to the gestured word while the last two are the next word.
     */
    fun leadingSwipeCount(): Int {
        var n = 0
        while (n < strokesInternal.size && strokesInternal[n].kind == Kind.SWIPE) n++
        return n
    }

    /** True when every stroke from [index] onward is a tap, so its text is known exactly. */
    fun tapsOnlyFrom(index: Int): Boolean {
        if (index < 0 || index >= strokesInternal.size) return false
        for (i in index until strokesInternal.size) {
            if (strokesInternal[i].kind != Kind.TAP) return false
        }
        return true
    }

    /**
     * The letters of the tap strokes in `[from, to)`, in stroke order.
     *
     * Exact typed text, unlike anything on the swiped side. A stroke whose key the layout could not
     * place carries no code point and contributes nothing, which matches what the decoder received.
     */
    fun tapTextIn(from: Int, to: Int): String = buildString {
        var i = if (from < 0) 0 else from
        val end = if (to > strokesInternal.size) strokesInternal.size else to
        while (i < end) {
            val s = strokesInternal[i]
            if (s.kind == Kind.TAP && s.codePoint > 0) appendCodePoint(s.codePoint)
            i++
        }
    }

    /**
     * Milliseconds between the end of the stroke before [index] and the start of the stroke at
     * [index], or -1 when either side has no usable times.
     *
     * Every stroke is re-based onto one session timeline, so these are directly comparable.
     */
    fun gapMsAt(index: Int): Int {
        if (index < 1 || index >= strokesInternal.size) return -1
        val end = strokesInternal[index - 1].t.lastOrNull() ?: return -1
        val start = strokesInternal[index].t.firstOrNull() ?: return -1
        val gap = start - end
        return if (gap < 0f) -1 else gap.toInt()
    }

    /** A copy of the strokes from [index] onward, for reopening them as a word of their own. */
    fun strokesFrom(index: Int): List<Stroke> {
        if (index < 0 || index >= strokesInternal.size) return emptyList()
        return ArrayList(strokesInternal.subList(index, strokesInternal.size))
    }

    /**
     * A copy of the strokes before [index], which are the ones a split commits.
     *
     * A copy rather than a view, because the caller holds it across the [reset] that the commit
     * performs.
     */
    fun strokesUpTo(index: Int): List<Stroke> {
        if (index <= 0) return emptyList()
        val end = if (index > strokesInternal.size) strokesInternal.size else index
        return ArrayList(strokesInternal.subList(0, end))
    }

    /** True when the most recent stroke was a gesture, so the next tap begins a new tap run. */
    val lastStrokeIsSwipe: Boolean
        get() = strokesInternal.lastOrNull()?.kind == Kind.SWIPE

    // ------------------------------------------------------------------ lifecycle

    /**
     * Why the session was last discarded, and how many times it has been.
     *
     * A session dropping mid-word is not visible in the text, but its consequences are: the guard
     * that stops an owed space landing inside a word reads [isOpen], so a word that loses its
     * session gains a space instead. Reported as words splitting on their own with the automatic
     * split switched off. Kept so the panel can name the invariant that fired.
     */
    var lastResetReason: String = "none"
        private set

    var resetCount: Int = 0
        private set

    /** The single atomic clear. No partial resets anywhere. */
    fun reset(reason: String) {
        if (isOpen || anchorSelStart != NO_ANCHOR) {
            lastResetReason = "$reason (had ${strokesInternal.size} strokes)"
            resetCount++
            resetListener?.invoke(reason, strokesInternal.size, generation)
            if (DEBUG) Log.d(TAG, "reset (${strokesInternal.size} strokes): $reason")
        }
        synchronized(strokesInternal) { strokesInternal.clear() }
        tapTimesMs.clear()
        latchedMode = null
        anchorSelStart = NO_ANCHOR
        lastComposedText = ""
        readings.fill(null)
        prefix = null
        generation++
    }

    /**
     * Re-populates the session from a snapshot taken before an earlier [reset].
     *
     * Used only by the TapSwipe grace-reopen path: a backspace right after a word commits gets one
     * more chance to pop a stroke, by rebuilding the exact pre-commit evidence rather than adding a
     * second history mechanism alongside this one. The caller is responsible for re-establishing
     * composing state and the anchor afterwards - this restores only the strokes themselves.
     *
     * Refuses (loudly) to run on a session that already has strokes. Restoring into an open session
     * would merge two words' evidence into one, which is exactly the runaway-word bug class this
     * class exists to prevent.
     */
    fun restoreStrokes(strokes: List<Stroke>) {
        if (isOpen) {
            Log.e(TAG, "restoreStrokes called on an open session (${strokesInternal.size} " +
                    "strokes already present) - ignoring to avoid merging two words' evidence")
            return
        }
        if (strokes.isEmpty()) return
        synchronized(strokesInternal) { strokesInternal.addAll(strokes) }
        generation++
    }

    /**
     * Validate-on-read. Call before *every* use of the session.
     *
     * @param isComposingWord whether the editor still has a composing word
     * @param expectedSelStart the connection's current expected selection start
     * @return true if the session is still valid; false if it was reset (caller should treat the
     *         next input as starting a fresh word)
     */
    fun validateOrReset(
        isComposingWord: Boolean,
        typedWord: String,
        expectedSelStart: Int
    ): Boolean {
        if (!isOpen) return false

        // Fail-safe against a leak we haven't identified. Checked first and unconditionally.
        if (strokesInternal.size > MAX_STROKES) {
            Log.w(TAG, "stroke count ${strokesInternal.size} exceeds MAX_STROKES=$MAX_STROKES; " +
                    "this indicates leaked session state. Resetting to fail safe.")
            reset("stroke cap exceeded")
            return false
        }

        // The editor-state invariants below only hold once this session has actually written a
        // composing region. There is a legitimate window - between absorbing the first stroke and
        // the decode result being written back - where strokes exist but the editor is not
        // composing anything yet. Enforcing the invariants there would wipe the stroke we just
        // absorbed, which is precisely the "second swipe replaces the first word" bug.
        if (!hasComposed) return true

        // Invariant 1: the editor is no longer composing, so whatever we accumulated belongs to a
        // word that has already been committed, reverted, or torn down.
        if (!isComposingWord) {
            reset("editor is no longer composing")
            return false
        }

        // Invariant 2: the composing word is not the text we last wrote, so something replaced it
        // (recorrection, suggestion pick, external edit).
        if (typedWord != lastComposedText) {
            reset("composing word changed: expected '$lastComposedText', got '$typedWord'")
            return false
        }

        // Invariant 3: the cursor is not where our last write left it.
        if (expectedSelStart != anchorSelStart) {
            reset("cursor moved: expected $anchorSelStart, got $expectedSelStart")
            return false
        }

        return true
    }

    /**
     * Records where the cursor ended up after writing [text] to the composing region, so
     * [validateOrReset] can detect later movement.
     */
    fun noteComposingWrite(text: String, expectedSelStart: Int) {
        lastComposedText = text
        anchorSelStart = expectedSelStart
    }

    // ------------------------------------------------------------------ accumulation

    /** Numbers two-thumb gestures for [Stroke.gesture]. Never reset, so ids never repeat. */
    private var nextGesture = 0

    fun addStroke(stroke: Stroke): Boolean {
        if (stroke.isEmpty) return false
        if (strokesInternal.size >= MAX_STROKES) {
            Log.w(TAG, "refusing stroke; at MAX_STROKES=$MAX_STROKES")
            return false
        }
        synchronized(strokesInternal) { strokesInternal.add(stroke) }
        return true
    }

    /**
     * @param x,y the tap in normalized layout space, for the decoder
     * @param viewX,viewY the same tap in keyboard view pixels, for drawing. Pass a negative value
     *   when the touch position is unknown, which happens for a key with no proximity correction.
     */
    @JvmOverloads
    fun addTap(
        codePoint: Int, x: Float, y: Float, t: Float, hand: Hand = Hand.LEFT,
        viewX: Float = -1f, viewY: Float = -1f, downT: Float = Float.NaN
    ): Boolean {
        val hasView = viewX >= 0f && viewY >= 0f
        return addStroke(
            Stroke(
                Kind.TAP, hand,
                floatArrayOf(x), floatArrayOf(y), floatArrayOf(t),
                codePoint,
                if (hasView) floatArrayOf(viewX) else EMPTY_POINTS,
                if (hasView) floatArrayOf(viewY) else EMPTY_POINTS,
                downT
            )
        )
    }

    /**
     * Deep-copies the gesture segments of a completed batch into the session.
     *
     * Deep copy is mandatory: [InputPointers.set] only copies segment *references*
     * (`InputPointers.java:104-105`) and the live `sAggregatedPointers` segments keep being
     * mutated on the UI thread, while `InputPointers` is explicitly not thread-safe.
     *
     * @param batchOriginMs absolute time corresponding to t=0 of these segments, used to re-base
     *        onto a single session timeline. Each batch has its own origin
     *        (`BatchInputArbiter.sGestureFirstDownTime`), so raw segment times are not comparable
     *        across batches.
     * @param sessionOriginMs absolute time of this session's t=0.
     * @param letterAt the letter key code at a normalized point, or 0. With [keyWidth], it turns a
     *        finger that barely moved during another finger's gesture into a tap. Null keeps every
     *        segment a swipe.
     * @param keyWidth letter key width in normalized space
     */
    @JvmOverloads
    fun addSwipeSegments(
        segments: List<InputPointers.GestureSegment>,
        batchOriginMs: Long,
        sessionOriginMs: Long,
        normalizeX: (Float) -> Float,
        normalizeY: (Float) -> Float,
        letterAt: ((Float, Float) -> Int)? = null,
        keyWidth: Float = 0f
    ): Int {
        val shift = (batchOriginMs - sessionOriginMs).toFloat()
        var added = 0
        // Two or more fingers in one gesture were down at the same time: one word (user's
        // recordings, 2026-11-14: 408 of 410 such gestures overlapped, and all were one word).
        val fingers = segments.count { it.x.length > 0 }
        val gesture = if (fingers >= 2) nextGesture++ else -1
        for (seg in segments) {
            val n = seg.x.length
            if (n <= 0) continue

            val xs = FloatArray(n)
            val ys = FloatArray(n)
            val ts = FloatArray(n)
            // The same points twice: normalized for the decoder, and as they arrived for drawing.
            // Taken here so both come from one segment at one moment.
            val viewXs = FloatArray(n)
            val viewYs = FloatArray(n)
            val rawX = seg.x.primitiveArray
            val rawY = seg.y.primitiveArray
            val rawT = seg.t.primitiveArray
            for (i in 0 until n) {
                viewXs[i] = rawX[i].toFloat()
                viewYs[i] = rawY[i].toFloat()
                xs[i] = normalizeX(viewXs[i])
                ys[i] = normalizeY(viewYs[i])
                ts[i] = rawT[i] + shift
            }

            val hand = if (seg.pointerId == 1) Hand.RIGHT else Hand.LEFT
            // A finger that barely moved while the other thumb swiped is a tap: Android folds it
            // into the gesture as a segment. Kept a swipe, it lost its letter, and the segmenter
            // read the tap on s in "its" as the word "as" ("it as", user's test, 2026-11-14).
            // Same cutoff as the soft time order (TapSwipeInputBuilder): half a key.
            if (fingers >= 2 && letterAt != null && keyWidth > 0f) {
                var length = 0f
                for (i in 1 until n) length += Math.hypot(
                    (xs[i] - xs[i - 1]).toDouble(), (ys[i] - ys[i - 1]).toDouble()).toFloat()
                val code = if (length < keyWidth * 0.5f) letterAt(xs.average().toFloat(), ys.average().toFloat()) else 0
                if (code > 0) {
                    val m = n / 2
                    if (addStroke(Stroke(Kind.TAP, hand, floatArrayOf(xs[m]), floatArrayOf(ys[m]),
                            floatArrayOf(ts[n - 1]), code, floatArrayOf(viewXs[m]), floatArrayOf(viewYs[m]),
                            ts[0], gesture))) added++
                    continue
                }
            }
            if (addStroke(Stroke(Kind.SWIPE, hand, xs, ys, ts, 0, viewXs, viewYs, gesture = gesture))) added++
        }
        return added
    }

    /**
     * Removes the most recent stroke. The caller must recompute the candidate afterwards and apply
     * it through the usual write path, which re-establishes the anchor.
     *
     * [generation] is bumped so a decode already in flight for the pre-pop evidence is rejected by
     * the guard in `onUpdateTailBatchInputCompleted` rather than applied against strokes that no
     * longer exist.
     *
     * The anchor and [lastComposedText] are deliberately left alone. Popping changes the
     * *evidence*, not the editor: the composing region still holds the pre-pop text, so the anchor
     * remains an accurate description of it until the replacement is written. Clearing them here
     * also cleared [hasComposed], which the apply path reads to decide whether it is continuing a
     * word or starting one - so the rewrite called `finishComposingText()` and appended the new
     * candidate after the old text instead of replacing it ("But" + "By").
     */
    fun popLastStroke(): Boolean {
        if (strokesInternal.isEmpty()) return false
        synchronized(strokesInternal) { strokesInternal.removeAt(strokesInternal.size - 1) }
        if (strokesInternal.isEmpty()) {
            reset("last stroke popped")
            return true
        }
        // Readings of the prefixes that are still here stay true, because removing the last stroke
        // does not change any shorter prefix. The one describing the stroke count that no longer
        // exists has to go.
        for (i in strokesInternal.size + 1 until readings.size) readings[i] = null
        generation++
        return true
    }

    // ------------------------------------------------------------------ decode input

    fun leftSegs(): Array<SwipeDecoder.SwipeSeg> =
        strokesInternal.filter { it.hand == Hand.LEFT }.map { it.toSeg() }.toTypedArray()

    fun rightSegs(): Array<SwipeDecoder.SwipeSeg> =
        strokesInternal.filter { it.hand == Hand.RIGHT }.map { it.toSeg() }.toTypedArray()

    /** Debug summary for the MemDebug panel. */
    fun describe(): String = buildString {
        appendLine("gen=$generation open=$isOpen hasSwipe=$hasSwipe hasComposed=$hasComposed strokes=${strokesInternal.size}")
        appendLine("anchorSelStart=$anchorSelStart lastComposed='$lastComposedText'")
        appendLine("literal='$literalText'")
        appendLine("mode=${latchedMode ?: "<undecided>"} taps=${tapTimesMs.size} medianGap=${medianTapGapMs()}ms")
        appendLine("resets=$resetCount lastReset=$lastResetReason")
        strokesInternal.forEachIndexed { i, s ->
            val label = if (s.kind == Kind.TAP && s.codePoint > 0)
                "TAP '${String(Character.toChars(s.codePoint))}'" else s.kind.name
            appendLine("  [$i] $label ${s.hand} pts=${s.x.size} t=${s.t.firstOrNull()?.toInt()}..${s.t.lastOrNull()?.toInt()}")
        }
    }
}

private const val DEBUG = true
