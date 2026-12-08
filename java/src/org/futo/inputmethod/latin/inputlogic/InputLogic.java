/*
 * Copyright (C) 2013 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.futo.inputmethod.latin.inputlogic;

import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.text.SpannableString;
import android.text.TextUtils;
import android.text.style.SuggestionSpan;
import android.util.Log;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.inputmethod.CorrectionInfo;
import android.view.inputmethod.EditorInfo;

import org.futo.inputmethod.accessibility.AccessibilityUtils;
import org.futo.inputmethod.compat.SuggestionSpanUtils;
import org.futo.inputmethod.engine.IMEHelper;
import org.futo.inputmethod.engine.general.GeneralIME;
import org.futo.inputmethod.event.Event;
import org.futo.inputmethod.event.InputTransaction;
import org.futo.inputmethod.keyboard.Keyboard;
import org.futo.inputmethod.keyboard.KeyboardSwitcher;
import org.futo.inputmethod.keyboard.internal.WpmTracker;
import org.futo.inputmethod.keyboard.MainKeyboardView;
import org.futo.inputmethod.latin.BinaryDictionary;
import org.futo.inputmethod.latin.Dictionary;
import org.futo.inputmethod.latin.DictionaryFacilitator;
import org.futo.inputmethod.latin.LastComposedWord;
import org.futo.inputmethod.latin.NgramContext;
import org.futo.inputmethod.latin.RichInputConnection;
import org.futo.inputmethod.latin.Suggest;
import org.futo.inputmethod.latin.Suggest.OnGetSuggestedWordsCallback;
import org.futo.inputmethod.latin.SuggestedWords;
import org.futo.inputmethod.latin.SuggestedWords.SuggestedWordInfo;
import org.futo.inputmethod.keyboard.internal.BatchInputArbiter;
import org.futo.inputmethod.latin.TapSwipeNormalizers;
import org.futo.inputmethod.latin.SwipeDecoderDictionary;
import org.futo.inputmethod.latin.BackspaceTap;
import org.futo.inputmethod.latin.SwipeDecoderDictionaryKt;
import org.futo.inputmethod.latin.WordComposer;
import org.futo.inputmethod.latin.tapswipe.TapSwipeDecodeInput;
import org.futo.inputmethod.latin.tapswipe.TapSwipeInputBuilder;
import org.futo.inputmethod.latin.tapswipe.TapSwipeMasterMode;
import org.futo.inputmethod.latin.tapswipe.TapSwipeMode;
import org.futo.inputmethod.latin.tapswipe.TapSwipeUiState;
import org.futo.inputmethod.latin.tapswipe.TapSwipeLearner;
import org.futo.inputmethod.latin.tapswipe.TapSwipeSession;
import org.futo.inputmethod.latin.tapswipe.TapSwipeSplitDebug;
import org.futo.inputmethod.latin.tapswipe.TapSwipeTouchModel;
import org.futo.inputmethod.latin.tapswipe.TapSwipeWordSplit;
import org.futo.inputmethod.keyboard.internal.WordGestureTrail;
import org.futo.inputmethod.latin.tapswipe.WholeWordDelete;
import org.futo.inputmethod.latin.uix.DataStoreHelper;
import org.futo.inputmethod.latin.common.Constants;
import org.futo.inputmethod.latin.common.InputPointers;
import org.futo.inputmethod.latin.common.StringUtils;
import org.futo.inputmethod.latin.define.DebugFlags;
import org.futo.inputmethod.latin.settings.Settings;
import org.futo.inputmethod.latin.settings.SettingsValues;
import org.futo.inputmethod.latin.settings.SettingsValuesForSuggestion;
import org.futo.inputmethod.latin.settings.SpacingAndPunctuations;
import org.futo.inputmethod.latin.suggestions.SuggestionStripViewAccessor;
import org.futo.inputmethod.latin.uix.actions.BugViewerKt;
import org.futo.inputmethod.latin.utils.InputTypeUtils;
import org.futo.inputmethod.latin.utils.RecapitalizeStatus;
import org.futo.inputmethod.latin.utils.StatsUtils;
import org.futo.inputmethod.latin.utils.TextRange;

import java.text.BreakIterator;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;


/**
 * This class manages the input logic.
 */
public final class InputLogic {
    private class RememberedSuggestedWords {
        int startPosition;
        int endPosition;
        final String word;
        final SuggestedWords suggestions;

        RememberedSuggestedWords(int position, String word, SuggestedWords suggestions) {
            this.startPosition = position;
            this.endPosition = position + word.length();
            this.word = word;
            this.suggestions = suggestions;
        }
    }

    private static final boolean COMPOSITION_TEXT_AFTER = false;

    private static final String TAG = InputLogic.class.getSimpleName();
    private static final boolean DEBUG_TAPSWIPE = true;

    private final IMEHelper mImeHelper;
    private final GeneralIME mIme;
    public final SuggestionStripViewAccessor mSuggestionStripViewAccessor;

    // Never null.
    private InputLogicHandler mInputLogicHandler = InputLogicHandler.NULL_HANDLER;

    // TODO : make all these fields private as soon as possible.
    // Current space state of the input method. This can be any of the above constants.
    private int mSpaceState;
    // Never null
    public SuggestedWords mSuggestedWords = SuggestedWords.getEmptyInstance();
    public final Suggest mSuggest;
    private final DictionaryFacilitator mDictionaryFacilitator;

    public LastComposedWord mLastComposedWord = LastComposedWord.NOT_A_COMPOSED_WORD;
    
    public final WordComposer mWordComposer;
    public final RichInputConnection mConnection;
    private final RecapitalizeStatus mRecapitalizeStatus = new RecapitalizeStatus();

    private int mDeleteCount;
    private long mLastKeyTime;
    public final TreeSet<Long> mCurrentlyPressedHardwareKeys = new TreeSet<>();

    final ArrayDeque<Event> mLastEvents = new ArrayDeque<>();

    // Keeps track of most recently inserted text (multi-character key) for reverting
    private String mEnteredText;

    // TODO: This boolean is persistent state and causes large side effects at unexpected times.
    // Find a way to remove it for readability.
    private boolean mIsAutoCorrectionIndicatorOn;
    private long mDoubleSpacePeriodCountdownStart;

    // The word being corrected while the cursor is in the middle of the word.
    // Note: This does not have a composing span, so it must be handled separately.
    private String mWordBeingCorrectedByCursor = null;

    final ArrayDeque<RememberedSuggestedWords> mRememberedSuggestedWords = new ArrayDeque<>();

    // ---------------------------------------------------------------- TapSwipe

    /**
     * Word-scoped accumulator for the TapSwipe input model. See TAPSWIPE_PLAN.md.
     *
     * Never access this directly for input handling - go through {@link #tapSwipeSession()}, which
     * revalidates it against live editor state first. Direct access is only for debug display.
     */
    public final TapSwipeSession mTapSwipeSession = new TapSwipeSession();

    /** Absolute time of the open session's t=0, for re-basing per-batch segment timestamps. */
    private long mTapSwipeSessionOriginMs = -1;

    /**
     * Auto-engages peck after a lone tap sits idle for {@link #TAPSWIPE_PECK_IDLE_MS}.
     *
     * Cadence-based peck detection needs two taps to compute a gap - {@code medianTapGapMs()}
     * returns -1 below that - so a single tap followed by silence can never latch peck on its own,
     * no matter how long the pause. That is a real gap: someone who taps one letter and stops to
     * think should see peck engage (letters visible, borders up) without needing to tap again just
     * to prove they are typing slowly.
     *
     * A real scheduled callback, not validate-on-read like the rest of this session's state - the
     * UI has to change with no further input to react to. Every seam that class of callback creates
     * gets treated the same way everything else here does: capture identity at schedule time,
     * re-validate all of it when the callback actually fires, and do nothing rather than guess if
     * anything has moved on.
     */
    private static final long TAPSWIPE_PECK_IDLE_MS = 2000L;
    private final Handler mTapSwipeIdleHandler = new Handler(Looper.getMainLooper());
    private Runnable mTapSwipePeckIdleRunnable = null;

    /** Re-arms the idle check against the session's current state. Safe to call after every tap. */
    private void scheduleTapSwipePeckIdleCheck() {
        cancelTapSwipePeckIdleCheck();
        if (!mTapSwipeSession.isOpen() || mTapSwipeSession.getHasSwipe()) return;
        if (mTapSwipeSession.getLatchedMode() == TapSwipeMode.PECK) return;

        final int gen = mTapSwipeSession.getGeneration();
        final int expectedSelStart = mConnection.getExpectedSelectionStart();
        mTapSwipePeckIdleRunnable = () -> fireTapSwipePeckIdleCheck(gen, expectedSelStart);
        mTapSwipeIdleHandler.postDelayed(mTapSwipePeckIdleRunnable, tapSwipePeckIdleMs());
    }

    /**
     * How long a word of taps sits idle before it becomes a peck word. With auto space on, 100 ms
     * after the auto space pause: at the pause a short word gets its space, and if no space came,
     * the next 100 ms of stillness says the user is spelling a word out. In tap-only mode, and with
     * auto space off, the old two seconds: there a pause is just a pause.
     */
    private long tapSwipePeckIdleMs() {
        if (!DataStoreHelper.getSetting(SwipeDecoderDictionaryKt.getTapSwipeAutoSpaceSetting())
                || isTapSwipeLegacyTapActive()) {
            return TAPSWIPE_PECK_IDLE_MS;
        }
        return DataStoreHelper.getSetting(SwipeDecoderDictionaryKt.getTapSwipeAutoSpaceDelaySetting())
                + TAPSWIPE_PECK_AFTER_SPACE_MS;
    }

    /** See {@link #tapSwipePeckIdleMs}. */
    private static final long TAPSWIPE_PECK_AFTER_SPACE_MS = 100L;

    /** Safe to call unconditionally, including when nothing is scheduled. */
    private void cancelTapSwipePeckIdleCheck() {
        if (mTapSwipePeckIdleRunnable != null) {
            mTapSwipeIdleHandler.removeCallbacks(mTapSwipePeckIdleRunnable);
            mTapSwipePeckIdleRunnable = null;
        }
    }

    /**
     * Runs on the main thread {@link #TAPSWIPE_PECK_IDLE_MS} after the tap that scheduled it,
     * unless something cancelled it first. Every condition that made scheduling reasonable is
     * checked again here, because two seconds is long enough for essentially anything to have
     * happened - a swipe, a backspace, a new word, the field losing focus.
     */
    private void fireTapSwipePeckIdleCheck(final int expectedGeneration, final int expectedSelStart) {
        mTapSwipePeckIdleRunnable = null;
        if (!isTapSwipeMode()) return;
        if (!mTapSwipeSession.isCurrent(expectedGeneration)) return;
        if (!mTapSwipeSession.isOpen() || mTapSwipeSession.getHasSwipe()) return;
        if (mTapSwipeSession.getLatchedMode() == TapSwipeMode.PECK) return;
        if (!mWordComposer.isComposingWord()) return;
        if (mConnection.getExpectedSelectionStart() != expectedSelStart) return;

        mTapSwipeSession.latchMode(TapSwipeMode.PECK);
        refreshTapSwipePeckIndicator();
        if (DEBUG_TAPSWIPE) {
            Log.d(TAG, "tapswipe latched PECK (idle " + TAPSWIPE_PECK_IDLE_MS + "ms after a lone tap)");
        }
    }

    /**
     * Whether the TapSwipe input model is active. Backed by an in-memory DataStore cache, so this
     * is cheap enough for the input hot path.
     */
    public boolean isTapSwipeMode() {
        return DataStoreHelper.getSetting(SwipeDecoderDictionaryKt.getTapSwipeModeSetting());
    }

    /**
     * The TapSwipe session, revalidated against live editor state.
     *
     * This is the validate-on-read guard described in TAPSWIPE_PLAN.md §5.5: rather than trying to
     * enumerate every event that should discard accumulated strokes (and leaking the moment one is
     * missed, which produces runaway word growth), every read reverifies that the editor is still
     * composing the same word at the same place. Anything else drops the session.
     */
    /**
     * Set while a decode result is being written back to the composer and the editor. During that
     * window the composer's word and the session's recorded text are legitimately out of step, and
     * flushing the input connection re-enters this class (selection updates trigger fresh
     * suggestion queries), so validate-on-read must stand down or it destroys a live session.
     */
    private boolean mTapSwipeApplyingDecode = false;

    private TapSwipeSession tapSwipeSession() {
        if (mTapSwipeApplyingDecode) {
            return mTapSwipeSession;
        }
        mTapSwipeSession.validateOrReset(
                mWordComposer.isComposingWord(),
                mWordComposer.getTypedWord(),
                mConnection.getExpectedSelectionStart());
        if (!mTapSwipeSession.isOpen()) {
            mTapSwipeSessionOriginMs = -1;
        }
        return mTapSwipeSession;
    }

    /**
     * Number of taps a swipe-free word needs before it is treated as a deliberate peck.
     * Tunable via TapSwipePeckMinTapsSetting; see its docs for the rationale.
     */

    public int tapSwipePeckCadenceMs() {
        final Integer v = DataStoreHelper.getSetting(
                SwipeDecoderDictionaryKt.getTapSwipePeckCadenceSetting());
        return (v == null || v < 1) ? 1 : v;
    }

    /** 0 disables legacy tap mode entirely. */
    public int tapSwipeLegacyTapRun() {
        final Integer v = DataStoreHelper.getSetting(
                SwipeDecoderDictionaryKt.getTapSwipeLegacyTapRunSetting());
        return (v == null || v < 0) ? 0 : v;
    }

    /**
     * Running count of quick taps, carried ACROSS words, that decides whether legacy-tap mode is
     * active. Reset whenever a swipe is absorbed.
     *
     * Legacy tap is not a property of one word - it is a judgement about the person typing. Someone
     * unfamiliar with the keyboard just taps, and should get letters and ordinary autocorrect
     * without having to discover anything. Classifying it per word made short words like "to" flip
     * the display for the duration of the word and then flip back, which is noise rather than
     * information.
     */
    private int mTapSwipeFastTapRun = 0;

    /** Uptime of the previous tap, across word boundaries, for measuring the gap to this one. */
    private long mTapSwipeLastTapMs = -1;

    /**
     * Records a tap for the cross-word cadence run. Quick taps build the run; a deliberate pause
     * simply does not add to it, rather than clearing it - real typing pauses at word boundaries
     * and between thoughts, so resetting on every slow tap would mean the run never builds for an
     * ordinary typist.
     */
    private void noteTapForLegacyRun(final long nowMs) {
        final long prev = mTapSwipeLastTapMs;
        mTapSwipeLastTapMs = nowMs;
        if (prev < 0) return;
        // Only taps from the fourth letter of a word on. Short words are tapped in normal TapSwipe
        // typing (`is a`), and with auto space they come quickly one after another; counting them
        // would switch tap-only mode on in the middle of a sentence. A longer word typed out letter
        // by letter is what someone does who is not swiping.
        if (mWordComposer.size() < 4) return;
        if (nowMs - prev < tapSwipePeckCadenceMs()) {
            mTapSwipeFastTapRun++;
        }
    }

    /** A swipe means this is not someone who only taps. Drops legacy-tap mode immediately. */
    private void clearLegacyTapRun() {
        if (mTapSwipeFastTapRun != 0 && DEBUG_TAPSWIPE) {
            Log.d(TAG, "tapswipe legacy run cleared by swipe (was " + mTapSwipeFastTapRun + ")");
        }
        mTapSwipeFastTapRun = 0;
        mTapSwipeLastTapMs = -1;
    }

    /**
     * Legacy tap only exists to bring the letters back for someone who is just typing, so it is
     * meaningless unless Master Mode is hiding them - without Master Mode it is indistinguishable
     * from ordinary typing. Setting the run to 0 turns it off.
     */
    public boolean isTapSwipeLegacyTapActive() {
        // Not tied to Master Mode any more (2026-11-13): tap-only mode also turns auto space off,
        // which matters whether or not the letters are hidden.
        if (!isTapSwipeMode()) return false;
        final int run = tapSwipeLegacyTapRun();
        return run > 0 && mTapSwipeFastTapRun >= run;
    }

    /**
     * Classifies the word being composed.
     *
     * A swipe always wins. Otherwise a swipe-free word may latch {@link TapSwipeMode#PECK} once it
     * is long enough and is being spelled out slowly; that latch holds for the rest of the word,
     * because without it the keys would flip between dots and letters, and borders on and off, as
     * the median cadence drifted mid-word.
     *
     * {@link TapSwipeMode#LEGACY_TAP} is deliberately *not* latched per word - it reflects the
     * cross-word tap run above, so it switches on once and stays on until a swipe.
     *
     * Reads the session without revalidating - a leaked session can only report hasSwipe=true,
     * which is the conservative direction (it suppresses peck rather than applying it wrongly).
     */
    public TapSwipeMode tapSwipeMode() {
        if (!isTapSwipeMode()) return TapSwipeMode.SWIPE;
        if (mTapSwipeSession.getHasSwipe()) return TapSwipeMode.SWIPE;

        // A password field is always peck, whatever the cadence says. Nothing typed here is a word
        // the decoder should guess at, and under Master Mode the letters need to be readable while
        // entering a string that cannot be checked by reading it back. Learning is suppressed
        // separately, in isTapSwipeLearningAllowed.
        if (isPasswordField()) return TapSwipeMode.PECK;

        if (mTapSwipeSession.getLatchedMode() == TapSwipeMode.PECK) return TapSwipeMode.PECK;
        // The Peck mode toolbar action: the user asked for peck mode for this word.
        if (org.futo.inputmethod.latin.tapswipe.TapSwipePeckRequest.getRequested()) {
            if (mTapSwipeSession.isOpen()) mTapSwipeSession.latchMode(TapSwipeMode.PECK);
            return TapSwipeMode.PECK;
        }

        // Peck is decided purely on how deliberately the word is being tapped. A word-length gate
        // used to sit here too, but cadence turned out to be the reliable signal on its own, and
        // requiring length meant short words that were genuinely being spelled out never qualified.
        // gap < 0 means fewer than two taps, so there is no cadence to judge yet.
        final int gap = mTapSwipeSession.medianTapGapMs();
        if (gap >= 0 && gap >= tapSwipePeckCadenceMs()) {
            mTapSwipeSession.latchMode(TapSwipeMode.PECK);
            if (DEBUG_TAPSWIPE) {
                Log.d(TAG, "tapswipe latched PECK (medianGap=" + gap + "ms threshold="
                        + tapSwipePeckCadenceMs() + "ms size=" + mWordComposer.size() + ")");
            }
            return TapSwipeMode.PECK;
        }

        return isTapSwipeLegacyTapActive() ? TapSwipeMode.LEGACY_TAP : TapSwipeMode.UNDECIDED;
    }

    /**
     * A peck word: deliberately spelled out with no swipe. Never autocorrected, committed
     * verbatim, and learned so it becomes swipeable afterwards.
     */
    public boolean isTapSwipePeckWord() {
        return tapSwipeMode() == TapSwipeMode.PECK;
    }

    private boolean isPasswordField() {
        final SettingsValues values = Settings.getInstance().getCurrent();
        return values != null && values.mInputAttributes != null
                && values.mInputAttributes.mIsPasswordField;
    }

    /**
     * Whether anything typed now may be remembered.
     *
     * False in a password field. Peck words are force-learned so they become swipeable, and key
     * geometry is learned from where fingers land, and neither is wanted for a password. Stock
     * already declines to add these to the dictionary; this covers the two fork paths that do their
     * own learning.
     */
    public boolean isTapSwipeLearningAllowed() {
        return !isPasswordField();
    }

    /**
     * Whether the word must be committed exactly as shown, with no autocorrect second-guessing it.
     * True for peck words and for any word containing a swipe.
     *
     * Swipes are included because the decoded candidate already *is* the best answer - it came
     * from a lexicon-constrained beam search over the whole word - and stock never autocorrects
     * batch input either ({@code Suggest.getSuggestedWordsForBatchInput} hardcodes
     * {@code willAutoCorrect = false}).
     *
     * Without this, a swipe followed by a tap would commit the wrong word. A tap sets
     * {@code setRequiresUpdateSuggestions()}, which schedules an ordinary TYPING-style query; that
     * query runs the *non-batch* pipeline (plus the transformer LM) over the literal composing
     * string and stores a genuine autocorrection. {@code commitCurrentAutoCorrection} then force-
     * completes exactly that pending query and commits its answer instead of the decoded word.
     *
     * LEGACY_TAP is deliberately excluded: fluent typing is ordinary typing, and autocorrect is
     * what makes it work.
     *
     * A word the automatic split just produced is included, and that inclusion is load-bearing.
     * Reported from hardware: swipe `ava`, tap `i`, then press space, and the `i` committed as
     * `ava`. The tap fires two suggestion queries. One decodes the strokes and lands the split. The
     * other is an ordinary typing query over the pre-split literal `avai`, and `ava` is one deletion
     * away from that, so it produces `ava` as an autocorrection. It arrives after the split and
     * stamps itself on the composer, which by then holds `i`. Space took the autocorrect branch and
     * committed the stale answer. Treating a split word as verbatim routes the commit through
     * {@link #commitTyped} instead, which reads the composer rather than a stamped result.
     *
     * The split already required both sides to be dictionary words, so there is nothing for
     * autocorrect to add here. See {@code docs/plans/WORD_SPLIT.md}.
     */
    public boolean isTapSwipeVerbatimWord() {
        if (mTapSwipeWordFromSplit) return true;
        final TapSwipeMode mode = tapSwipeMode();
        return mode == TapSwipeMode.SWIPE || mode == TapSwipeMode.PECK;
    }

    /**
     * Whether the open word is exactly what an automatic split produced, with nothing added since.
     *
     * Cleared as soon as another stroke joins, because the word is then no longer the one the split
     * decided. Without that, a long word typed out after a split would lose autocorrect for the rest
     * of its length.
     */
    private boolean mTapSwipeWordFromSplit = false;

    /**
     * Writes a candidate into the composing region and re-anchors the session.
     *
     * The single place any TapSwipe candidate reaches the editor - the decode-apply path and
     * stroke-level undo both go through it. Duplicating this sequence is how this feature has bled
     * before: every step matters and the ordering is load-bearing.
     *
     * {@code mTapSwipeApplyingDecode} suppresses validate-on-read for the duration. Flushing the
     * connection re-enters this class (selection updates trigger fresh suggestion queries), and
     * during the write the composer's word and the session's recorded text are legitimately out of
     * step - validating there destroys a live session mid-word.
     */
    private void applyTapSwipeCandidate(final SettingsValues settingsValues, final String text,
            final boolean finishPreviousComposition, final boolean allowAutoSpace) {
        mTapSwipeApplyingDecode = true;
        try {
            mConnection.beginBatchEdit();
            if (finishPreviousComposition) mConnection.finishComposingText();
            if (allowAutoSpace && SpaceState.PHANTOM == mSpaceState
                    && !mConnection.spacePrecedesComposingText()) {
                insertAutomaticSpaceIfOptionsAndTextAllow(settingsValues);
            }
            mWordComposer.setBatchInputWord(text);
            setComposingTextInternal(text, 1);
            mConnection.endBatchEdit();
            mConnection.send();

            if (mTapSwipeSession.isOpen()) {
                // Record the text and cursor position this write produced, so validate-on-read can
                // detect later movement or an external edit and drop the session instead of
                // appending to a stale word. Also marks the session as having composed, so the
                // next stroke counts as a continuation.
                mTapSwipeSession.noteComposingWrite(
                        text, mConnection.getExpectedSelectionStart());
            }
        } finally {
            mTapSwipeApplyingDecode = false;
        }
    }

    /**
     * Snapshot of a just-finalized TapSwipe word, kept briefly so one backspace can reopen it for
     * stroke-level editing instead of either doing nothing useful or (with whole-word backspace on)
     * deleting the whole thing outright.
     *
     * Deliberately separate from {@link #mTapSwipeSession}, which still gets fully reset at every
     * finalize exactly as before - this is a read-mostly side record, not a second copy of the live
     * session's lifecycle, so it cannot reintroduce the stroke-leakage class of bug that
     * {@code reset()} exists to prevent.
     */
    private static final class TapSwipeGraceRecord {
        final java.util.List<TapSwipeSession.Stroke> strokes;
        final String committedWord;
        final String separator;
        /** Cursor position right after {@link #committedWord}, before {@link #separator} lands. */
        final int selStartAfterWord;
        final long createdAtMs;
        /** The word's session timeline origin, so its strokes can join a later word's timeline. */
        long sessionOriginMs = -1;

        TapSwipeGraceRecord(java.util.List<TapSwipeSession.Stroke> strokes, String committedWord,
                String separator, int selStartAfterWord, long createdAtMs) {
            this.strokes = strokes;
            this.committedWord = committedWord;
            this.separator = separator;
            this.selStartAfterWord = selStartAfterWord;
            this.createdAtMs = createdAtMs;
        }
    }

    /**
     * How long a finalized word stays reopenable. This is a backstop, not the real gate - the real
     * gate is that the cursor must still sit exactly where the commit left it and nothing else may
     * have started composing, which the consult-time check below verifies directly. The time cap
     * only guards against a pathologically long-lived editor session where the cursor never moves.
     */

    private TapSwipeGraceRecord mTapSwipeGraceRecord = null;

    /**
     * Captures the word that is about to finalize, before {@link #resetTapSwipeSession} clears its
     * evidence. Called from the same spot that already reads {@link #mLastComposedWord} to feed the
     * geometry learner, since both need the same "word just settled" moment.
     */
    private void captureTapSwipeGraceRecord() {
        captureTapSwipeGraceRecord(mTapSwipeSession.getStrokes());
    }

    /**
     * As {@link #captureTapSwipeGraceRecord()}, but for a caller that already knows which strokes
     * produced the word. An automatic split commits only the strokes before the boundary, so the
     * live session is not a description of what just committed.
     */
    private void captureTapSwipeGraceRecord(
            final java.util.List<TapSwipeSession.Stroke> strokes) {
        if (strokes.isEmpty()) {
            mTapSwipeGraceRecord = null;
            return;
        }
        final LastComposedWord last = mLastComposedWord;
        final String committedWord = (last != null && last.mCommittedWord != null)
                ? last.mCommittedWord.toString() : "";
        if (committedWord.isEmpty()) {
            mTapSwipeGraceRecord = null;
            return;
        }
        final String separator = (last.mSeparatorString != null) ? last.mSeparatorString : "";
        mTapSwipeGraceRecord = new TapSwipeGraceRecord(
                new java.util.ArrayList<>(strokes), committedWord, separator,
                mConnection.getExpectedSelectionStart(), SystemClock.uptimeMillis());
        mTapSwipeGraceRecord.sessionOriginMs = mTapSwipeSessionOriginMs;
    }

    /**
     * Tier 0 (recently finalized): reopens a word for stroke-level editing right after it commits.
     *
     * A backspace the instant after commit is almost always "that's not what I meant", and popping
     * the last stroke is more useful a response than either neighbouring tier: whole-word delete is
     * too blunt for a word you just finished, and a plain character delete operates on decoded or
     * autocorrected text that may not even resemble what was typed.
     *
     * Reconstructs the exact pre-commit state - composing word set back to what was committed,
     * session strokes restored - and then delegates to {@link #handleTapSwipeStrokeUndo}, so there
     * is exactly one place that pops a stroke and rewrites the word, not two copies of that logic
     * that could drift apart.
     *
     * @return true if a grace record existed, matched the live editor exactly, and was consumed.
     */
    private boolean handleTapSwipeGraceReopen(final Event event,
            final InputTransaction inputTransaction) {
        final TapSwipeGraceRecord record = mTapSwipeGraceRecord;
        if (record == null) return false;
        // Single-use regardless of outcome: a record that fails validation now will only fail the
        // same way again, and a stale reference must not survive to be misread later.
        mTapSwipeGraceRecord = null;

        // Whatever geometry was learned from this word described a word the user is now undoing.
        // Retracted before the validity checks below, deliberately: the rejection is real whether
        // or not the reopen itself can proceed.
        TapSwipeLearner.onWordRejected(record.committedWord);

        if (backspaceTapMode() != BackspaceTap.LAST_GESTURE) {
            if (DEBUG_TAPSWIPE) Log.d(TAG, "tapswipe grace reopen: disabled by setting");
            return false;
        }

        // No time limit. The record is replaced whenever another word commits, so it already only
        // ever describes the last word, and the two checks below prove that word is still sitting
        // untouched in front of the cursor. A clock would add an arbitrary cutoff without adding
        // any safety those checks do not already provide.
        final int expectedSelStart = record.selStartAfterWord + record.separator.length();
        if (mConnection.getExpectedSelectionStart() != expectedSelStart) {
            if (DEBUG_TAPSWIPE) Log.d(TAG, "tapswipe grace reopen: cursor moved");
            return false;
        }

        final int span = record.committedWord.length() + record.separator.length();
        final CharSequence before = mConnection.getTextBeforeCursor(span, 0);
        if (before == null || !TextUtils.equals(before, record.committedWord + record.separator)) {
            if (DEBUG_TAPSWIPE) {
                Log.d(TAG, "tapswipe grace reopen: text no longer matches, found '" + before + "'");
            }
            return false;
        }

        mConnection.deleteTextBeforeCursor(span);
        // The word is being fixed, so it was a mistake: one use comes back out of the history. Not
        // removed: a word with many uses keeps them (TapSwipePersonal).
        if (!TextUtils.isEmpty(record.committedWord)) forgetFreshWord(record.committedWord);

        final int[] codePoints = StringUtils.toCodePointArray(record.committedWord);
        mWordComposer.setComposingWord(codePoints, mImeHelper.getCodepointCoordinates(codePoints));
        // The capital the word was committed with becomes the word's shift record, so the
        // re-decode after the stroke undo keeps it (Suggest capitalizes from that record).
        if (!TextUtils.isEmpty(record.committedWord)
                && Character.isUpperCase(record.committedWord.codePointAt(0))) {
            mWordComposer.setCapitalizedModeAtStartComposingTime(WordComposer.CAPS_MODE_AUTO_SHIFTED);
        }
        setComposingTextInternal(getTextWithUnderline(record.committedWord), 1);

        mTapSwipeSession.restoreStrokes(record.strokes);
        org.futo.inputmethod.latin.tapswipe.TypingTestEvents.backspaceTier("grace_reopen", record.committedWord);
        mTapSwipeSession.noteComposingWrite(
                record.committedWord, mConnection.getExpectedSelectionStart());

        if (DEBUG_TAPSWIPE) {
            Log.d(TAG, "tapswipe grace reopen: '" + record.committedWord + "' ("
                    + record.strokes.size() + " stroke(s) restored)");
        }

        // State now matches exactly what it would have been one keystroke earlier, before the word
        // committed - so the ordinary mid-word path takes it from here.
        final boolean handled = handleTapSwipeStrokeUndo(event, inputTransaction);
        refreshTapSwipePeckIndicator();
        return handled;
    }

    /**
     * Removes the one space after a finished word, and keeps the last word reopenable without it.
     * See {@link org.futo.inputmethod.latin.tapswipe.WholeWordDelete#spaceFirst}.
     *
     * @return true when the space was removed and the backspace is done
     */
    private boolean deleteSpaceBeforeWord() {
        if (mWordComposer.isComposingWord()) return false;
        final CharSequence before = mConnection.getTextBeforeCursor(2, 0);
        if (before == null || !org.futo.inputmethod.latin.tapswipe.WholeWordDelete.spaceFirst(before)) {
            return false;
        }
        final int cursor = mConnection.getExpectedSelectionStart();
        mConnection.deleteTextBeforeCursor(1);
        // The reopen record for the last word expects its separator in front of the cursor. That
        // space is now gone, so the record describes the word with no separator, at the same place.
        final TapSwipeGraceRecord record = mTapSwipeGraceRecord;
        if (record != null && " ".equals(record.separator)
                && record.selStartAfterWord + 1 == cursor) {
            mTapSwipeGraceRecord = new TapSwipeGraceRecord(record.strokes, record.committedWord, "",
                    record.selStartAfterWord, record.createdAtMs);
        }
        mSpaceState = SpaceState.NONE;
        org.futo.inputmethod.latin.tapswipe.TypingTestEvents.backspaceTier("space_first", null);
        return true;
    }

    private int backspaceTapMode() {
        return DataStoreHelper.getSetting(
                SwipeDecoderDictionaryKt.getTapSwipeBackspaceTapSetting());
    }

    /**
     * Whether a tap on backspace should remove a whole word once the last word is out of reach.
     *
     * True for both word-removing modes. Under LAST_GESTURE the gesture tier handles the last word,
     * and everything older falls through to here.
     */
    public boolean isTapSwipeWholeWordBackspace() {
        final int mode = backspaceTapMode();
        return isTapSwipeMode()
                && (mode == BackspaceTap.LAST_GESTURE || mode == BackspaceTap.WHOLE_WORD);
    }

