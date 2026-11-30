# TODO

Read this when a session starts. Update it when you start, finish, or
drop a task. Date each Done entry.

## Now

- **Spaceless typing: phone test** (built 2026-11-30, setting "Spaceless
  typing (experimental)", off by default). TapSwipeSpaceless takes
  gestures that start on a letter key; every other key works as before
  and first commits the open words. Replays of both stream tests on the
  emulator give the lab's text (234/246). Known gaps: double letters
  typed as two strokes ("sit tying"), no learning from spaceless words
  (the personal history does not see them), no long-press on letter
  keys, no suggestion strip or correction chips for spaceless words, the
  gesture trail is the plain blue trace, not FUTO's. User's first
  phone test (2026-11-30): "working remarkably well". Fixed the same
  day: cursor moves (open words commit; with the cursor inside text,
  letters type normally for fixing, FUTO's auto space off), swipe up on
  the space bar commits with no space, live WPM on the space bar.
  The pinned Peck key (2026-11-30) commits the open words, types the
  next word exactly (learned, no decode) and ends it at a space or
  punctuation; then spaceless resumes. A second press cancels.
- **Spaceless: double letters.** A lexicon search over the strokes that
  reads two strokes on one key as a double letter, beside the decoder's
  candidates. A same-key rule alone broke "meeting ran" (2026-11-30).
- **Bug in today's keyboard, found 2026-11-29:** the split check's
  tapped-word score (`SwipeDecoderDictionary.partScorer.tappedWord`)
  reads `lmScore` from `predictNext`, which is always 0 (the value is in
  `score`), and weighs it by `scoring.alpha`, which is 0 for this model.
  The real weights are about 0.89 per language point and 3.56 per
  letter. So tapped words get no language score and about 1 point per
  letter. The split constants (TIE, LEAD_LETTER_COST, ...) were tuned
  around this. Fixing it needs a retune with split_check.py. Not started.

- **Bug (reported 2026-11-29): one word pair showed 65535 uses** on the
  "Learned from your typing" screen; the next highest was 38. 65535 is
  -1 in the history's 16-bit count, so a "minus one use" most likely ran
  on a pair already at 0. Suspects: `DictionaryFacilitatorImpl.forgetOneUse`
  reads counts on the calling thread but the update runs later on the
  dictionary's write executor, so two forgets in a row can both see 1;
  or the pair matched by `historyPairCount` (exact case) differs from the
  one the native update touches. Fix: clamp in the native update or do
  check-and-update inside one write task; repair counts above, say,
  10000 when reading. Not started; user moved on to a redesign talk.

- Phone test of the two-thumb gesture fix (da8c26429): "its", "should",
  "splitting", "different". Unknown: whether "Above" -> "A voice" and
  "weird" -> "were I" are fixed; they may be separate strokes, which the
  gesture rule does not cover. A recording with those words would show.
- Decide: short-swipe split on by default? With the gesture rule: 11/14
  on the short-swipe list (off: 5/14), one wrong ("today" swiped as two
  separate strokes -> "to say"), none of the user's old wrong splits in
  replay.
- Phone test of the personal bonus: "because" and "another" in real use.
- Possible: forget or edit a learned word from the "Learned from your
  typing" screen. Needs to go through the running keyboard.
- Ask the user: push `dev` and release v0.9.1? Not pushed: short-swipe
  split (now off by default), the split capital fix ("Also, did you"),
  correction chips.

- Phone use of the current dev APK (auto space, tapped short words, peck
  by pause, backspace space-first, capitalization fixes). Report what
  feels off; a typing test with a `text-*` list gives numbers.

## Next

- **First-run tutorial** (asked 2026-11-14), like the original Nintype's:
  a walkthrough page for the TapSwipe input model (taps and swipes in one
  word, peck mode, backspace) and one for auto spacing (the pause, the
  bar, short tapped words, the period by space, the alternative chip).
  Shown on first use, and reachable from TapSwipe settings.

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
  learning through a run, so later cases drift (edge_check "Paris",
  "cat" pass alone, fail late in a full run). Reset the touch model
  between cases, or run with learning off.

- Wire n-gram probability through the `Dictionary` base class (a second
  opinion for the segmenter; the context model already scores pairs).
- `CLAUDE.md` is over 190 lines; the shared rule says under 100. Propose
  cuts to the user before editing.
- Delete `MIGRATION.md` and `tapswipe-claude-v2.zip` from the main
  checkout if the user agrees. Leftovers from 2026-08-18.
- Install `git-lfs` on the server, so a fresh clone gets the swipe
  models and `java/assets/futo-swipe` stops showing as modified.
- Emulator leaks host memory per app start; worked around in
  `simlib/emulator.py`. A newer emulator build may fix it.

## Done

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
