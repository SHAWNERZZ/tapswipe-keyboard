# Decisions

One entry per decision. Log a decision when another option was
seriously considered, or when undoing it would cost real time.

Decisions made before 2026-11-11 are recorded in `docs/history/`,
mainly `TAPSWIPE_DESIGN_RATIONALE.md`. This file starts after the move
to Linux.

## 2026-11-11. Build and test on a Linux build machine

**Decision.** All builds and tests run on a Linux build machine, in an
Ubuntu container. The Windows clone is retired.

**Rejected.** Keep building on Windows and use the server only for
reading. The server has KVM, an x86_64 system image, and enough memory
to run an emulator without anyone attending it. The typing simulator
needs that.

**Consequences.**

- `local.properties` sets `sdk.dir=/opt/android-sdk`.
- The dev APK goes to a shared folder outside the repository, as
  `tapswipe-dev.apk`.
- Git needs `safe.directory` for this repository, because the files
  belong to the share user, not root. Set globally for this one path.

## 2026-11-11. A tap joins the decoder stream of its pointer

**Decision.** A tap goes to the stream of its pointer number: pointer 1
right, anything else left. This matches the rule swipes already follow
(design rationale 1.3).

**Rejected.**

- Keep every tap in the left stream, and move only taps that start
  within some milliseconds of a swipe's lift. That adds a timing
  threshold to tune, and Android already marks a second finger by its
  pointer number.
- Assign a stream by screen side. Sequential one-thumb typing would
  split across streams and lose its fixed order.

**Evidence.** The user's "then" (tap T, swipe H to N, other thumb taps
E) read "the" in 7 of 8 replays before, "then" in 12 of 12 after.
Long-words regression: 98.0% before, 98.9% after.

## 2026-11-11. Tail decodes are never skipped in TapSwipe mode

**Decision.** In TapSwipe mode, a tail-batch suggestion job always runs,
even when a newer request has been made. The session generation guard
decides whether its result still applies.

**Rejected.**

- Stop the tap from requesting a typing update. The typing update feeds
  the suggestion strip, and other code relies on it.
- Change the rule for every user. Stock swipe has its own timing, and
  the project rule is not to change stock behavior without need. The
  swipe/space race in `TAPSWIPE_TESTING.md` may share this cause. Measure
  it before widening the change.

## 2026-11-11. Dismiss late reports of the keyboard's own cursor writes

**Decision.** While a TapSwipe word is open, a selection report that
names a cursor position from one of the keyboard's own recent writes
(within one second) is dismissed, like a belated update.
`TapSwipeOwnSelections` holds the positions.

**Rejected.**

- Stop resetting the session when the editor is not composing. That
  hides the symptom, and a real cursor move by the user would then
  extend the old word.
- Delay the next tap until the editor confirms the decode's write. That
  adds input latency, and the editor gives no reliable confirmation.
- Fix it inside `RichInputConnection.isBelatedExpectedUpdate`. That
  changes the check for every user, including stock typing. The bug only
  exists where a decode rewrites text after a literal write.

## 2026-11-11. The simulator injects touches through app_process

**Decision.** A small Java program runs on the emulator as the shell
user through `app_process`, as scrcpy does. It injects multi-pointer
touch events through the hidden `InputManagerGlobal.injectInputEvent`.
The text field is `TypingSimTargetActivity`, inside the app, not
exported. The host reads the recorder's file through `adb root`.

**Rejected.**

- A separate driver app with an instrumentation test that injects
  through `UiAutomation`. Same input path, but a second app to build,
  sign, and keep in step, for no gain in fidelity.
- `adb shell input motionevent`. One pointer only and coarse timing.
  It cannot make two thumbs overlap.
- Dispatching `MotionEvent`s straight into `MainKeyboardView`. That
  skips the system input pipeline, which batches and resamples real
  touches.

**Consequence.** The target activity ships in every APK, including
published ones. It is not exported, so no other app can open it, and
it records nothing unless it is open.

## 2026-11-11. The apostrophe layout is a setting, in a fork-owned folder

**Decision.** `qwerty_nintype.yaml` moves to
`java/assets-tapswipe/layouts/TapSwipe/`, a second assets folder this
repository owns. A TapSwipe setting, **Apostrophe key**, swaps it in for
`qwerty`. It is no longer a language layout.

**Rejected.**

- Fork the upstream layouts repository and commit the file there. That
  adds a second repository to maintain, and every upstream layout update
  becomes a merge.
- Leave it in the layouts submodule. That is how it lived until now,
  uncommitted, so a build from git silently dropped it. It also breaks
  the rule against editing submodules.
- Keep it as a language layout, picked in language settings. The user
  asked for a TapSwipe setting.

**Consequence.** The user's stored subtype names `qwerty_nintype`. A
one-time migration turns the setting on for that case, and the swap runs
both ways, so the toggle controls the key either way.

## 2026-11-11. Commit the Windows work in progress unchanged

**Decision.** The word-split work that was uncommitted on Windows went
into one commit, unchanged, before any other edit.

**Rejected.**

- Leave it uncommitted in the main checkout. About 1,750 files there
  show as modified only because of CRLF line endings. The real work was
  hidden, and one careless commit would have mixed the two.
- Finish the feature first, then commit. The work would stay outside
  git for longer, with no record of what it was before new edits.

## 2026-11-12. Remove the exact tap positions setting

**Decision.** A tap always gives the decoder its real touch point. The
setting is gone.

**Rejected.**

- Keep the toggle. It was on by default, and nothing showed a reason to
  turn it off. Only the TapSwipe session read it, so with the input
  model off the keyboard already behaved as stock FUTO either way.

## 2026-11-12. Learn key geometry without the input model

**Decision.** With the input model off, `InputLogic` records taps and
gestures into a separate session used only for learning. The learner
runs at each commit, with the same checks as the input model path.

**Rejected.**

- Feed the learner from the stock `WordComposer`. It keeps only key
  codes and coordinates for taps, and nothing about a gesture's points
  in our normalized frame. The learner would need a second input format.
- Turn on the TapSwipe word session in stock mode. That session also
  drives decoding and finalizers, so stock typing would change.
- Learn only from gestures in stock mode, and ignore taps. Mixed words
  are rare in stock typing, and the learner already skips pure-tap
  words. Recording taps costs little and keeps both paths alike.

**Consequence.** Stock typing output does not change. The stock decode
path now reports its first choice and margin to the learner.

## 2026-11-12. Merge FUTO upstream, keep the old swipe language model

**Decision.** `dev` merges FUTO upstream at `7d61ab413` (0.1.30 and 31
later commits). The `java/assets/futo-swipe` submodule stays at
`9393187`, and the decoder keeps the `hungry_jellyfish` context model.
Our apostrophe work stays.

**Why.** The prebuilt swipe library (`libs`, `be4362c`) has its scoring
weights compiled in. It knows only `hungry_jellyfish`. With the new
`chosen_planarian` model it logs "Failed to find scoring" and decodes
with no language model at all. Upstream ships the same library, so
upstream has the same fault. FUTO has published no newer library.

