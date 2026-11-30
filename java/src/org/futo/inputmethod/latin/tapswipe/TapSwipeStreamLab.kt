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
 * Input: `{"tune": {...}, "attempts": [{"id", "text", "chunks": [{"punct", "strokes": [{"swipe",
 * "code", "right", "group", "down", "p": [[x, y, t], ...]}]}]}]}`. Points are keyboard view pixels,
 * times in milliseconds. A chunk is the strokes between two hard edges (space, comma, period,
 * question mark); its words are searched with the words before it as context.
 */
object TapSwipeStreamLab {
    private const val TAG = "TapSwipeStreamLab"
    const val ACTION = "org.futo.inputmethod.latin.tapswipe.STREAM_LAB"

    private class Stroke(val swipe: Boolean, val code: Int, val right: Boolean, val group: Int,
                         val seg: SwipeDecoder.SwipeSeg, val letter: Char)

    @JvmStatic
    fun register(context: Context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                Thread({ runSafely(c) }, "StreamLab").start()
            }
        }
        val filter = IntentFilter(ACTION)
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        else context.registerReceiver(receiver, filter)
    }

    private fun runSafely(c: Context) {
        val dir = File(c.filesDir, "stream-lab")
        File(dir, "done").delete()
        try {
            val out = run(JSONObject(File(dir, "in.json").readText()))
            File(dir, "out.json").writeText(out.toString())
        } catch (t: Throwable) {
            Log.e(TAG, "stream lab failed", t)
            File(dir, "out.json").writeText(JSONObject().put("error", t.toString()).toString())
        }
        File(dir, "done").writeText("1")
    }

    private fun run(input: JSONObject): JSONObject {
        val dict = SwipeDecoderDictionary.latest?.get() ?: error("no swipe decoder yet: open the keyboard first")
        val norm = SwipeDecoderDictionary.currentNormalizers() ?: error("no keyboard layout yet")
        input.optJSONObject("tune")?.let { t ->
            TapSwipeStreamSearch.WORD_COST = t.optDouble("wordCost", TapSwipeStreamSearch.WORD_COST.toDouble()).toFloat()
            TapSwipeStreamSearch.SKIP_TAP_COST = t.optDouble("skipTapCost", TapSwipeStreamSearch.SKIP_TAP_COST.toDouble()).toFloat()
            TapSwipeStreamSearch.BEAM = t.optInt("beam", TapSwipeStreamSearch.BEAM)
            TapSwipeStreamSearch.MAX_UNITS = t.optInt("maxUnits", TapSwipeStreamSearch.MAX_UNITS)
        }
        val scoring = dict.labScoring()
        val half = SwipeDecoderDictionary.normalizedKeyHalfExtent() ?: floatArrayOf(0.05f, 0.05f)
        val attempts = input.getJSONArray("attempts")
        val outAttempts = JSONArray()
        for (a in 0 until attempts.length()) {
            val att = attempts.getJSONObject(a)
            val chunks = att.getJSONArray("chunks")
            val context = ArrayList<String>()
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
                val predictions = HashMap<List<String>, List<SwipeDecoder.Result>>()
                val scorer = object : TapSwipeStreamSearch.Scorer {
                    override fun words(from: Int, to: Int, context: List<String>): List<Pair<String, Float>> =
                        cache.getOrPut("$from:$to:${context.joinToString(" ")}") {
                            val started = System.nanoTime()
                            val part = strokes.subList(bounds[from], bounds[to])
                            val out = ArrayList<Pair<String, Float>>()
                            val left = part.filter { !it.right }.map { it.seg }.toMutableList()
                            val right = part.filter { it.right }.map { it.seg }.toMutableList()
                            if (left.isEmpty()) { left.addAll(right); right.clear() }
                            calls++
                            dict.labRecognize(left.toTypedArray(), right.toTypedArray(), context)
                                ?.forEach { out.add(it.word to it.score) }
                            if (part.none { it.swipe }) {
                                // Taps typed exactly: the language model's view of the word, as the
                                // segmenter scores a tapped word, less what off-centre taps cost.
                                val w = part.map { it.letter }.joinToString("")
                                val list = predictions.getOrPut(context) { dict.labPredict(context) }
                                val hit = list.firstOrNull { it.word.equals(w, ignoreCase = true) }
                                val lm = hit?.lmScore ?: if (w in TapSwipeSegmenter.COMMON_SHORT_WORDS ||
                                    w in TapSwipeSegmenter.ONE_LETTER_WORDS) (list.minOfOrNull { it.lmScore } ?: 0f) - 1f else null
                                if (lm != null) {
                                    var miss = 0f
                                    for (s in part) {
                                        val k = SwipeDecoderDictionary.normalizedKeyPosition(s.code) ?: continue
                                        val dx = (s.seg.x[0] - k[0]) / (half[0] * 2f)
                                        val dy = (s.seg.y[0] - k[1]) / (half[1] * 2f)
                                        miss += 4f * (dx * dx + dy * dy)
                                    }
                                    out.add(w to scoring.alpha * lm + scoring.beta * w.length - miss)
                                }
                            }
                            decodeMs += (System.nanoTime() - started) / 1e6
                            out.sortedByDescending { it.second }.distinctBy { it.first.lowercase() }
                        }
                }
                val perUnit = JSONArray()
                var lastMark = System.nanoTime()
                val best = TapSwipeStreamSearch.search(groups, context.takeLast(3), scorer) { j, kept ->
                    val now = System.nanoTime()
                    perUnit.put(JSONObject()
                        .put("unit", j)
                        .put("ms", (now - lastMark) / 1e6)
                        .put("best", kept.firstOrNull()?.text ?: ""))
                    lastMark = now
                }
                val top = best.firstOrNull()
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
                        val joined = scorer.words(from, to, ctxAt(k)).take(3)
                        joins.put(JSONObject()
                            .put("split", top.words.subList(k, k + m).joinToString(" ") { it.ifEmpty { "_" } })
                            .put("splitScore", split)
                            .put("joined", JSONArray(joined.map { "${it.first} ${"%.1f".format(it.second)}" })))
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
                    .put("calls", calls)
                    .put("decodeMs", decodeMs)
                    .put("perUnit", perUnit))
            }
            outAttempts.put(JSONObject().put("id", att.getString("id")).put("text", att.getString("text"))
                .put("chunks", outChunks))
        }
        return JSONObject().put("attempts", outAttempts).put("tune", JSONObject()
            .put("wordCost", TapSwipeStreamSearch.WORD_COST.toDouble())
            .put("skipTapCost", TapSwipeStreamSearch.SKIP_TAP_COST.toDouble())
            .put("beam", TapSwipeStreamSearch.BEAM).put("maxUnits", TapSwipeStreamSearch.MAX_UNITS))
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
            out.add(Stroke(swipe, code, o.optBoolean("right"), o.getInt("group"), seg,
                if (code > 0) Character.toLowerCase(code.toChar()) else '?'))
        }
        return out
    }
}
