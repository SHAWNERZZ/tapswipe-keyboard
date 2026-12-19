"""Counts words the keyboard changed after the user had typed past them, from a live lab run.

    python3 late_changes.py NAME [-v]   (runs/la-NAME-*/out.json, made by lab_all.sh NAME --live W)

The live run keeps what the keyboard showed after each stroke group. A word is passed when a later
word shows after it. A late change: a passed word (its text and its strokes) is gone in the next
snapshot. Each is checked against the sentence the user typed:
  broke  the word was right, its strokes now read wrong
  fixed  the word was wrong, its strokes now read right
  churn  wrong before and after
"""
import difflib, glob, json, re, sys
from collections import Counter

def words(t): return re.findall(r"[a-z']+", t.lower())

def right_flags(shown, target):
    ok = [False] * len(shown)
    for tag, i1, i2, j1, j2 in difflib.SequenceMatcher(a=shown, b=target, autojunk=False).get_opcodes():
        if tag == "equal":
            for i in range(i1, i2): ok[i] = True
    return ok

def snap_words(s):
    return [(w.lower(), tuple(sp)) for w, sp in zip(s["words"], s["spans"]) if w]

name = sys.argv[1]
verbose = "-v" in sys.argv
skip = {1: {"1.1"}, 2: {"2.1", "5.1", "6.1"}}
c = Counter(); lines = []; ms = []; dec = []
for d in sorted(glob.glob(f"runs/la-{name}-[0-9]")):
    k = int(d.rsplit("-", 1)[1])
    for a in json.load(open(f"{d}/out.json"))["attempts"]:
        if a["id"] in skip.get(k, ()): continue
        target = words(a["text"])
        for ch in a["chunks"]:
            live = ch.get("live") or []
            prev = None
            for s in live:
                ms.append(s["ms"]); dec.append(s.get("decodes", 0))
                cur = snap_words(s)
                ok = right_flags([w for w, _ in cur], target)
                if prev:
                    pcur, pok = prev
                    have = set(cur)
                    changed = [i for i in range(len(pcur) - 1) if pcur[i] not in have]
                    if changed:
                        kinds = []
                        for i in changed:
                            w, (a0, a1) = pcur[i]
                            cover = [q for q, (_, (b0, b1)) in enumerate(cur) if b0 < a1 and b1 > a0]
                            now_ok = bool(cover) and all(ok[q] for q in cover)
                            kinds.append("broke" if pok[i] and not now_ok else "fixed" if not pok[i] and now_ok else "churn")
                        kind = "broke" if "broke" in kinds else "fixed" if "fixed" in kinds else "churn"
                        c[kind] += 1
                        c["passed_changes"] += len(changed)
                        if verbose or kind == "broke":
                            lines.append(f"{kind:5} r{k} {a['id']:5} g{s['g']:<3} {' '.join(w for w, _ in pcur)}  ->  {' '.join(w for w, _ in cur)}")
                prev = (cur, ok)
        c["snapshots"] += sum(len(ch.get("live") or []) for ch in a["chunks"])
print(f"{name}: {c['snapshots']} snapshots; late changes: broke {c['broke']}, fixed {c['fixed']}, churn {c['churn']}")
ms.sort()
if ms: print(f"  search per group: median {ms[len(ms)//2]:.0f} ms, p90 {ms[int(len(ms)*.9)]:.0f} ms, max {ms[-1]:.0f} ms")
if dec: print(f"  decoder calls per group: mean {sum(dec)/len(dec):.1f}")
for e in lines[:80]: print("   ", e)
