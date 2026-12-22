# TODO

Read this when a session starts. Update it when you start, finish, or
drop a task. Date each Done entry.

## Now

Asked 2026-12-21, in this order:

1. **Suggestion strip revamp: a word history.** Confirmed by the user 2026-12-21. Design, mockup and
   order of work: `docs/strip/`. Step 1 (strip, roller, tap) is built, off by default: **Word history
   strip** in the TapSwipe settings. The word menu (step 3) and a first "Show me how" are built too.
   Next: the user tries the menu, then step 2 (one Peck choice in the old strip, remove the pin setting).
   Open: check the size of one vote (1 point of score) against the recordings; does the settings
   export hold the votes (`tapswipe_word_votes`)?
   - A setting replaces the FUTO strip with the new one. The strip is taller.
   - It shows the words typed. The newest is at the far right; committed words move left.
   - Each word is a roller of up to three readings; swipes turn it and loop.
   - The Peck reading is one of the variants, with the crosshair, on the far-right word. When the
     taps read as several words, picking it replaces all of them, in the text and in the strip.
     Test how this looks.
   - Holding a word opens a small menu: its score, upvote, downvote, delete, and a "?" that shows
     how to type the word with taps and swipes, both thumbs. Redesign the menu; Nintype's dots for
     learning levels are not intuitive. Explore ideas.
2. **One Peck choice, not two** (part of 1). Keep the full run of taps, drop the short one (the last
   tapped word). Replaces the 2026-12-12 decision to offer both; log it. Also remove **Pin Peck mode
   to the toolbar**: the tutorial teaches the flick down on the space bar.
3. **Tutorial and setup.**
   - Tutorial: teaches taps and swipes in one word, spaceless typing, backspace, Shift, Peck mode and
     the strip. Shown on first use, and reachable from TapSwipe settings. Write the strip lesson
     after 1 is done. Reuse the "?" demo of how to type a word.
   - Setup button: applies the user's recommended settings in one tap. Show what will change before
     it applies, and offer an undo.
   - Needs from the user: the list of recommended settings. The settings export can give a first
     draft; it is private, so copy only setting names and values the user approves.

Open question: should a space keep tapped letters that read as no word ("b", then space)? Now they
are dropped as stray taps. Decide with the strip design.
Release v0.10.0 waits for the three items above (user, 2026-12-21). Add them to the notes.

