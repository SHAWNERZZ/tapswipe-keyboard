# TapSwipe v0.10.0

Type whole sentences with taps and swipes and no spaces. The keyboard finds the words.

**Install:** the APK below sits next to the official FUTO Keyboard. Open its
settings and follow the tour, or turn on **Settings → TapSwipe → TapSwipe input model** yourself.

## Spaceless typing

Most swipe keyboards read one word at a time: swipe, lift, and the word is done. TapSwipe reads the
whole run of strokes together. Tap some letters, swipe others, use both thumbs, and never touch the
space bar. After each stroke, the keyboard compares the ways to cut the run into words. It weighs the
shape of your strokes, the pauses between them, and which words make sense together, then shows the
best reading as you type.

This means you do not have to plan where a word ends, and a later stroke can settle an earlier one.
Tap "any" and swipe "more", and the next word helps decide between "any more" and "anymore". The newest
two words stay open to change, and older ones are final, so finished text does not move under you. When
it guesses wrong, backspace takes back a stroke, not a letter. It learns the words you use as you go.
All of it runs on your phone.

## Added

**Learn TapSwipe** (**Settings → TapSwipe → Learn TapSwipe**)
- A tour that shows each feature and asks if you want it. The keyboard then plays how it works, and you do
  the same.
- Opens by itself the first time, while TapSwipe is off.

**Spaceless typing** (English only)
- On by default with the input model. **Words kept open** sets how many words can still change.
- Tap s or 's after a word to add it: "cats", "John's".
- Shift capitalizes the next word. Double-tap Shift for all capitals.
- Slide down from V to the space bar for a comma.
- Slide up on the space bar to finish the words without a space.
- Press space after letters that read as no word ("plan b") and they stay as you tapped them.

**Suggestion strip**
- Other readings of the last word.
- The last two words joined, when they also read as one ("any more" / "anymore").
- Your taps exactly as typed, marked with a crosshair. Picking them teaches the word.

**Word history strip** (off by default: **Settings → TapSwipe → Word history strip**)
- A taller strip with the words you typed, and other readings above and below each one.
- Swipe a word up or down to change it, also a word further back.
- Tap a word to put the cursor there.
- Hold a word to make it win more or less often, reset it, block it, or see how to type it.

**Backspace**
- Takes back the last stroke while words are open.
- Takes off just a final s ("yours" to "your").
- Right after a space, reopens the words so you can fix them.

**Peck mode**
- Flick down on the space bar to type the next word exactly.

**Learning**
- Words and word pairs you type often win close calls.
- Deleting a word right after typing it takes back what it taught.
- With **Adaptive key geometry** on, spaceless typing learns where your fingers land.
- New screen: **Settings → TapSwipe → Learned from your typing**.

**Testing**
- Stream test: records your strokes for whole sentences, types nothing.

## Changed

- Typing test: the prompt sits right above the keyboard, and there are new spaceless word lists.
- With spaceless typing off, other readings of a finished word come first in the strip.

## Removed

- The 0.9.0 auto spacing and its settings: space after a pause, automatic word split, and rejoin.
  Spaceless typing replaces them.
- **Pin Peck mode to the toolbar**. A button you pinned stays. You can still pin it in the toolbar's editor.

## Fixed

- **Privacy:** typed words and key presses were written to the system log. Other apps cannot read
  that log, but bug reports include it. Updating is recommended.
- The typing test recorder accepted a recording request from another app's text field.
- A finger held still during a two-thumb gesture was read as a swipe, not a tap.
- Two decodes at once could mix up their context words.

## Known issues

- Some informal words ("nope", "hmm") cannot be swiped until you type them once in Peck mode.
- Words tapped letter by letter are recognized up to 6 letters. For longer ones, pick the crosshair
  choice.
- Look-alikes such as "quiet" / "quite" can come out wrong.
- If a mild word never appears, turn off **Block potentially offensive words**.

Signed with the public upstream debug keystore, like earlier TapSwipe releases.
