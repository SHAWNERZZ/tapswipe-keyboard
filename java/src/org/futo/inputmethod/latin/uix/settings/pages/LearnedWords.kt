package org.futo.inputmethod.latin.uix.settings.pages

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.futo.inputmethod.latin.tapswipe.LearnedHistory
import org.futo.inputmethod.latin.tapswipe.LearnedHistoryReader
import org.futo.inputmethod.latin.tapswipe.TapSwipePersonal
import org.futo.inputmethod.latin.uix.settings.ScreenTitle
import java.io.File

/**
 * "Learned from your typing": the words and word pairs the keyboard has counted, as bar lists, and
 * for one word a flow of the words typed before and after it. Read-only. Added 2026-11-16.
 */

/** The last history read, shared by the list and the word screens so a tap does not reread it. */
private object LearnedHistoryCache {
    var folder: String? = null
    var history: LearnedHistory? = null
}

@Composable
private fun rememberLearnedHistory(folder: File?, reload: Int): LearnedHistory? {
    val context = LocalContext.current
    val state by produceState<LearnedHistory?>(
        LearnedHistoryCache.history.takeIf { LearnedHistoryCache.folder == folder?.name }, folder, reload
    ) {
        if (folder == null) { value = null; return@produceState }
        value = withContext(Dispatchers.IO) {
            try {
                LearnedHistoryReader.read(context, folder)
            } catch (t: Throwable) {
                android.util.Log.e("LearnedWords", "could not read ${folder.name}", t)
                null
            } ?: LearnedHistory(folder.name, emptyList(), emptyList(), failed = true)
        }
        LearnedHistoryCache.folder = folder.name
        LearnedHistoryCache.history = value
    }
    return state
}

/** One horizontal bar: [fraction] of the width, the accent color on a faint track. */
@Composable
private fun CountBar(fraction: Float, modifier: Modifier = Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceVariant
    Box(modifier.height(8.dp).clip(RoundedCornerShape(4.dp)).background(track)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0.02f, 1f)).height(8.dp)
            .clip(RoundedCornerShape(4.dp)).background(accent))
    }
}