Simulator results (emulator, the user's settings):

| Build | I'm / don't / we'll | Contraction list | Long words | Common-100 |
|---|---|---|---|---|
| A. Before the merge | 14/15, 15/15, 15/15 | 79.8% | 34/40 | 81/91 |
| B. Merge, new model as shipped | 15/15, 15/15, 15/15 | 80.7% | 31/40 | 79/91 |
| C. As B, apostrophe re-decode off | I'm wrong in 8 of 11 | not run | 31/40 | 79/91 |
| D. Merge, old model | not run | not run | 34/40 | 81/91 |
| E. Merge, new model under the old name | 15/15, 15/15, 14/15 | 83.3% | 33/40 | 81/91 |
| F. Merge as committed (old model) | 15/15, 15/15, 15/15 | 80.7% | 34/40 | 80/91 |

**Rejected.**

- Take the new model as upstream ships it (B). The language model does
  not run. Words like "house" became "Jodie" and "right" became "Riki".
- Ship the new model under the old model's name (E). It runs with
  weights tuned for the other model. It scored about the same as the old
  model. It would add a 6 MB binary to this repository.
- Drop our apostrophe re-decode. Without it (C), the new model still
  reads a swiped "I'm" as "in" in most tries.
- Rebuild the swipe library from FUTO's source with the new weights.
  The project rule forbids changing the library.

**Revisit** when FUTO updates `libs/futo-swipe-release.aar`. Check its
strings for `chosen_planarian`, then move the submodule to `f5ebe55c`
and point `ENGLISH_LM_ASSET` at it.

## 2026-11-13. Decide word splits once, when the word ends

**Decision.** The word segmenter (`TapSwipeSegmenter`) judges the whole
stroke list after each full decode, and the finalizer acts on its
verdict. The eager split, which committed a word after any stroke, is
retired. Every reading is scored in one unit: the decoder's score for
swiped parts, and the context model's score for tapped words.

**Rejected.**

- Keep the eager split and extend it to leading taps. It committed text
  mid-word, which caused most of the defects in `WORD_SPLIT.md`, and it
  could not see a word that starts and ends with taps.
- Dictionary frequencies and word-pair counts. FUTO's main dictionaries
  hold few pairs, so `we have` could not beat `weave`. The swipe
  decoder's context model already scores words in context.
- A pure timer with no segmenter. The user's cases (`I want a`) arrive
  as one fast stroke list with no pause.

## 2026-11-13. Space after a pause, for words with a swipe only

**Decision.** A timer presses space 300 ms after the last lift, for a
word that holds a swipe. A touch-down cancels it. A space pressed within
1.5 s after it does nothing.

**Rejected.**

- An auto space after tap-only words. The user decided against it.
  Kinetica, which has it, records that 1 in 5 such spaces came early.
- Counting the pause from when the decode lands. Kinetica measured that
  counting from the lift works better; the fire step waits for the
  decode instead.
- Letting a habitual space press add a second space. Two quick spaces
  also trigger the double-space period.

## 2026-11-13. Modes with auto space: short tapped words, peck by pause

**Decision.** A word of taps alone gets the auto space when it is a
common short word. If no space came, the word turns peck 100 ms after the
pause. Peck threshold 350 ms. A Peck mode toolbar action forces peck for
one word. Tap-only mode turns auto space off and no longer needs Master
Mode; it counts quick taps only from a word's fourth letter.

**Rejected.**

- Taking the space back within 600 ms of a slow next tap. The user found
  600 ms far too long.
- The Nintype way (no slow peck at all). A slow speller would get a word
  cut into pieces.
- Counting every quick tap toward tap-only mode. `it is a` typed with
  auto space would switch auto space off mid-sentence.

## 2026-11-13. Backspace after a space removes the space first

**Decision.** A backspace tap right after one space that follows a word
removes only the space. The next tap removes the word, or its last
stroke, as the backspace tap setting says. This holds for typed spaces
and auto spaces.

**Rejected.**

- Taking the space with the word (the old rule). The user found it
  deleted words they only meant to touch; Nintype and the other
  keyboards they use remove the space first.
- Removing the space and reopening the word for more strokes in one
  tap (Kinetica). The user asked for the space alone.


## 2026-11-14. Short-swipe split off by default, behind a setting

Decision: a short swipe at either end of a quick burst is no longer read as a word of its own by
default. The setting "Split short swipes too (experimental)" turns it on.

Why: in the user's typing test (common-100) every such split was wrong: "its" became "it as",
"house" became "you see", "want" became "was by". A two-thumb typist often swipes one word as two
strokes, and a short piece nearly always reads as some short word.

Rejected: a higher score threshold for the short piece. The wrong splits won by 3 to 8 points
("what" -> "was my" by 8.3), so a threshold must pass 8 points. Not measured on the right splits;
the setting is the safe default until it is.
Rejected: removing the code. The setting keeps it for typists who type short words this way.

## 2026-11-14. Two-thumb gestures: still fingers are taps, and no split inside one gesture

Decision: when Android folds a second finger into a gesture, a finger that moved less than half a
key becomes a tap with its letter. Strokes from one gesture (fingers down at the same time) are one
word: the segmenter never cuts between them, and a rejoin never starts inside one.

Why: the user's recordings showed the wrong splits were not decoder errors. In "its" the left thumb
tapped s while the right swiped i-t. The tap was stored as a swipe, lost its letter, and read as
"as". In "want", "house", "different" the two thumbs overlapped. In 8 recordings, 408 of 410
two-finger gestures overlapped and every one was a single word; 207 held a finger that did not move.

Rejected: tuning the split score threshold. The scores were not the problem: the input was
mislabeled. Rejected: a gap-in-time rule between strokes. One gesture already means the fingers
overlapped, which is a stronger and exact signal.

Also: the auto space now waits until the decode of every stroke has been written. Before, a tapped
first letter counted as "on screen", and a slow decode let the space commit just that letter.

## 2026-11-14. Personal history bonus in ranking and in the split decision

Decision: words you type often win close calls. A bonus from the learned history's use count
(6 points at 20 uses, logarithmic, so the first uses count most) is added to each decoder
candidate, and to each reading the segmenter compares. A split earns a bonus only for its word
pairs, not its words: "be" is common, "be cage" is not something you type. Tapped pieces of a split
now pay for how far each tap landed from its key, as a whole-word decode already does. Picking a
chip after a split forgets the split's word pairs and counts the picked word.

Why: "because" typed with two thumbs lost to "beaches" by 0.15 and then to "be cage". The general
language model favored "because" by 6.6, but the shape cost of the thumb order cancelled it. With
about 9 uses in the history, both of the user's failed attempts read "because".

Rejected: weight 8. Wrong words committed earlier got learned and tipped close calls ("good" ->
"God" once the emulator had committed "God"). Rejected: applying the bonus only to the decoder's
top word. "because" was second, so it would never get the bonus.

Known limit: a word deleted with backspace is not unlearned (FUTO's choice in
unlearnFromUserHistory), so mistakes you delete still count once.

## 2026-11-15. A word deleted before the next word gives back one use

Decision: a word is fresh from its commit until the next letter or swipe. Spaces and punctuation
typed after it keep it fresh. When a delete reaches into a fresh word (backspace, the whole-word
backspace, the reopen after a commit, a swipe up on delete, the delete key's slide), or a chip
replaces it, one use of the word and of its pair with the word before comes out of the learned
history. Never below zero. Replaces FUTO's removal of the whole entry on a reopen or a chip pick.

Why: the user deletes a wrong word about as often by swiping as by picking a suggestion. With the
personal bonus, a learned mistake wins later close calls. Removing the whole entry wiped out every
use of a word the user types daily ("because" with 30 uses back to 0).

Rejected: a 30 second window. The user chose "before I type anything else". Rejected: tracking the
cursor to decide freshness. The delete key's slide selects text first, which looks like a cursor
move. The check reads the text at the delete instead.

Known: deleting only the last letters of a fresh word ("because" -> "becaus") also counts as
deleting it.

## 2026-11-16. "Learned from your typing" screen

Decision: a read-only screen under Personal dictionary. Totals, then a bar list of words or word
pairs by use count, with search. Tapping a word opens its flow: the words typed before it on the
left, after it on the right, joined by bands as wide as their counts; tapping a side word opens it.
Lists with the exact counts sit under the flow. The screen reads a copy of the history file, so it
never touches the file the keyboard writes.

Rejected: a word cloud. Size is hard to compare and it hides the counts. Rejected: editing from the
screen in this first version. The keyboard holds the history in memory and writes it back when you
leave a text box, so an edit made to the file from settings would be overwritten. It would have to
go through the running keyboard.

Found on the way: the keyboard saves the history 5 seconds after you leave a text box, not after
you stop typing. And closing any dictionary made the swipe decoder rebuild its word lists, which
crashed when the keyboard had not started yet; a read-only copy now skips that.

## 2026-11-29. Spaceless stream decoding: start from a capture-only stream test

Direction (user, 2026-11-29): stop guessing spaces with a timer and burst rules. Keep recent taps
and swipes open, and let one search over the whole stream pick the words and the word edges, scored
by the swipe decoder and the language model. Sentence ends, the space key, and a long pause before
peck mode make text final. A backspace re-decodes the last few strokes and then works as before.
Timing is not a rule, because the user's pace changes too much for a fixed timer.

Decision: first record how the user wants to type, in a new "Stream test" (TapSwipe settings,
Tools). The user types whole sentences with no spaces. The keyboard records the raw touches and
does nothing else: no key press, no decode, no learning. A fading trail on the keys is the only
feedback. `tools/typing-sim/stream_read.py` turns a recording into strokes per sentence. The new
decoder is designed and tuned offline against these recordings before any keyboard code changes.

Rejected: reuse the typing test. Its recordings show how the user types with today's auto space,
which shapes how they type. Rejected: let the keyboard run and block the text with an input filter.
The decoder would still run, cost time, and its state would drift from the empty field.

## 2026-11-29. Stream lab: the decoder's score cannot compare different cuts

Finding, not yet a decision. The stream lab ran the spaceless search on the user's first stream test,
with the decoder's score for each run of strokes, as the segmenter does today. 108 of 128 words
right. Nearly every error is a split ("a mother", "plot ting", "as it ting", "do or"). The join
diagnosis shows why: for the same strokes, the decoder's score for the joined word is far below
the sum of the pieces' scores, even when the joined word is its top candidate ("another" -2.7
against "a" + "bother" 19.5; "sitting" -5.0 against "as" + "it" + "ting" 29.3). A tap read as an
exact word pays no shape cost, and a lone tap far from a swipe's start costs the joined decode a
lot. Raising the per-word cost from 2 to 6 changed no result. The segmenter's hand-set constants
(TIE, LEAD_LETTER_COST, MIN_SPLIT_SWIPE_SCORE) patch the same problem.

Planned: the decoder proposes words for each run, and one scorer judges every reading the same
way: each stroke's fit to the letters given to it (tap distance to its key, swipe path against its
letters, letters across two thumbs kept in time order) plus the language model. Rejected: tune
more constants on top of the decoder's score. They would not carry over to other words.

## 2026-11-29. Stream lab tuning: from 85% to 96% of words

On the user's first stream test, 128 words. Each step, kept or dropped:

- Kept: join each thumb's strokes in a run into one path, taps included (the user's idea). Same
  accuracy, 2.4 times faster: the decoder's cost grows with the number of segments.
