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
            "pid": c["pid"],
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


def timed_points(events: list[dict]) -> dict[tuple[int, int], list[tuple[float, float, int]]]:
    """Each contact's points with their times, keyed by (pointer, down time)."""
    open_, out = {}, {}
    for e in events:
        if e.get("type") != "touch":
            continue
        a = e["action"].replace("ACTION_", "").split("(")[0]
        ids, n = e["ids"], len(e["ids"])
        if a in ("DOWN", "POINTER_DOWN"):
            i = e.get("index", 0)
            open_[ids[i]] = (e["et"], [(e["x"][i], e["y"][i], e["et"])])
        elif a == "MOVE":
            for k, ht in enumerate(e.get("ht", [])):
                for i, pid in enumerate(ids):
                    if pid in open_:
                        open_[pid][1].append((e["hx"][k * n + i], e["hy"][k * n + i], ht))
            for i, pid in enumerate(ids):
                if pid in open_:
                    open_[pid][1].append((e["x"][i], e["y"][i], e["et"]))
        elif a in ("UP", "POINTER_UP"):
            i = e.get("index", 0)
            c = open_.pop(ids[i], None)
            if c:
                c[1].append((e["x"][i], e["y"][i], e["et"]))
                out[(ids[i], c[0])] = c[1]
        elif a == "CANCEL":
            open_.clear()
    return out


SENTENCE_END = ".?!"


def typing_attempts(events: list[dict]) -> list[dict]:
    """First tries from a typing test (typed live), in the shape of [attempts].

    One attempt per sentence: its strokes up to the first backspace in it (corrections are not
    first tries), and as text the prompt words those strokes reached, found by lining up the field
    text at that moment with the prompt sentence. A sentence ends at a double space or a slide up
    from Enter (the question mark).
    """
    import difflib, re
    board = Board(newest_layout(events))
    prompt = [e for e in events if e.get("type") == "test_start"][0]["words"]
    sentences, cur = [], []
    for w in prompt:
        cur.append(w)
        if w[-1:] in SENTENCE_END:
            sentences.append(cur); cur = []
    if cur:
        sentences.append(cur)
    fields = [(e["t"], e["text"]) for e in events if e.get("type") == "field"]

    def field_at(t):
        txt = ""
        for ft, ftxt in fields:
            if ft > t:
                break
            txt = ftxt
        return txt

    def norm(w):
        return re.sub(r"[^\w']", "", w.lower())

    st = strokes(events, board, 0, 1 << 62)
    out, cur, dirty, start_i = [], [], False, 0

    def close(end_t):
        nonlocal cur
        if not cur:
            return
        text = field_at(end_t)
        # Only the words that appeared during this attempt are its target.
        before_words = field_at(cur[0]["t0"] - 1).split()
        now_words = text.split()
        common = 0
        while (common < min(len(before_words), len(now_words))
               and norm(before_words[common]) == norm(now_words[common])):
            common += 1
        new_count = len(now_words) - common
        done = sum(1 for c in text.rstrip() if c in SENTENCE_END)
        # The sentence being typed: after the last end mark (if the text ends in one, it is the last).
        body = text.rstrip()
        k = done - 1 if body[-1:] in SENTENCE_END else done
        if k >= len(sentences) or k < 0:
            cur = []
            return
        head = body
        for _ in range(k):
            idx = min([i for i in (head.find(c) for c in SENTENCE_END) if i >= 0] or [-1])
            head = head[idx + 1:] if idx >= 0 else head
        frag = [w for w in head.split() if norm(w)]
        sw = [norm(w) for w in sentences[k]]
        ops = difflib.SequenceMatcher(a=sw, b=[norm(w) for w in frag], autojunk=False).get_opcodes()
        # Prompt words reached: where the last typed word lines up (not the untyped rest).
        reach = 0
        for op, a1, a2, b1, b2 in ops:
            if b2 == len(frag) and b2 > b1:
                # A misread at the end lines up with the rest of the sentence; count only as many
                # prompt words as words shown.
                reach = max(reach, a2 if op == "equal" else a1 + min(a2 - a1, b2 - b1))
        # And where this attempt's words begin in the sentence.
        first_new = max(0, len(frag) - new_count)
        begin = 0
        for op, a1, a2, b1, b2 in ops:
            if b1 <= first_new < b2 or (b1 == b2 == first_new):
                begin = a1 + (first_new - b1 if op == "equal" else 0)
                break
        # A short word can line up with a later one ("the"): never more words than shown, plus one.
        reach = min(reach, begin + new_count + 1)
        if reach > begin and new_count > 0:
            out.append({"index": len(out), "attempt": 1, "text": " ".join(sentences[k][begin:reach]),
                        "reason": "first try", "strokes": cur})
        cur = []

    i = 0
    while i < len(st):
        s = st[i]
        k = s["keys"]
        if s["kind"] == "tap" and k == "⌫":
            if not dirty:
                close(s["t0"])
            dirty = True
        elif (s["kind"] == "tap" and k == "␣" and i + 1 < len(st) and st[i + 1]["kind"] == "tap"
              and st[i + 1]["keys"] == "␣") or (s["kind"] == "swipe" and k.startswith("#10")):
            if not dirty:
                cur.append(s)
                if k == "␣":
                    cur.append(st[i + 1])
                close(st[i + 1]["t1"] + 400 if k == "␣" else s["t1"] + 400)
            cur, dirty = [], False
            if k == "␣":
                i += 1
        elif not dirty:
            cur.append(s)
        i += 1
    if not dirty:
        close(1 << 62)
    return out


