package org.futo.inputmethod.latin.uix.settings.pages

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import org.futo.inputmethod.latin.tapswipe.TapSwipeTour.Feature
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val Left = Color(0xFF39A9E6)
private val Right = Color(0xFFF09A2C)
private const val SECONDS = 5

/** How far [t] is between [a] and [b], 0 to 1, starting and ending softly. */
private fun part(t: Float, a: Float, b: Float): Float =
    ((t - a) / (b - a)).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

private fun mix(a: Offset, b: Offset, p: Float) = a + (b - a) * p

/** The tour's animation of one feature. It loops; the last fifth holds the result. */
@Composable
fun TapSwipeTourArt(feature: Feature) {
    val t by rememberInfiniteTransition(label = "tour").animateFloat(0f, 1f,
        infiniteRepeatable(tween(SECONDS * 1000, easing = LinearEasing), RepeatMode.Restart), label = "t")
    val measurer = rememberTextMeasurer()
    val ink = MaterialTheme.colorScheme.onSurface
    val key = MaterialTheme.colorScheme.surface
    val accent = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(16.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp)) {
        Art(this, measurer, t, ink, key, accent).draw(feature)
    }
}

/** One frame at [t], 0 to 1. The top 40 dp hold the text, the rest a small keyboard. */
private class Art(val d: DrawScope, val measurer: TextMeasurer, val t: Float, val ink: Color, val key: Color, val accent: Color) {
    private val top = with(d) { 44.dp.toPx() }
    private val kw = d.size.width / 10
    private val kh = (d.size.height - top) / 4

    fun draw(feature: Feature) = when (feature) {
        Feature.MODE -> mode()
        Feature.TRAILS -> trails()
        Feature.SPACELESS -> spaceless()
        Feature.STRIP -> strip()
        Feature.BACKSPACE_UP -> backspace()
        Feature.COMMA -> comma()
        Feature.APOSTROPHE -> apostrophe()
        Feature.ENTER -> enter()
        Feature.GEOMETRY -> geometry()
        Feature.MASTER -> { keys(letters = 1 - part(t, 0.2f, 0.4f) + part(t, 0.8f, 0.95f)); say("Aa", 1 - part(t, 0.2f, 0.4f)) }
    }

    private fun center(c: Char): Offset = when (c) {
        in "qwertyuiop" -> Offset(("qwertyuiop".indexOf(c) + 0.5f) * kw, top + 0.5f * kh)
        in "asdfghjkl" -> Offset(("asdfghjkl".indexOf(c) + 1f) * kw, top + 1.5f * kh)
        ' ' -> Offset(5 * kw, top + 3.5f * kh)
        else -> Offset(("zxcvbnm".indexOf(c) + 2f) * kw, top + 2.5f * kh)
    }

    private fun text(s: String, at: Offset, sizeDp: Float, color: Color = ink, weight: FontWeight = FontWeight.Normal) = with(d) {
        val m = measurer.measure(s, TextStyle(color = color, fontSize = sizeDp.dp.toSp(), fontWeight = weight))
        drawText(m, topLeft = at - Offset(m.size.width / 2f, m.size.height / 2f))
    }

    private fun say(s: String, alpha: Float = 1f, x: Float = d.size.width / 2) {
        if (s.isNotEmpty() && alpha > 0.02f) text(s, Offset(x, top * 0.4f), 22f, ink.copy(alpha = alpha), FontWeight.Medium)
    }

    private fun box(c: Offset, w: Float, h: Float, color: Color = key) = with(d) {
        val gap = 2.dp.toPx()
        drawRoundRect(color, c - Offset(w / 2 - gap, h / 2 - gap), Size(w - 2 * gap, h - 2 * gap), CornerRadius(5.dp.toPx()))
    }

    /** [letters]: how visible the letters are; the rest is a dot. */
    private fun keys(letters: Float = 1f, only: String = "qwertyuiopasdfghjklzxcvbnm") {
        for (c in only) {
            box(center(c), kw, kh)
            if (letters > 0.02f) letter(c, letters)
            if (letters < 1f) with(d) { drawCircle(ink.copy(alpha = 0.5f * (1 - letters)), 2.5.dp.toPx(), center(c)) }
        }
        if (only.length == 26) box(center(' '), 5 * kw, kh)
    }

    private fun letter(c: Char, alpha: Float = 1f) = text(c.toString(), center(c), 13f, ink.copy(alpha = 0.75f * alpha))

    private fun finger(at: Offset, color: Color, alpha: Float = 1f) = with(d) {
        drawCircle(color.copy(alpha = 0.3f * alpha), 15.dp.toPx(), at)
        drawCircle(color.copy(alpha = alpha), 7.dp.toPx(), at)
    }

