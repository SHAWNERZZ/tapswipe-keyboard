"""Two-finger letter order: what the decoder offered and what time order says, per word.

    python3 order_report.py RUN_NAME [COUNT]

Reads runs/la-RUN_NAME-K.txt and runs/la-RUN_NAME-K/out.json from `lab_all.sh RUN_NAME --detail`.
For every word read from strokes of two fingers, prints whether it was right, whether the wanted
word was among the candidates, and each one's time-order inversion (ms; -1 means no fit).
"""
import json
import re
import sys

SKIP = {1: {"1.1"}, 2: {"2.1", "5.1", "6.1"}}


def tokens(line: str):
    """(got, want) pairs from a lab result line; '-' marks a missing word."""
    out = []
    for m in re.finditer(r"\[([^\]≠]*)≠([^\]]*)\]|(\S+)", line):
        if m.group(3):
            out.append((m.group(3), m.group(3)))
        else:
            out.append((m.group(1), m.group(2)))
    return out


def main() -> None:
    name = sys.argv[1]
    count = int(sys.argv[2]) if len(sys.argv) > 2 else 8
    rows = []
    for k in range(1, count + 1):
        lines = {}
        for line in open(f"runs/la-{name}-{k}.txt"):
            m = re.match(r"\s+(\d+\.\d+) \d+/\d+ (.*)", line)
            if m and m.group(1) not in SKIP.get(k, set()):
                lines[m.group(1)] = m.group(2)
        d = json.load(open(f"runs/la-{name}-{k}/out.json"))
        for a in d["attempts"]:
            if a["id"] not in lines:
                continue
            det = [x for c in a["chunks"] for x in c.get("detail", [])]
            pairs = [p for p in tokens(lines[a["id"]]) if p[0] != "-"]
            if len(pairs) != len(det):
                continue  # alignment unclear: skip the attempt
            for (got, want), x in zip(pairs, det):
                if not x["two"]:
                    continue
                cands = {c[0].lower(): (c[1], c[2]) for c in x["cands"]}
                rows.append((k, a["id"], got, want, x["word"], cands))
    right = [r for r in rows if r[2] == r[3]]
    wrong = [r for r in rows if r[2] != r[3] and r[3] != "-"]
    print(f"two-finger words: {len(rows)}, right {len(right)}, wrong {len(wrong)}")

    def inv(c, w):
        return c.get(w, (None, None))[1]

    print("\nWRONG: got / want | want in list? | inversion got, want | score gap")
    fixable = 0
    for k, aid, got, want, w, c in wrong:
        ig, iw = inv(c, got), inv(c, want)
        gap = (c[got][0] - c[want][0]) if got in c and want in c else None
        better = iw is not None and ig is not None and iw >= 0 and (ig < 0 or iw < ig)
        fixable += better
        print(f"  r{k} {aid:5} {got:>12} / {want:<12} {'yes' if want in c else 'NO ':3}  "
              f"{ig if ig is not None else '':>7} {iw if iw is not None else '':>7}  "
              f"{'' if gap is None else f'{gap:.1f}':>5} {'<- timing favours want' if better else ''}")
    print(f"timing favours the wanted word in {fixable} of {len(wrong)}")

    print("\nRIGHT words that timing would hurt (a candidate with lower inversion):")
    hurt = 0
    for k, aid, got, want, w, c in right:
        iw = inv(c, got)
        if iw is None:
            continue
        rivals = [(o, v) for o, v in c.items() if o != got and v[1] >= 0 and (iw < 0 or v[1] < iw)]
        if rivals:
            hurt += 1
            o, v = max(rivals, key=lambda r: r[1][0])
            print(f"  r{k} {aid:5} {got:>12} inv {iw:>7.0f}  rival {o} inv {v[1]:.0f} gap {c[got][0] - v[0]:.1f}")
    print(f"{hurt} of {len(right)} right words have a rival with less inversion")


if __name__ == "__main__":
    main()
