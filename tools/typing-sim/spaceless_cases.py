"""Spaceless typing on the emulator: short cases with the text each must leave in the field.

The state machine in TapSwipeSpaceless (commit, reopen, backspace, the s rule, Shift, strip picks)
needs a running keyboard, so unit tests cannot reach it. Run with the emulator up and the current
build installed (`pipenv run python sim.py emulator ready`):

    pipenv run python spaceless_cases.py [NAME_FILTER]

Each case is a list of steps:
    word      swipe the word (one letter: a tap), 250 ms after the last stroke
    +x        tap x 80 ms after the last stroke; +x@600 waits 600 ms instead
    *word     Shift, then the word
    ^^        double-tap Shift (caps lock on)
    ^         tap Shift once (caps lock off)
    <         backspace
    _         space
    !left     tap the strip's left slot (the short Peck choice)
    !right    tap the strip's right slot (the long Peck choice)

Exit status 1 if any case fails.
"""
import random
import sys
import time

sys.path.insert(0, "/Documents/code-claude/mobile/tapswipe-keyboard/tools/typing-sim")
from simlib import finger, replay  # noqa: E402
from simlib.device import Device  # noqa: E402
from simlib.runner import Session  # noqa: E402

CASES = [
    ("plural", "my cat +s", "My cats"),
    ("possessive", "i saw john +' +s car", "I saw John's car"),
    ("plural then word", "the dog +s ran home", "The dogs ran home"),
    ("late s", "the dog +s@600 ran", "The dogs ran"),
    # The simulated swipe for "cats" reads "cars": backspace takes off just the s.
    ("strip s", "two cats <", "Two car"),
    ("strip then word", "two cats < <", "Two"),
    ("strip yours", "is this yours <", "Is this your"),
    ("shift name", "i met *paris today", "I met Paris today"),
    ("shift two names", "we saw *mike and *anna", "We saw Mike and Anna"),
    ("shift mid sentence", "we met *sarah at the park", "We met Sarah at the park"),
    ("shift then two words", "tell *john and *mary hello", "Tell John and Mary hello"),
    ("shift first word", "*thanks for that", "Thanks for that"),
    ("caps lock one word", "this is ^^ urgent ^ now", "This is URGENT now"),
    ("caps lock two words", "^^ send it ^ today", "SEND IT today"),
    ("caps lock tapped", "^^ +o +k ^ thanks", "OK thanks"),
    # Seven taps, no swipe: the long Peck choice must hold all of them, not only those after a
    # frozen word ("izo", 2026-12-21).
    ("peck long word", "+c@150 +h@150 +o@150 +r@150 +i@150 +z@150 +o@150 !right", "Chorizo"),
    ("peck long after swipe", "i like +c@300 +h@150 +o@150 +r@150 +i@150 +z@150 +o@150 !right", "I like chorizo"),
    # No short choice here ("on" is a word), so the long choice takes the left slot.
    ("peck 20 letters", " ".join(f"+{c}@150" for c in "internationalization") + " !left",
     "Internationalization"),
    ("peck pick", "plan +b@350 !left", "Plan b"),
    # Space commits; a backspace reopens the words and takes off the space; another removes "cat".
    ("reopen", "the cat _ < <", "The"),
    ("plain", "she sat down", "She sat down"),
]

PKG = "org.futo.inputmethod.latin.unstable"


def main():
    only = sys.argv[1] if len(sys.argv) > 1 else ""
    dev = Device()
    run_id = f"spaceless-cases-{time.strftime('%H%M%S')}"
    sess = Session(dev, run_id, finger.FingerParams())
    L = sess.layout
    # The keyboard logs its readings only when asked; a failing case is easier to read with them.
    dev.sh(f"am broadcast -a org.futo.inputmethod.latin.tapswipe.SET_LOG --ez on true -p {PKG}")
    p = finger.FingerParams()
    rng = random.Random(3)

    def key_tap(code, t):
        k = L.key_by_code(code)
        return finger.Stroke("tap", "", [(t, k.cx, k.cy), (t + 50, k.cx, k.cy), (t + 90, k.cx, k.cy)])

    def play(strokes, wait):
        if strokes:
            sess.player.play(finger.to_script(strokes))
            time.sleep(wait)

    def strip_left():
        # The strip's left slot, from a screenshot (1080x2400).
        dev.sh("input tap 256 1575")

    failed = 0
    for name, steps, want in CASES:
        if only and only not in name:
            continue
        dev.set_field_text(run_id, "")
        time.sleep(1)
        strokes, t = [], 0.0
        for w in steps.split():
            if w in ("<", "_", "!left", "!right", "^^", "^") or w.startswith("*"):
                play(strokes, 2.5)
                strokes, t = [], 0.0
            if w == "<":
                play([key_tap(-5, 0)], 1.5)
                continue
            if w == "_":
                play([finger.space_tap(rng, L, p, 0)], 1.5)
                continue
            if w == "^":
                play([key_tap(-1, 0)], 1.0)
                continue
            if w == "^^":
                play([key_tap(-1, 0), key_tap(-1, 120)], 1.0)
                continue
            if w == "!right":
                dev.sh("input tap 824 1575")
                time.sleep(1.5)
                continue
            if w == "!left":
                strip_left()
                time.sleep(1.5)
                continue
            if w.startswith("*"):
                play([key_tap(-1, 0)], 0.6)
                w = w[1:]
            if w.startswith("+"):
                ch, _, gap = w[1:].partition("@")
                t += (float(gap) if gap else 80) - 250
                strokes.append(finger.tap(rng, L, ch, p, t))
            else:
                strokes.append(finger.swipe(rng, L, w, p, t) if len(w) > 1 else finger.tap(rng, L, w, p, t))
            t = strokes[-1].points[-1][0] + 250
        play(strokes, 3)
        got = replay.final_text(dev.recording(run_id)).strip()
        ok = got == want
        failed += not ok
        print(f"{'ok  ' if ok else 'FAIL'} {name:18} {steps!r:28} -> {got!r}" + ("" if ok else f"  (want {want!r})"))
    print(f"{failed} failed")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
