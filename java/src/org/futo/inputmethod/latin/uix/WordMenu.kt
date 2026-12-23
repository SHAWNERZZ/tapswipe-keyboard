package org.futo.inputmethod.latin.uix

import android.util.Log
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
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
import org.futo.inputmethod.keyboard.Key
import org.futo.inputmethod.keyboard.KeyboardSwitcher
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.TapSwipeMasterModeSetting
import org.futo.inputmethod.latin.common.Constants
import org.futo.inputmethod.latin.tapswipe.EnterFlicks
import org.futo.inputmethod.latin.tapswipe.TapSwipeDebug
import org.futo.inputmethod.latin.tapswipe.TapSwipeHowTo
import org.futo.inputmethod.latin.tapswipe.TapSwipePractice
import org.futo.inputmethod.latin.tapswipe.TapSwipeScript
import org.futo.inputmethod.latin.tapswipe.TapSwipeWordStrip
import org.futo.inputmethod.latin.tapswipe.TapSwipeWordVotes
import kotlin.math.floor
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
    if (menu.demo) return HowTo(menu, feedback)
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
internal fun Modifier.tagged(tag: String) = onGloballyPositioned {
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

/** Closes the menu. */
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

/**
 * Plays a word, or the steps of a lesson, on the keys, one color per thumb, then waits for the user to do it
 * the same way. When the user pauses, the next key shows. The strokes go to [TapSwipePractice], not to the
 * keyboard, so the text stays as it is. In the word menu a right try closes the menu and Cancel goes back
 * to it. In a lesson the tour's page has the words and buttons ([TapSwipeWordStrip.lesson]).
 */
@Composable
private fun BoxScope.HowTo(menu: TapSwipeWordStrip.Menu, feedback: () -> Unit) {
    val colors = LocalKeyboardScheme.current
    val lesson = menu.lesson
    var origin by remember { mutableStateOf<Offset?>(null) }
    val layout = remember(origin, lesson) { origin?.let { keyLayout(it) } }
    val steps = remember(menu.word, lesson, layout) {
        val on = layout?.centers ?: return@remember emptyList()
        // Without the step's keys (another layout, the symbols page) there is nothing to show.
        (lesson ?: menu.word.lowercase().filter { it in on }.let { listOf(TapSwipeScript.Step(TapSwipeHowTo.strokes(it), "", it, isWord = true)) })
            .filter { s -> s.ring != null || s.strokes.isNotEmpty() && s.strokes.all { it.keys.all(on::containsKey) } }
    }
    var round by remember(steps) { mutableIntStateOf(0) }
    val practices = remember(steps, round) { steps.map { TapSwipePractice(it.strokes, layout!!.centers, layout.keyWidth, layout.keyHeight) } }
    var stepAt by remember(steps, round) { mutableIntStateOf(0) }
    var watching by remember(steps, round) { mutableStateOf(true) }
    var done by remember(steps, round) { mutableStateOf(false) }
    /** Counts the changes in the practice, which is no Compose state. */
    var touched by remember(steps, round) { mutableIntStateOf(0) }
    /** The demo's time, in letters: letter 0 is reached at 0. */
    val time = remember { Animatable(-1f) }
    /** The hint for the next key, 0 to 1. */
    val hint = remember { Animatable(0f) }
    val step = steps.getOrNull(stepAt)
    val strokes = step?.strokes ?: emptyList()
    val practice = practices.getOrNull(stepAt)
    fun goOn() { if (stepAt < steps.lastIndex) stepAt++ else done = true }
    LaunchedEffect(steps, round, watching) {
        if (layout == null || !watching) return@LaunchedEffect
        if (steps.isEmpty()) return@LaunchedEffect TapSwipeWordStrip.endHow()
        if (TapSwipeDebug.logText && lesson == null) Log.d("TapSwipeWordStrip", "how " + strokes.joinToString(" ") { it.keys + ":" + it.at.joinToString(",") })
        TapSwipeWordStrip.ringAt.intValue = 1
        time.snapTo(-1f)
        delay(300)
        for (i in steps.indices) {
            time.snapTo(-1f)
            stepAt = i
            val s = steps[i]
            if (s.ring != null) {
                delay(500)
                animate(0f, 1f, animationSpec = tween(900)) { v, _ ->
                    TapSwipeWordStrip.rollFinger.floatValue = v
                    TapSwipeWordStrip.rollShift.floatValue = ((v - 0.3f) / 0.5f).coerceIn(0f, 1f)
                }
                TapSwipeWordStrip.rollFinger.floatValue = -1f
                TapSwipeWordStrip.ringAt.intValue = s.ring.lastIndex
                TapSwipeWordStrip.rollShift.floatValue = 0f
            } else {
                val end = s.strokes.maxOf { it.at.last() }
                time.snapTo(0f)
                time.animateTo(end + 0.5f, tween(450 * end + 225, easing = LinearEasing))
                // A press shows as long as a letter; words follow each other quickly, as in typing.
                if (!s.isWord) delay(300)
            }
        }
        delay(700)
        TapSwipeWordStrip.ringAt.intValue = 1
        stepAt = 0
        watching = false
    }
    DisposableEffect(watching) { onDispose { TapSwipeWordStrip.rollFinger.floatValue = -1f; TapSwipeWordStrip.rollShift.floatValue = 0f } }
    LaunchedEffect(touched, watching, done, stepAt) {
        hint.snapTo(0f)
        TapSwipeWordStrip.rollFinger.floatValue = if (watching) TapSwipeWordStrip.rollFinger.floatValue else -1f
        if (watching || done) return@LaunchedEffect
        delay(500)
        while (true) {
            if (step?.ring != null) animate(0f, 1f, animationSpec = tween(900)) { v, _ -> TapSwipeWordStrip.rollFinger.floatValue = v }
            else hint.animateTo(1f, tween(900, easing = LinearEasing))
            TapSwipeWordStrip.rollFinger.floatValue = -1f
            delay(150)
            hint.snapTo(0f)
        }
    }
    val rolledTo = TapSwipeWordStrip.ringAt.intValue
    LaunchedEffect(rolledTo, stepAt, watching) {
        if (!watching && !done && step?.ring != null && rolledTo == step.ring.lastIndex) goOn()
    }
    val mistakes = remember(touched, stepAt, practices) { practices.sumOf { it.mistakes } }
    LaunchedEffect(done) {
        if (!done) return@LaunchedEffect
        if (TapSwipeDebug.logText) Log.d("TapSwipeWordStrip", "practice done, $mistakes mistakes")
        feedback()
        if (lesson != null) return@LaunchedEffect
        delay(700)
        TapSwipeWordStrip.finishHow()
    }
    if (lesson != null && step != null) {
        val shownKeys by remember(steps) { derivedStateOf { floor(time.value).toInt() + 1 } }
        // Read here, so each touch counts again.
        val typed = if (watching) shownKeys else if (touched >= 0) practice!!.next else 0
        val text = if (step.ring != null) step.before.dropLast(step.ring[1].length) + step.ring[rolledTo] else step.text(typed)
        val phase = when {
            done -> TapSwipeWordStrip.Phase.DONE
            watching -> TapSwipeWordStrip.Phase.WATCH
            practice!!.mistakes > 0 && practice.next == 0 -> TapSwipeWordStrip.Phase.AGAIN
            else -> TapSwipeWordStrip.Phase.TRY
        }
        LaunchedEffect(step, text, phase, rolledTo) { TapSwipeWordStrip.showLesson(TapSwipeWordStrip.Lesson(step, text, phase)) }
        LaunchedEffect(stepAt, watching, done) {
            // For the emulator tests: where the thumbs must go, on the screen, and when.
            if (TapSwipeDebug.logText && !watching && !done) Log.d("TapSwipeWordStrip", "try $stepAt " + if (step.ring != null) "roll" else
                strokes.joinToString(" ") { s -> s.keys.indices.joinToString(";") { k -> layout!!.centers.getValue(s.keys[k]).let { p ->
                    "${(p.x + origin!!.x).roundToInt()},${(p.y + origin!!.y).roundToInt()},${s.at[k]}" } } })
        }
    }
    val lettersHidden = remember { DataStoreHelper.getSetting(TapSwipeMasterModeSetting) }
    val measurer = rememberTextMeasurer()
    val letter = suggestionStyleAlternative.copy(color = colors.onSurface).withCustomFont()
    val nowFeedback by rememberUpdatedState(feedback)
    val now by rememberUpdatedState(practices)
    Canvas(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.35f))
        .onGloballyPositioned { origin = it.positionOnScreen() }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) for (c in awaitPointerEvent().changes) {
                    c.consume()
                    val id = c.id.value
                    if (c.changedToDownIgnoreConsumed() && watching && now.isNotEmpty()) {
                        // Who starts typing has seen enough of the demo.
                        watching = false
                        stepAt = 0
                        TapSwipeWordStrip.ringAt.intValue = 1
                    }
                    val p = now.getOrNull(stepAt) ?: continue
                    if (done || steps[stepAt].ring != null) continue
                    if (c.changedToDownIgnoreConsumed()) {
                        nowFeedback()
                        p.down(id, c.position.x, c.position.y)
                    } else if (c.previousPressed) {
                        c.historical.forEach { p.move(id, it.position.x, it.position.y) }
                        p.move(id, c.position.x, c.position.y)
                        if (!c.pressed) p.up(id)
                    }
                    touched++
                    if (p.isDone) goOn()
                }
            }
        }
    ) {
        val centers = layout?.centers ?: return@Canvas
        // The places beside the keys may lie outside the keyboard.
        val edge = 12.dp.toPx()
        fun at(c: Char) = centers.getValue(c).let { Offset(it.x.coerceIn(edge, size.width - edge), it.y.coerceIn(edge, size.height - edge)) }
        // Read here, so each touch draws again.
        val typing = touched >= 0 && !watching
        for ((i, s) in strokes.withIndex()) {
            val color = if (s.left) LeftThumb else RightThumb
            val points = s.keys.map { at(it) }
            if (typing) drawStroke(points, points.size.toFloat(), color.copy(alpha = 0.22f))
            drawStroke(points, if (typing) practice!!.typed(i) else s.shownAt(time.value), color.copy(alpha = 0.7f))
        }
        val next = practice?.next ?: 0
        if (typing && !done && hint.value > 0f) strokes.find { next in it.at }?.let { s ->
            val k = s.at.indexOf(next)
            val color = if (s.left) LeftThumb else RightThumb
            val to = at(s.keys[k])
            if (k == 0) drawCircle(color, (12 + 14 * hint.value).dp.toPx(), to, alpha = 1f - hint.value * 0.8f, style = Stroke(3.dp.toPx()))
            else drawCircle(color, 9.dp.toPx(), lane(at(s.keys[k - 1]), to).let { (a, b) -> a + (b - a) * hint.value })
        }
        // Hidden letters (Master Mode): the ones in the word show over the strokes.
        if (lettersHidden) for (c in strokes.flatMap { it.keys.toList() }.distinct()) if (c.isLetter() || c == '\'') at(c).let { p ->
            val t = measurer.measure(c.toString(), letter)
            drawText(t, topLeft = p - Offset(t.size.width / 2f, t.size.height / 2f))
        }
    }
    // The tour's page says it instead, so the bottom keys stay in view.
    if (lesson != null) return
    Row(Modifier.align(Alignment.BottomCenter).padding(6.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp))
        .background(colors.keyboardSurfaceDim).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 5.dp)) {
            Label(stringResource(when {
                done -> R.string.tapswipe_how_done
                watching -> R.string.tapswipe_how_watch
                mistakes > 0 && practice?.next == 0 -> R.string.tapswipe_how_again
                else -> R.string.tapswipe_how_your_turn
            }), 14, if (done) colors.primary else colors.onSurface)
            Label(TapSwipeHowTo.describe(strokes), 12, colors.onSurfaceVariant)
        }
        if (!watching && !done) TextButton(stringResource(R.string.tapswipe_how_replay), "replay") { round++ }
        if (!done) TextButton(stringResource(R.string.tapswipe_how_cancel), "cancel") { TapSwipeWordStrip.endHow() }
    }
}

