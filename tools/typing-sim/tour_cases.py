"""Goes through the tour (Learn TapSwipe) on the emulator: says yes to each feature, does each lesson with
simulated thumbs, and checks that the lesson counts as done.

    pipenv run python tour_cases.py [--no]    --no: says no to each feature but the first two

Needs QWERTY with the comma gesture, the enter key swipes and the apostrophe key on, so the keys stay in place.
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
# The pages in order (TapSwipeTour.PAGES). "?": a question, "=": the choice of signs, else a lesson: its strokes.
PAGES = [("MODE", "?"), ("MIX", "how"), ("TWO", "how"), ("DURING", "how"), ("SPACELESS", "?"), ("SENTENCE", "this is what we want"),
         ("CAPITAL", "we met ^ rose"), ("PECK", "v +z +o +r +b +o"), ("STRIP", "?"), ("ROLL", "we like this roll"),
         ("BACKSPACE", "want +s < <"), ("BACKSPACE_UP", "?"), ("BACKSPACE_UP", "<up"), ("TRAILS", "?"), ("COMMA", "?"), ("COMMA", "yes , we"),
         ("APOSTROPHE", "?"), ("APOSTROPHE", "rose +' +s dog"), ("ENTER", "?"), ("ENTER", "="), ("ENTER", "what enter"),
         ("GEOMETRY", "?"), ("MASTER", "?")]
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

    def line(code, dx, dy):
        k = L.key_by_code(code) if isinstance(code, int) else L.key_for(code)
        play([finger.Stroke("swipe", "", [(i * 12, k.cx + dx * i / 10, k.cy + dy * i / 10) for i in range(11)])], 1.2)

    def key(code):
        k = L.key_by_code(code)
        play([finger.Stroke("tap", "", [(0, k.cx, k.cy), (50, k.cx, k.cy), (90, k.cx, k.cy)])], 0.8)

    def how():
        made = []
        for n, (ks, at) in enumerate(x.split(":") for x in lines("how")[-1]):
            at, c, pts = [int(i) for i in at.split(",")], [L.key_for(ch) for ch in ks], []
            for a, b, i, j in zip(c, c[1:], at, at[1:]):
                m = (j - i) * 10
                pts += [((i * 10 + q) * 25, a.cx + (b.cx - a.cx) * q / m, a.cy + (b.cy - a.cy) * q / m) for q in range(m)]
            pts += [(at[-1] * 250 + d, c[-1].cx, c[-1].cy) for d in (0, 60)]
            s = finger.Stroke("swipe" if len(ks) > 1 else "tap", ks, pts)
            s.pointer = n
            made.append(s)
        play(made, 1.5)

    def do(steps):
        strokes, t = [], 0.0
        for w in steps.split():
            if w in ("how", "v", "roll", "<", "<up", ",", "^", "enter"):
                play(strokes, 1.5)
                strokes, t = [], 0.0
            if w == "how":
                how()
            elif w == "v":
                line(32, 0, 160)
            elif w == "roll":
                _, _, x, y = lines("at")[-1]
                dev.sh(f"input swipe {x} {y} {x} {int(y) - 50} 120")
                time.sleep(1)
            elif w == "<":
                key(-5)
            elif w == "<up":
                line(-5, 0, -220)
            elif w == ",":
                c, sp = L.key_for("c"), L.key_for(" ")
                line("c", 0, sp.cy - c.cy)
            elif w == "^":
                key(-1)
            elif w == "enter":
                line(10, 0, -160)
            else:
                ch = w[1:] if w[0] == "+" else w
                strokes.append(finger.tap(rng, L, ch, p, t) if w[0] == "+" else finger.swipe(rng, L, ch, p, t))
                t = strokes[-1].points[-1][0] + 250
        play(strokes, 1.5)

    failed = 0
    for name, what in PAGES:
        if no and name in SKIPPED and what != "?":
            continue
        want = "tour-yes" if what == "?" else "tour-next" if what == "=" else "tour-skip"
        for _ in range(12):
            time.sleep(0.5)
            if button(want) and (what != "how" or lines("how")):
                break
        else:
            print(f"FAIL {name}: no {want}")
            failed += 1
            break
        if what == "?":
            press("tour-no" if no and name in SKIPPED else "tour-yes")
            continue
        if what == "=":
            press("tour-next")
            continue
        time.sleep(1.2)
        do(what)
        done = (button("tour-next", "tour-skip") or [""])[0] == "tour-next"
        failed += not done
        print(f"{'ok  ' if done else 'FAIL'} {name:13} {what}")
        if not done:
            with open(f"runs/tour-{name}.png", "wb") as f:
                f.write(subprocess.run(["/opt/android-sdk/platform-tools/adb", "-s", "emulator-5580", "exec-out", "screencap", "-p"],
                                       capture_output=True).stdout)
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
