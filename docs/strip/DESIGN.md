# Word history strip

Status: confirmed by the user 2026-12-21. Building in the order below. Try `mockup.html` in a browser.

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

## Rolling through a word's readings

- Each word is a roller with up to three readings. Swipe up: the one below comes to the middle and into
  the text, the middle one goes up, and the top one goes round to the bottom. Swipe down: the
  opposite. Three swipes one way come back to the start. With two readings it goes back and forth.
- The strip follows the finger. Every word in it can roll while its text is unchanged. The keyboard checks
  the text first. A word edited by hand stays in the strip without its other readings.
- Rolling any word makes all the open words final. Later strokes cannot change what you chose.
- Learning follows the roll, once you go on typing: only the reading you leave in place is learned.

## The Peck reading, and joined words

- Only on the word being typed. A space, punctuation or the next word takes the Peck reading away, and the
  next best reading fills its place. A Peck reading you chose stays, so you can still undo it.

- When the last strokes are taps, the letters as typed are one of the newest word's readings, with the
  crosshair. There is one Peck reading: every tap back to the last space or swipe, up to 32. It sits
  below, so one swipe up picks it.
- If the taps read as several words ("or I do"), a line under them shows what the Peck reading
  replaces. Rolling to it turns them into one word, in the text and in the strip. Rolling on restores them.
- A joined word ("any more" to "anymore") works the same way.
- Order when there are more than two: Peck, joined word, next best reading.
- Taps that read as no word ("b"): the crosshair word stands alone at the right. A swipe picks it.

## Tap

A tap puts the cursor at the end of that word. The strip marks the word. What you type next goes in there,
in the text and in the strip; backspace works on that word. A tap on the newest word goes back to the end.

## The word menu (hold)

- **Strength**, 0 to 100, with a bar. 50 is the dictionary's own rating. Typing the word often adds up to
  30. A line says where the number comes from: "Typed 23 times: +30. Your changes: -5."
- **Less** and **More** change it by 5 a press; holding the button keeps going. No fixed levels.
- **Reset** is there only when there is something to reset. The first press clears your changes
  ("Reset changes"). When there are none, it reads "Reset history": it clears how often you typed the
  word and its pairs, and Strength goes back to 50. Undo shows after each until the menu closes; the
  history is only cleared then.
- **Show me how** plays the word on the keys, one color per thumb.
- **Never suggest** is its own button. It takes the word out of the text and puts the next best reading
  in its place; a fourth reading fills the gap. Undo shows for a few seconds. A word with no other
  reading stays in the text and is only blocked from now on. It can still be typed with Peck, and
  restored in FUTO's list of blocked words.

Rejected: a slider (the user finds it too much for three levels, and Never is an action, not a level);
fixed levels (too coarse); an icon row (needs learning); Nintype's dots.

## "Show me how"

The guide finds the cheapest way to share the letters between the thumbs. Each stroke costs, so it
prefers swipes, best of all two for the whole word. Both thumbs may swipe at once when each has letters
close together ("what": w-a and h-t; "world": w-r-d and o-l). Letters far apart are taps while the other
thumb swipes ("chorizo": tap c, swipe h-o-i-o, tap r and z on the way). Short swipes of one
thumb nearby join into one ("garbage": a-r-a-e and g-b-g). A thumb may cross the middle a
little ("thi" of "this", then a tap on s). A double letter takes two strokes. The tutorial uses the same player.

1. **Watch.** The keys play the word slowly. Lines are see-through with an arrow on each part, and the way
   back runs beside the way there. Who starts typing skips the rest.
2. **Your turn.** The strokes stay faint and fill in as the user types them. After half a second without
   progress, a ring or a moving dot shows the next key. Nothing goes into the text.
3. A right try closes the menu. A wrong key, or a lift in the middle of a swipe, starts the word again.
   Replay plays it again; Cancel goes back to the menu.

## How it fits the code

- **History:** `TapSwipeWordHistory`. The strip shows the words of the field's own text, 300 characters on
  each side of the cursor. The class only remembers readings, by position. `TapSwipeWordStrip` connects
  it to the keyboard; `uix/WordStrip.kt` draws it.
- **Changing a word in the text:** mark the word, replace it, put the cursor back. Risk: some apps handle this
  badly. Test in several; where it fails, the word does not roll.
- **Strength:** votes are one more term in `TapSwipePersonal.wordBonus`, which every decode path uses.
  5 on the scale is 1 point of score; use gives up to 6 points today, so 30 on the scale. Close calls
  are often under 1 point and clear ones over 5, so one press settles near ties and several change a
  habit. Check the step in the lab. Kept in their own file, so clearing the history keeps them.
- **Readings:** four per word, not three, so Never has one to move in.
- **Never:** FUTO's `SuggestionBlacklist`. The spaceless scorer checks it since 2026-12-22,
  and FUTO's settings that block offensive words.
- **Strip:** a new composable beside `SuggestionItems` in `ActionBar.kt`. The height is used in the
  keyboard's size sums (`UixManager`, `KeyboardSizingCalculator`), which must read the setting.

## Order of work

1. The strip, its setting, the history, the roller, and tap to move the cursor. **Built 2026-12-22.**
2. One Peck reading, and no **Pin Peck mode** setting. A button already pinned stays. **Built 2026-12-22.**
3. The word menu, Strength, Reset and Never. **Built 2026-12-22.**
4. "Show me how": **built 2026-12-22.** The tour, which replaces the tutorial and the setup button: **built 2026-12-22.**
5. Later: the strip follows the cursor when you slide it back with the space bar, to reach older words.

Each step ships as a dev build to try. The old strip stays the default until the new one feels right.
