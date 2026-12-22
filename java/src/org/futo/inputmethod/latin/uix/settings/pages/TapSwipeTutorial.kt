package org.futo.inputmethod.latin.uix.settings.pages

import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.widget.doAfterTextChanged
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
        if (page?.lesson == null) (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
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

/**
 * One lesson, done on the real keyboard: the practice of "Show me how", or a text in the field. The
 * field asks for no learning, so nothing typed here changes the user's words.
 */
@Composable
private fun LessonPage(lesson: Lesson, next: () -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    var field by remember { mutableStateOf<EditText?>(null) }
    var typed by remember { mutableStateOf("") }
    val practiced = TapSwipeWordStrip.practiced.intValue
    val rolled = TapSwipeWordStrip.rolled.intValue
    val practicedBefore = remember(lesson) { practiced }
    val rolledBefore = remember(lesson) { rolled }
    val signs = useDataStoreValue(TapSwipeEnterFlickMapSetting).let { map ->
        remember(map) { EnterFlicks.parse(map, EnterFlickCatalog.KNOWN_IDS).values.mapNotNull { EnterFlickCatalog.option(it)?.text } } }
    /** Stays true once reached: typing on must not take the lesson away again. */
    var done by remember(lesson) { mutableStateOf(false) }
    /** The field holds this lesson's text, not that of the lesson before. */
    var ready by remember(lesson) { mutableStateOf(false) }
    var hadWord by remember(lesson) { mutableStateOf(false) }
    if (ready && !hadWord && typed.trim().length > 1) hadWord = true
    if (ready && !done && when {
            lesson.practice != null -> practiced > practicedBefore
            lesson == Lesson.ROLL -> rolled > rolledBefore
            lesson == Lesson.BACKSPACE -> hadWord && typed.isBlank()
            lesson == Lesson.ENTER -> signs.any { it in typed }
            else -> lesson.reached(typed)
        }) done = true

    var asked by remember(lesson) { mutableIntStateOf(0) }
    LaunchedEffect(lesson, field, asked) {
        val et = field ?: return@LaunchedEffect
        TapSwipeWordStrip.endPractice()
        if (asked == 0) {
            et.setText(lesson.start)
            et.setSelection(et.length())
            ready = true
        }
        // The window takes its focus after the first frame; an earlier request is dropped.
        delay(300)
        et.requestFocus()
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(et, 0)
        val word = lesson.practice ?: return@LaunchedEffect
        for (i in 0 until 50) {
            if (KeyboardSwitcher.getInstance().mainKeyboardView?.isShown == true) break
            delay(100)
        }
        delay(400)
        TapSwipeWordStrip.practice(word)
    }
    DisposableEffect(Unit) { onDispose { TapSwipeWordStrip.endPractice() } }

    val ink = MaterialTheme.colorScheme.onSurface
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Title(titleOf(lesson))
        if (done) Text("✓", style = Typography.Heading.Medium, color = MaterialTheme.colorScheme.primary)
    }
    Body(stringResource(textOf(lesson)))
    lesson.prompt?.let {
        Text(it, style = Typography.Heading.Medium, modifier = Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)).padding(12.dp))
    }
    AndroidView(factory = { ctx ->
        EditText(ctx).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_FULLSCREEN
            maxLines = 1
            setTextColor(ink.toArgb())
            doAfterTextChanged { typed = it?.toString() ?: "" }
            field = this
        }
    }, modifier = Modifier.fillMaxWidth())
    Buttons(done, next, back) {
        if (lesson.practice != null) TextButton(onClick = { asked++ }) { Text(stringResource(R.string.tapswipe_tutorial_show)) }
    }
}
