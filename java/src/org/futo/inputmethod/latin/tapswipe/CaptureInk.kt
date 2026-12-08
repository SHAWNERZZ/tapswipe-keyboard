package org.futo.inputmethod.latin.tapswipe

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.MotionEvent

/**
 * A fading trail of raw touches, drawn on the keyboard during the stream test. In that test the
 * keyboard does not handle touches at all, so it shows no key previews and no gesture trail. This
 * trail is the only feedback: each finger's path, and a dot where it went down.
 */
class CaptureInk(private val color: Int, private val width: Float) {
    private class Trace(val x0: Float, val y0: Float) {
        val path = Path().apply { moveTo(x0, y0) }
        var upAt = 0L
    }

    private val open = HashMap<Int, Trace>()
    private val traces = ArrayList<Trace>()

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = width
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    fun add(e: MotionEvent) {
        val now = SystemClock.uptimeMillis()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                val t = Trace(e.getX(i), e.getY(i))
                open[e.getPointerId(i)] = t
                traces.add(t)
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.pointerCount) {
                    val t = open[e.getPointerId(i)] ?: continue
                    for (k in 0 until e.historySize) t.path.lineTo(e.getHistoricalX(i, k), e.getHistoricalY(i, k))
                    t.path.lineTo(e.getX(i), e.getY(i))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val i = e.actionIndex
                open.remove(e.getPointerId(i))?.let { it.path.lineTo(e.getX(i), e.getY(i)); it.upAt = now }
            }
            MotionEvent.ACTION_CANCEL -> {
                open.values.forEach { it.upAt = now }
                open.clear()
            }
        }
    }

    /** Draws the trail. Returns true while some trace is still fading, so the caller redraws. */
    fun draw(canvas: Canvas): Boolean {
        val now = SystemClock.uptimeMillis()
        traces.removeAll { it.upAt > 0 && now - it.upAt > FADE_MS }
        for (t in traces) {
            val a = if (t.upAt == 0L) 1f else 1f - (now - t.upAt).toFloat() / FADE_MS
            val alpha = (a.coerceIn(0f, 1f) * 200).toInt()
            line.color = color; line.alpha = alpha
            dot.color = color; dot.alpha = alpha
            canvas.drawPath(t.path, line)
            canvas.drawCircle(t.x0, t.y0, width * 1.6f, dot)
        }
        return traces.isNotEmpty()
    }

    /** Every finger still down counts as lifted now, so its trace fades. */
    fun endAll() {
        val now = SystemClock.uptimeMillis()
        open.values.forEach { it.upAt = now }
        open.clear()
    }

    fun clear() {
        open.clear()
        traces.clear()
    }

    companion object {
        const val FADE_MS = 900L
    }
}
