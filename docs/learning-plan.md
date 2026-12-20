# Learning plan for spaceless typing (2026-12-19)

Four parts. Order: B1, then C with B2, then A, then D. A pair bonus is only safe once wrong pairs
can be taken back (B), and the key-position learner wants the same "when is a word final" moment
as word learning (C).

## Where learning stands

| Kind | Spaceless writes it | Spaceless reads it |
|---|---|---|
| Word use counts | yes: frozen words at once, open words after the reopen chance | yes: `wordBonus` (6 at 20 uses) |
| Word pair counts | yes, with each word | no: `pairCount` has no caller |
| Peck words (forced valid) | yes, on a Peck pick | yes: known words |
| Key positions (touch model) | no | only through the decoder, when the setting is on |
| Taking a use back | no: spaceless words are never "fresh" | - |

## B1. The 65535 pair count

`forgetOneUse` checks counts on the calling thread; the -1 runs later on the dictionary's write
thread. Two forgets in a row both see 1, and the second wraps the 16-bit count to 65535.

- Do the check and the -1 in one write task (`ExpandableBinaryDictionary`). Writes run one at a
  time, so the second forget sees the first one's result.
- Reads treat a count of 60000 or more as 0 (the bonus, the "Learned from your typing" page), so
  an entry that already wrapped stops counting.

## C. Learn a stretch's words when it ends

Today frozen words are learned the moment they freeze, mid-sentence. Change: they wait for the
commit, with the open words still waiting for the reopen chance. One moment for everything learned
from a stretch: words, pairs and key positions.

## B2. Spaceless words can be taken back

- `spacelessLearn` notes each learned word as fresh, as normal typing does. A delete that reaches
  into it gives back one use of the word and its pair (the stock rule).
- A new stretch clears the fresh list, as the next letter does in normal typing.
- The fresh list grows from 4 to 16 words: a stretch commits a sentence at once.
- A forgotten word also takes back its key-position samples (D).

## A. Word pair bonus

- In the scorer, a word after `prev` gets `PAIR_WEIGHT * strength(pairCount(prev, word))`. Start
  at 3 (half the word bonus); a lab option to vary it.
- The pairs of one `prev` are read once per stretch and cached in the scorer.
- Not used for the first word of a stretch with no context.
- Check: the benchmark must not drop. The emulator's history comes from the simulator, so the
  benchmark cannot show the gain; the phone test can.

## D. Key positions from spaceless strokes

### D1. Spaceless adds samples

For each word learned at the end of a stretch (C), its strokes go to `TapSwipeLearner` through
the same aligner and plausibility check as normal swiping. Gates, from `onWordFinalized`:

- The adaptive geometry setting is on, and the field allows learning.
- 3 letters or more, at least one swipe (Peck words never teach).
- One thumb: no stroke from a second finger, no two strokes overlapping in time.
- Confident: the word is the scorer's top candidate for its strokes, ahead of the next by
  `SPACELESS_MARGIN` points (start: 3, the scale of the end check).
- Not a word changed by the user: a strip pick or a Peck word is skipped (a strip pick of a
  composing word is the stock "correction" case; spaceless picks are left out at first).

Samples wait with the words: frozen words' samples are built at the freeze (their strokes leave the
scorer then) and recorded at the commit; open words' samples wait for the reopen chance.

Undo: the learner keeps the last 16 batches, not 1, and a forgotten word (B2) takes back its batch.

### D2. The scorer uses the learned positions

The decoder already gets the shifted key centres when the setting is on. The scorer's own checks
(`nearLetters` for the word-end check, tap anchors, exact-tap miss cost) still use the default
centres, so they can disagree. They switch to the same shifted centres, computed once per layout
install, as the decoder gets. The learner keeps measuring against the default centres, as it must,
or it would chase its own shifts.

### D test

On the emulator, with the setting on: type with a finger that lands off-centre on some keys (the
simulator's finger model), check that the touch model's shift for those keys moves the right way,
and that two-thumb words and Peck words add nothing.
