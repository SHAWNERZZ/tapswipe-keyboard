"""Types with the keyboard's text log off, then searches the whole system log for the typed words.

Run with the emulator up and the current build installed: `pipenv run python log_privacy.py`. It
covers the typing the settings on the emulator select, so run it with spaceless typing on and off.
Exit status 1 if any typed word, or a line per key press, reached the log.
"""
import random
import sys
import time

sys.path.insert(0, "/Documents/code-claude/mobile/tapswipe-keyboard/tools/typing-sim")
from simlib import finger, replay  # noqa: E402
from simlib.device import Device  # noqa: E402
from simlib.runner import Session  # noqa: E402

dev = Device()
run_id = f"privacy-{time.strftime('%H%M%S')}"
sess = Session(dev, run_id, finger.FingerParams())  # a fresh process: the text log is off
L, p, rng = sess.layout, finger.FingerParams(), random.Random(3)
dev.adb("logcat", "-c")
for word in ("elephant", "garden"):
    sess.player.play(finger.to_script([finger.swipe(rng, L, word, p, 0)]))
    time.sleep(1.5)
    sess.player.play(finger.to_script([finger.space_tap(rng, L, p, 0)]))
    time.sleep(1)
strokes, t = [], 0.0
for c in "purple":
    strokes.append(finger.tap(rng, L, c, p, t))
    t = strokes[-1].points[-1][0] + 120
sess.player.play(finger.to_script(strokes))
time.sleep(1.5)
sess.player.play(finger.to_script([finger.space_tap(rng, L, p, 0)]))
time.sleep(1.5)
text = replay.final_text(dev.recording(run_id))
lines = dev.adb("logcat", "-d").splitlines()
words = {w.lower() for w in text.split() if len(w) > 3} | {"elephant", "garden", "purple"}
bad = [x for x in lines if any(w in x.lower() for w in words) or "onPressKey" in x or "typedWord" in x]
print(f"typed {text!r}; {len(lines)} log lines, {len(bad)} with typed text")
for x in bad[:15]:
    print("  ", x[:200])
sys.exit(1 if bad else 0)