def replay_data(events: list[dict], atts: list[dict] | None = None) -> dict:
    """Layout and timed strokes for the slow-motion replay page."""
    lay = newest_layout(events)
    tp = timed_points(events)
    by_t0 = {}
    for (_, t0), pts in tp.items():
        by_t0.setdefault(t0, []).append(pts)
    out = []
    for a in (atts if atts is not None else attempts(events)):
        st = a["strokes"]
        base = st[0]["t0"] if st else 0
        rows = []
        for s in st:
            cands = by_t0.get(s["t0"], [])
            pts = min(cands, key=lambda p: abs(p[0][0] - s["pts"][0][0]) + abs(p[0][1] - s["pts"][0][1])) if cands else []
            rows.append({k: s[k] for k in ("kind", "keys", "hand", "gesture", "gap", "pid")} |
                        {"p": [[round(x), round(y), t - base] for x, y, t in pts]})
        out.append({"index": a["index"], "attempt": a["attempt"], "text": a["text"],
                    "reason": a["reason"], "strokes": rows})
    keys = [{k: kk[k] for k in ("code", "label", "x", "y", "w", "h")} for kk in lay["keys"]]
    return {"w": lay["viewW"], "h": lay["viewH"], "keys": keys, "attempts": out}


LETTERS = set("abcdefghijklmnopqrstuvwxyz'")


def lab_data(events: list[dict]) -> dict:
    """Stream lab input. A typing test (typed live) gives its first tries per sentence."""
    if any(e.get("type") == "test_start" for e in events) and not any(e.get("type") == "sentence_start" for e in events):
        return _lab_data(events, typing_attempts(events))
    return _lab_data(events, None)


def _lab_data(events: list[dict], atts) -> dict:
    """Stream lab input: each attempt cut into chunks at hard edges, strokes with timed points.

    Hard edges, as the user types them: a space tap ends a word, two space taps in a row are a
    period, a slide from v (or a key beside it) onto the space bar is a comma, a slide up from Enter is a question mark.
    """
    rd = replay_data(events, atts)
    out = []
    for a in rd["attempts"]:
        chunks, cur = [], []
        st = a["strokes"]
        i = 0
        while i < len(st):
            s = st[i]
            k = s["keys"]
            punct = None
            if s["kind"] == "tap" and k == "␣":
                punct = " "
                if i + 1 < len(st) and st[i + 1]["kind"] == "tap" and st[i + 1]["keys"] == "␣":
                    punct, i = ".", i + 1
            elif s["kind"] == "swipe" and k[:1] in "cvbn" and k.endswith("␣"):
                punct = ","
            elif s["kind"] == "swipe" and k.startswith("#10"):
                punct = "?"
            if punct:
                chunks.append({"punct": punct, "strokes": cur})
                cur = []
            elif s["kind"] == "tap" and k not in LETTERS:
                print(f"  {a['index'] + 1}.{a['attempt']}: skipped a tap on {k!r}", file=sys.stderr)
            else:
                code = ord(k) if s["kind"] == "tap" else 0
                cur.append({"swipe": s["kind"] == "swipe", "code": code, "right": s["pid"] == 1,
                            "group": s["gesture"], "p": s["p"]})
            i += 1
        if cur:
            chunks.append({"punct": "", "strokes": cur})
        out.append({"id": f"{a['index'] + 1}.{a['attempt']}", "text": a["text"], "chunks": chunks})
    return {"attempts": out}


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("recording")
    ap.add_argument("--json", action="store_true", help="one JSON object per attempt, without raw points")
    ap.add_argument("--replay", metavar="OUT", help="write layout and timed strokes for the replay page")
    ap.add_argument("--lab", metavar="OUT", help="write stream lab input (see TapSwipeStreamLab)")
    args = ap.parse_args()
    if args.lab:
        with open(args.lab, "w") as f:
            json.dump(lab_data(load(args.recording)), f, separators=(",", ":"))
        return
    if args.replay:
        with open(args.replay, "w") as f:
            json.dump(replay_data(load(args.recording)), f, separators=(",", ":"))
        return
    for a in attempts(load(args.recording)):
        if args.json:
            b = dict(a, strokes=[{k: v for k, v in s.items() if k != "pts"} for s in a["strokes"]])
            print(json.dumps(b))
        else:
            print(show(a))


if __name__ == "__main__":
    main()
