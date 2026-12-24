"""Spaceless typing on the emulator: short cases with the text each must leave in the field.

The state machine in TapSwipeSpaceless (commit, reopen, backspace, the s rule, Shift, strip picks)
needs a running keyboard, so unit tests cannot reach it. Run with the emulator up and the current
build installed (`pipenv run python sim.py emulator ready`):

    pipenv run python spaceless_cases.py [NAME_FILTER[,NAME_FILTER...]] [--strip] [--seed=N] [--field=compose]

Start from a clean emulator (sim.py emulator stop, ready). The keyboard learns from every run: after
many, it reads "plan b" as a phrase. "menu never" leaves "book" blocked until the settings are set again.

Each case is a list of steps:
    word      swipe the word (one letter: a tap), 250 ms after the last stroke
    +x        tap x 80 ms after the last stroke; +x@600 waits 600 ms instead
    *word     Shift, then the word
    ^^        double-tap Shift (caps lock on)
    ^         tap Shift once (caps lock off)
    <         backspace
    _         space
    !left     tap the strip's left slot (the Peck choice, when there is one)
    !right    tap the strip's right slot
    !=word    tap the strip choice that reads word, in whichever slot it is
    ~word     Shift right after the last stroke, then the word, with no wait for the reading
    <h        hold backspace for 0.7 s
    u=word    word history strip: swipe up on the word; d=word swipes down. The text must change to
              the reading the strip showed below (above) it
    t=word    word history strip: tap the word. In these, $ is the last word, * the word just rolled to
    h=word    hold the word on the strip: opens its menu
    b=tag     tap a button of the menu (less, more, reset, undo, how, never, done, x, cancel, replay); B=tag holds it 2.5 s;
              b=close taps beside the menu
    p=ok      type the word as "Show me how" shows it; p=lift lifts too early in its first swipe
    ,         the comma gesture: a slide from v to the space bar
    s=-300    slide on the space bar, 300 pixels to the left; s=-300/200 takes 200 ms, not 800;
              S=-300 holds still for 0.7 s first
    _^        slide up on the space bar; _v flick down on it (Peck mode)

The strip cases run with --strip, with the setting tapswipe_word_strip on; the others need it off.

A case may end with checks beyond the text: "log" (lines the keyboard must log), "nolog", "forgets"
(words whose use a delete gave back, in order), "maxchoice" (longest word in the last choices), and
"nolearn" (run in an incognito field), and "moved" (the cursor is, or is not, back inside the text).

Exit status 1 if any case fails.
"""
import os
import random
import re
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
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
    # Seven taps, no swipe: the Peck choice must hold all of them, not only those after a
    # frozen word ("izo", 2026-12-21).
    ("peck long word", "+c@150 +h@150 +o@150 +r@150 +i@150 +z@150 +o@150 !left", "Chorizo"),
    ("peck long after swipe", "i like +c@300 +h@150 +o@150 +r@150 +i@150 +z@150 +o@150 !left", "I like chorizo"),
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
    # Needs "dog" and "house" on the blocked list; run with --blocklist after setting it.
    ("blocked word", "the dog ran to the house now", None, {"never": ["dog", "house"], "blocklist": True}),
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
    ("peck long after mixed", "we should get some +c@300 +h@150 +o@150 +r@150 +i@150 +z@150 +o@150 !left",
     "We should get some chorizo"),
    # The space bar keeps taps that read as no word, and does not teach them.
    ("space keeps letter", "+x _ and", "X and", {"nolog": ["learn [X"]}),
    ("space keeps letters", "+h +m@200 _ and", "Hm and"),
    ("space keeps last letter", "plan _ +x _ and", "Plan x and"),
    ("space keeps letter after word", "we like +x@900 _ and", "We like x and"),
    ("space letter reopen", "plan _ +x _ < _ and", "Plan x and"),
    ("space letter back", "+x _ < <", ""),
]

