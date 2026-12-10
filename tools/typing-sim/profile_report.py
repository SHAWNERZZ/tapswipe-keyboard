"""Decode time by kind and run length, against the run lengths that end up as words.

    python3 profile_report.py RUN_NAME [COUNT]

Reads runs/la-RUN_NAME-K/out.json from `lab_all.sh RUN_NAME --profile`.
"""
import json
import sys
from collections import Counter, defaultdict


def main() -> None:
    name = sys.argv[1]
    count = int(sys.argv[2]) if len(sys.argv) > 2 else 8
    prof = defaultdict(lambda: [0.0, 0.0])
    won = Counter()
    split = [0.0] * 6
    units = 0
    for k in range(1, count + 1):
        d = json.load(open(f"runs/la-{name}-{k}/out.json"))
        for a in d["attempts"]:
            for c in a["chunks"]:
                units += c["units"]
                for key, v in c.get("profile", {}).items():
                    if key == "split":
                        for i, x in enumerate(v):
                            split[i] += x
                        continue
                    prof[key][0] += v[0]
                    prof[key][1] += v[1]
                for (f, t), w in zip(c["spans"], c["words"]):
                    if w:
                        won[t - f] += 1
    total_ms = sum(v[1] for v in prof.values())
    total_n = sum(v[0] for v in prof.values())
    print(f"{units} groups, {total_n:.0f} decodes, {total_ms / 1000:.1f} s, {total_ms / units:.0f} ms per group")
    kinds = sorted({k.split(':')[0] for k in prof})
    lens = sorted({int(k.split(':')[1]) for k in prof})
    print("\nms per group by kind and run length (decodes in brackets)")
    print("len   " + "".join(f"{k:>18}" for k in kinds) + "   words won")
    for n in lens:
        row = ""
        for k in kinds:
            v = prof.get(f"{k}:{n}")
            row += f"{v[1] / units:>10.1f} ({v[0]:>5.0f})" if v else " " * 18
        print(f"{n:>3}   {row}   {won[n]:>6}")
    names = ["resample", "encoder", "decoder", "beam", "lm", "total"]
    print("decoder's own split, ms per group: " + ", ".join(f"{n} {x / units:.1f}" for n, x in zip(names, split)))
    print("\nby kind: " + ", ".join(f"{k} {sum(v[1] for kk, v in prof.items() if kk.startswith(k + ':')) / units:.1f} ms" for k in kinds))
    print("ms per decode by length (main): " + ", ".join(
        f"{n}: {prof[f'main:{n}'][1] / max(1, prof[f'main:{n}'][0]):.1f}" for n in lens if f"main:{n}" in prof))


if __name__ == "__main__":
    main()
