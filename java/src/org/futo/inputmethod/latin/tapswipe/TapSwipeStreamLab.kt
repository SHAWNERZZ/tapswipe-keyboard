package org.futo.inputmethod.latin.tapswipe

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Log
import org.futo.inputmethod.latin.SwipeDecoderDictionary
import org.futo.ml.inference.SwipeDecoder
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Stream lab, debug builds only. Runs [TapSwipeStreamSearch] with the real decoder on strokes from
 * a stream test recording, and writes what it read. Driven by `tools/typing-sim/stream_lab.py`:
 *
 * 1. The script writes `files/stream-lab/in.json` (made by `stream_read.py --lab`).
 * 2. With the keyboard open on any field, it sends the broadcast [ACTION].
 * 3. This writes `files/stream-lab/out.json`, then `done`.
 *
 * Defaults are the best settings over the user's two stream tests (2026-11-30): 234 of 246 words
 * (final attempts), about 160 ms per new group on the emulator. Each `tune` key turns one experiment on or off.
 *
 * Input: `{"tune": {...}, "attempts": [{"id", "text", "chunks": [{"punct", "strokes": [{"swipe",
 * "code", "right", "group", "down", "p": [[x, y, t], ...]}]}]}]}`. Points are keyboard view pixels,
 * times in milliseconds. A chunk is the strokes between two hard edges (space, comma, period,
 * question mark); its words are searched with the words before it as context.
 */
object TapSwipeStreamLab {
    private const val TAG = "TapSwipeStreamLab"
    const val ACTION = "org.futo.inputmethod.latin.tapswipe.STREAM_LAB"

    private class Stroke(val swipe: Boolean, val code: Int, val right: Boolean, val group: Int,
                         val seg: SwipeDecoder.SwipeSeg, val letter: Char, val downT: Float = Float.NaN)

