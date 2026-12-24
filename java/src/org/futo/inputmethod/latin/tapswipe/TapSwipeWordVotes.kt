package org.futo.inputmethod.latin.tapswipe

import android.content.Context
import kotlin.math.roundToInt

/**
 * The user's own changes to how easily a word wins (the word menu's Less and More). One step is
 * [STEP] on the Strength scale and [POINTS] in the decoder's score. Kept apart from the learned
 * history, so clearing one keeps the other. Saved on the phone only.
 */
object TapSwipeWordVotes {
    /** One press on the Strength scale of 0 to 100. */
    const val STEP = 5
    /** One press in score. Close calls are often under 1 point apart, clear ones over 5. */
    const val POINTS = 1f
    /** The dictionary's own rating, and what use adds at most. 6 points of score are 30 here. */
    private const val BASE = 50
    private const val USE = 30

    /** Also part of the settings export (SettingsExporter). */
    const val FILE = "tapswipe_word_votes"
    @Volatile private var steps: Map<String, Int> = emptyMap()
    private var loaded = false

    /** Reads the saved votes once. Fails quietly before the phone's first unlock; tried again later. */
    fun load(context: Context) {
        if (loaded) return
        try {
            steps = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).all
                .mapNotNull { (k, v) -> (v as? Int)?.let { k to it } }.toMap()
            loaded = true
        } catch (e: IllegalStateException) { /* Not unlocked yet. */ }
    }

    /** The settings import has replaced the saved votes. */
    fun reload(context: Context) {
        loaded = false
        load(context)
    }

    fun steps(word: String): Int = (lab ?: steps)[word.lowercase()] ?: 0

    /** The stream lab's votes, in place of the user's while it runs. */
    @Volatile internal var lab: Map<String, Int>? = null

    fun set(context: Context?, word: String, value: Int) {
        val w = word.lowercase()
        steps = if (value == 0) steps - w else steps + (w to value)
        if (loaded) context?.getSharedPreferences(FILE, Context.MODE_PRIVATE)?.edit()
            ?.run { if (value == 0) remove(w) else putInt(w, value) }?.apply()
    }

    /** What use adds on the Strength scale. */
    fun fromUse(count: Int): Int = (USE * TapSwipePersonal.strength(count)).roundToInt()

    /** Strength, 0 to 100, of a word typed [count] times with [steps] presses of More (less than 0: Less). */
    fun strength(count: Int, steps: Int): Int = (BASE + fromUse(count) + steps * STEP).coerceIn(0, 100)

    /** [steps] after one press of More ([up]) or Less; unchanged at the end of the scale. */
    fun press(count: Int, steps: Int, up: Boolean): Int = when (strength(count, steps)) {
        100 -> if (up) steps else steps - 1
        0 -> if (up) steps + 1 else steps
        else -> if (up) steps + 1 else steps - 1
    }
}
