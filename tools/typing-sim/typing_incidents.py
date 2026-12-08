"""Finds every spot in a typing test where the user started correcting, and what was wrong then.

    pipenv run python typing_incidents.py RECORDING.jsonl

An incident is a run of deletions after the text had grown. For each: the time, the prompt words
around it, what the field showed against them just before the first deletion, and the strokes of
the last few seconds before it (tap or swipe, keys passed, hand, gap, overlap group). The words a
correction was made for are the ones shown wrong there, at their first appearance.
"""
import difflib
import json
import re
import sys

from stream_read import Board, newest_layout, strokes


def norm(w):
    return re.sub(r"[^\w']", "", w.lower())


def main():
    specs = "--specs" in sys.argv
    args = [a for a in sys.argv[1:] if a != "--specs"]
    ev = [json.loads(l) for l in open(args[0]) if l.strip()]
    t0 = ev[0]["t"]
    prompt = [e for e in ev if e["type"] == "test_start"][0]["words"]
    pn = [norm(w) for w in prompt]
    board = Board(newest_layout(ev))
    # Field states, dropping the momentary ones the keyboard writes in two steps.
    raw = [(e["t"], e["text"]) for e in ev if e["type"] == "field"]
    states = []
    for i, (t, txt) in enumerate(raw):
        nxt = raw[i + 1][0] if i + 1 < len(raw) else t + 10_000
        if nxt - t >= 120 and (not states or states[-1][1] != txt):
            states.append((t, txt))
    n = 0
    growing = True
    for i in range(1, len(states)):
        (tp, prev), (t, cur) = states[i - 1], states[i]
        if len(cur) < len(prev.rstrip()) and growing:
            growing = False
            n += 1
            tw = prev.split()
            # Only the prompt up to about where the text has got to.
            pa = pn[:len(tw) + 1]
            sm = difflib.SequenceMatcher(a=pa, b=[norm(w) for w in tw], autojunk=False)
            wrong = []
            for op, a1, a2, b1, b2 in sm.get_opcodes():
                if op != "equal":
                    wrong.append((" ".join(prompt[a1:a2]) or "-", " ".join(tw[b1:b2]) or "-", b1))
            # Drop a mismatch that is just the word still being typed at the end.
            wrong = [w for w in wrong if w[1] != "-"]
            tail = " ".join(tw[-8:])
            key = tuple(w[0] for w in wrong[-1:])
            if key and key == getattr(main, "last_key", None):
                continue
            main.last_key = key
            if specs:
                # A replay window for replay_windows.py: the 3 s of strokes before the first delete.
                want = norm(wrong[-1][0].split()[0]) if wrong else ""
                if want:
                    print(f"i{n}-{want}:{max(0, (tp - t0) / 1000 - 3.0):.1f}:{(tp - t0) / 1000 - 0.05:.1f}:{want}")
                continue
            print(f"\n#{n} at {(tp - t0) / 1000:.1f}s  shown: …{tail}")
            for want, got, _ in wrong[-3:]:
                print(f"   want {want!r:28} shown {got!r}")
            for s in strokes(ev, board, tp - 4000, tp + 1):
                gap = "" if s["gap"] is None else s["gap"]
                print(f"      {gap:>6} g{s['gesture']:<3} {s['hand']} {'tap  ' if s['kind'] == 'tap' else 'swipe'} {s['keys']}")
        elif len(cur) > len(prev):
            growing = True


if __name__ == "__main__":
    main()