- Kept: two contexts per unit. Most decoder calls repeated one run with a different previous
  word. 2.5 times faster, one word lost then, none lost with the later settings.
- Fixed: the score of a tapped word. The decoder's score is about shape + 0.89 x language + 3.56
  x letters (fitted on every candidate). The tapped-word score took its weights from the decoder's
  Scoring (alpha 0, beta 0.99) and its language score from `lmScore`, which `predictNext` leaves
  at 0. Today's keyboard has the same bug (TODO.md).
- Kept: word cost 8, language weight 1.5. With the fix, the cost per word sets the split rate:
  2 gave 110, 5 gave 118, 8 gave 121, 11 gave 122, 14 gave 119. Weight 1.5 with cost 8 gave 123; 2
  broke short words.
- Kept: a run of taps types one letter per tap. The decoder read a lone tap on s as "as".
- Kept: context carried across sentences. Fixed "today" (the first word had no language score).
- Kept, neutral here: a cost of 4 for words the language model does not know ("ting", "stoat").
- Dropped: a penalty for capitalized words (no change once the rest was in), the timing re-rank
  with 8 candidates (fixed "today", broke "at"), joined candidates from two pieces ("split" +
  "ting"; made "something", 4 times slower), decoding tap runs both joined and apart (2 words
  worse, 3 times slower).

Risk: every setting was chosen on one recording. A second stream test with new sentences is the
check before any of this goes into the keyboard.

## 2026-11-30. Stream lab, second stream test: 95% over 246 words

A second stream test with new sentences (built to test splits and double letters) scored 91% with
the settings from the first. Over both tests, final attempts only:

- Kept: word cost 12 (8: 229, 10: 231, 12: 233, 14: 229 of 246). Compound words ("nothing",
  "anything", "into") lost to their halves by 2 to 4 points at 8.
- Kept: each tap must match a letter of the word, in order (its key or a neighbour), or the word
  pays 8 per skipped tap; 8 candidates for runs with taps. 234 of 246. Joining taps into one path
  (kept for speed) turns taps s, i, t into a swipe through d, f, g, h, u ("during" for "sitting");
  this puts the taps' meaning back.
- Dropped: a cost for words outside the language model's top 400 predictions (the user's "words
  that shouldn't be strung together"). 4 gave 227, 8 gave 216: it pushed common words over real
  ones ("boss" for "bus", "what" for "best"). The language weight already does this job.
