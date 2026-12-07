package org.futo.inputmethod.latin.uix.settings.pages

import android.content.Context
import android.text.InputType
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.futo.inputmethod.latin.BuildConfig
import org.futo.inputmethod.latin.tapswipe.TypingTestRecorder
import org.futo.inputmethod.latin.uix.settings.ScreenTitle
import org.futo.inputmethod.latin.uix.settings.ScrollableList
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Sentence lists for the stream test, in `java/assets-tapswipe/stream-tests/`. */
private const val STREAM_DIR = "stream-tests"
private const val STREAM_PREFIX = "streamtest-"

/** One sentence per line. Lines starting with `#` are notes. */
private fun parseSentences(text: String): List<String> =
    text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }

private fun streamLists(context: Context): List<Pair<String, List<String>>> =
    (context.assets.list(STREAM_DIR) ?: emptyArray())
        .filter { it.endsWith(".txt") }
        .sorted()
        .map { f ->
            f.removeSuffix(".txt") to parseSentences(
                context.assets.open("$STREAM_DIR/$f").bufferedReader().use { it.readText() })
        }
        .filter { it.second.isNotEmpty() }

private fun streamRecordings(context: Context): List<File> =
    TypingTestRecorder.list(context).filter { it.name.startsWith(STREAM_PREFIX) }

/**
 * The stream test. The user types whole sentences with taps and swipes and no spaces. The keyboard
 * only records the touches: it types nothing, decodes nothing and learns nothing. The recording is
 * for designing a decoder that finds the words, and the spaces, from the whole stream.
 */
