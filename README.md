# TapSwipe Keyboard

> ## ⚠️ This is a modified version of FUTO Keyboard
>
> **This software has been modified.** It is an unofficial personal fork of
> [FUTO Keyboard](https://github.com/futo-org/android-keyboard), maintained by
> [@SHAWNERZZ](https://github.com/SHAWNERZZ). It is **not** affiliated with, endorsed by, or
> supported by FUTO Holdings, Inc. Please do not report issues with this fork to FUTO.
>
> Changes are not submitted upstream. Bugs you find here are most likely mine, not theirs.

TapSwipe brings back the way the old **Nintype** keyboard worked, on top of FUTO Keyboard's
offline neural swipe decoder. You type with taps and swipes in any mix, with one thumb or two, and
never need the space bar. The keyboard finds the words.

Everything is off until you turn it on. Without TapSwipe turned on, it is FUTO Keyboard.

## Why TapSwipe

- **Taps and swipes in one word.** Swipe most of a word, tap the rest, use one thumb or two.
- **No spaces.** Type a whole sentence in one go. The keyboard compares the ways to cut your strokes
  into words and shows the best one as you type.
- **Later words help earlier ones.** The newest words stay open, so the next word can settle a close
  call. Older words are final and do not move.
- **Mistakes cost little.** Backspace takes back a stroke, not a letter. On the word history strip,
  swipe a word up or down to change it.
- **It learns.** Words you use often win close calls. New words are kept as you typed them.
- **It stays on your phone.** Nothing you type is sent anywhere.

## Download and setup

1. Get the APK from the [Releases page](https://github.com/SHAWNERZZ/tapswipe-keyboard/releases).
   It installs next to the official FUTO Keyboard and does not replace it.
2. Enable it as a keyboard, as you would FUTO Keyboard.
3. Open its settings. The first time, a tour opens: **Learn TapSwipe**. It shows each feature, asks if
   you want it, and lets you practice on the real keys.

You can open the tour again under **Settings → TapSwipe → Learn TapSwipe**. To set things up by hand,
turn on **TapSwipe input model** on the same page.

Spaceless typing works in English only.

APKs are signed with the shared keystore committed to the upstream repository, as FUTO's own builds
are. That keystore is public, so a signature proves only that the APK was not changed after
signing, not who built it.

## How to type

- **Mix taps and swipes.** Tap p, swipe a to y: "party". Lifting a thumb does not end the word.
- **Use both thumbs at once** if you like. The keyboard sorts out the order.
- **Leave out the spaces.** Go straight on to the next word.
- **Finish the words** with space, punctuation or Enter. Slide up on the space bar to finish them
  without a space.
- **Capitals:** press Shift, then type the word. Press Shift twice for all capitals.
- **Add an s or 's** by tapping it after the word: "cats", "John's".
- **Names and new words:** flick down on the space bar, then tap the letters. The word stays as you
  tapped it, and the keyboard learns it.
- **A slip in a word?** Backspace takes back the last swipe or tap. Right after a space, it opens the
  words again so you can fix them.

## Features

All of these are under **Settings → TapSwipe**.

### Typing

**Spaceless typing.** On by default with the input model, in English. The keyboard weighs the shape of
your strokes, the pauses between them, and which words make sense together. Tap "any" and swipe "more",
and the next word helps decide between "any more" and "anymore". **Words kept open** sets how many of
the newest words can still change. The default is two.

With spaceless typing off, you press space after each word.

**Suggestion strip.** It shows other readings of the last word, the last two words joined when they
also read as one, and your taps exactly as typed, marked with a crosshair. Pick the crosshair one to
teach the keyboard that word.

**Word history strip** (optional). A taller strip with the words you typed, and other readings above and
below each one. Swipe a word up or down to change it, also a word further back. Tap a word to put the
cursor there. Hold a word to make it win more or less often, block it, or see how to type it.

**Peck mode.** Type the next word exactly, with no correction. Flick down on the space bar to turn it on.
The word is learned, so you can swipe it next time.

**Apostrophe key** (optional, QWERTY only). A thin key in the gap right of L. Swipe through it for
contractions: I'm, don't, we'll. No other key moves. Cost: FUTO's English/QWERTY decoder refinement
expects 26 keys, so a 27th turns it off, about half a point of top-1 accuracy by
[their paper](https://arxiv.org/abs/2606.25247).

### Backspace

**A tap takes back the last stroke**, not the last letter, while words are open. When a swiped word ends
in an s you did not want, it takes off just the s.

**Swipe up on backspace** (optional) deletes the last word.

**A slide across backspace** deletes as you drag. Reverse past a full step and the rest of the slide
switches between words and characters.

### Gestures and layout

**Nintype gestures** (optional). Swipe straight down from V onto the space bar for a comma. The
comma key comes off the bottom row and the space bar gets its width.

**Enter key swipes** (optional). Eight directions off Enter, and you choose what each one does:
punctuation, or actions such as paste, clipboard history, undo, cut, select all and arrows. Optionally
drops the period key and gives its width to Enter.

### Appearance

**Master Mode.** Letter keys show as dots. Peck mode brings the letters back while you spell a word out.

**Show the word's gestures.** Every tap and swipe of the word you are typing stays drawn on the keys.

**Show typing speed** (optional). Words per minute on the space bar.

### Learning

**Adaptive key geometry** (optional). Learns where your fingers land and tells the decoder. It works with
or without the TapSwipe input model. **Learned key geometry** shows what it learned.

**Learned from your typing.** The words and word pairs you type most.

**Typing test** and **Stream test.** They record your touches in the test field only, on the phone, so a
problem can be replayed and fixed.

## What's new

See the release notes for [0.10.1](docs/releases/tapswipe-v0.10.1.md) and
[0.10.0](docs/releases/tapswipe-v0.10.0.md).

## Known limits

- Spaceless typing is English only.
- Look-alikes such as "quiet" and "quite" can come out wrong.
- Some informal words ("nope", "hmm") cannot be swiped until you type them once in Peck mode.
- Words tapped letter by letter are recognized up to 6 letters. For longer ones, pick the crosshair
  choice.
- FUTO's newer swipe language model is not used yet: the prebuilt swipe library has no tuning for
  it, so this build keeps the previous one.
- Turn off **Block potentially offensive words** (FUTO's setting) if a mild word you swipe never
  appears.

## Licensing

This fork is distributed under the same [FUTO Source First License 1.1-kb](LICENSE.md) as the
original, free of charge and for non-commercial use only. Those terms carry over to this fork and
to anything derived from it — they are **not** an open-source licence. The swipe model weights are
covered separately by the FUTO Model Weights License 1.0 and are referenced as a submodule rather
than redistributed here.

---

*The original FUTO Keyboard README follows, unmodified.*

---

# FUTO Keyboard

The goal is to make a good modern keyboard that stays offline and doesn't spy on you. This keyboard is a fork of [LatinIME, The Android Open-Source Keyboard](https://android.googlesource.com/platform/packages/inputmethods/LatinIME), with significant changes made to it.

Check out the [FUTO Keyboard website](https://keyboard.futo.tech/) for downloads and more information.

The code is licensed under the [FUTO Source First License 1.1](LICENSE.md).

## Nightly builds

Usually, a build close to the current master is available at [https://dl.keyboard.futo.org/nightly.apk](https://dl.keyboard.futo.org/nightly.apk). Read more about it here: https://docs.keyboard.futo.tech/improvements/nightly

The "Check for updates manually" button in the nightly build will check against the latest nightly, allowing you to get updated this way. It's recommended to check it once immediately after first installation in case an older version got downloaded due to CDN cache.

## Issue tracking and contributing

Please check the GitHub repository to report issues: [https://github.com/futo-org/android-keyboard/](https://github.com/futo-org/android-keyboard/)

The source code is hosted on our [internal GitLab](https://gitlab.futo.org/keyboard/latinime) and mirrored to [GitHub](https://github.com/futo-org/android-keyboard/). As registration is closed on our internal GitLab, we use GitHub instead for issues and pull requests.

If you want to help translate the app, please do so via our Pontoon instance: https://i18n-keyboard.futo.org/

Due to custom license, pull requests to this repository require signing a [CLA](https://cla.futo.org/) which you can do after opening a PR. Contributions to the [layouts repo](https://github.com/futo-org/futo-keyboard-layouts) don't require CLA as they're Apache-2.0

Please do not submit AI-generated pull requests, as these tend to make the codebase more difficult to understand. Pull requests made with clear heavy use of AI may be closed without comment. Please also avoid using AI to write issues, and try to explain it in your own words instead.

## Layouts

If you want to contribute layouts, check out the [layouts repo](https://github.com/futo-org/futo-keyboard-layouts).

## Building

When cloning the repository, you must perform a recursive clone to fetch all dependencies:
```
git clone --recursive https://gitlab.futo.org/keyboard/latinime.git
```

If you forgot to specify recursive clone, use this to fetch submodules:
```
git submodule update --init --recursive
```

You can then open the project in Android Studio and build it that way, or use gradle commands:
```
./gradlew assembleUnstableDebug
./gradlew assembleStableRelease
```

## APK signing

For official FUTO Keyboard versions, you can verify the APK's signing key fingerprint for integrity.

```
Signing key fingerprint for all versions except Google Play:

MD5: 3A:BB:71:C6:BB:E4:92:27:B1:E3:5D:81:01:48:6A:B0
SHA1: 5D:15:B3:6E:C9:6A:96:28:41:09:DD:62:93:0D:9C:39:9F:5F:06:43
SHA-256: 74:3F:AD:58:64:AB:C4:26:50:0B:2D:C2:C4:7C:8A:D3:24:CB:CD:16:03:3F:80:16:99:48:41:35:63:74:F9:95

```
