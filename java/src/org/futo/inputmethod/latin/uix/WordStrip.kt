package org.futo.inputmethod.latin.uix

import android.util.Log
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.tapswipe.TapSwipeDebug
import org.futo.inputmethod.latin.tapswipe.TapSwipeWordHistory
import org.futo.inputmethod.latin.tapswipe.TapSwipeWordStrip
import kotlin.math.abs
import kotlin.math.roundToInt

val WordStripHeight = 72.dp
private val RowHeight = 23.dp

/** The height of the suggestion strip's row in this field: taller while the word history strip is used. */
fun stripHeight() = if (TapSwipeWordStrip.shown) WordStripHeight else ActionBarHeight

/**
 * The word history strip: the words around the cursor, newest at the right, each with up to two
 * other readings above and below. A swipe up or down on a word turns it to the next reading; a tap
 * puts the cursor there; a hold opens the word menu ([WordMenu]). Behavior: [TapSwipeWordStrip]; design: docs/strip/DESIGN.md.
 */
@Composable
fun RowScope.WordStrip(state: TapSwipeWordStrip.State, feedback: () -> Unit) {
    val list = rememberLazyListState()
    val chips = state.chips
    val extra = if (state.loose != null) 1 else 0
    // Only when the cursor's word is out of view: a tap on a visible word must not move the strip.
    LaunchedEffect(state) {
        val i = chips.lastIndex - state.cursor + extra
        if (state.cursor == chips.lastIndex) list.scrollToItem(0)
        else if (state.cursor >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == i }) list.scrollToItem(i)
    }
    LazyRow(
        state = list, reverseLayout = true, userScrollEnabled = false,
        modifier = Modifier.weight(1f).fillMaxHeight()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                // Words that no longer fit fade out at the left edge.
                drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), 0f, 28.dp.toPx()),
                    blendMode = BlendMode.DstIn)
            }
    ) {
        state.loose?.let { taps -> item(key = "loose") {
            val chip = TapSwipeWordHistory.Chip(-1, -1, taps, null, null, true, false, false, false, null)
            WordChip(chip, false, { TapSwipeWordStrip.pickLoose(); feedback(); false }, {}, {})
        } }
        itemsIndexed(chips.asReversed(), key = { _, c -> c.start }) { i, chip ->
            WordChip(chip, chips.lastIndex - i == state.cursor && extra == 0,
                { up -> TapSwipeWordStrip.roll(chip, up).also { if (it) feedback() } },
                { TapSwipeWordStrip.tap(chip); feedback() },
                { TapSwipeWordStrip.openMenu(chip); feedback() },
                shown = i == 0 && TapSwipeWordStrip.lesson.value?.step?.ring != null)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WordChip(chip: TapSwipeWordHistory.Chip, current: Boolean,
                     onRoll: (up: Boolean) -> Boolean, onTap: () -> Unit, onHold: () -> Unit,
                     /** The tour shows a swipe on this word. */ shown: Boolean = false) {
    val colors = LocalKeyboardScheme.current
    val row = with(LocalDensity.current) { RowHeight.toPx() }
    // Set directly, never from a coroutine: a late update from the finger used to cancel the slide back,
    // and the word stayed off its row (2026-12-22).
    var y by remember { mutableFloatStateOf(0f) }
    var settle by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val roll by rememberUpdatedState(onRoll)
    val drag = rememberDraggableState { d -> settle?.cancel(); y = (y + d).coerceIn(-row, row) }
    Box(contentAlignment = Alignment.Center, modifier = Modifier
        .fillMaxHeight()
        // Also for a word with one reading: a swipe on it is not a tap.
        .draggable(drag, Orientation.Vertical, onDragStopped = { speed ->
            // A third of a row, or a quick flick.
            val far = abs(y) > row / 3
            val up = if (far) y < 0 else speed < 0
            // The words moved one row; start where the finger left them.
            if ((far || abs(speed) > row * 12) && roll(up)) y += if (up) row else -row
            settle?.cancel()
            settle = scope.launch { animate(y, 0f, animationSpec = tween(120)) { v, _ -> y = v } }
        })
        .combinedClickable(remember { MutableInteractionSource() }, indication = null, onClick = onTap, onLongClick = onHold)
        .onGloballyPositioned {
            // For the emulator tests, which have to find a word on the screen. Off by default.
            if (TapSwipeDebug.logText) it.positionOnScreen().let { p ->
                Log.d("TapSwipeWordStrip", "at ${chip.start} ${chip.text.replace(' ', '_')} ${p.x.roundToInt() + it.size.width / 2} ${p.y.roundToInt() + it.size.height / 2}") }
        }
        .drawWithContent {
            drawContent()
            // These words would become one: the Peck reading beside them replaces them all.
            val finger = TapSwipeWordStrip.rollFinger.floatValue
            if (shown && finger >= 0f) drawCircle(colors.primary.copy(alpha = 0.55f), 11.dp.toPx(),
                Offset(size.width - 12.dp.toPx(), size.height / 2 + row * (0.8f - 1.6f * finger)))
            if (chip.covered) drawRect(colors.primary, Offset(0f, size.height - 2.dp.toPx()), Size(size.width, 2.dp.toPx()))
        }
        .padding(horizontal = 8.dp)
        .clipToBounds()
    ) {
        val at = { k: Int -> Modifier.offset { IntOffset(0, (k * row + y - if (shown) row * TapSwipeWordStrip.rollShift.floatValue else 0f).roundToInt()) } }
        val dim = colors.onSurfaceVariant.copy(alpha = 0.7f)
        Reading(chip.above, chip.abovePeck, 14, dim, at(-1))
        Reading(chip.text, chip.peck, 18, if (current) colors.primary else colors.onSurface, at(0))
        Reading(chip.below, chip.belowPeck, 14, dim, at(1))
    }
}

@Composable
private fun Reading(text: String?, peck: Boolean, sizeDp: Int, color: Color, modifier: Modifier) {
    if (text == null) return
    // In dp, not sp: three rows must fit whatever the system's font size.
    val size = with(LocalDensity.current) { sizeDp.dp.toSp() }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (peck) Icon(painterResource(R.drawable.crosshair), contentDescription = "Peck",
            tint = LocalKeyboardScheme.current.primary, modifier = Modifier.padding(end = 3.dp).size((sizeDp - 2).dp))
        Text(text, style = suggestionStyleAlternative.copy(fontSize = size, lineHeight = size, color = color).withCustomFont(),
            maxLines = 1, softWrap = false)
    }
}