- **Spaceless typing (2026-12-07).** Live typing tests (5 lists) analyzed;
  first-try benchmark `tools/typing-sim/lab_all.sh` (574 words): 523 ->
  526. Fixed: lone tap read as a neighbour word ("a" for s), long-press
  digits spacing, quote spacing, apostrophe ("I'm", "plant's"), double
  letters across two swipes, pause before a word edge as soft evidence,
  long press timing and its stuck dot, backspace after a commit reopens
  the words. Emulator: snapshot start (`sim.py emulator ready`).
  Open: "apples" (decoder never offers it for the user's strokes),
  two-thumb letter order ("three"/"there", "mistake"), informal words
  the decoder lacks ("nope", "ok", "hmm": learn via Peck). Waiting on
  the user's next round of typing tests.
- **Spaceless accuracy and speed (2026-12-10).** Benchmark 8 recordings,
  988 words: 899 -> 905. Decode 189 -> 105 ms per group (beam widths,
  pause cut; see docs/decisions.md 2026-12-10). Waiting on the user's
  feel test of the faster build. Next speed idea: show a reading from
  the main decode first, then add the extra decodes (about 70 ms per
  group shown). Open: butter/bitter, quiet/quite, hand/Hans; 21 of 35
  two-finger misreads lack the wanted word among the candidates.
- Phone test of the personal bonus: "because" and "another" in real use.
- Possible: forget or edit a learned word from the "Learned from your
  typing" screen. Needs to go through the running keyboard.
- Phone use of the current dev APK with spaceless typing: two-thumb words
  ("its", "should", "different"), the Peck key for words the dictionary
  lacks, backspace taking back a stroke, the suggestion strip, and
  capitalization. Report what feels off. The next typing test gives
  numbers.

## Next


- Phone test of spaceless learning: turn on adaptive geometry, type for a
  few days, check the key shifts on the geometry page and that accuracy
  holds. Then tune the pair weight (3) and `SPACELESS_MARGIN` (3) on the
  phone's history; the lab cannot (its history is simulated).

- Lab noise: recording 8 scores vary by about 2 words between installs
  of the same build (24, 25 and 26 error marks on 2026-12-19; the
  trailing "b" in 10.1 comes and goes). Within one install a rerun
  repeats exactly. Compare totals across installs with that in mind;
  find the cause (decoder state after install?).
- Tuned weights come from one typist's recordings. Validate on another
  typist's data before calling them general.

- Spaceless: a swipe that starts squarely on a key could count for more
  than one starting on a neighbour ("six of you" for "six if you",
  2026-12-19 text-chat test). Try a graded start check in the lab.

- **Test: slow taps start Peck automatically** (asked 2026-12-12). Measure
  on the 8 recordings whether the gaps between taps inside a spelled-out
  word separate from those inside normally typed words. Earlier pause
  rules failed on 1.3 to 1.6 s pauses between words, so look only at
  gaps inside a tap run. Offline first; no keyboard change until it
  separates cleanly.

Ordered by what the user is likely to hit most.

- **Single swipes of short words** are the user's weakest case (75 to
  77% first try in earlier tests). Ranking errors (`Wang`, `van`, `can`)
  come from the right thumb landing low. Two candidate fixes, both
  measured in replay, neither built:
  - Session offset layer (waiting on the user): a correction from the
    last 60 taps. `docs/plans/TYPING_SIMULATOR.md`, "Calibrated offsets".
  - Calibration offsets: held-out check scored 77 against 80, so not
    shown to help yet. Rerun with adaptive geometry off.
- **`LAST_STROKE_FLIP`**: the final tap of a swipe-then-tap word can turn
  a right decode into a wrong one. Needs a design,
  `docs/plans/TYPING_SIMULATOR.md`, Results.
- **New swipe language model** `chosen_planarian`: blocked until FUTO
  ships a swipe library with its scoring weights. `docs/decisions.md`,
  2026-11-12, "Merge FUTO upstream".

Smaller and housekeeping:

- Simulator: adaptive geometry learning (on in the user's settings) keeps
  learning through a run, so later cases drift ("Paris" and "cat"
  passed alone and failed late in a full run). Reset the touch model
  between cases, or run with learning off.

- Possible: wire n-gram probability through the `Dictionary` base class
  as one more input for the spaceless scorer (the context model already
  scores pairs). Reworded from "a second opinion for the segmenter".
- `CLAUDE.md` is over 190 lines; the shared rule says under 100. Propose
  cuts to the user before editing.
- Delete `MIGRATION.md` and `tapswipe-claude-v2.zip` from the main
  checkout if the user agrees. Leftovers from 2026-08-18.
- Install `git-lfs` on the server, so a fresh clone gets the swipe
  models and `java/assets/futo-swipe` stops showing as modified.
- Emulator leaks host memory per app start; worked around in
  `simlib/emulator.py`. A newer emulator build may fix it.

## Done

- 2026-12-22: Show me how: arrows, the way back beside the way there, and a practice step.
- 2026-12-22: Show me how: short swipes of one thumb join into one.
- 2026-12-22: Show me how: both thumbs may swipe at once; two strokes for a whole word are preferred.
- 2026-12-22: Show me how: more swipes, thumbs may cross the middle and tap during a swipe. Menu has a ✕.
- 2026-12-22: Strip: an earlier word can be swapped without a tap on it first, also in Compose apps.
- 2026-12-22: Word menu on a hold: Strength, Less, More, Reset, Never suggest, first "Show me how".
- 2026-12-22: Strip: a word no longer sticks off its row after a quick swipe; the Peck reading goes when
  the word is finished.
- 2026-12-22: Word history strip, step 1: setting, history, roller, tap to move the cursor. 22 emulator
  cases (`spaceless_cases.py --strip`), 11 unit tests.
- 2026-12-22: Spaceless typing obeys the blocked-words list and the offensive-words settings.

- 2026-12-21: Release notes for v0.10.0 cut to a short changelog; bugs v0.9.0 never had removed.

- 2026-12-21: One or two tapped letters that read as no word get a Peck choice at once ("b", "hm").

- 2026-12-21: Second outside review, 12 findings fixed: learning of the open words, Shift on Peck
  choices, a late reading cancelling Shift, the second strip tap, a dead backspace, typed text in the
  system log. See docs/decisions.md.

- 2026-12-21: Long Peck choice holds the whole run of taps again ("chorizo", not "izo"). A run of
  taps at the end of the stretch keeps its words open, up to 32 taps.

- 2026-12-21. Spaceless caps lock types all capitals (element 4 was
  read as one capital); capitals go to the language model in lower case.
  Shift and caps lock cases in `spaceless_cases.py` (18 pass).
- 2026-12-19. Spaceless learning: 65535 pair count fixed; a stretch's
  words learned when it ends; deleted spaceless words give back their
  use; pair bonus (3); key positions learned from spaceless strokes and
  used by the scorer (docs/learning-plan.md).
- 2026-12-19. Red-team review fixes: lab receivers shell-only, typed-text
  logs off by default, recorder marker own-package only, stale/slow strip
  picks, group numbers after a freeze, strip flag race, groups wait for
  the decoder, decoder context under the lock, English only, deferred
  learning of reopenable words, reopen dropped on cursor moves.
  `spaceless_cases.py` emulator cases (12 pass). Benchmark 959.
- 2026-12-19. Spaceless: a tapped s or ' s after a word ends that word
  ("cats", "John's"); backspace on a swiped word ending in s first takes
  off just the s. Benchmark unchanged (959 of 1045).
- 2026-12-19. Text-chat typing test added to `lab_all.sh` (9 recordings,
  baseline 959 of 1045); lab warm-up run against a cold decoder.
- 2026-12-19. Speed: one context per run, two for one-group runs. Decoder
  calls per stroke group 9.0 -> 6.5 at the same accuracy (908-909 of
  988). Lab settings no longer leak from one run into the next.
- 2026-12-19. Finished words stay put (stickiness), word-end check back
  on, word window 2, Shift capitals mid-sentence. Live replay test
  (`stream_lab.py --live`, `word_fates.py`, `late_changes.py`); lab_all
  now runs live. Benchmark 904 -> 910 of 988; visible late changes
  59 -> 31.
- 2026-12-12. Closed compounds ("anything", "anymore", "into") score
  higher when the strokes also read as their two halves; a two-tier list
  in TapSwipeCompounds.kt. Benchmark 904 of 988.
- 2026-12-12. Join choice in the strip: when the last two words also
  read as one word ("any more" / "anymore"), the strip offers it and a
  pick replaces both. Pauses alone cannot tell these apart.
- 2026-12-12. Quick continuations stay one word ("anymore"): the pause
  before a tap is measured from its touch-down (it included the tap's
  hold), the pause curve is refitted to the recordings, and a quick gap
  weighs 3 against an edge. Benchmark 904 of 988 (905 before).
- 2026-12-12. Peck without the Peck key: the strip's left slot offers
  the taps at the end of the stretch, exactly as typed, marked with the
  crosshair (a lone "b" the search dropped as a stray now shows there).
  A flick down on the space bar toggles Peck for the next word.
- 2026-12-12. "Learned from your typing" moved to TapSwipe settings,
  Tools.
- 2026-12-10. Spaceless typing is the only automatic spacing. Removed
  word split, short-swipe split, space after a pause, rejoin, the
  segmenter and their settings, tests and simulator scripts. Spaceless
  is on by default and works only while the input model is on; its
  toggle and window sit on the main TapSwipe page. Dropped with it: the
  split check's tapped-word score bug (found 2026-11-29). Old notes in
  `docs/history/AUTO_SPACING.md` and `docs/history/WORD_SPLIT.md`.
- 2026-11-29. Stream test (TapSwipe settings, Tools): types nothing,
  records touches, shows a fading trail. Reader:
  `tools/typing-sim/stream_read.py`.
- 2026-11-16. "Learned from your typing" screen (Personal dictionary):
  words and word pairs by use, search, and a flow of the words typed
  before and after each word. Read-only for now.

- 2026-11-15. A word deleted or swapped before the next word gives back
  one use (word and pair), on every delete path. Spaces and punctuation
  keep it fresh. Reopen and chip pick no longer wipe a word's history.

- 2026-11-14. Personal history bonus: words you type often win close
  calls and beat splits you never type ("because", "another"). Tapped
  split pieces pay for sloppy taps. Chip picks teach the history.

- 2026-11-14. Two-thumb gestures: a finger that does not move is a tap
  with its letter; no split inside one gesture ("its" no longer gives
  "it as"). The auto space waits for the decode of every stroke.

- 2026-11-14. Correction chips: after a word commits, its next two
  readings go first in the strip (center and left), and a prediction
  stays on the right. One tap swaps the word.
- 2026-11-14. Short-swipe split off by default (all 10 splits in the
  user's common-100 test were wrong). Setting "Split short swipes too
  (experimental)" turns it on.

- 2026-11-14. Short swipes at either end of a burst can be words of their
  own ("my friend", "to go"): 13 of 14 on the new short-swipe list.
  Turned off by default the same day, see above.

- 2026-11-14. Fixed: the alternative chip could become the next swiped
  word ("but I was" gave "but I but"). Typing test waits for a final
  period. Publishing prep: README updated, development notes untracked.

- 2026-11-14. Peck mode pins to the left of voice input, crosshair icon.
  Auto spacing icon and a plain explanation. Calibration typing test
  removed; "Delete all recordings" button on the typing test screen.

- 2026-11-14. Rechecked: the swipe/space race is gone (0, 20, 50 ms, 9 of
  9). Two thumbs overlapping is not worse: 117/133 (88%) against one at a
  time 107/119 (90%) over four recordings.

- 2026-11-14. Alternative chip: after a split, a close one-word call, or
  a rejoin, the other reading is first in the suggestion strip; one tap
  swaps it. Fixed a race: swipe + quick tap could commit only the tapped
  letter ("are" + "a" gave "a").

- 2026-11-14. Rejoin: a word started soon after an auto space joins the
  word before when the decoder reads them as one (`cele~bration`). 9 of
  12 on the rejoin list, no false joins in the real-text runs.

- 2026-11-14. Fixed: stroke undo after a commit gave the same word back
  (`cats` stayed `cats`). The reopened composer was not in batch mode, so
  the re-decode listed the old text first. Simulator setup now clears the
  emulator's history dictionary, so runs repeat.

- 2026-11-14. TODO cleaned: removed items finished or made moot by the
  segmenter (eager split bugs, `Ivar`, capitalizing a split `i`, tapped
  words after an auto space, the 90-of-100 test, the 2026-11-11 phone
  checks).

- 2026-11-13. Fixed: a mid-word acronym reading made the rest of the word
  upper case. Capitalization audit, 13 edge cases.

- 2026-11-13. Split words keep their case ("If not"). Typing test scores
  end punctuation, and capitals in real-text lists.

- 2026-11-13. Backspace after a space removes the space first, then the
  word. Typing test field stays three lines high.

- 2026-11-13. Edge cases: one space after an auto space makes a period;
  apostrophe and Enter take the auto space back. Three real-text typing
  tests (`text-chat`, `text-email`, `text-story`). Simulator:
  `edge_check.py`, `text_check.py`.

- 2026-11-13. Modes with auto space: tapped short words get the auto
  space, peck after pause + 100 ms, swipe ends peck, tap-only mode turns
  auto space off (no Master Mode needed), Peck mode toolbar action with a
  pin button, peck threshold 350 ms. `modes_check.py` 8/8.

- 2026-11-13. Phone test feedback: backspace holds the auto space timer,
  250 ms default, countdown bar at the top of the keyboard, stricter
  split floor (4). "crap" was the offensive word filter (setting).

- 2026-11-13. Auto spacing: word segmenter (decides at word end, scores
  every reading with the decoder and context model) and the space after
  a pause, with a countdown bar. Simulator: emulator memory guard, warm
  sessions, event waits (split test 15 min to 4 min). Results in
  `docs/plans/AUTO_SPACING.md`, "Built".

- 2026-11-12. Merged FUTO upstream `7d61ab413` into `dev`. Kept the old
  swipe language model, because the swipe library has no weights for the
  new one. Kept our apostrophe work. Added `apostrophe_check.py`.

- 2026-11-12. TapSwipe settings in sections. Auto spacing moved to a
  work-in-progress sub-menu. Exact tap positions removed (always on).
  Learned key geometry now learns with the input model off. Checked on
  the emulator: 23 of 25 swiped words gave samples, stock mode.

- 2026-11-12. "I'm" no longer reads "in": deliberate apostrophe visits
  decode without the language model and penalize non-apostrophe words.
  Context keeps contractions whole. Fixed a keyboard crash
  (ConcurrentModificationException on live gesture segments).
- 2026-11-12. Timing re-rank: letter times from the swipe path; search
  pruned (long two-thumb words no longer lag).
- 2026-11-11. Soft time order across the two thumbs
  (`TapSwipeTimingOrder`): two-thumb "form" no longer reads "from". The
  language model no longer sees the word being typed as context.
- 2026-11-11. Fixed, from the user's second typing test: a second-finger
  tap now joins its own decoder stream ("then" no longer reads "the").
  Results are judged against their own decode input, not the newest.
  The decode thread no longer validates the session. The stroke list is
  locked. Added `sim.py analyze` for per-word typing test reports.
- 2026-11-11. Typing simulator built and working: recorder, typing
  test screen, emulator `tapswipe-sim`, touch player, host with
  scoring, report, `stats`, `compare`, `replay-recording`.
- 2026-11-11. Fixed: a late selection report of the keyboard's own
  write dropped the word session mid-word (bug A's mechanism).
- 2026-11-11. Fixed: a tap's re-decode skipped itself when the lock was
  busy, and the literal was committed.
- 2026-11-11. Cleaned the main checkout. Backed it up first to a zip
  outside the repository.
  Discarded line-ending churn in the repository and in five
  submodules. Undid the layouts submodule edits. Repointed the
  voice-model submodule. Fast-forwarded `dev`. Set `local.properties`
  to `/opt/android-sdk`.
- 2026-11-11. Made the apostrophe layout a TapSwipe setting
  (`TapSwipeApostropheKeySetting`). Moved the file out of the layouts
  submodule into `java/assets-tapswipe/`. One-time migration for users
  who picked it as a language layout. Needs a device check.
- 2026-11-11. Ran the JVM unit tests on Linux. All 284 pass.
- 2026-11-11. Set up the Linux build. Installed SDK platform 35, NDK
  28.2.13676358, and CMake 3.22.1 in `/opt/android-sdk`.
- 2026-11-11. Committed the uncommitted word-split work from the
  Windows checkout, unchanged, with LF line endings.
- 2026-11-11. Created `TODO.md` and `docs/decisions.md`.
- 2026-08-22. Released `tapswipe-v0.8.0`, the backspace redesign.