@Composable
fun StreamTestScreen(navController: androidx.navigation.NavHostController? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lists = remember { streamLists(context) }

    var sentences by remember { mutableStateOf(lists.firstOrNull()?.second ?: emptyList()) }
    var listName by remember { mutableStateOf(lists.firstOrNull()?.first ?: "") }
    var running by remember { mutableStateOf(false) }
    var index by remember { mutableIntStateOf(0) }
    var attempt by remember { mutableIntStateOf(1) }
    var redos by remember { mutableIntStateOf(0) }
    var baseTouches by remember { mutableIntStateOf(0) }
    var touches by remember { mutableIntStateOf(0) }
    var totalTouches by remember { mutableIntStateOf(0) }
    var resultFile by remember { mutableStateOf<File?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var fileToSave by remember { mutableStateOf<File?>(null) }
    val editText = remember { mutableStateOf<EditText?>(null) }
    var recordings by remember { mutableStateOf(streamRecordings(context)) }

    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val f = fileToSave
        if (uri != null && f != null) {
            status = if (copyTo(context, f, uri)) "Saved ${f.name}" else "Could not save ${f.name}"
        }
    }

    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = try {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            } catch (e: Exception) { null }
            val loaded = text?.let { parseSentences(it) } ?: emptyList()
            if (loaded.isNotEmpty()) {
                sentences = loaded
                listName = uri.lastPathSegment?.substringAfterLast('/')?.removeSuffix(".txt") ?: "file"
            } else {
                status = "That file has no sentences."
            }
        }
    }

    // The keyboard counts touches on its own thread; show the count for the current sentence.
    LaunchedEffect(running) {
        while (running) {
            touches = TypingTestRecorder.touchDowns.get() - baseTouches
            delay(100)
        }
    }

    fun setMarker(id: String?) {
        val et = editText.value ?: return
        et.privateImeOptions = id?.let {
            TypingTestRecorder.markerFor(it) + "," + TypingTestRecorder.CAPTURE_MARKER
        }
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.restartInput(et)
    }

    fun beginSentence() {
        baseTouches = TypingTestRecorder.touchDowns.get()
        touches = 0
        TypingTestRecorder.emit(TypingTestRecorder.event("sentence_start")
            .put("index", index)
            .put("attempt", attempt)
            .put("text", sentences[index]))
    }

    fun endSentence(reason: String) {
        val n = TypingTestRecorder.touchDowns.get() - baseTouches
        totalTouches += n
        TypingTestRecorder.emit(TypingTestRecorder.event("sentence_end")
            .put("index", index)
            .put("attempt", attempt)
            .put("reason", reason)
            .put("touches", n)
            .put("text", sentences[index]))
    }

    fun stop(reason: String) {
        if (!running) return
        endSentence(reason)
        TypingTestRecorder.emit(TypingTestRecorder.event("stream_end")
            .put("reason", reason)
            .put("reached", index + 1)
            .put("redos", redos))
        running = false
        resultFile = TypingTestRecorder.stop()
        setMarker(null)
        recordings = streamRecordings(context)
    }

    fun next() {
        if (index + 1 >= sentences.size) {
            stop("completed")
            return
        }
        endSentence("next")
        index++
        attempt = 1
        beginSentence()
    }

    fun redo() {
        endSentence("redo")
        redos++
        attempt++
        beginSentence()
    }

    fun start() {
        if (sentences.isEmpty()) return
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val safe = listName.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifEmpty { "list" }
        val id = "$STREAM_PREFIX$stamp-$safe"
        index = 0
        attempt = 1
        redos = 0
        totalTouches = 0
        resultFile = null
        status = null
        TypingTestRecorder.start(context, id)
        running = true
        val list = sentences
        scope.launch {
            val settings = withContext(Dispatchers.IO) { settingsSnapshot(context) }
            TypingTestRecorder.emit(TypingTestRecorder.event("stream_start")
                .put("list", listName)
                .putStrings("sentences", list)
                .put("appVersion", BuildConfig.VERSION_NAME)
                .put("device", android.os.Build.MODEL)
                .put("sdk", android.os.Build.VERSION.SDK_INT)
                .putRaw("settings", settings))
            beginSentence()
        }
        editText.value?.let {
            it.setText("")
            it.requestFocus()
        }
        setMarker(id)
        editText.value?.let {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(it, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    DisposableEffect(Unit) {
        onDispose { if (running) stop("left_screen") }
    }

    val textColor = MaterialTheme.colorScheme.onSurface

    ScrollableList {
        ScreenTitle("Stream test", showBack = true, navController)

        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!running) {
                Text(
                    "Type each sentence as one stream, as fast and as accurately as you can. Tap and " +
                        "swipe however you like. Skip the spaces, unless you feel you need one. Type " +
                        "punctuation as you normally would.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    "The keyboard types nothing during this test. It only records your touches and " +
                        "shows them as a fading trail. When a sentence is done, press Next. If an " +
                        "attempt went badly, press Redo and type the sentence again. Both attempts " +
                        "are kept.",
                    style = MaterialTheme.typography.bodyMedium
                )
                // The built-in lists, one button each; the chosen one is filled in.
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState())
                ) {
                    lists.forEach { (name, list) ->
                        if (name == listName) Button(onClick = {}) { Text(name) }
                        else OutlinedButton(onClick = { listName = name; sentences = list }) { Text(name) }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("$listName: ${sentences.size} sentences",
                        style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = { openLauncher.launch(arrayOf("text/*")) }) { Text("Load file") }
                }
                Button(onClick = { start() }, enabled = sentences.isNotEmpty()) { Text("Start") }
            } else {
                Text("Sentence ${index + 1} of ${sentences.size}" +
                    (if (attempt > 1) ", attempt $attempt" else "") + ", $touches touches",
                    style = MaterialTheme.typography.labelMedium)
                Text(
                    sentences[index],
                    fontSize = 22.sp,
                    lineHeight = 32.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                        .padding(12.dp)
                )
                sentences.getOrNull(index + 1)?.let {
                    Text("Next: $it", style = MaterialTheme.typography.bodySmall,
                        color = textColor.copy(alpha = 0.6f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { next() }) {
                        Text(if (index + 1 >= sentences.size) "Done" else "Next")
                    }
                    OutlinedButton(onClick = { redo() }) { Text("Redo") }
                    OutlinedButton(onClick = { stop("user_stopped") }) { Text("Stop") }
                }
            }

            // The keyboard needs a focused field to stay open. Nothing ever appears in it.
            AndroidView(
                factory = { ctx ->
                    EditText(ctx).apply {
                        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                        maxLines = 1
                        textSize = 16f
                        setTextColor(textColor.toArgb())
                        hint = "Nothing appears here. Type on the keyboard."
                        setHintTextColor(textColor.copy(alpha = 0.5f).toArgb())
                        editText.value = this
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )

            resultFile?.let { f ->
                Text("Result", style = MaterialTheme.typography.titleMedium)
                Text("${index + 1} sentences, $redos redos, $totalTouches touches")
                Text("Recording: ${f.name}", style = MaterialTheme.typography.labelMedium)
                Button(onClick = { fileToSave = f; saveLauncher.launch(f.name) }) { Text("Save a copy") }
            }

            status?.let { Text(it, style = MaterialTheme.typography.labelLarge) }

            if (!running && recordings.isNotEmpty()) {
                Text("Stream recordings on this phone", style = MaterialTheme.typography.titleMedium)
                recordings.take(20).forEach { f ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${f.name} (${f.length() / 1024} KB)", modifier = Modifier.weight(1f))
                        OutlinedButton(onClick = { fileToSave = f; saveLauncher.launch(f.name) }) { Text("Save") }
                    }
                }
            }
        }
    }
}
