package org.futo.inputmethod.latin

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.LifecycleCoroutineScope
import kotlinx.coroutines.launch
import org.futo.inputmethod.latin.SuggestedWords.SuggestedWordInfo
import org.futo.inputmethod.latin.settings.Settings
import org.futo.inputmethod.latin.uix.SUGGESTION_BLACKLIST
import org.futo.inputmethod.latin.uix.dataStore
import org.futo.inputmethod.latin.uix.getSettingFlow
import org.futo.inputmethod.latin.uix.settings.BadWordMode
import org.futo.inputmethod.latin.uix.settings.shouldBlockWord
import java.util.Locale

class SuggestionBlacklist(val settings: Settings, val context: Context, val lifecycleScope: LifecycleCoroutineScope) {
    private var userBlacklistedWords: Set<String> = setOf()

    private val mode get() = BadWordMode(
        language = settings.current.mLocale.language.lowercase(),
        blockSlurs = settings.current.mBlockSlurs,
        blockOffensive = settings.current.mBlockPotentiallyOffensive
    )

    fun init() {
        latest = this
        lifecycleScope.launch {
            context.getSettingFlow(SUGGESTION_BLACKLIST).collect { value ->
                userBlacklistedWords = value
            }
        }
    }

    companion object {
        /** The running keyboard's blacklist, for spaceless typing, which does not use FUTO's suggestions. */
        @Volatile
        private var latest: SuggestionBlacklist? = null

        /**
         * True when the user blocked [word], in any capitals, or a word filter setting blocks it.
         * Spaceless typing must not read strokes as such a word.
         */
        @JvmStatic
        fun isBlocked(word: String): Boolean {
            val b = latest ?: return false
            return getCapitalVariants(word).any { !b.isWordOk(it) }
        }

        @JvmStatic
        suspend fun addToBlacklistSetting(context: Context, word: String) {
            context.dataStore.edit {
                it[SUGGESTION_BLACKLIST.key] = (it[SUGGESTION_BLACKLIST.key] ?: SUGGESTION_BLACKLIST.default) + word
            }
        }

        suspend fun removeFromBlacklistSetting(context: Context, word: String) {
            context.dataStore.edit {
                it[SUGGESTION_BLACKLIST.key] = (it[SUGGESTION_BLACKLIST.key] ?: SUGGESTION_BLACKLIST.default) - word
            }
        }

        @JvmStatic
        fun getCapitalVariants(word: String, locale: Locale = Locale.ROOT): List<String> = listOf(
            word,
            word.lowercase(locale),
            word.uppercase(locale),
            word.replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
        ).distinct()
    }

    fun isWordOk(word: String): Boolean {
        // The word menu blocks a word in lower case, which means in any capitals.
        if(word in userBlacklistedWords || word.lowercase() in userBlacklistedWords) return false
        if(shouldBlockWord(mode, word)) return false
        return true
    }

    fun isSuggestedWordOk(word: SuggestedWordInfo): Boolean {
        return word.isKindOf(SuggestedWordInfo.KIND_TYPED) || isWordOk(word.mWord)
    }

    fun filterBlacklistedSuggestions(suggestions: SuggestedWords): SuggestedWords {
        val typedWord = when(suggestions.mInputStyle) {
            SuggestedWords.INPUT_STYLE_UPDATE_BATCH,
            SuggestedWords.INPUT_STYLE_TAIL_BATCH -> null

            else -> suggestions.mTypedWordInfo
        }

        val filter: (SuggestedWordInfo) -> Boolean = { it -> isSuggestedWordOk(it) || (it == typedWord) }

        val shouldStillAutocorrect = suggestions.mWillAutoCorrect
                && (suggestions.size() > SuggestedWords.INDEX_OF_AUTO_CORRECTION)
                && filter(suggestions.getInfo(SuggestedWords.INDEX_OF_AUTO_CORRECTION))

        val filtered = suggestions.mSuggestedWordInfoList.filter(filter)

        return SuggestedWords(
            ArrayList(filtered),
            suggestions.mRawSuggestions?.filter {
                it == suggestions.mTypedWordInfo || isWordOk(it.mWord)
            }?.let { ArrayList(it) },
            suggestions.mTypedWordInfo,
            suggestions.mTypedWordValid,
            shouldStillAutocorrect,
            suggestions.mIsObsoleteSuggestions,
            suggestions.mInputStyle,
            suggestions.mSequenceNumber,
            suggestions.mHighlightedCandidate
        )
    }
}