"""Goes through the tour (Learn TapSwipe) on the emulator: says yes to each feature, does each lesson with
simulated thumbs, and checks that the lesson counts as done.

    pipenv run python tour_cases.py [--no | --spaces] [--shots]    --no: says no to each feature but the first two;
    --spaces: says no to spaceless typing only, so the lessons show the space bar

The player logs where the thumbs must go. --shots keeps a picture of each finished lesson in runs/.
"""
import random
import subprocess
import sys
import time

sys.path.insert(0, "/Documents/code-claude/mobile/tapswipe-keyboard/tools/typing-sim")
from simlib import finger  # noqa: E402
from simlib.device import Device  # noqa: E402
from simlib.runner import Session  # noqa: E402

PKG = "org.futo.inputmethod.latin.unstable"
MAIN = f"{PKG}/org.futo.inputmethod.latin.uix.settings.SettingsActivity"
# The pages in order (TapSwipeTour.PAGES). "?": a question, "=": the choice of signs, "free": the last page, else the reply.
PAGES = [("MODE", "?"), ("MIX", "Party"), ("TWO", "Nice"), ("DURING", "Lunch"), ("SPACELESS", "?"), ("SENTENCE", "How are you"),
         ("CAPITAL", "On Friday"), ("PECK", "Jaxon"), ("STRIP", "?"), ("ROLL", "See you soon"), ("BACKSPACE", "Here"),
         ("BACKSPACE_UP", "?"), ("BACKSPACE_UP", "See you there"), ("TRAILS", "?"), ("COMMA", "?"), ("COMMA", "Yes, please"),
         ("APOSTROPHE", "?"), ("APOSTROPHE", "Let's go"), ("ENTER", "?"), ("ENTER", "="), ("ENTER", "Lunch?"),
         ("GEOMETRY", "?"), ("MASTER", "?"), ("FREE", "free")]
SKIPPED = {"STRIP", "ROLL", "BACKSPACE_UP", "TRAILS", "COMMA", "APOSTROPHE", "ENTER", "GEOMETRY", "MASTER"}


def main():
    no = "--no" in sys.argv
    dev = Device()
    p, rng = finger.FingerParams(), random.Random(3)
    sess = Session(dev, f"tour-{time.strftime('%H%M%S')}", p)
    L = sess.layout
    dev.sh(f"am broadcast -a org.futo.inputmethod.latin.tapswipe.SET_LOG --ez on true -p {PKG}")
    dev.sh("input keyevent KEYCODE_HOME")
    dev.adb("logcat", "-c", check=False)
    dev.sh(f"am start -f 0x10008000 -n {MAIN} --es navDest tapswipeTutorial")
    time.sleep(3)

    def lines(what):
        return [x.split(f": {what} ")[1].split() for x in dev.adb("logcat", "-d", "-s", "TapSwipeWordStrip", check=False).splitlines()
                if f": {what} " in x]

    def button(*tags):
        """The last of [tags] that appeared, or None."""
        at = [b for b in lines("button") if b[0] in tags]
        return at[-1] if at else None

    def press(tag):
        b = button(tag)
        if not b:
            raise RuntimeError(f"no button {tag}")
        dev.adb("logcat", "-c", check=False)
        dev.sh(f"input tap {b[1]} {b[2]}")

    def play(strokes, wait):
        if strokes:
            sess.player.play(finger.to_script(strokes))
            time.sleep(wait)

    def do():
        """Does each step the player asks for, until none comes. A log line "try n x,y,at;x,y,at ..." has a step's strokes."""
        seen = 0
        while True:
            for _ in range(24 if not seen else 5):
                todo = lines("try")
                if len(todo) > seen:
                    break
                time.sleep(0.5)
            else:
                return
            seen = len(todo)
            if todo[-1][1] == "roll":
                _, _, x, y = [w for w in lines("at") if w[1] == "son"][-1]
                dev.sh(f"input swipe {x} {y} {x} {int(y) - 50} 120")
                time.sleep(0.6)
                continue
            made = []
            for n, stroke in enumerate(todo[-1][1:]):
                at, pts = [[int(v) for v in q.split(",")] for q in stroke.split(";")], []
                for a, b in zip(at, at[1:]):
                    m = (b[2] - a[2]) * 10
                    pts += [((a[2] * 10 + q) * 20, a[0] + (b[0] - a[0]) * q / m, a[1] + (b[1] - a[1]) * q / m) for q in range(m)]
                pts += [(at[-1][2] * 200 + d, at[-1][0], at[-1][1]) for d in (0, 50)]
                s = finger.Stroke("swipe" if len(at) > 1 else "tap", "", pts)
                s.pointer = n
                made.append(s)
            play(made, 0.6)

    def shot(name):
        with open(f"runs/tour-{name}.png", "wb") as f:
            f.write(subprocess.run(["/opt/android-sdk/platform-tools/adb", "-s", "emulator-5580", "exec-out", "screencap", "-p"],
                                   capture_output=True).stdout)

    failed = 0
    refused = set(SKIPPED) if no else {"SPACELESS", "SENTENCE"} if "--spaces" in sys.argv else set()
    for name, what in PAGES:
        if name in refused and what != "?" or "SPACELESS" in refused and name in ("STRIP", "ROLL"):
            continue
        want = "tour-yes" if what == "?" else "tour-next" if what in ("=", "free") else "tour-skip"
        for _ in range(12):
            time.sleep(0.5)
            if button(want):
                break
        else:
            print(f"FAIL {name}: no {want}")
            failed += 1
            break
        if what == "?":
            press("tour-no" if name in refused else "tour-yes")
            continue
        if what == "=":
            press("tour-next")
            continue
        if what == "free":
            time.sleep(1.5)
            t = 0
            for w in ("very", "nice"):
                play([finger.swipe(rng, L, w, p, t)], 1.5)
            shot(name)
            press("tour-next")
            continue
        do()
        done = (button("tour-next", "tour-skip") or [""])[0] == "tour-next"
        failed += not done
        print(f"{'ok  ' if done else 'FAIL'} {name:13} {what}")
        if not done or "--shots" in sys.argv:
            shot(name)
        press("tour-next" if done else "tour-skip")
    time.sleep(1)
    crash = dev.adb("logcat", "-d", "-s", "AndroidRuntime", check=False)
    if "FATAL" in crash:
        failed += 1
        print(crash[-1500:])
    print(f"{failed} failed")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
