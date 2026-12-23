package org.futo.inputmethod.latin.uix.settings.pages

import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.navigation.NavHostController
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.futo.inputmethod.keyboard.KeyboardSwitcher
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.TapSwipeAdaptiveGeometrySetting
import org.futo.inputmethod.latin.TapSwipeApostropheKeySetting
import org.futo.inputmethod.latin.TapSwipeBackspaceSwipeUpSetting
import org.futo.inputmethod.latin.TapSwipeEnterFlickMapSetting
import org.futo.inputmethod.latin.TapSwipeEnterFlicksSetting
import org.futo.inputmethod.latin.TapSwipeMasterModeSetting
import org.futo.inputmethod.latin.TapSwipeModeSetting
import org.futo.inputmethod.latin.TapSwipeNintypeGesturesSetting
import org.futo.inputmethod.latin.TapSwipeSpacelessSetting
import org.futo.inputmethod.latin.TapSwipeWordStripSetting
import org.futo.inputmethod.latin.TapSwipeWordTrailsSetting
import org.futo.inputmethod.latin.tapswipe.EnterFlickCatalog
import org.futo.inputmethod.latin.tapswipe.EnterFlicks
import org.futo.inputmethod.latin.tapswipe.TapSwipeHowTo
import org.futo.inputmethod.latin.tapswipe.TapSwipeScript
import org.futo.inputmethod.latin.tapswipe.TapSwipeTour
import org.futo.inputmethod.latin.tapswipe.TapSwipeTour.Feature
import org.futo.inputmethod.latin.tapswipe.TapSwipeTour.Lesson
import org.futo.inputmethod.latin.tapswipe.TapSwipeWordStrip
import org.futo.inputmethod.latin.uix.dataStore
import org.futo.inputmethod.latin.uix.setSetting
import org.futo.inputmethod.latin.uix.settings.ScreenTitle
import org.futo.inputmethod.latin.uix.settings.ScrollableList
import org.futo.inputmethod.latin.uix.settings.useDataStoreValue
import org.futo.inputmethod.latin.uix.tagged
import org.futo.inputmethod.latin.uix.theme.Typography

private fun settingOf(f: Feature) = when (f) {
    Feature.MODE -> TapSwipeModeSetting
    Feature.TRAILS -> TapSwipeWordTrailsSetting
    Feature.SPACELESS -> TapSwipeSpacelessSetting
    Feature.STRIP -> TapSwipeWordStripSetting
    Feature.BACKSPACE_UP -> TapSwipeBackspaceSwipeUpSetting
    Feature.COMMA -> TapSwipeNintypeGesturesSetting
    Feature.APOSTROPHE -> TapSwipeApostropheKeySetting
    Feature.ENTER -> TapSwipeEnterFlicksSetting
    Feature.GEOMETRY -> TapSwipeAdaptiveGeometrySetting
    Feature.MASTER -> TapSwipeMasterModeSetting
}

/** Title, what it is, why it is worth turning on. */
private class Words(@StringRes val title: Int, @StringRes val what: Int, @StringRes val why: Int)

private fun wordsOf(f: Feature) = when (f) {
    Feature.MODE -> Words(R.string.tapswipe_ask_mode, R.string.tapswipe_ask_mode_what, R.string.tapswipe_ask_mode_why)
    Feature.TRAILS -> Words(R.string.tapswipe_ask_trails, R.string.tapswipe_ask_trails_what, R.string.tapswipe_ask_trails_why)
    Feature.SPACELESS -> Words(R.string.tapswipe_ask_spaceless, R.string.tapswipe_ask_spaceless_what, R.string.tapswipe_ask_spaceless_why)
    Feature.STRIP -> Words(R.string.tapswipe_ask_strip, R.string.tapswipe_ask_strip_what, R.string.tapswipe_ask_strip_why)
    Feature.BACKSPACE_UP -> Words(R.string.tapswipe_ask_backspace, R.string.tapswipe_ask_backspace_what, R.string.tapswipe_ask_backspace_why)
    Feature.COMMA -> Words(R.string.tapswipe_ask_comma, R.string.tapswipe_ask_comma_what, R.string.tapswipe_ask_comma_why)
    Feature.APOSTROPHE -> Words(R.string.tapswipe_ask_apostrophe, R.string.tapswipe_ask_apostrophe_what, R.string.tapswipe_ask_apostrophe_why)
    Feature.ENTER -> Words(R.string.tapswipe_ask_enter, R.string.tapswipe_ask_enter_what, R.string.tapswipe_ask_enter_why)
    Feature.GEOMETRY -> Words(R.string.tapswipe_ask_geometry, R.string.tapswipe_ask_geometry_what, R.string.tapswipe_ask_geometry_why)
    Feature.MASTER -> Words(R.string.tapswipe_ask_master, R.string.tapswipe_ask_master_what, R.string.tapswipe_ask_master_why)
}

