package org.futo.inputmethod.latin.tapswipe

import android.content.Context
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.PlatformImeOptions
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.delay

/**
 * A single text field for the typing simulator to type into. See `docs/plans/TYPING_SIMULATOR.md`.
 *
 * The host starts it with a run id:
 *
 *   adb shell am start -n <package>/org.futo.inputmethod.latin.tapswipe.TypingSimTargetActivity --es id <id>
 *
 * The field carries the recording marker, so the keyboard records every touch and decision into
 * `files/recordings/<id>.jsonl`. This activity adds a `field` event on every text change, which is
 * how the host learns what was committed. Nothing else is stored.
 *
 * `--es field compose` gives a Jetpack Compose field, which applies a batch of edits only at its end.
 * A web page cannot be tested here: in the keyboard's own process the two wait for each other.
 */
class TypingSimTargetActivity : ComponentActivity() {
    private lateinit var field: View
    private lateinit var setText: (String) -> Unit
    private var lastText = ""
    private var runId = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra("id")?.takeIf { TypingTestRecorder.isSafeId(it) } ?: "sim"
        runId = id
        TypingTestRecorder.start(this, id)
        TypingTestRecorder.emit(TypingTestRecorder.event("sim_start").put("id", id))

        field = if (intent.getStringExtra("field") == "compose") composeField(id) else plainField(id)
        setContentView(FrameLayout(this).apply {
            addView(field, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        })
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        field.requestFocus()
    }

    private fun changed(text: String, start: Int, end: Int) {
        lastText = text
        TypingTestRecorder.emit(TypingTestRecorder.event("field")
            .put("text", text).put("selStart", start).put("selEnd", end))
    }

    private fun composeField(id: String): View {
        val value = mutableStateOf(TextFieldValue(""))
        setText = {
            value.value = TextFieldValue(it, TextRange(it.length))
            changed(it, it.length, it.length)
        }
        return ComposeView(this).apply {
            setContent {
                val focus = remember { FocusRequester() }
                BasicTextField(value.value, {
                    val typed = it.text != value.value.text
                    value.value = it
                    if (typed) changed(it.text, it.selection.start, it.selection.end)
                }, Modifier.fillMaxWidth().focusRequester(focus), minLines = 4, keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    platformImeOptions = PlatformImeOptions(TypingTestRecorder.markerFor(id))))
                val keyboard = LocalSoftwareKeyboardController.current
                LaunchedEffect(Unit) {
                    focus.requestFocus()
                    // The window may get its focus later; a request before that is dropped.
                    repeat(5) { keyboard?.show(); delay(300) }
                }
            }
        }
    }

    private fun plainField(id: String): View {
        val field = EditText(this)
        setText = { field.setText(it); field.setSelection(field.length()) }
        return field.apply {
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_AUTO_CORRECT or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            privateImeOptions = TypingTestRecorder.markerFor(id)
            // An incognito field, for the cases that check nothing is learned or unlearned there.
            if (intent.getBooleanExtra("nolearn", false)) imeOptions = imeOptions or
                android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            gravity = Gravity.TOP or Gravity.START
            minLines = 4
            textSize = 20f
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    changed(s?.toString() ?: "", selectionStart, selectionEnd)
                }
            })
        }
    }

    /**
     * The simulator sets the field's text here, to give the next typed words a context. Started with
     * FLAG_ACTIVITY_SINGLE_TOP, so the activity, its recording, and the keyboard stay as they are.
     */
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        val text = intent.getStringExtra("text") ?: return
        setText(text)
    }

    /** The keyboard can only be asked for once the window has focus. Earlier requests are dropped. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        field.requestFocus()
        showKeyboard()
    }

    private fun showKeyboard() {
        field.post {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(field.findFocus() ?: field, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    override fun onDestroy() {
        if (TypingTestRecorder.currentId == runId) {
            TypingTestRecorder.emit(TypingTestRecorder.event("sim_end").put("text", lastText))
            TypingTestRecorder.stopIf(runId)
        }
        super.onDestroy()
    }
}