    @JvmStatic
    fun register(context: Context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                Thread({ runSafely(c) }, "StreamLab").start()
            }
        }
        // Debug: press the Peck key without a toolbar, for the emulator tests.
        val peck = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                android.os.Handler(android.os.Looper.getMainLooper()).post { TapSwipePeckRequest.toggle() }
            }
        }
        val peckFilter = IntentFilter("org.futo.inputmethod.latin.tapswipe.PECK_TOGGLE")
        shellOnly(context, peck, peckFilter)
        val win = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                TapSwipeSpaceless.wordWindow = intent.getIntExtra("n", 5)
            }
        }
        val winFilter = IntentFilter("org.futo.inputmethod.latin.tapswipe.SET_WINDOW")
        shellOnly(context, win, winFilter)
        // Debug: change scorer settings on the running keyboard, for replay comparisons.
        val sc = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (intent.hasExtra("edge")) TapSwipeStreamScorer.EDGE_COST = intent.getFloatExtra("edge", 0f)
                if (intent.hasExtra("edgeEnd")) TapSwipeStreamScorer.EDGE_END = intent.getBooleanExtra("edgeEnd", true)
                if (intent.hasExtra("apartMax")) TapSwipeStreamScorer.APART_MAX_STROKES = intent.getIntExtra("apartMax", 2)
                if (intent.hasExtra("double")) TapSwipeStreamScorer.DOUBLE_BONUS = intent.getFloatExtra("double", 3f)
                if (intent.hasExtra("wordCost")) TapSwipeStreamSearch.WORD_COST = intent.getFloatExtra("wordCost", 12f)
                if (intent.hasExtra("doubleApart")) TapSwipeStreamScorer.DOUBLE_APART = intent.getBooleanExtra("doubleApart", false)
                if (intent.hasExtra("proper")) TapSwipeStreamScorer.PROPER_COST = intent.getFloatExtra("proper", 3f)
                if (intent.hasExtra("swipeEnd")) TapSwipeStreamScorer.SWIPE_END_COST = intent.getFloatExtra("swipeEnd", 0f)
                if (intent.hasExtra("lmWeight")) TapSwipeStreamScorer.LM_WEIGHT = intent.getFloatExtra("lmWeight", 1.5f)
                if (intent.hasExtra("gapWeight")) TapSwipeStreamScorer.GAP_WEIGHT = intent.getFloatExtra("gapWeight", 2f)
                if (intent.hasExtra("gapCurve")) TapSwipeStreamScorer.GAP_CURVE = intent.getIntExtra("gapCurve", 0)
                if (intent.hasExtra("compound")) TapSwipeStreamScorer.COMPOUND_BONUS = intent.getFloatExtra("compound", 0f)
                if (intent.hasExtra("compoundUsually")) TapSwipeStreamScorer.COMPOUND_BONUS_USUALLY = intent.getFloatExtra("compoundUsually", 0f)
                if (intent.hasExtra("gapWeightJoin")) TapSwipeStreamScorer.GAP_WEIGHT_JOIN = intent.getFloatExtra("gapWeightJoin", 0f)
                Log.d(TAG, "scorer: edge ${TapSwipeStreamScorer.EDGE_COST} apartMax ${TapSwipeStreamScorer.APART_MAX_STROKES} " +
                    "double ${TapSwipeStreamScorer.DOUBLE_BONUS} wordCost ${TapSwipeStreamSearch.WORD_COST}")
            }
        }
        val scFilter = IntentFilter("org.futo.inputmethod.latin.tapswipe.SET_SCORER")
        shellOnly(context, sc, scFilter)
        val filter = IntentFilter(ACTION)
        shellOnly(context, receiver, filter)
        val log = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                TapSwipeDebug.logText = intent.getBooleanExtra("on", true)
            }
        }
        shellOnly(context, log, IntentFilter("org.futo.inputmethod.latin.tapswipe.SET_LOG"))
    }

    /**
     * Registers a lab receiver that only the adb shell can reach: the sender needs
     * [TapSwipeDebug.SENDER_PERMISSION]. Exported, as the shell is another process.
     */
    private fun shellOnly(context: Context, r: BroadcastReceiver, f: IntentFilter) {
        if (Build.VERSION.SDK_INT >= 33)
            context.registerReceiver(r, f, TapSwipeDebug.SENDER_PERMISSION, null, Context.RECEIVER_EXPORTED)
        else context.registerReceiver(r, f, TapSwipeDebug.SENDER_PERMISSION, null)
    }

    private fun runSafely(c: Context) {
        val dir = File(c.filesDir, "stream-lab")
        File(dir, "done").delete()
        try {
            val out = run(JSONObject(File(dir, "in.json").readText()))
            File(dir, "out.json").writeText(out.toString())
        } catch (t: Throwable) {
            TapSwipeWordVotes.lab = null
            Log.e(TAG, "stream lab failed", t)
            File(dir, "out.json").writeText(JSONObject().put("error", t.toString()).toString())
        }
        File(dir, "done").writeText("1")
    }

    /** The search's settings as the keyboard ships them, taken before any run changes them. */
    private class SearchDefaults(val wordCost: Float, val skipTapCost: Float, val beam: Int, val maxUnits: Int,
                                 val contextWords: Int, val contexts: Int, val stick: Float, val stickLast: Float,
                                 val shortRun: Int, val contextsShort: Int)
    private val SEARCH_DEFAULTS = TapSwipeStreamSearch.let {
        SearchDefaults(it.WORD_COST, it.SKIP_TAP_COST, it.BEAM, it.MAX_UNITS, it.CONTEXT_WORDS, it.CONTEXTS_PER_UNIT,
            it.STICK, it.STICK_LAST, it.SHORT_RUN, it.CONTEXTS_SHORT)
    }

    private fun run(input: JSONObject): JSONObject {
        val dict = SwipeDecoderDictionary.latest?.get() ?: error("no swipe decoder yet: open the keyboard first")
        val norm = SwipeDecoderDictionary.currentNormalizers() ?: error("no keyboard layout yet")
        // Every run starts from the defaults: a setting left out of one run must not keep the
        // value an earlier run gave it.
        val t = input.optJSONObject("tune") ?: JSONObject()
        TapSwipeStreamSearch.WORD_COST = t.optDouble("wordCost", SEARCH_DEFAULTS.wordCost.toDouble()).toFloat()
        TapSwipeStreamSearch.SKIP_TAP_COST = t.optDouble("skipTapCost", SEARCH_DEFAULTS.skipTapCost.toDouble()).toFloat()
        TapSwipeStreamSearch.BEAM = t.optInt("beam", SEARCH_DEFAULTS.beam)
        TapSwipeStreamSearch.MAX_UNITS = t.optInt("maxUnits", SEARCH_DEFAULTS.maxUnits)
        TapSwipeStreamSearch.CONTEXT_WORDS = t.optInt("contextWords", SEARCH_DEFAULTS.contextWords)
        TapSwipeStreamSearch.CONTEXTS_PER_UNIT = t.optInt("contexts", SEARCH_DEFAULTS.contexts)
        TapSwipeStreamSearch.SHORT_RUN = t.optInt("shortRun", SEARCH_DEFAULTS.shortRun)
        TapSwipeStreamSearch.CONTEXTS_SHORT = t.optInt("contextsShort", SEARCH_DEFAULTS.contextsShort)
        TapSwipeStreamSearch.STICK = t.optDouble("stick", SEARCH_DEFAULTS.stick.toDouble()).toFloat()
        TapSwipeStreamSearch.STICK_LAST = t.optDouble("stickLast", SEARCH_DEFAULTS.stickLast.toDouble()).toFloat()
        val tune = input.optJSONObject("tune") ?: JSONObject()
        // Experiments. joinStreams: each thumb's strokes in a run become one continuous path, taps
        // included. lmWeight: the language part of the score, times this. exactTaps: also read a
        // run of taps as exactly its letters.
        val joinStreams = tune.optBoolean("joinStreams", true)
        // Also decode runs that hold taps with the strokes kept apart, and keep both candidate lists.
        val bothWays = tune.optBoolean("bothWays", false)
        val lmWeight = tune.optDouble("lmWeight", 1.5).toFloat()
        val exactTaps = tune.optBoolean("exactTaps", true)
        // A capitalized word that is not "I" is a name: rarely meant in the middle of typing.
        val properCost = tune.optDouble("properCost", 0.0).toFloat()
        // Two-thumb runs: ask for more candidates and re-rank them by the order the thumbs hit the
        // letters, as the keyboard's main decode does (TapSwipeTimingOrder).
        val timing = tune.optBoolean("timing", false)
        // Keep the words of earlier sentences as context, as in real typing.
        val carryContext = tune.optBoolean("carryContext", true)
        // A run of taps types one letter per tap. The decoder reads a lone tap on s as "as".
        val tapLetters = tune.optBoolean("tapLetters", true)
        // Words the language model does not know ("ting", "stoat") cost this much.
        val oovCost = tune.optDouble("oovCost", 4.0).toFloat()
        // A double letter typed as two taps on one key: the decoder learned from swipes, which pass
        // a double letter once. It sees one tap; the word list supplies the second letter.
        val dedupeTaps = tune.optBoolean("dedupeTaps", false)
        // A word the language model does not expect after the words before it (not in its top
        // predictions) costs this much. Strings like "a i ring in" fail word after word.
        val unexpectedCost = tune.optDouble("unexpectedCost", 0.0).toFloat()
        // Joined into one path, taps lose that each one meant exactly its key: s, i, t read as a
        // swipe through d, f, g, h, u ("during" for "sitting"). Each tap must match a letter of the
        // word, in time order (its key or a key next to it); a tap the word skips costs this much.
        val tapMissCost = tune.optDouble("tapMissCost", 8.0).toFloat()
        val tapTopK = tune.optInt("tapTopK", 8)
        // Two strokes in a row on one key (tap tap, tap then a swipe from that key, a swipe ending
        // on it then a tap) are a double letter, as the user types "apples", "smaller", "seemed".
        // Such runs are also decoded with the strokes apart, and words without that double letter
        // cost this much.
        val doubleCost = tune.optDouble("doubleCost", 0.0).toFloat()
        // Two neighbouring pieces that join into a known word ("split" + "ting") also offer the
        // joined word: the pieces' shape, the joined word's language score.
        val compounds = tune.optBoolean("compounds", false)
        // Score with the keyboard's own TapSwipeStreamScorer instead of the experiments below.
        val useScorer = tune.optBoolean("useScorer", false)
        // Live replay with this many open words (the keyboard's wordWindow); -1: one search per chunk.
        val liveWindow = tune.optInt("live", -1)
        if (useScorer) {
            TapSwipeStreamScorer.SWIPE_END_COST = tune.optDouble("swipeEndCost", 0.0).toFloat()
            TapSwipeStreamScorer.PROPER_COST = tune.optDouble("properCostScorer", 3.0).toFloat()
            TapSwipeStreamScorer.SIDE_STREAMS = tune.optInt("sideStreams", 6)
            TapSwipeStreamScorer.PROFILE = tune.optBoolean("profile", false)
            dict.labBeam = tune.optInt("decoderBeam", SwipeDecoderDictionary.BeamValues.highBeam)
            TapSwipeStreamScorer.BEAM_MAIN = tune.optInt("beamMain", 300)
            TapSwipeStreamScorer.BEAM_EXTRA = tune.optInt("beamExtra", 150)
            TapSwipeStreamScorer.BEAM_LONG = tune.optInt("beamLong", 32)
            TapSwipeStreamScorer.LONG_RUN = tune.optInt("longRun", 4)
            TapSwipeStreamScorer.MAX_INNER_GAP_MS = tune.optDouble("maxInnerGap", 1200.0).toFloat()
            TapSwipeStreamScorer.SIDE_ONLY_COST = tune.optDouble("sideOnlyCost", 4.0).toFloat()
            TapSwipeStreamScorer.UNKNOWN_WORD_COST = tune.optDouble("unknownCost", 4.0).toFloat()
            TapSwipeStreamScorer.TAP_MISS_COST = tune.optDouble("tapMissCost", 8.0).toFloat()
            TapSwipeStreamScorer.TAP_RUNS_APART = tune.optInt("tapRunsApart", 2)
            TapSwipeStreamScorer.DOUBLE_BONUS = tune.optDouble("doubleBonus", 3.0).toFloat()
            TapSwipeStreamScorer.APART_MAX_STROKES = tune.optInt("apartMax", 2)
            TapSwipeStreamScorer.APART_NEEDS_SWIPE = tune.optBoolean("apartNeedsSwipe", false)
            TapSwipeStreamScorer.EDGE_COST = tune.optDouble("edgeCost", 3.0).toFloat()
            TapSwipeStreamScorer.EDGE_END = tune.optBoolean("edgeEnd", true)
            TapSwipeStreamScorer.TIMING_WEIGHT = tune.optDouble("timingWeight", 0.0).toFloat()
            TapSwipeStreamScorer.TIMING_CAP = tune.optDouble("timingCap", 1000.0).toFloat()
            TapSwipeStreamScorer.GAP_WEIGHT = tune.optDouble("gapWeight", 2.0).toFloat()
            TapSwipeStreamScorer.GAP_CURVE = tune.optInt("gapCurve", 1)
            TapSwipeStreamScorer.GAP_WEIGHT_JOIN = tune.optDouble("gapWeightJoin", 3.0).toFloat()
            TapSwipeStreamScorer.COMPOUND_BONUS = tune.optDouble("compoundBonus", 16.0).toFloat()
            TapSwipeStreamScorer.COMPOUND_BONUS_USUALLY = tune.optDouble("compoundBonusUsually", 8.0).toFloat()
            TapSwipeStreamScorer.TAP_DOWN_GAPS = tune.optBoolean("tapDownGaps", true)
            TapSwipeStreamScorer.OOV_LM_FLOOR = tune.optDouble("oovLmFloor", -100.0).toFloat()
            TapSwipeStreamScorer.DOUBLE_APART = tune.optBoolean("doubleApart", false)
            TapSwipeStreamScorer.APOSTROPHE_COST = tune.optDouble("apostropheCost", 14.0).toFloat()
        }
        // The emulator's learned history is from simulator runs, not the user: off in the lab.
        val personal = TapSwipePersonal.source
        if (!tune.optBoolean("personal", false)) TapSwipePersonal.source = null
        // Presses of More and Less in the word menu, as word: steps. No history goes with them.
        TapSwipeWordVotes.lab = tune.optJSONObject("votes")?.let { v -> v.keys().asSequence().associateWith { v.getInt(it) } } ?: emptyMap()
        if (TapSwipeWordVotes.lab!!.isNotEmpty() && TapSwipePersonal.source == null)
            TapSwipePersonal.source = object : TapSwipePersonal.Source {
                override fun wordCount(word: String) = 0
                override fun pairCount(prev: String, word: String) = 0
            }
        TapSwipePersonal.PAIR_WEIGHT = tune.optDouble("pairWeight", 3.0).toFloat()
        SwipeDecoderDictionary.SCORING_LEARNED = tune.optBoolean("scoringLearned", true)

        val known = if (oovCost > 0f || compounds) vocabulary(dict.context) else emptySet()
        fun isKnown(w: String) = w.lowercase() in known
        val geometry = SwipeDecoderDictionary.timingGeometry()
        val carried = ArrayList<String>()
        val probe = SwipeDecoder.SwipeSeg(floatArrayOf(0.1f, 0.5f), floatArrayOf(0.3f, 0.3f), floatArrayOf(0f, 100f))
        if (dict.labRecognize(arrayOf(probe), emptyArray(), emptyList()).isNullOrEmpty()) {
            error("NOT_READY: the decoder has no word lists yet; swipe once on the keyboard and retry")
        }
        val scoring = dict.labScoring()
        // The decoder's score is about shape + A * language + B * letters. Its Scoring fields do not
        // give A and B on that scale (alpha read 0), so they are set here and checked by a fit over
        // every candidate the run sees.
        val tapLm = tune.optDouble("tapLm", 0.82).toFloat()
        val tapLen = tune.optDouble("tapLen", 3.5).toFloat()
        val fit = DoubleArray(5) // sums of lm*lm, lm*len, len*len, lm*y, len*y, with y = score - ctc
        /** Shape and language parts of each candidate, for the diagnosis. */
        val parts = HashMap<String, String>()
        fun joined(segs: List<SwipeDecoder.SwipeSeg>): List<SwipeDecoder.SwipeSeg> =
            if (!joinStreams || segs.size < 2) segs else listOf(SwipeDecoder.SwipeSeg(
                segs.flatMap { it.x.toList() }.toFloatArray(),
                segs.flatMap { it.y.toList() }.toFloatArray(),
                segs.flatMap { it.t.toList() }.toFloatArray()))
        val half = SwipeDecoderDictionary.normalizedKeyHalfExtent() ?: floatArrayOf(0.05f, 0.05f)
        val attempts = input.getJSONArray("attempts")
        val outAttempts = JSONArray()
        for (a in 0 until attempts.length()) {
            val att = attempts.getJSONObject(a)
            val chunks = att.getJSONArray("chunks")
            val context = if (carryContext) carried else ArrayList()
            // Words typed before the attempt, for a test of one word mid-sentence.
            if (att.has("context")) { context.clear(); context.addAll(att.getString("context").split(" ").filter { it.isNotEmpty() }) }
            val outChunks = JSONArray()
            for (c in 0 until chunks.length()) {
                val ch = chunks.getJSONObject(c)
                val strokes = parse(ch.getJSONArray("strokes"), norm)
                if (strokes.isEmpty()) {
                    outChunks.put(JSONObject().put("punct", ch.optString("punct")).put("words", JSONArray()))
                    continue
                }
                // Groups: consecutive strokes of one overlap group.
                val bounds = ArrayList<Int>().apply { add(0) }
                for (i in 1 until strokes.size) if (strokes[i].group != strokes[i - 1].group) bounds.add(i)
                bounds.add(strokes.size)
                val groups = (0 until bounds.size - 1).map { g ->
                    val s = strokes.subList(bounds[g], bounds[g + 1])
                    TapSwipeStreamSearch.Group(s.size == 1 && !s[0].swipe)
                }
                var calls = 0
                var decodeMs = 0.0
                val cache = HashMap<String, List<Pair<String, Float>>>()
                /** Each candidate's score without its language part. */
                val shapes = HashMap<String, Float>()
                val predictions = HashMap<List<String>, List<SwipeDecoder.Result>>()
                val scorer = object : TapSwipeStreamSearch.Scorer {
                    override fun words(from: Int, to: Int, context: List<String>): List<Pair<String, Float>> =
                        cache.getOrPut("$from:$to:${context.joinToString(" ")}") {
                            val started = System.nanoTime()
                            val part = strokes.subList(bounds[from], bounds[to])
                            val out = ArrayList<Pair<String, Float>>()
                            fun stream(r: Boolean): MutableList<SwipeDecoder.SwipeSeg> {
                                val out2 = ArrayList<SwipeDecoder.SwipeSeg>()
                                var prev: Stroke? = null
                                for (st in part) {
                                    if (st.right != r) continue
                                    val p = prev
                                    prev = st
                                    if (dedupeTaps && p != null && !p.swipe && !st.swipe && p.code == st.code) continue
                                    out2.add(st.seg)
                                }
                                return out2
                            }
                            val left = stream(false)
                            val right = stream(true)
                            if (left.isEmpty()) { left.addAll(right); right.clear() }
                            calls++
                            val twoThumbs = timing && right.isNotEmpty()
                            val hasTap = part.any { !it.swipe }
                            val doubles = HashSet<Char>()
                            if (doubleCost > 0f) {
                                fun startKey(st: Stroke) = if (!st.swipe) st.letter else
                                    SwipeDecoderDictionary.nearestLetter(st.seg.x.first(), st.seg.y.first()).let { c -> if (c > 0) Character.toLowerCase(c.toChar()) else '?' }
                                fun endKey(st: Stroke) = if (!st.swipe) st.letter else
                                    SwipeDecoderDictionary.nearestLetter(st.seg.x.last(), st.seg.y.last()).let { c -> if (c > 0) Character.toLowerCase(c.toChar()) else '?' }
                                val byTime = part.sortedBy { it.seg.t.first() }
                                for (q in 1 until byTime.size) {
                                    val a1 = byTime[q - 1]; val b1 = byTime[q]
                                    if (a1.swipe && b1.swipe) continue
                                    val k = endKey(a1)
                                    if (k != '?' && k == startKey(b1)) doubles.add(k)
                                }
                            }
                            val raw0 = dict.labRecognize(joined(left).toTypedArray(), joined(right).toTypedArray(),
                                context, if (twoThumbs) 8 else if (hasTap) tapTopK else 4)
                            val tapSets = if (tapMissCost > 0f && hasTap) part.filter { !it.swipe }
                                .map { SwipeDecoderDictionary.nearLetters(it.seg.x[0], it.seg.y[0]) + it.letter } else emptyList()
                            fun skippedTaps(word: String): Int {
                                // Greedy: each tap, in time order, takes the next letter of the word that
                                // it could have typed. A tap with no such letter left is skipped.
                                var at = 0
                                var skipped = 0
                                val w = word.lowercase()
                                for (set in tapSets) {
                                    var k = at
                                    while (k < w.length && w[k] !in set) k++
                                    if (k < w.length) at = k + 1 else skipped++
                                }
                                return skipped
                            }
                            val rawD = if (doubles.isNotEmpty() && joinStreams) {
                                calls++
                                val apart = dict.labRecognize(left.toTypedArray(), right.toTypedArray(), context, 8)
                                (raw0.orEmpty() + apart.orEmpty()).sortedByDescending { it.score }.distinctBy { it.word }
                            } else raw0
                            val raw = if (bothWays && joinStreams && (left.size > 1 || right.size > 1) && part.any { !it.swipe }) {
                                calls++
                                val apart = dict.labRecognize(left.toTypedArray(), right.toTypedArray(), context, if (twoThumbs) 8 else 4)
                                (raw0.orEmpty() + apart.orEmpty()).sortedByDescending { it.score }.distinctBy { it.word }
                            } else rawD
                            val timingPenalty = if (twoThumbs && raw != null && raw.size > 1) {
                                val tm = part.map { st ->
                                    val sx = st.seg.x; val sy = st.seg.y; val stt = st.seg.t
                                    if (!st.swipe) TapSwipeTimingOrder.Timing(true, st.code, st.right, stt[0], stt[0])
                                    else TapSwipeTimingOrder.Timing(false, 0, st.right, stt.first(), stt.last(),
                                        startKeys = SwipeDecoderDictionary.nearLetters(sx.first(), sy.first()),
                                        endKeys = SwipeDecoderDictionary.nearLetters(sx.last(), sy.last()),
                                        xs = sx, ys = sy, ts = stt)
                                }
                                TapSwipeTimingOrder.rerank(raw.map { it.word }, raw.map { it.score }, tm, geometry).second
                            } else null
                            val tapsOnly = part.none { it.swipe }
                            raw?.forEachIndexed { ri, it ->
                                if (tapLetters && tapsOnly && it.word.count { ch -> ch != '\'' } != part.size) return@forEachIndexed
                                    val y = (it.score - it.ctcScore).toDouble(); val l = it.lmScore.toDouble()
                                    val n = it.word.length.toDouble()
                                    fit[0] += l * l; fit[1] += l * n; fit[2] += n * n; fit[3] += l * y; fit[4] += n * y
                                    val proper = it.word.firstOrNull()?.isUpperCase() == true && it.word != "I"
                                    val shape = it.score - tapLm * it.lmScore - (timingPenalty?.getOrNull(ri) ?: 0f) -
                                        (if (proper) properCost else 0f) - (if (oovCost > 0f && !isKnown(it.word)) oovCost else 0f)
                                    val unexpected = unexpectedCost > 0f && context.isNotEmpty() &&
                                        predictions.getOrPut(context) { dict.labPredict(context) }
                                            .none { p -> p.word.equals(it.word, ignoreCase = true) }
                                    val sc = shape + tapLm * lmWeight * it.lmScore - (if (unexpected) unexpectedCost else 0f) -
                                        tapMissCost * skippedTaps(it.word) -
                                        doubleCost * doubles.count { d -> !it.word.lowercase().contains("$d$d") }
                                    shapes["$from:$to:${context.joinToString(" ")}:${it.word}"] = shape
                                    out.add(it.word to sc)
                                    parts["$from:$to:${context.joinToString(" ")}:${it.word}"] =
                                        "ctc %.1f lm %.1f".format(it.ctcScore, it.lmScore)
                                }
                            if (exactTaps && part.none { it.swipe }) {
                                // Taps typed exactly: the language model's view of the word, as the
                                // segmenter scores a tapped word, less what off-centre taps cost.
                                val w = part.map { it.letter }.joinToString("")
                                val list = predictions.getOrPut(context) { dict.labPredict(context) }
                                val hit = list.firstOrNull { it.word.equals(w, ignoreCase = true) }
                                // predictNext puts the language score in `score`; its lmScore is 0.
                                val lm = hit?.score ?: if (w in TapSwipeShortWords.COMMON_SHORT_WORDS ||
                                    w in TapSwipeShortWords.ONE_LETTER_WORDS) (list.minOfOrNull { it.score } ?: 0f) - 1f else null
                                if (lm != null) {
                                    var miss = 0f
                                    for (s in part) {
                                        val k = SwipeDecoderDictionary.normalizedKeyPosition(s.code) ?: continue
                                        val dx = (s.seg.x[0] - k[0]) / (half[0] * 2f)
                                        val dy = (s.seg.y[0] - k[1]) / (half[1] * 2f)
                                        miss += 4f * (dx * dx + dy * dy)
                                    }
                                    out.add(w to tapLm * lmWeight * lm + tapLen * w.length - miss)
                                    shapes["$from:$to:${context.joinToString(" ")}:$w"] = tapLen * w.length - miss
                                    parts["$from:$to:${context.joinToString(" ")}:$w"] =
                                        "exact, lm %.1f%s miss %.1f [p: s %.1f c %.1f l %.1f]".format(lm,
                                            if (hit == null) " (not predicted)" else "", miss,
                                            hit?.score ?: 0f, hit?.ctcScore ?: 0f, hit?.lmScore ?: 0f)
                                }
                            }
                            decodeMs += (System.nanoTime() - started) / 1e6
                            if (compounds && to - from >= 2) {
                                val ck = context.joinToString(" ")
                                for (m in from + 1 until to) {
                                    val lw = words(from, m, context).firstOrNull()?.first ?: continue
                                    val ctxR = (context + lw).takeLast(TapSwipeStreamSearch.CONTEXT_WORDS)
                                    val rw = words(m, to, ctxR).firstOrNull()?.first ?: continue
                                    val joinedWord = (lw + rw).lowercase()
                                    if (!isKnown(joinedWord) || out.any { it.first.equals(joinedWord, true) }) continue
                                    val shL = shapes["$from:$m:$ck:$lw"] ?: continue
                                    val shR = shapes["$m:$to:${ctxR.joinToString(" ")}:$rw"] ?: continue
                                    val list = predictions.getOrPut(context) { dict.labPredict(context) }
                                    val lm = list.firstOrNull { it.word.equals(joinedWord, true) }?.score
                                        ?: ((list.minOfOrNull { it.score } ?: 0f) - 1f)
                                    shapes["$from:$to:$ck:$joinedWord"] = shL + shR
                                    out.add(joinedWord to shL + shR + tapLm * lmWeight * lm)
                                    parts["$from:$to:$ck:$joinedWord"] = "compound $lw+$rw, lm %.1f".format(lm)
                                }
                            }
                            out.sortedByDescending { it.second }.distinctBy { it.first.lowercase() }
                        }
                }
                val prod = if (useScorer) TapSwipeStreamScorer(dict).also { sc ->
                    for (g in 0 until bounds.size - 1) sc.addGroup(strokes.subList(bounds[g], bounds[g + 1])
                        .map { TapSwipeStreamScorer.Stroke(it.swipe, it.code, it.right, it.group, it.seg, it.downT) })
                } else null
                val perUnit = JSONArray()
                var lastMark = System.nanoTime()
                val best = TapSwipeStreamSearch.search(groups, context.takeLast(3), prod ?: scorer) { j, kept ->
                    val now = System.nanoTime()
                    perUnit.put(JSONObject()
                        .put("unit", j)
                        .put("ms", (now - lastMark) / 1e6)
                        .put("best", kept.firstOrNull()?.text ?: ""))
                    lastMark = now
                }
                var top = best.firstOrNull()
                // Live replay: the keyboard's own loop, one group at a time, so what the user saw
                // after each group is on record, and the final words are the keyboard's.
                val live = JSONArray()
                if (useScorer && liveWindow >= 0) {
                    val lr = liveReplay(dict, (0 until bounds.size - 1).map { g -> strokes.subList(bounds[g], bounds[g + 1])
                        .map { TapSwipeStreamScorer.Stroke(it.swipe, it.code, it.right, it.group, it.seg, it.downT) } },
                        context.takeLast(3), liveWindow, live)
                    if (lr != null) top = lr
                }
                // Diagnosis: for neighbouring words of the best reading, what the joined strokes
                // decode to, against the split's own piece scores.
                val joins = JSONArray()
                if (top != null) {
                    val ctx0 = context.takeLast(3)
                    fun ctxAt(k: Int) = (ctx0 + top.words.take(k).filter { it.isNotEmpty() })
                        .takeLast(TapSwipeStreamSearch.CONTEXT_WORDS)
                    fun pieceScore(k: Int): Float {
                        val w = top.words[k]
                        if (w.isEmpty()) return -TapSwipeStreamSearch.SKIP_TAP_COST
                        val sp = top.spans[k]
                        return scorer.words(sp[0], sp[1], ctxAt(k)).firstOrNull { it.first == w }?.second ?: Float.NaN
                    }
                    for (k in 0 until top.words.size - 1) for (m in 2..3) {
                        if (k + m > top.words.size) continue
                        val from = top.spans[k][0]; val to = top.spans[k + m - 1][1]
                        if (to - from > TapSwipeStreamSearch.MAX_UNITS) continue
                        val split = (k until k + m).sumOf { pieceScore(it).toDouble() } -
                            TapSwipeStreamSearch.WORD_COST * (m - 1)
                        val joinedTop = scorer.words(from, to, ctxAt(k)).take(3)
                        val pieceParts = (k until k + m).map { q ->
                            val sp = top.spans[q]
                            "${top.words[q]}: " + (parts["${sp[0]}:${sp[1]}:${ctxAt(q).joinToString(" ")}:${top.words[q]}"] ?: "?")
                        }
                        val joinParts = joinedTop.firstOrNull()?.let {
                            parts["$from:$to:${ctxAt(k).joinToString(" ")}:${it.first}"] } ?: ""
                        joins.put(JSONObject()
                            .put("pieces", JSONArray(pieceParts))
                            .put("joinedParts", joinParts)
                            .put("split", top.words.subList(k, k + m).joinToString(" ") { it.ifEmpty { "_" } })
                            .put("splitScore", if (split.isNaN()) -999.0 else split)
                            .put("joined", JSONArray(joinedTop.map { "${it.first} ${"%.1f".format(it.second)}" })))
                    }
                }
                // Diagnosis: each word of the best reading, its candidates and their time-order
                // inversion across the two fingers.
                val detail = JSONArray()
                if (top != null && prod != null && tune.optBoolean("detail", false)) {
                    val ctx0 = context.takeLast(3)
                    for (k in top.words.indices) {
                        val w = top.words[k]; if (w.isEmpty()) continue
                        val sp = top.spans[k]
                        val ctx = (ctx0 + top.words.take(k).filter { it.isNotEmpty() }).takeLast(TapSwipeStreamSearch.CONTEXT_WORDS)
                        val cands = prod.words(sp[0], sp[1], ctx).take(8)
                        val inv = prod.inversions(sp[0], sp[1], cands.map { it.first })
                        detail.put(JSONObject().put("word", w).put("from", sp[0]).put("to", sp[1])
                            .put("two", prod.twoFingers(sp[0], sp[1]))
                            .put("cands", JSONArray(cands.indices.map { i ->
                                JSONArray(listOf(cands[i].first, cands[i].second.toDouble(), inv[i]?.toDouble() ?: -1.0)) })))
                    }
                }
                top?.words?.filter { it.isNotEmpty() }?.let { context.addAll(it) }
                outChunks.put(JSONObject()
                    .put("punct", ch.optString("punct"))
                    .put("units", groups.size)
                    .put("words", JSONArray(top?.words ?: emptyList<String>()))
                    .put("spans", JSONArray(top?.spans?.map { JSONArray(listOf(it[0], it[1])) } ?: emptyList<JSONArray>()))
                    .put("alternatives", JSONArray(best.drop(1).take(3).map { "${it.text} (${"%.1f".format(it.score - top!!.score)})" }))
                    .put("joins", joins)
                    .put("detail", detail)
                    .put("profile", JSONObject().also { o -> prod?.profile?.forEach { (k, v) -> o.put(k, JSONArray(v.toList())) } })
                    .put("calls", calls)
                    .put("decodeMs", decodeMs)
                    .put("perUnit", perUnit)
                    .put("live", live))
            }
            outAttempts.put(JSONObject().put("id", att.getString("id")).put("text", att.getString("text"))
                .put("chunks", outChunks))
        }
        TapSwipePersonal.source = personal
        TapSwipeWordVotes.lab = null
        return JSONObject().put("attempts", outAttempts).put("tune", JSONObject()
            .put("wordCost", TapSwipeStreamSearch.WORD_COST.toDouble())
            .put("skipTapCost", TapSwipeStreamSearch.SKIP_TAP_COST.toDouble())
            .put("beam", TapSwipeStreamSearch.BEAM).put("maxUnits", TapSwipeStreamSearch.MAX_UNITS)
            .put("contextWords", TapSwipeStreamSearch.CONTEXT_WORDS).put("contexts", TapSwipeStreamSearch.CONTEXTS_PER_UNIT)
            .put("joinStreams", joinStreams).put("lmWeight", lmWeight.toDouble()).put("exactTaps", exactTaps)
            .put("timing", timing).put("tapLetters", tapLetters)
            .put("doubleCost", doubleCost.toDouble()).put("tapMissCost", tapMissCost.toDouble()).put("tapTopK", tapTopK)
            .put("dedupeTaps", dedupeTaps).put("unexpectedCost", unexpectedCost.toDouble())
            .put("bothWays", bothWays).put("oovCost", oovCost.toDouble()).put("compounds", compounds).put("carryContext", carryContext)
            .put("useScorer", useScorer).put("properCost", properCost.toDouble()).put("tapLm", tapLm.toDouble()).put("tapLen", tapLen.toDouble())
            .put("fitLm", ((fit[3] * fit[2] - fit[4] * fit[1]) / (fit[0] * fit[2] - fit[1] * fit[1])).takeIf { it.isFinite() } ?: 0.0)
            .put("fitLen", ((fit[4] * fit[0] - fit[3] * fit[1]) / (fit[0] * fit[2] - fit[1] * fit[1])).takeIf { it.isFinite() } ?: 0.0)
            .put("scoring", "a=${scoring.alpha} b=${scoring.beta} g=${scoring.gamma} l=${scoring.lambda}"))
    }

    private var vocab: Set<String>? = null

    /** The language model's words, from the swipe model assets. */
    private fun vocabulary(c: Context): Set<String> = vocab ?: run {
        val v = c.assets.open("futo-swipe/hungry_jellyfish/vocab.txt").bufferedReader()
            .readLines().map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toHashSet()
        vocab = v
        v
    }

    /**
     * The keyboard's loop (TapSwipeSpaceless.decode): add a group, read the open groups again, and
     * freeze the words older than the newest [window]. Puts one snapshot per group in [out]: the
     * words shown, frozen and open, with absolute spans. Returns the final reading.
     */
    private fun liveReplay(dict: SwipeDecoderDictionary, groups: List<List<TapSwipeStreamScorer.Stroke>>,
                           context: List<String>, window: Int, out: JSONArray): TapSwipeStreamSearch.Reading? {
        val sc = TapSwipeStreamScorer(dict)
        val frozen = ArrayList<String>()
        val frozenSpans = ArrayList<IntArray>()
        var dropped = 0
        var words: List<String> = emptyList()
        var spans: List<IntArray> = emptyList()
        var shown: Set<String> = emptySet()
        for ((j, g) in groups.withIndex()) {
            sc.addGroup(g)
            val t0 = System.nanoTime()
            val d0 = sc.decodes
            val best = TapSwipeStreamSearch.search(sc.groups(), (context + frozen).takeLast(3), sc, shown).firstOrNull() ?: continue
            shown = TapSwipeStreamSearch.passedKeys(best)
            val ms = (System.nanoTime() - t0) / 1e6
            words = best.words
            spans = best.spans.map { intArrayOf(it[0] + dropped, it[1] + dropped) }
            out.put(JSONObject().put("g", j + 1).put("ms", ms).put("decodes", sc.decodes - d0)
                .put("words", JSONArray(frozen + words))
                .put("spans", JSONArray((frozenSpans + spans).map { JSONArray(listOf(it[0], it[1])) })))
            val real = words.indices.filter { words[it].isNotEmpty() }
            val keep = TapSwipeSpaceless.freezeCount(sc, best, window)
            if (keep > 0) {
                val lastFrozen = real[keep - 1]
                for (k in 0..lastFrozen) if (words[k].isNotEmpty()) { frozen.add(words[k]); frozenSpans.add(spans[k]) }
                val cut = best.spans[lastFrozen][1]
                sc.dropLeadingGroups(cut)
                dropped += cut
                shown = TapSwipeStreamSearch.passedKeys(best, cut)
                words = words.drop(lastFrozen + 1); spans = spans.drop(lastFrozen + 1)
            }
        }
        return TapSwipeStreamSearch.Reading(frozen + words, frozenSpans + spans, 0f)
    }

    private fun parse(arr: JSONArray, norm: org.futo.inputmethod.latin.TapSwipeNormalizers): List<Stroke> {
        val out = ArrayList<Stroke>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val p = o.getJSONArray("p")
            val swipe = o.getBoolean("swipe")
            val code = o.optInt("code", 0)
            val seg = if (swipe) {
                val n = p.length()
                SwipeDecoder.SwipeSeg(
                    FloatArray(n) { norm.x(p.getJSONArray(it).getDouble(0).toFloat()) },
                    FloatArray(n) { norm.y(p.getJSONArray(it).getDouble(1).toFloat()) },
                    FloatArray(n) { p.getJSONArray(it).getDouble(2).toFloat() })
            } else {
                val q = p.getJSONArray(0)
                val last = p.getJSONArray(p.length() - 1)
                val pos = SwipeDecoderDictionary.normalizedTapPosition(q.getDouble(0).toInt(), q.getDouble(1).toInt())
                    ?: SwipeDecoderDictionary.normalizedKeyPosition(code) ?: continue
                SwipeDecoder.SwipeSeg(floatArrayOf(pos[0]), floatArrayOf(pos[1]), floatArrayOf(last.getDouble(2).toFloat()))
            }
            val downT = if (swipe) Float.NaN else p.getJSONArray(0).getDouble(2).toFloat()
            out.add(Stroke(swipe, code, o.optBoolean("right"), o.getInt("group"), seg,
                if (code > 0) Character.toLowerCase(code.toChar()) else '?', downT))
        }
        return out
    }
}
