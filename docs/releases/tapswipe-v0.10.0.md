# TapSwipe v0.10.0

**Spaceless typing.** Type a whole sentence with taps and swipes and no spaces. The keyboard finds
the words and the spaces together, from the whole stretch of strokes. It replaces the timer-based
auto spacing of 0.9.0.

Install the APK below. It sits next to the official FUTO Keyboard. Turn it on at
**Settings → TapSwipe → TapSwipe input model**. **Spaceless typing** is on by default while the
input model is on. Turn it off in the same screen to type with spaces.

Everything since v0.9.0 (2026-11-14), 58 changes.

## New: spaceless typing

### How it reads

- **One search over the whole stretch.** Each gesture (all fingers down, then up) is a group. After
  each group, the keyboard reads the open groups again. It tries every way to cut them into words
  and scores each cut with the FUTO swipe decoder and its language model. The best reading shows as
  you type.
- **Pauses help, but are not rules.** A short pause between strokes argues for one word, a long
  pause for a word break. They are soft evidence, so other evidence can still win when your pace
  changes. The pause before a tap is measured from when the finger touched down, not when it lifted.
- **Two thumbs.** When both thumbs type at once, the keyboard also reads the run with one stream per
  thumb, and keeps the better reading ("sitting", "simplest", "the photos").
- **Double letters.** Two strokes on one key in a row read as a double letter: tap then tap, tap
  then a swipe from that key, a swipe ending on it then a tap, or two swipes meeting on it ("soon",
  "apples", "funniest"). A swipe that ends a little off the key still counts.
- **A lone tap means its own letter.** Taps that form no word ("b", "hm") are offered in the
  suggestion strip as typed. Unpicked, they are treated as stray taps.
- **Contractions.** A swipe through the apostrophe key reads "I'm", "it's", "I'll", "don't",
  "we're" and "can't".
- **Closed compounds.** "anything", "because" and "today" win over their split; "anymore", "into"
  and "everyone" win unless the next word says otherwise. Only when your strokes also read as the
  two halves, so "is the" does not turn into "itself".
- **Quick continuations stay one word.** "anymore" typed in one quick motion stays one word.
- **Names and dates.** Weekdays and months do not count as names.
- **A tapped s or 's ends the word.** Swipe "cat", tap s: "cats". Swipe "John", tap ', tap s:
  "John's". A pause before the s does not matter.

### Words stay put

- **Words kept open** (setting, default 2). Only the newest words can change as you type. Older
  words are final: a late stroke cannot change them, and a long sentence costs no more to read than
  a short one. 0 keeps the whole sentence open. While you tap with no swipe, the tapped words stay
  open too, up to 32 taps, because they may be one word you are spelling out.
- **Finished words resist the next stroke.** A word you have typed past keeps a bonus for staying as
  it is. In the developer's recordings, words that changed after being typed past fell by half.
- **The end check.** A word must start and end near the keys its strokes start and end on.

### The suggestion strip

- **Choices for the last word.** The middle slot shows the reading. The sides show Peck choices when
  the stretch ends in taps, else the next best words for the same strokes. A pick replaces only that word.
- **Join choice.** When the last two words also read as one ("any more" / "anymore"), the strip
  offers the joined word. A pick replaces both.
- **Peck choices.** Taps at the end of the stretch, exactly as typed, with the Peck crosshair: a
  short one (the last tapped word) and a long one (every tap back to the last swipe, up to 32).
  Swipe "plan", tap "b", pick "b": "Plan b". Each letter keeps its own Shift. A Peck pick is learned, so you can swipe it later.

### Capitals

- **Shift** capitalizes the next word, anywhere in a sentence, and starts a new word there. A
  capitalized dictionary word after Shift is likely a name, so it gets a bonus instead of a cost.
- **Caps lock** (double-tap Shift) types in capitals: "This is URGENT now". Tap Shift to leave it.
  No more Peck mode for capitals.
- The first word of a sentence gets its capital, and "i" becomes "I".

### Fixing text

- **Backspace takes back strokes.** With words open, a backspace removes the last gesture and the
  words read again.
- **Backspace removes just an s.** If the last word ends in an s its strokes read ("yours"), the
  first backspace removes the s ("your"), the next one the word.
- **Backspace right after a space reopens the words.** The committed open words come back as open
  words, strokes and all, so a misread is fixed with backspaces on strokes, not by deleting text.
- **Fixing mode.** With the cursor inside a word, letter keys type normally, so you can fix letters
  one by one. Between words, spaceless typing works as usual and adds a space before the next word.
- **A cursor move commits** the open words as they read.

### Keys and gestures

- **Space bar:** a tap commits the open words and types a space, so a double space still ends a
  sentence. A slide up commits them with no space.
- **Comma:** a slide from c, v, b or n onto the space bar types a comma.
- **Peck without the Peck key:** a flick down on the space bar toggles Peck mode for the next word.
- **The Peck key** commits the open words, then types the next word exactly as you tap it.
- **Long press works.** Hold a letter for its popup (digits, accents), hold delete to repeat, hold
  the space bar for the language menu. The long press fires at once after the handoff.