@StringRes private fun titleOf(lesson: Lesson) = when (lesson) {
    Lesson.MIX -> R.string.tapswipe_lesson_mix
    Lesson.TWO -> R.string.tapswipe_lesson_two
    Lesson.DURING -> R.string.tapswipe_lesson_during
    Lesson.SENTENCE -> R.string.tapswipe_lesson_sentence
    Lesson.ROLL -> R.string.tapswipe_lesson_roll
    Lesson.BACKSPACE -> R.string.tapswipe_lesson_backspace
    Lesson.BACKSPACE_UP -> R.string.tapswipe_lesson_backspace_up
    Lesson.CAPITAL -> R.string.tapswipe_lesson_capital
    Lesson.PECK -> R.string.tapswipe_lesson_peck
    Lesson.COMMA -> R.string.tapswipe_lesson_comma
    Lesson.APOSTROPHE -> R.string.tapswipe_lesson_apostrophe
    Lesson.ENTER -> R.string.tapswipe_lesson_enter
}

@StringRes private fun textOf(lesson: Lesson) = when (lesson) {
    Lesson.MIX -> R.string.tapswipe_lesson_mix_text
    Lesson.TWO -> R.string.tapswipe_lesson_two_text
    Lesson.DURING -> R.string.tapswipe_lesson_during_text
    Lesson.SENTENCE -> R.string.tapswipe_lesson_sentence_text
    Lesson.ROLL -> R.string.tapswipe_lesson_roll_text
    Lesson.BACKSPACE -> R.string.tapswipe_lesson_backspace_text
    Lesson.BACKSPACE_UP -> R.string.tapswipe_lesson_backspace_up_text
    Lesson.CAPITAL -> R.string.tapswipe_lesson_capital_text
    Lesson.PECK -> R.string.tapswipe_lesson_peck_text
    Lesson.COMMA -> R.string.tapswipe_lesson_comma_text
    Lesson.APOSTROPHE -> R.string.tapswipe_lesson_apostrophe_text
    Lesson.ENTER -> R.string.tapswipe_lesson_enter_text
}

/**
 * The tour: asks about one feature at a time, with an animation, and teaches those the user turns on.
 * Order and rules: [TapSwipeTour].
 */
@Composable
fun TapSwipeTutorialScreen(navController: NavHostController) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    var index by rememberSaveable { mutableIntStateOf(0) }
    val page = TapSwipeTour.PAGES.getOrNull(index)
    /** Writes the [answer] to this page's question, if any, then goes on, or [back]. */
    fun turn(back: Boolean = false, answer: Boolean? = null) {
        val from = index
        scope.launch {
            page?.ask?.let { if (answer != null) context.setSetting(settingOf(it), answer) }
            // From the store: the cache behind getSetting may not have the answer yet.
            val stored = context.dataStore.data.first()
            val isOn = { f: Feature -> settingOf(f).let { stored[it.key] ?: it.default } }
            // Two quick taps on one button turn one page.
            if (index == from) index = if (back) TapSwipeTour.previous(from, isOn) else TapSwipeTour.next(from, isOn)
        }
    }
    val next = { turn() }
    val back = { turn(back = true) }
    // Typing belongs to the lessons only.
    LaunchedEffect(index) {
        if (page?.lesson == null && page?.free != true) (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(view.windowToken, 0)
    }
    ScrollableList {
        ScreenTitle(stringResource(R.string.tapswipe_tutorial_title), showBack = true, navController)
        LinearProgressIndicator(progress = { index / TapSwipeTour.PAGES.size.toFloat() },
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when {
                page == null -> {
                    Title(R.string.tapswipe_tutorial_done)
                    Body(stringResource(R.string.tapswipe_tutorial_done_text))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { navController.navigateUp() }) { Text(stringResource(R.string.tapswipe_word_menu_done)) }
                        OutlinedButton(onClick = { index = 0 }) { Text(stringResource(R.string.tapswipe_tutorial_again)) }
                    }
                }
                page.ask != null -> Ask(page.ask, if (index > 0) back else null) { turn(answer = it) }
                page.assign -> {
                    Title(R.string.tapswipe_assign_title)
                    Body(stringResource(R.string.tapswipe_assign_text))
                    EnterFlickGrid()
                    Buttons(done = true, next, back)
                }
                page.free -> FreePage(next, back)
                // One composition for all lessons in a row, so the keyboard stays open between them.
                else -> LessonPage(page.lesson!!, next, back)
            }
        }
    }
}

