# Word history strip

Status: draft, 2026-12-21. Waiting for the user to confirm. Try `mockup.html` in a browser.

A setting replaces FUTO's suggestion strip with a history of the words you typed. The idea comes from
Nintype. The look, the menu and the scoring are our own.

## What it shows

- The newest word is at the far right. When the next word starts, the words slide left.
- The middle row is the text as it stands. Each word can have one other reading above and one below.
- Words that no longer fit slide off the left edge. The row fades there.
- No next-word predictions. With nothing typed, the strip is empty.
- Height: 72 dp, against 40 dp now. The menu button and the voice button stay at the ends.
- Words typed without spaceless typing (Peck mode, fixing a word) join the row with no other readings.
- Punctuation stays on its word ("test,"). A swap keeps it.
- Clipboard and autofill chips still take the strip over until you type.
- Password fields: no history. Nothing in the strip is saved. It clears when the text box closes.

## Swapping a word

- Swipe up on a word: the reading below moves into the text. Swipe down: the one above does. The strip
  follows the finger. The old word takes the free place, so the opposite swipe brings it back.
- Works on every word in the strip while its text is unchanged. The keyboard checks the text first. A
  word edited by hand leaves the strip, and so do the words before it.
- An open word that you swap is final, and so are the words before it. Later strokes cannot change it.
- Learning follows the swap: the old word gives its use back, the new one is learned.

## The Peck reading, and joined words

- When the last strokes are taps, the newest word gets the letters as typed, with the crosshair. There
  is one Peck reading: every tap back to the last space or swipe, up to 32.
- If the taps read as several words ("or I do"), a line under them shows what the Peck reading
  replaces. A swap turns them into one word, in the text and in the strip. Swapping back restores them.
- A joined word ("any more" to "anymore") works the same way.
- Order when there are more than two: Peck, joined word, next best reading.
- Taps that read as no word ("b"): the crosshair word stands alone at the right. A swipe picks it.

## Tap and hold

- Hold: the word menu.
- Tap: nothing in the first version, so a stray touch changes nothing. Idea to try later: a tap puts
  the cursor at the end of that word, to fix it by hand.

## The word menu

One card, above the word, with three parts:

1. The word, and in plain words what the keyboard knows: "Typed 23 times", "New word", "You taught this".
2. How easily it wins. Three ideas, all in the mockup:
   - **A. Slider (recommended).** Never, Less, Normal, More. It shows the current state and changes it
     in one control. "Never" is the delete.
   - **B. Buttons.** More, Less, Never suggest, with the state as a line of text.
   - **C. Icon row.** Smallest; needs learning.
3. **Show me how**: plays the word on the keys, one color per thumb.

"Never" shows Undo for a few seconds. The word stays in FUTO's list of blocked words, where it can be
restored. It can still be typed with Peck.

## "Show me how"

Letters left of the middle belong to the left thumb, the rest to the right. Letters in a row for one
thumb become one swipe, a single letter becomes a tap. The keys play them in order. Two letters on one
key in a row play as a swipe and a tap. The tutorial uses the same player.

## How it fits the code

- **History:** a list kept by `TapSwipeSpaceless` and `InputLogic`: text, other readings, position. The
  scorer already has the next best words when a word becomes final (`lastWordsFor`), so no extra decode.
- **Swap in the text:** mark the word, replace it, put the cursor back. Risk: some apps handle this
  badly. Test in several; where it fails, the word does not swap.
- **Votes:** one more term in `TapSwipePersonal.wordBonus`, which every decode path uses. More +4, Less
  -4 to start; tune in the lab. Kept in their own small file, so clearing the history keeps them.
- **Never:** FUTO's `SuggestionBlacklist`. The spaceless scorer does not check it today, nor
  FUTO's setting that blocks offensive words. It must check both. Fix this before v0.10.0 either way.
- **Strip:** a new composable beside `SuggestionItems` in `ActionBar.kt`. The height is used in the
  keyboard's size sums (`UixManager`, `KeyboardSizingCalculator`), which must read the setting.

## Order of work

1. The strip, its setting, the history, and swapping words.
2. One Peck reading. Remove the short choice and the **Pin Peck mode** setting (backup first). A button
   already pinned stays.
3. The word menu, votes and Never.
4. "Show me how". Then the tutorial and the setup button.
5. Later: the strip follows the cursor when you slide it back with the space bar; tap to move there.

Each step ships as a dev build to try. The old strip stays the default until the new one feels right.