    /**
     * Tier 1: removes the last stroke from the word in progress and rewrites what remains.
     *
     * @return true if the backspace was fully handled and the caller must return immediately.
     */
    private boolean handleTapSwipeStrokeUndo(final Event event,
            final InputTransaction inputTransaction) {
        // Noted before the pop, because what was removed decides how the remainder is rewritten.
        final java.util.List<TapSwipeSession.Stroke> before = mTapSwipeSession.getStrokes();
        final boolean poppedSwipe = !before.isEmpty()
                && before.get(before.size() - 1).getKind() == TapSwipeSession.Kind.SWIPE;

        if (!mTapSwipeSession.popLastStroke()) return false;
        org.futo.inputmethod.latin.tapswipe.TypingTestEvents.backspaceTier("stroke_undo", null);

        // Redraw from what is left. The brightest trail is what the next tap removes, so it has
        // to go with the stroke it stood for.
        publishGestureTrail();

        // Popping the last stroke ends the word. Clear the composing region the same way the
        // ordinary delete path does; an empty commit is what actually erases it, including under
        // the emulated-composing input connection.
        if (!mTapSwipeSession.isOpen()) {
            mWordComposer.reset(true);
            mConnection.commitText("", 1);
            resetTapSwipeSession("stroke undo emptied the word");
            inputTransaction.setRequiresUpdateSuggestions();
            if (DEBUG_TAPSWIPE) Log.d(TAG, "tapswipe stroke undo -> word cleared");
            return true;
        }

        if (mTapSwipeSession.getHasSwipe()) {
            // Still a swiped word: re-decode what is left. The result arrives asynchronously and
            // is applied by onUpdateTailBatchInputCompleted, whose generation guard now rejects
            // anything computed before the pop.
            //
            // The composer must be in batch mode for that re-decode. A reopened word was put back
            // with setComposingWord, which is not batch mode, so the request took the typed-letters
            // path, which lists the composer's text first: the old word ("cats") came back as the
            // top suggestion and won, whatever the decoder now read ("cat"). Found 2026-11-14.
            if (!mWordComposer.isBatchMode()) {
                mWordComposer.setBatchInputWord(mWordComposer.getTypedWord());
            }
            if (DEBUG_TAPSWIPE) {
                Log.d(TAG, "tapswipe stroke undo -> re-decoding "
                        + mTapSwipeSession.getStrokes().size() + " stroke(s)");
            }
            postUpdateSuggestionStrip(SuggestedWords.INPUT_STYLE_TAIL_BATCH);
            inputTransaction.setRequiresUpdateSuggestions();
            return true;
        }

        // A swipe was just removed and none is left, so the composing text is still the word that
        // swipe was decoded into. The remaining strokes are taps, and taps spell themselves, so the
        // word is now their literal.
        //
        // Deleting one code point here instead would leave the decoded word short of a letter,
        // which is not what any surviving stroke says. Typing "working" as three taps and a swipe
        // and then undoing gesture by gesture used to give "workin", "worki", "work", and then an
        // empty field: four presses, each removing one letter of a decode that no longer applied,
        // rather than one press removing the swipe and three removing the taps.
        if (poppedSwipe) {
            final String literal = mTapSwipeSession.getLiteralText();
            if (literal.isEmpty()) {
                mWordComposer.reset(true);
                mConnection.commitText("", 1);
                resetTapSwipeSession("stroke undo left no spellable strokes");
                inputTransaction.setRequiresUpdateSuggestions();
                return true;
            }
            final int[] codePoints = StringUtils.toCodePointArray(literal);
            mWordComposer.setComposingWord(
                    codePoints, mImeHelper.getCodepointCoordinates(codePoints));
            setComposingTextInternal(getTextWithUnderline(literal), 1);
            mTapSwipeSession.noteComposingWrite(
                    literal, mConnection.getExpectedSelectionStart());
            inputTransaction.setRequiresUpdateSuggestions();
            if (DEBUG_TAPSWIPE) {
                Log.d(TAG, "tapswipe stroke undo -> swipe removed, back to literal '" + literal
                        + "' (" + mTapSwipeSession.getStrokes().size() + " tap(s) left)");
            }
            return true;
        }

        // A tap was removed from a word that was already only taps, so the composing text is the
        // literal and one code point comes off it.
        //
        // Deliberately NOT rewritten from the session's derived literalText: a code point the
        // layout cannot place (an apostrophe, say) never became a stroke, so that string can be
        // missing characters the composer legitimately holds. That risk is accepted above, where
        // the alternative is provably wrong, and avoided here, where it is not.
        //
        // Handled here rather than by falling through to the ordinary delete branch, because that
        // branch would change the composing word without telling the session - and the next
        // validate-on-read would then see a word that no longer matches lastComposedText and
        // discard the whole session, losing the taps that are still part of this word.
        mWordComposer.applyProcessedEvent(event);
        if (mWordComposer.isComposingWord()) {
            final String remaining = mWordComposer.getTypedWord();
            setComposingTextInternal(getTextWithUnderline(remaining), 1);
            mTapSwipeSession.noteComposingWrite(
                    remaining, mConnection.getExpectedSelectionStart());
            if (DEBUG_TAPSWIPE) {
                Log.d(TAG, "tapswipe stroke undo -> literal '" + remaining + "', "
                        + mTapSwipeSession.getStrokes().size() + " stroke(s) left");
            }
        } else {
            mConnection.commitText("", 1);
            resetTapSwipeSession("stroke undo emptied the literal");
        }
        StatsUtils.onBackspacePressed(1);
        inputTransaction.setRequiresUpdateSuggestions();
        return true;
    }

    /**
     * Tier 2: deletes the whole word before the cursor, plus one trailing space if the cursor sits
     * just after one.
     *
     * The trailing space goes with the word on purpose. Words are committed together with their
     * separator, so leaving the space behind would mean two presses to undo one word - which reads
     * as the delete not having worked.
     *
     * Declines any position where the character before the cursor is not part of a word, so ending
     * a sentence and changing your mind about the full stop costs the stop and not the word. The
     * rule itself lives in {@link WholeWordDelete}, which is unit tested.
     *
     * @return true if something was deleted and the caller must return immediately.
     */
    private boolean deleteLastCommittedWord(final InputTransaction inputTransaction) {
        // 48 mirrors the word-mode lookback used by the auto-repeat path.
        final CharSequence before = mConnection.getTextBeforeCursor(48, 0);
        if (TextUtils.isEmpty(before)) return false;

        final SettingsValues settingsValues = inputTransaction.mSettingsValues;
        final int lengthToDelete = WholeWordDelete.lengthToDelete(
                before, settingsValues::isWordCodePoint);
        if (lengthToDelete <= 0) return false;

        // What the word was, for unlearning. The trailing space is deleted with the word and was
        // never part of it.
        String removed =
                before.subSequence(before.length() - lengthToDelete, before.length()).toString();
        if (removed.endsWith(" ")) removed = removed.substring(0, removed.length() - 1);

        unlearnWord(removed, inputTransaction.mSettingsValues, Constants.EVENT_BACKSPACE);
        mConnection.deleteTextBeforeCursor(lengthToDelete);
        StatsUtils.onBackspaceWordDelete(lengthToDelete);
        inputTransaction.setRequiresUpdateSuggestions();
        if (DEBUG_TAPSWIPE) {
            Log.d(TAG, "tapswipe whole-word backspace removed '" + removed + "' ("
                    + lengthToDelete + " chars)");
        }
        return true;
    }

    /**
     * Removes the word before the cursor, for the upward swipe on the delete key.
     *
     * Takes punctuation and digit runs with the word, where a tap declines both. A tap is
     * ambiguous, so it defers to a character delete and lets the user decide with a second press.
     * This gesture is a statement, so it acts.
     *
     * A word still being typed is cleared outright rather than unwound one stroke at a time. The
     * gesture asked for the word to go.
     */
    public void deleteWordBeforeCursor() {
        mConnection.beginBatchEdit();
        try {
            if (mWordComposer.isComposingWord()) {
                mWordComposer.reset(true);
                mConnection.commitText("", 1);
                resetTapSwipeSession("swipe up deleted the word in progress");
                return;
            }

            final CharSequence before = mConnection.getTextBeforeCursor(48, 0);
            if (TextUtils.isEmpty(before)) return;

            final int lengthToDelete = WholeWordDelete.lengthToWhitespace(before);
            if (lengthToDelete <= 0) return;

            final String freshSnapshot = textBeforeSelectionEnd();
            final int freshEnd = mConnection.getExpectedSelectionEnd();
            mConnection.deleteTextBeforeCursor(lengthToDelete);
            forgetFreshWordsDeleted(freshSnapshot, freshEnd);
            StatsUtils.onBackspaceWordDelete(lengthToDelete);
        } finally {
            mConnection.endBatchEdit();
        }
    }

    /**
     * Redraws the word's gestures from the session.
     *
     * Called after every change to the strokes. Publishing the whole list rather than adding or
     * removing one at a time is what keeps the drawing and the evidence in agreement: there is one
     * order and one count, and no way for the two to drift.
     *
     * Cheap enough to run on every stroke change. A word holds a handful of strokes, and the
     * points are already in memory.
     */
    private void publishGestureTrail() {
        if (!DataStoreHelper.getSetting(
                SwipeDecoderDictionaryKt.getTapSwipeWordTrailsSetting())) {
            return;
        }
        final float keyWidth = mImeHelper.getKeyboardSwitcher().getMainKeyboardView() != null
                ? SwipeDecoderDictionary.letterKeyWidthPx() : 0f;

        final java.util.List<TapSwipeSession.Stroke> strokes = mTapSwipeSession.getStrokes();
        final java.util.ArrayList<WordGestureTrail.Gesture> out =
                new java.util.ArrayList<>(strokes.size());
        for (final TapSwipeSession.Stroke s : strokes) {
            // A stroke with no view points was recorded without a touch position. Nothing to draw,
            // and it is skipped rather than guessed at.
            if (!s.getHasViewPoints()) continue;
            final float[] xs = s.getViewX();
            final float[] ys = s.getViewY();

            // A short stroke is only a tap if it also stayed on one key. The box is allowed to be
            // in the wrong place by up to the cap the learned model may shift a key, so a finger
            // that consistently lands off-centre is not read as swiping.
            final float[] box = SwipeDecoderDictionary.keyBoundsAt(xs[0], ys[0]);
            final boolean stayedOnOneKey = box != null && WordGestureTrail.withinKey(
                    xs, ys, box[0], box[1], box[2], box[3],
                    keyWidth * TapSwipeTouchModel.MAX_SHIFT_FRACTION);

            out.add(new WordGestureTrail.Gesture(
                    WordGestureTrail.looksLikeTap(xs, ys, keyWidth, stayedOnOneKey), xs, ys));
        }
        WordGestureTrail.publish(out);
    }

    /**
     * Offers the just-finished word to the adaptive touch model.
     *
     * Wrapped because it runs on the commit path: learning is a nice-to-have, and nothing about it
     * is worth failing a keystroke over.
     */
    /**
     * Learned key geometry without the TapSwipe input model (2026-11-12).
     *
     * The learner needs a word's strokes and the word that was committed. The input model collects
     * strokes in its word session; stock typing collects none. So while the input model is off and
     * learned geometry is on, this records each tap's real position and each gesture's points into a
     * separate session used only for learning, never for decoding. Every commit goes through
     * {@link #commitChosenWord}, which hands the learner the word and clears the session. A backspace,
     * a cursor move or a new field clears it too, since the strokes would no longer match the word.
     *
     * Nothing here changes what stock typing produces. With learned geometry off, none of it runs.
     */
    private final TapSwipeSession mStockGeometrySession = new TapSwipeSession();
    private long mStockGeometryOriginMs = -1;

    private boolean isStockGeometryLearning() {
        return !isTapSwipeMode() && TapSwipeLearner.isEnabled() && isTapSwipeLearningAllowed();
    }

    private long stockGeometryOrigin() {
        if (!mStockGeometrySession.isOpen() || mStockGeometryOriginMs < 0) {
            mStockGeometryOriginMs = SystemClock.uptimeMillis();
        }
        return mStockGeometryOriginMs;
    }

    private void recordStockGeometryTap(final int codePoint, final int rawX, final int rawY) {
        if (!isStockGeometryLearning()) return;
        try {
            float[] pos = SwipeDecoderDictionary.normalizedTapPosition(rawX, rawY);
            if (pos == null) pos = SwipeDecoderDictionary.normalizedKeyPosition(codePoint);
            if (pos == null) return;
            final long origin = stockGeometryOrigin();
            mStockGeometrySession.addTap(codePoint, pos[0], pos[1],
                    (float) (SystemClock.uptimeMillis() - origin), TapSwipeSession.Hand.LEFT,
                    rawX, rawY);
        } catch (Throwable t) {
            Log.e(TAG, "stock geometry tap record failed", t);
        }
    }

    private void recordStockGeometrySwipe(final InputPointers batchPointers) {
        if (!isStockGeometryLearning()) return;
        try {
            final TapSwipeNormalizers norm = SwipeDecoderDictionary.currentNormalizers();
            if (norm == null) return;
            final long origin = stockGeometryOrigin();
            mStockGeometrySession.addSwipeSegments(batchPointers.getGestureSegments(),
                    BatchInputArbiter.getBatchOriginTime(), origin, norm.getX(), norm.getY());
        } catch (Throwable t) {
            Log.e(TAG, "stock geometry swipe record failed", t);
        }
    }

    private void learnStockGeometry(final SettingsValues settingsValues, final String word) {
        if (isTapSwipeMode()) return;
        try {
            if (isStockGeometryLearning() && mStockGeometrySession.isOpen() && word != null) {
                TapSwipeLearner.onWordFinalized(
                        mImeHelper.getContext(), mStockGeometrySession, word, settingsValues);
            }
        } catch (Throwable t) {
            Log.e(TAG, "stock geometry learning failed", t);
        } finally {
            mStockGeometrySession.reset("committed");
        }
    }

    private void maybeLearnTapSwipeGeometry(final SettingsValues settingsValues) {
        if (!TapSwipeLearner.isEnabled()) return;
        if (!isTapSwipeLearningAllowed()) return;
        try {
            final LastComposedWord last = mLastComposedWord;
            final String committed = (last != null && last.mCommittedWord != null)
                    ? last.mCommittedWord.toString() : "";
            if (committed.isEmpty()) return;
            TapSwipeLearner.onWordFinalized(
                    mImeHelper.getContext(), mTapSwipeSession, committed, settingsValues);
        } catch (Throwable t) {
            Log.e(TAG, "tapswipe geometry learning failed", t);
        }
    }

    /**
     * Offers a manually picked word to the adaptive touch model as ground truth.
     *
     * Wrapped like its tier-1 counterpart: learning is a nice-to-have and must never take down a
     * keystroke.
     */
    private void maybeLearnTapSwipeCorrection(final SettingsValues settingsValues,
            final String pickedWord) {
        if (!isTapSwipeMode() || !TapSwipeLearner.isEnabled()) return;
        if (TextUtils.isEmpty(pickedWord)) return;
        try {
            TapSwipeLearner.onWordCorrected(
                    mImeHelper.getContext(), mTapSwipeSession, pickedWord, settingsValues);
        } catch (Throwable t) {
            Log.e(TAG, "tapswipe correction learning failed", t);
        }
    }

    /**
     * Repaints the keyboard so a changed typing speed reaches the space bar.
     *
     * Only when the readout is switched on: the speed changes once per committed word, which is a
     * fine rate to redraw at, but not one worth paying for when nothing is displaying it.
     */
    private void refreshSpacebarSpeed() {
        if (!DataStoreHelper.getSetting(SwipeDecoderDictionaryKt.getTapSwipeWpmSetting())) return;
        MainKeyboardView view = mImeHelper.getKeyboardSwitcher().getMainKeyboardView();
        if (view == null) view = KeyboardSwitcher.getInstance().getMainKeyboardView();
        if (view != null) view.invalidateAllKeys();
    }

    /** Discards the session. Safe to call unconditionally. */
    private void resetTapSwipeSession(final String reason) {
        cancelTapSwipePeckIdleCheck();
        mTapSwipeSession.reset(reason);
        mTapSwipeSessionOriginMs = -1;
        mTapSwipeWordFromSplit = false;
        // The drawn gestures belong to the word that just ended. This is the one place every route
        // out of a word passes through, so it is the only place they need clearing.
        WordGestureTrail.clear();
        refreshTapSwipePeckIndicator();
    }