- **Spacing around digits, quotes and brackets.** A space goes in before a digit or an opening
  quote, none after an opening bracket, none before punctuation.

### Speed

- Each stroke reads in under half the time it took in early December: smaller beams for long runs
  and extra decodes, fewer contexts per run, and no decode for a run with a long pause inside.
- A long sentence no longer gets slower as it grows.

### Languages

- Spaceless typing is English only for now: its word lists and rules are English. Other languages
  type as before.

## New: learning

- **Learned from your typing** screen, now under **TapSwipe → Tools**. The words and word pairs you
  type most, with search. Tap a word to see the words you type before and after it.
- **Words you type often win close calls** (a bonus from how often you typed the word). Spaceless
  typing uses it too.
- **Word pairs you type often win close calls** in spaceless typing ("see you" after "see").
- **A deleted word gives back its use.** Delete a word right after you typed it, before the next
  word, and one use of it and of its pair comes out of the learned history. In spaceless typing this
  covers the whole sentence just committed. Never below zero.
- **Learning waits until a word stands.** Spaceless typing learns the open words when you go
  on typing after them. Words you fix with a reopen are never learned.
- **Key positions from spaceless typing.** With **Adaptive key geometry** on, words typed spaceless
  teach where your fingers land, as normal swiping does. Only words the keyboard was sure of, typed
  one finger at a time, with a swipe in them. A deleted word takes its samples back. Spaceless
  typing also reads your strokes against the learned positions.

## Changed

- **Spaceless typing is the only automatic spacing.** Removed: space after a pause and its countdown
  bar, automatic word split, short-swipe split, and the rejoin of a split word. Their settings are
  gone.
- **The Learned from your typing** screen moved from Personal dictionary to TapSwipe settings.
- **Typing test:** a one-line prompt pinned right above the keyboard, and a mixed spaceless word
  list.
- **Two-thumb gestures:** a finger that does not move in a two-finger gesture is a tap with its
  letter.
- **With spaceless typing off:** after a word is committed, its other readings come first in the
  suggestion strip.

## Fixed

- **A pair count could show 65535 uses** on the Learned screen. Two quick deletes of one word could
  both take a use off a count of 1. Fixed, and counts that already wrapped count as zero.
- **A slow commit could type words twice** ("moving in to a moving in to a").
- **The comma lost its space** after a stray tap ("dogs,2").
- **A digit after a word had no space** ("This5"), and the whole open sentence was underlined.
- **A strip pick right as you started the next word** could replace the wrong word.
- **A strip pick that took too long** could replace the whole sentence with one word.
- **Strokes typed before the swipe model loaded** were lost.
- **Caps lock** typed one capital per word.
- **Shift right after a swipe** could be cancelled by the late reading of the word before.
- **A second tap on the suggestion strip** could replace all the open words with an old choice.
- **Deleting in an incognito field** could take a use away from a word learned elsewhere.
- **The long Peck choice lost letters** once the words before it froze ("chorizo" offered "izo").
- **Two threads could mix their contexts** in the shared swipe decoder.
- **After a cursor move,** a later backspace could reopen old text that only looked the same.

## Privacy

- **Test hooks are closed to other apps.** The developer tools that change scorer settings from a
  computer now answer only the adb shell. Before, any app on the phone could change them.
- **Typed text is kept out of the system log.** Earlier TapSwipe builds are debug builds, and they
  logged typed words and each key pressed. Other apps cannot read that log, but adb and bug reports
  can. These lines are now off unless a developer turns them on (over adb, or for the swipe decoder
  with the 5-minute switch in the developer settings).
- **Recording only from TapSwipe's own screens.** The typing test and stream test recorder ignores
  a recording request from any other app's text field.

## For testers and developers

- **Stream test** (TapSwipe → Tools): type whole sentences with no spaces; the keyboard only
  records your touches.
- **Stream lab** (`tools/typing-sim/stream_lab.py`): replays recordings through the keyboard's own
  scorer on an emulator, group by group as the keyboard reads (`--live`). `lab_all.sh` scores all
  recordings: 959 of 1045 first-try words (91.8%) over 9 recordings.
- **`spaceless_cases.py`:** 35 emulator cases with the text each must leave (the s rule, Shift,
  caps lock, Peck picks, reopen, learning and forgetting).
- **`log_privacy.py`:** types with logging off and searches the system log for the typed words.
- **`word_fates.py`, `late_changes.py`:** count words that change after you type past them.
- **`replay_windows.py`:** plays chosen moments of a recording through the real keyboard.
- The emulator starts from a saved snapshot in about 15 seconds.

## Notes and known limits

- Spaceless typing is new. Words the swipe decoder never offers for your strokes cannot be read
  ("nope", "hmm"): type them once with Peck, and they are learned.
- A word tapped letter by letter can be at most 6 letters long.
- Close pairs like "quiet" / "quite" and "butter" / "bitter" still go to the language model's
  favourite.
- If a mild word you swipe never appears, turn off FUTO's **Block potentially offensive words**.
- The APK is signed with the public upstream debug keystore, like earlier TapSwipe releases.