# The word history strip (TapSwipeWordStrip). Three steps the same way come back to the start.
# BEFORE: the text as it was before the first roll.
STRIP_CASES = [
    ("roll newest", "this is a test but u=but", None),
    ("roll loop up", "this is a test u=test u=* u=*", "This is a test"),
    ("roll there and back", "this is a test u=test d=*", "This is a test"),
    ("roll older", "this is a test but d=is", None),
    ("swipe one reading", "this is a test u=a but", "This is a test but"),
    ("roll older then type", "this is a test u=is u=* u=* but", "This is a test but"),
    ("roll keeps punctuation", "this is good , yes u=good u=* u=*", "This is good, yes"),
    ("roll peck", "i like +c@300 +h@150 +o@150 +r@150 +i@150 +z@150 +o@150 u=$", "I like chorizo",
     {}),
    ("roll peck then type", "i like +c@300 +h@150 +o@150 +r@150 +i@150 +z@150 +o@150 u=$ today", "I like chorizo today",
     {"striplog": ["learn [chorizo] instead of [or, I"]}),
    ("roll peck and back", "i like +c@300 +h@150 +o@150 +r@150 +i@150 +z@150 +o@150 u=$ d=*", "BEFORE"),
    # The search reads the swipe and the first taps as one word ("speech").
    ("roll peck after mixed", "we should get some +c@300 +h@150 +o@150 +r@150 +i@150 +z@150 +o@150 u=$ now",
     "We should get some chorizo now"),
    # The Peck reading goes when the word is finished, by a space or by the next word.
    ("peck gone after space", "plan +b@350 _", None, {"laststrip": "/plan b", "nolaststrip": True}),
    ("peck gone after word", "plan +b@350 u=$ d=* now", None, {"laststrip": "plan b", "nolaststrip": True}),
    ("peck there while open", "plan +b@350", None, {"laststrip": "/plan b"}),
    ("roll loose taps", "+b u=b", "B"),
    ("roll part peck", "plan +b@350 u=$", "Plan b"),
    ("roll learns once", "we like that u=that u=* u=* then", "We like that then", {"nostriplog": ["instead of"]}),
    ("roll learns choice", "we like that u=that then", None, {"striplog": ["instead of [that]"]}),
    ("roll forgets", "we like that u=that then", None, {"forgets": ["that"]}),
    ("roll incognito", "we like that u=that then", None, {"forgets": [], "nolearn": True}),
    ("no reopen after roll", "we like that u=that u=* u=* <", "We like"),
    # The word menu. Votes and the history last between cases: each case puts them back.
    ("menu votes", "this is a test h=test b=more b=more b=less b=reset", "This is a test",
     {"striplog": ["steps 2", "steps 1"], "lastmenu": "steps 0"}),
    ("menu undo reset", "this is a test h=test b=more b=reset b=undo b=reset", "This is a test",
     {"striplog": ["steps 1"], "lastmenu": "steps 0"}),
    ("menu weak word loses", "this is a test h=test B=less b=close _ this is a test h=test b=reset", None,
     {"striplog": ["strength 0 "], "lastmenu": "steps 0", "endsnot": "test"}),
    ("menu history", "we like cake _ now h=cake b=reset b=undo b=close then", None,
     {"striplog": ["count 1 ", "count 0 "], "lastmenu": "count "}),
    ("menu history gone", "we like cake _ now h=cake b=reset b=close h=cake", None, {"lastmenu": "count 0 steps 0 pairs 0"}),
    ("menu never undo", "this is a book h=book b=never b=undo", "This is a book", {"striplog": ["rolled book to"]}),
    ("menu never", "this is a book now h=book b=never b=done _ this is a book", None,
     {"never": ["book"], "striplog": ["rolled book to"]}),
    ("menu how", "we should h=should b=how", "We should"),
    # Practice in "Show me how": right closes the menu, and nothing is typed into the field.
    ("how practice", "we eat garbage h=garbage b=how p=ok then", "We eat garbage then", {"striplog": ["practice done, 0"]}),
    ("how mistake", "we eat garbage h=garbage b=how p=lift p=ok then", "We eat garbage then", {"striplog": ["practice done, 1"]}),
    ("how cancel", "we eat garbage h=garbage b=how b=cancel b=x then", "We eat garbage then", {"striplog": ["how "]}),
    ("menu x", "we should h=should b=x then", "We should then"),
    ("tap then type", "this is test t=is not", "This is not test"),
    ("tap then back", "this is test t=is t=test now", "This is test now"),
    ("tap then delete", "this is test t=is <", "This i test"),
    ("tap then roll", "this is a test t=is u=test u=* u=* not", "This is not a test"),
    # A slide on the space bar moves the cursor, also with words open; a tap that wobbles is a space.
    ("slide open", "we will meet at the park today s=-300", "We will meet at the park today", {"moved": True}),
    ("slide quick", "we will meet at the park today s=-300/200", "We will meet at the park today", {"moved": True}),
    ("slide back again", "we will meet s=-300 s=400 today", "We will meet today"),
    ("slide wobble", "we will meet s=-30/90 today", "We will meet today", {"moved": False}),
    ("slide after letter", "plan _ +x s=-250", "Plan x", {"moved": True}),
    ("slide up", "we will meet _^ today", "We will meet today"),
    ("slide down pecks", "we will meet _v +x@300 +q@300", "We will meet xq"),
    # The strip keeps the words when the cursor slides back over them.
    ("slide finished", "we will meet at the park today _ s=-300", None, {"laststrip": "park"}),
    ("slide far", "we will meet at the park today and then we can get some food with all of them _ s=-440 s=-440 s=-440 s=-440", None, {"laststrip": "food"}),
]

