"""Spaceless typing on the emulator: short cases with the text each must leave in the field.

The state machine in TapSwipeSpaceless (commit, reopen, backspace, the s rule, Shift, strip picks)
needs a running keyboard, so unit tests cannot reach it. Run with the emulator up and the current
build installed (`pipenv run python sim.py emulator ready`):

    pipenv run python spaceless_cases.py [NAME_FILTER[,NAME_FILTER...]]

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
    !=word    tap the strip choice that reads word, in whichever slot it is
    ~word     Shift right after the last stroke, then the word, with no wait for the reading
    <h        hold backspace for 0.7 s

A case may end with checks beyond the text: "log" (lines the keyboard must log), "nolog", "forgets"
(words whose use a delete gave back, in order), "maxchoice" (longest word in the last choices), and
"nolearn" (run in an incognito field).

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
    # Taps that read as no word are still offered as typed.
    ("peck one letter", "+b !=b", "B"),
    ("peck two letters", "+h +m@200 !=hm", "Hm"),
    ("peck letter after commit", "plan _ +x !=x and", "Plan x and"),
    ("peck pick", "plan +b@350 !left", "Plan b"),
    # Space commits; a backspace reopens the words and takes off the space; another removes "cat".
    ("reopen", "the cat _ < <", "The"),
    ("plain", "she sat down", "She sat down"),
    # The 2026-12-21 review.
    ("learn open words", "we should go home _ then", "We should go home then",
     {"log": ["learn [We, should] after null", "learn [go, home] after should"]}),
    ("learn after reopen", "we should go home _ < < house _ then", "We should go house then",
     {"log": ["learn [go, house] after should"], "nolog": ["home] after"]}),
    ("forget", "we like plan +b@350 !=b <", None, {"forgets": ["b"]}),
    ("forget incognito", "we like plan +b@350 !=b <", None, {"forgets": [], "nolearn": True}),
    ("peck keeps shift", "we like *plan +b@350 !=b", "We like Plan b"),
    ("peck own shift", "we like ^ +c@300 +h@150 +o@150 +r@150 +i@150 +z@150 +o@150 !=Chorizo", "We like Chorizo"),
    ("strip after deletes", "i like pizza now < < !left !left", "I like"),
    # Not a name: the decoder capitalizes names by itself, which hid a lost Shift.
    ("quick shift", "the red ~house today", "The red House today"),
    ("no dead backspace", "i like pizza < < < <", ""),
    ("hold after reopen", "we should go home _ <h", None, {"maxlen": 14}),
    ("long run of taps", "we like " + " ".join(f"+{c}@150" for c in "ithinkthatweshouldgotothestoretodaynow"), None,
     {"maxchoice": 20}),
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

    def log():
        return dev.adb("logcat", "-d", "-s", "TapSwipeSpaceless", check=False)

    def choices():
        lines = [x for x in log().splitlines() if ": choices [" in x]
        return lines[-1].split("choices [")[1].split("]")[0].split(", ") if lines else []

    failed = 0
    incognito = False
    for case in CASES:
        name, steps, want = case[:3]
        checks = case[3] if len(case) > 3 else {}
        if only and not any(o in name for o in only.split(",")):
            continue
        if checks.get("nolearn", False) != incognito:
            incognito = not incognito
            dev.start_target(run_id, nolearn=incognito)
            time.sleep(3)
        dev.set_field_text(run_id, "")
        time.sleep(1)
        dev.adb("logcat", "-c", check=False)
        seen = len(dev.recording(run_id))
        strokes, t = [], 0.0
        for w in steps.split():
            if w in ("<", "<h", "_", "!left", "!right", "^^", "^") or w.startswith(("*", "!=")):
                play(strokes, 2.5)
                strokes, t = [], 0.0
            if w == "<":
                play([key_tap(-5, 0)], 1.5)
                continue
            if w == "<h":
                k = L.key_by_code(-5)
                play([finger.Stroke("tap", "", [(i * 50, k.cx, k.cy) for i in range(15)])], 1.5)
                continue
            if w.startswith("!="):
                if w[2:].lower() not in [c.lower() for c in choices()]:
                    print(f"     {w[2:]!r} is not on the strip: {choices()}")
                    continue
                at = [c.lower() for c in choices()].index(w[2:].lower())
                dev.sh(f"input tap {(540, 256, 824)[at]} 1575")
                time.sleep(1.5)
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
            if w.startswith("~"):
                # A 30 ms tap, 10 ms after the lift, so the last word's reading lands after it and
                # before the next word ends: a late reading must not cancel the Shift.
                k = L.key_by_code(-1)
                strokes.append(finger.Stroke("tap", "", [(t - 240, k.cx, k.cy), (t - 210, k.cx, k.cy)]))
                w, t = w[1:], t - 150
            if w.startswith("+"):
                ch, _, gap = w[1:].partition("@")
                t += (float(gap) if gap else 80) - 250
                strokes.append(finger.tap(rng, L, ch, p, t))
            else:
                strokes.append(finger.swipe(rng, L, w, p, t) if len(w) > 1 else finger.tap(rng, L, w, p, t))
            t = strokes[-1].points[-1][0] + 250
        play(strokes, 3)
        rec = dev.recording(run_id)
        got = replay.final_text(rec).strip()
        ok = want is None or got == want
        out = log()
        problems = [f"no log {x!r}" for x in checks.get("log", []) if x not in out]
        problems += [f"log {x!r}" for x in checks.get("nolog", []) if x in out]
        if "forgets" in checks:
            gave = [e.get("detail") for e in rec[seen:] if "forget_use" in str(e)]
            if gave != checks["forgets"]:
                problems.append(f"gave back {gave}, want {checks['forgets']}")
        if "maxchoice" in checks and max(map(len, choices()), default=0) > checks["maxchoice"]:
            problems.append(f"choices {choices()}")
        if "maxlen" in checks and len(got) > checks["maxlen"]:
            problems.append("text too long")
        ok = ok and not problems
        failed += not ok
        print(f"{'ok  ' if ok else 'FAIL'} {name:18} {steps!r:28} -> {got!r}" + ("" if ok else f"  (want {want!r}) {'; '.join(problems)}"))
    print(f"{failed} failed")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