@Composable private fun Title(@StringRes text: Int) = Text(stringResource(text), style = Typography.Heading.Medium)
@Composable private fun Body(text: String) = Text(text, style = Typography.Body.RegularMl)

@Composable
private fun Ask(feature: Feature, back: (() -> Unit)?, answer: (Boolean) -> Unit) {
    val words = wordsOf(feature)
    val isOn = useDataStoreValue(settingOf(feature))
    Title(words.title)
    key(feature) { TapSwipeTourArt(feature) }
    Body(stringResource(words.what))
    Text(stringResource(words.why), style = Typography.Body.RegularMl, color = MaterialTheme.colorScheme.primary)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        val yes: @Composable () -> Unit = { Text(stringResource(if (isOn) R.string.tapswipe_ask_keep else R.string.tapswipe_ask_yes)) }
        val no: @Composable () -> Unit = { Text(stringResource(if (isOn) R.string.tapswipe_ask_off else R.string.tapswipe_ask_no)) }
        // The filled button is the one we recommend.
        if (feature == Feature.MASTER && !isOn) {
            Button(onClick = { answer(false) }, modifier = Modifier.tagged("tour-no")) { no() }
            OutlinedButton(onClick = { answer(true) }, modifier = Modifier.tagged("tour-yes")) { yes() }
        } else {
            Button(onClick = { answer(true) }, modifier = Modifier.tagged("tour-yes")) { yes() }
            OutlinedButton(onClick = { answer(false) }, modifier = Modifier.tagged("tour-no")) { no() }
        }
        back?.let { TextButton(onClick = it) { Text(stringResource(R.string.tapswipe_tutorial_back)) } }
    }
}

@Composable
private fun Buttons(done: Boolean, next: () -> Unit, back: () -> Unit, more: @Composable () -> Unit = {}) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (done) Button(onClick = next, modifier = Modifier.tagged("tour-next")) { Text(stringResource(R.string.tapswipe_tutorial_next)) }
        else OutlinedButton(onClick = next, modifier = Modifier.tagged("tour-skip")) { Text(stringResource(R.string.tapswipe_tutorial_skip)) }
        more()
        TextButton(onClick = back) { Text(stringResource(R.string.tapswipe_tutorial_back)) }
    }
}

/** The keys and places of a step in words: "Right taps p, left swipes a-r-t-y", or what to press. */
@Composable
private fun hintOf(step: TapSwipeScript.Step): String {
    val keys = step.strokes.firstOrNull()?.keys ?: return stringResource(R.string.tapswipe_do_roll)
    return when {
        keys.last() == TapSwipeScript.SHIFT -> stringResource(R.string.tapswipe_do_shift)
        keys.last() == TapSwipeScript.SPACE -> stringResource(R.string.tapswipe_do_space)
        keys.last() == TapSwipeScript.DELETE -> stringResource(R.string.tapswipe_do_backspace)
        keys.last() == TapSwipeScript.DELETE_UP -> stringResource(R.string.tapswipe_do_backspace_up)
        keys.last() == TapSwipeScript.SPACE_DOWN -> stringResource(R.string.tapswipe_do_peck)
        keys.last() == TapSwipeScript.COMMA_END -> stringResource(R.string.tapswipe_do_comma)
        keys.first() == TapSwipeScript.ENTER -> stringResource(R.string.tapswipe_do_enter)
        else -> TapSwipeHowTo.describe(step.strokes)
    }
}

/** One message of the chat. [mine]: at the right, in color. */
@Composable
private fun Bubble(mine: Boolean, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Box(Modifier.widthIn(max = 280.dp)
            .clip(RoundedCornerShape(18.dp, 18.dp, if (mine) 4.dp else 18.dp, if (mine) 18.dp else 4.dp))
            .background(if (mine) colors.primaryContainer else colors.surfaceVariant).padding(horizontal = 14.dp, vertical = 10.dp)) { content() }
    }
}