- Dropped: two taps on one key sent to the decoder as one (no gain), and a double-letter rule (two
  strokes in a row on one key mean a double letter; fixed "apples" and "soon", broke "meeting
  ran", where the same key falls at a word edge).

Left: words with a double letter typed as two strokes. The decoder learned from swipes, which pass
a double letter once, so it does not offer "sitting" or "smaller" for those strokes at all.

## 2026-11-30. Spaceless typing in the keyboard: beside InputLogic, not inside it

Decision: TapSwipeSpaceless takes every gesture that starts on a letter key, before PointerTracker
and InputLogic see it, and shows its reading as composing text through the InputConnection. Every
other key goes through the keyboard as before; a key that types a character first commits the open
words. Backspace with words open removes the last stroke group. The slide from c, v, b or n onto
the space bar types a comma. The scorer moved out of the lab into TapSwipeStreamScorer, so the
keyboard and the lab score alike (234 of 246 in both).

Rejected: building it into InputLogic's TapSwipe session, auto space and segmenter. InputLogic is
over 3,000 lines of interlocking modes (peck, auto space, bursts, rejoin, correction chips), and
spaceless typing replaces most of them; threading a second mode through all of it would be slow to
build and easy to break. The cost of the side path: no learning, suggestions or long-press on
letters yet.

Found on the way: on the emulator a read takes about 250 ms, so reads queued up and the commit at
the space took an old reading ("We should talk a"). Fixed by skipping reads that a newer group
replaces, and by reading once more at commit when the last read missed strokes.

## 2026-11-30. Spaceless typing: fixing text, and the space bar

From the user's first phone test.

- Cursor moves: when the cursor leaves the open words (the editor reports a selection that is not
  the end of the composing text, allowing for late reports of earlier readings), the words are
  committed as they read and the stretch ends. Before, the stretch stayed open and the next reading
  replaced the word the user had moved into.
- Fixing: while the cursor sits inside existing text (text after it on the line), letter keys go to
  the keyboard's normal typing, so letters and words can be fixed one by one. Back at the end,
  spaceless typing resumes. FUTO's TapSwipe auto space is off while spaceless typing is on: in a
  fix it split words ("ta hink"). Rejected for now: a pause or slow-tap trigger for peck mode. The
  user's stream tests have 1.3 to 1.6 s pauses inside sentences, so a pause rule would misfire;
  asked the user.
- Space bar with open words: a slide up commits them with no space; a tap commits them, then types
  the space through the normal key path, so a double space still ends a sentence.
- Speed readout: counts the open words' characters as each reading appears, and redraws the space
  bar, instead of waiting for the commit.

## 2026-11-30. Spaceless typing: the Peck key

The user's pinned Peck key now works with spaceless typing, for words the dictionary does not have.
Pressing it commits the open words as they read. The next letters go to the keyboard's normal
typing, which already has peck mode (letters typed exactly, learned, no decode), with a space typed
before the first letter if the text ends in a letter. A space or punctuation ends the peck word and
spaceless typing resumes. A second press cancels. Same one-word scope as before the redesign.

Rejected: a pause or slow-tap trigger. The stream tests have 1.3 to 1.6 s pauses inside sentences.

## 2026-11-30. Spaceless typing: long press

Spaceless typing took every touch that began on a letter, the delete key or the space bar (with
words open), so the keyboard never started its long-press timer, and holding a key did nothing.
Now a finger that stays within a third of a key for the keyboard's own long-press time hands the
touch back: the open words are committed, and the keyboard gets a fresh press at the same spot.
Holding a letter gives its popup (the top-row digits, accents), holding delete repeats, holding
the space bar opens the language menu. A second finger or any real movement cancels the hold, so
slow swipes still work.

Rejected: passing every touch to the keyboard as well and discarding its output. It would type
the letters twice.

## 2026-12-01. Spaceless typing: rolling word window, apostrophe, speed

- Rolling window (setting "Spaceless: words kept open", default 5, 0 = whole sentence). After each
  reading, words older than the newest N are final: they stay on screen, their groups leave the
  scorer, and they become context. A backspace with every group already final is an ordinary
  backspace. On the user's two stream tests, replayed live on the emulator, 5 words and the whole
  sentence gave the same text, so the window costs nothing there. The aim is the user's
  observation that early words are right and then change later in a long sentence. It does not
  make a read cheaper: the cost of a read is the decodes for the new group, not the sentence length.
- Apostrophe: spaceless typing had lost the old fix (2026-11-12). Restored in TapSwipeStreamScorer:
  a path or tap in the apostrophe zone asks for 8 candidates, decodes again with no context so
  contractions stay in the list, and charges 6 to readings without an apostrophe. The tap-run
  letter check now counts a tapped apostrophe as a stroke. "I'm", "it's", "I'll", "don't", "we're"
  and "can't" read right as swipes; "I'm" and "don't" as taps.
- Speed: a read costs about 13 decodes per new group (6 starts x 2 contexts). Live, strokes arrive
  faster than reads finish on the emulator, so one read covered several groups (1.5 to 3 s) and the
  commit at the space took an old reading. Cut to 6 groups per word (was 7): lab accuracy equal,
  116 ms per group against 135. With 1 context per unit it was 70 ms but lost "if" (read as "of"),
  so 2 stays.

## 2026-12-02. Spaceless: the window cleared the decode cache (regression)

The user reported that reads get slow as a sentence gets longer. Cause, from the per-read decode
counts on a replay: once the 5-word window was full, every freeze called `cache.clear()` in
`TapSwipeStreamScorer.dropLeadingGroups`, so the next read re-decoded the whole window, 60 to 150
decodes (1.5 to 2.7 s on the emulator) against about 12 for a new group. The whole-sentence mode
never cleared the cache, so the window made long sentences slower, not faster. Fix: renumber the
cached decodes by the number of groups dropped (a run after the cut is the same strokes). Same
replay: 10 to 35 decodes a read, p90 573 ms against 1709, max 1296 ms against 3871, same text.

Left: a read still spikes (about 1.3 s on the emulator) when the best reading changes upstream, so
the contexts of later runs change and miss the cache.

## 2026-12-06. Spaceless typing writes through FUTO's connection

Spaceless typing wrote straight to the editor's InputConnection. That bypassed FUTO's
RichInputConnection, which tracks the text and the expected cursor, and its internal-composing
wrapper (on by default), which emulates composing with commits and buffers writes until `send()`.
Effects the user saw: the whole open sentence underlined (only spaceless made real composing spans);
FUTO's phantom space lost after a commit, so a digit or an opening quote after a word had no space
("This5"), because FUTO saw every spaceless write as a cursor move and reset its space state; and
the keyboard stayed shifted from the start of the field, so a peck word came out capitalized.

Now InputLogic has spacelessBegin, spacelessSetComposing, spacelessCommit and spacelessCommitText.
They write through mConnection, call send(), set the phantom space when wanted, and update the
shift state. A spaceless cursor report is recognised by the connection's expected selection, not by
the composing span, which internal composing does not create.

Also in this change:
- Frozen words (older than the window) are committed for real as they freeze, so only the open
  words are composing. Frozen text travels to the main thread separately from the reading, so a
  stale reading that is dropped cannot lose it.
- Commits leave the phantom space armed (except at a space tap, a cursor move, leaving the field):
  FUTO then puts a space before a digit, an opening quote or a peck word, and none before
  punctuation. The peck key's own space insertion is gone.
- Fixing mode now needs the cursor inside a word (letters on both sides). Between words in the
  middle of text, spaceless typing works, and adds a space after the open words when an existing
  word follows. A space tap there commits without a second space.

## 2026-12-06. Spaceless typing: suggestions for the last open word

FUTO's suggestion strip knew nothing about the open words, and a pick replaced all of them. Now
spaceless typing fills the strip itself after each reading: its reading of the last open word in
the middle, and the next best two words for the same strokes beside it (already scored, so no extra
decoding). A pick replaces only that word, commits the open words and arms the phantom space. Any
commit clears the strip, so a stale choice cannot be picked.

Rejected: letting FUTO compute suggestions for the composing text. It treats the whole open stretch
as one word, which is the problem the user reported.

## 2026-12-07. Spaceless: "yup" and double letters

Cause, from the decoder's own candidates: joining a run's strokes into one path (kept for speed,
2026-11-30) loses what a tap and a swipe's start say. Tap y then swipe from u to p read "yo" joined
and "yup" apart; taps s, i, t, t then a swipe of i-n-g read "putting" joined and "sitting" apart.
Measured on both stream tests (246 words, lab, scorer as in the keyboard):

| Variant | Words | ms per group (emulator) |
|---|---|---|
| joined (before) | 232 | 115 |
| apart for every run with a tap | worse ("a mother", "Wes Gould") | 250 |
| union (joined and apart, better score wins) | 235 | 350 |
| double-letter bonus 3 | 234 | 120 |
| union for runs of up to 3 strokes + bonus 3 | 236 | 165 |
| same, up to 4 strokes | 236 | 200 |

Kept the last but one. The double-letter bonus: one thumb hitting the same key twice in a row (tap
then tap, tap then a swipe from that key, a swipe ending on it then a tap) gives words with that
double letter +3, and offers the doubled form of a candidate when it is a known word ("son" ->
"soon"). Only a bonus, never a cost, so a repeat across a word edge cannot hurt.

Live on the emulator: "Yup that is good we were sitting some apples see you soon" came out right.

Rejected: swipe start/end anchors in time order (226/246): two thumbs type letters slightly out of
order ("asleep"), and a strict order fails them. Rejected: a cost for words outside the language
model's top 400 predictions (2026-11-30).

Found on the way: when the commit at a space timed out, it took the text on screen and also the
pending frozen words, which were still part of that text, so they appeared twice ("moving in to a
moving in to a"). Now a timeout commits only the text on screen; the wait is 3 s (was 1.5).

Cost: reads are slower, median 400 ms against about 250 on the emulator, which is several times
slower than the phone.

## 2026-12-07. First live stress test (doubles list): what still goes wrong

The user's typing test on the doubles list, with spaceless on: 118/118 words right in the end, but
81 backspaces, corrections on 23 words, 22.6 WPM. Field timeline and strokes per failure:

- Words typed in several strokes split into two real words: "after noon", "card only"
  (carefully), "was on" (wagon), "kit then" (kitten), "be feel" (before, fixed itself).
- Double letters in runs of 4 strokes, past the apart-decode limit of 3: "a plea" / "a peak"
  (apples), "kit then" (kitten).
- Swipe ending a little off the key before a tap of the same key ("Pull": swipe ends on k, tap
  l): the double-letter check compared single nearest letters. Now it compares the tapped letter
  with the keys near the swipe's end. Kept: 236/246 on the old stream tests, unchanged.
- Sentence-initial short words: "Add" read "As" (the language model prefers "As" there).
- Fixing a word after its sentence was committed took long (15 s on "wagon"): backspace then
  works through committed text.

Tested and dropped: a check that a word starts and ends near its run's first and last stroke
(fixes "kitten" in replay of the windows, but 233/246 on the old tests, breaks "let", "kept",
"best"; start only: 234). Apart decode up to 4 strokes: no change on the failed windows.
New tool: tools/typing-sim/replay_windows.py replays chosen time windows of a recording into
fresh fields, for checking single failures.

## 2026-12-07. Emulator: snapshot start; long press after a handoff

Emulator: every start was a cold boot (about a minute) with `-no-snapshot`, so the harness avoided
restarts and the emulator's known host-memory leak (about 100 to 150 MB per app start) grew it to
10 GB during window replays. Now `sim.py emulator snapshot` saves a prepared state once and every
start loads it (`-snapshot sim-ready -no-snapshot-save`): ready in about 15 s, always the same
state, restarted at 6 GB. The AVD has 3 GB of RAM (was 4): about 4.7 GB for the process. Rejected:
Redroid (Android in a container on the host kernel, much lighter) needs binder modules on the
Unraid host kernel; Cuttlefish is heavier than the emulator. The emulator with KVM is the usual
Linux setup; the phone over wireless adb is the other common one.

Long press (user report): after spaceless typing handed a held key back, FUTO started its own
long-press timer from zero, so a long press took about twice as long; and the touch trail of that
finger never ended, so its dot stayed. Now the handoff fires the long press at once (delete starts
its own repeat), the wait uses the key's own time (half for fast keys), and the trail ends at the
handoff.

## 2026-12-07. First-try benchmark from the live typing tests; pause weight; apostrophe

Benchmark: `tools/typing-sim/lab_all.sh` scores the stream lab on all seven recordings. Typing
tests (typed live with spaceless on) give one first try per sentence: the strokes up to the first
backspace in it, against the prompt words that the field showed by then (stream_read
typing_attempts). 574 words. Baseline 523 (91.1%).

- Kept: pause weight 2. In the user's typing, a pause inside a word was a median 42 ms (90% under
  113 ms), at a word edge 267 ms (97% over 100 ms). A word edge earns 2 x the log-likelihood ratio
  for its pause (TapSwipeStreamScorer.gapLlr). 526 (weight 1: 524, 3: 525). A soft weight, not a
  timer: other evidence still wins, as the user's pace varies.
- Kept: apostrophe only when a path enters the apostrophe key itself (the old zone reached the
  delete key: "plant's"), and readings without one cost 14 (was 6: "I'm" read "In"). Replays of
  the user's "I'm" and "writes" now read right.
- Dropped: word cost 10, 14, 16 (519, 518, 507; 12 stays); two-thumb timing re-rank (522, 516);
  double-letter bonus 5 (no change); apart decode up to 4 strokes (+1 to +2, but 20% slower).

## 2026-12-07. Spaceless: backspace right after a commit reopens the words; two-swipe doubles

- Reopen: a backspace right after a commit, with only spaces or end punctuation typed since,
  removes those and brings the committed open words back as open words, their strokes and scorer
  state included. Further backspaces take back strokes as usual. Words that froze earlier (older
  than the window) stay committed. Any other key, a cursor move or leaving the field drops it.
  Why: in the typing tests, fixing a misread after its sentence was committed took long (15 s on
  "wagon"), deleting through committed text.
- Double letters: two swipes meeting on one key (swipe u to n, swipe n to t) now count, as tap
  pairs did. Replay of the user's "funniest" now reads right ("fun notes" before).
- Tested and dropped: an LM floor for dictionary words outside the swipe LM's list (floor 0: 516,
  -3: 524 against 526; brings "Sochi", "pei" and still misses "nope", "ok", "hmm", which the
  decoder does not offer at all: learning them through the Peck key is the way); apart decode for
  4 to 5 stroke runs with a double letter (no change; "apples" is not among the decoder's
  candidates for the user's strokes either way).
- Dropped (2026-12-07): two-thumb timing penalty with a cap (weight 1 cap 3: 525; weight 2
  cap 5: 522; against 526). It would decide "three"/"there", but costs more elsewhere.

## 2026-12-08. Mixed typing test: comma space, weekdays, the benchmark grows

- The mixed typing test (39.7 WPM, 541 words) joins the benchmark: 8 recordings, 988 first-try
  words. Baseline 899. `lab_all.sh` now turns on the keyboard's scorer by default.
- Fixed: a stray tap read as nothing opened a stretch; committing that empty stretch cleared the
  comma gesture's space ("dogs,2"). An empty commit no longer touches the space state.
- Kept: weekdays and months (not "may", "march") no longer pay the name cost. 900 (+1, "Friday"
  for "first"; no other change).
- Dropped: name cost 6 (899, no change; "hand" leads alone but "Hans and" still wins the
  sentence); three words of context (900, but about 20 sentences change both ways and it is 6%
  slower); swipe-end cost 3 in replay (no change on "butter", "hand", "quiet").
- Left open: "bitter" for "butter" (the language model prefers "little bitter" by 2.3), "quite"
  for "quiet" (same letters; only two-thumb timing tells them apart), "slow" for "loose" in two
  recordings (the user's own stroke habit; learning from corrections should fix it on the phone).

## 2026-12-08. Two-thumb letter order: a second decode with one stream per thumb

The decoder takes two streams and interleaves them by the lexicon alone. Today's streams split by
finger order: the second finger of an overlap goes to stream 2, everything else to stream 1 in time
order. Over the 8 recordings, 455 first-try words came from two fingers and 35 were wrong. In 21 of
the 35 the wanted word was not among the decoder's candidates at all, so no re-rank can fix them.
Time order (TapSwipeTimingOrder) favours the wanted word in 3 of 35 and a wrong rival for 26 of the
420 right words. `tools/typing-sim/order_report.py` prints this from `lab_all.sh NAME --detail`.

Cause: when a run covers several overlap groups, a finger-order stream holds strokes of both thumbs.
Joined into one path, it jumps across the keyboard, and the decoder reads the jump as a swipe.

- Kept (SIDE_STREAMS 6, SIDE_ONLY_COST 4): when a finger-order stream mixes the two thumbs, decode
  the run a second time with one stream per thumb and merge the candidates. Thumb tracking: strokes
  that overlap come from different thumbs, and the keyboard side decides which; a stroke alone goes
  by side, near the middle to the thumb that last ended nearer. A word only the per-thumb decode
  offered pays 4, so finger order wins ties. 900 -> 903 ("sitting", "simplest", "the photos"),
  about 20% more time per group (median 150 -> 180 ms on the emulator). Cost 6 gives the same.
- Rejected: per-thumb streams instead of finger order (side split 885, thumb tracking 895).
  Strokes apart in time keep a reliable order across thumbs ("of coffee"); per-thumb streams make
  it free.
- Rejected: the second decode for every two-finger run (904, but 60% slower); only when finger order
  made one stream (901); with no cost for side-only words (902, "time" for "tomorrow").

## 2026-12-10. Spaceless decode speed: smaller beams where they cost nothing

The user found the per-thumb decode accurate but slow. Profile over the 8 recordings (`lab_all.sh
NAME --profile`, `tools/typing-sim/profile_report.py`): 189 ms per stroke group on the emulator.
The decoder's own split: beam search 69%, encoder 26%, language model 4%. A call costs 11 to 14 ms
whatever the run length. Runs of 4 to 6 groups took 40% of the time and made 21 of 1000 words.

- Kept: beam 32 for runs of 4 or more groups (300 before), beam 150 for the extra decodes (apart,
  per thumb), no decode for a run with a pause over 1.2 s inside, apart decode for 2 strokes at
  most (3 before). 902 -> 905 or 906, 189 -> 101 to 105 ms per group. Live replay: a 6-group
  read 385 ms (564 to 601 before).
- Rejected: beam 64 everywhere (883); beam 150 everywhere (901, many words change); beam 200 for
  the main decode (902); the small beam for runs of 3 groups as well (901); runs capped at 4 groups
  (898: "coffee shop", "sister", "simplest").
- Why a pause limit of 1.2 s and not less: 2% of words over 2 groups had a pause over 500 ms
  inside ("appointment" 672 ms, "have" 888 ms, "tonight" 1164 ms).
- Note: the window setting does not change decode work. A new group only decodes runs that end
  at it, and readings that end earlier never change, so their cached results stay valid.
- Note: "tomorrow" flips between runs with the same settings: the decoder is not fully
  deterministic on close calls. Differences of 1 word are noise.

## 2026-12-10. Spaceless typing is the only automatic spacing

The user found spaceless typing accurate and asked for it to replace the older automatic spacing.
Removed: word split (`TapSwipeWordSplit`, the end-of-word segmenter `TapSwipeSegmenter`), short-swipe
split, space after a pause (`TapSwipeAutoSpace` and its countdown bar), rejoin, split debug, their
four settings, scenarios, unit tests and simulator scripts. The two short-word lists the spaceless
scorer uses moved to `TapSwipeShortWords`. Backup before the removal: branch and tar.gz.

- Kept: a spaceless toggle, on by default, shown only while the TapSwipe input model is on, and
  spaceless off whenever the input model is off. Its window slider shows only while it is on.
- Rejected: spaceless always on with no toggle. The user wanted a way to type with spaces.
- Rejected: keeping the old features hidden behind their settings. Nobody used them alongside
  spaceless, and their hooks ran in the commit, backspace and touch paths of every word.
- Kept as they were: Peck cadence, Legacy tap run, word trails.
- Kept as history: `docs/history/AUTO_SPACING.md`, `docs/history/WORD_SPLIT.md`.

## 2026-12-12. Peck without the Peck key: a strip choice and a space-bar flick

The user had to press the Peck key to type single letters ("b", "d"). Cause: the search drops a
lone tap it cannot fit as a stray, so the letter never reached the text.

- Kept: the strip's left slot offers the taps at the end of the stretch, exactly as typed, with the
  Peck crosshair beside them. It covers taps that end the last word and taps dropped as strays
  after it. Picking it commits them as a word of their own (the strokes before are read again
  without them) and force-learns it like a Peck word. Not offered when the reading already is
  those letters. Checked on the emulator: swipe "plan", tap "b" showed "b", and the pick gave
  "Plan b".
- Kept: a flick down on the space bar toggles Peck for the next word. It fires while moving, like
  the backspace swipe-up, because a flick past the bottom edge cancels the touch. It does nothing
  under the vertical language swipe. It does not use mCursorMoved to skip the space, because that
  path restarts suggestions on the word at the cursor.
- Fixed the same day (user report): tapped "horl" offered "orl". The search dropped the "h" as a
  stray just before the word it read as "or", and the choice only looked back to that word's
  start. Stray taps directly before the last word now count too. Emulator: "horl" alone, after a
  swiped "hello" and after a tapped "is" all offer "horl" ("is" stays its own word).
- Changed the same day (user report: random letters "kubo" tapped slowly gave "I" then "bo"): two
  Peck choices. Left, short: back to the first earlier tapped word that reads as exactly its
  letters ("is" before "horl" stays a word). Right, long: every tap back to the last swipe.
  Rejected: one choice by that rule alone. Random letters often read as typed ("Ku no" from
  k-u-v-b-o, "Ux no" from k-u-x-b-o), so the rule stopped early; nothing in the letters tells
  "is horl" from "ku vbo". Emulator: "kuvbo" shows "vbo | no | kuvbo"; the right pick gives
  "Kuvbo", the left "Ku vbo"; "is horl" shows "horl | or | ishorl".
- Rejected: double-tap shift (that is caps lock); holding a letter (that types its digit or
  accent).
- Deferred: slow taps starting Peck automatically. To be measured on the recordings first
  (TODO.md, Next).

## 2026-12-12. Tapping every letter: the 6-group word cap

Experiment (user's question): the benchmark sentences typed as one tap per letter, no swipes, with
the user's measured tap scatter and per-key offsets (`stream_lab.py --tap-all even|pause`). 96%
of the made-up taps land on their own key.

| Run | Words of 988 | ms per group (median) |
|---|---|---|
| Real strokes, today | 905 | about 90 to 115 |
| Taps, even rhythm | 839 | about 88 |
| Taps, 200 ms pause before words | 845 | about 87 |
| Taps, word cost 16 / 20 | 846 / 838 | about 88 |
| Taps, words up to 12 groups | 939 | about 120 |
| Real strokes, words up to 12 groups | 906 | 85 to 162 (the two stream tests slower) |

Finding: a word may span at most 6 stroke groups (`TapSwipeStreamSearch.MAX_UNITS`), and each tap
is a group, so a word tapped letter by letter cannot be longer than 6 letters ("meet in", "some
thing", "a not her"). Word cost does not help. Not decided yet: raise the cap for runs that are
only taps, which keeps swipe runs at 6 and their speed. Caveat: the taps are simulated, cleaner in
rhythm than real tapping.

## 2026-12-12. Pauses between words: tap touch-down, refitted curve, a firmer quick-gap weight

User report: "any more" split although "anymore" was typed in one quick motion.

Measured on the correct sentences of the 8 recordings (835 gaps between stroke groups,
`tools/typing-sim/runs/gap_analysis.py`): inside a word a median 42 ms (95% under 158 ms); at a word
edge a median 268 ms (95% over 142 ms). Under 50 ms, 1 gap in 214 was an edge; from 125 ms on, 81 to
98% were.

- Fixed (bug): a tap's stroke holds only its lift time, so the pause before a tap was measured to
  its lift and included its own hold (55 to 130 ms). A quick tap looked like a new word. Pauses now
  run to the touch-down (`Stroke.downT`, `TAP_DOWN_GAPS`). Alone: 904 of 988 (905 before).
- Kept: the pause curve refitted to those numbers (`GAP_CURVE` 1). The old curve still called 150 ms
  "not an edge", where 89% were.
- Kept: weight 3 when the pause argues against an edge (`GAP_WEIGHT_JOIN`), 2 when it argues for one.
  904 of 988. Emulator: taps a-n-y then a swipe of "more" 50 ms later read "Any more" at weight 2,
  "Anymore" at 3; swipe "any" then quick taps of "more" read "Anymore"; two swipes at 250 ms read
  "Any more".
- Rejected: weight 3 both ways (903) and 4 both ways (892, 897 with the fix): a large bonus at long
  pauses splits words typed with a pause inside ("simplest" read "sun ole sat"). Join weight 4 (900):
  joins real pairs typed quickly ("watched a").
- Left: splits where the decoder never offers the joined word ("splitting", "sitting",
  "apartment"); no pause setting changes those.

## 2026-12-12. Join choice in the strip: the last two words as one ("anymore")

User report: "any more" still split in a typing test, although typed quickly. Recording: four tries,
each "a" tapped plus "ny" swiped, then "mo" and "re" swiped by two thumbs. The pause before "more"
was 121, 142, 155 and 243 ms: the right thumb travels from y down to m.

- Found: pauses cannot settle it. By thumb, on the correct sentences of the 8 recordings: when the
  other thumb goes on, a pause of 125 to 175 ms is a word edge almost always (log ratio +2.4 to
  +3.4); when the same thumb goes on, it is a coin flip (-0.3 to +0.5). Even with no pause bonus,
  the split wins two of the tries: one word across the y-to-m jump fits the strokes worse (about 5
  points), and with no context the language model likes "any" + "more" as much as "anymore".
- Kept: a join choice. When the last two words read as one word scoring within 10 points of the
  split (`JOIN_MARGIN`, pause bonus included), the strip offers it; a pick replaces both words.
  All four tries offered "anymore"; a pick gave "Anymore", and "I don't want it anymore" in context.
- Rejected as default, kept as a lab option: a pause curve per thumb (`GAP_CURVE` 2): 904 of 988,
  same as curve 1, and it did not fix these tries.
- Rejected: weighting pauses harder. Already tried today: more splits in words typed with a pause.

## 2026-12-12. Closed compounds win over their split ("anymore", "anything")

User request: score two words much higher when together they make a common word.

- Rejected: any pair that joins into a known word. In the 8 recordings, 9 of 880 correct word
  pairs join into one ("me at" / "meat" 4 times, "pick up", "there by", "a new"), and in everyday
  text "may be", "a way", "be long", "hold on to" and "some time" would break.
- Kept: a list in two tiers (`TapSwipeCompounds`). ALWAYS (the split is near-never right:
  "anything", "because", "today", "bootleg") gets +16; USUALLY (the split is real English too:
  "anymore", "into", "onto", "everyone", "already") gets +8, so the next word can still split them.
  Common both ways stays off the list ("maybe", "everyday", "sometime", "away"): the strip's join
  choice covers those.
- Kept: the bonus applies only when the strokes also read as the two halves, each in the top 5 of
  its own groups. Without that check: 897 to 903 of 988, from compounds read on strokes that do
  not spell them ("itself" for "is the", "therefore" for "the", "grandson" for "grab some"). With
  it: 905 at 8/8, 12/8 and 16/12; 904 at the defaults 16/8 (fixes "something").
- Emulator, words swiped 250 ms apart: "any more questions", "every one of them", "hold on to it"
  and "it may be late" stay split; "is there anything else" and "i don't want it anymore" join.
  At 120 ms apart "any more questions" joins.
- Rejected: USUALLY at 12: "anymore questions", "everyone of them" even at 250 ms.

## 2026-12-19. Finished words stay put; Shift capitals; word-end check back on

User report: most wrong words are words that changed after the user had typed past them; Shift
mid-sentence does nothing; "and more" read from a-tap, n-y, m-o, r-e with no stroke near d.

New test: `stream_lab.py --live W` replays each recording one stroke group at a time, as the
keyboard reads, and keeps what was shown after each group. `word_fates.py NAME` sorts each word by
what happened after its last stroke; `late_changes.py NAME` lists changes to words already passed.
`lab_all.sh` now runs live (window 2), so its score is the keyboard's.

Measured on the 8 recordings (950 words), before: 817 steady, 80 right when finished but changed
later (59 to 62 visible, 62 of them by the next word's first stroke pulled into the word: "the" to
"then", "my" to "miss"), 4 to 5 right when finished and wrong at the end.

- Kept: stickiness. A word already shown keeps a bonus for staying on the same strokes: 6 for a word
  with a word after it (`STICK`), 6 for the last word (`STICK_LAST`). A last word may still grow
  into a closed compound that starts with it ("any" to "anymore"); without that, every "anymore"
  attempt stayed "any more". Visible flickers 59 to 31, right-then-wrong 5 to 0.
- Kept: the word-end check (`EDGE_COST` 3): a word must start and end near its strokes' ends. Off
  since 2026-12-07 (it cost 2 to 3 words then); with stickiness it gains. Live, window 2:
  none 904, stickiness 902, stickiness + end check 3: 910, end check 4: 910, 6: 906.
- Kept: word window 2 (was 5): 904 at 5, 3 and 2; search per group median 113 to 93 ms.
- Rejected: last-word stickiness 12: flickers 6, but 892 (words typed in pieces stick to the first
  piece: "simple" for "simplest").
- Trade-off: a pair joined while shown stays joined when the next word arrives: "any more
  questions" now reads "Anymore questions" at 250 ms between words.
- Kept: Shift. A gesture typed after Shift gets a capital (caps lock: all capitals), a word edge
  bonus before it (`SHIFT_EDGE_BONUS` 20), and names gain 3 instead of costing 3. One-shot Shift
  and the automatic sentence Shift end with the gesture. Emulator: "I met Paris today", "We saw
  Mike and Anna" (without the name rule: "More and As").
- "and more": the end check makes "and" cost 3 when the swipe ended at y. Mid-sentence "anymore"
  in replay: 28 of 28 tries joined after "I don't want it", "I can't do this", "I'm not sure" and
  others; it splits after "is there", where "any more" is right.

## 2026-12-19. Speed: two contexts only for one-group runs

Profile, largest recording: about 120 ms of decoding a stroke group; main decodes of 1 to 3 group
runs at beam 300 were half of it, and most runs were decoded twice (the two best readings'
contexts). The decoder library has no way to reuse its encoder across contexts.

Lab bug found: search settings (contexts, beam, word cost, units) kept the last run's value when
a run left them out, so a run after `--contexts 1` also used 1. Every run now starts from the
shipped defaults. Comparisons made after such runs on 2026-12-19 were redone.

Live replay, 8 recordings, decoder calls per group (deterministic; milliseconds on the shared server
are not):
- 2 contexts (before): 909 of 988, 9.0 calls.
- Kept: 1 context, 2 for one-group runs (`SHORT_RUN` 1, `CONTEXTS_SHORT` 2): 909, 6.5 calls.
- Rejected: 1 context everywhere: 906, 5.2 calls ("an" for "and" twice, "LTE" for "let").
- Rejected: 2 contexts for runs up to 2 groups: 910, 7.9 calls.
- Rejected: no decode across a pause over 600 ms (1200 before): 908, 6.0 calls; a pause mid-word
  to find a key would force a split.

## 2026-12-19. Benchmark: the text-chat typing test joins; a warm-up run

The user's text-chat typing test (64 words, 52 WPM, 98%) is the 9th recording in `lab_all.sh`.
Baseline: 959 of 1045 (the first 8: 909; this one: 50 of 57). Its first tries match what the phone
showed. The user's corrections were mostly strokes that missed letters ("you" for "your" with no r,
"key" for "keys" with no s, a tap on a for "the"). One keyboard miss: "six of you" for "six if you"
from a swipe that started squarely on i; the start check accepts a neighbouring key at no cost.

Found: the first lab run after the emulator starts reads some words differently ("picked" for
"could", "Kaine" for "alone"; 47 of 57 against 50 warm). The lab skips the keyboard's decoder
preparation. `lab_all.sh` now runs one sentence first. The phone keeps its decoder loaded, so this
should be lab-only.

## 2026-12-19. A tapped s or 's ends the word; backspace takes off just the s

User request: tap s or 's after a word without Peck mode; the taps were dropped as strays or read
as words of their own. And a backspace that removes only an unwanted s.

- Kept: a lone tap on s after a word offers the word + s (`withSuffix`); taps on ' then s offer
  the word + 's. A pause before the s does not count against it (the user may add it late). A plain
  s needs the plural in the language model's list and a word of 3 letters or more; 's is allowed
  after any word. Emulator: "My cats", "I saw John's car", "The dogs ran home", and "The dogs ran"
  with 600 ms before the s (before the pause rule: "The dog a ran").
- Rejected: any plural the dictionaries know. The next word often starts with a tapped s, and the
  last word flickered: "we" to "wes", "little" to "littles", "coffee" to "coffees" (visible late
  changes 36 to 42). With the rule: 37.
- Kept: backspace on a last word whose s came from a swipe (not a tapped s, which is its own group
  and goes with one backspace) first takes off the s or 's, if a word is left ("yours" to "your");
  the next backspace removes the word. The shown word minus its s keeps first place: without that,
  a near tie won ("car" for "cat").
- Benchmark: 959 of 1045, the same errors as before.

## 2026-12-19. Red-team review fixes

A review with no context of the fork found the issues below. Each was checked against the code.

- **Lab hooks in published builds.** Releases are debug builds, so `BuildConfig.DEBUG` gated
  nothing: any app could change the scorer (`SET_SCORER`) and the logs held typed words. Kept:
  the lab receivers require a sender with `android.permission.DUMP` (the adb shell has it, apps
  cannot get it); logs with typed text go behind `TapSwipeDebug.logText`, off by default, turned on
  by the shell-only `SET_LOG`. Rejected: a separate build flag off for published builds. The
  emulator tools install the same APK the phone gets, so they would lose the hooks.
- **Recording marker.** The recorder accepts it only from the keyboard's own package.
- **Stale strip pick.** A pick from a strip shown for older strokes is ignored (the strip updates
  in a moment). Rejected: clearing the strip at each gesture end; it would blink on every stroke.
- **Slow pick.** A pick that times out is dropped, not passed to the stock pick (which replaced the
  whole stretch). A late worker task can no longer take the pending words (a claim flag).
- **Group numbers after a freeze.** The last word, the strip's Shift capitals, Peck choices and
  the join choice now use the numbering after the freeze, and never reach into frozen groups.
- **Strip flag race.** Set only from the current reading.
- **Decoder not loaded.** Groups wait for it instead of being lost.
- **Decoder context.** Set inside the same lock as the decode it serves.
- **Other languages.** Spaceless typing is on only for English subtypes.
- **Learning.** The open words of a commit are learned once a reopen can no longer happen, so a
  misread fixed with a reopen is never learned. Frozen words are learned as before.
- **Reopen after a cursor move.** A selection, a move back, or a jump forward past the commit
  drops it.
- Rejected: commit the stretch when the app restarts input (`restarting = true`). Tried: after a
  chat app clears the field, the commit put the old words back. The stretch is dropped, as before.
- Not changed: the 3 s wait in commit (under the 5 s ANR limit, and needed to read the last
  stroke). The tuned weights still come from one typist; noted in TODO.
- `tools/typing-sim/spaceless_cases.py` replays short cases on the emulator with the text each must
  leave: the s rule, Shift, a Peck pick, reopen.

## 2026-12-19. Learning in spaceless typing (plan: docs/learning-plan.md)

- **65535 pair count (B1).** Fixed: the check and the -1 of `forgetOneUse` run in one write task
  (`ExpandableBinaryDictionary.forgetOneUseIfCounted`), so two forgets in a row cannot both see 1.
  Reads treat 60000 or more as 0, so an entry that already wrapped stops counting. Rejected: a
  clamp in the native update. It needs a native rebuild for the same result.
- **Learn a stretch's words when it ends (C).** Frozen words wait for the commit; open words
  still wait for the reopen chance. Rejected: learn at the end of each sentence. A stretch is
  already about a sentence, and an extra boundary adds state for no case seen.
- **Taking spaceless words back (B2).** Learned spaceless words are fresh, as normal typing's
  are: a delete that reaches one gives back its use and its pair. A new stretch ends the fresh
  words. The fresh list holds 16 words, not 4: a stretch commits a sentence at once.
- **Pair bonus (A).** 3 points at 20 uses, after the word before (half the word bonus). The pairs
  of a word are read once per stretch. Not measured: the lab turns personal history off, as the
  emulator's history comes from simulator runs. The benchmark only shows it is harmless without
  history. Rejected: the same weight as the word bonus (6). A wrong pair costs more than a wrong
  word, and both add up.
- **Key positions from spaceless strokes (D1).** Words that stand teach the touch model through
  the same aligner and plausibility check as normal swiping. Gates: 3 letters or more, a swipe
  (Peck words teach nothing), one finger at a time, and the scorer's top word for its strokes,
  3 points ahead of the next. Strip picks skip the open words. A deleted word takes its samples
  back (the learner keeps 16 batches, not 1). Emulator: six sentences typed 0.3 key heights low
  moved 18 of 19 keys down; all-tap typing taught nothing; deleting "send" and "the" took both
  back. Rejected: the decoder's margin as the confidence gate. Spaceless decodes many spans and
  reranks the decoder's words, so the last decode's margin is not about this word.
- **The scorer uses the decoder's key centres (D2).** The word-end check, the tap anchors, the
  exact-tap miss cost and the apostrophe check measure to the centres the decoder got: the learned
  ones when adaptive geometry is on. The learner still measures to the default centres. Off (the
  default), nothing changes.
- Benchmark with learning off: 959 of 1045, the same total. A few words in recording 8 differ
  between installs of the same build (lab noise; see TODO). A lab switch
  (`--scoring-learned false`) confirmed the scorer's centres: in 31465 calls during a run, the
  learned and default near-letter sets never differed.

## 2026-12-21. Caps lock in spaceless typing

The user had to use Peck mode to type in capitals. On the emulator, caps lock typed "This is Urgent
Now": this keyboard reports caps lock as `ELEMENT_ALPHABET_SHIFT_LOCK_SHIFTED` (element 4), which
spaceless mapped to one capital. Both lock elements now mean all capitals: "This is URGENT now",
"SEND IT today", "OK thanks" (tapped). Words in capitals go to the language model in lower case:
after "CAL ME", "later" scored 6.3 against 9.8 after "cal me".

`spaceless_cases.py` gains Shift and caps lock cases (`^^` caps lock on, `^` off): 18 pass.
Seen on the way: "call" and "hello" read "cal" and "help" at the start of a field. Not a keyboard
problem: the simulator swiped each whole word as one stroke, and its finger passes a key once. The
user types a double letter as two strokes on one key, which the double-letter rule (2026-12-07)
handles. Cases in `spaceless_cases.py` avoid one-swipe double letters for that reason.

## 2026-12-21. A run of taps keeps its words open for the long Peck choice

User report: tapping "chorizo" read "or I do", and the strip offered only "izo" and "zo". The Peck
choices worked on 2026-12-12; the window change of 2026-12-19 (5 words to 2) broke them. The long
choice looks back to the last swipe, but never into frozen words (a red-team fix: frozen groups have
left the scorer). With 2 words open, "or" froze after the "i" tap, so the choice started at "i".

- Kept: words inside a run of taps at the end of the stretch do not freeze while the run lasts, up
  to 32 taps (`PECK_RUN_MAX`). The keyboard and the lab share the rule (`freezeCount`). A swipe ends
  the run, and the words then freeze as before. Benchmark 959 of 1045, unchanged. Emulator:
  "chorizo" alone, "I like chorizo" and the 20-letter "internationalization" all come out whole.
- Rejected: window 5 again. It only moves the limit to 5 tapped words, and the 2-word window is
  what keeps finished words from changing.
- Rejected: let the long choice reach into frozen words. Their strokes have left the scorer, so a
  pick could not take the frozen text back out cleanly.
- Rejected: a cap of 16. No reason behind it; real words reach 20 letters. Past 32 taps, a sentence
  tapped with no swipe freezes again, so reads stay cheap.

## 2026-12-21. Second outside review: 12 findings fixed

A fresh reviewer read the code since v0.9.0. All 12 findings held up in the code. What changed:

- **Learning.** The words open at a commit wait for a possible reopen. The next key now learns them;
  it used to discard them, so most sentences lost their last two words. After a reopen, the first
  word is learned after the last final word, not after the word before the stretch. Key evidence of
  words that froze just before the commit is kept. A word is fresh (a delete gives its use back)
  only if it was really learned, so an incognito field cannot unlearn anything.
- **Key positions and deletes.** The batches a delete can take back end with the fresh words.
  Rejected: storing the batch in each fresh word. Learning a word and its batch happen in two calls,
  and only the same word twice in one sentence, once by Peck, still picks the wrong batch.
- **Peck choices.** Each tapped letter keeps its own Shift, the words before keep theirs, and a
  joined word takes the Shift of its first half. The long choice ends at 32 taps (`PECK_RUN_MAX`);
  the scorer counts taps that already left it, so the run cannot look short again after a freeze.
  Rejected: 20 letters, the reviewer's number. The user prefers 32.
- **Strip.** After an ignored pick, a second tap still goes to spaceless typing. A reading with no
  open word clears the strip.
- **Shift.** A reading does not touch the shift state while a manual Shift is on. Rejected: reading
  Shift at touch-down. The late reading would still switch the keyboard back on screen.
- **Backspace.** With only final words left, it is an ordinary backspace at once. Held after a
  commit, it repeats; the words are learned first, so each word the delete reaches gives its use back.
- **Logs.** Every log line with typed text, FUTO's included (text writes, key presses, autocorrect, spell checker),
  now needs `TapSwipeDebug.logText`. Published builds are debug builds, so `BuildConfig.DEBUG` is on
  for users. The decoder's 5-minute switch in the developer settings still works. Rejected: a release
  build. It needs the signing key, which is not on the build server, and would not update installed
  copies signed with the debug key.

Tests: new cases in `spaceless_cases.py`, run on the old build first to check that they catch the
bugs. A name hides a lost Shift ("Sarah"), because the decoder capitalizes names; the case uses "house".

## 2026-12-21. Taps that read as no word get a Peck choice

User report: one or two tapped letters got no Peck choice until about the third. At the start of a
stretch the search drops taps that form no word ("b", "hm") as strays, and the choices were built
only when the reading had a word. Now such taps are offered as typed, in the middle slot.

- Rejected: showing the letters in the text as well. A brushed key would then stay in the text at
  the next space or punctuation. Open question for the user: a space still drops unpicked letters.

## 2026-12-22. Word history strip: the text is the history

The strip (docs/strip/DESIGN.md) shows the words of the field's own text around the cursor. The keyboard
remembers only the other readings, by position, and moves them when the text changes.

- Rejected: a separate list of the words typed. Peck words, punctuation, backspace, hand edits and
  apps that clear or change the field would each have to keep that list right, and any miss would make a
  swipe change the wrong place.
- Rolling a word first commits all the open words. Rejected: keeping the words after it open. The search
  reads the open words together, so a chosen word would have to be pinned inside it.
- What a roll teaches waits for the next key press, so a word rolled past is never learned.
- The strip has one Peck reading, every tap back to the last swipe, also when the search gave some
  of those taps to the swiped word ("some" and "ch" read as "speech", before "orizo").
- Only while spaceless typing works in the field. Password fields, addresses, and other languages
  keep FUTO's strip and height.

## 2026-12-22. Spaceless typing obeys blocked words

`TapSwipeStreamScorer.words` drops words on the user's blocked list, in any capitals, and words that the
offensive-words and slur settings block. Before, it typed them. Peck still types any word as tapped.

- Rejected: filtering the decoder's raw list. A blocked word may be the stem of an allowed one (the
  s rule adds "cats" to "cat").

## 2026-12-22. Word menu: votes, reset and never

- A vote is 5 on the Strength scale and 1 point of score (`TapSwipeWordVotes`), added in
  `TapSwipePersonal.wordBonus`. Saved in its own preferences file. The step is not yet measured on the
  recordings.
- Reset history deletes only when the menu closes, so Undo has nothing to rebuild. Rejected: deleting at
  once and writing the counts back; the dictionary has no call to set a count.
- Never stores the word in lower case in FUTO's blocked list, and a lower-case entry now blocks every
  capital form, also in FUTO's own suggestions. Rejected: storing each form; the list would show
  the same word three times.
- Never does not delete the word's history, so restoring the word restores its strength.
- The menu covers the keys. Rejected: a card above the keyboard, where touches belong to the app.

## 2026-12-22. Strip: the word follows the finger without coroutines

Each finger move started a coroutine that moved the word. One that ran late cancelled the slide back, and the
word stayed between rows (1 of 24 quick flicks on the emulator; 0 of 72 after). The position is now set
directly, and one job slides it back.

## 2026-12-22. Strip: no reading inside a batch of edits

A swipe on an earlier word moved the cursor, read the text back to check it, and then replaced it, all in
one batch. A Jetpack Compose field applies a batch only at its end, so the check read the old place and
refused the swipe. `RichInputConnection.replaceText` now checks before the batch and reads again after it.
Rejected: no batch at all. The app would then report every cursor step, and the strip would jump.
The typing test has a Compose field for this (`spaceless_cases.py --field=compose`).

## 2026-12-22. Show me how: the cheapest plan, not a fixed half per thumb

`TapSwipeHowTo` gives each stroke, each key past the middle, each key of swiping and each tap during the
other thumb's swipe a cost, and takes the cheapest plan. The costs come from a search over 591 recorded words,
with "this" as [thi] s and "chorizo" as c, [hoio], r, z as fixed answers.

- Played on the emulator at 100 ms per letter, 40 words twice: 70 of 80 read right, 63 with fixed halves.
- With 220 ms per letter "[thi] s" is read as two words. In the recordings the s follows after about 40 ms.
  So the demo ends with one round at typing speed.
- Rejected: fixed halves ("this" took three strokes); one pass over a double letter (3 of 10 words read right).

## 2026-12-22. Show me how: two swipes at once

The first cost model let one thumb only tap while the other swiped, so "what" and "world" came out as taps.
Now both may swipe. A hop costs by the square of its length, more when the thumbs take turns, plus the wait.
A third stroke costs extra. The costs satisfy "this", "what", "world" and "chorizo", and 18 of 20 more words
with a clear answer ("town" and "happy" differ).

- Read back on the emulator, on the 43 common words where the two models differ: 39 right with each.
- Strokes per word on the recorded words: 2.18, was 2.30.
- Rejected: a cost by plain distance. With one cost for all hops it gave the four words but cut long single
  swipes ("great" lost its t). With a lower cost for a swipe nothing interrupts, "what" became w-a-t and h.
  Also rejected: a list of words with fixed answers.

## 2026-12-22. Show me how: join one thumb's short swipes

A thumb that has swiped pays 0.4 extra to start another stroke. "garbage" went from four strokes to two.
On the emulator, 15 words three times each: 45 of 45 read right, 39 before.

- Rejected: charging only a second swipe. Words then broke into extra taps ("weekend", "coffee").
- Rejected: 0.5. It also joins "breakfast" (still two left swipes), but breaks "coffee" into taps.

## 2026-12-22. Show me how: practice

- `TapSwipePractice` compares the fingers with the shown strokes; the keyboard does not read them. Rejected:
  typing for real and checking the word read. A slow or paused try is read as other words, and it would
  change the user's text and what the keyboard learns.
- A letter may come one early, because two thumbs are never exactly in turn.
- A mistake starts the whole word again, so a finished try is one whole right try. Rejected: only the
  wrong stroke again.
- The round at typing speed is gone: the user now types the word instead.

## 2026-12-22. One Peck choice in the suggestion strip, and no pin setting

Replaces the 2026-12-12 choice to offer two. The left slot now holds every tap back to the last swipe, as
typed, up to 32. The right slot always shows another reading. The word history strip does the same.

- Rejected: keep the short choice (the last tapped word) as well. Two crosshairs look alike, and the user
  has to read both.
- Taps the search gave to a swiped word now count too ("some" and a tapped "ch" read as "speech").
- **Pin Peck mode to the toolbar** is gone: the tour teaches the flick down on the space bar. A button
  already pinned stays, and the toolbar's own editor can still pin it.

## 2026-12-22. A tour that asks about each feature

The settings open it once for a new user (TapSwipe off). Each feature has a page with an animation, what it
is and why to turn it on. Yes turns it on and starts its lessons. No skips them. Order: `TapSwipeTour`.

- Rejected: one page with ticks and one Apply button, with Undo. Built first, then replaced: a new user
  cannot judge a list of names. The tour needs no Undo, as each page can turn its feature off.
- The enter key's corners start empty and the user fills them in the tour. Rejected: preset signs.
- The lessons run on the real keyboard in a field that asks for no learning. Rejected: a drawn keyboard. It
  would not teach the real keys.
- Master Mode is asked last and not recommended: a beginner needs the letters.

## 2026-12-22. The lessons play and check every step

The user found the first lessons too much like filling in text boxes, and the practice left its box empty.
Now each lesson is a reply in a chat. The player of "Show me how" plays it on the keys, then the user does
the same, and the reply grows on the page. `TapSwipeScript` has the steps: words, and also Shift, the
space bar, backspace, the comma pull, the enter key swipes and a roll on the strip.

- Rejected: typing for real in each lesson. The keyboard may read another word, and a beginner cannot tell
  their slip from the keyboard's. The last page is free typing for real.
- A wrong key starts only that word or press again, not the whole reply.
- The examples are everyday replies ("Party", "Nice", "On Friday"). Rejected: the words of our tests
  ("chorizo", "zorbo").
- The strip shows the lesson's words and takes the roll itself, so no learned word can change the example.

## 2026-12-22. The space bar keeps tapped letters that read as no word

"plan", space, "b", space gave "plan": the search drops a tap that fits no word, as a stray touch. Now
the space bar writes taps at the end of the open words as typed. A backspace right after it opens the
words again with the letters still there. In the recordings, 11 of 197 stretches end in a dropped tap,
and 2 of those end with a space.

- Rejected: keeping them at every end of the words (punctuation, a cursor move). Most dropped taps in
  the recordings end that way, and some are stray touches.
- Rejected: learning them, as a Peck pick does. A stray touch must not become a word.

## 2026-12-23. One press of More or Less stays 1 point

Measured with `stream_lab.py --votes`: More on every misread word of the recordings at once, or Less on
every wrong word that appeared. Of 1045 words, 959 are right without votes.

| Presses | More: right | fixed / broken | Less: right | fixed / broken |
|---|---|---|---|---|
| 1 | 963 | 6 / 1 | 968 | 11 / 1 |
| 3 | 974 | 17 / 1 | 970 | 17 / 5 |
| 6 | 973 | 24 / 8 | 965 | 21 / 14 |

- Three presses win most of what votes can win. Past that, other words break. The rest of the misreads
  are not a matter of points: the decoder does not offer the word, or the spaces are wrong.
- Rejected: 2 or 3 points a press. The second press would already reach the range where words break.

## 2026-12-23. The space bar drops stray letters again

Undoes "The space bar keeps tapped letters that read as no word" (2026-12-22, in v0.10.0). The user often
gets stray letters while typing, and they showed up in the text. The count in the recordings (2 of 197
stretches) made them look rare: a typing test is more careful than daily typing.

- Kept: the crosshair choice on the strip types such letters exactly, when they are meant.
- Rejected: a setting for it. The crosshair choice and Peck mode already cover the need.

## 2026-12-23. A slide on the space bar hands the touch to the keyboard

With words open, spaceless typing took every touch of the space bar: a slow slide counted as a hold (the
language menu), a quick one as a tap. Now a sideways slide finishes the words, and the keyboard gets the
touch from where it began, so its own cursor slide and its settings apply.

- Rejected: moving the cursor in `TapSwipeSpaceless`. It would copy the keyboard's slide and miss its
  settings (off, languages, cursor).