@Composable
private fun CountRow(label: String, count: Int, max: Int, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, Modifier.weight(0.42f), style = MaterialTheme.typography.bodyLarge,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        CountBar(count.toFloat() / max.coerceAtLeast(1), Modifier.weight(0.46f))
        Text(count.toString(), Modifier.weight(0.12f).padding(start = 8.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
private fun StatTile(value: String, label: String, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Muted(text: String) {
    Text(text, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun wordRoute(word: String) = "learnedWord/" + Uri.encode(word)

@Composable
fun LearnedWordsScreen(navController: NavHostController) {
    val context = LocalContext.current
    val folders = remember { LearnedHistoryReader.folders(context) }
    var folderIndex by remember { mutableIntStateOf(0) }
    val folder = folders.getOrNull(folderIndex)
    var reload by remember { mutableIntStateOf(0) }
    val history = rememberLearnedHistory(folder, reload)
    var tab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var shown by remember { mutableIntStateOf(100) }

    LazyColumn {
        item {
            ScreenTitle("Learned from your typing", showBack = true, navController = navController)
            Muted("The keyboard counts each word you type, and which word came right before it. " +
                "Words you type often win close calls when you swipe. A word you delete before typing " +
                "the next one gives its use back. Tap a word to see what you type around it.")
            Muted("New words show up here a few seconds after you leave the text box you typed them in.")
        }
        if (folders.size > 1) item {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                folders.forEachIndexed { i, f ->
                    FilterChip(selected = i == folderIndex, onClick = { folderIndex = i; shown = 100 },
                        label = { Text(LearnedHistoryReader.localeOf(f)?.displayName ?: f.name) })
                }
            }
        }
        if (folder == null) {
            item { Muted("Nothing learned yet. Type a few words, then come back.") }
            return@LazyColumn
        }
        if (history == null) {
            item { Muted("Reading…") }
            return@LazyColumn
        }
        if (history.failed) {
            item {
                Muted("Could not read what the keyboard learned. It may have been saving.")
                TextButton(onClick = { reload++ }, Modifier.padding(horizontal = 8.dp)) { Text("Try again") }
            }
            return@LazyColumn
        }
        item {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("%,d".format(history.words.size), "words", Modifier.weight(1f))
                StatTile("%,d".format(history.pairs.size), "word pairs", Modifier.weight(1f))
                StatTile("%,d".format(history.totalUses), "uses", Modifier.weight(1f))
            }
            TabRow(selectedTabIndex = tab) {
                val off = MaterialTheme.colorScheme.onSurfaceVariant
                Tab(selected = tab == 0, onClick = { tab = 0; shown = 100 }, text = { Text("Words") },
                    unselectedContentColor = off)
                Tab(selected = tab == 1, onClick = { tab = 1; shown = 100 }, text = { Text("Word pairs") },
                    unselectedContentColor = off)
            }
            OutlinedTextField(
                value = query, onValueChange = { query = it; shown = 100 }, singleLine = true,
                label = { Text("Search") }, modifier = Modifier.fillMaxWidth().padding(16.dp)
            )
        }
        val q = query.trim().lowercase()
        if (tab == 0) {
            val list = history.words.filter { q.isEmpty() || it.word.lowercase().contains(q) }
            val max = history.words.firstOrNull()?.count ?: 1
            items(list.take(shown)) { e ->
                CountRow(e.word, e.count, max) { navController.navigate(wordRoute(e.word)) }
            }
            if (list.isEmpty()) item { Muted("No word matches.") }
            if (list.size > shown) item {
                TextButton(onClick = { shown += 200 }, Modifier.padding(horizontal = 8.dp)) {
                    Text("Show more (${list.size - shown} left)")
                }
            }
        } else {
            val list = history.pairs.filter {
                q.isEmpty() || it.first.lowercase().contains(q) || it.second.lowercase().contains(q)
            }
            val max = history.pairs.firstOrNull()?.count ?: 1
            items(list.take(shown)) { p ->
                CountRow("${p.first} ${p.second}", p.count, max) { navController.navigate(wordRoute(p.first)) }
            }
            if (list.isEmpty()) item { Muted("No word pair matches.") }
            if (list.size > shown) item {
                TextButton(onClick = { shown += 200 }, Modifier.padding(horizontal = 8.dp)) {
                    Text("Show more (${list.size - shown} left)")
                }
            }
        }
        item { Spacer(Modifier.height(32.dp)) }
    }
}

/** How many neighbours the flow shows on each side. The lists below show all of them. */
private const val FLOW_ROWS = 6

/**
 * The words typed before [word] on the left, the words typed after it on the right, joined to it
 * by bands as wide as their counts. Tapping a side word opens that word.
 */
@Composable
private fun WordFlow(
    word: String, before: List<LearnedHistory.Pair>, after: List<LearnedHistory.Pair>,
    onOpen: (String) -> Unit
) {
    val left = before.take(FLOW_ROWS)
    val right = after.take(FLOW_ROWS)
    val rows = maxOf(left.size, right.size, 1)
    val rowHeight = 40.dp
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    // A solid band color, so crossing bands do not add up to a brighter spot that reads as data.
    val accent = androidx.compose.ui.graphics.lerp(MaterialTheme.colorScheme.surface,
        MaterialTheme.colorScheme.primary, 0.55f)
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val pill = MaterialTheme.colorScheme.primaryContainer
    val onPill = MaterialTheme.colorScheme.onPrimaryContainer
    val max = (left + right).maxOfOrNull { it.count } ?: 1
    val labelStyle = TextStyle(fontSize = 14.sp, color = ink)
    val countStyle = TextStyle(fontSize = 12.sp, color = muted)
    val centerStyle = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = onPill)

    Canvas(
        Modifier.fillMaxWidth().height(rowHeight * rows + 16.dp).padding(horizontal = 16.dp)
            .pointerInput(left, right) {
                detectTapGestures { pos ->
                    val rowPx = with(density) { rowHeight.toPx() }
                    val i = ((pos.y - with(density) { 8.dp.toPx() }) / rowPx).toInt()
                    val side = if (pos.x < size.width / 3f) left else if (pos.x > size.width * 2f / 3f) right else null
                    side?.getOrNull(i)?.let { onOpen(if (side === left) it.first else it.second) }
                }
            }
    ) {
        val rowPx = rowHeight.toPx()
        val top = 8.dp.toPx()
        val colW = size.width * 0.30f
        val cx = size.width / 2f
        val cy = top + rowPx * rows / 2f
        val center = measurer.measure(word, centerStyle)
        val pillW = center.size.width + 24.dp.toPx()
        val pillH = center.size.height + 12.dp.toPx()
        val minW = 2.dp.toPx()
        val maxW = 14.dp.toPx()
        fun width(count: Int) = minW + (maxW - minW) * count / max.toFloat()
        fun band(fromX: Float, fromY: Float, toX: Float, toY: Float, w: Float) {
            val path = Path().apply {
                moveTo(fromX, fromY)
                cubicTo((fromX + toX) / 2f, fromY, (fromX + toX) / 2f, toY, toX, toY)
            }
            drawPath(path, accent, style = Stroke(width = w))
        }
        // Where each band meets the center word: stacked by width with a 2 dp gap, top row on top,
        // so the bands fan in side by side instead of piling onto one point.
        val gap = 2.dp.toPx()
        fun arrivals(list: List<LearnedHistory.Pair>): List<Float> {
            val widths = list.map { width(it.count) }
            val total = widths.sum() + gap * (widths.size - 1).coerceAtLeast(0)
            var y = cy - total / 2f
            return widths.map { w -> (y + w / 2f).also { y += w + gap } }
        }
        val leftIn = arrivals(left)
        val rightIn = arrivals(right)
        left.forEachIndexed { i, p ->
            val y = top + rowPx * (i + 0.5f)
            band(colW, y, cx - pillW / 2f, leftIn[i], width(p.count))
            val label = measurer.measure(p.first, labelStyle, maxLines = 1, softWrap = false,
                overflow = TextOverflow.Ellipsis, constraints = androidx.compose.ui.unit.Constraints(maxWidth = (colW - 4.dp.toPx()).toInt()))
            val count = measurer.measure(p.count.toString(), countStyle)
            drawText(label, topLeft = Offset(colW - 4.dp.toPx() - label.size.width, y - label.size.height + 2.dp.toPx()))
            drawText(count, topLeft = Offset(colW - 4.dp.toPx() - count.size.width, y + 1.dp.toPx()))
        }
        right.forEachIndexed { i, p ->
            val y = top + rowPx * (i + 0.5f)
            band(cx + pillW / 2f, rightIn[i], size.width - colW, y, width(p.count))
            val label = measurer.measure(p.second, labelStyle, maxLines = 1, softWrap = false,
                overflow = TextOverflow.Ellipsis, constraints = androidx.compose.ui.unit.Constraints(maxWidth = (colW - 4.dp.toPx()).toInt()))
            val count = measurer.measure(p.count.toString(), countStyle)
            drawText(label, topLeft = Offset(size.width - colW + 4.dp.toPx(), y - label.size.height + 2.dp.toPx()))
            drawText(count, topLeft = Offset(size.width - colW + 4.dp.toPx(), y + 1.dp.toPx()))
        }
        drawRoundRect(pill, topLeft = Offset(cx - pillW / 2f, cy - pillH / 2f), size = Size(pillW, pillH),
            cornerRadius = CornerRadius(pillH / 2f))
        drawText(center, topLeft = Offset(cx - center.size.width / 2f, cy - center.size.height / 2f))
    }
}

@Composable
fun LearnedWordScreen(navController: NavHostController, word: String) {
    val history = LearnedHistoryCache.history
    LazyColumn {
        item { ScreenTitle(word, showBack = true, navController = navController) }
        if (history == null) {
            item { Muted("Open this from \"Learned from your typing\".") }
            return@LazyColumn
        }
        val entry = history.entry(word)
        val count = entry?.count ?: 0
        val before = history.typedBefore(word)
        val after = history.typedAfter(word)
        item {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("%,d".format(count), if (count == 1) "use" else "uses", Modifier.weight(1f))
                val strength = TapSwipePersonal.strength(count)
                StatTile("%.0f%%".format(strength * 100), "of the full typing bonus", Modifier.weight(1f))
            }
            Muted("The bonus is full at ${TapSwipePersonal.FULL_COUNT} uses. It helps this word win close calls " +
                "against words you type less.")
        }
        if (before.isEmpty() && after.isEmpty()) {
            item { Muted("No word pairs with this word yet.") }
        } else {
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text("Typed before", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Typed after", style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                WordFlow(word, before, after) { navController.navigate(wordRoute(it)) }
            }
        }
        if (after.isNotEmpty()) {
            item { SectionLabel("Typed after “$word”") }
            items(after) { p -> CountRow(p.second, p.count, after.first().count) { navController.navigate(wordRoute(p.second)) } }
        }
        if (before.isNotEmpty()) {
            item { SectionLabel("Typed before “$word”") }
            items(before) { p -> CountRow(p.first, p.count, before.first().count) { navController.navigate(wordRoute(p.first)) } }
        }
        item { Spacer(Modifier.height(32.dp)) }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}
