"""What became of each word after the user finished it, from a live lab run.

    python3 word_fates.py NAME [-v]

For each word of the final reading, look at the moment its last stroke group arrived (the word
complete, shown last), then at every later moment:
  steady    right when finished, never changed
  flicker   right when finished, changed for a while, right again at the end
  broke     right when finished, wrong at the end
  fixed     wrong when finished, right at the end
  wrong     wrong when finished and at the end
"""
import difflib, glob, json, re, sys
from collections import Counter

def words(t): return re.findall(r"[a-z']+", t.lower())

def targets(final, target):
    """The target word each final word stands for (None if no 1:1 match)."""
    out = [None] * len(final)
    for tag, i1, i2, j1, j2 in difflib.SequenceMatcher(a=final, b=target, autojunk=False).get_opcodes():
        if tag == "equal" or (tag == "replace" and i2 - i1 == j2 - j1):
            for i in range(i1, i2): out[i] = target[j1 + i - i1]
    return out

name = sys.argv[1]; verbose = "-v" in sys.argv
skip = {1: {"1.1"}, 2: {"2.1", "5.1", "6.1"}}
c = Counter(); ex = []
for d in sorted(glob.glob(f"runs/la-{name}-[0-9]")):
    k = int(d.rsplit("-", 1)[1])
    for a in json.load(open(f"{d}/out.json"))["attempts"]:
        if a["id"] in skip.get(k, ()): continue
        target = words(a["text"])
        for ch in a["chunks"]:
            live = ch.get("live") or []
            if not live: continue
            snaps = {s["g"]: {(w.lower(), tuple(sp)) for w, sp in zip(s["words"], s["spans"]) if w} for s in live}
            snapw = {s["g"]: [w.lower() for w in s["words"] if w] for s in live}
            snaps_sp = {s["g"]: [tuple(sp) for w, sp in zip(s["words"], s["spans"]) if w] for s in live}
            text = {s["g"]: " ".join(w for w in s["words"] if w) for s in live}
            last = live[-1]
            fw = [(w.lower(), tuple(sp)) for w, sp in zip(last["words"], last["spans"]) if w]
            tg = targets([w for w, _ in fw], target)
            for (w, sp), t in zip(fw, tg):
                if t is None: c["unaligned"] += 1; continue
                b = sp[1]
                ok_done = (t, sp) in snaps.get(b, set())
                ok_end = w == t
                later = [g for g in snaps if g > b]
                changed = [g for g in sorted(later) if (t, sp) not in snaps[g]]
                # Only changes the user could see: the shown text through this word differs.
                def upto(g):
                    ws = [(w2, sp2) for w2, sp2 in zip(*[[x for x in L] for L in (snapw[g], snaps_sp[g])])]
                    return " ".join(w2 for w2, sp2 in ws if sp2[0] < sp[1])
                seen = upto(b)
                changed = [g for g in changed if upto(g) != seen]
                if changed:
                    run = 0
                    for g in sorted(later):
                        if g >= changed[0] and (t, sp) not in snaps[g]: run += 1
                        elif g > changed[0]: break
                    c["flicker_groups"] += run
                    grow = [sp2 for w2, sp2 in zip(snapw[changed[0]], snaps_sp[changed[0]]) if sp2[0] <= sp[0] < sp2[1]]
                    c["absorb" if grow and grow[0][1] > sp[1] else "reread"] += 1
                fate = ("steady" if not changed else "flicker") if ok_done and ok_end else \
                       "broke" if ok_done else "fixed" if ok_end else "wrong"
                c[fate] += 1
                if fate in ("broke", "flicker") or (verbose and fate == "fixed"):
                    g = changed[0]
                    ex.append(f"{fate:7} r{k} {a['id']:5} '{t}': {text[b]}  ->  {text[g]}")
tot = sum(c[kk] for kk in ("steady", "flicker", "broke", "fixed", "wrong"))
print(f"{name}: {tot} words: " + ", ".join(f"{kk} {c[kk]}" for kk in ("steady", "flicker", "broke", "fixed", "wrong", "unaligned")))
print(f"  visible changes: next stroke pulled into the word {c['absorb']}, same strokes read again {c['reread']}; mean groups until fixed {c['flicker_groups']/max(1,c['absorb']+c['reread']):.1f}")
for e in ex[:int(sys.argv[2]) if len(sys.argv) > 2 and sys.argv[2].isdigit() else 40]: print("   ", e)