@Composable
private fun TextButton(text: String, tag: String, press: () -> Unit) {
    Label(text, 14, LocalKeyboardScheme.current.primary, Modifier.tagged(tag).clip(RoundedCornerShape(8.dp))
        .clickable(role = Role.Button) { press() }.padding(horizontal = 8.dp, vertical = 12.dp))
}

/** How many of the stroke's keys the demo has reached at [time]; 1.5 is half way from the first to the second. */
private fun TapSwipeHowTo.Stroke.shownAt(time: Float): Float {
    if (time < at[0]) return 0f
    val k = at.indexOfLast { it <= time }
    return if (k == at.lastIndex) at.size.toFloat() else k + 1 + (time - at[k]) / (at[k + 1] - at[k])
}

/** The way from [a] to [b], a little to its right: the way back runs beside it, not over it. */
private fun DrawScope.lane(a: Offset, b: Offset): Pair<Offset, Offset> {
    val d = b - a
    val side = Offset(-d.y, d.x) / maxOf(d.getDistance(), 1f) * 6.dp.toPx()
    return a + side to b + side
}

/** The first [shown] keys of a stroke: a tap is a disc, a swipe a line with an arrow on each part. */
private fun DrawScope.drawStroke(points: List<Offset>, shown: Float, color: Color) {
    if (shown <= 0f) return
    if (points.size == 1) return drawCircle(color, 17.dp.toPx(), points[0])
    drawCircle(color, 7.dp.toPx(), points[0])
    val line = Path()
    val arrows = Path()
    for (k in 1 until points.size) {
        val part = (shown - k).coerceIn(0f, 1f)
        if (part == 0f) break
        val (a, b) = lane(points[k - 1], points[k])
        if (k == 1) line.moveTo(a.x, a.y) else line.lineTo(a.x, a.y)
        val to = a + (b - a) * part
        line.lineTo(to.x, to.y)
        // Near the end of its part, so the arrows of a way there and back stay apart.
        if (part < 0.75f) continue
        val along = (b - a) / maxOf((b - a).getDistance(), 1f) * 5.dp.toPx()
        val across = Offset(-along.y, along.x)
        val tip = a + (b - a) * 0.7f + along / 2f
        (tip - along + across).let { arrows.moveTo(it.x, it.y) }
        arrows.lineTo(tip.x, tip.y)
        (tip - along - across).let { arrows.lineTo(it.x, it.y) }
    }
    drawPath(line, color, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(arrows, Color.White.copy(alpha = color.alpha), style = Stroke(2.5f.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private class KeyLayout(val centers: Map<Char, TapSwipePractice.Point>, val keyWidth: Float, val keyHeight: Float)

/** The middle of each letter key on the screen, from [origin], the other keys and places of [TapSwipeScript], and the size of a key. */
private fun keyLayout(origin: Offset): KeyLayout? {
    val view = KeyboardSwitcher.getInstance().mainKeyboardView ?: return null
    val keys = view.keyboard?.sortedKeys ?: return null
    val size = keys.firstOrNull { Character.isLetter(it.code) } ?: return KeyLayout(emptyMap(), 1f, 1f)
    val w = size.width.toFloat()
    val h = size.height.toFloat()
    val screen = IntArray(2).also { view.getLocationOnScreen(it) }
    val all = HashMap<Char, TapSwipePractice.Point>()
    fun place(k: Key) = TapSwipePractice.Point(screen[0] + view.paddingLeft + k.x + k.width / 2f - origin.x,
        screen[1] + view.paddingTop + k.y + k.height / 2f - origin.y, maxOf(0f, (k.width - w) / 2))
    keys.filter { it.code > 32 }.forEach { all[Character.toLowerCase(it.code.toChar())] = place(it).copy(slack = 0f) }
    fun key(code: Int, name: Char) = keys.firstOrNull { it.code == code }?.let { k -> place(k).also { all[name] = it } }
    key(Constants.CODE_SHIFT, TapSwipeScript.SHIFT)
    key(Constants.CODE_DELETE, TapSwipeScript.DELETE)?.let { all[TapSwipeScript.DELETE_UP] = it.copy(y = it.y - h) }
    key(Constants.CODE_SPACE, TapSwipeScript.SPACE)?.let { space ->
        all[TapSwipeScript.SPACE_DOWN] = space.copy(y = space.y + h)
        all['c']?.let { c -> all[TapSwipeScript.COMMA_END] = c.copy(y = space.y, slack = w / 2) }
    }
    key(Constants.CODE_ENTER, TapSwipeScript.ENTER)?.let { enter ->
        EnterFlicks.SLOT_ORDER.forEachIndexed { i, d ->
            val across = if ("East" in d.name) 1 else if ("West" in d.name) -1 else 0
            val down = if ("South" in d.name) 1 else if ("North" in d.name) -1 else 0
            all[TapSwipeScript.enterOut(i)] = TapSwipePractice.Point(enter.x + across * (enter.slack + w), enter.y + down * h, if (across == 0) enter.slack else 0f)
        }
    }
    return KeyLayout(all, w, h)
}