    /** A swipe over [keys] up to [p], with the finger at its end while it moves. */
    private fun swipe(keys: String, p: Float, color: Color, alpha: Float = 0.8f) {
        if (p <= 0f) return
        val at = p * (keys.length - 1)
        for (i in 0 until keys.length - 1) if (at > i) with(d) {
            drawLine(color.copy(alpha = alpha), center(keys[i]), mix(center(keys[i]), center(keys[i + 1]), (at - i).coerceAtMost(1f)),
                5.dp.toPx(), StrokeCap.Round)
        }
        val i = at.toInt().coerceAtMost(keys.length - 2)
        keys.forEach { letter(it) }
        if (p < 1f) finger(mix(center(keys[i]), center(keys[i + 1]), at - i), color)
    }

    private fun tap(at: Offset, p: Float, color: Color) {
        if (p <= 0f || p >= 1f) return
        finger(at, color, 1f - p * 0.3f)
        with(d) { drawCircle(color.copy(alpha = 1 - p), (10 + 16 * p).dp.toPx(), at, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx())) }
    }

    /** "party": a tap on p, then a swipe over a, r, t, y. */
    private fun mode() {
        keys()
        tap(center('p'), part(t, 0.08f, 0.26f), Right)
        swipe("arty", part(t, 0.24f, 0.62f), Left)
        say(if (t < 0.12f) "" else if (t < 0.26f) "p" else if (t < 0.38f) "pa" else if (t < 0.44f) "par" else if (t < 0.6f) "part" else "party")
    }

    /** The word's strokes stay; backspace takes the newest. */
    private fun trails() {
        keys()
        val gone = t > 0.78f
        // "nice": n-i, then c-e.
        swipe("ni", part(t, 0.05f, 0.22f), Right, if (t < 0.3f || gone) 0.85f else 0.4f)
        if (!gone) swipe("ce", part(t, 0.3f, 0.48f), Left)
        val back = Offset(9.25f * kw, top + 2.5f * kh)
        box(back, 1.5f * kw, kh); text("⌫", back, 14f)
        tap(back, part(t, 0.68f, 0.82f), accent)
        say(if (t < 0.08f) "" else if (t < 0.2f) "n" else if (t < 0.34f || gone) "ni" else if (t < 0.46f) "nic" else "nice")
    }

    /** Letters run on with no spaces, then the words come apart. */
    private fun spaceless() = with(d) {
        val words = listOf("see", "you", "on", "friday")
        val style = TextStyle(color = ink, fontSize = 22.dp.toSp(), fontWeight = FontWeight.Medium)
        val shown = (part(t, 0.02f, 0.5f) * words.sumOf { it.length }).toInt()
        val apart = part(t, 0.55f, 0.75f)
        val sizes = words.map { measurer.measure(it, style).size.width.toFloat() }
        val gap = 9.dp.toPx() * apart
        var x = (size.width - sizes.sum() - gap * (words.size - 1)) / 2
        var n = 0
        val y = size.height * 0.36f
        words.forEachIndexed { i, w ->
            val part = w.take((shown - n).coerceIn(0, w.length))
            if (part.isNotEmpty()) {
                val m = measurer.measure(part, style)
                drawText(m, topLeft = Offset(x, y - m.size.height / 2f))
                drawLine(accent.copy(alpha = apart), Offset(x, y + 18.dp.toPx()), Offset(x + sizes[i] * apart, y + 18.dp.toPx()),
                    3.dp.toPx(), StrokeCap.Round)
            }
            n += w.length; x += sizes[i] + gap
        }
        // The space bar nobody presses.
        val bar = Offset(size.width / 2, size.height * 0.78f)
        box(bar, size.width * 0.55f, kh * 1.1f, key.copy(alpha = 0.6f))
        text("space", bar, 13f, ink.copy(alpha = 0.35f))
    }

    /** The last word of the strip turns like a roller under a swipe up. */
    private fun strip() = with(d) {
        val h = size.height * 0.62f
        val row = h / 3
        val y = size.height / 2
        drawRoundRect(key, Offset(0f, y - h / 2), Size(size.width, h), CornerRadius(10.dp.toPx()))
        text("see", Offset(size.width * 0.2f, y), 20f)
        text("you", Offset(size.width * 0.45f, y), 20f)
        val x = size.width * 0.75f
        val turn = part(t, 0.3f, 0.5f)
        clipRect(top = y - h / 2, bottom = y + h / 2) {
            listOf("sun", "son", "soon", "sing").forEachIndexed { i, w ->
                val at = (i - 1) - turn
                val near = (1 - kotlin.math.abs(at)).coerceIn(0f, 1f)
                text(w, Offset(x, y + at * row), 14f + 6f * near, if (near > 0.5f) accent else ink.copy(alpha = 0.45f),
                    if (near > 0.5f) FontWeight.Medium else FontWeight.Normal)
            }
        }
        if (t in 0.2f..0.6f) finger(Offset(x + 34.dp.toPx(), y + row * (0.7f - 1.4f * turn)), Right,
            part(t, 0.2f, 0.28f) * (1 - part(t, 0.52f, 0.6f)))
    }

    private fun backspace() = with(d) {
        val c = Offset(size.width * 0.8f, size.height * 0.72f)
        box(c, kw * 1.8f, kh * 1.4f); text("⌫", c, 20f)
        val up = part(t, 0.25f, 0.45f)
        val gone = part(t, 0.4f, 0.5f)
        text("see you", Offset(size.width * 0.27f, size.height * 0.3f), 22f, ink, FontWeight.Medium)
        if (gone < 1f) text("maybe", Offset(size.width * 0.57f, size.height * (0.3f - 0.15f * gone)), 22f,
            ink.copy(alpha = 1 - gone), FontWeight.Medium)
        if (t in 0.12f..0.6f) {
            val at = c - Offset(0f, size.height * 0.42f * up)
            drawLine(accent.copy(alpha = 0.6f), c, at, 5.dp.toPx(), StrokeCap.Round)
            finger(at, accent, part(t, 0.12f, 0.2f) * (1 - part(t, 0.5f, 0.6f)))
        }
    }

    /** A pull from v to the space bar types a comma. */
    private fun comma() {
        keys()
        val from = center('v'); val to = Offset(from.x, center(' ').y)
        val p = part(t, 0.25f, 0.45f)
        if (t in 0.15f..0.65f) {
            with(d) { drawLine(Left.copy(alpha = 0.8f), from, mix(from, to, p), 5.dp.toPx(), StrokeCap.Round) }
            finger(mix(from, to, p), Left, 1 - part(t, 0.55f, 0.65f))
        }
        say(if (t < 0.42f) "yes" else "yes,")
    }

    /** A thin key grows in the gap beside L. */
    private fun apostrophe() {
        keys()
        val grow = part(t, 0.15f, 0.35f)
        val c = Offset(9.75f * kw, top + 1.5f * kh)
        if (grow > 0f) { box(c, 0.5f * kw * grow, kh, accent); text("'", c, 15f, key.copy(alpha = grow), FontWeight.Bold) }
        tap(c, part(t, 0.45f, 0.62f), Right)
        say(if (t < 0.5f) "let" else if (t < 0.65f) "let'" else "let's")
    }

    /** Swipes off the enter key: four with a sign, four for the user to fill. */
    private fun enter() = with(d) {
        val c = Offset(size.width / 2, size.height / 2)
        val r = size.height * 0.37f
        box(c, kw * 1.7f, kh * 1.3f, accent); text("↵", c, 20f, key)
        val signs = listOf("?" to -90.0, ")" to 0.0, "!" to 90.0, "(" to 180.0)
        // One direction per fifth, the last fifth for the free ones.
        val turn = (t * 5).toInt()
        val p = t * 5 - turn
        signs.forEachIndexed { i, (s, deg) ->
            val at = c + Offset(cos(deg * PI / 180).toFloat() * r * 1.5f, sin(deg * PI / 180).toFloat() * r)
            text(s, at, if (i == turn) 26f else 20f, if (i == turn) accent else ink, FontWeight.Medium)
            if (i == turn) {
                val to = mix(c, at, 0.72f * part(p, 0.1f, 0.6f))
                drawLine(Right.copy(alpha = 0.7f), c, to, 5.dp.toPx(), StrokeCap.Round); finger(to, Right, 1 - part(p, 0.7f, 1f))
            }
        }
        val glow = if (turn == 4) sin(p * PI).toFloat() else 0f
        for (x in listOf(-1, 1)) for (y in listOf(-1, 1)) {
            val at = c + Offset(x * r * 1.5f, y * r * 0.95f)
            drawCircle(ink.copy(alpha = 0.25f + 0.5f * glow), (12 + 3 * glow).dp.toPx(), at,
                style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
            text("+", at, 16f, ink.copy(alpha = 0.35f + 0.6f * glow))
        }
    }

    /** Touches land beside the letters; the targets move to them. */
    private fun geometry() = with(d) {
        val shown = "asdfghjkl"
        val scale = 1.8f
        val mid = Offset(size.width / 2, size.height / 2)
        val hits = listOf(Offset(0.28f, 0.2f), Offset(0.36f, 0.3f), Offset(0.22f, 0.34f), Offset(0.33f, 0.12f), Offset(0.27f, 0.27f))
        val move = part(t, 0.55f, 0.75f)
        shown.drop(2).take(5).forEachIndexed { i, ch ->
            val c = mid + Offset((i - 2) * kw * scale, 0f)
            box(c, kw * scale, kh * scale * 1.4f); text(ch.toString(), c, 18f, ink.copy(alpha = 0.6f))
            // Thumbs land low, and outward from the middle.
            val out = if (i < 2) -1f else if (i > 2) 1f else 0.2f
            fun spot(h: Offset) = c + Offset(h.x * out * kw * scale, h.y * kh * scale * 1.3f)
            hits.forEachIndexed { n, h ->
                val a = part(t, 0.05f + n * 0.08f, 0.1f + n * 0.08f)
                if (a > 0f) drawCircle(Right.copy(alpha = 0.7f * a), 3.dp.toPx(), spot(h))
            }
            drawCircle(accent, 11.dp.toPx(), mix(c, spot(Offset(0.29f, 0.25f)), move),
                style = androidx.compose.ui.graphics.drawscope.Stroke(2.5.dp.toPx()))
        }
    }
}
