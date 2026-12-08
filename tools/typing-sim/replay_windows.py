"""Replays short time windows of a recording, each into a fresh field, and prints what came out.

    pipenv run python replay_windows.py RECORDING.jsonl NAME:FROM:TO[:WANT] ...

FROM and TO are seconds from the start of the recording. For checking one word's strokes (with the
word or two before it, for context) against a change, without replaying the whole session. Open
words count: the field holds them.
"""
import datetime
import json
import os
import shlex
import subprocess
import sys
import time

from simlib import emulator, finger, replay
from simlib.device import Device
from simlib.runner import Session


def main() -> None:
    path, specs = sys.argv[1], sys.argv[2:]
    events = [json.loads(l) for l in open(path) if l.strip()]
    t0 = events[0]["t"]
    dev = Device()
    right = 0
    for spec in specs:
        parts = spec.split(":")
        name, a, b = parts[0], float(parts[1]), float(parts[2])
        want = parts[3] if len(parts) > 3 else None
        # The emulator leaks host memory on every app start; a snapshot restart is cheap.
        if emulator.ensure():
            subprocess.run([sys.executable, "sim.py", "emulator", "ready"], capture_output=True)
        run_id = f"win-{name}-{datetime.datetime.now().strftime('%H%M%S')}"
        try:
            sess = Session(dev, run_id, finger.FingerParams())
        except RuntimeError:
            # The keyboard sometimes stays hidden on a fresh field: open it and try once more.
            subprocess.run([sys.executable, "sim.py", "emulator", "ready"], capture_output=True)
            sess = Session(dev, run_id, finger.FingerParams())
        # Scorer settings (debug builds): the session restarts the keyboard, which resets them.
        if os.environ.get("SCORER"):
            dev.sh("am broadcast -a org.futo.inputmethod.latin.tapswipe.SET_SCORER "
                   f"{os.environ['SCORER']} -p org.futo.inputmethod.latin.unstable", check=False)
        target = replay.Frame.of(sess.layout_event)
        lines = replay.script(events, target, t0 + int(a * 1000), t0 + int(b * 1000))
        if lines:
            sess.player.play(lines)
            time.sleep(1.5)
        sess.close()
        text = replay.final_text(dev.recording(run_id)).strip()
        ok = want is not None and want.lower() in text.lower()
        right += ok
        print(f"{name:12} {'OK ' if ok else '-- ' if want else '   '} {text!r}" + (f"  (want {want!r})" if want else ""))
    if any(len(s.split(':')) > 3 for s in specs):
        print(f"{right}/{len(specs)} as wanted")


if __name__ == "__main__":
    main()
