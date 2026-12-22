# TapSwipe v0.10.0

Type whole sentences with taps and swipes and no spaces. The keyboard finds the words.

**Install:** the APK below sits next to the official FUTO Keyboard. Turn on
**Settings → TapSwipe → TapSwipe input model**. Spaceless typing is on by default with it.

## Added

**Spaceless typing** (English only)
- Finds words and spaces from your strokes, with one or two thumbs.
- The newest two words can still change as you type; older ones are final. Adjustable with
  **Words kept open**.
- Tap s or 's after a word to add it: "cats", "John's".
- Shift capitalizes the next word. Double-tap Shift for all capitals.
- Slide from c, v, b or n to the space bar for a comma.
- Slide up on the space bar to finish the words without a space.

**Suggestion strip**
- Other readings of the last word.
- The last two words joined, when they also read as one ("any more" / "anymore").
- Your taps exactly as typed, marked with a crosshair. Picking them teaches the word.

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
