package org.futo.inputmethod.latin.uix

import android.util.Log
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.futo.inputmethod.keyboard.KeyboardSwitcher
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.tapswipe.TapSwipeDebug
import org.futo.inputmethod.latin.tapswipe.TapSwipeHowTo
import org.futo.inputmethod.latin.tapswipe.TapSwipeWordStrip
import org.futo.inputmethod.latin.tapswipe.TapSwipeWordVotes
import kotlin.math.roundToInt

/**
 * The word menu of the word history strip, opened by holding a word: Strength, Less, More, Reset,
 * Show me how, Never suggest. It covers the keys, so its touches stay inside the keyboard.
 * Behavior: [TapSwipeWordStrip]; design: docs/strip/DESIGN.md.
 */
@Composable
fun BoxScope.WordMenu(feedback: () -> Unit) {
    val menu = TapSwipeWordStrip.menu.value ?: return
    val scrim = Modifier.matchParentSize()
        .clickable(remember { MutableInteractionSource() }, indication = null) { TapSwipeWordStrip.closeMenu() }
    if (menu.demo) return HowTo(menu.word, scrim)
    Box(scrim.background(Color.Black.copy(alpha = 0.5f)))
    val colors = LocalKeyboardScheme.current
    // Its own box, so a card taller than a small keyboard scrolls and does not push the keyboard up.
    Box(Modifier.matchParentSize()) { Column(Modifier.align(Alignment.TopCenter).verticalScroll(rememberScrollState()).padding(8.dp).fillMaxWidth()
        .clip(RoundedCornerShape(16.dp)).background(colors.keyboardSurfaceDim)
        // A tap on the card itself must not close it.
        .clickable(remember { MutableInteractionSource() }, indication = null) { }
        .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (menu.banned) {
            // Closes by itself: nothing here needs an answer.
            LaunchedEffect(menu) { delay(5000); TapSwipeWordStrip.closeMenu() }
            Label(stringResource(R.string.tapswipe_word_menu_banned, menu.word), 15, colors.onSurface)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MenuButton(stringResource(R.string.tapswipe_word_menu_undo), "undo") { feedback(); TapSwipeWordStrip.undoBan() }
                MenuButton(stringResource(R.string.tapswipe_word_menu_done), "done") { TapSwipeWordStrip.closeMenu() }
            }
            return@Column
        }
        val strength = TapSwipeWordVotes.strength(menu.count, menu.steps)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label(menu.word, 20, colors.onSurface, Modifier.weight(1f))
            Label(stringResource(R.string.tapswipe_word_menu_strength), 14, colors.onSurfaceVariant)
            Label("$strength", 18, colors.primary, Modifier.padding(start = 6.dp, end = 6.dp))
            CloseButton()
        }
        Canvas(Modifier.fillMaxWidth().height(8.dp)) {
            val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
            drawRoundRect(colors.onSurface.copy(alpha = 0.15f), cornerRadius = r)
            if (strength > 0) drawRoundRect(colors.primary, size = size.copy(width = size.width * strength / 100f), cornerRadius = r)
            // The dictionary's own rating.
            drawRect(colors.keyboardSurfaceDim, Offset(size.width / 2 - 1.dp.toPx(), 0f), size.copy(width = 2.dp.toPx()))
        }
        val signed = { n: Int -> if (n > 0) "+$n" else "$n" }
        val uses = when (menu.count) {
            0 -> stringResource(R.string.tapswipe_word_menu_new)
            1 -> stringResource(R.string.tapswipe_word_menu_once, signed(TapSwipeWordVotes.fromUse(1)))
            else -> stringResource(R.string.tapswipe_word_menu_uses, menu.count, signed(TapSwipeWordVotes.fromUse(menu.count)))
        }
        Row(Modifier.height(28.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(uses + if (menu.steps != 0) " " + stringResource(R.string.tapswipe_word_menu_changes,
                signed(menu.steps * TapSwipeWordVotes.STEP)) else "", 13, colors.onSurfaceVariant, Modifier.weight(1f))
            if (menu.undo != null) Label(stringResource(R.string.tapswipe_word_menu_undo), 14, colors.primary, Modifier
                .tagged("undo").clickable { feedback(); TapSwipeWordStrip.undoReset() }.padding(6.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MenuButton("−  " + stringResource(R.string.tapswipe_word_menu_less), "less", repeats = true) { feedback(); TapSwipeWordStrip.vote(false) }
            MenuButton("+  " + stringResource(R.string.tapswipe_word_menu_more), "more", repeats = true) { feedback(); TapSwipeWordStrip.vote(true) }
            if (menu.steps != 0 || menu.count > 0) MenuButton(stringResource(if (menu.steps != 0)
                R.string.tapswipe_word_menu_reset_changes else R.string.tapswipe_word_menu_reset_history), "reset") {
                feedback(); TapSwipeWordStrip.reset() }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MenuButton(stringResource(R.string.tapswipe_word_menu_how), "how") { feedback(); TapSwipeWordStrip.showHow() }
            MenuButton(stringResource(R.string.tapswipe_word_menu_never), "never", color = Color(0xFFFF7D7D)) {
                feedback(); TapSwipeWordStrip.ban() }
        }
    } }
}

/** For the emulator tests, which have to find a button on the screen. Off by default. */
private fun Modifier.tagged(tag: String) = onGloballyPositioned {
    if (TapSwipeDebug.logText) it.positionOnScreen().let { p ->
        Log.d("TapSwipeWordStrip", "button $tag ${p.x.roundToInt() + it.size.width / 2} ${p.y.roundToInt() + it.size.height / 2}") }
}

@Composable
private fun Label(text: String, sizeDp: Int, color: Color, modifier: Modifier = Modifier, align: TextAlign? = null) {
    // In dp, not sp: the card must fit over the keys whatever the system's font size.
    val size = with(LocalDensity.current) { sizeDp.dp.toSp() }
    Text(text, modifier, style = suggestionStyleAlternative.copy(fontSize = size, lineHeight = size * 1.2f, color = color,
        textAlign = align ?: TextAlign.Start).withCustomFont(), maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/** Closes the menu, or the demo while it plays. */
@Composable
private fun CloseButton() {
    val name = stringResource(R.string.tapswipe_word_menu_close)
    Box(Modifier.size(40.dp).tagged("x").clip(CircleShape).clickable { TapSwipeWordStrip.closeMenu() }
        .semantics { role = Role.Button; contentDescription = name }, contentAlignment = Alignment.Center) {
        Label("✕", 18, LocalKeyboardScheme.current.onSurfaceVariant)
    }
}

/** [repeats]: holding the button keeps pressing it. */
@Composable
private fun RowScope.MenuButton(text: String, tag: String, repeats: Boolean = false, color: Color? = null, press: () -> Unit) {
    val colors = LocalKeyboardScheme.current
    val now by rememberUpdatedState(press)
    Box(Modifier.weight(1f).height(42.dp).tagged(tag).clip(RoundedCornerShape(10.dp)).background(colors.keyboardContainer)
        .then(if (!repeats) Modifier.clickable { now() } else Modifier
            .semantics { role = Role.Button; onClick { now(); true } }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    now()
                    var wait = 400L
                    while (withTimeoutOrNull(wait) { waitForUpOrCancellation(); true } == null) { now(); wait = 120L }
                }
            }),
        contentAlignment = Alignment.Center
    ) { Label(text, 14, color ?: colors.onSurface, Modifier.padding(horizontal = 4.dp), TextAlign.Center) }
}

private val LeftThumb = Color(0xFF5CC8FF)
private val RightThumb = Color(0xFFFFB454)

/** Plays [word] on the keys, one color per thumb, then goes back to the menu. A tap ends it. */
@Composable
private fun BoxScope.HowTo(word: String, scrim: Modifier) {
    val strokes = remember(word) { TapSwipeHowTo.strokes(word) }
    val colors = LocalKeyboardScheme.current
    var origin by remember { mutableStateOf<Offset?>(null) }
    /** The time, in letters: letter 0 is reached at 0. */
    val time = remember { Animatable(0f) }
    LaunchedEffect(word) {
        val end = strokes.maxOfOrNull { it.at.last() + 1 } ?: 0
        // Slowly to follow, then once as fast as it is typed: a pause between strokes ends a word.
        for (letterMs in intArrayOf(420, 130)) {
            time.snapTo(0f)
            delay(300)
            time.animateTo(end.toFloat(), tween(letterMs * end, easing = LinearEasing))
            delay(900)
        }
        delay(1500)
        TapSwipeWordStrip.endHow()
    }
    val measurer = rememberTextMeasurer()
    val letter = suggestionStyleAlternative.copy(color = colors.onSurface).withCustomFont()
    Canvas(scrim.background(Color.Black.copy(alpha = 0.35f)).onGloballyPositioned { origin = it.positionOnScreen() }) {
        val at = origin ?: return@Canvas
        val centers = keyCenters(at)
        for (s in strokes) {
            val now = time.value
            if (now < s.at[0] || time.value == 0f) continue
            val color = if (s.left) LeftThumb else RightThumb
            val points = s.keys.map { centers[it] ?: return@Canvas }
            if (!s.isSwipe) {
                drawCircle(color.copy(alpha = 0.75f), 18.dp.toPx() * (0.5f + (now - s.at[0]).coerceAtMost(1f) / 2), points[0])
                continue
            }
            val path = Path().apply { moveTo(points[0].x, points[0].y) }
            for (k in 1 until points.size) {
                val part = ((now - s.at[k - 1]) / (s.at[k] - s.at[k - 1])).coerceIn(0f, 1f)
                val to = points[k - 1] + (points[k] - points[k - 1]) * part
                path.lineTo(to.x, to.y)
                if (part < 1f) break
            }
            drawPath(path, color.copy(alpha = 0.75f), style = Stroke(9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawCircle(color, 8.dp.toPx(), points[0])
        }
        // The letters may be hidden (Master Mode): the ones in the word show over the strokes.
        for (c in strokes.flatMap { it.keys.toList() }.distinct()) centers[c]?.let { p ->
            val t = measurer.measure(c.toString(), letter)
            drawText(t, topLeft = p - Offset(t.size.width / 2f, t.size.height / 2f))
        }
    }
    Row(Modifier.align(Alignment.BottomCenter).padding(8.dp).clip(RoundedCornerShape(10.dp))
        .background(colors.keyboardSurfaceDim).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(TapSwipeHowTo.describe(strokes), 14, colors.onSurface, Modifier.weight(1f, fill = false).padding(vertical = 8.dp),
            TextAlign.Center)
        CloseButton()
    }
}

/** The middle of each letter key on the screen, from [origin]. */
private fun keyCenters(origin: Offset): Map<Char, Offset> {
    val view = KeyboardSwitcher.getInstance().mainKeyboardView ?: return emptyMap()
    val keys = view.keyboard?.sortedKeys ?: return emptyMap()
    val at = IntArray(2).also { view.getLocationOnScreen(it) }
    return keys.filter { it.code > 32 }.associate {
        Character.toLowerCase(it.code.toChar()) to Offset(at[0] + view.paddingLeft + it.x + it.width / 2f - origin.x,
            at[1] + view.paddingTop + it.y + it.height / 2f - origin.y)
    }
}