private fun showKeyboard(et: EditText) {
    et.requestFocus()
    (et.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(et, 0)
}

/** The field asks for no learning, so nothing typed in the tour changes the user's words. */
private fun tourField(context: Context) = EditText(context).apply {
    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT or
        InputType.TYPE_TEXT_FLAG_MULTI_LINE
    imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_FULLSCREEN
}

/**
 * One lesson: a friend's message, and the reply the user types on the real keys as the player of "Show me
 * how" shows it ([TapSwipeWordStrip.teach]). The reply grows here with each stroke.
 */
@Composable
private fun LessonPage(lesson: Lesson, next: () -> Unit, back: () -> Unit) {
    // Holds the keyboard open. The player takes the strokes, so it stays empty and out of sight.
    var field by remember { mutableStateOf<EditText?>(null) }
    val now = TapSwipeWordStrip.lesson.value
    val spaces = !useDataStoreValue(TapSwipeSpacelessSetting)
    val signs = useDataStoreValue(TapSwipeEnterFlickMapSetting)
    val steps = remember(lesson, spaces, signs) {
        val sign = EnterFlicks.parse(signs, EnterFlickCatalog.KNOWN_IDS).let { map ->
            EnterFlicks.SLOT_ORDER.withIndex().firstNotNullOfOrNull { (i, d) -> EnterFlickCatalog.option(map[d])?.text?.let { i to it } } }
        lesson.steps(sign, spaces)
    }
    /** Stays true once reached: watching it again must not take it away. */
    var done by remember(lesson) { mutableStateOf(false) }
    var started by remember(lesson) { mutableStateOf(false) }
    var asked by remember(lesson) { mutableIntStateOf(0) }
    if (started && now?.phase == TapSwipeWordStrip.Phase.DONE) done = true
    LaunchedEffect(steps, field, asked) {
        val et = field ?: return@LaunchedEffect
        started = false
        TapSwipeWordStrip.endLesson()
        // The window takes its focus after the first frame; an earlier request is dropped.
        delay(300)
        showKeyboard(et)
        for (i in 0 until 50) {
            if (KeyboardSwitcher.getInstance().mainKeyboardView?.isShown == true) break
            delay(100)
        }
        delay(400)
        TapSwipeWordStrip.teach(steps)
        started = true
    }
    DisposableEffect(Unit) { onDispose { TapSwipeWordStrip.endLesson() } }

    val colors = MaterialTheme.colorScheme
    Title(titleOf(lesson))
    Body(stringResource(textOf(lesson)))
    Bubble(mine = false) { Text(lesson.said, style = Typography.Body.RegularMl, color = colors.onSurfaceVariant) }
    val goal = steps.last().after
    val shown = now?.text ?: steps.first().before
    // The rest of the reply waits in grey, unless the text went another way (a slip to take back).
    val rest = if (goal.startsWith(shown)) goal.drop(shown.length) else ""
    Bubble(mine = true) {
        Text(buildAnnotatedString {
            append(shown)
            withStyle(SpanStyle(color = colors.onPrimaryContainer.copy(alpha = 0.35f))) { append(rest) }
        }, style = Typography.Heading.Medium, color = colors.onPrimaryContainer)
    }
    val phase = if (started) now?.phase else TapSwipeWordStrip.Phase.WATCH
    Text(stringResource(when (phase) {
        TapSwipeWordStrip.Phase.WATCH -> R.string.tapswipe_how_watch
        TapSwipeWordStrip.Phase.TRY -> R.string.tapswipe_how_your_turn
        TapSwipeWordStrip.Phase.AGAIN -> R.string.tapswipe_how_again
        TapSwipeWordStrip.Phase.DONE -> R.string.tapswipe_lesson_right
        null -> R.string.tapswipe_lesson_closed
    }), style = Typography.Heading.Medium, color = if (phase == TapSwipeWordStrip.Phase.WATCH) colors.onSurface else colors.primary)
    // Two lines at least, so the buttons stay in place from step to step.
    Text(if (phase == TapSwipeWordStrip.Phase.DONE || phase == null) "" else hintOf(now?.step ?: steps.first()),
        style = Typography.Body.RegularMl, minLines = 2)
    Buttons(done, next, back) {
        TextButton(onClick = { asked++ }) { Text(stringResource(R.string.tapswipe_tutorial_show)) }
    }
    AndroidView(factory = { ctx -> tourField(ctx).apply { isCursorVisible = false; background = null; field = this } },
        modifier = Modifier.size(1.dp).alpha(0f))
}

/** The last page: the user types a reply of their own, with nothing shown. */
@Composable
private fun FreePage(next: () -> Unit, back: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var field by remember { mutableStateOf<EditText?>(null) }
    LaunchedEffect(field) { field?.let { delay(300); showKeyboard(it) } }
    Title(R.string.tapswipe_free_title)
    Body(stringResource(R.string.tapswipe_free_text))
    Bubble(mine = false) { Text(TapSwipeTour.LAST_SAID, style = Typography.Body.RegularMl, color = colors.onSurfaceVariant) }
    val ink = colors.onPrimaryContainer.toArgb()
    Bubble(mine = true) {
        AndroidView(factory = { ctx -> tourField(ctx).apply {
            background = null
            textSize = 20f
            setHint(R.string.tapswipe_free_hint)
            field = this
        } }, update = { it.setTextColor(ink); it.setHintTextColor(ink and 0xFFFFFF or 0x66000000) }, modifier = Modifier.fillMaxWidth())
    }
    Buttons(done = true, next, back)
}