    /**
     * Shows key borders while a word is being pecked out, and hides them again the moment a swipe
     * joins the word or the word is finished. Cheap: this only flips a flag consulted at draw time
     * (see {@link TapSwipeUiState}), so no theme rebuild is involved.
     */
    private void refreshTapSwipePeckIndicator() {
        final TapSwipeMode wanted = isTapSwipeMode() ? tapSwipeMode() : TapSwipeMode.SWIPE;
        if (!TapSwipeUiState.set(wanted)) return;

        MainKeyboardView view = mImeHelper.getKeyboardSwitcher().getMainKeyboardView();
        if (view == null) {
            // Fall back to the singleton: the helper's switcher can hand back null depending on
            // which view is currently attached.
            view = KeyboardSwitcher.getInstance().getMainKeyboardView();
        }
        if (DEBUG_TAPSWIPE) {
            Log.d(TAG, "tapswipe mode -> " + wanted
                    + " (composingSize=" + mWordComposer.size()
                    + " hasSwipe=" + mTapSwipeSession.getHasSwipe()
                    + " medianGap=" + mTapSwipeSession.medianTapGapMs() + "ms"
                    + " fastRun=" + mTapSwipeFastTapRun + "/" + tapSwipeLegacyTapRun()
                    + " view=" + (view == null ? "null" : "ok") + ")");
        }
        if (view != null) {
            view.invalidateAllKeys();

            // A tick on the way *into* peck, and only there. Peck changes what typing does - no
            // autocorrect, the word committed verbatim - and since it can now engage on its own
            // after an idle pause, the user may not have knowingly caused it. A haptic reaches them
            // regardless of where they are looking, which no on-screen indicator can claim.
            //
            // Entering only: leaving peck happens as a side effect of finishing the word or
            // swiping, both of which the user just did deliberately, so there is nothing to report.
            if (wanted == TapSwipeMode.PECK
                    && Settings.getInstance().getCurrent().mVibrateOn) {
                // GESTURE_THRESHOLD_ACTIVATE is what this codebase already uses for crossing into a
                // mode (see the language-swipe threshold), and is exactly what happened here. It
                // needs API 34; below that a key-release tick is the closest available, and no
                // FLAG_IGNORE_GLOBAL_SETTING either way - the keyboard's own vibrate setting is
                // checked above, and someone who disabled haptics system-wide meant it.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    view.performHapticFeedback(HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE);
                } else {
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY_RELEASE);
                }
            }
        }
    }

    /**
     * Absorbs a completed gesture into the open session. Called once per batch, on finger lift,
     * before the tail-batch suggestion request is dispatched.
     */
    private void absorbBatchIntoTapSwipeSession(final InputPointers batchPointers) {
        // The word is no longer the one a split decided, so it stops being verbatim on that account.
        mTapSwipeWordFromSplit = false;
        final TapSwipeNormalizers norm = SwipeDecoderDictionary.currentNormalizers();
        if (norm == null) return;

        final long batchOrigin = BatchInputArbiter.getBatchOriginTime();
        final TapSwipeSession session = tapSwipeSession();
        // The first stroke of a word establishes the timeline. Testing the session rather than only
        // the stored value is what makes that true: the session can drop itself from inside
        // validateOrReset, which never passes through resetTapSwipeSession, so a word could open on
        // an origin belonging to a word from minutes ago. That put a 128 second gap between two
        // strokes made half a second apart.
        if (mTapSwipeSessionOriginMs < 0 || !session.isOpen()) {
            mTapSwipeSessionOriginMs = batchOrigin > 0 ? batchOrigin : SystemClock.uptimeMillis();
        }

        final int added = session.addSwipeSegments(batchPointers.getGestureSegments(), batchOrigin,
                mTapSwipeSessionOriginMs, norm.getX(), norm.getY(),
                (x, y) -> SwipeDecoderDictionary.nearestLetter(x, y),
                SwipeDecoderDictionary.normalizedKeyWidth());
        org.futo.inputmethod.latin.tapswipe.TypingTestEvents.swipeAbsorbed(added, session.getStrokes().size(), session.getGeneration());
        publishGestureTrail();
        // A swipe joining the word ends peck mode immediately, and proves this is not someone
        // who only taps, so legacy-tap mode drops too.
        clearLegacyTapRun();
        cancelTapSwipePeckIdleCheck();
        refreshTapSwipePeckIndicator();
        if (DEBUG_TAPSWIPE) {
            Log.d(TAG, "tapswipe absorbed " + added + " segment(s); session now "
                    + session.getStrokes().size() + " stroke(s)");
        }
    }

    /**
     * Records a tap as evidence for the word in progress.
     *
     * Taps are recorded even in peck mode (no swipe yet). They stay inert - peck words are never
     * decoded - but if a swipe arrives later, the taps that preceded it are already part of the
     * word and get decoded together with it. That is what makes "tap H, tap E, tap L, swipe L to
     * O" resolve to "hello".
     */
    private void absorbTapIntoTapSwipeSession(final int codePoint, final int rawX, final int rawY) {
        // Cleared before the early return below on purpose: the word grew whether or not the layout
        // could place this key, so it is no longer the word a split decided.
        mTapSwipeWordFromSplit = false;
        // Where the finger actually landed, when we have it and the preference is on. The decoder
        // reads shape, so an off-centre tap is evidence rather than noise - and it puts the tap
        // stream in the same continuous space as the swipe stream they fuse with, instead of
        // quantising taps to key centres while swipes stay continuous.
        // Always the real position since 2026-11-12: the "Use exact tap positions" setting is gone.
        // Key centres were strictly less information, and the learner needs the real positions.
        float[] pos = SwipeDecoderDictionary.normalizedTapPosition(rawX, rawY);
        // Fall back to the key centre: PointerTracker reports NOT_A_COORDINATE for any key without
        // proximity correction, and the layout may not be applied yet.
        if (pos == null) pos = SwipeDecoderDictionary.normalizedKeyPosition(codePoint);
        if (pos == null) return; // not a letter on this layout; nothing decodable to record

        // uptimeMillis, not currentTimeMillis: gesture segment times derive from
        // MotionEvent.getEventTime(), which is on the uptime clock. Mixing the two would put taps
        // and swipes on timelines offset by an arbitrary amount. (Harmless today, since each
        // segment is resampled relative to its own first point and the beam search never sees
        // timestamps at all - but only by accident, so keep the clocks consistent.)
        final long now = SystemClock.uptimeMillis();
        // As in absorbBatch: the first stroke of a word establishes the timeline, and a session that
        // dropped itself leaves the stored origin behind.
        if (mTapSwipeSessionOriginMs < 0 || !mTapSwipeSession.isOpen()) {
            mTapSwipeSessionOriginMs = now;
        }
        // A tap joins the stream of its pointer, as a swipe does. Sequential taps and swipes all
        // arrive as pointer 0, so they still form one ordered sequence in the left stream. A tap made
        // by a second finger while the first is down (pointer 1) goes to the right stream, and the
        // decoder interleaves the two by the lexicon. Before 2026-11-11 every tap went left, so a
        // second-thumb tap landed after the swipe it belonged inside: "then" read as "the". See
        // TapSwipeTapPointer.
        final TapSwipeSession.Hand hand = org.futo.inputmethod.latin.tapswipe.TapSwipeTapPointer
                .handFor(org.futo.inputmethod.latin.tapswipe.TapSwipeTapPointer.consume());
        final long downMs = org.futo.inputmethod.latin.tapswipe.TapSwipeTapPointer.consumeDownTime();
        mTapSwipeSession.addTap(codePoint, pos[0], pos[1],
                (float) (now - mTapSwipeSessionOriginMs), hand,
                rawX, rawY,
                downMs > 0 ? (float) (downMs - mTapSwipeSessionOriginMs) : Float.NaN);
        org.futo.inputmethod.latin.tapswipe.TypingTestEvents.tapAdded(codePoint, mTapSwipeSession.getStrokes().size(),
                mTapSwipeSession.getGeneration(), hand.name());
        publishGestureTrail();
    }

    /**
     * The pending-space state, for the debug panel.
     *
     * PHANTOM means a space is owed and the next letter will write it. That is the state to look at
     * when a word appears to split on its own: a phantom armed after a gesture, plus a session that
     * drops before the next tap, inserts a space in the middle of a word without the automatic split
     * being involved at all.
     */
    public String debugSpaceState() {
        switch (mSpaceState) {
            case SpaceState.NONE: return "NONE";
            case SpaceState.DOUBLE: return "DOUBLE";
            case SpaceState.SWAP_PUNCTUATION: return "SWAP_PUNCTUATION";
            case SpaceState.WEAK: return "WEAK";
            case SpaceState.PHANTOM: return "PHANTOM";
            case SpaceState.ANTIPHANTOM: return "ANTIPHANTOM";
            case SpaceState.SYMBOL_PREFIX: return "SYMBOL_PREFIX";
            default: return String.valueOf(mSpaceState);
        }
    }

    /** Whether the automatic word split is switched on. */
    private boolean isTapSwipeAutoSplitEnabled() {
        return DataStoreHelper.getSetting(SwipeDecoderDictionaryKt.getTapSwipeAutoSplitSetting());
    }

    /**
     * The dictionary answers {@link TapSwipeWordSplit} needs.
     *
     * Pair probability is still unwired: it lives on {@code BinaryDictionary} rather than on
     * {@code Dictionary}, so reaching it means adding a method to the base class and overriding it in
     * the two wrappers. Until then the rule falls back to the fused word's own rarity.
     */
    private final TapSwipeWordSplit.Lexicon mTapSwipeLexicon = new TapSwipeWordSplit.Lexicon() {
        @Override
        public boolean isWord(final String text) {
            if (TextUtils.isEmpty(text)) return false;
            if (mDictionaryFacilitator.isValidSuggestionWord(text)) return true;
            // A tapped letter arrives shifted on a capitalised layout, and the decoder answers in
            // lower case. Checking both keeps `I` a word without also accepting a proper noun's
            // lower-case form as one.
            final String lower = lowerCased(text);
            return !lower.equals(text) && mDictionaryFacilitator.isValidSuggestionWord(lower);
        }

        @Override
        public int frequency(final String text) {
            if (TextUtils.isEmpty(text)) return TapSwipeWordSplit.UNKNOWN_FREQUENCY;
            final int direct = mDictionaryFacilitator.getWordFrequency(text);
            if (direct != Dictionary.NOT_A_PROBABILITY) return direct;
            // Same reason as isWord: a sentence-initial word arrives capitalised while the
            // dictionaries hold it in lower case, and reporting it as unknown would make a common
            // word look rare.
            final String lower = lowerCased(text);
            if (lower.equals(text)) return TapSwipeWordSplit.UNKNOWN_FREQUENCY;
            final int folded = mDictionaryFacilitator.getWordFrequency(lower);
            return folded == Dictionary.NOT_A_PROBABILITY
                    ? TapSwipeWordSplit.UNKNOWN_FREQUENCY : folded;
        }

        @Override
        public int pairFrequency(final String first, final String second) {
            return TapSwipeWordSplit.UNKNOWN_FREQUENCY;
        }
    };

    private String lowerCased(final String text) {
        return text.toLowerCase(getDictionaryFacilitatorLocale());
    }

    /**
     * Every place the open word could break in two.
     *
     * A gesture run followed by a tap run can break anywhere inside that tap run, not only where the
     * kind changes. `this` typed as a gesture over t, h, i plus a tapped `s` leaves the taps `s`,
     * `i`, `s`. Only the boundary after the first of them is right. Treating the whole run as one
     * word gave `to sis`: `to` was the gesture read on its own, and `sis` was every tap after it.
     *
     * Each boundary needs a reading of the strokes in front of it, and that is not recomputed here.
     * The decode covering exactly those strokes already produced it. See
     * {@link #mTapSwipeReadingByStrokes}.
     */
    private java.util.List<TapSwipeWordSplit.Option> buildTapSwipeSplitOptions(
            final SuggestedWords suggestedWords) {
        final java.util.List<TapSwipeWordSplit.Option> options = new java.util.ArrayList<>();
        final int strokeCount = mTapSwipeSession.getStrokes().size();
        if (strokeCount < 2) return options;

        final java.util.List<String> candidates = new java.util.ArrayList<>(suggestedWords.size());
        for (int i = 0; i < suggestedWords.size(); i++) {
            final String word = suggestedWords.getWord(i);
            if (word != null && !word.isEmpty()) candidates.add(word);
        }

        final int leadingSwipes = mTapSwipeSession.leadingSwipeCount();

        if (leadingSwipes == 0) {
            // Taps first, then a gesture. The only boundary is where the kind changes. One inside
            // the leading taps would leave a tail holding both taps and a gesture, and a tail has to
            // be describable on its own.
            final int at = mTapSwipeSession.soleKindChange();
            if (at < 1) return options;
            final TapSwipeWordSplit.Boundary boundary = TapSwipeWordSplit.boundaryFor(
                    "", mTapSwipeSession.tapTextIn(0, at), true, candidates,
                    mTapSwipeSession.gapMsAt(at));
            if (boundary != null) options.add(new TapSwipeWordSplit.Option(at, boundary));
            return options;
        }

        // A gesture run then a tap run. Anything else, such as a gesture after taps after a gesture,
        // is declined rather than guessed at.
        if (leadingSwipes >= strokeCount) return options;
        if (!mTapSwipeSession.tapsOnlyFrom(leadingSwipes)) return options;

        for (int at = leadingSwipes; at < strokeCount; at++) {
            final String head = mTapSwipeSession.readingFor(at);
            // Skip a boundary with no reading rather than declining the whole word. Declining was a
            // guard against readings left over from an earlier word, and that is now prevented at
            // the source by keeping them on the session. A decode that produced nothing is common,
            // and it must not stop the boundaries either side of it from being judged.
            if (head == null || head.isEmpty()) continue;
            final TapSwipeWordSplit.Boundary boundary = TapSwipeWordSplit.boundaryFor(
                    head, mTapSwipeSession.tapTextIn(at, strokeCount), false, candidates,
                    mTapSwipeSession.gapMsAt(at));
            if (boundary != null) options.add(new TapSwipeWordSplit.Option(at, boundary));
        }
        return options;
    }

    /**
     * Commits the head of the open word and reopens the tail as a word of its own.
     *
     * Runs on the main thread, from the decode-apply path, after the generation guard. The commit is
     * the irreversible part, so nothing here may run on a stale decode.
     *
     * The separator recorded is a space that is never written. {@code SpaceState.PHANTOM} puts it in
     * when the tail word reaches the editor, so a split never leaves a trailing space behind for the
     * user to delete, and punctuation typed next drops it as usual.
     *
     * @param at the boundary index the verdict was computed for, passed in rather than recomputed so
     *           the split cannot act on a different boundary than the one that was judged
     * @return true when the word was split, so the caller must not apply its own candidate
     */
    /**
     * Whether the word being composed should get an auto space when the pause timer fires. See
     * {@link org.futo.inputmethod.latin.tapswipe.TapSwipeAutoSpace}. Only words that hold a swipe: a
     * word of taps alone gets no auto space.
     */
    public boolean isTapSwipeAutoSpaceWanted(final SettingsValues settingsValues) {
        if (!isTapSwipeMode()) return false;
        if (mAutoSpaceHeld) return false;
        // Spaceless typing finds its own spaces. When it hands letters to this path, the cursor sits
        // inside existing text to fix it, and a space after a pause would split the word.
        if (org.futo.inputmethod.latin.tapswipe.TapSwipeSpaceless.getEnabled()) return false;
        if (!DataStoreHelper.getSetting(SwipeDecoderDictionaryKt.getTapSwipeAutoSpaceSetting())) return false;
        if (settingsValues == null || !settingsValues.shouldInsertSpacesAutomatically()) return false;
        // Tap-only mode: the user is typing like on a plain keyboard. No auto space at all.
        if (isTapSwipeLegacyTapActive()) return false;
        if (!mTapSwipeSession.isOpen()) return false;
        if (mTapSwipeSession.getHasSwipe()) return true;
        // A word of taps only. Peck mode spells a word out: it ends with a space the user presses.
        if (tapSwipeMode() == TapSwipeMode.PECK) return false;
        // Otherwise only a common short word gets the space: `is`, `a`, `I`, `the`. A longer run of
        // taps, or letters that are not a word, wait for more taps or for peck mode.
        final String typed = mTapSwipeSession.tapTextIn(0, mTapSwipeSession.getStrokes().size())
                .toLowerCase(java.util.Locale.ROOT);
        return org.futo.inputmethod.latin.tapswipe.TapSwipeSegmenter.ONE_LETTER_WORDS.contains(typed)
                || org.futo.inputmethod.latin.tapswipe.TapSwipeSegmenter.COMMON_SHORT_WORDS.contains(typed);
    }

    /** Whether the open word has been written to the editor, so a space can follow it. */
    public boolean isTapSwipeWordOnScreen() {
        if (!(mTapSwipeSession.isOpen() && mTapSwipeSession.getHasComposed()
                && mWordComposer.isComposingWord())) return false;
        // With a swipe in the word, the decode of every stroke must have been written. A tapped
        // first letter is on screen before the swipe's decode lands, and the space then committed
        // just that letter ("w" for "which", seen in replays on 2026-11-14).
        return !mTapSwipeSession.getHasSwipe()
                || mTapSwipeSession.readingFor(mTapSwipeSession.getStrokes().size()) != null;
    }

    /** Identifies the word for the auto space timer: the session generation and stroke count. */
    public long tapSwipeAutoSpaceStamp() {
        return ((long) mTapSwipeSession.getGeneration() << 20) | mTapSwipeSession.getStrokes().size();
    }

    /**
     * True after a backspace, until the next tap or swipe, or a space the user presses. A backspace
     * means the user is fixing something, and a space that follows by itself would get in the way.
     */
    private boolean mAutoSpaceHeld = false;

    /** Holds the auto space timer off. See {@link #mAutoSpaceHeld}. */
    public void holdAutoSpace() {
        mAutoSpaceHeld = true;
        org.futo.inputmethod.latin.tapswipe.TapSwipeAutoSpace.cancel();
    }

    /**
     * True for the first stroke of a word that started soon after the auto space timer's space,
     * with nothing typed since. That word may rejoin the one the space ended. See
     * attachTapSwipePrefix.
     */
    private boolean mRejoinEligible = false;

    /**
     * How soon after an auto space a new word may still rejoin the previous one. The user's next
     * word starts a median of 400 ms after the space (90% within 940 ms), and a pause inside a word
     * looks the same, so the window is wide and the decoder's score decides.
     */
    private static final long REJOIN_WINDOW_MS = 1500;

    /**
     * Gives the session the previous word as a prefix, at the first stroke of a word that may
     * rejoin it. The decoder then judges the two together in the background. The screen does not
     * change unless the joined reading clearly wins (applyTapSwipeRejoin).
     */
    private void attachTapSwipePrefix() {
        if (!mRejoinEligible) return;
        mRejoinEligible = false;
        final TapSwipeGraceRecord record = mTapSwipeGraceRecord;
        if (record == null || !" ".equals(record.separator) || record.sessionOriginMs < 0) return;
        boolean hasSwipe = false;
        for (final TapSwipeSession.Stroke s : record.strokes) {
            if (s.getKind() == TapSwipeSession.Kind.SWIPE) { hasSwipe = true; break; }
        }
        if (!hasSwipe) return;
        // The previous word and its space must still sit right before this word.
        final String composing = mWordComposer.isComposingWord() ? mWordComposer.getTypedWord() : "";
        final String expected = record.committedWord + " " + composing;
        final CharSequence before = mConnection.getTextBeforeCursor(expected.length(), 0);
        if (before == null || !TextUtils.equals(before, expected)) return;
        final float shift = (float) (record.sessionOriginMs - mTapSwipeSessionOriginMs);
        final java.util.List<TapSwipeSession.Stroke> moved = new java.util.ArrayList<>();
        for (final TapSwipeSession.Stroke s : record.strokes) moved.add(s.shifted(shift));
        mTapSwipeSession.setPrefix(new TapSwipeSession.Prefix(moved, record.committedWord));
    }

    /**
     * Replaces "previous word, space, this word" with the joined word, and makes the two stroke
     * lists one word. Called when the rejoin verdict for the current strokes says join.
     *
     * @return true when the rejoin was applied
     */
    private boolean applyTapSwipeRejoin(final SettingsValues settingsValues, final String joinedWord,
            final String secondWordReading) {
        final TapSwipeSession.Prefix prefix = mTapSwipeSession.getPrefix();
        if (prefix == null || TextUtils.isEmpty(joinedWord)) return false;
        final String composing = mWordComposer.isComposingWord() ? mWordComposer.getTypedWord() : "";
        final String expected = prefix.getWord() + " " + composing;
        final CharSequence before = mConnection.getTextBeforeCursor(expected.length(), 0);
        if (before == null || !TextUtils.equals(before, expected)) return false;

        final java.util.List<TapSwipeSession.Stroke> all = new java.util.ArrayList<>(prefix.getStrokes());
        all.addAll(mTapSwipeSession.getStrokes());
        // The two words apart, offered in the suggestion strip once the joined word commits.
        // When the second part's first decode is what triggered the join, nothing of it was written
        // yet, so its reading comes from that decode.
        final String second = !composing.isEmpty() ? composing : secondWordReading;
        mPendingRejoinAlternative = TextUtils.isEmpty(second) ? null : prefix.getWord() + " " + second;
        String word = joinedWord;
        final boolean capital = Character.isUpperCase(prefix.getWord().codePointAt(0));
        if (capital) word = capitalizeFirst(word);

        mConnection.beginBatchEdit();
        setComposingTextInternal("", 1);
        mConnection.deleteTextBeforeCursor(prefix.getWord().length() + 1);
        mConnection.endBatchEdit();
        mTapSwipeSession.reset("rejoin");
        mTapSwipeSession.restoreStrokes(all);
        if (capital) {
            mWordComposer.setCapitalizedModeAtStartComposingTime(WordComposer.CAPS_MODE_AUTO_SHIFTED);
        }
        applyTapSwipeCandidate(settingsValues, word, false, false);
        unlearnWord(prefix.getWord(), settingsValues, Constants.EVENT_REVERT);
        TapSwipeLearner.onWordRejected(prefix.getWord());
        mTapSwipeGraceRecord = null;
        mSpaceState = SpaceState.NONE;
        publishGestureTrail();
        org.futo.inputmethod.latin.tapswipe.TypingTestEvents.rejoined(prefix.getWord(), word);
        // Same word, new identity: the countdown that was running for it still stands.
        org.futo.inputmethod.latin.tapswipe.TapSwipeAutoSpace.restamp();
        return true;
    }

    /**
     * A word of taps has no decode to apply, so its rejoin verdict (computed by the typing query on
     * the decode thread) is picked up shortly after the tap instead. Without this, "cat" + pause +
     * tapped "s" showed "cat s" until the word ended.
     */
    private void scheduleTapRejoinCheck(final SettingsValues settingsValues) {
        if (mTapSwipeSession.getPrefix() == null || mTapSwipeSession.getHasSwipe()) return;
        final int gen = mTapSwipeSession.getGeneration();
        final int count = mTapSwipeSession.getStrokes().size();
        for (final long delay : new long[] {120, 260}) {
            mTapSwipeIdleHandler.postDelayed(() -> {
                if (!mTapSwipeSession.isCurrent(gen) || mTapSwipeSession.getStrokes().size() != count) return;
                if (maybeApplyTapSwipeRejoin(settingsValues)) {
                    // The joined word holds a swipe, so it now wants its auto space.
                    org.futo.inputmethod.latin.tapswipe.TapSwipeAutoSpace.onAllFingersUp();
                }
            }, delay);
        }
    }

    private boolean decodeCoversWholeWordForRejoin(final int covered) {
        return mTapSwipeSession.isOpen() && covered == mTapSwipeSession.getStrokes().size();
    }

    /** The apart reading of a rejoined word, until it commits. See handleSeparatorEvent. */
    private String mPendingRejoinAlternative = null;
    /** What the last segmented commit wrote, and its one-word alternative. */
    private String mLastSegmentShown = null;
    private String mLastSegmentAlternative = null;

    /**
     * Other readings of the words just committed, shown first in the suggestion strip. Tapping one
     * replaces [shown] with that reading. Valid only while exactly [shown] plus [separator] sits
     * before the cursor and nothing is being composed.
     */
    private static final class AlternativeOffer {
        final String shown;
        final String separator;
        final List<SuggestedWordInfo> infos;

        AlternativeOffer(String shown, List<String> replacements, String separator) {
            this.shown = shown;
            this.separator = separator;
            this.infos = new ArrayList<>();
            for (final String r : replacements) {
                infos.add(new SuggestedWordInfo(r, "", 0, SuggestedWordInfo.KIND_CORRECTION, null, 0, 0));
            }
        }

        SuggestedWordInfo find(final SuggestedWordInfo info) {
            for (final SuggestedWordInfo i : infos) if (i == info) return i;
            return null;
        }
    }

    private AlternativeOffer mAlternativeOffer = null;

    /**
     * Words learned since the last letter typed, oldest first, each with the word before it:
     * {word, previous word or null}. A word deleted or swapped while it is still here was a
     * mistake, and gives back the use it was learned with (forgetOneUse). Several words when a
     * split committed them together. Ended by the next letter or swipe, not by spaces or
     * punctuation. Asked 2026-11-15.
     */
    private final ArrayList<String[]> mFreshWords = new ArrayList<>();

    private void noteFreshWord(final String word, final NgramContext context) {
        final CharSequence prev = context == null ? null : context.getNthPrevWord(1);
        mFreshWords.add(new String[] { word, prev == null ? null : prev.toString() });
        while (mFreshWords.size() > 4) mFreshWords.remove(0);
    }

    /** Gives back one use of [word] if it is fresh. */
    private void forgetFreshWord(final String word) {
        for (int i = mFreshWords.size() - 1; i >= 0; i--) {
            if (mFreshWords.get(i)[0].equals(word)) {
                mDictionaryFacilitator.forgetOneUse(mFreshWords.get(i)[1], word);
                mFreshWords.remove(i);
                return;
            }
        }
    }

    /** The text up to the end of the selection, or up to the cursor. For forgetFreshWordsDeleted. */
    private String textBeforeSelectionEnd() {
        if (mFreshWords.isEmpty()) return null;
        final CharSequence before = mConnection.getTextBeforeCursor(80, 0);
        if (before == null) return null;
        if (!mConnection.hasSelection()) return before.toString();
        final CharSequence selected = mConnection.getSelectedText(0);
        return selected == null ? null : before.toString() + selected;
    }

    /**
     * After a delete: gives back one use of each fresh word the delete reached into.
     *
     * [snapshot] is the text before the delete, up to [endBefore], where the delete started. The
     * fresh words must sit at its end, followed only by spaces and punctuation; then the delete
     * reached a word when it removed more than what follows it. Checking the text itself, not the
     * cursor's travels, keeps this right for the delete key's slide, which selects first.
     */
    private void forgetFreshWordsDeleted(final String snapshot, final int endBefore) {
        if (snapshot == null || mFreshWords.isEmpty() || endBefore < 0) return;
        final int deleted = endBefore - mConnection.getExpectedSelectionStart();
        if (deleted <= 0) return;
        int at = snapshot.length();
        while (at > 0 && !Character.isLetterOrDigit(snapshot.charAt(at - 1))) at--;
        for (int i = mFreshWords.size() - 1; i >= 0; i--) {
            final String word = mFreshWords.get(i)[0];
            final int start = at - word.length();
            if (start < 0 || !snapshot.regionMatches(start, word, 0, word.length())) return;
            if (start > 0 && Character.isLetterOrDigit(snapshot.charAt(start - 1))) return;
            if (deleted <= snapshot.length() - at) return;
            mDictionaryFacilitator.forgetOneUse(mFreshWords.get(i)[1], word);
            org.futo.inputmethod.latin.tapswipe.TypingTestEvents.backspaceTier("forget_use", word);
            mFreshWords.remove(i);
            at = start;
            while (at > 0 && snapshot.charAt(at - 1) == ' ') at--;
        }
    }

    /** At most this many readings are offered, so a three-slot strip keeps one prediction. */
    private static final int MAX_OFFERED_READINGS = 2;

    private void registerAlternativeOffer(final String shown, final List<String> alternatives,
            final String separator) {
        mAlternativeOffer = null;
        if (TextUtils.isEmpty(shown) || alternatives == null) return;
        final boolean capital = Character.isUpperCase(shown.codePointAt(0));
        final ArrayList<String> list = new ArrayList<>();
        for (String a : alternatives) {
            if (list.size() >= MAX_OFFERED_READINGS) break;
            if (TextUtils.isEmpty(a)) continue;
            if (capital) a = capitalizeFirst(a);
            if (a.equalsIgnoreCase(shown)) continue;
            boolean seen = false;
            for (final String b : list) seen |= b.equalsIgnoreCase(a);
            if (!seen) list.add(a);
        }
        if (list.isEmpty()) return;
        mAlternativeOffer = new AlternativeOffer(shown, list, separator);
        org.futo.inputmethod.latin.tapswipe.TypingTestEvents.alternativeOffered(shown,
                TextUtils.join("|", list));
    }

    /**
     * Readings of a committed word from its suggestion list, best first, for the alternative
     * chips. Only plain words: no emoji, punctuation, or predictions.
     */
    private List<String> decoderReadings(final SuggestedWords words) {
        final ArrayList<String> out = new ArrayList<>();
        if (words == null) return out;
        for (int i = 0; i < words.size(); i++) {
            final SuggestedWordInfo info = words.getInfo(i);
            final int kind = info.getKind();
            if (kind != SuggestedWordInfo.KIND_TYPED && kind != SuggestedWordInfo.KIND_CORRECTION
                    && kind != SuggestedWordInfo.KIND_COMPLETION
                    && kind != SuggestedWordInfo.KIND_WHITELIST) continue;
            final String w = info.mWord;
            if (TextUtils.isEmpty(w) || !w.matches("[\\p{L}'\\-]+")) continue;
            out.add(w);
        }
        return out;
    }

    /**
     * The alternative chips for the suggestion strip, best first, or an empty list. See
     * {@link AlternativeOffer}.
     */
    public List<SuggestedWordInfo> tapSwipeAlternativeChips() {
        final AlternativeOffer offer = mAlternativeOffer;
        if (offer == null) return java.util.Collections.emptyList();
        // Never while a new word is being typed. A swipe's decode lands before anything of the word
        // is composed, and the chip put first in that list became the word: "but I" + swipe "was"
        // wrote "but" (user's test, 2026-11-14). The offer ends with the first new stroke.
        if (mWordComposer.isComposingWord() || mTapSwipeSession.isOpen()) {
            mAlternativeOffer = null;
            return java.util.Collections.emptyList();
        }
        final String expected = offer.shown + offer.separator;
        final CharSequence before = mConnection.getTextBeforeCursor(expected.length(), 0);
        if (before == null || !TextUtils.equals(before, expected)) {
            mAlternativeOffer = null;
            return java.util.Collections.emptyList();
        }
        return offer.infos;
    }

    /** Replaces the committed words with the picked reading. @return true if done */
    private boolean pickTapSwipeAlternative(final SettingsValues settingsValues,
            final SuggestedWordInfo picked) {
        final AlternativeOffer offer = mAlternativeOffer;
        mAlternativeOffer = null;
        if (offer == null || picked == null || mWordComposer.isComposingWord()) return false;
        final String expected = offer.shown + offer.separator;
        final CharSequence before = mConnection.getTextBeforeCursor(expected.length(), 0);
        if (before == null || !TextUtils.equals(before, expected)) return false;
        // The context before the words being replaced, for learning the picked word.
        final String[] shownWords = offer.shown.split(" ");
        final NgramContext contextBefore = mConnection.getNgramContextFromNthPreviousWord(
                settingsValues.mSpacingAndPunctuations, shownWords.length + 1);
        mConnection.beginBatchEdit();
        mConnection.deleteTextBeforeCursor(expected.length());
        mConnection.commitText(picked.mWord + offer.separator, 1);
        mConnection.endBatchEdit();
        // The words swapped out were a mistake: one use each comes back out of the history, and
        // their pairs with it (TapSwipePersonal). Not removed: they may be right elsewhere.
        for (final String w : shownWords) forgetFreshWord(w);
        // The picked word is what the user meant: count it, so it wins next time.
        if (!picked.mWord.contains(" ")
                && performAdditionToUserHistoryDictionary(settingsValues, picked.mWord, contextBefore, 1)) {
            noteFreshWord(picked.mWord, contextBefore);
        }
        mTapSwipeGraceRecord = null;
        mAutoSpaceWrittenAt = 0;
        org.futo.inputmethod.latin.tapswipe.TypingTestEvents.alternativePicked(offer.shown, picked.mWord);
        return true;
    }

    /** The rejoin verdict for the current strokes, applied if it says join. */
    private boolean maybeApplyTapSwipeRejoin(final SettingsValues settingsValues) {
        return maybeApplyTapSwipeRejoin(settingsValues, null);
    }

    private boolean maybeApplyTapSwipeRejoin(final SettingsValues settingsValues,
            final String secondWordReading) {
        if (mTapSwipeSession.getPrefix() == null) return false;
        final SwipeDecoderDictionary.Companion.Rejoin r = SwipeDecoderDictionary.rejoinFor(
                mTapSwipeSession.getGeneration(), mTapSwipeSession.getStrokes().size());
        return r != null && r.word != null && applyTapSwipeRejoin(settingsValues, r.word, secondWordReading);
    }

    /** When the auto space timer last wrote a space, or 0. See onCodeInput. */
    private long mAutoSpaceWrittenAt = 0;

    /** How long after an auto space a space press is taken as habit and ignored. */
    private static final long AUTO_SPACE_SWALLOW_MS = 1500;

    /** True when the space after an auto space was turned into a period. See onCodeInput. */
    private boolean mAutoPeriodWritten = false;

    /**
     * Turns the auto space before the cursor into ". ", as a double space would. Only after a
     * character that may end a sentence. See onCodeInput.
     */
    private boolean replaceAutoSpaceWithPeriod(final SettingsValues settingsValues) {
        final CharSequence lastTwo = mConnection.getTextBeforeCursor(3, 0);
        if (lastTwo == null || lastTwo.length() < 2) return false;
        final int length = lastTwo.length();
        if (lastTwo.charAt(length - 1) != Constants.CODE_SPACE) return false;
        final int firstCodePoint = Character.isSurrogatePair(lastTwo.charAt(0), lastTwo.charAt(1))
                ? Character.codePointAt(lastTwo, length - 3) : lastTwo.charAt(length - 2);
        if (!canBeFollowedByDoubleSpacePeriod(firstCodePoint)) return false;
        cancelDoubleSpacePeriodCountdown();
        mConnection.deleteTextBeforeCursor(1);
        mConnection.commitText(settingsValues.mSpacingAndPunctuations.sentenceSeparatorAndSpace, 1);
        mSpaceState = SpaceState.NONE;
        return true;
    }

    /** Called after the auto space timer pressed space. */
    public void noteAutoSpaceWritten() {
        mAutoSpaceWrittenAt = SystemClock.uptimeMillis();
    }

    /** The retired eager split. See onUpdateTailBatchInputCompleted. */
    private static final boolean EAGER_SPLIT = false;

    /**
     * Commits every word but the last of a segmented stroke list, at the finalizer.
     *
     * The segmenter ran on the decode thread after the decode of these exact strokes (same
     * generation, same stroke count), so its verdict describes what is on screen. Each word but the
     * last is written and committed with a space, the way the old split committed its head. The last
     * word is left composing, verbatim, with its own strokes, for the caller to commit with the
     * separator the user typed.
     *
     * @return true when the stroke list was committed as several words
     */
    private boolean commitTapSwipeSegments(final SettingsValues settingsValues) {
        if (!isTapSwipeAutoSplitEnabled()) return false;
        final java.util.List<TapSwipeSession.Stroke> strokes = mTapSwipeSession.getStrokes();
        final int generation = mTapSwipeSession.getGeneration();
        SwipeDecoderDictionary.Companion.Segmentation seg =
                SwipeDecoderDictionary.segmentationFor(generation, strokes.size());
        if (seg == null && hasEndTapsBesideSwipe(strokes)) {
            // The space came before the decode of the last stroke, and the segmenter after it,
            // had finished. Both run on the decode thread and need nothing from this one, so wait
            // for them, briefly. Without this, a fast space committed the whole stroke list as one
            // word: `this is` became `Tutsis`.
            final long start = SystemClock.uptimeMillis();
            while (seg == null && SystemClock.uptimeMillis() - start < SEGMENT_WAIT_MS) {
                SystemClock.sleep(5);
                seg = SwipeDecoderDictionary.segmentationFor(generation, strokes.size());
            }
            org.futo.inputmethod.latin.tapswipe.TypingTestEvents.segmentWait(
                    (int) (SystemClock.uptimeMillis() - start), seg != null);
        }
        if (seg == null || seg.words.size() < 2) return false;
        mLastSegmentAlternative = seg.alternative;
        final StringBuilder shownWords = new StringBuilder();
        org.futo.inputmethod.latin.tapswipe.TypingTestEvents.segmentCommitted(
                android.text.TextUtils.join(" ", seg.words), strokes.size());
        if (DEBUG_TAPSWIPE) Log.d(TAG, "tapswipe SEGMENT commit " + seg.words);

        // The segmenter works in lowercase. Case comes from what the user did: a tapped word keeps
        // the letters exactly as tapped (shift included), and the first word is capitalized when
        // shift was on as the word started (sentence start, or a shift press). Not from the reading
        // on screen: a proper-noun reading of the whole burst ("Diderot" for tapped "did" + swiped
        // "you") gave "Did you" mid-sentence (user's test, 2026-11-14). Without any capital rule,
        // "If not" at a sentence start became "if not".
        final boolean firstCapital = mWordComposer.wasShiftedNoLock();
        for (int i = 0; i < seg.words.size(); i++) {
            final int[] r = seg.ranges.get(i);
            String word = tappedTextOrNull(strokes, r[0], r[1]);
            if (word == null) word = seg.words.get(i);
            if (i == 0 && firstCapital) word = capitalizeFirst(word);
            word = displayFormOfSegment(word);
            if (shownWords.length() > 0) shownWords.append(' ');
            shownWords.append(word);
            if (i == seg.words.size() - 1) mLastSegmentShown = shownWords.toString();
            final int[] range = seg.ranges.get(i);
            final boolean last = i == seg.words.size() - 1;
            if (i > 0) {
                // A new word: its own strokes, and the space owed after the word before it.
                resetTapSwipeSession("segment");
                if (settingsValues.mAltSpacesMode != Settings.SPACES_MODE_NONE) {
                    mSpaceState = SpaceState.PHANTOM;
                }
                mTapSwipeSession.restoreStrokes(strokes.subList(range[0], range[1]));
                mTapSwipeSessionOriginMs = SystemClock.uptimeMillis();
            }
            // Verbatim: a stamped autocorrection from a query over the whole stroke list must not
            // replace any of these words. See isTapSwipeVerbatimWord.
            mTapSwipeWordFromSplit = true;
            applyTapSwipeCandidate(settingsValues, word, false, i > 0);
            if (!last) commitTyped(settingsValues, Constants.STRING_SPACE);
        }
        return true;
    }

    /** The longest the finalizer waits for the segmenter. See commitTapSwipeSegments. */
    private static final long SEGMENT_WAIT_MS = 250;

    /** Whether the segmenter has anything to judge: a swipe, and a tap at either end. */
    private static boolean hasEndTapsBesideSwipe(final java.util.List<TapSwipeSession.Stroke> strokes) {
        if (strokes.size() < 2) return false;
        int swipes = 0;
        for (final TapSwipeSession.Stroke s : strokes) {
            if (s.getKind() == TapSwipeSession.Kind.SWIPE) swipes++;
        }
        // Taps at an end, or two or more swipes (a short swipe at an end can be its own word).
        final boolean shortSwipes = DataStoreHelper.getSetting(
                SwipeDecoderDictionaryKt.getTapSwipeShortSwipeSplitSetting());
        return swipes > 0 && ((shortSwipes && swipes >= 2)
                || strokes.get(0).getKind() == TapSwipeSession.Kind.TAP
                || strokes.get(strokes.size() - 1).getKind() == TapSwipeSession.Kind.TAP);
    }

    /** The letters of strokes [from, to) as tapped, or null if any of them is a swipe. */
    private static String tappedTextOrNull(final java.util.List<TapSwipeSession.Stroke> strokes,
            final int from, final int to) {
        final StringBuilder sb = new StringBuilder();
        for (int i = from; i < to && i < strokes.size(); i++) {
            final TapSwipeSession.Stroke s = strokes.get(i);
            if (s.getKind() != TapSwipeSession.Kind.TAP || s.getCodePoint() <= 0) return null;
            sb.appendCodePoint(s.getCodePoint());
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private static String capitalizeFirst(final String word) {
        if (TextUtils.isEmpty(word)) return word;
        final int first = word.codePointAt(0);
        return new StringBuilder().appendCodePoint(Character.toUpperCase(first))
                .append(word.substring(Character.charCount(first))).toString();
    }

    /** A tapped `i` on its own is the pronoun. Everything else keeps its case. */
    private static String displayFormOfSegment(final String word) {
        return "i".equals(word) ? "I" : word;
    }

    private boolean performTapSwipeSplit(final SettingsValues settingsValues, final String head,
            final int at, final KeyboardSwitcher keyboardSwitcher) {
        // Checked again here, at the only place that commits. The caller checks it too, so this is
        // redundant by design: this method is the single point where a word is broken in two, and a
        // future caller that forgets the gate would otherwise change text with the feature off.
        if (!isTapSwipeMode() || !isTapSwipeAutoSplitEnabled()) return false;
        if (at < 1 || at >= mTapSwipeSession.getStrokes().size()) return false;
        org.futo.inputmethod.latin.tapswipe.TypingTestEvents.split(head, at, mTapSwipeSession.getStrokes().size());

        final java.util.List<TapSwipeSession.Stroke> headStrokes = mTapSwipeSession.strokesUpTo(at);
        final java.util.List<TapSwipeSession.Stroke> tailStrokes = mTapSwipeSession.strokesFrom(at);
        if (headStrokes.isEmpty() || tailStrokes.isEmpty()) return false;

        boolean tailHasSwipe = false;
        for (final TapSwipeSession.Stroke stroke : tailStrokes) {
            if (stroke.getKind() == TapSwipeSession.Kind.SWIPE) {
                tailHasSwipe = true;
                break;
            }
        }
        final String tailLiteral =
                mTapSwipeSession.tapTextIn(at, mTapSwipeSession.getStrokes().size());
        if (!tailHasSwipe && tailLiteral.isEmpty()) return false;

        if (DEBUG_TAPSWIPE) {
            Log.d(TAG, "tapswipe SPLIT head='" + head + "' at stroke " + at
                    + " tailHasSwipe=" + tailHasSwipe + " tailLiteral='" + tailLiteral + "'");
        }

        TapSwipeSplitDebug.notePerformed(head, at);

        // Write the head on its own, then finalize it the way a space would.
        applyTapSwipeCandidate(settingsValues, head, false, false);
        commitTyped(settingsValues, Constants.STRING_SPACE);
        // Geometry is deliberately not learned here. The learner aligns a word against the strokes
        // that produced it, and teaching it a word whose stroke list was just cut in half would
        // feed it a false alignment. Splitting words earn their geometry once the split itself is
        // trusted.
        captureTapSwipeGraceRecord(headStrokes);
        resetTapSwipeSession("automatic split");
        if (settingsValues.mAltSpacesMode != Settings.SPACES_MODE_NONE) {
            mSpaceState = SpaceState.PHANTOM;
        }

        // Reopen the tail. restoreStrokes leaves the anchor clear, so the session reports itself as
        // not yet composed and the write below counts as the first stroke of a word - which is what
        // consumes the phantom space above.
        mTapSwipeSession.restoreStrokes(tailStrokes);
        mTapSwipeSessionOriginMs = SystemClock.uptimeMillis();
        // Set before anything writes the tail, so a suggestion result that lands during or after
        // this cannot mark the word auto-correctable. See isTapSwipeVerbatimWord.
        mTapSwipeWordFromSplit = true;
        publishGestureTrail();

        if (tailHasSwipe) {
            // The swiped tail has no reading of its own yet, because every decode so far included
            // the taps. Ask for one. The composing region is legitimately empty until it lands: the
            // session has no anchor, so validate-on-read passes.
            postUpdateSuggestionStrip(SuggestedWords.INPUT_STYLE_TAIL_BATCH);
        } else {
            applyTapSwipeCandidate(settingsValues, tailLiteral, false, true);
        }

        refreshTapSwipePeckIndicator();
        keyboardSwitcher.requestUpdatingShiftState(getCurrentAutoCapsState(settingsValues));
        updateUiInputState();
        return true;
    }

    /**
     * Builds the evidence for the next decode, or null when TapSwipe is off or there is nothing to
     * decode. Mid-batch the in-progress stroke is unioned in from the live pointers; at tail batch
     * the session already owns it.
     */
    private TapSwipeDecodeInput buildTapSwipeDecodeInput(final int inputStyle) {
        if (!isTapSwipeMode()) return null;

        // Read without validation. This runs on the background suggestion thread, and validate-on-
        // read there raced the main thread: a tap that had updated the composer but not yet noted
        // its write looked like an outside edit, and the session was reset from the wrong thread.
        // The swipe's decode was then built from an empty session and the word was lost (seen as
        // "te" for "then", 2026-11-11). Validation belongs to input handling on the main thread; a
        // decode built from a session that later proves stale is dropped by the generation guard.
        final TapSwipeSession session = mTapSwipeSession;
        final boolean midBatch = inputStyle == SuggestedWords.INPUT_STYLE_UPDATE_BATCH;
        return TapSwipeInputBuilder.build(
                session,
                midBatch ? mWordComposer.getInputPointers().getGestureSegments() : null,
                midBatch ? SwipeDecoderDictionary.currentNormalizers() : null,
                BatchInputArbiter.getBatchOriginTime(),
                mTapSwipeSessionOriginMs,
                (x, y) -> SwipeDecoderDictionary.nearLetters(x, y),
                SwipeDecoderDictionary.normalizedKeyWidth());
    }

    private void clearRememberedSuggestedWords() {
        synchronized(mRememberedSuggestedWords) {
            mRememberedSuggestedWords.clear();
        }
    }

    @Nullable
    private SuggestedWords lookupSuggestedWords(int cursor, String word) {
        synchronized(mRememberedSuggestedWords) {
            for (Iterator<RememberedSuggestedWords> it = mRememberedSuggestedWords.descendingIterator(); it.hasNext(); ) {
                RememberedSuggestedWords candidate = it.next();

                if (cursor > candidate.endPosition || cursor < candidate.startPosition) {
                    continue;
                }
                if (!candidate.word.equals(word)) {
                    SuggestedWordInfo info = candidate.suggestions.getAutoCorrectCandidate();
                    if (info == null) {
                        continue;
                    }
                    if (!info.mWord.equals(word)) {
                        continue;
                    }
                }

                return candidate.suggestions.copyWithoutWord(word);
            }
        }
        return null;
    }

    private void rememberSuggestedWords(int cursor, String word, SuggestedWords suggestions) {
        if(suggestions.isEmpty()) return;

        synchronized(mRememberedSuggestedWords) {
            if (!mRememberedSuggestedWords.isEmpty()) {
                RememberedSuggestedWords last = mRememberedSuggestedWords.getLast();
                if (last.startPosition == cursor) {
                    mRememberedSuggestedWords.removeLast();
                }
            }
            mRememberedSuggestedWords.add(new RememberedSuggestedWords(cursor, word, suggestions));

            while (mRememberedSuggestedWords.size() > 12) {
                mRememberedSuggestedWords.removeFirst();
            }
        }
    }

    private void offsetRememberedWords(int cursor, int delta) {
        synchronized(mRememberedSuggestedWords) {
            for (Iterator<RememberedSuggestedWords> it = mRememberedSuggestedWords.descendingIterator(); it.hasNext(); ) {
                RememberedSuggestedWords words = it.next();
                if (words.endPosition >= cursor) {
                    if (delta > 0) words.endPosition += delta;
                    else words.startPosition += delta;
                }
            }
        }
    }

    public void afterEventCursorDelta(int cursor, int delta) {
        if(delta != 0) offsetRememberedWords(cursor, delta);
    }

    /**
     * Create a new instance of the input logic.
     * @param imeHelper the interface to access IME stuff
     * @param suggestionStripViewAccessor an object to access the suggestion strip view.
     * @param dictionaryFacilitator facilitator for getting suggestions and updating user history
     * dictionary.
     */
    /** The newest InputLogic, for spaceless typing, which writes through its connection. */
    private static java.lang.ref.WeakReference<InputLogic> sLatest;

    @androidx.annotation.Nullable
    public static InputLogic latest() {
        return sLatest == null ? null : sLatest.get();
    }

    /**
     * Spaceless typing (TapSwipeSpaceless) starts a stretch of text: a word this class was composing
     * (typed while fixing text, or in peck mode) is committed first, so the first reading does not
     * replace it. Spaceless typing writes through {@link #mConnection} from here on, so its writes are
     * expected selection updates, not cursor moves.
     */
    public void spacelessBegin() {
        if (mWordComposer.isComposingWord()) {
            commitTyped(Settings.getInstance().getCurrent(), LastComposedWord.NOT_A_SEPARATOR);
        }
        mConnection.finishComposingText();
        mConnection.send();
        mSpaceState = SpaceState.NONE;
    }

    /**
     * Whether a selection update reports spaceless typing's own write. With FUTO's internal
     * composing (the default), composing text is not a composing span in the editor, so the span
     * cannot tell; the connection's expected cursor can.
     */
    public boolean spacelessIsOwnUpdate(final int oldSelStart, final int newSelStart, final int oldSelEnd,
            final int newSelEnd, final int composingStart, final int composingEnd) {
        return mConnection.isBelatedExpectedUpdate(oldSelStart, newSelStart, oldSelEnd, newSelEnd,
                composingStart, composingEnd);
    }

    /** Spaceless typing shows its open words as composing text. */
    public void spacelessSetComposing(final CharSequence text) {
        mConnection.beginBatchEdit();
        mConnection.setComposingText(text, 1);
        mConnection.endBatchEdit();
        mConnection.send();
        mSpaceState = SpaceState.NONE;
        spacelessUpdateShift();
    }

    /**
     * Spaceless typing commits [committed] as final text and keeps [stillComposing] as composing
     * text after it. With [phantomSpace], the next word or digit gets a space before it, as after a
     * swipe ("word" then a digit types "word 5"); punctuation does not.
     */
    public void spacelessCommit(final CharSequence committed, final CharSequence stillComposing,
            final boolean phantomSpace) {
        mConnection.beginBatchEdit();
        mConnection.setComposingText(committed, 1);
        mConnection.finishComposingText();
        if (stillComposing.length() > 0) mConnection.setComposingText(stillComposing, 1);
        mConnection.endBatchEdit();
        mConnection.send();
        mSpaceState = phantomSpace ? SpaceState.PHANTOM : SpaceState.NONE;
        spacelessUpdateShift();
    }

    /**
     * Spaceless typing types letters without this class seeing them, so the keyboard's automatic
     * capitals were never updated: it stayed shifted from the start of the field, and the next
     * word typed normally (a peck word) came out capitalized.
     */
    private void spacelessUpdateShift() {
        mImeHelper.getKeyboardSwitcher().requestUpdatingShiftState(
                getCurrentAutoCapsState(Settings.getInstance().getCurrent()));
    }

    /**
     * Whether a word is in the main dictionary or the user's own words, for spaceless typing's
     * unknown-word cost. The swipe language model's own list (32,768 words) lacks informal words
     * ("yup", "nope"), which a cost based on it alone buried.
     */
    public boolean spacelessIsKnownWord(final String word) {
        try {
            return mDictionaryFacilitator.isValidSuggestionWord(word)
                    || mDictionaryFacilitator.isValidSuggestionWord(word.toLowerCase(java.util.Locale.ROOT));
        } catch (final RuntimeException e) {
            return true;
        }
    }

    /**
     * Spaceless typing committed these words: they go into the user history, each with the word
     * before it, as typed words do. Not in fields that turn learning off.
     */
    public void spacelessLearn(final java.util.List<String> words, @androidx.annotation.Nullable final String before) {
        final SettingsValues settingsValues = Settings.getInstance().getCurrent();
        String prev = before;
        for (final String w : words) {
            if (w.isEmpty()) continue;
            final NgramContext ctx = prev == null ? NgramContext.BEGINNING_OF_SENTENCE
                    : new NgramContext(new NgramContext.WordInfo(prev));
            performAdditionToUserHistoryDictionary(settingsValues, w, ctx, 1);
            prev = w;
        }
    }

    /** Words spaceless typing put in the suggestion strip, so a pick of one goes back to it. */
    @androidx.annotation.Nullable
    private java.util.List<String> mSpacelessSuggestions;

    /**
     * Spaceless typing shows choices for its last open word: the current reading first (the middle
     * slot), then the next best words for the same strokes.
     */
    public void spacelessShowSuggestions(final java.util.List<String> words) {
        mSpacelessSuggestions = new java.util.ArrayList<>(words);
        final ArrayList<SuggestedWordInfo> infos = new ArrayList<>();
        int score = words.size();
        for (final String w : words) {
            infos.add(new SuggestedWordInfo(w, "", 1000 + score--, SuggestedWordInfo.KIND_CORRECTION,
                    null, 0, 0, SuggestedWordInfo.NOT_AN_INDEX, null));
        }
        mIme.showSuggestionStrip(new SuggestedWords(infos, null, null, false, false, false,
                SuggestedWords.INPUT_STYLE_TYPING, SuggestedWords.NOT_A_SEQUENCE_NUMBER));
    }

    /** Spaceless typing closed its words: its choices no longer apply. */
    public void spacelessClearSuggestions() {
        if (mSpacelessSuggestions == null) return;
        mSpacelessSuggestions = null;
        mIme.setNeutralSuggestionStrip();
    }

    /**
     * Spaceless typing reopens the words it just committed: [deleteCount] characters before the
     * cursor go (the words and the space or period typed after them), and [composing] comes back
     * as composing text.
     */
    public void spacelessReopen(final int deleteCount, final CharSequence composing) {
        mConnection.beginBatchEdit();
        mConnection.deleteTextBeforeCursor(deleteCount);
        mConnection.setComposingText(composing, 1);
        mConnection.endBatchEdit();
        mConnection.send();
        mSpaceState = SpaceState.NONE;
        spacelessUpdateShift();
    }

    /** Spaceless typing types plain text (the comma gesture). */
    public void spacelessCommitText(final CharSequence text, final boolean phantomSpace) {
        mConnection.beginBatchEdit();
        mConnection.commitText(text, 1);
        mConnection.endBatchEdit();
        mConnection.send();
        mSpaceState = phantomSpace ? SpaceState.PHANTOM : SpaceState.NONE;
        spacelessUpdateShift();
    }

    public InputLogic(final IMEHelper imeHelper,
          final SuggestionStripViewAccessor suggestionStripViewAccessor,
          final DictionaryFacilitator dictionaryFacilitator,
          final GeneralIME ime) {
        sLatest = new java.lang.ref.WeakReference<>(this);
        mSuggestionStripViewAccessor = suggestionStripViewAccessor;
        mWordComposer = new WordComposer();
        mConnection = new RichInputConnection(imeHelper);
        mInputLogicHandler = InputLogicHandler.NULL_HANDLER;
        mSuggest = new Suggest(dictionaryFacilitator);
        mDictionaryFacilitator = dictionaryFacilitator;
        mImeHelper = imeHelper;
        mIme = ime;
    }

    private int numCursorUpdatesSinceInputStarted = 0;
    /**
     * Initializes the input logic for input in an editor.
     *
     * Call this when input starts or restarts in some editor (typically, in onStartInputView).
     *
     * @param combiningSpec the combining spec string for this subtype
     * @param settingsValues the current settings values
     */
    public void startInput(final String combiningSpec, final SettingsValues settingsValues) {
        mFreshWords.clear();
        // Speed is per text field: a fresh field is a fresh measurement.
        WpmTracker.reset();
        mEnteredText = null;
        mWordBeingCorrectedByCursor = null;
        numCursorUpdatesSinceInputStarted = 0;
        mTapSwipeGraceRecord = null;
        mStockGeometrySession.reset("new field");
        org.futo.inputmethod.latin.tapswipe.TapSwipePeckRequest.clear();
        org.futo.inputmethod.latin.tapswipe.TapSwipePeckRequest.setListener(this::refreshTapSwipePeckIndicator);
        mConnection.finishComposingText(); // On screen rotation in case we were composing, finish composition before resetting
        mConnection.onStartInput();
        if (!mWordComposer.getTypedWord().isEmpty()) {
            // For messaging apps that offer send button, the IME does not get the opportunity
            // to capture the last word. This block should capture those uncommitted words.
            // The timestamp at which it is captured is not accurate but close enough.
            StatsUtils.onWordCommitUserTyped(
                    mWordComposer.getTypedWord(), mWordComposer.isBatchMode());
        }
        mWordComposer.restartCombining(combiningSpec);
        resetComposingState(true /* alsoResetLastComposedWord */);
        mDeleteCount = 0;
        mSpaceState = SpaceState.NONE;
        mRecapitalizeStatus.disable(); // Do not perform recapitalize until the cursor is moved once
        mCurrentlyPressedHardwareKeys.clear();
        mSuggestedWords = SuggestedWords.getEmptyInstance();

        synchronized(mLastEvents) {
            mLastEvents.clear();
        }
        clearRememberedSuggestedWords();

        final EditorInfo ei = getCurrentInputEditorInfo();
        if(ei != null && !mConnection.resetCachesUponCursorMoveAndReturnSuccess(
            ei.initialSelStart, ei.initialSelEnd, false)) {
            // Sometimes, while rotating, for some reason the framework tells the app we are not
            // connected to it and that means we can't refresh the cache. In this case, schedule
            // a refresh later.
            // We try resetting the caches up to 5 times before giving up.
            // TODO: Not sure this is necessary anymore
        }

        // In some cases (namely, after rotation of the device) editorInfo.initialSelStart is lying
        // so we try using some heuristics to find out about these and fix them.
        mConnection.tryFixLyingCursorPosition();
        mConnection.updateICCursor(-1, mConnection.mExpectedSelStart, -1, mConnection.mExpectedSelEnd);

        cancelDoubleSpacePeriodCountdown();
        if (InputLogicHandler.NULL_HANDLER == mInputLogicHandler) {
            mInputLogicHandler = new InputLogicHandler(null, this);
        } else {
            mInputLogicHandler.reset();
        }

        if (settingsValues.mShouldShowLxxSuggestionUi) {
            mConnection.requestCursorUpdates(true /* enableMonitor */,
                    true /* requestImmediateCallback */);
        }

        restartSuggestionsOnWordTouchedByCursor(
                settingsValues, null,
                true,
                mImeHelper.getCurrentKeyboardScriptId()
        );
    }

    /**
     * Call this when the subtype changes.
     * @param combiningSpec the spec string for the combining rules
     * @param settingsValues the current settings values
     */
    public void onSubtypeChanged(final String combiningSpec, final SettingsValues settingsValues) {
        finishInput();
        startInput(combiningSpec, settingsValues);
    }

    /**
     * Call this when the orientation changes.
     * @param settingsValues the current values of the settings.
     */
    public void onOrientationChange(final SettingsValues settingsValues) {
        // If !isComposingWord, #commitTyped() is a no-op, but still, it's better to avoid
        // the useless IPC of {begin,end}BatchEdit.
        if (mWordComposer.isComposingWord()) {
            mConnection.beginBatchEdit();
            // If we had a composition in progress, we need to commit the word so that the
            // suggestionsSpan will be added. This will allow resuming on the same suggestions
            // after rotation is finished.
            commitTyped(settingsValues, LastComposedWord.NOT_A_SEPARATOR);
            mConnection.endBatchEdit();
        }
    }

    /**
     * Clean up the input logic after input is finished.
     */
    public void finishInput() {
        rememberCommittedEmail();
        resetInput();
        clearRememberedSuggestedWords();
    }

    private void resetInput() {
        cancelTapSwipePeckIdleCheck();
        if (mWordComposer.isComposingWord()) {
            mConnection.finishComposingText();
            StatsUtils.onWordCommitUserTyped(
                    mWordComposer.getTypedWord(), mWordComposer.isBatchMode());
        }
        mIsAutoCorrectionIndicatorOn = false;
        resetComposingState(true /* alsoResetLastComposedWord */);
        mInputLogicHandler.reset();
        mSuggestionStripViewAccessor.setNeutralSuggestionStrip();
    }

    // Normally this class just gets out of scope after the process ends, but in unit tests, we
    // create several instances of LatinIME in the same process, which results in several
    // instances of InputLogic. This cleans up the associated handler so that tests don't leak
    // handlers.
    public void recycle() {
        final InputLogicHandler inputLogicHandler = mInputLogicHandler;
        mInputLogicHandler = InputLogicHandler.NULL_HANDLER;
        inputLogicHandler.destroy();
        mDictionaryFacilitator.closeDictionaries();
    }

    void postUpdateSuggestionStrip(int style) {
        mIme.updateSuggestions(style);
    }

    /**
     * React to a string input.
     *
     * This is triggered by keys that input many characters at once, like the ".com" key or
     * some additional keys for example.
     *
     * @param settingsValues the current values of the settings.
     * @param event the input event containing the data.
     * @return the complete transaction object
     */
    public InputTransaction onTextInput(final SettingsValues settingsValues, final Event event, final int keyboardShiftMode) {
        final String rawText = event.getTextToCommit().toString();
        final InputTransaction inputTransaction = new InputTransaction(settingsValues, event,
                SystemClock.uptimeMillis(), mSpaceState,
                getActualCapsMode(settingsValues, keyboardShiftMode));
        mConnection.beginBatchEdit();
        if (mWordComposer.isComposingWord()) {
            commitCurrentAutoCorrection(settingsValues, rawText);
        } else {
            resetComposingState(true /* alsoResetLastComposedWord */);
        }
        postUpdateSuggestionStrip(SuggestedWords.INPUT_STYLE_NONE);
        final String text = performSpecificTldProcessingOnTextInput(rawText);
        if (SpaceState.PHANTOM == mSpaceState) {
            insertAutomaticSpaceIfOptionsAndTextAllow(settingsValues);
        }

        if(event.mKeyCode == Constants.CODE_OUTPUT_TEXT_WITH_SPACES) {
            if(mConnection.cursorNotPrecededByWhitespace()) mConnection.commitText(" ", 1);
        }
        mConnection.commitText(text, 1);
        StatsUtils.onWordCommitUserTyped(mEnteredText, mWordComposer.isBatchMode());

        if(event.mKeyCode == Constants.CODE_OUTPUT_TEXT_WITH_SPACES) {
            insertOrSetPhantomSpace(settingsValues);
        }
        mConnection.endBatchEdit();
        // Space state must be updated before calling updateShiftState
        mSpaceState = SpaceState.NONE;
        mEnteredText = text;
        mWordBeingCorrectedByCursor = null;
        inputTransaction.setDidAffectContents();
        inputTransaction.requireShiftUpdate(InputTransaction.SHIFT_UPDATE_NOW);
        return inputTransaction;
    }

    /** Only used when automatic spaces is set to NONE */
    private void insertSuggestionAndKeepComposing(final SettingsValues settingsValues,
                                                  final String word,
                                                  final boolean updateSuggestions) {
        final boolean needToUpdateSuggestionStrip = updateSuggestions && word != mWordComposer.getTypedWord();

        if(word.indexOf(' ') != -1 || mWordComposer.isBatchMode()) {
            commitChosenWord(settingsValues, word, LastComposedWord.COMMIT_TYPE_MANUAL_PICK,
                    LastComposedWord.NOT_A_SEPARATOR, 1);
            mLastComposedWord.deactivate();
            resetComposingWord(settingsValues, false);
        } else {
            final int[] codePoints = StringUtils.toCodePointArray(word);
            mWordComposer.setComposingWord(codePoints,
                    mImeHelper.getCodepointCoordinates(codePoints));
            setComposingTextInternal(word, 1);
        }

        if(needToUpdateSuggestionStrip) postUpdateSuggestionStrip(SuggestedWords.INPUT_STYLE_TYPING);
    }

    /**
     * A suggestion was picked from the suggestion strip.
     * @param settingsValues the current values of the settings.
     * @param suggestionInfo the suggestion info.
     * @param keyboardShiftState the shift state of the keyboard, as returned by
     *     {@link org.futo.inputmethod.keyboard.KeyboardSwitcher#getKeyboardShiftMode()}
     * @return the complete transaction object
     */
    // Called from {@link SuggestionStripView} through the {@link SuggestionStripView#Listener}
    // interface
    public InputTransaction onPickSuggestionManually(final SettingsValues settingsValues,
            final SuggestedWordInfo suggestionInfo, final int keyboardShiftState,
            final int currentKeyboardScriptId) {
        final SuggestedWords suggestedWords = mSuggestedWords;
        final String suggestion = suggestionInfo.mWord;
        org.futo.inputmethod.latin.tapswipe.TypingTestEvents.pick(suggestion, -1);
        // If this is a punctuation picked from the suggestion strip, pass it to onCodeInput
        if (suggestion.length() == 1 && suggestedWords.isPunctuationSuggestions()) {
            // We still want to log a suggestion click.
            StatsUtils.onPickSuggestionManually(mImeHelper.getContext(),
                    mSuggestedWords, suggestionInfo, mDictionaryFacilitator);
            // Word separators are suggested before the user inputs something.
            // Rely on onCodeInput to do the complicated swapping/stripping logic consistently.
            final Event event = Event.createPunctuationSuggestionPickedEvent(suggestionInfo);
            return onCodeInput(settingsValues, event, keyboardShiftState,
                    currentKeyboardScriptId);
        }

        final Event event = Event.createSuggestionPickedEvent(suggestionInfo);
        // Spaceless typing: a choice for its last open word replaces only that word.
        if (mSpacelessSuggestions != null && mSpacelessSuggestions.contains(suggestion)) {
            mSpacelessSuggestions = null;
            if (org.futo.inputmethod.latin.tapswipe.TapSwipeSpaceless.pickSuggestion(suggestion)) {
                final InputTransaction t = new InputTransaction(settingsValues,
                        event, SystemClock.uptimeMillis(), mSpaceState, keyboardShiftState);
                t.requireShiftUpdate(InputTransaction.SHIFT_UPDATE_NOW);
                return t;
            }
        }
        final InputTransaction inputTransaction = new InputTransaction(settingsValues,
                event, SystemClock.uptimeMillis(), mSpaceState, keyboardShiftState);
        // TapSwipe: the alternative chip after a split, a join, or a rejoin.
        final AlternativeOffer offer = mAlternativeOffer;
        if (offer != null && offer.find(suggestionInfo) != null) {
            pickTapSwipeAlternative(settingsValues, suggestionInfo);
            inputTransaction.setDidAffectContents();
            inputTransaction.setRequiresUpdateSuggestions();
            inputTransaction.requireShiftUpdate(InputTransaction.SHIFT_UPDATE_NOW);
            return inputTransaction;
        }
        // Manual pick affects the contents of the editor, so we take note of this. It's important
        // for the sequence of language switching.
        inputTransaction.setDidAffectContents();

        if(suggestionInfo.mKindAndFlags == SuggestedWordInfo.KIND_UNDO) {
            inputTransaction.setRequiresUpdateSuggestions();

            mConnection.finishComposingText();
            mWordComposer.reset(true);

            mConnection.commitText(suggestionInfo.mWord, 1);

            return inputTransaction;
        }

        if(mWordComposer.isComposingWord()) {
            rememberSuggestedWords(mConnection.getExpectedSelectionStart() - mWordComposer.sizeBeforeCursor(),
                    suggestion, suggestedWords);
        }

        mConnection.beginBatchEdit();
        if (SpaceState.PHANTOM == mSpaceState && suggestion.length() > 0
                // In the batch input mode, a manually picked suggested word should just replace
                // the current batch input text and there is no need for a phantom space.
                && !mWordComposer.isBatchMode()) {
            final int firstChar = Character.codePointAt(suggestion, 0);
            if (!settingsValues.isWordSeparator(firstChar)
                    || settingsValues.isUsuallyPrecededBySpace(firstChar)) {

                if(!mConnection.spacePrecedesComposingText())
                    insertAutomaticSpaceIfOptionsAndTextAllow(settingsValues);
            }
        }

        // TODO: We should not need the following branch. We should be able to take the same
        // code path as for other kinds, use commitChosenWord, and do everything normally. We will
        // however need to reset the suggestion strip right away, because we know we can't take
        // the risk of calling commitCompletion twice because we don't know how the app will react.
        if (suggestionInfo.isKindOf(SuggestedWordInfo.KIND_APP_DEFINED)) {
            mSuggestedWords = SuggestedWords.getEmptyInstance();
            mSuggestionStripViewAccessor.setNeutralSuggestionStrip();
            inputTransaction.requireShiftUpdate(InputTransaction.SHIFT_UPDATE_NOW);
            resetComposingState(true /* alsoResetLastComposedWord */);
            mConnection.commitCompletion(suggestionInfo.mApplicationSpecifiedCompletionInfo);
            mConnection.endBatchEdit();
            return inputTransaction;
        }

        // The logic for no auto-spaces is a little different, we need to stay in composing
        // state. If the suggestion has spaces in it, then we have to compose the final word.
        if(settingsValues.mAltSpacesMode == Settings.SPACES_MODE_NONE) {
            insertSuggestionAndKeepComposing(settingsValues, suggestion, true);
            mConnection.endBatchEdit();
            return inputTransaction;
        }

        // TapSwipe tier 2: picking a suggestion tells us what the gesture actually meant, while the
        // original strokes are still intact. Must run before commitChosenWord, which ends the
        // composing region and lets validate-on-read discard the session.
        maybeLearnTapSwipeCorrection(settingsValues, suggestion);

        commitChosenWord(settingsValues, suggestion, LastComposedWord.COMMIT_TYPE_MANUAL_PICK,
                LastComposedWord.NOT_A_SEPARATOR, suggestionInfo.isKindOf(SuggestedWordInfo.KIND_TYPED) ? 3 : 1);
        mConnection.endBatchEdit();

        // The word is over. Same reasoning as the separator path: clear unconditionally rather than
        // relying on validate-on-read to notice later, so strokes cannot reach the next word.
        if (isTapSwipeMode()) {
            resetTapSwipeSession("suggestion picked");
        }
        // Don't allow cancellation of manual pick
        mLastComposedWord.deactivate();
        // Space state must be updated before calling updateShiftState
        insertOrSetPhantomSpace(settingsValues);
        inputTransaction.requireShiftUpdate(InputTransaction.SHIFT_UPDATE_NOW);

        // If we're not showing the "Touch again to save", then update the suggestion strip.
        // That's going to be predictions (or punctuation suggestions), so INPUT_STYLE_NONE.
        postUpdateSuggestionStrip(SuggestedWords.INPUT_STYLE_NONE);

        StatsUtils.onPickSuggestionManually(mImeHelper.getContext(),
                mSuggestedWords, suggestionInfo, mDictionaryFacilitator);
        StatsUtils.onWordCommitSuggestionPickedManually(
                suggestionInfo.mWord, mWordComposer.isBatchMode());
        return inputTransaction;
    }

    /**
     * Consider an update to the cursor position. Evaluate whether this update has happened as
     * part of normal typing or whether it was an explicit cursor move by the user. In any case,
     * do the necessary adjustments.
     * @param oldSelStart old selection start
     * @param oldSelEnd old selection end
     * @param newSelStart new selection start
     * @param newSelEnd new selection end
     * @param settingsValues the current values of the settings.
     * @return whether the cursor has moved as a result of user interaction.
     */
    public boolean onUpdateSelection(final int oldSelStart, final int oldSelEnd,
            int newSelStart, int newSelEnd,
            final int composingStart, final int composingEnd,
            final SettingsValues settingsValues) {
        // TODO: Not sure this is necessary anymore
        /*numCursorUpdatesSinceInputStarted++;
        if(numCursorUpdatesSinceInputStarted <= 1) {
            if(mConnection.tryFixLyingCursorPosition()) {
                newSelStart = mConnection.mExpectedSelStart;
                newSelEnd = mConnection.mExpectedSelEnd;
            }
        }*/

        mConnection.updateICCursor(oldSelStart, newSelStart, oldSelEnd, newSelEnd);

        if (mConnection.isBelatedExpectedUpdate(oldSelStart, newSelStart, oldSelEnd, newSelEnd, composingStart, composingEnd)) {
            org.futo.inputmethod.latin.tapswipe.TypingTestEvents.selection(oldSelStart, newSelStart, composingStart, composingEnd,
                    mConnection.getExpectedSelectionStart(), "belated", mWordComposer.getTypedWord());
            return false;
        }

        // TapSwipe: a late report of the keyboard's own earlier write. Treated like a belated
        // update: the cursor did not move, the keyboard moved it and has since moved it again.
        if (isStaleTapSwipeSelectionUpdate(newSelStart, newSelEnd)) {
            org.futo.inputmethod.latin.tapswipe.TypingTestEvents.selection(oldSelStart, newSelStart, composingStart, composingEnd,
                    mConnection.getExpectedSelectionStart(), "stale_own", mWordComposer.getTypedWord());
            return false;
        }

        // TODO: the following is probably better done in resetEntireInputState().
        // it should only happen when the cursor moved, and the very purpose of the
        // test below is to narrow down whether this happened or not. Likewise with
        // the call to updateShiftState.
        // We set this to NONE because after a cursor move, we don't want the space
        // state-related special processing to kick in.
        mSpaceState = SpaceState.NONE;

        final boolean selectionChangedOrSafeToReset =
                oldSelStart != newSelStart || oldSelEnd != newSelEnd // selection changed
                || !mWordComposer.isComposingWord(); // safe to reset
        final boolean hasOrHadSelection = (oldSelStart != oldSelEnd || newSelStart != newSelEnd);
        final int moveAmount = newSelStart - oldSelStart;
        // As an added small gift from the framework, it happens upon rotation when there
        // is a selection that we get a wrong cursor position delivered to startInput() that
        // does not get reflected in the oldSel{Start,End} parameters to the next call to
        // onUpdateSelection. In this case, we may have set a composition, and when we're here
        // we realize we shouldn't have. In theory, in this case, selectionChangedOrSafeToReset
        // should be true, but that is if the framework had taken that wrong cursor position
        // into account, which means we have to reset the entire composing state whenever there
        // is or was a selection regardless of whether it changed or not.
        boolean suggestionsDisabled = !settingsValues.needsToLookupSuggestions();
        boolean noLongerInWord = selectionChangedOrSafeToReset && !mWordComposer.moveCursorByAndReturnIfInsideComposingWord(moveAmount);
        if (hasOrHadSelection || suggestionsDisabled || noLongerInWord) {
            org.futo.inputmethod.latin.tapswipe.TypingTestEvents.selection(oldSelStart, newSelStart, composingStart, composingEnd,
                    mConnection.getExpectedSelectionStart(),
                    noLongerInWord ? "reset_left_word" : (hasOrHadSelection ? "reset_selection" : "reset_no_suggestions"),
                    mWordComposer.getTypedWord());
            // If we are composing a word and moving the cursor, we would want to set a
            // suggestion span for recorrection to work correctly. Unfortunately, that
            // would involve the keyboard committing some new text, which would move the
            // cursor back to where it was. Latin IME could then fix the position of the cursor
            // again, but the asynchronous nature of the calls results in this wreaking havoc
            // with selection on double tap and the like.
            // Another option would be to send suggestions each time we set the composing
            // text, but that is probably too expensive to do, so we decided to leave things
            // as is.
            // Also, we're posting a resume suggestions message, and this will update the
            // suggestions strip in a few milliseconds, so if we cleared the suggestion strip here
            // we'd have the suggestion strip noticeably janky. To avoid that, we don't clear
            // it here, which means we'll keep outdated suggestions for a split second but the
            // visual result is better.
            resetEntireInputState(newSelStart, newSelEnd, false /* clearSuggestionStrip */);
            // If the user is in the middle of correcting a word, we should learn it before moving
            // the cursor away.
            if (!TextUtils.isEmpty(mWordBeingCorrectedByCursor)) {
                final int timeStampInSeconds = (int)TimeUnit.MILLISECONDS.toSeconds(
                        System.currentTimeMillis());
                performAdditionToUserHistoryDictionary(settingsValues, mWordBeingCorrectedByCursor,
                        NgramContext.EMPTY_PREV_WORDS_INFO, -1);
            }
        } else {
            // resetEntireInputState calls resetCachesUponCursorMove, but forcing the
            // composition to end. But in all cases where we don't reset the entire input
            // state, we still want to tell the rich input connection about the new cursor
            // position so that it can update its caches.
            org.futo.inputmethod.latin.tapswipe.TypingTestEvents.selection(oldSelStart, newSelStart, composingStart, composingEnd,
                    mConnection.getExpectedSelectionStart(), "kept", mWordComposer.getTypedWord());
            mConnection.resetCachesUponCursorMoveAndReturnSuccess(
                    newSelStart, newSelEnd, false /* shouldFinishComposition */);
        }

        // The cursor has been moved : we now accept to perform recapitalization
        mRecapitalizeStatus.enable();
        // We moved the cursor. If we are touching a word, we need to resume suggestion.
        mIsAutoCorrectionIndicatorOn = false;
        //mIme.updateSuggestions(SuggestedWords.INPUT_STYLE_TYPING);

        // TODO: Fairly sure some of the above is redundant with this
        restartSuggestionsOnWordTouchedByCursor(settingsValues, null, true, mImeHelper.getCurrentKeyboardScriptId());
        // Stop the last recapitalization, if started.
        mRecapitalizeStatus.stop();
        mWordBeingCorrectedByCursor = null;
        return true;
    }

    /**
     * React to a code input. It may be a code point to insert, or a symbolic value that influences
     * the keyboard behavior.
     *
     * Typically, this is called whenever a key is pressed on the software keyboard. This is not
     * the entry point for gesture input; see the onBatchInput* family of functions for this.
     *
     * @param settingsValues the current settings values.
     * @param event the event to handle.
     * @param keyboardShiftMode the current shift mode of the keyboard, as returned by
     *     {@link org.futo.inputmethod.keyboard.KeyboardSwitcher#getKeyboardShiftMode()}
     * @return the complete transaction object
     */
    public InputTransaction onCodeInput(final SettingsValues settingsValues,
            @Nonnull final Event event, final int keyboardShiftMode,
            final int currentKeyboardScriptId) {
        mWordBeingCorrectedByCursor = null;

        // Right after the auto space timer wrote a space, with nothing typed since (any other input
        // clears mAutoSpaceWrittenAt):
        // - A space press means "end the sentence": the auto space was the first of a double
        //   space, so this press makes ". ", whenever it comes. Otherwise the period would need two
        //   presses close together, and one press after a pause gave two spaces.
        // - A second quick press after that period does nothing, so a habitual double tap still
        //   gives one period.
        // - An apostrophe or Enter takes the auto space back first: "dog" + "'s", or the end of a
        //   line, never wants a space before it.
        final long sinceAutoSpace = SystemClock.uptimeMillis() - mAutoSpaceWrittenAt;
        final boolean afterAutoSpace = mAutoSpaceWrittenAt > 0;
        final boolean afterAutoPeriod = mAutoPeriodWritten;
        mAutoSpaceWrittenAt = 0;
        mAutoPeriodWritten = false;
        // A letter soon after the timer's space may continue the word the space ended. See
        // attachTapSwipePrefix.
        mRejoinEligible = afterAutoSpace && !afterAutoPeriod && sinceAutoSpace < REJOIN_WINDOW_MS
                && Character.isLetter(event.mCodePoint);
        if (afterAutoSpace && event.mCodePoint == Constants.CODE_SPACE && !event.isKeyRepeat()) {
            final InputTransaction t = new InputTransaction(settingsValues, event,
                    SystemClock.uptimeMillis(), mSpaceState,
                    getActualCapsMode(settingsValues, keyboardShiftMode));
            if (!afterAutoPeriod && settingsValues.mUseDoubleSpacePeriod
                    && replaceAutoSpaceWithPeriod(settingsValues)) {
                org.futo.inputmethod.latin.tapswipe.TypingTestEvents.autoSpace("auto_period",
                        (int) sinceAutoSpace);
                mAutoSpaceWrittenAt = SystemClock.uptimeMillis();
                mAutoPeriodWritten = true;
                t.requireShiftUpdate(InputTransaction.SHIFT_UPDATE_NOW);
                t.setRequiresUpdateSuggestions();
                return t;
            }
            if (sinceAutoSpace < AUTO_SPACE_SWALLOW_MS) {
                org.futo.inputmethod.latin.tapswipe.TypingTestEvents.autoSpace("space_swallowed",
                        (int) sinceAutoSpace);
                return t;
            }
        }
        if (afterAutoSpace && !afterAutoPeriod && (event.mCodePoint == '\''
                || event.mCodePoint == Constants.CODE_ENTER)) {
            final CharSequence before = mConnection.getTextBeforeCursor(1, 0);
            if (before != null && before.length() == 1 && before.charAt(0) == Constants.CODE_SPACE) {
                mConnection.deleteTextBeforeCursor(1);
                mSpaceState = SpaceState.NONE;
                org.futo.inputmethod.latin.tapswipe.TypingTestEvents.autoSpace("space_taken_back",
                        event.mCodePoint);
            }
        }

        if(settingsValues.needsToLookupSuggestions()) {
            synchronized (mLastEvents) {
                if (mLastEvents.size() >= 8) mLastEvents.removeFirst();
                if (event.mKeyCode == Constants.CODE_DELETE) {
                    mLastEvents.pollLast();
                } else {
                    mLastEvents.addLast(event);
                }
            }
        }

        if(mWordComposer.isComposingWord() && mWordComposer.isCursorFrontOrMiddleOfComposingWord()) {
            // TODO: Double check this isn't causing any new regressions. I believe this is also redundant
            //  with a lot of subsequent similar checks scattered in various handleXyz functions
            unlearnWord(mWordComposer.getTypedWord(), settingsValues, Constants.EVENT_BACKSPACE);
            resetComposingWord(settingsValues, false);
        }
        final Event processedEvent = mWordComposer.processEvent(event);
        final InputTransaction inputTransaction = new InputTransaction(settingsValues,
                processedEvent, SystemClock.uptimeMillis(), mSpaceState,
                getActualCapsMode(settingsValues, keyboardShiftMode));
        if (processedEvent.mKeyCode != Constants.CODE_DELETE
                || inputTransaction.mTimestamp > mLastKeyTime + Constants.LONG_PRESS_MILLISECONDS) {
            mDeleteCount = 0;
        }

        mLastKeyTime = inputTransaction.mTimestamp;
        mConnection.beginBatchEdit();
        if (!mWordComposer.isComposingWord()) {
            // TODO: is this useful? It doesn't look like it should be done here, but rather after
            // a word is committed.
            mIsAutoCorrectionIndicatorOn = false;
        }

        // TODO: Consolidate the double-space period timer, mLastKeyTime, and the space state.
        if (processedEvent.mCodePoint != Constants.CODE_SPACE) {
            cancelDoubleSpacePeriodCountdown();
        }

        Event currentEvent = processedEvent;
        while (null != currentEvent) {
            if (currentEvent.isConsumed()) {
                handleConsumedEvent(currentEvent, inputTransaction);
            } else if (currentEvent.isFunctionalKeyEvent()) {
                handleFunctionalEvent(currentEvent, inputTransaction, currentKeyboardScriptId);
            } else {
                handleNonFunctionalEvent(currentEvent, inputTransaction);
            }
            currentEvent = currentEvent.mNextEvent;
        }
        // Try to record the word being corrected when the user enters a word character or
        // the backspace key.
        if (!mConnection.hasSlowInputConnection() && !mWordComposer.isComposingWord()
                && (settingsValues.isWordCodePoint(processedEvent.mCodePoint) ||
                        processedEvent.mKeyCode == Constants.CODE_DELETE)) {
            mWordBeingCorrectedByCursor = getWordAtCursor(
                   settingsValues, currentKeyboardScriptId);
        }
        if (!inputTransaction.didAutoCorrect() && processedEvent.mKeyCode != Constants.CODE_SHIFT
                && processedEvent.mKeyCode != Constants.CODE_CAPSLOCK
                && processedEvent.mKeyCode != Constants.CODE_SWITCH_ALPHA_SYMBOL)
            mLastComposedWord.deactivate();
        if (Constants.CODE_DELETE != processedEvent.mKeyCode) {
            mEnteredText = null;
        }
        mConnection.endBatchEdit();


        updateBoostedCodePoints(
                settingsValues,
                settingsValues.isWordCodePoint(processedEvent.mCodePoint)
        );

        updateUiInputState();


        return inputTransaction;
    }

    /**
     * Updates keys whose hitboxes are boosted. This works by looking at the word being composed,
     * and checking for next letters that would still produce a valid word within the dictionary
     */
    private void updateBoostedCodePoints(
            final SettingsValues settingsValues,
            final boolean wasWordCodePoint
    ) {
        Set<Integer> boostedCodePoints = null;
        // Require key boosting setting to be enabled
        if(settingsValues.mUseDictionaryKeyBoosting
                // text field must allow autocorrection
                && settingsValues.mAutoCorrectionEnabledPerTextFieldSettings
                // Peck mode exists to type words the dictionary does NOT know. Boosting enlarges
                // the hitboxes of letters that continue known words, which pulls taps toward the
                // dictionary - directly opposed to what the user is doing.
                && !isTapSwipePeckWord()
                // previous codepoint must have been a word codepoint (i.e. exclude boosting after backspace or symbols)
                && wasWordCodePoint
                // accessibility must not be enabled
                && !AccessibilityUtils.getInstance().isAccessibilityEnabled()
        ) {
            boostedCodePoints = mSuggest.getValidNextCodePoints(mWordComposer);
        }

        mImeHelper.updateBoostedCodePoints(boostedCodePoints);
    }

    public void onStartBatchInput(final SettingsValues settingsValues,
            final KeyboardSwitcher keyboardSwitcher) {
        mAlternativeOffer = null;
        mFreshWords.clear();
        mAutoSpaceHeld = false;
        mRejoinEligible = mAutoSpaceWrittenAt > 0 && !mAutoPeriodWritten
                && SystemClock.uptimeMillis() - mAutoSpaceWrittenAt < REJOIN_WINDOW_MS;
        mAutoSpaceWrittenAt = 0;
        mWordBeingCorrectedByCursor = null;
        mInputLogicHandler.onStartBatchInput();

        mIme.setNeutralSuggestionStrip();
        //handler.showGesturePreviewAndSuggestionStrip(
        //        SuggestedWords.getEmptyInstance(), false /* dismissGestureFloatingPreviewText */);
        //handler.cancelUpdateSuggestionStrip();

        ++mAutoCommitSequenceNumber;
        mConnection.beginBatchEdit();
        if (mWordComposer.isComposingWord()) {
            if (mWordComposer.isCursorFrontOrMiddleOfComposingWord()) {
                // If we are in the middle of a recorrection, we need to commit the recorrection
                // first so that we can insert the batch input at the current cursor position.
                // We also need to unlearn the original word that is now being corrected.
                unlearnWord(mWordComposer.getTypedWord(), settingsValues,
                        Constants.EVENT_BACKSPACE);
                resetEntireInputState(mConnection.getExpectedSelectionStart(),
                        mConnection.getExpectedSelectionEnd(), true /* clearSuggestionStrip */);
            } else if (!isTapSwipeMode() || !tapSwipeSession().isOpen()) {
                // TapSwipe: a swipe extending an open session must NOT finalize it - that is the
                // whole point of deferring commits to a finalizer. Taps join the session too, so
                // an open session here also covers a tapped prefix being fused into this swipe.
                //
                // A session that is *not* open means there is nothing to fuse with (for instance
                // the composing word predates TapSwipe being switched on), so commit as stock does
                // rather than let the swipe silently discard it.
                commitCurrentAutoCorrection(settingsValues, LastComposedWord.NOT_A_SEPARATOR);
            }
            // Note the recorrection branch above is deliberately kept - a cursor sitting inside
            // the word means the session is already invalid and must be torn down.
        }
        final int codePointBeforeCursor = mConnection.getCodePointBeforeCursor();
        if (Character.isLetterOrDigit(codePointBeforeCursor)
                || (settingsValues.isUsuallyFollowedBySpace(codePointBeforeCursor)
                        // skipping :; here ( to avoid space when swiping an emoticon like :happy: )
                        && !settingsValues.isOptionallyPrecededBySpace(codePointBeforeCursor))
        ) {
            final boolean autoShiftHasBeenOverriden = keyboardSwitcher.getKeyboardShiftMode() !=
                    getCurrentAutoCapsState(settingsValues);
            if(settingsValues.mAltSpacesMode != Settings.SPACES_MODE_NONE) mSpaceState = SpaceState.PHANTOM;
            if (!autoShiftHasBeenOverriden) {
                // When we change the space state, we need to update the shift state of the
                // keyboard unless it has been overridden manually. This is happening for example
                // after typing some letters and a period, then gesturing; the keyboard is not in
                // caps mode yet, but since a gesture is starting, it should go in caps mode,
                // unless the user explictly said it should not.
                keyboardSwitcher.requestUpdatingShiftState(getCurrentAutoCapsState(settingsValues));
            }
        }
        mConnection.endBatchEdit();
        // TapSwipe: a word's capitalization is decided when the WORD starts, not when each stroke
        // starts. Once the first stroke's text sits before the cursor the keyboard un-shifts, so
        // getActualCapsMode() reports CAPS_MODE_OFF (it returns a non-AUTO_SHIFTED mode verbatim).
        // Overwriting the mode here would clear wasShiftedNoLock(), which is the sole gate on
        // capitalizing batch suggestions (Suggest.getSuggestedWordsForBatchInput), so the
        // whole-word re-decode would come back lowercase at the start of a sentence.
        if (!(isTapSwipeMode() && tapSwipeSession().isOpen())) {
            mWordComposer.setCapitalizedModeAtStartComposingTime(
                    getActualCapsMode(settingsValues, keyboardSwitcher.getKeyboardShiftMode()));
        }
    }

    /* The sequence number member is only used in onUpdateBatchInput. It is increased each time
     * auto-commit happens. The reason we need this is, when auto-commit happens we trim the
     * input pointers that are held in a singleton, and to know how much to trim we rely on the
     * results of the suggestion process that is held in mSuggestedWords.
     * However, the suggestion process is asynchronous, and sometimes we may enter the
     * onUpdateBatchInput method twice without having recomputed suggestions yet, or having
     * received new suggestions generated from not-yet-trimmed input pointers. In this case, the
     * mIndexOfTouchPointOfSecondWords member will be out of date, and we must not use it lest we
     * remove an unrelated number of pointers (possibly even more than are left in the input
     * pointers, leading to a crash).
     * To avoid that, we increase the sequence number each time we auto-commit and trim the
     * input pointers, and we do not use any suggested words that have been generated with an
     * earlier sequence number.
     */
    private int mAutoCommitSequenceNumber = 1;
    public void onUpdateBatchInput(final InputPointers batchPointers) {
        mInputLogicHandler.onUpdateBatchInput(batchPointers, mAutoCommitSequenceNumber);
    }

    public void onEndBatchInput(final InputPointers batchPointers) {
        // TapSwipe: absorb this stroke into the word session before the tail-batch decode is
        // dispatched, so that decode sees the whole word rather than just this gesture.
        if (isTapSwipeMode()) {
            absorbBatchIntoTapSwipeSession(batchPointers);
            attachTapSwipePrefix();
        } else {
            recordStockGeometrySwipe(batchPointers);
        }
        mInputLogicHandler.updateTailBatchInput(batchPointers, mAutoCommitSequenceNumber);
        ++mAutoCommitSequenceNumber;
    }

    public void onCancelBatchInput() {
        mInputLogicHandler.onCancelBatchInput();
        mIme.setNeutralSuggestionStrip();
    }

    // TODO: on the long term, this method should become private, but it will be difficult.
    // Especially, how do we deal with InputMethodService.onDisplayCompletions?
    public void setSuggestedWords(final SuggestedWords suggestedWords) {
        if(mWordComposer.isComposingWord() && !suggestedWords.isEmpty()) {
            rememberSuggestedWords(mConnection.getExpectedSelectionStart() - mWordComposer.sizeBeforeCursor(),
                    mWordComposer.getTypedWord(), suggestedWords);
        }
        if (!suggestedWords.isEmpty()) {
            // TapSwipe peck mode never autocorrects. Clearing the flag here (rather than only at
            // the commit site) also keeps the strip honest: candidates stay listed and tappable,
            // but none is highlighted as the one that will be applied automatically. This is the
            // single choke point that covers the transformer LM path too, which stamps merged
            // candidates KIND_WHITELIST and so bypasses the autocorrect threshold entirely.
            suggestedWords.mWillAutoCorrect = suggestedWords.mWillAutoCorrect
                    && !mConnection.textBeforeCursorLooksLikeURL()
                    && !isTapSwipeVerbatimWord();
            final SuggestedWordInfo suggestedWordInfo;
            if (suggestedWords.mWillAutoCorrect) {
                suggestedWordInfo = suggestedWords.getInfo(SuggestedWords.INDEX_OF_AUTO_CORRECTION);
            } else {
                // We can't use suggestedWords.getWord(SuggestedWords.INDEX_OF_TYPED_WORD)
                // because it may differ from mWordComposer.mTypedWord.
                suggestedWordInfo = suggestedWords.mTypedWordInfo;
            }
            mWordComposer.setAutoCorrection(suggestedWordInfo);
        }
        mSuggestedWords = suggestedWords;
        final boolean newAutoCorrectionIndicator = suggestedWords.mWillAutoCorrect;

        // Put a blue underline to a word in TextView which will be auto-corrected.
        if (mIsAutoCorrectionIndicatorOn != newAutoCorrectionIndicator
                && mWordComposer.isComposingWord() && mConnection.useAutoCorrectIndicator()) {
            mIsAutoCorrectionIndicatorOn = newAutoCorrectionIndicator;
            final CharSequence textWithUnderline =
                    getTextWithUnderline(mWordComposer.getTypedWord());
            // TODO: when called from an updateSuggestionStrip() call that results from a posted
            // message, this is called outside any batch edit. Potentially, this may result in some
            // janky flickering of the screen, although the display speed makes it unlikely in
            // the practice.
            setComposingTextInternal(textWithUnderline, 1);
        }
    }

    /**
     * Handle a consumed event.
     *
     * Consumed events represent events that have already been consumed, typically by the
     * combining chain.
     *
     * @param event The event to handle.
     * @param inputTransaction The transaction in progress.
     */
    private void handleConsumedEvent(final Event event, final InputTransaction inputTransaction) {
        // A consumed event may have text to commit and an update to the composing state, so
        // we evaluate both. With some combiners, it's possible than an event contains both
        // and we enter both of the following if clauses.
        final CharSequence textToCommit = event.getTextToCommit();
        if (!TextUtils.isEmpty(textToCommit)) {
            mConnection.commitText(textToCommit, 1);
            inputTransaction.setDidAffectContents();
        }
        if (mWordComposer.isComposingWord()) {
            setComposingTextInternal(mWordComposer.getTypedWordWithStyles(), 1);
            inputTransaction.setDidAffectContents();
            inputTransaction.setRequiresUpdateSuggestions();
        } else {
            setComposingTextInternal("", 1);
            inputTransaction.setDidAffectContents();
            inputTransaction.setRequiresUpdateSuggestions();
        }
    }

    /**
     * Handle a functional key event.
     *
     * A functional event is a special key, like delete, shift, emoji, or the settings key.
     * Non-special keys are those that generate a single code point.
     * This includes all letters, digits, punctuation, separators, emoji. It excludes keys that
     * manage keyboard-related stuff like shift, language switch, settings, layout switch, or
     * any key that results in multiple code points like the ".com" key.
     *
     * @param event The event to handle.
     * @param inputTransaction The transaction in progress.
     */
    private void handleFunctionalEvent(final Event event, final InputTransaction inputTransaction,
            final int currentKeyboardScriptId) {

        if(event.getEventType() == Event.EVENT_TYPE_STOP_COMPOSING) {
            commitTyped(inputTransaction.mSettingsValues, "");
            inputTransaction.setRequiresUpdateSuggestions();
            return;
        }

        if(event.mKeyCode <= Constants.CODE_ACTION_MAX && event.mKeyCode >= Constants.CODE_ACTION_0) {
            final int actionId = event.mKeyCode - Constants.CODE_ACTION_0;
            mImeHelper.triggerAction(actionId, false);
            return;
        }

        if(event.mKeyCode <= Constants.CODE_ALT_ACTION_MAX && event.mKeyCode >= Constants.CODE_ALT_ACTION_0) {
            final int actionId = event.mKeyCode - Constants.CODE_ALT_ACTION_0;
            mImeHelper.triggerAction(actionId, true);
            return;
        }

        switch (event.mKeyCode) {
            case Constants.CODE_DELETE: {
                final String freshSnapshot = textBeforeSelectionEnd();
                final int freshEnd = mConnection.getExpectedSelectionEnd();
                handleBackspaceEvent(event, inputTransaction, currentKeyboardScriptId);
                forgetFreshWordsDeleted(freshSnapshot, freshEnd);
            }
                // Backspace is a functional key, but it affects the contents of the editor.
                inputTransaction.setDidAffectContents();
                break;
            case Constants.CODE_SHIFT:
                performRecapitalization(inputTransaction.mSettingsValues);
                inputTransaction.requireShiftUpdate(InputTransaction.SHIFT_UPDATE_NOW);
                if (mSuggestedWords.isPrediction()) {
                    inputTransaction.setRequiresUpdateSuggestions();
                }
                break;
            case Constants.CODE_CAPSLOCK:
                // Note: Changing keyboard to shift lock state is handled in
                // {@link KeyboardSwitcher#onEvent(Event)}.
                break;
            case Constants.CODE_SYMBOL_SHIFT:
                // Note: Calling back to the keyboard on the symbol Shift key is handled in
                // {@link #onPressKey(int,int,boolean)} and {@link #onReleaseKey(int,boolean)}.
                break;
            case Constants.CODE_SWITCH_ALPHA_SYMBOL:
                // Note: Calling back to the keyboard on symbol key is handled in
                // {@link #onPressKey(int,int,boolean)} and {@link #onReleaseKey(int,boolean)}.
                break;
            case Constants.CODE_SETTINGS:
                // obsolete
                break;
            case Constants.CODE_SHORTCUT:
                // We need to switch to the shortcut IME. This is handled by LatinIME since the
                // input logic has no business with IME switching.
                break;
            case Constants.CODE_ACTION_NEXT:
                performEditorAction(EditorInfo.IME_ACTION_NEXT);
                break;
            case Constants.CODE_ACTION_PREVIOUS:
                performEditorAction(EditorInfo.IME_ACTION_PREVIOUS);
                break;
            case Constants.CODE_LANGUAGE_SWITCH:
                // obsolete
                break;
            case Constants.CODE_EMOJI:
                // Note: Switching emoji keyboard is being handled in
                // {@link KeyboardState#onEvent(Event,int)}.
                break;
            case Constants.CODE_ALPHA_FROM_EMOJI:
                // Note: Switching back from Emoji keyboard to the main keyboard is being
                // handled in {@link KeyboardState#onEvent(Event,int)}.
                break;
            case Constants.CODE_SHIFT_ENTER:
                final Event tmpEvent = Event.createSoftwareKeypressEvent(Constants.CODE_ENTER,
                        event.mKeyCode, event.mX, event.mY, event.isKeyRepeat());
                handleNonSpecialCharacterEvent(tmpEvent, inputTransaction);
                // Shift + Enter is treated as a functional key but it results in adding a new
                // line, so that does affect the contents of the editor.
                inputTransaction.setDidAffectContents();
                break;
            case Constants.CODE_TO_NUMBER_LAYOUT:
            case Constants.CODE_TO_ALT_0_LAYOUT:
            case Constants.CODE_TO_ALT_1_LAYOUT:
            case Constants.CODE_TO_ALT_2_LAYOUT:
            case Constants.CODE_TO_ALPHA_0_LAYOUT:
            case Constants.CODE_TO_ALPHA_1_LAYOUT:
            case Constants.CODE_TO_ALPHA_2_LAYOUT:
            case Constants.CODE_TO_ALPHA_3_LAYOUT:
                // Handled in KeyboardState
                break;
            default:
                BugViewerKt.throwIfDebug(new RuntimeException("Unknown key code : " + event.mKeyCode));
                return;
        }
    }

    /**
     * Handle an event that is not a functional event.
     *
     * These events are generally events that cause input, but in some cases they may do other
     * things like trigger an editor action.
     *
     * @param event The event to handle.
     * @param inputTransaction The transaction in progress.
     */
    private void handleNonFunctionalEvent(final Event event,
            final InputTransaction inputTransaction) {
        inputTransaction.setDidAffectContents();
        switch (event.mCodePoint) {
            case Constants.CODE_ENTER:
                final EditorInfo editorInfo = getCurrentInputEditorInfo();
                final int imeOptionsActionId =
                        InputTypeUtils.getImeOptionsActionIdFromEditorInfo(editorInfo);

                final boolean isCustomAction =
                        InputTypeUtils.IME_ACTION_CUSTOM_LABEL == imeOptionsActionId;
                final boolean isEditorAction =
                        EditorInfo.IME_ACTION_NONE != imeOptionsActionId;

                // In some websites on Chrome, Enter will not actually perform any action as long
                // as we are still composing text. To work around this it makes sense to just finish
                // input when we are sending editor action.
                if(isCustomAction || isEditorAction) {
                    finishInput();
                }

                if (isCustomAction) {
                    // Either we have an actionLabel and we should performEditorAction with
                    // actionId regardless of its value.
                    performEditorAction(editorInfo.actionId);
                } else if (isEditorAction) {
                    // We didn't have an actionLabel, but we had another action to execute.
                    // EditorInfo.IME_ACTION_NONE explicitly means no action. In contrast,
                    // EditorInfo.IME_ACTION_UNSPECIFIED is the default value for an action, so it
                    // means there should be an action and the app didn't bother to set a specific
                    // code for it - presumably it only handles one. It does not have to be treated
                    // in any specific way: anything that is not IME_ACTION_NONE should be sent to
                    // performEditorAction.
                    performEditorAction(imeOptionsActionId);
                } else {
                    // No action label, and the action from imeOptions is NONE: this is a regular
                    // enter key that should input a carriage return.
                    handleNonSpecialCharacterEvent(event, inputTransaction);
                }
                break;
            default:
                handleNonSpecialCharacterEvent(event, inputTransaction);
                break;
        }
    }

    /**
     * Handle inputting a code point to the editor.
     *
     * Non-special keys are those that generate a single code point.
     * This includes all letters, digits, punctuation, separators, emoji. It excludes keys that
     * manage keyboard-related stuff like shift, language switch, settings, layout switch, or
     * any key that results in multiple code points like the ".com" key.
     *
     * @param event The event to handle.
     * @param inputTransaction The transaction in progress.
     */
    private void handleNonSpecialCharacterEvent(final Event event,
            final InputTransaction inputTransaction) {
        final int codePoint = event.mCodePoint;
        mSpaceState = SpaceState.NONE;

        // A space arriving in ANTIPHANTOM state is normally swallowed, because one was already
        // auto-inserted. Under TapSwipe that space is the word's finalizer, so swallowing it would
        // leave the word open and the session accumulating - let it through instead.
        if(codePoint == Constants.CODE_SPACE
                && inputTransaction.mSpaceState == SpaceState.ANTIPHANTOM
                && !(isTapSwipeMode() && tapSwipeSession().isOpen())) {
            startDoubleSpacePeriodCountdown(inputTransaction);
            return;
        }

        if(codePoint == Constants.CODE_ENTER
                && inputTransaction.mSettingsValues.mInputAttributes.mSendKeyEventsMode
        ) {
            sendDownUpKeyEvent(KeyEvent.KEYCODE_ENTER, 0);
            return;
        }

        if (inputTransaction.mSettingsValues.isWordSeparator(codePoint)
                || Character.getType(codePoint) == Character.OTHER_SYMBOL) {
            handleSeparatorEvent(event, inputTransaction);
        } else {
            // TapSwipe: a phantom space is armed after every swipe, meaning "the next input starts
            // a new word". While a session is open that is wrong - the next tap extends the word -
            // so the pre-commit here must be skipped or fusion after a swipe is impossible.
            final boolean tapSwipeFusing = isTapSwipeMode() && tapSwipeSession().isOpen();
            if (SpaceState.PHANTOM == inputTransaction.mSpaceState && !tapSwipeFusing) {
                if (mWordComposer.isCursorFrontOrMiddleOfComposingWord()) {
                    // If we are in the middle of a recorrection, we need to commit the recorrection
                    // first so that we can insert the character at the current cursor position.
                    // We also need to unlearn the original word that is now being corrected.
                    unlearnWord(mWordComposer.getTypedWord(), inputTransaction.mSettingsValues,
                            Constants.EVENT_BACKSPACE);
                    resetComposingWord(inputTransaction.mSettingsValues, false);
                }
                commitTyped(inputTransaction.mSettingsValues, LastComposedWord.NOT_A_SEPARATOR);
            }
            handleNonSeparatorEvent(event, inputTransaction.mSettingsValues, inputTransaction);
        }
    }

    /**
     * Handle a non-separator.
     * @param event The event to handle.
     * @param settingsValues The current settings values.
     * @param inputTransaction The transaction in progress.
     */
    private void handleNonSeparatorEvent(final Event event, final SettingsValues settingsValues,
            final InputTransaction inputTransaction) {
        mAlternativeOffer = null;
        mAutoSpaceHeld = false;
        final int codePoint = event.mCodePoint;
        // A letter starts the next word: the words before it are no longer fresh. Spaces and
        // punctuation keep them fresh.
        if (Character.isLetterOrDigit(codePoint)) mFreshWords.clear();
        // TODO: refactor this method to stop flipping isComposingWord around all the time, and
        // make it shorter (possibly cut into several pieces). Also factor
        // handleNonSpecialCharacterEvent which has the same name as other handle* methods but is
        // not the same.
        boolean isComposingWord = mWordComposer.isComposingWord();

        // TODO: remove isWordConnector() and use isUsuallyFollowedBySpace() instead.
        // TapSwipe: a tap landing on a swiped word is additional evidence for that same word, not
        // a correction of it. Tearing the word down here (and unlearning it) is what stock does
        // because typed and batch input are mutually exclusive there; under TapSwipe they compose.
        final boolean tapSwipeFusing = isTapSwipeMode() && tapSwipeSession().isOpen();

        // See onStartBatchInput() to see how to do it.
        // Skipped while fusing: the caller already declined to commit the word for the same
        // reason, so the composing word legitimately survives into this branch and no automatic
        // space belongs in the middle of a word being built.
        if (SpaceState.PHANTOM == inputTransaction.mSpaceState
                && !settingsValues.isWordConnector(codePoint)
                && !tapSwipeFusing) {
            if (isComposingWord) {
                // Validity check
                throw new RuntimeException("Should not be composing here");
            }
            // Recorded because this is where a word appears to split on its own. A space owed from a
            // gesture is suppressed while a TapSwipe word is open, and that guard reads the session.
            // If the session has been dropped, the space lands here instead, in the middle of what
            // the user was still typing.
            if (isTapSwipeMode()) {
                TapSwipeSplitDebug.noteAutoSpace("'" + (char) codePoint + "' after "
                        + mTapSwipeSession.getResetCount() + " reset(s), last: "
                        + mTapSwipeSession.getLastResetReason());
            }
            insertAutomaticSpaceIfOptionsAndTextAllow(settingsValues);
        }
        if (mWordComposer.isCursorFrontOrMiddleOfComposingWord()
                || (mWordComposer.isBatchMode() && !tapSwipeFusing)) {
            // If we are in the middle of a recorrection, we need to commit the recorrection
            // first so that we can insert the character at the current cursor position.
            // We also need to unlearn the original word that is now being corrected.
            unlearnWord(mWordComposer.getTypedWord(), inputTransaction.mSettingsValues,
                    Constants.EVENT_BACKSPACE);
            resetComposingWord(settingsValues, false);
        }
        // We want to find out whether to start composing a new word with this character. If so,
        // we need to reset the composing state and switch isComposingWord. The order of the
        // tests is important for good performance.
        // We only start composing if we're not already composing.
        if (!isComposingWord
        // We only start composing if this is a word code point. Essentially that means it's a
        // a letter or a word connector.
                && settingsValues.isWordCodePoint(codePoint)
        // We never go into composing state if suggestions are not requested.
                && settingsValues.needsToLookupSuggestions()
        // In languages with spaces, we only start composing a word when we are not already
        // touching a word. In languages without spaces, the above conditions are sufficient.
        // NOTE: If the InputConnection is slow, we skip the text-after-cursor check since it
        // can incur a very expensive getTextAfterCursor() lookup, potentially making the
        // keyboard UI slow and non-responsive.
        // TODO: Cache the text after the cursor so we don't need to go to the InputConnection
        // each time. We are already doing this for getTextBeforeCursor().
                //&& (!settingsValues.mSpacingAndPunctuations.currentLanguageHasSpaces
                //        || !mConnection.isCursorTouchingWord(settingsValues.mSpacingAndPunctuations,
                //                InputLogic.COMPOSITION_TEXT_AFTER && !mConnection.hasSlowInputConnection() /* checkTextAfter */)))
        ){
            // Reset entirely the composing state anyway, then start composing a new word unless
            // the character is a word connector. The idea here is, word connectors are not
            // separators and they should be treated as normal characters, except in the first
            // position where they should not start composing a word.
            isComposingWord = !settingsValues.mSpacingAndPunctuations.isWordConnector(codePoint);
            // Here we don't need to reset the last composed word. It will be reset
            // when we commit this one, if we ever do; if on the other hand we backspace
            // it entirely and resume suggestions on the previous word, we'd like to still
            // have touch coordinates for it.
            resetComposingState(false /* alsoResetLastComposedWord */);
            // If we are touching a number, mark it as attached to a non-word
            if(mConnection.isCursorTouchingNumber()) {
                mWordComposer.markAttachedToNonWord();
            }
        }
        if (isComposingWord) {
            mWordComposer.applyProcessedEvent(event);
            // If it's the first letter, make note of auto-caps state
            if (mWordComposer.isSingleLetter()) {
                mWordComposer.setCapitalizedModeAtStartComposingTime(inputTransaction.mShiftState);
            }
            setComposingTextInternal(getTextWithUnderline(mWordComposer.getTypedWord()), 1);

            if (!isTapSwipeMode() && settingsValues.isWordCodePoint(codePoint)) {
                recordStockGeometryTap(codePoint, event.mX, event.mY);
            }
            if (isTapSwipeMode() && settingsValues.isWordCodePoint(codePoint)) {
                // Before absorbing: cadence must be measured for every tap, including code points
                // the layout cannot place (which absorbTap skips).
                final long tapNowMs = SystemClock.uptimeMillis();
                mTapSwipeSession.noteTapTime(tapNowMs);
                noteTapForLegacyRun(tapNowMs);
                absorbTapIntoTapSwipeSession(codePoint, event.mX, event.mY);
                attachTapSwipePrefix();
                scheduleTapRejoinCheck(settingsValues);
                // Outside absorbTap deliberately: that method bails out for a code point the
                // layout can't place, but the word still grew, so peck state must be re-evaluated
                // regardless of whether the tap became decodable evidence.
                refreshTapSwipePeckIndicator();
                // Keep the session's identity in step with what we just wrote, or the next
                // validate-on-read would see a changed composing word and drop the session.
                mTapSwipeSession.noteComposingWrite(
                        mWordComposer.getTypedWord(), mConnection.getExpectedSelectionStart());
                scheduleTapSwipePeckIdleCheck();

                if (DEBUG_TAPSWIPE) {
                    Log.d(TAG, "tapswipe TAP cp=" + (char) codePoint
                            + " typedWord='" + mWordComposer.getTypedWord() + "'"
                            + " hasSwipe=" + mTapSwipeSession.getHasSwipe()
                            + " strokes=" + mTapSwipeSession.getStrokes().size());
                }
                if (mTapSwipeSession.getHasSwipe()) {
                    // A word with a swipe is decoded in batch mode, always. When this tap came
                    // before the swipe's own decode landed, it started the composer as typed
                    // letters (not batch mode), and the typing query then listed that literal
                    // first: swipe "are" + quick tap "a" came out as "a" (found 2026-11-14).
                    if (!mWordComposer.isBatchMode()) {
                        mWordComposer.setBatchInputWord(mWordComposer.getTypedWord());
                    }
                    // The word already contains a swipe, so the literal text just written is not
                    // the answer - re-decode the whole word (taps included) and let the tail-batch
                    // path overwrite the composing region with the result, exactly as a finger
                    // lift does. Peck words skip this and keep their literal text.
                    postUpdateSuggestionStrip(SuggestedWords.INPUT_STYLE_TAIL_BATCH);
                }
            }
        } else {
            final boolean swapWeakSpace = tryStripSpaceAndReturnWhetherShouldSwapInstead(event,
                    inputTransaction);

            if (swapWeakSpace && trySwapSwapperAndSpace(event, inputTransaction)) {
                mSpaceState = SpaceState.WEAK;
            } else {
                boolean autoInsertSpaces = canInsertAutoSpace(settingsValues)
                        && (settingsValues.mAltSpacesMode >= Settings.SPACES_MODE_ALL)
                        && !mConnection.digitPrecedesCursor();

                boolean spacePrecedesCursor = mConnection.spacePrecedesCursor();

                sendKeyCodePoint(settingsValues, codePoint);

                if(autoInsertSpaces
                        && spacePrecedesCursor
                        && settingsValues.isUsuallyFollowedBySpaceIffPrecededBySpace(codePoint)) {
                    insertOrSetPhantomSpace(settingsValues);
                }
            }
        }
        inputTransaction.setRequiresUpdateSuggestions();
    }

    /**
     * Handle input of a separator code point.
     * @param event The event to handle.
     * @param inputTransaction The transaction in progress.
     */
    private void handleSeparatorEvent(final Event event, final InputTransaction inputTransaction) {
        mAutoSpaceHeld = false;
        final int codePoint = event.mCodePoint;
        final SettingsValues settingsValues = inputTransaction.mSettingsValues;
        final boolean wasComposingWord = mWordComposer.isComposingWord();
        // We avoid sending spaces in languages without spaces if we were composing.
        final boolean shouldAvoidSendingCode = Constants.CODE_SPACE == codePoint
                && !settingsValues.mSpacingAndPunctuations.currentLanguageHasSpaces
                && wasComposingWord;
        if (mWordComposer.isCursorFrontOrMiddleOfComposingWord()) {
            // If we are in the middle of a recorrection, we need to commit the recorrection
            // first so that we can insert the separator at the current cursor position.
            // We also need to unlearn the original word that is now being corrected.
            unlearnWord(mWordComposer.getTypedWord(), inputTransaction.mSettingsValues,
                    Constants.EVENT_BACKSPACE);
            resetComposingWord(settingsValues, false);
        }
        // TapSwipe: a word that started right after an auto space may belong to the word before
        // it (a pause inside one word). Join them now if the decoder said so.
        if (isTapSwipeMode() && mWordComposer.isComposingWord()) maybeApplyTapSwipeRejoin(settingsValues);
        final String rejoinAlternative = mPendingRejoinAlternative;
        mPendingRejoinAlternative = null;
        // TapSwipe: if the segmenter found several words in this stroke list, commit all but the
        // last now. The last stays composing and is committed below like any other word.
        final boolean tapSwipeSegmented = isTapSwipeMode() && mWordComposer.isComposingWord()
                && commitTapSwipeSegments(settingsValues);
        // Other readings of this word, offered in the suggestion strip after the commit: the
        // segmenter's other reading first, then the decoder's next candidates. Not for a peck
        // word: it is spelled out on purpose.
        final ArrayList<String> offerAlternatives = new ArrayList<>();
        String offerShown = null;
        if (isTapSwipeMode()) {
            if (tapSwipeSegmented) {
                if (mLastSegmentAlternative != null) offerAlternatives.add(mLastSegmentAlternative);
                offerShown = mLastSegmentShown;
            } else if (rejoinAlternative != null) {
                offerAlternatives.add(rejoinAlternative);
            } else if (mWordComposer.isComposingWord() && !isTapSwipePeckWord()) {
                final SwipeDecoderDictionary.Companion.Segmentation seg =
                        SwipeDecoderDictionary.segmentationFor(mTapSwipeSession.getGeneration(),
                                mTapSwipeSession.getStrokes().size());
                if (seg != null && seg.words.size() == 1 && seg.alternative != null) {
                    offerAlternatives.add(seg.alternative);
                }
                offerAlternatives.addAll(decoderReadings(mSuggestedWords));
            }
        }
        // isComposingWord() may have changed since we stored wasComposing
        if (mWordComposer.isComposingWord()) {
            // TapSwipe: peck words and swiped words alike are committed exactly as shown - see
            // isTapSwipeVerbatimWord() for why a swipe must never be autocorrected on commit.
            final boolean commitVerbatim = isTapSwipeVerbatimWord();
            {
                final SuggestedWordInfo acInfo = mWordComposer.getAutoCorrectionOrNull();
                org.futo.inputmethod.latin.tapswipe.TypingTestEvents.finalize(codePoint, commitVerbatim, mWordComposer.getTypedWord(),
                        acInfo == null ? null : acInfo.mWord, String.valueOf(tapSwipeMode()));
            }
            if (DEBUG_TAPSWIPE) {
                final SuggestedWordInfo ac = mWordComposer.getAutoCorrectionOrNull();
                Log.d(TAG, "tapswipe COMMIT verbatim=" + commitVerbatim
                        + " hasSwipe=" + mTapSwipeSession.getHasSwipe()
                        + " strokes=" + mTapSwipeSession.getStrokes().size()
                        + " typedWord='" + mWordComposer.getTypedWord() + "'"
                        + " autoCorrection='" + (ac == null ? "<null>" : ac.mWord) + "'");
            }
            if (settingsValues.mAutoCorrectionEnabledPerUserSettings
                    && Suggest.shouldCodePointAutocorrect(codePoint)
                    && !commitVerbatim) {
                final String separator = shouldAvoidSendingCode ? LastComposedWord.NOT_A_SEPARATOR
                        : StringUtils.newSingleCodePointString(codePoint);
                commitCurrentAutoCorrection(settingsValues, separator);
                inputTransaction.setDidAutoCorrect();
            } else {
                commitTyped(settingsValues,
                        StringUtils.newSingleCodePointString(codePoint));
            }
            if (!offerAlternatives.isEmpty()) {
                final LastComposedWord last = mLastComposedWord;
                final String shown = offerShown != null ? offerShown
                        : (last != null && last.mCommittedWord != null ? last.mCommittedWord.toString() : null);
                registerAlternativeOffer(shown, offerAlternatives,
                        StringUtils.newSingleCodePointString(codePoint));
            }
        }

        // TapSwipe: a separator is a finalizer, so the word is over regardless of whether anything
        // was actually committed above. Clearing unconditionally here is deliberate - it is the
        // primary guard against strokes leaking into the next word.
        if (isTapSwipeMode()) {
            // A Peck mode request covers one word: this one is now done.
            org.futo.inputmethod.latin.tapswipe.TapSwipePeckRequest.clear();
            // Learn before discarding: this is the first moment the word is settled, and the last
            // at which the strokes that produced it still exist. Not after a segmented commit: the
            // learner aligns one word against all its strokes, and these strokes made several.
            if (!tapSwipeSegmented) {
                maybeLearnTapSwipeGeometry(settingsValues);
                captureTapSwipeGraceRecord();
            }
            resetTapSwipeSession("finalizer: " + StringUtils.newSingleCodePointString(codePoint));
        }

        final boolean swapWeakSpace = tryStripSpaceAndReturnWhetherShouldSwapInstead(event,
                inputTransaction);

        final boolean isInsideDoubleQuoteOrAfterDigit = Constants.CODE_DOUBLE_QUOTE == codePoint
                && mConnection.isInsideDoubleQuoteOrAfterDigit();

        final boolean needsPrecedingSpace;
        if (SpaceState.PHANTOM != inputTransaction.mSpaceState) {
            needsPrecedingSpace = false;
        } else if (Constants.CODE_DOUBLE_QUOTE == codePoint) {
            // Double quotes behave like they are usually preceded by space iff we are
            // not inside a double quote or after a digit.
            needsPrecedingSpace = !isInsideDoubleQuoteOrAfterDigit;
        } else if (settingsValues.mSpacingAndPunctuations.isClusteringSymbol(codePoint)
                && settingsValues.mSpacingAndPunctuations.isClusteringSymbol(
                        mConnection.getCodePointBeforeCursor())) {
            needsPrecedingSpace = false;
        } else {
            needsPrecedingSpace = settingsValues.isUsuallyPrecededBySpace(codePoint);
        }

        if (needsPrecedingSpace) {
            insertAutomaticSpaceIfOptionsAndTextAllow(settingsValues);
        }

        if (tryPerformDoubleSpacePeriod(event, inputTransaction)) {
            mSpaceState = SpaceState.DOUBLE;
            inputTransaction.setRequiresUpdateSuggestions();
            StatsUtils.onDoubleSpacePeriod();
        } else if (swapWeakSpace && trySwapSwapperAndSpace(event, inputTransaction)) {
            if(inputTransaction.mSpaceState == SpaceState.ANTIPHANTOM) {
                mSpaceState = SpaceState.ANTIPHANTOM;
            } else {
                mSpaceState = SpaceState.SWAP_PUNCTUATION;
            }
            inputTransaction.setRequiresUpdateSuggestions();
        } else if (Constants.CODE_SPACE == codePoint) {
            if (!mSuggestedWords.isPunctuationSuggestions()) {
                mSpaceState = SpaceState.WEAK;
            }

            startDoubleSpacePeriodCountdown(inputTransaction);
            if (wasComposingWord || mSuggestedWords.isEmpty()) {
                inputTransaction.setRequiresUpdateSuggestions();
            }

            if (!shouldAvoidSendingCode) {
                sendKeyCodePoint(settingsValues, codePoint);
            }
        } else {
            if ((SpaceState.PHANTOM == inputTransaction.mSpaceState
                    && settingsValues.isUsuallyFollowedBySpace(codePoint)
                    && !settingsValues.mInputAttributes.mIsUriField)
                    || (Constants.CODE_DOUBLE_QUOTE == codePoint
                            && isInsideDoubleQuoteOrAfterDigit)) {
                // If we are in phantom space state, and the user presses a separator, we want to
                // stay in phantom space state so that the next keypress has a chance to add the
                // space. For example, if I type "Good dat", pick "day" from the suggestion strip
                // then insert a comma and go on to typing the next word, I want the space to be
                // inserted automatically before the next word, the same way it is when I don't
                // input the comma. A double quote behaves like it's usually followed by space if
                // we're inside a double quote.
                // The case is a little different if the separator is a space stripper. Such a
                // separator does not normally need a space on the right (that's the difference
                // between swappers and strippers), so we should not stay in phantom space state if
                // the separator is a stripper. Hence the additional test above.
                mSpaceState = SpaceState.PHANTOM;
            }

            boolean autoInsertSpaces = canInsertAutoSpace(settingsValues)
                    && (settingsValues.mAltSpacesMode >= Settings.SPACES_MODE_ALL)
                    && !mConnection.digitPrecedesCursor();

            boolean spacePrecedesCursor = !mConnection.cursorNotPrecededByWhitespace();

            boolean codeShouldBePrecededBySpace = settingsValues.isUsuallyPrecededBySpace(codePoint);
            // Disabled: this behavior is annoying in some circumstances (e.g. coding) and other
            // keyboards seem to not do it
                    //|| (codePoint == Constants.CODE_DOUBLE_QUOTE && !isInsideDoubleQuoteOrAfterDigit);

            codeShouldBePrecededBySpace = codeShouldBePrecededBySpace
                    && !symbolRequiringPrecedingSpaceShouldSkipPrecedingSpace(
                            codePoint, mConnection.getCodePointBeforeCursor(), inputTransaction);

            if(autoInsertSpaces
                    && codeShouldBePrecededBySpace
                    && !spacePrecedesCursor
            ) {
                sendKeyCodePoint(settingsValues, Constants.CODE_SPACE);
                mSpaceState = SpaceState.SYMBOL_PREFIX;

                if(inputTransaction.didAutoCorrect()) {
                    mLastComposedWord.mSeparatorString = " " + mLastComposedWord.mSeparatorString;
                }
            }

            final boolean fieldEmptyBeforeText =
                    (mConnection.getCodePointBeforeCursor() == Constants.NOT_A_CODE);

            sendKeyCodePoint(settingsValues, codePoint);

            boolean codeShouldBeFollowedBySpace = false;
            if(settingsValues.isUsuallyFollowedBySpace(codePoint)) {
                if(settingsValues.isOptionallyPrecededBySpace(codePoint)) {
                    // If it's optionally preceded by space, only auto-insert space if there is no space before cursor
                    // i.e. typing "hello :" will not auto insert space
                    // but typing "hello: " will auto insert space
                    codeShouldBeFollowedBySpace = !spacePrecedesCursor;
                } else {
                    // otherwise it's safe to follow with space
                    codeShouldBeFollowedBySpace = true;
                }
            } else if(settingsValues.isUsuallyFollowedBySpaceIffPrecededBySpace(codePoint)) {
                // For some symbols like - and & we only insert if its preceded by a space
                codeShouldBeFollowedBySpace = spacePrecedesCursor;
            } else if(codePoint == Constants.CODE_DOUBLE_QUOTE) {
                codeShouldBeFollowedBySpace = isInsideDoubleQuoteOrAfterDigit;
            }

            // Do not automatically insert a space if there is no text preceding the cursor
            // (e.g. if we are typing "!g", do not insert space after exclamation mark,
            // and if we are typing ":)", do not insert space after colon)
            codeShouldBeFollowedBySpace = codeShouldBeFollowedBySpace && !fieldEmptyBeforeText;

            if(autoInsertSpaces && codeShouldBeFollowedBySpace) {
                // Workaround for i.e., e.g., which are common enough in English to warrant a specific
                // exception in the automatic spacing logic
                if(codePoint == Constants.CODE_PERIOD && canInsertAutoSpace(settingsValues)
                        && settingsValues.mLocale.getLanguage() == "en" && mLastEvents.size() >= 4) {

                    synchronized(mLastEvents) {
                        final Iterator<Event> it = mLastEvents.descendingIterator();
                        int c3 = it.next().mCodePoint;
                        int c2 = it.next().mCodePoint;
                        int c1 = it.next().mCodePoint;
                        int c0 = it.next().mCodePoint;

                        if (settingsValues.mAutoCap) {
                            c0 = Character.toLowerCase(c0);
                            c2 = Character.toLowerCase(c2);
                        }

                        String regex = null;
                        String replacement = null;

                        if (c0 == 'e' && c1 == '.' && c2 == 'g' && c3 == '.') {
                            regex = "\\W[Ee]\\. [Gg]\\.";
                            replacement = "e.g.";
                        } else if (c0 == 'i' && c1 == '.' && c2 == 'e' && c3 == '.') {
                            regex = "\\W[Ii]\\. [Ee]\\.";
                            replacement = "i.e.";
                        }

                        if (regex != null) {
                            final CharSequence textBeforeCursor = mConnection.getTextBeforeCursor(6, 0);
                            if (textBeforeCursor != null && Pattern.matches(regex, textBeforeCursor.toString())) {
                                mConnection.deleteTextBeforeCursor(5);
                                mConnection.commitText(replacement, 1);
                            }
                        }
                    }
                }

                insertOrSetPhantomSpace(settingsValues);

                if(inputTransaction.didAutoCorrect()) {
                    mLastComposedWord.mSeparatorString = mLastComposedWord.mSeparatorString + " ";
                }
            }

            inputTransaction.setRequiresUpdateSuggestions();
        }

        inputTransaction.requireShiftUpdate(InputTransaction.SHIFT_UPDATE_NOW);
    }

    /**
     * Handle a press on the backspace key.
     * @param event The event to handle.
     * @param inputTransaction The transaction in progress.
     */
    private void handleBackspaceEvent(final Event event, final InputTransaction inputTransaction,
            final int currentKeyboardScriptId) {
        mSpaceState = SpaceState.NONE;
        mDeleteCount++;
        holdAutoSpace();
        // An edited word no longer matches the strokes recorded for it.
        mStockGeometrySession.reset("backspace");
        org.futo.inputmethod.latin.tapswipe.TypingTestEvents.backspace(mWordComposer.getTypedWord(), mTapSwipeSession.getStrokes().size(),
                mTapSwipeSession.isOpen(), event.isKeyRepeat());

        // In many cases after backspace, we need to update the shift state. Normally we need
        // to do this right away to avoid the shift state being out of date in case the user types
        // backspace then some other character very fast. However, in the case of backspace key
        // repeat, this can lead to flashiness when the cursor flies over positions where the
        // shift state should be updated, so if this is a key repeat, we update after a small delay.
        // Then again, even in the case of a key repeat, if the cursor is at start of text, it
        // can't go any further back, so we can update right away even if it's a key repeat.
        final int shiftUpdateKind =
                event.isKeyRepeat() && mConnection.getExpectedSelectionStart() > 0
                ? InputTransaction.SHIFT_UPDATE_LATER : InputTransaction.SHIFT_UPDATE_NOW;
        inputTransaction.requireShiftUpdate(shiftUpdateKind);

        if (mWordComposer.isCursorFrontOrMiddleOfComposingWord()) {
            // If we are in the middle of a recorrection, we need to commit the recorrection
            // first so that we can remove the character at the current cursor position.
            // We also need to unlearn the original word that is now being corrected.
            unlearnWord(mWordComposer.getTypedWord(), inputTransaction.mSettingsValues,
                    Constants.EVENT_BACKSPACE);
            resetComposingWord(inputTransaction.mSettingsValues, false);
        }

        final boolean deleteWholeWords = event.isKeyRepeat()
                && inputTransaction.mSettingsValues.mBackspaceModeHold == Settings.BACKSPACE_MODE_WORDS;

        // TapSwipe tier 1: a tap of backspace removes the last stroke rather than the whole word,
        // so a mis-swipe can be redone without losing what came before it.
        //
        // Repeats are excluded deliberately. Holding backspace is a bulk-delete gesture and is
        // already governed by mBackspaceModeHold; stroke-by-stroke undo under auto-repeat would
        // also let the two tiers oscillate, because restartSuggestionsOnWordTouchedByCursor can
        // put a word back into composing between ticks.
        if (isTapSwipeMode() && !event.isKeyRepeat() && !mConnection.hasSelection()
                && mWordComposer.isComposingWord() && tapSwipeSession().isOpen()) {
            if (handleTapSwipeStrokeUndo(event, inputTransaction)) {
                return;
            }
        } else if (isTapSwipeMode()) {
            // Any other route through backspace invalidates the accumulated evidence. Without this
            // a partially deleted word keeps its strokes and the next swipe extends them.
            resetTapSwipeSession("backspace");
        }

        if (mWordComposer.isComposingWord() && !mConnection.hasSelection()) {
            // TapSwipe never takes the wipe-the-whole-batch-word branch: it fires
            // setRejectedBatchModeSuggestion, which disables autocorrect for the retry, and the
            // stroke-undo tier above already owns this case. If a session went stale the composer
            // can still be in batch mode here, and deleting one character is the safe fallback.
            if (mWordComposer.isBatchMode() && !isTapSwipeMode()) {
                final String rejectedSuggestion = mWordComposer.getTypedWord();
                mWordComposer.reset(true);
                mWordComposer.setRejectedBatchModeSuggestion(rejectedSuggestion);
                if (!TextUtils.isEmpty(rejectedSuggestion)) {
                    unlearnWord(rejectedSuggestion, inputTransaction.mSettingsValues,
                            Constants.EVENT_REJECTION);
                }
                StatsUtils.onBackspaceWordDelete(rejectedSuggestion.length());
            } else if(deleteWholeWords) {
                final String removedWord = mWordComposer.getTypedWord();
                mWordComposer.reset(true);
                if (!TextUtils.isEmpty(removedWord)) {
                    unlearnWord(removedWord, inputTransaction.mSettingsValues,
                            Constants.EVENT_BACKSPACE);
                }
            } else {
                mWordComposer.applyProcessedEvent(event);
                StatsUtils.onBackspacePressed(1);
            }
            if (mWordComposer.isComposingWord()) {
                setComposingTextInternal(getTextWithUnderline(mWordComposer.getTypedWord()), 1);
            } else {
                mConnection.commitText("", 1);
            }
            inputTransaction.setRequiresUpdateSuggestions();
        } else {
            if (mLastComposedWord.canRevertCommit()
                    && inputTransaction.mSettingsValues.mBackspaceUndoesAutocorrect) {
                final String lastComposedWord = mLastComposedWord.mTypedWord;
                org.futo.inputmethod.latin.tapswipe.TypingTestEvents.backspaceTier("revert_commit", mLastComposedWord.mTypedWord == null
                        ? null : mLastComposedWord.mTypedWord.toString());
                revertCommit(inputTransaction, inputTransaction.mSettingsValues);
                StatsUtils.onRevertAutoCorrect(mImeHelper.getContext(), lastComposedWord);
                StatsUtils.onWordCommitUserTyped(lastComposedWord, mWordComposer.isBatchMode());
                // Restart suggestions when backspacing into a reverted word. This is required for
                // the final corrected word to be learned, as learning only occurs when suggestions
                // are active.
                //
                // Note: restartSuggestionsOnWordTouchedByCursor is already called for normal
                // (non-revert) backspace handling.
                if (inputTransaction.mSettingsValues.isSuggestionsEnabledPerUserSettings()
                        && inputTransaction.mSettingsValues.mSpacingAndPunctuations
                                .currentLanguageHasSpaces
                        && !mConnection.isCursorFollowedByWordCharacter(
                                inputTransaction.mSettingsValues.mSpacingAndPunctuations)) {
                    final int spaceState = mSpaceState; // Need to preserve space state, which restart resets
                    restartSuggestionsOnWordTouchedByCursor(inputTransaction.mSettingsValues,
                            inputTransaction,
                            false /* forStartInput */, currentKeyboardScriptId);
                    mSpaceState = spaceState;
                }
                return;
            }
            if (mEnteredText != null && mConnection.sameAsTextBeforeCursor(mEnteredText)
                    && inputTransaction.mSettingsValues.mBackspaceDeletesInsertedText) {
                // Cancel multi-character input: remove the text we just entered.
                // This is triggered on backspace after a key that inputs multiple characters,
                // like the smiley key or the .com key.
                mConnection.deleteTextBeforeCursor(mEnteredText.length());
                StatsUtils.onDeleteMultiCharInput(mEnteredText.length());
                mEnteredText = null;
                // If we have mEnteredText, then we know that mHasUncommittedTypedChars == false.
                // In addition we know that spaceState is false, and that we should not be
                // reverting any autocorrect at this point. So we can safely return.
                return;
            }
            if (SpaceState.DOUBLE == inputTransaction.mSpaceState) {
                cancelDoubleSpacePeriodCountdown();
                if (mConnection.revertDoubleSpacePeriod(
                        inputTransaction.mSettingsValues.mSpacingAndPunctuations)) {
                    // No need to reset mSpaceState, it has already be done (that's why we
                    // receive it as a parameter)
                    inputTransaction.setRequiresUpdateSuggestions();
                    mWordComposer.setCapitalizedModeAtStartComposingTime(
                            WordComposer.CAPS_MODE_OFF);
                    StatsUtils.onRevertDoubleSpacePeriod();
                    return;
                }
            } else if (SpaceState.SWAP_PUNCTUATION == inputTransaction.mSpaceState) {
                if (mConnection.revertSwapPunctuation()) {
                    StatsUtils.onRevertSwapPunctuation();
                    // Likewise
                    return;
                }
            } else if (SpaceState.SYMBOL_PREFIX == inputTransaction.mSpaceState) {
                if (mConnection.revertPrefixSpace()) {
                    return;
                }
            }

            boolean hasUnlearnedWordBeingDeleted = false;

            boolean nowHasWordCharacter = false;

            // No cancelling of commit/double space/swap: we have a regular backspace.
            // We should backspace one char and restart suggestion if at the end of a word.
            // TapSwipe tier 0: right after a word finalizes, one backspace reopens it for
            // stroke-level editing rather than falling to whole-word or character delete. Placed
            // after the revert branches above deliberately - undoing an autocorrect, a double-space
            // period or an inserted ".com" is a one-press undo of the *previous keystroke* and must
            // keep priority, matching tier 2's own ordering rationale below.
            // TapSwipe: right after a finished word and its space, the first tap removes only the
            // space. The next tap reaches the word: tier 0 below reopens it, or tier 2 deletes it.
            if (isTapSwipeMode() && !event.isKeyRepeat() && !mConnection.hasSelection()
                    && backspaceTapMode() != BackspaceTap.ONE_CHARACTER
                    && deleteSpaceBeforeWord()) {
                return;
            }
            if (isTapSwipeMode() && !event.isKeyRepeat() && !mConnection.hasSelection()
                    && handleTapSwipeGraceReopen(event, inputTransaction)) {
                return;
            }

            // TapSwipe tier 2: a committed word is removed whole rather than a character at a
            // time. Placed after the revert branches above deliberately - undoing an autocorrect,
            // a double-space period or an inserted ".com" is a one-press undo of the *previous
            // keystroke* and must keep priority, or those settings would appear broken.
            if (isTapSwipeWholeWordBackspace() && !event.isKeyRepeat()
                    && !mConnection.hasSelection()
                    && deleteLastCommittedWord(inputTransaction)) {
                return;
            }

            if (mConnection.hasSelection()) {
                // If there is a selection, remove it.
                // We also need to unlearn the selected text.
                final CharSequence selection = mConnection.getSelectedText(0 /* 0 for no styles */);
                if (!TextUtils.isEmpty(selection)) {
                    unlearnWord(selection.toString(), inputTransaction.mSettingsValues,
                            Constants.EVENT_BACKSPACE);
                    hasUnlearnedWordBeingDeleted = true;
                }
                final int numCharsDeleted = mConnection.getExpectedSelectionEnd()
                        - mConnection.getExpectedSelectionStart();
                mConnection.setSelection(mConnection.getExpectedSelectionEnd(),
                        mConnection.getExpectedSelectionEnd());
                mConnection.deleteTextBeforeCursor(numCharsDeleted);
                StatsUtils.onBackspaceSelectedText(numCharsDeleted);
            } else {
                // There is no selection, just delete one character.
                if (inputTransaction.mSettingsValues.isBeforeJellyBean()
                        || inputTransaction.mSettingsValues.mInputAttributes.isTypeNull()
                        || Constants.NOT_A_CURSOR_POSITION
                                == mConnection.getExpectedSelectionEnd()) {
                    // There are three possible reasons to send a key event: either the field has
                    // type TYPE_NULL, in which case the keyboard should send events, or we are
                    // running in backward compatibility mode, or we don't know the cursor position.
                    // Before Jelly bean, the keyboard would simulate a hardware keyboard event on
                    // pressing enter or delete. This is bad for many reasons (there are race
                    // conditions with commits) but some applications are relying on this behavior
                    // so we continue to support it for older apps, so we retain this behavior if
                    // the app has target SDK < JellyBean.
                    // As for the case where we don't know the cursor position, it can happen
                    // because of bugs in the framework. But the framework should know, so the next
                    // best thing is to leave it to whatever it thinks is best.
                    sendDownUpKeyEvent(KeyEvent.KEYCODE_DEL, 0);
                    int totalDeletedLength = 1;
                    if (mDeleteCount > Constants.DELETE_ACCELERATE_AT) {
                        // If this is an accelerated (i.e., double) deletion, then we need to
                        // consider unlearning here because we may have already reached
                        // the previous word, and will lose it after next deletion.
                        hasUnlearnedWordBeingDeleted |= unlearnWordBeingDeleted(
                                inputTransaction.mSettingsValues, currentKeyboardScriptId);
                        sendDownUpKeyEvent(KeyEvent.KEYCODE_DEL, 0);
                        totalDeletedLength++;
                    }
                    StatsUtils.onBackspacePressed(totalDeletedLength);
                } else {
                    final int codePointBeforeCursor = mConnection.getCodePointBeforeCursor();
                    if (codePointBeforeCursor == Constants.NOT_A_CODE) {
                        // HACK for backward compatibility with broken apps that haven't realized
                        // yet that hardware keyboards are not the only way of inputting text.
                        // Nothing to delete before the cursor. We should not do anything, but many
                        // broken apps expect something to happen in this case so that they can
                        // catch it and have their broken interface react. If you need the keyboard
                        // to do this, you're doing it wrong -- please fix your app.
                        //mConnection.deleteTextBeforeCursor(1);
                        sendDownUpKeyEvent(KeyEvent.KEYCODE_DEL, 0);
                        // TODO: Add a new StatsUtils method onBackspaceWhenNoText()
                        return;
                    }

                    if (!inputTransaction.mSettingsValues.isWordCodePoint(codePointBeforeCursor)) {
                        nowHasWordCharacter = true;
                    }

                    String textDeleted = new String(Character.toChars(codePointBeforeCursor));
                    int lengthToDelete =
                            Character.isSupplementaryCodePoint(codePointBeforeCursor) ? 2 : 1;

                    // Handle emoji sequences (flags, etc)
                    CharSequence textBeforeCursor = mConnection.getTextBeforeCursor(deleteWholeWords ? 48 : 8, 0);
                    if (textBeforeCursor != null && textBeforeCursor.length() > 0) {
                        BreakIterator breakIterator;

                        if(deleteWholeWords) {
                            breakIterator = BreakIterator.getWordInstance();
                        } else {
                            breakIterator = BreakIterator.getCharacterInstance();
                        }
                        breakIterator.setText(textBeforeCursor.toString());
                        int end = breakIterator.last();
                        int start = breakIterator.previous();

                        if(deleteWholeWords && textBeforeCursor.subSequence(start, end).toString().equals(" ")) {
                            start = breakIterator.previous();
                        }

                        if (start != BreakIterator.DONE) {
                            lengthToDelete = end - start;
                            textDeleted = textBeforeCursor.subSequence(start, end).toString();
                        }
                    }

                    mConnection.deleteTextBeforeCursor(lengthToDelete);
                    int totalDeletedLength = lengthToDelete;
                    if (mDeleteCount > Constants.DELETE_ACCELERATE_AT) {
                        // If this is an accelerated (i.e., double) deletion, then we need to
                        // consider unlearning here because we may have already reached
                        // the previous word, and will lose it after next deletion.
                        hasUnlearnedWordBeingDeleted |= unlearnWordBeingDeleted(
                                inputTransaction.mSettingsValues, currentKeyboardScriptId);
                        final int codePointBeforeCursorToDeleteAgain =
                                mConnection.getCodePointBeforeCursor();
                        if (codePointBeforeCursorToDeleteAgain != Constants.NOT_A_CODE) {
                            final int lengthToDeleteAgain = Character.isSupplementaryCodePoint(
                                    codePointBeforeCursorToDeleteAgain) ? 2 : 1;
                            mConnection.deleteTextBeforeCursor(lengthToDeleteAgain);
                            totalDeletedLength += lengthToDeleteAgain;
                        }
                    }
                    StatsUtils.onBackspacePressed(totalDeletedLength);
                }
            }
            if (!hasUnlearnedWordBeingDeleted) {
                // Consider unlearning the word being deleted (if we have not done so already).
                unlearnWordBeingDeleted(
                        inputTransaction.mSettingsValues, currentKeyboardScriptId);
            }

            nowHasWordCharacter = nowHasWordCharacter && mConnection.isCursorPrecededByWordCharacter(
                    inputTransaction.mSettingsValues.mSpacingAndPunctuations);

            if (mConnection.hasSlowInputConnection()) {
                mSuggestionStripViewAccessor.setNeutralSuggestionStrip();
            } else if (inputTransaction.mSettingsValues.isSuggestionsEnabledPerUserSettings()
                    && inputTransaction.mSettingsValues.mSpacingAndPunctuations
                            .currentLanguageHasSpaces
                    && (
                            !mConnection.isCursorFollowedByWordCharacter(inputTransaction.mSettingsValues.mSpacingAndPunctuations)
                                    || nowHasWordCharacter
                    )
            ) {
                restartSuggestionsOnWordTouchedByCursor(inputTransaction.mSettingsValues, inputTransaction,
                        false /* forStartInput */, currentKeyboardScriptId);
            }
        }
    }

    String getWordAtCursor(final SettingsValues settingsValues, final int currentKeyboardScriptId) {
        if (!mConnection.hasSelection()
                && settingsValues.isSuggestionsEnabledPerUserSettings()
                && settingsValues.mSpacingAndPunctuations.currentLanguageHasSpaces) {
            final TextRange range = mConnection.getWordRangeAtCursor(
                    settingsValues,
                    currentKeyboardScriptId, true);
            if (range != null) {
                return range.mWord.toString();
            }
        }
        return "";
    }

    boolean unlearnWordBeingDeleted(
            final SettingsValues settingsValues, final int currentKeyboardScriptId) {
        if (mConnection.hasSlowInputConnection()) {
            // TODO: Refactor unlearning so that it does not incur any extra calls
            // to the InputConnection. That way it can still be performed on a slow
            // InputConnection.
            Log.w(TAG, "Skipping unlearning due to slow InputConnection.");
            return false;
        }
        // If we just started backspacing to delete a previous word (but have not
        // entered the composing state yet), unlearn the word.
        // TODO: Consider tracking whether or not this word was typed by the user.
        if (!mConnection.isCursorFollowedByWordCharacter(settingsValues.mSpacingAndPunctuations)) {
            final String wordBeingDeleted = getWordAtCursor(
                    settingsValues, currentKeyboardScriptId);
            if (!TextUtils.isEmpty(wordBeingDeleted)) {
                unlearnWord(wordBeingDeleted, settingsValues, Constants.EVENT_BACKSPACE);
                return true;
            }
        }
        return false;
    }

    void unlearnWord(final String word, final SettingsValues settingsValues, final int eventType) {
        final NgramContext ngramContext = mConnection.getNgramContextFromNthPreviousWord(
            settingsValues.mSpacingAndPunctuations, 2);

        final long timeStampInSeconds = TimeUnit.MILLISECONDS.toSeconds(
            System.currentTimeMillis());

        mIme.removeFromHistory(word, ngramContext, timeStampInSeconds, eventType);
        mDictionaryFacilitator.unlearnFromUserHistory(
                word, ngramContext, timeStampInSeconds, eventType);

        StatsUtils.onWordUnlearned(mImeHelper.getContext(), word);

        // TODO
        //final NgramContext ngramContext1 = mConnection.getNgramContextFromNthPreviousWord(
        //        settingsValues.mSpacingAndPunctuations, 1);
        // FIXME: For some reason, 2 is the right value some times and 1 is the right value at other times.
        // To make sure it's deleted from history, we just call it with both and one of them should work
        //mDictionaryFacilitator.unlearnFromUserHistory(
        //        word, ngramContext1, timeStampInSeconds, eventType);
    }

    /**
     * Swap a space with a space-swapping punctuation sign.
     *
     * This method will check that there are two characters before the cursor and that the first
     * one is a space before it does the actual swapping.
     * @param event The event to handle.
     * @param inputTransaction The transaction in progress.
     * @return true if the swap has been performed, false if it was prevented by preliminary checks.
     */
    private boolean trySwapSwapperAndSpace(final Event event,
            final InputTransaction inputTransaction) {
        final int codePointBeforeCursor = mConnection.getCodePointBeforeCursor();
        if (Constants.CODE_SPACE != codePointBeforeCursor) {
            return false;
        }
        final boolean isWritingSchema = event.mCodePoint == '/'
                && mConnection.isPotentiallyWritingSchema();
        mConnection.deleteTextBeforeCursor(1);

        boolean stripSpace = inputTransaction.mSettingsValues.mInputAttributes.mIsUriField || isWritingSchema;

        final String text = event.getTextToCommit() +
                (stripSpace ? "" : " ");

        mConnection.commitText(text, 1);
        inputTransaction.requireShiftUpdate(InputTransaction.SHIFT_UPDATE_NOW);
        return true;
    }

    /*
     * Special case for symbols that are usually preceded by space.
     * Given the codepoint and the prior codepoint (skipping over a space if one is there),
     * it will return true if the preceding space should be skipped.
     *
     * This is mainly applicable for French question marks, so that typing ...??!? would not result
     * in ... ? ? ! ?
     */
    private boolean symbolRequiringPrecedingSpaceShouldSkipPrecedingSpace(final int codePoint,
          final int priorCodePoint, final InputTransaction inputTransaction) {

        if(!inputTransaction.mSettingsValues.isUsuallyPrecededBySpace(codePoint)) return false;
        if(!inputTransaction.mSettingsValues.isUsuallyFollowedBySpace(priorCodePoint)) return false;

        return (codePoint == priorCodePoint)
                || inputTransaction.mSettingsValues.mSpacingAndPunctuations.isSentenceTerminator(priorCodePoint);
    }

    /*
     * Strip a trailing space if necessary and returns whether it's a swap weak space situation.
     * @param event The event to handle.
     * @param inputTransaction The transaction in progress.
     * @return whether we should swap the space instead of removing it.
     */
    private boolean tryStripSpaceAndReturnWhetherShouldSwapInstead(final Event event,
            final InputTransaction inputTransaction) {
        final int codePoint = event.mCodePoint;
        final boolean isFromSuggestionStrip = event.isSuggestionStripPress();
        if (Constants.CODE_ENTER == codePoint && (
                (SpaceState.SWAP_PUNCTUATION == inputTransaction.mSpaceState) ||
                (SpaceState.ANTIPHANTOM == inputTransaction.mSpaceState)
        )) {
            mConnection.removeTrailingSpace();
            return false;
        }
        if ((SpaceState.WEAK == inputTransaction.mSpaceState
                || SpaceState.SWAP_PUNCTUATION == inputTransaction.mSpaceState)
                && isFromSuggestionStrip) {
            if (inputTransaction.mSettingsValues.isUsuallyPrecededBySpace(codePoint)) {
                return false;
            }
            if (inputTransaction.mSettingsValues.isUsuallyFollowedBySpace(codePoint)) {
                return true;
            }
            mConnection.removeTrailingSpace();
        }

        final boolean isInsideDoubleQuoteOrAfterDigit = Constants.CODE_DOUBLE_QUOTE == codePoint
                && mConnection.isInsideDoubleQuoteOrAfterDigit();

        final boolean isPotentiallyWritingSchema = codePoint == '/'
                && mConnection.isPotentiallyWritingSchema();


        final boolean settingsPermitSwapping =
                inputTransaction.mSettingsValues.mAltSpacesMode >= Settings.SPACES_MODE_ALL
                        || (inputTransaction.mSettingsValues.mAltSpacesMode >= Settings.SPACES_MODE_SUGGESTIONS
                                && inputTransaction.mSpaceState == SpaceState.ANTIPHANTOM);

        // If we are typing a bunch of dashes, strip the space instead of padding them with spaces
        if(inputTransaction.mSpaceState == SpaceState.ANTIPHANTOM
                && inputTransaction.mSettingsValues.isUsuallyFollowedBySpaceIffPrecededBySpace(codePoint)
                && codePoint == mConnection.getNthCodePointBeforeCursor(1)
        ) {
            mConnection.removeTrailingSpace();
            return false;
        }

        // Text field either needs to be fit for automatic spaces, or be a uri field
        // (in the case of uri field, we will strip trailing space without adding it back
        // in trySwapSwapperAndSpace)
        // TODO: Maybe just do mConnection.removeTrailingSpace() here in case of uri field
        final boolean textFieldFitForSwapping =
                inputTransaction.mSettingsValues.shouldInsertSpacesAutomatically()
                    || inputTransaction.mSettingsValues.mInputAttributes.mIsUriField;

        // Character needs to be usually followed by space (eg . , ? !)
        // or be an ending quotation mark, or be a schema to strip the space in case of https: //
        // TODO: Maybe just do mConnection.removeTrailingSpace() here in case of schema
        boolean characterFitForSwapping = (
                inputTransaction.mSettingsValues.isUsuallyFollowedBySpace(codePoint)
                    || isInsideDoubleQuoteOrAfterDigit
                    || isPotentiallyWritingSchema
        );

        // If this codepoint is preceded by a space, we swap it only if the preceding space is
        // skippable, and if we are in antiphantom state.
        //
        // French example: if I type "je..", a space is automatically inserted, and I type a
        // question mark, the space will be swapped to produce "je..? "
        // If I type "je..", the space is automatically inserted, I tap space manually which unsets
        // antiphantom state, the space will NOT be swapped and will instead get "je.. ? "
        if(characterFitForSwapping
                && inputTransaction.mSettingsValues.isUsuallyPrecededBySpace(codePoint)) {

            characterFitForSwapping = symbolRequiringPrecedingSpaceShouldSkipPrecedingSpace(
                    codePoint,
                    mConnection.getNthCodePointBeforeCursor(1),
                    inputTransaction
            ) && inputTransaction.mSpaceState == SpaceState.ANTIPHANTOM;
        }

        // Don't swap space for : or ; ever, see #1436
        if(characterFitForSwapping
                && inputTransaction.mSettingsValues.isOptionallyPrecededBySpace(codePoint)) {
            characterFitForSwapping = false;
        }

        return settingsPermitSwapping && textFieldFitForSwapping && characterFitForSwapping;
    }

    public void startDoubleSpacePeriodCountdown(final InputTransaction inputTransaction) {
        mDoubleSpacePeriodCountdownStart = inputTransaction.mTimestamp;
    }

    public void cancelDoubleSpacePeriodCountdown() {
        mDoubleSpacePeriodCountdownStart = 0;
    }

    public boolean isDoubleSpacePeriodCountdownActive(final InputTransaction inputTransaction) {
        return inputTransaction.mTimestamp - mDoubleSpacePeriodCountdownStart
                < inputTransaction.mSettingsValues.mDoubleSpacePeriodTimeout;
    }

    /**
     * Apply the double-space-to-period transformation if applicable.
     *
     * The double-space-to-period transformation means that we replace two spaces with a
     * period-space sequence of characters. This typically happens when the user presses space
     * twice in a row quickly.
     * This method will check that the double-space-to-period is active in settings, that the
     * two spaces have been input close enough together, that the typed character is a space
     * and that the previous character allows for the transformation to take place. If all of
     * these conditions are fulfilled, this method applies the transformation and returns true.
     * Otherwise, it does nothing and returns false.
     *
     * @param event The event to handle.
     * @param inputTransaction The transaction in progress.
     * @return true if we applied the double-space-to-period transformation, false otherwise.
     */
    private boolean tryPerformDoubleSpacePeriod(final Event event,
            final InputTransaction inputTransaction) {
        // Check the setting, the typed character and the countdown. If any of the conditions is
        // not fulfilled, return false.
        if (!inputTransaction.mSettingsValues.mUseDoubleSpacePeriod
                || Constants.CODE_SPACE != event.mCodePoint
                || !isDoubleSpacePeriodCountdownActive(inputTransaction)) {
            return false;
        }
        // We only do this when we see one space and an accepted code point before the cursor.
        // The code point may be a surrogate pair but the space may not, so we need 3 chars.
        final CharSequence lastTwo = mConnection.getTextBeforeCursor(3, 0);
        if (null == lastTwo) return false;
        final int length = lastTwo.length();
        if (length < 2) return false;
        if (lastTwo.charAt(length - 1) != Constants.CODE_SPACE) {
            return false;
        }
        // We know there is a space in pos -1, and we have at least two chars. If we have only two
        // chars, isSurrogatePairs can't return true as charAt(1) is a space, so this is fine.
        final int firstCodePoint =
                Character.isSurrogatePair(lastTwo.charAt(0), lastTwo.charAt(1)) ?
                        Character.codePointAt(lastTwo, length - 3) : lastTwo.charAt(length - 2);
        if (canBeFollowedByDoubleSpacePeriod(firstCodePoint)) {
            cancelDoubleSpacePeriodCountdown();
            mConnection.deleteTextBeforeCursor(1);
            final String textToInsert = inputTransaction.mSettingsValues.mSpacingAndPunctuations
                    .sentenceSeparatorAndSpace;
            mConnection.commitText(textToInsert, 1);
            inputTransaction.requireShiftUpdate(InputTransaction.SHIFT_UPDATE_NOW);
            inputTransaction.setRequiresUpdateSuggestions();
            return true;
        }
        return false;
    }

    /**
     * Returns whether this code point can be followed by the double-space-to-period transformation.
     *
     * See #maybeDoubleSpaceToPeriod for details.
     * Generally, most word characters can be followed by the double-space-to-period transformation,
     * while most punctuation can't. Some punctuation however does allow for this to take place
     * after them, like the closing parenthesis for example.
     *
     * @param codePoint the code point after which we may want to apply the transformation
     * @return whether it's fine to apply the transformation after this code point.
     */
    private static boolean canBeFollowedByDoubleSpacePeriod(final int codePoint) {
        // TODO: This should probably be a denylist rather than a allowlist.
        // TODO: This should probably be language-dependant...
        return Character.isLetterOrDigit(codePoint)
                || codePoint == Constants.CODE_SINGLE_QUOTE
                || codePoint == Constants.CODE_DOUBLE_QUOTE
                || codePoint == Constants.CODE_CLOSING_PARENTHESIS
                || codePoint == Constants.CODE_CLOSING_SQUARE_BRACKET
                || codePoint == Constants.CODE_CLOSING_CURLY_BRACKET
                || codePoint == Constants.CODE_CLOSING_ANGLE_BRACKET
                || codePoint == Constants.CODE_PLUS
                || codePoint == Constants.CODE_PERCENT
                || Character.getType(codePoint) == Character.OTHER_SYMBOL;
    }

    /**
     * Performs a recapitalization event.
     * @param settingsValues The current settings values.
     */
    private void performRecapitalization(final SettingsValues settingsValues) {
        if (!mConnection.hasSelection() || !mRecapitalizeStatus.mIsEnabled()) {
            return; // No selection or recapitalize is disabled for now
        }
        final int selectionStart = mConnection.getExpectedSelectionStart();
        final int selectionEnd = mConnection.getExpectedSelectionEnd();
        final int numCharsSelected = selectionEnd - selectionStart;
        if (numCharsSelected > Constants.MAX_CHARACTERS_FOR_RECAPITALIZATION) {
            // We bail out if we have too many characters for performance reasons. We don't want
            // to suck possibly multiple-megabyte data.
            return;
        }
        // If we have a recapitalize in progress, use it; otherwise, start a new one.
        if (!mRecapitalizeStatus.isStarted()
                || !mRecapitalizeStatus.isSetAt(selectionStart, selectionEnd)) {
            final CharSequence selectedText =
                    mConnection.getSelectedText(0 /* flags, 0 for no styles */);
            if (TextUtils.isEmpty(selectedText)) return; // Race condition with the input connection
            mRecapitalizeStatus.start(selectionStart, selectionEnd, selectedText.toString(),
                    settingsValues.mLocale,
                    settingsValues.mSpacingAndPunctuations.sortedWordSeparators);
            // We trim leading and trailing whitespace.
            mRecapitalizeStatus.trim();
        }
        mConnection.finishComposingText();
        mRecapitalizeStatus.rotate();
        mConnection.setSelection(selectionEnd, selectionEnd);
        mConnection.deleteTextBeforeCursor(numCharsSelected);
        mConnection.commitText(mRecapitalizeStatus.getRecapitalizedString(), 1); // This was originally 0, but we no longer support 0
        mConnection.send();
        mConnection.setSelection(mRecapitalizeStatus.getNewCursorStart(),
                mRecapitalizeStatus.getNewCursorEnd());
    }

    /** @return true when the word was learned */
    private boolean performAdditionToUserHistoryDictionary(final SettingsValues settingsValues,
            final String suggestion, @Nonnull final NgramContext ngramContext, final int importance) {
        // If correction is not enabled, we don't add words to the user history dictionary.
        // That's to avoid unintended additions in some sensitive fields, or fields that
        // expect to receive non-words.
        if (!settingsValues.mAutoCorrectionEnabledPerTextFieldSettings) return false;
        if (!settingsValues.isPersonalizationEnabled()) return false;
        if (settingsValues.mInputAttributes.mNoLearning) return false;

        if (mConnection.hasSlowInputConnection()) {
            // Since we don't unlearn when the user backspaces on a slow InputConnection,
            // turn off learning to guard against adding typos that the user later deletes.
            Log.w(TAG, "Skipping learning due to slow InputConnection.");
            return false;
        }

        if (TextUtils.isEmpty(suggestion)) return false;
        final boolean wasAutoCapitalized =
                mWordComposer.wasAutoCapitalized() && !mWordComposer.isMostlyCaps();
        final long timeStampInSeconds = TimeUnit.MILLISECONDS.toSeconds(
                System.currentTimeMillis());

        StatsUtils.onWordLearned(mImeHelper.getContext(), suggestion);

        // TapSwipe peck mode is a deliberate "I mean exactly this word" signal - the user spelled
        // it out with no autocorrect in the way - so learn it as valid even if it is unknown to
        // every dictionary. Without this an out-of-dictionary word is stored with count 0, has no
        // usable probability, and stays unreachable by the swipe decoder until a second commit.
        // Only affects words that are actually OOV; known words already have a real frequency.
        // Not in a password field. Peck is forced there, so without this check every password
        // would be force-learned as a valid word and become swipeable afterwards.
        final boolean forceValidWord = isTapSwipePeckWord() && isTapSwipeLearningAllowed();

        mIme.addToHistory(suggestion, wasAutoCapitalized,
                ngramContext, timeStampInSeconds, settingsValues.mBlockPotentiallyOffensive,
                importance, forceValidWord);
        return true;
    }

    private boolean ensureSuggestionStripCompleted(final SettingsValues settingsValues,
            final String separator) {
        return mIme.ensureSuggestionsCompleted();
    }

    public boolean resetComposingWord(
            final SettingsValues settingsValues,
            final boolean useAfter
    ) {
        resetEntireInputState(mConnection.getExpectedSelectionStart(),
                mConnection.getExpectedSelectionEnd(), true /* clearSuggestionStrip */);
        //mSpaceState = SpaceState.NONE;
        if (settingsValues.isBrokenByRecorrection()
                // Recorrection is not supported in languages without spaces because we don't know
                // how to segment them yet.
                || !settingsValues.mSpacingAndPunctuations.currentLanguageHasSpaces
                // If we are currently in a batch input, we must not resume suggestions, or the result
                // of the batch input will replace the new composition. This may happen in the corner case
                // that the app moves the cursor on its own accord during a batch input.
                || mInputLogicHandler.isInBatchInput()
                // If the cursor is not touching a word, or if there is a selection, return right away.
                || mConnection.hasSelection()
                // If we don't know the cursor location, return.
                || mConnection.getExpectedSelectionStart() < 0) {
            //mSuggestionStripViewAccessor.setNeutralSuggestionStrip();
            return false;
        }
        final int expectedCursorPosition = mConnection.getExpectedSelectionStart();
        final int actualCursorPosition = mConnection.getExtractedSelectionStart();
        if(actualCursorPosition != -1 && actualCursorPosition != expectedCursorPosition) {
            Log.e(TAG, "ResetComposingWord: cursors don't match! Expected: " + expectedCursorPosition + ", actual: " + actualCursorPosition);
            mConnection.tryExtractCursorPosition();
            return false;
        }
        if (!mConnection.isCursorTouchingWord(settingsValues.mSpacingAndPunctuations,
                InputLogic.COMPOSITION_TEXT_AFTER /* checkTextAfter */)) {
            resetEntireInputState(
                    mConnection.getExpectedSelectionStart(),
                    mConnection.getExpectedSelectionEnd(),
                    true
            );

            return false;

            //Log.d(TAG, "ComposingText1 [" + mConnection.getComposingTextForDebug() + "] , TypedWord [" + mWordComposer.getTypedWord() + "]");

            // Show predictions.
            //mWordComposer.setCapitalizedModeAtStartComposingTime(WordComposer.CAPS_MODE_OFF);
            //postUpdateSuggestionStrip(SuggestedWords.INPUT_STYLE_TYPING);
            //return;
        }

        final int currentKeyboardScriptId = mImeHelper.getCurrentKeyboardScriptId();

        final TextRange range = mConnection.getWordRangeAtCursor(
                settingsValues, currentKeyboardScriptId, useAfter);

        if (null == range) {
            return false; // Happens if we don't have an input connection at all
        }

        if (range.length() <= 0) {
            // Race condition, or touching a word in a non-supported script.
            //mIme.setNeutralSuggestionStrip();
            return false;
        }
        // If for some strange reason (editor bug or so) we measure the text before the cursor as
        // longer than what the entire text is supposed to be, the safe thing to do is bail out.
        if (range.mHasUrlSpans) {
            return false; // If there are links, we don't resume suggestions. Making
        }
        // edits to a linkified text through batch commands would ruin the URL spans, and unless
        // we take very complicated steps to preserve the whole link, we can't do things right so
        // we just do not resume because it's safer.
        final int numberOfCharsInWordBeforeCursor = range.getNumberOfCharsInWordBeforeCursor();
        if (numberOfCharsInWordBeforeCursor > expectedCursorPosition) {
            return false;
        }

        final String typedWordString = range.mWord.toString();

        final int[] codePoints = StringUtils.toCodePointArray(typedWordString);
        if(!mWordComposer.setComposingWord(codePoints,
                mImeHelper.getCodepointCoordinates(codePoints))) {
            return false;
        }
        mWordComposer.setCursorPositionWithinWord(
                typedWordString.codePointCount(0, numberOfCharsInWordBeforeCursor));
        //if (forStartInput) {
        //    mConnection.maybeMoveTheCursorAroundAndRestoreToWorkaroundABug();
        //}
        mConnection.setComposingRegion(expectedCursorPosition - numberOfCharsInWordBeforeCursor,
                expectedCursorPosition + range.getNumberOfCharsInWordAfterCursor(), typedWordString);

        mConnection.send();
        return true;
    }

    /**
     * Check if the cursor is touching a word. If so, restart suggestions on this word, else
     * do nothing.
     *
     * @param settingsValues the current values of the settings.
     * @param forStartInput whether we're doing this in answer to starting the input (as opposed
     *   to a cursor move, for example). In ICS, there is a platform bug that we need to work
     *   around only when we come here at input start time.
     */
    public void restartSuggestionsOnWordTouchedByCursor(final SettingsValues settingsValues,
            final InputTransaction inputTransaction,
            final boolean forStartInput,
            // TODO: remove this argument, put it into settingsValues
            final int currentKeyboardScriptId) {
        mConnection.send();
        mSpaceState = SpaceState.NONE;
        // HACK: We may want to special-case some apps that exhibit bad behavior in case of
        // recorrection. This is a temporary, stopgap measure that will be removed later.
        // TODO: remove this.
        if (settingsValues.isBrokenByRecorrection()
        // Recorrection is not supported in languages without spaces because we don't know
        // how to segment them yet.
                || !settingsValues.mSpacingAndPunctuations.currentLanguageHasSpaces
        // If no suggestions are requested, don't try restarting suggestions.
                || !settingsValues.needsToLookupSuggestions()
        // If we are currently in a batch input, we must not resume suggestions, or the result
        // of the batch input will replace the new composition. This may happen in the corner case
        // that the app moves the cursor on its own accord during a batch input.
                || mInputLogicHandler.isInBatchInput()
        // If the cursor is not touching a word, or if there is a selection, return right away.
                || mConnection.hasSelection()
        // If we don't know the cursor location, return.
                || mConnection.getExpectedSelectionStart() < 0) {
            mSuggestionStripViewAccessor.setNeutralSuggestionStrip();
            return;
        }

        resetComposingWord(settingsValues, true);

        if(mWordComposer.isComposingWord()) {
            SuggestedWords words = lookupSuggestedWords(mConnection.getExpectedSelectionStart(), mWordComposer.getTypedWord());
            if(words != null) {
                mSuggestionStripViewAccessor.showSuggestionStrip(words);
                setSuggestedWords(words);
                return; // no need to lookup
            }
        }

        if(inputTransaction != null) {
            inputTransaction.setRequiresUpdateSuggestions();
        } else {
            mIme.updateSuggestions(SuggestedWords.INPUT_STYLE_TYPING);
        }
    }

    /**
     * Reverts a previous commit with auto-correction.
     *
     * This is triggered upon pressing backspace just after a commit with auto-correction.
     *
     * @param inputTransaction The transaction in progress.
     * @param settingsValues the current values of the settings.
     */
    private void revertCommit(final InputTransaction inputTransaction,
            final SettingsValues settingsValues) {
        final CharSequence originallyTypedWord = mLastComposedWord.mTypedWord;
        final String originallyTypedWordString =
                originallyTypedWord != null ? originallyTypedWord.toString() : "";
        final CharSequence committedWord = mLastComposedWord.mCommittedWord;
        final String committedWordString = committedWord.toString();
        final int cancelLength = committedWord.length();
        final String separatorString = mLastComposedWord.mSeparatorString;
        // If our separator is a space, we won't actually commit it,
        // but set the space state to PHANTOM so that a space will be inserted
        // on the next keypress
        final boolean usePhantomSpace = separatorString.equals(Constants.STRING_SPACE);
        // We want java chars, not codepoints for the following.
        int separatorLength = separatorString.length();
        // TODO: should we check our saved separator against the actual contents of the text view?
        final int deleteLength = cancelLength + separatorLength;
        if (DebugFlags.DEBUG_ENABLED) {
            if (mWordComposer.isComposingWord()) {
                throw new RuntimeException("revertCommit, but we are composing a word");
            }
            final CharSequence wordBeforeCursor =
                    mConnection.getTextBeforeCursor(deleteLength, 0).subSequence(0, cancelLength);
            if (!TextUtils.equals(committedWord, wordBeforeCursor)) {
                throw new RuntimeException("revertCommit check failed: we thought we were "
                        + "reverting \"" + committedWord
                        + "\", but before the cursor we found \"" + wordBeforeCursor + "\"");
            }
        }
        mConnection.deleteTextBeforeCursor(deleteLength);
        if (!TextUtils.isEmpty(committedWord)) {
            unlearnWord(committedWordString, inputTransaction.mSettingsValues,
                    Constants.EVENT_REVERT);
        }
        final String stringToCommit = originallyTypedWord +
                (usePhantomSpace ? "" : separatorString);
        final SpannableString textToCommit = new SpannableString(stringToCommit);
        if (committedWord instanceof SpannableString) {
            final SpannableString committedWordWithSuggestionSpans = (SpannableString)committedWord;
            final Object[] spans = committedWordWithSuggestionSpans.getSpans(0,
                    committedWord.length(), Object.class);
            final int lastCharIndex = textToCommit.length() - 1;
            // We will collect all suggestions in the following array.
            final ArrayList<String> suggestions = new ArrayList<>();
            // First, add the committed word to the list of suggestions.
            suggestions.add(committedWordString);
            for (final Object span : spans) {
                // If this is a suggestion span, we check that the word is not the committed word.
                // That should mostly be the case.
                // Given this, we add it to the list of suggestions, otherwise we discard it.
                if (span instanceof SuggestionSpan) {
                    final SuggestionSpan suggestionSpan = (SuggestionSpan)span;
                    for (final String suggestion : suggestionSpan.getSuggestions()) {
                        if (!suggestion.equals(committedWordString)) {
                            suggestions.add(suggestion);
                        }
                    }
                } else {
                    // If this is not a suggestion span, we just add it as is.
                    textToCommit.setSpan(span, 0 /* start */, lastCharIndex /* end */,
                            committedWordWithSuggestionSpans.getSpanFlags(span));
                }
            }
            // Add the suggestion list to the list of suggestions.
            textToCommit.setSpan(
                    new SuggestionSpan(
                            mImeHelper.getContext(),
                            inputTransaction.mSettingsValues.mLocale,
                            suggestions.toArray(new String[suggestions.size()]),
                            0 /* flags */,
                            null /* notificationTargetClass */
                    ),
                    0 /* start */,
                    lastCharIndex /* end */,
                    0 /* flags */
            );
        }

        if (inputTransaction.mSettingsValues.mSpacingAndPunctuations.currentLanguageHasSpaces) {
            mConnection.commitText(textToCommit, 1);
            if (usePhantomSpace) {
                if(settingsValues.mAltSpacesMode != Settings.SPACES_MODE_NONE) mSpaceState = SpaceState.PHANTOM;
            }
        } else {
            // For languages without spaces, we revert the typed string but the cursor is flush
            // with the typed word, so we need to resume suggestions right away.
            final int[] codePoints = StringUtils.toCodePointArray(stringToCommit);
            mWordComposer.setComposingWord(codePoints,
                    mImeHelper.getCodepointCoordinates(codePoints));
            setComposingTextInternal(getTextWithUnderline(textToCommit.toString()), 1);
        }
        // Don't restart suggestion yet. We'll restart if the user deletes the separator.
        mLastComposedWord = LastComposedWord.NOT_A_COMPOSED_WORD;

        // We have a separator between the word and the cursor: we should show predictions.
        inputTransaction.setRequiresUpdateSuggestions();
    }

    /**
     * Factor in auto-caps and manual caps and compute the current caps mode.
     * @param settingsValues the current settings values.
     * @param keyboardShiftMode the current shift mode of the keyboard. See
     *   KeyboardSwitcher#getKeyboardShiftMode() for possible values.
     * @return the actual caps mode the keyboard is in right now.
     */
    private int getActualCapsMode(final SettingsValues settingsValues,
            final int keyboardShiftMode) {
        if (keyboardShiftMode != WordComposer.CAPS_MODE_AUTO_SHIFTED) {
            return keyboardShiftMode;
        }
        final int auto = getCurrentAutoCapsState(settingsValues);
        if (0 != (auto & TextUtils.CAP_MODE_CHARACTERS)) {
            return WordComposer.CAPS_MODE_AUTO_SHIFT_LOCKED;
        }
        if (0 != auto) {
            return WordComposer.CAPS_MODE_AUTO_SHIFTED;
        }
        return WordComposer.CAPS_MODE_OFF;
    }

    /**
     * Gets the current auto-caps state, factoring in the space state.
     *
     * This method tries its best to do this in the most efficient possible manner. It avoids
     * getting text from the editor if possible at all.
     * This is called from the KeyboardSwitcher (through a trampoline in LatinIME) because it
     * needs to know auto caps state to display the right layout.
     *
     * @param settingsValues the relevant settings values
     * @return a caps mode from TextUtils.CAP_MODE_* or Constants.TextUtils.CAP_MODE_OFF.
     */
    public int getCurrentAutoCapsState(final SettingsValues settingsValues) {
        if (!settingsValues.mAutoCap) {
            return Constants.TextUtils.CAP_MODE_OFF;
        }

        final EditorInfo ei = getCurrentInputEditorInfo();
        if (ei == null) {
            return Constants.TextUtils.CAP_MODE_OFF;
        }
        final int inputType = ei.inputType;
        // Warning: this depends on mSpaceState, which may not be the most current value. If
        // mSpaceState gets updated later, whoever called this may need to be told about it.
        try {
            return mConnection.getCursorCapsMode(inputType, settingsValues.mSpacingAndPunctuations,
                    SpaceState.PHANTOM == mSpaceState);
        } catch(StringIndexOutOfBoundsException ex) {
            BugViewerKt.throwIfDebug(ex);
            return Constants.TextUtils.CAP_MODE_OFF;
        }
    }

    public int getCurrentRecapitalizeState() {
        if (!mRecapitalizeStatus.isStarted()
                || !mRecapitalizeStatus.isSetAt(mConnection.getExpectedSelectionStart(),
                        mConnection.getExpectedSelectionEnd())) {
            // Not recapitalizing at the moment
            return RecapitalizeStatus.NOT_A_RECAPITALIZE_MODE;
        }
        return mRecapitalizeStatus.getCurrentMode();
    }

    /**
     * @return the editor info for the current editor
     */
    private EditorInfo getCurrentInputEditorInfo() {
        return mImeHelper.getCurrentEditorInfo();
    }

    /**
     * Get n-gram context from the nth previous word before the cursor as context
     * for the suggestion process.
     * @param spacingAndPunctuations the current spacing and punctuations settings.
     * @param nthPreviousWord reverse index of the word to get (1-indexed)
     * @return the information of previous words
     */
    public NgramContext getNgramContextFromNthPreviousWordForSuggestion(
            final SpacingAndPunctuations spacingAndPunctuations, final int nthPreviousWord) {
        if (spacingAndPunctuations.currentLanguageHasSpaces) {
            // If we are typing in a language with spaces we can just look up the previous
            // word information from textview.
            return mConnection.getNgramContextFromNthPreviousWord(
                    spacingAndPunctuations, nthPreviousWord);
        }
        if (LastComposedWord.NOT_A_COMPOSED_WORD == mLastComposedWord) {
            return NgramContext.BEGINNING_OF_SENTENCE;
        }
        return new NgramContext(new NgramContext.WordInfo(
                mLastComposedWord.mCommittedWord.toString()));
    }

    /**
     * Tests the passed word for resumability.
     *
     * We can resume suggestions on words whose first code point is a word code point (with some
     * nuances: check the code for details).
     *
     * @param settings the current values of the settings.
     * @param word the word to evaluate.
     * @return whether it's fine to resume suggestions on this word.
     */
    private static boolean isResumableWord(final SettingsValues settings, final String word) {
        final int firstCodePoint = word.codePointAt(0);
        return settings.isWordCodePoint(firstCodePoint)
                && Constants.CODE_SINGLE_QUOTE != firstCodePoint
                && Constants.CODE_DASH != firstCodePoint;
    }

    private void rememberCommittedEmail() {
        if(!Settings.getInstance().getCurrent().mInputAttributes.mIsEmailField) return;
        CharSequence cs = mConnection.getTextBeforeCursor(BinaryDictionary.DICTIONARY_MAX_WORD_LENGTH, 0);
        if(cs == null) return;
        if(cs.length() >= BinaryDictionary.DICTIONARY_MAX_WORD_LENGTH) return;

        String text = cs.toString();
        if(text.indexOf(' ') != -1) return;

        if(text.indexOf('@') == -1 || text.indexOf('.') == -1) return;

        mDictionaryFacilitator.onEmailTyped(text);
    }

    /**
     * @param actionId the action to perform
     */
    private void performEditorAction(final int actionId) {
        rememberCommittedEmail();
        mConnection.performEditorAction(actionId);
    }

    /**
     * Perform the processing specific to inputting TLDs.
     *
     * Some keys input a TLD (specifically, the ".com" key) and this warrants some specific
     * processing. First, if this is a TLD, we ignore PHANTOM spaces -- this is done by type
     * of character in onCodeInput, but since this gets inputted as a whole string we need to
     * do it here specifically. Then, if the last character before the cursor is a period, then
     * we cut the dot at the start of ".com". This is because humans tend to type "www.google."
     * and then press the ".com" key and instinctively don't expect to get "www.google..com".
     *
     * @param text the raw text supplied to onTextInput
     * @return the text to actually send to the editor
     */
    private String performSpecificTldProcessingOnTextInput(final String text) {
        if (text.length() <= 1 || text.charAt(0) != Constants.CODE_PERIOD
                || !Character.isLetter(text.charAt(1))) {
            // Not a tld: do nothing.
            return text;
        }
        // We have a TLD (or something that looks like this): make sure we don't add
        // a space even if currently in phantom mode.
        mSpaceState = SpaceState.NONE;
        final int codePointBeforeCursor = mConnection.getCodePointBeforeCursor();
        // If no code point, #getCodePointBeforeCursor returns NOT_A_CODE_POINT.
        if (Constants.CODE_PERIOD == codePointBeforeCursor) {
            return text.substring(1);
        }
        return text;
    }

    /**
     * Resets the whole input state to the starting state.
     *
     * This will clear the composing word, reset the last composed word, clear the suggestion
     * strip and tell the input connection about it so that it can refresh its caches.
     *
     * @param newSelStart the new selection start, in java characters.
     * @param newSelEnd the new selection end, in java characters.
     * @param clearSuggestionStrip whether this method should clear the suggestion strip.
     */
    // TODO: how is this different from startInput ?!
    private void resetEntireInputState(final int newSelStart, final int newSelEnd,
            final boolean clearSuggestionStrip) {
        mAutoSpaceWrittenAt = 0;
        final boolean shouldFinishComposition = mWordComposer.isComposingWord();
        resetComposingState(true /* alsoResetLastComposedWord */);
        if (clearSuggestionStrip) {
            mSuggestionStripViewAccessor.setNeutralSuggestionStrip();
        }
        mConnection.resetCachesUponCursorMoveAndReturnSuccess(newSelStart, newSelEnd,
                shouldFinishComposition);

        mImeHelper.getKeyboardSwitcher().requestUpdatingShiftState(getCurrentAutoCapsState(Settings.getInstance().getCurrent()));
    }

    /**
     * Resets only the composing state.
     *
     * Compare #resetEntireInputState, which also clears the suggestion strip and resets the
     * input connection caches. This only deals with the composing state.
     *
     * @param alsoResetLastComposedWord whether to also reset the last composed word.
     */
    private void resetComposingState(final boolean alsoResetLastComposedWord) {
        mStockGeometrySession.reset("composing reset");
        mWordComposer.reset(alsoResetLastComposedWord);
        if (alsoResetLastComposedWord) {
            mLastComposedWord = LastComposedWord.NOT_A_COMPOSED_WORD;
        }
    }

    /**
     * @return the {@link Locale} of the {@link #mDictionaryFacilitator} if available. Otherwise
     * {@link Locale#ROOT}.
     */
    @Nonnull
    private Locale getDictionaryFacilitatorLocale() {
        return mDictionaryFacilitator != null ? mDictionaryFacilitator.getPrimaryLocale() : Locale.ROOT;
    }

    /**
     * Gets a chunk of text with or the auto-correction indicator underline span as appropriate.
     *
     * This method looks at the old state of the auto-correction indicator to put or not put
     * the underline span as appropriate. It is important to note that this does not correspond
     * exactly to whether this word will be auto-corrected to or not: what's important here is
     * to keep the same indication as before.
     * When we add a new code point to a composing word, we don't know yet if we are going to
     * auto-correct it until the suggestions are computed. But in the mean time, we still need
     * to display the character and to extend the previous underline. To avoid any flickering,
     * the underline should keep the same color it used to have, even if that's not ultimately
     * the correct color for this new word. When the suggestions are finished evaluating, we
     * will call this method again to fix the color of the underline.
     *
     * @param text the text on which to maybe apply the span.
     * @return the same text, with the auto-correction underline span if that's appropriate.
     */
    // TODO: Shouldn't this go in some *Utils class instead?
    private CharSequence getTextWithUnderline(final String text) {
        // TODO: Locale should be determined based on context and the text given.
        return (mIsAutoCorrectionIndicatorOn && mConnection.useAutoCorrectIndicator())
                ? SuggestionSpanUtils.getTextWithAutoCorrectionIndicatorUnderline(
                    mImeHelper.getContext(), text, getDictionaryFacilitatorLocale())
                : text;
    }

    /**
     * Sends a DOWN key event followed by an UP key event to the editor.
     *
     * If possible at all, avoid using this method. It causes all sorts of race conditions with
     * the text view because it goes through a different, asynchronous binder. Also, batch edits
     * are ignored for key events. Use the normal software input methods instead.
     *
     * @param keyCode the key code to send inside the key event.
     */
    public boolean sendDownUpKeyEvent(final int keyCode, final int metaState) {
        final long eventTime = SystemClock.uptimeMillis();
        boolean a = mConnection.sendKeyEvent(new KeyEvent(eventTime, eventTime,
                KeyEvent.ACTION_DOWN, keyCode, 0, metaState, KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
                KeyEvent.FLAG_SOFT_KEYBOARD | KeyEvent.FLAG_KEEP_TOUCH_MODE));
        boolean b = mConnection.sendKeyEvent(new KeyEvent(SystemClock.uptimeMillis(), eventTime,
                KeyEvent.ACTION_UP, keyCode, 0, metaState, KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
                KeyEvent.FLAG_SOFT_KEYBOARD | KeyEvent.FLAG_KEEP_TOUCH_MODE));

        return a || b;
    }

    /**
     * Sends a code point to the editor, using the most appropriate method.
     *
     * Normally we send code points with commitText, but there are some cases (where backward
     * compatibility is a concern for example) where we want to use deprecated methods.
     *
     * @param settingsValues the current values of the settings.
     * @param codePoint the code point to send.
     */
    // TODO: replace these two parameters with an InputTransaction
    private void sendKeyCodePoint(final SettingsValues settingsValues, final int codePoint) {
        // In some (rare?) cases KeyEvent will not work because the view isn't focused ( https://github.com/futo-org/android-keyboard/issues/938 )
        // In other cases commitText won't work (Spotify login code in Grayjay)
        // We try sending keyEvent first and fallback to commitText. This might cause double numeric
        // inputs in InputConnections that return false but commit text anyway
        if (codePoint >= '0' && codePoint <= '9') {
            // Send any pending changes, otherwise the order of input will be reversed. Notably,
            // the automatic space would be sent after the number, rather than before, as in:
            // https://github.com/futo-org/android-keyboard/issues/1795
            mConnection.send();
            if(sendDownUpKeyEvent(codePoint - '0' + KeyEvent.KEYCODE_0, 0)) {
                return;
            }
        }

        // TODO: we should do this also when the editor has TYPE_NULL
        if (Constants.CODE_ENTER == codePoint && settingsValues.isBeforeJellyBean()) {
            // Backward compatibility mode. Before Jelly bean, the keyboard would simulate
            // a hardware keyboard event on pressing enter or delete. This is bad for many
            // reasons (there are race conditions with commits) but some applications are
            // relying on this behavior so we continue to support it for older apps.
            sendDownUpKeyEvent(KeyEvent.KEYCODE_ENTER, 0);
        } else {
            mConnection.commitText(StringUtils.newSingleCodePointString(codePoint), 1);
        }
    }

    /**
     * Insert an automatic space, if the options allow it.
     *
     * This checks the options and the text before the cursor are appropriate before inserting
     * an automatic space.
     *
     * @param settingsValues the current values of the settings.
     */
    private void insertAutomaticSpaceIfOptionsAndTextAllow(final SettingsValues settingsValues) {
        if (settingsValues.shouldInsertSpacesAutomatically()
                && settingsValues.mSpacingAndPunctuations.currentLanguageHasSpaces
                && !mConnection.textBeforeCursorLooksLikeURL()) {
            sendKeyCodePoint(settingsValues, Constants.CODE_SPACE);
        }
    }

    private boolean canInsertAutoSpace(final SettingsValues settingsValues) {
        return (settingsValues.mAltSpacesMode >= Settings.SPACES_MODE_SUGGESTIONS)
                && settingsValues.shouldInsertSpacesAutomatically()
                && settingsValues.mSpacingAndPunctuations.currentLanguageHasSpaces
                && !settingsValues.mInputAttributes.mIsUriField
                && !mConnection.textBeforeCursorLooksLikeURL();
    }

    private void insertOrSetPhantomSpace(final SettingsValues settingsValues) {
        if(canInsertAutoSpace(settingsValues)
                // If the next character is usually followed by space, it likely doesn't make sense
                // to put a space immediately (e.g. cursor at "example sentence|.")
                && !settingsValues.isUsuallyFollowedBySpace(mConnection.getCodePointAfterCursor())){

            // If a space already follows the cursor it should be removed then re-inserted, so that
            // the cursor is after the space.
            if(mConnection.spaceFollowsCursor()) mConnection.removeLeadingSpace();

            mSpaceState = SpaceState.ANTIPHANTOM;
            sendKeyCodePoint(settingsValues, Constants.CODE_SPACE);
        } else if(settingsValues.mAltSpacesMode != Settings.SPACES_MODE_NONE) {
            mSpaceState = SpaceState.PHANTOM;
        }
    }


    /**
     * Do the final processing after a batch input has ended. This commits the word to the editor.
     * @param settingsValues the current values of the settings.
     * @param suggestedWords suggestedWords to use.
     * @param distinct Whether this is a distinct word, or should update the last word
     */
    public void onUpdateTailBatchInputCompleted(final SettingsValues settingsValues,
            final SuggestedWords suggestedWords, final KeyboardSwitcher keyboardSwitcher,
            final boolean distinct) {
        final String batchInputText = suggestedWords.isEmpty() ? null : suggestedWords.getWord(0);
        // A decode that read nothing used to return here, and that skipped the split decision with
        // it. Nothing fitting these strokes as one word is the strongest evidence there is that they
        // are two, so this is exactly the case the split most wants to see. It is also common: the
        // beam search finds no lexicon word for a gesture with unrelated taps stuck on the end,
        // which is what a word followed by another word looks like.
        //
        // There is still nothing to write, so the write below is skipped instead.
        final boolean hasDecodedText = !TextUtils.isEmpty(batchInputText);
        if (!hasDecodedText && !isTapSwipeMode()) {
            return;
        }

        // Drop decode results that no longer belong to the word being composed. Decoding is async,
        // so a result can land after the user has already finalized the word (hitting space while
        // it was in flight) or after a new word has begun. Applying one then re-inserts a stale
        // word *after* the committed text - which is what corrupted the text that a following
        // double-space-to-period then operated on.
        //
        // This is the generation guard specified in TAPSWIPE_PLAN.md 5.5; it was designed but never
        // actually wired into the apply path.
        if (isTapSwipeMode()) {
            if (!mTapSwipeSession.isOpen()) {
                TapSwipeSplitDebug.note("skipped: session closed");
                if (DEBUG_TAPSWIPE) {
                    Log.d(TAG, "tapswipe TAIL dropped (session closed) text='" + batchInputText + "'");
                }
                return;
            }
            final Object in = tapSwipeInputFor(suggestedWords);
            if (in instanceof TapSwipeDecodeInput
                    && !mTapSwipeSession.isCurrent(((TapSwipeDecodeInput) in).generation)) {
                TapSwipeSplitDebug.note("skipped: stale generation");
                org.futo.inputmethod.latin.tapswipe.TypingTestEvents.decodeStale(batchInputText,
                        ((TapSwipeDecodeInput) in).generation, mTapSwipeSession.getGeneration());
                if (DEBUG_TAPSWIPE) {
                    Log.d(TAG, "tapswipe TAIL dropped (stale gen "
                            + ((TapSwipeDecodeInput) in).generation + " vs "
                            + mTapSwipeSession.getGeneration() + ") text='" + batchInputText + "'");
                }
                return;
            }
        }

        if (hasDecodedText) {
            rememberSuggestedWords(
                    mConnection.getExpectedSelectionStart(), batchInputText, suggestedWords);
        }

        // TapSwipe: only a *continuation* stroke (one extending a word this session has already
        // written) may skip finalizing the previous composing region and skip the auto-space.
        // The first stroke of a word must behave exactly like stock, or consecutive words would
        // run together with no separating space.
        // Read the session WITHOUT revalidating. This applies a decode that was already computed
        // from the session; it accumulates no new evidence, so the validate-on-read guard buys
        // nothing here and actively harms. The editor is transiently "not composing" at this
        // instant on the emulated-composing input connection (which implements the composing
        // region with real commitText calls, so mid-word edits churn the selection), and
        // validating would destroy a live session mid-word - exactly the "swipe b-to-u, tap t,
        // get by" bug.
        final boolean tapSwipeOn = isTapSwipeMode();
        final TapSwipeSession tapSwipeSession = tapSwipeOn ? mTapSwipeSession : null;
        final boolean tapSwipeContinuation =
                tapSwipeSession != null && tapSwipeSession.isOpen() && tapSwipeSession.getHasComposed();

        // How many strokes the decode being applied was computed from. Adding a stroke does not bump
        // the session generation, so a decode dispatched before the latest stroke still passes the
        // guard above and arrives describing fewer strokes than the session now holds.
        int decodeCoveredStrokes = -1;
        if (tapSwipeOn) {
            final Object decodedFrom = tapSwipeInputFor(suggestedWords);
            if (decodedFrom instanceof TapSwipeDecodeInput) {
                decodeCoveredStrokes = ((TapSwipeDecodeInput) decodedFrom).getSegmentCount();
            }
        }
        org.futo.inputmethod.latin.tapswipe.TypingTestEvents.decodeArrived(suggestedWords, decodeCoveredStrokes,
                mTapSwipeSession.getStrokes().size(), mTapSwipeSession.getGeneration());

        // Keep what this decode read, against the number of strokes it covered. Each boundary needs
        // the reading of the strokes in front of it, and this is where those readings come from.
        // Stored on the session so it dies with the word: held here, it outlived one word and split
        // the next one using the word before it.
        if (tapSwipeOn && hasDecodedText && mTapSwipeSession.isOpen() && decodeCoveredStrokes > 0) {
            mTapSwipeSession.noteReading(decodeCoveredStrokes, batchInputText);
        }

        // A pause inside one word let the auto space end it early. If the decoder, judging the two
        // stroke lists together, says they are one word, join them instead of writing this decode.
        if (tapSwipeOn && decodeCoversWholeWordForRejoin(decodeCoveredStrokes)
                && maybeApplyTapSwipeRejoin(settingsValues, batchInputText)) {
            keyboardSwitcher.requestUpdatingShiftState(getCurrentAutoCapsState(settingsValues));
            updateUiInputState();
            return;
        }

        // Decide the word boundary before writing anything. This is the only point that holds both
        // the strokes and a fresh candidate list, and it is past the generation guard above, which
        // matters more here than anywhere else: a split commits text, and committed text is not
        // something a later decode can replace.
        //
        // The candidate list must describe every stroke. A decode covering only part of the word
        // cannot contain a single-word reading of the whole, so its silence is not evidence that
        // none exists. Judging against a gesture-only list split `are` from `a` on every fast tap,
        // because no reading of `are` alone ends in `a`.
        final boolean decodeCoversWholeWord = tapSwipeOn
                && decodeCoveredStrokes == mTapSwipeSession.getStrokes().size();
        // The eager split below is retired (2026-11-13): the segmenter now decides once, when the
        // word ends. See commitTapSwipeSegments and docs/plans/AUTO_SPACING.md. Kept behind
        // EAGER_SPLIT until the new rule has proven itself on the phone.
        final boolean splitEligible = EAGER_SPLIT && tapSwipeOn && tapSwipeContinuation
                && decodeCoversWholeWord && isTapSwipeAutoSplitEnabled()
                && mWordComposer.isComposingWord();
        if (EAGER_SPLIT && tapSwipeOn && isTapSwipeAutoSplitEnabled() && !splitEligible) {
            // Say why, rather than leaving the previous word's decision standing and looking like
            // this one's. A stale line read as a decision that had been made and cost a diagnosis.
            TapSwipeSplitDebug.note("skipped:"
                    + (tapSwipeContinuation ? "" : " notContinuation")
                    + (decodeCoversWholeWord ? "" : " decodeCovered=" + decodeCoveredStrokes
                            + "/" + mTapSwipeSession.getStrokes().size())
                    + (mWordComposer.isComposingWord() ? "" : " notComposing"));
        }
        if (splitEligible) {
            final java.util.List<TapSwipeWordSplit.Option> options =
                    buildTapSwipeSplitOptions(suggestedWords);
            final TapSwipeWordSplit.Option chosen =
                    TapSwipeWordSplit.chooseSplit(options, mTapSwipeLexicon);

            // Recorded rather than only logged. The scenario runner's report is the only channel
            // available when logcat is not, and "expected two words" alone cannot be acted on.
            final StringBuilder decision = new StringBuilder();
            for (final TapSwipeWordSplit.Option option : options) {
                if (decision.length() > 0) decision.append("; ");
                decision.append("at=").append(option.at)
                        .append(" '").append(option.boundary.head).append("'+'")
                        .append(option.boundary.tail).append("'")
                        .append(option.boundary.tapRunLeads ? " tapsLead" : "")
                        .append(" gap=").append(option.boundary.gapMs)
                        .append(" fus=").append(option.boundary.fusions.size())
                        .append("->")
                        .append(TapSwipeWordSplit.decide(option.boundary, mTapSwipeLexicon));
            }
            if (options.isEmpty()) decision.append("no boundary");
            decision.append(" | chose ").append(chosen == null ? "none" : "at=" + chosen.at);
            TapSwipeSplitDebug.note(decision.toString());
            if (DEBUG_TAPSWIPE) Log.d(TAG, "tapswipe SPLIT " + decision);
            if (chosen != null) {
                if (performTapSwipeSplit(settingsValues, chosen.boundary.head,
                        chosen.at, keyboardSwitcher)) {
                    return;
                }
            }
        }

        // Nothing was decoded, so there is nothing to write. Reaching here at all is the point: the
        // split decision above needed to see this word, and only the write is skipped.
        if (!hasDecodedText) return;

        if (DEBUG_TAPSWIPE) {
            Log.d(TAG, "tapswipe TAIL applied text='" + batchInputText + "'"
                    + " continuation=" + tapSwipeContinuation
                    + " wasShiftedNoLock=" + mWordComposer.wasShiftedNoLock()
                    + " prevTypedWord='" + mWordComposer.getTypedWord() + "'");
        }
        applyTapSwipeCandidate(settingsValues, batchInputText,
                distinct && !tapSwipeContinuation, !tapSwipeContinuation);
        // Space state must be updated before calling updateShiftState
        // Arming PHANTOM means "the next input begins a new word", which is exactly wrong while a
        // TapSwipe word is still open - further strokes must keep extending it.
        if(settingsValues.mAltSpacesMode != Settings.SPACES_MODE_NONE && !tapSwipeContinuation) {
            mSpaceState = SpaceState.PHANTOM;
        }
        keyboardSwitcher.requestUpdatingShiftState(getCurrentAutoCapsState(settingsValues));

        updateUiInputState();
    }

    private void updateUiInputState() {
        final CharSequence textBeforeCursor = mConnection.getTextBeforeCursor(1, 0);
        mImeHelper.updateUiInputState(textBeforeCursor != null
                && textBeforeCursor.length() == 0);
    }

    /**
     * Commit the typed string to the editor.
     *
     * This is typically called when we should commit the currently composing word without applying
     * auto-correction to it. Typically, we come here upon pressing a separator when the keyboard
     * is configured to not do auto-correction at all (because of the settings or the properties of
     * the editor). In this case, `separatorString' is set to the separator that was pressed.
     * We also come here in a variety of cases with external user action. For example, when the
     * cursor is moved while there is a composition, or when the keyboard is closed, or when the
     * user presses the Send button for an SMS, we don't auto-correct as that would be unexpected.
     * In this case, `separatorString' is set to NOT_A_SEPARATOR.
     *
     * @param settingsValues the current values of the settings.
     * @param separatorString the separator that's causing the commit, or NOT_A_SEPARATOR if none.
     */
    public void commitTyped(final SettingsValues settingsValues, final String separatorString) {
        if (!mWordComposer.isComposingWord()) return;
        final String typedWord = mWordComposer.getTypedWord();
        if (typedWord.length() > 0) {
            final boolean isBatchMode = mWordComposer.isBatchMode();
            commitChosenWord(settingsValues, typedWord,
                    LastComposedWord.COMMIT_TYPE_USER_TYPED_WORD, separatorString, -1);
            StatsUtils.onWordCommitUserTyped(typedWord, isBatchMode);
        }
    }

    /**
     * Commit the current auto-correction.
     *
     * This will commit the best guess of the keyboard regarding what the user meant by typing
     * the currently composing word. The IME computes suggestions and assigns a confidence score
     * to each of them; when it's confident enough in one suggestion, it replaces the typed string
     * by this suggestion at commit time. When it's not confident enough, or when it has no
     * suggestions, or when the settings or environment does not allow for auto-correction, then
     * this method just commits the typed string.
     * Note that if suggestions are currently being computed in the background, this method will
     * block until the computation returns. This is necessary for consistency (it would be very
     * strange if pressing space would commit a different word depending on how fast you press).
     *
     * @param settingsValues the current value of the settings.
     * @param separator the separator that's causing the commit to happen.
     */
    private boolean commitCurrentAutoCorrection(final SettingsValues settingsValues,
            final String separator) {
        // Complete any pending suggestions query first
        if(!ensureSuggestionStripCompleted(settingsValues, separator)) {
            mConnection.finishComposingText();
            mWordComposer.reset(true);
            return false;
        }

        final SuggestedWordInfo autoCorrectionOrNull = mWordComposer.getAutoCorrectionOrNull();
        final String typedWord = mWordComposer.getTypedWord();
        final String stringToCommit = (autoCorrectionOrNull != null)
                ? autoCorrectionOrNull.mWord : typedWord;
        if (stringToCommit != null) {
            if (TextUtils.isEmpty(typedWord)) {
                throw new RuntimeException("We have an auto-correction but the typed word "
                        + "is empty? Impossible! I must commit suicide.");
            }
            final boolean isBatchMode = mWordComposer.isBatchMode();
            commitChosenWord(settingsValues, stringToCommit,
                    LastComposedWord.COMMIT_TYPE_DECIDED_WORD, separator, 0);
            if (!typedWord.equals(stringToCommit)) {
                // This will make the correction flash for a short while as a visual clue
                // to the user that auto-correction happened. It has no other effect; in particular
                // note that this won't affect the text inside the text field AT ALL: it only makes
                // the segment of text starting at the supplied index and running for the length
                // of the auto-correction flash. At this moment, the "typedWord" argument is
                // ignored by TextView.
                mConnection.commitCorrection(new CorrectionInfo(
                        mConnection.getExpectedSelectionEnd() - stringToCommit.length(),
                        "", stringToCommit));
                String prevWordsContext = (autoCorrectionOrNull != null)
                        ? autoCorrectionOrNull.mPrevWordsContext
                        : "";
                StatsUtils.onAutoCorrection(typedWord, stringToCommit, isBatchMode,
                        mDictionaryFacilitator, prevWordsContext);
                StatsUtils.onWordCommitAutoCorrect(stringToCommit, isBatchMode);
            } else {
                StatsUtils.onWordCommitUserTyped(stringToCommit, isBatchMode);
            }
        }
        return true;
    }

    /**
     * Commits the chosen word to the text field and saves it for later retrieval.
     *
     * @param settingsValues the current values of the settings.
     * @param chosenWord the word we want to commit.
     * @param commitType the type of the commit, as one of LastComposedWord.COMMIT_TYPE_*
     * @param separatorString the separator that's causing the commit, or NOT_A_SEPARATOR if none.
     */
    private void commitChosenWord(final SettingsValues settingsValues, final String chosenWord,
            final int commitType, final String separatorString, final int importance) {
        long startTimeMillis = 0;
        if (DebugFlags.DEBUG_ENABLED) {
            startTimeMillis = System.currentTimeMillis();
            Log.d(TAG, "commitChosenWord() : [" + chosenWord + "]");
        }
        // Typing speed counts committed text here rather than keystrokes: every word reaches this
        // point whether it was tapped, swiped, autocorrected or picked, so a swiped word counts for
        // its whole length instead of the single gesture that produced it.
        org.futo.inputmethod.latin.tapswipe.TypingTestEvents.commit(chosenWord, commitType, separatorString);
        learnStockGeometry(settingsValues, chosenWord);
        WpmTracker.onCharsProduced(
                chosenWord.length() + (separatorString != null ? separatorString.length() : 0));
        refreshSpacebarSpeed();

        final SuggestedWords suggestedWords = mSuggestedWords;
        // TODO: Locale should be determined based on context and the text given.
        final Locale locale = getDictionaryFacilitatorLocale();
        final CharSequence chosenWordWithSuggestions = chosenWord;
        // b/21926256
        //      SuggestionSpanUtils.getTextWithSuggestionSpan(mLatinIME, chosenWord,
        //                suggestedWords, locale);
        if (DebugFlags.DEBUG_ENABLED) {
            long runTimeMillis = System.currentTimeMillis() - startTimeMillis;
            Log.d(TAG, "commitChosenWord() : " + runTimeMillis + " ms to run "
                    + "SuggestionSpanUtils.getTextWithSuggestionSpan()");
            startTimeMillis = System.currentTimeMillis();
        }
        // When we are composing word, get n-gram context from the 2nd previous word because the
        // 1st previous word is the word to be committed. Otherwise get n-gram context from the 1st
        // previous word.
        final NgramContext ngramContext = mConnection.getNgramContextFromNthPreviousWord(
                settingsValues.mSpacingAndPunctuations, mWordComposer.isComposingWord() ? 2 : 1);
        if (DebugFlags.DEBUG_ENABLED) {
            long runTimeMillis = System.currentTimeMillis() - startTimeMillis;
            Log.d(TAG, "commitChosenWord() : " + runTimeMillis + " ms to run "
                    + "Connection.getNgramContextFromNthPreviousWord()");
            Log.d(TAG, "commitChosenWord() : NgramContext = " + ngramContext);
            startTimeMillis = System.currentTimeMillis();
        }
        mConnection.commitText(chosenWordWithSuggestions, 1);
        if (DebugFlags.DEBUG_ENABLED) {
            long runTimeMillis = System.currentTimeMillis() - startTimeMillis;
            Log.d(TAG, "commitChosenWord() : " + runTimeMillis + " ms to run "
                    + "Connection.commitText");
            startTimeMillis = System.currentTimeMillis();
        }
        // Add the word to the user history dictionary
        mDictionaryFacilitator.onWordCommitted(chosenWord);
        if (performAdditionToUserHistoryDictionary(settingsValues, chosenWord, ngramContext, importance)) {
            noteFreshWord(chosenWord, ngramContext);
        }
        if (DebugFlags.DEBUG_ENABLED) {
            long runTimeMillis = System.currentTimeMillis() - startTimeMillis;
            Log.d(TAG, "commitChosenWord() : " + runTimeMillis + " ms to run "
                    + "performAdditionToUserHistoryDictionary()");
            startTimeMillis = System.currentTimeMillis();
        }
        // TODO: figure out here if this is an auto-correct or if the best word is actually
        // what user typed. Note: currently this is done much later in
        // LastComposedWord#didCommitTypedWord by string equality of the remembered
        // strings.
        mLastComposedWord = mWordComposer.commitWord(commitType,
                chosenWordWithSuggestions, separatorString, ngramContext);
        if (DebugFlags.DEBUG_ENABLED) {
            long runTimeMillis = System.currentTimeMillis() - startTimeMillis;
            Log.d(TAG, "commitChosenWord() : " + runTimeMillis + " ms to run "
                    + "WordComposer.commitWord()");
            startTimeMillis = System.currentTimeMillis();
        }
    }

    /**
     * Retry resetting caches in the rich input connection.
     *
     * When the editor can't be accessed we can't reset the caches, so we schedule a retry.
     * This method handles the retry, and re-schedules a new retry if we still can't access.
     * We only retry up to 5 times before giving up.
     *
     * @param tryResumeSuggestions Whether we should resume suggestions or not.
     * @param remainingTries How many times we may try again before giving up.
     * @return whether true if the caches were successfully reset, false otherwise.
     */
    public boolean retryResetCachesAndReturnSuccess(final boolean tryResumeSuggestions,
            final int remainingTries) {
        final boolean shouldFinishComposition = mConnection.hasSelection()
                || !mConnection.isCursorPositionKnown();
        if (!mConnection.resetCachesUponCursorMoveAndReturnSuccess(
                mConnection.getExpectedSelectionStart(), mConnection.getExpectedSelectionEnd(),
                shouldFinishComposition)) {
            if (0 < remainingTries) {
                // TODO
                //handler.postResetCaches(tryResumeSuggestions, remainingTries - 1);
                return false;
            }
            // If remainingTries is 0, we should stop waiting for new tries, however we'll still
            // return true as we need to perform other tasks (for example, loading the keyboard).
        }
        mConnection.tryFixLyingCursorPosition();
        if (tryResumeSuggestions) {
            // TODO
            //handler.postResumeSuggestions(true /* shouldDelay */);
        }
        return true;
    }

    /**
     * The TapSwipe decode input each suggestion request was built from, by sequence number.
     *
     * The word composer holds only the newest request's input. A result applied after a newer
     * request has started was read against that newer input: its generation and its stroke count
     * were the wrong ones. That let a stale result pass the generation guard, and filed readings
     * under the wrong stroke count. Found 2026-11-11 while tracing the "then" report.
     *
     * Seam: evidence is the input a request was built from; the derived result is its decode. The
     * invariant is that a result is judged against its own input. The window is from a request's
     * start to its apply, during which a newer request replaces the composer's input. This map
     * covers that window. Requests are built on a background thread and applied on the main thread.
     */
    private final java.util.concurrent.ConcurrentHashMap<Integer, TapSwipeDecodeInput>
            mTapSwipeInputBySeq = new java.util.concurrent.ConcurrentHashMap<>();

    private void rememberTapSwipeInput(final int sequenceNumber, final TapSwipeDecodeInput input) {
        if (input == null) return;
        mTapSwipeInputBySeq.put(sequenceNumber, input);
        // Keep only recent requests. Results arrive within a few hundred milliseconds.
        if (mTapSwipeInputBySeq.size() > 64) {
            for (Integer seq : mTapSwipeInputBySeq.keySet()) {
                if (seq < sequenceNumber - 64) mTapSwipeInputBySeq.remove(seq);
            }
        }
    }

    /** The input a result was decoded from, or the composer's newest input if it is unknown. */
    private Object tapSwipeInputFor(final SuggestedWords suggestedWords) {
        final TapSwipeDecodeInput own = mTapSwipeInputBySeq.get(suggestedWords.mSequenceNumber);
        return own != null ? own : mWordComposer.getTapSwipeInput();
    }

    public void getSuggestedWords(final SettingsValues settingsValues,
            final Keyboard keyboard, final int keyboardShiftMode, final int inputStyle,
            final int sequenceNumber, final OnGetSuggestedWordsCallback callback) {
        mWordComposer.adviseCapitalizedModeBeforeFetchingSuggestions(
                getActualCapsMode(settingsValues, keyboardShiftMode));
        final TapSwipeDecodeInput tapSwipeInput = buildTapSwipeDecodeInput(inputStyle);
        mWordComposer.setTapSwipeInput(tapSwipeInput);
        rememberTapSwipeInput(sequenceNumber, tapSwipeInput);
        org.futo.inputmethod.latin.tapswipe.TypingTestEvents.decodeRequest(inputStyle, sequenceNumber,
                tapSwipeInput == null ? -1 : tapSwipeInput.getSegmentCount(),
                tapSwipeInput == null ? -1 : tapSwipeInput.generation);
        mSuggest.getSuggestedWords(mWordComposer,
                getNgramContextFromNthPreviousWordForSuggestion(
                        settingsValues.mSpacingAndPunctuations,
                        // Get the word on which we should search the bigrams. If we are composing
                        // a word, it's whatever is *before* the half-committed word in the buffer,
                        // hence 2; if we aren't, we should just skip whitespace if any, so 1.
                        mWordComposer.isComposingWord() ? 2 : 1),
                keyboard,
                new SettingsValuesForSuggestion(
                    settingsValues.mBlockPotentiallyOffensive,
                    settingsValues.mTransformerPredictionEnabled
                ),
                settingsValues.mAutoCorrectionEnabledPerUserSettings,
                inputStyle, sequenceNumber, callback);
    }

    /**
     * Used as an injection point for each call of
     * {@link RichInputConnection#setComposingText(CharSequence, int)}.
     *
     * @param newComposingText the composing text to be set
     * @param newCursorPosition the new cursor position
     */
    private void setComposingTextInternal(final CharSequence newComposingText,
            final int newCursorPosition) {
        mConnection.setComposingText(newComposingText, newCursorPosition);
        // TapSwipe: remember where this write left the cursor, so a late report of it is not read
        // as the user moving the cursor. See TapSwipeOwnSelections.
        if (isTapSwipeMode()) {
            mTapSwipeOwnSelections.note(mConnection.getExpectedSelectionStart(),
                    android.os.SystemClock.uptimeMillis());
        }
    }

    private final org.futo.inputmethod.latin.tapswipe.TapSwipeOwnSelections mTapSwipeOwnSelections =
            new org.futo.inputmethod.latin.tapswipe.TapSwipeOwnSelections();

    /**
     * A selection report that names one of this keyboard's own earlier cursor positions, arriving
     * after a later write moved the expectation on. Only while a TapSwipe word is open and still
     * composing, and only for a plain cursor (no selection).
     */
    private boolean isStaleTapSwipeSelectionUpdate(final int newSelStart, final int newSelEnd) {
        if (!isTapSwipeMode() || !mTapSwipeSession.isOpen() || !mWordComposer.isComposingWord()) {
            return false;
        }
        if (newSelStart != newSelEnd) return false;
        return mTapSwipeOwnSelections.consumeIfStale(newSelStart,
                mConnection.getExpectedSelectionStart(), android.os.SystemClock.uptimeMillis());
    }

    /**
     * Which direction the selection should be expanded/contracted in via cursorLeft/Right methods
     * If true, the right side of the selection (the end) is fixed and the left side (start) gets
     * moved around, and vice versa.
     */
    private boolean isRightSidePointer = true;

    /**
     * Shifts the cursor/selection based on isRightSidePointer and the parameters
     * @param steps How many characters to step over, or the direction if stepOverWords
     * @param stepOverWords Whether to ignore the magnitude of steps and step over full words
     * @param select Whether or not to start/continue selection
     */
    private void cursorStep(int steps, boolean stepOverWords, boolean select) {
        if(stepOverWords) {
            steps = mConnection.getWordBoundarySteps(steps, isRightSidePointer);
        } else {
            steps = mConnection.getUnicodeSteps(steps, isRightSidePointer);
        }

        int cursor = isRightSidePointer ? mConnection.getExpectedSelectionStart() : mConnection.getExpectedSelectionEnd();
        final int initialStart = mConnection.getExpectedSelectionStart();
        final int initialEnd = mConnection.getExpectedSelectionEnd();
        int start = initialStart, end = initialEnd;
        if(isRightSidePointer) {
            start += steps;
            cursor += steps;
        } else {
            end += steps;
            cursor += steps;
        }

        if (!select) {
            start = cursor;
            end = cursor;
        }

        start = Math.max(0, start);
        end = Math.max(0, end);

        if(start != initialStart || end != initialEnd) {
            mIme.cursorStepped(steps, stepOverWords);
        }

        mConnection.setSelection(start, end);
    }

    /**
     * Disables recapitalization
     */
    public void disableRecapitalization() {
        mRecapitalizeStatus.disable();
    }


    private void cursorLeftInternal(int steps, boolean stepOverWords, boolean select) {
        resetInput();

        if(!mConnection.hasSelection()) isRightSidePointer = true;

        cursorStep(-steps, stepOverWords, select);
    }

    private void cursorRightInternal(int steps, boolean stepOverWords, boolean select) {
        resetInput();

        if(!mConnection.hasSelection()) isRightSidePointer = false;

        cursorStep(steps, stepOverWords, select);
    }


    /**
     * Shifts the cursor left by a number of characters
     * @param steps How many characters to step over, or the direction if stepOverWords
     * @param stepOverWords Whether to ignore the magnitude of steps and step over full words
     * @param select Whether or not to start/continue selection
     */
    public void cursorLeft(int steps, boolean stepOverWords, boolean select) {
        final SettingsValues settingsValues = Settings.getInstance().getCurrent();
        steps = Math.abs(steps);
        if(!mConnection.hasCursorPosition() || settingsValues.mInputAttributes.mIsCodeField) {
            mConnection.finishComposingText();
            int meta = 0;
            if(stepOverWords) meta = meta | KeyEvent.META_CTRL_ON;
            if(select) meta = meta | KeyEvent.META_SHIFT_ON;

            mConnection.beginBatchEdit();
            for(int i=0; i<steps; i++)
                sendDownUpKeyEvent(KeyEvent.KEYCODE_DPAD_LEFT, meta);
            mConnection.endBatchEdit();
        } else {
            if(settingsValues.mIsRTL) {
                cursorRightInternal(steps, stepOverWords, select);
            } else {
                cursorLeftInternal(steps, stepOverWords, select);
            }
        }
    }

    /**
     * Shifts the cursor right by a number of characters
     * @param steps How many characters to step over, or the direction if stepOverWords
     * @param stepOverWords Whether to ignore the magnitude of steps and step over full words
     * @param select Whether or not to start/continue selection
     */
    public void cursorRight(int steps, boolean stepOverWords, boolean select) {
        final SettingsValues settingsValues = Settings.getInstance().getCurrent();
        steps = Math.abs(steps);
        if(!mConnection.hasCursorPosition() || settingsValues.mInputAttributes.mIsCodeField) {
            mConnection.finishComposingText();
            int meta = 0;
            if(stepOverWords) meta = meta | KeyEvent.META_CTRL_ON;
            if(select) meta = meta | KeyEvent.META_SHIFT_ON;

            mConnection.beginBatchEdit();
            for(int i=0; i<steps; i++)
                sendDownUpKeyEvent(KeyEvent.KEYCODE_DPAD_RIGHT, meta);
            mConnection.endBatchEdit();
        } else {
            if(settingsValues.mIsRTL) {
                cursorLeftInternal(steps, stepOverWords, select);
            } else {
                cursorRightInternal(steps, stepOverWords, select);
            }
        }
    }
}