PKG = "org.futo.inputmethod.latin.unstable"


def main():
    only = next((a for a in sys.argv[1:] if not a.startswith("--")), "")
    dev = Device()
    dev.field = next((a[8:] for a in sys.argv if a.startswith("--field=")), "")
    run_id = f"spaceless-cases-{time.strftime('%H%M%S')}"
    sess = Session(dev, run_id, finger.FingerParams())
    L = sess.layout
    # The keyboard logs its readings only when asked; a failing case is easier to read with them.
    dev.sh(f"am broadcast -a org.futo.inputmethod.latin.tapswipe.SET_LOG --ez on true -p {PKG}")
    p = finger.FingerParams()
    rng = random.Random(int(next((a[7:] for a in sys.argv if a.startswith("--seed=")), 3)))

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
    strip = "--strip" in sys.argv

    def chip(word):
        """The strip's readings of the word (above, below) and where it is."""
        lines = dev.adb("logcat", "-d", "-s", "TapSwipeWordStrip", check=False).splitlines()
        shown = [x for x in lines if ": strip " in x][-1].split(": strip ")[1].split(" loose ")[0]
        above = below = None
        for part in shown.split(" | "):
            m = part.strip().split("/")
            if len(m) == 3 and m[1].lstrip("+").strip(".,") == word:
                above, below = m[0], m[2]
        at = [x.split(": at ")[1].split() for x in lines if ": at " in x]
        at = [a[1:] for a in sorted({a[0]: a for a in at}.values(), key=lambda a: int(a[0]))
              if a[1].strip(".,") == word.replace(" ", "_")]
        if not at:
            raise RuntimeError(f"{word!r} is not on the strip: {shown}")
        return above, below, at[-1][1], at[-1][2]

    for case in STRIP_CASES if strip else CASES:
        name, steps, want = case[:3]
        checks = case[3] if len(case) > 3 else {}
        if only and not any(o in name for o in only.split(",")):
            continue
        if checks.get("blocklist") and "--blocklist" not in sys.argv:
            print(f"skip {name}: block \"dog\" and \"house\" in the settings, then run with --blocklist")
            continue
        if checks.get("nolearn") and dev.field:
            print(f"skip {name}: only Android's own field can be incognito here")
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
        rolled, wrong, first = "", [], None
        for w in steps.split():
            if w[:2] in ("b=", "B="):
                x, y = 540, 2240
                if w != "b=close":
                    at = [x.split(": button ")[1].split() for x in dev.adb("logcat", "-d", "-s", "TapSwipeWordStrip",
                          check=False).splitlines() if ": button " in x]
                    at = [a for a in at if a[0] == w[2:]]
                    if not at:
                        wrong.append(f"no button {w[2:]}")
                        break
                    x, y = at[-1][1:]
                dev.sh(f"input swipe {x} {y} {x} {y} {2500 if w[0] == 'B' else 60}")
                time.sleep(0.8)
                continue
            if w[:2] == "p=":
                how = [x.split(": how ")[1].split() for x in dev.adb("logcat", "-d", "-s", "TapSwipeWordStrip",
                       check=False).splitlines() if ": how " in x]
                if not how:
                    wrong.append("no strokes shown")
                    break
                todo = [(k, [int(i) for i in at.split(",")]) for k, at in (x.split(":") for x in how[-1])]
                if w == "p=lift":
                    todo = [(k[:-1], at[:-1]) for k, at in todo if len(k) > 1][:1]
                made = []
                for n, (k, at) in enumerate(todo):
                    c, pts = [L.key_for(ch) for ch in k], []
                    for a, b, i, j in zip(c, c[1:], at, at[1:]):
                        m = (j - i) * 10
                        pts += [((i * 10 + q) * 25, a.cx + (b.cx - a.cx) * q / m, a.cy + (b.cy - a.cy) * q / m) for q in range(m)]
                    pts += [(at[-1] * 250 + d, c[-1].cx, c[-1].cy) for d in (0, 60)]
                    s = finger.Stroke("swipe" if len(k) > 1 else "tap", k, pts)
                    s.pointer = n
                    made.append(s)
                play(made, 1.5)
                continue
            if w[:2] in ("u=", "d=", "t=", "h="):
                play(strokes, 2.5)
                strokes, t = [], 0.0
                word = rolled if w[2:] == "*" else w[2:]
                try:
                    if word == "$":
                        word = replay.final_text(dev.recording(run_id)).split()[-1]
                    above, below, x, y = chip(word)
                except RuntimeError as e:
                    wrong.append(str(e))
                    break
                if w[0] == "h":
                    dev.sh(f"input swipe {x} {y} {x} {y} 700")
                    time.sleep(0.8)
                    continue
                if w[0] == "t":
                    dev.sh(f"input tap {x} {y}")
                    time.sleep(1)
                    continue
                before = replay.final_text(dev.recording(run_id))
                first = first or before
                dev.sh(f"input swipe {x} {y} {x} {int(y) + (-50 if w[0] == 'u' else 50)} 120")
                time.sleep(1.2)
                rolled = (below if w[0] == "u" else above or below) or word
                if rolled == word and word not in ("a", "b"):
                    wrong.append(f"{word!r} shows no other reading")
                # A Peck reading replaces more than its own word: the case gives the text.
                after = replay.final_text(dev.recording(run_id))
                if len(rolled.split()) == 1 and "chorizo" not in (rolled, word) and "b" not in (rolled, word):
                    i = before.rfind(word) if before.count(word) == 1 else [m.start() for m in re.finditer(rf"\b{re.escape(word)}\b", before)][-1]
                    want_now = before[:i] + rolled + before[i + len(word):]
                    if after != want_now:
                        wrong.append(f"{w}: {after!r}, want {want_now!r}")
                # Several words are one chip only as a Peck reading ("plan b"); else each is its own.
                try:
                    chip(rolled)
                except RuntimeError:
                    rolled = rolled.split()[-1]
                continue
            if w in ("<", "<h", "_", "_^", "_v", ",", "!left", "!right", "^^", "^") or w.startswith(("*", "!=", "s=", "S=")):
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
            if w == ",":
                c, sp = L.key_for("v"), L.key_for(" ")
                play([finger.Stroke("swipe", "", [(i * 15, c.cx + (sp.cx - c.cx) * i / 10, c.cy + (sp.cy - c.cy) * i / 10)
                                                  for i in range(11)])], 1.5)
                continue
            if w[:2] in ("s=", "S="):
                k, t0 = L.key_for(" "), 700 if w[0] == "S" else 0
                dx, ms = (int(n) for n in (w[2:] + "/800").split("/")[:2])
                x0 = k.cx - dx / 2
                still = [(i * 50, x0, k.cy) for i in range(t0 // 50)]
                play([finger.Stroke("swipe", "", still + [(t0 + i * ms / 40, x0 + dx * i / 40, k.cy) for i in range(41)])], 1.5)
                continue
            if w in ("_^", "_v"):
                k, dy = L.key_for(" "), -110 if w == "_^" else 90
                play([finger.Stroke("swipe", "", [(i * 12, k.cx, k.cy + dy * i / 10) for i in range(11)])], 1.5)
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
        want = first if want == "BEFORE" else want
        ok = want is None or got == want
        out = log()
        slog = dev.adb("logcat", "-d", "-s", "TapSwipeWordStrip", check=False)
        problems = wrong + [f"no log {x!r}" for x in checks.get("striplog", []) if x not in slog]
        problems += [f"log {x!r}" for x in checks.get("nostriplog", []) if x in slog]
        if "lastmenu" in checks:
            last = ([x for x in slog.splitlines() if ": menu " in x] or [""])[-1]
            if checks["lastmenu"] not in last + " ":
                problems.append(f"menu {last[-60:]!r}")
        if "endsnot" in checks and got.lower().endswith(checks["endsnot"]):
            problems.append(f"still ends in {checks['endsnot']}")
        if "moved" in checks:
            at = int([x for x in slog.splitlines() if ": field at " in x][-1].split(": field at ")[1].split(":")[0])
            if (at < len(got)) != checks["moved"]:
                problems.append(f"cursor at {at}")
        if "laststrip" in checks:
            last = [x for x in slog.splitlines() if ": strip " in x][-1].lower()
            if (checks["laststrip"] in last) == checks.get("nolaststrip", False):
                problems.append(f"strip {last.split(': strip ')[1]!r}")
        problems += [f"no log {x!r}" for x in checks.get("log", []) if x not in out]
        problems += [f"log {x!r}" for x in checks.get("nolog", []) if x in out]
        if "forgets" in checks:
            gave = [e.get("detail") for e in rec[seen:] if "forget_use" in str(e)]
            if gave != checks["forgets"]:
                problems.append(f"gave back {gave}, want {checks['forgets']}")
        problems += [f"typed {x!r}" for x in checks.get("never", []) if x in got.lower().split()]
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
