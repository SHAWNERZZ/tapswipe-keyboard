"""Reads a stream test recording (streamtest-*.jsonl) into strokes per sentence attempt.

The stream test records raw touches only: the keyboard typed nothing. This turns the touches into
the decoder's view: taps with their key, swipes with the keys they pass, which hand, the gap to the
stroke before, and which strokes overlapped in time (one two-thumb gesture).

    pipenv run python stream_read.py recording.jsonl            # readable listing
    pipenv run python stream_read.py recording.jsonl --json     # one JSON object per attempt
"""
from __future__ import annotations

import argparse
import json
import math
import sys

from simlib.align import contacts

TAP_MAX_PATH = 0.5  # key widths; a shorter path is a tap, as in TapSwipeSession


def load(path: str) -> list[dict]:
    with open(path) as f:
        return [json.loads(line) for line in f if line.strip()]


def newest_layout(events: list[dict]) -> dict:
    lays = [e for e in events if e.get("type") == "layout" and e.get("viewW")]
    if not lays:
        sys.exit("no layout in the recording")
    return lays[-1]


class Board:
    """Key lookup in view-local pixels, from a recorded layout."""

    def __init__(self, lay: dict):
        self.lay = lay
        self.keys = lay["keys"]
        letters = [k for k in self.keys if 97 <= k["code"] <= 122 or 65 <= k["code"] <= 90] if self.keys else []
        self.key_w = (sum(k["w"] for k in letters) / len(letters)) if letters else 100.0

    def _kb(self, x: float, y: float) -> tuple[float, float]:
        return x - self.lay["padLeft"], y - self.lay["padTop"] + self.lay["verticalCorrection"]

    def key_at(self, x: float, y: float) -> str:
        kx, ky = self._kb(x, y)
        best, bd = None, 1e18
        for k in self.keys:
            if k["hx"] <= kx < k["hx"] + k["hw"] and k["hy"] <= ky < k["hy"] + k["hh"]:
                return label(k)
            cx, cy = k["x"] + k["w"] / 2, k["y"] + k["h"] / 2
            d = (cx - kx) ** 2 + (cy - ky) ** 2
            if d < bd:
                best, bd = k, d
        return label(best) if best else "?"


def label(k: dict) -> str:
    c = k["code"]
    if c == 32:
        return "␣"
    if c == -5 or c == -7:  # FUTO delete codes
        return "⌫"
    if 32 < c < 0x110000:
        return chr(c).lower()
    return (k.get("label") or f"#{c}")[:3]


def path_len(pts) -> float:
    return sum(math.hypot(b[0] - a[0], b[1] - a[1]) for a, b in zip(pts, pts[1:]))


def dense(pts, step: float):
    """The path with extra points, so no key between two samples is skipped."""
    out = [pts[0]]
    for a, b in zip(pts, pts[1:]):
        n = max(1, int(math.hypot(b[0] - a[0], b[1] - a[1]) / step))
        out += [(a[0] + (b[0] - a[0]) * i / n, a[1] + (b[1] - a[1]) * i / n) for i in range(1, n + 1)]
    return out


def strokes(events: list[dict], board: Board, t_from: int, t_to: int) -> list[dict]:
    mid = board.lay["viewW"] / 2
    out = []
    for c in contacts(events):
        if not (t_from <= c["t0"] < t_to):
            continue
        pts = c["pts"]
        swipe = path_len(pts) >= TAP_MAX_PATH * board.key_w
        if swipe:
            seq = []
            for x, y in dense(pts, board.key_w / 4):
                k = board.key_at(x, y)
                if not seq or seq[-1] != k:
                    seq.append(k)
            keys = "".join(seq)
        else:
            keys = board.key_at(*pts[0])
        out.append({
            "kind": "swipe" if swipe else "tap",
            "keys": keys,
            "hand": "L" if pts[0][0] < mid else "R",
            "t0": c["t0"], "t1": c["t1"],
            "pts": pts,
        })
    out.sort(key=lambda s: s["t0"])
    # Gesture groups: strokes that overlap in time, as Android folds them into one gesture.
    g, end = -1, -1
    for s in out:
        if s["t0"] > end:
            g += 1
        end = max(end, s["t1"]) if s["t0"] <= end else s["t1"]
        s["gesture"] = g
    prev = None
    for s in out:
        s["gap"] = None if prev is None else s["t0"] - prev["t1"]
        prev = s
    return out


def attempts(events: list[dict]) -> list[dict]:
    board = Board(newest_layout(events))
    starts = [e for e in events if e.get("type") == "sentence_start"]
    ends = {(e["index"], e["attempt"]): e for e in events if e.get("type") == "sentence_end"}
    out = []
    for s in starts:
        e = ends.get((s["index"], s["attempt"]))
        t_to = e["t"] if e else 1 << 62
        st = strokes(events, board, s["t"], t_to)
        out.append({
            "index": s["index"], "attempt": s["attempt"], "text": s["text"],
            "reason": e["reason"] if e else None,
            "strokes": st,
        })
    return out


def show(a: dict) -> str:
    st = a["strokes"]
    dur = (st[-1]["t1"] - st[0]["t0"]) / 1000 if st else 0
    head = f"[{a['index'] + 1}.{a['attempt']}] {a['text']}  ({len(st)} strokes, {dur:.1f} s, {a['reason']})"
    lines = [head]
    for s in st:
        gap = "     " if s["gap"] is None else f"{s['gap']:+5d}"
        kind = "tap  " if s["kind"] == "tap" else "swipe"
        lines.append(f"   {gap} ms  g{s['gesture']:<3d} {s['hand']} {kind} {s['keys']}")
    return "\n".join(lines)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("recording")
    ap.add_argument("--json", action="store_true", help="one JSON object per attempt, without raw points")
    args = ap.parse_args()
    for a in attempts(load(args.recording)):
        if args.json:
            b = dict(a, strokes=[{k: v for k, v in s.items() if k != "pts"} for s in a["strokes"]])
            print(json.dumps(b))
        else:
            print(show(a))


if __name__ == "__main__":
    main()
