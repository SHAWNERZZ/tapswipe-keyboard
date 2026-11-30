"""Runs the stream lab on the emulator: the spaceless search, with the real decoder, on a stream test.

    pipenv run python stream_lab.py RECORDING.jsonl [--word-cost 2] [--skip-tap-cost 10] [--out DIR]

1. Turns the recording into lab input (stream_read.py --lab).
2. Opens the simulator's target field, so the keyboard and its layout are loaded.
3. Pushes the input, sends the lab broadcast, waits for the result (TapSwipeStreamLab).
4. Prints each sentence as read against the target, and the word accuracy.
"""
from __future__ import annotations

import argparse
import json
import os
import re
import time

from simlib.device import APP_DIR, PKG, Device
from stream_read import lab_data, load

LAB = f"{APP_DIR}/files/stream-lab"
ACTION = "org.futo.inputmethod.latin.tapswipe.STREAM_LAB"


def words(text: str) -> list[str]:
    return re.findall(r"[a-z']+", text.lower())


def align(target: list[str], got: list[str]) -> list[tuple[str | None, str | None]]:
    """Word alignment by edit distance: pairs of (target, got), None for a missing side."""
    n, m = len(target), len(got)
    d = [[0] * (m + 1) for _ in range(n + 1)]
    for i in range(n + 1):
        d[i][0] = i
    for j in range(m + 1):
        d[0][j] = j
    for i in range(1, n + 1):
        for j in range(1, m + 1):
            d[i][j] = min(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + (target[i - 1] != got[j - 1]))
    out, i, j = [], n, m
    while i or j:
        if i and j and d[i][j] == d[i - 1][j - 1] + (target[i - 1] != got[j - 1]):
            out.append((target[i - 1], got[j - 1])); i -= 1; j -= 1
        elif i and d[i][j] == d[i - 1][j] + 1:
            out.append((target[i - 1], None)); i -= 1
        else:
            out.append((None, got[j - 1])); j -= 1
    return out[::-1]


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("recording")
    ap.add_argument("--word-cost", type=float)
    ap.add_argument("--skip-tap-cost", type=float)
    ap.add_argument("--beam", type=int)
    ap.add_argument("--out", default="runs/stream-lab")
    ap.add_argument("--timeout", type=float, default=2400)
    args = ap.parse_args()

    data = lab_data(load(args.recording))
    tune = {k: v for k, v in (("wordCost", args.word_cost), ("skipTapCost", args.skip_tap_cost),
                              ("beam", args.beam)) if v is not None}
    data["tune"] = tune
    os.makedirs(args.out, exist_ok=True)
    local_in = os.path.join(args.out, "in.json")
    with open(local_in, "w") as f:
        json.dump(data, f)

    dev = Device()
    dev.root()
    # The lab lives in the keyboard, so the keyboard must be up. After an install the first start
    # sometimes leaves it hidden.
    for _ in range(4):
        dev.start_target("streamlab")
        time.sleep(3)
        if "mInputShown=true" in dev.sh("dumpsys input_method", check=False):
            break
    else:
        raise SystemExit("the keyboard did not open on the target field")
    # One swipe on the keyboard: the decoder loads its word lists and weights on its first decode.
    dev.sh("input swipe 300 1862 700 1862 300")
    time.sleep(3)
    dev.sh(f"mkdir -p {LAB} && rm -f {LAB}/done {LAB}/out.json")
    dev.adb("push", local_in, f"{LAB}/in.json")
    owner = dev.sh(f"stat -c %u {APP_DIR}").strip()
    dev.sh(f"chown -R {owner}:{owner} {LAB}")
    started = time.time()
    dev.sh(f"am broadcast -a {ACTION} -p {PKG}")
    while time.time() - started < args.timeout:
        if dev.sh(f"ls {LAB}/done 2>/dev/null", check=False).strip():
            break
        time.sleep(2)
    else:
        raise SystemExit("timed out waiting for the stream lab")
    local_out = os.path.join(args.out, "out.json")
    dev.adb("pull", f"{LAB}/out.json", local_out)
    with open(local_out) as f:
        res = json.load(f)
    if "error" in res:
        raise SystemExit(f"lab error: {res['error']}")

    right = total = 0
    unit_ms = []
    print(f"tune: {res['tune']}   ({time.time() - started:.0f} s on the emulator)\n")
    for a in res["attempts"]:
        got = []
        for c in a["chunks"]:
            got += [w for w in c["words"] if w]
            unit_ms += [u["ms"] for u in c.get("perUnit", [])]
        pairs = align(words(a["text"]), words(" ".join(got)))
        ok = sum(1 for t, g in pairs if t and g and t == g)
        n = len(words(a["text"]))
        right += ok
        total += n
        shown = " ".join(g if t == g else f"[{g or '-'}≠{t or '-'}]" for t, g in pairs)
        print(f"{a['id']:>5} {ok}/{n}  {shown}")
        for c in a["chunks"]:
            if c.get("alternatives"):
                print(f"        next best: {' | '.join(c['alternatives'][:2])}")
    unit_ms.sort()
    med = unit_ms[len(unit_ms) // 2] if unit_ms else 0
    p90 = unit_ms[int(len(unit_ms) * 0.9)] if unit_ms else 0
    print(f"\nwords right: {right}/{total} ({100 * right / max(1, total):.0f}%)")
    print(f"time per new group on the emulator: median {med:.0f} ms, 90th percentile {p90:.0f} ms")


if __name__ == "__main__":
    main()
