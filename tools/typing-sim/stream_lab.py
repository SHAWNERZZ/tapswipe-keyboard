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
from stream_read import lab_data, load, newest_layout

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


def tap_all(data: dict, lay: dict, style: str, seed: int = 1) -> dict:
    """Replaces every attempt's strokes with one tap per letter of its target text.

    Taps land with the user's measured scatter and per-key offsets (params-user-20261111.json).
    style "even": the same gap between all taps, so timing says nothing about word edges.
    style "pause": 200 ms more before each new word. Punctuation in the text ends a chunk, as a
    space or period key would.
    """
    import random
    prm = json.load(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "params-user-20261111.json")))
    sigma, bias = prm.get("tap_sigma", 0.18), prm.get("tap_bias", {})
    keys = {}
    for k in lay["keys"]:
        c = k["code"]
        if 65 <= c <= 90:
            c += 32
        keys[c] = k
    rng = random.Random(seed)
    for a in data["attempts"]:
        chunks, cur, t, g = [], [], 0, 0
        for piece in re.findall(r"[A-Za-z']+|[.,?!]", a["text"]):
            if piece in ".,?!":
                chunks.append({"punct": piece, "strokes": cur}); cur = []
                t += 400
                continue
            if cur:
                t += 200 if style == "pause" else 0
            for ch in piece.lower():
                k = keys.get(ord(ch))
                if k is None:
                    continue
                bx, by = bias.get(ch, bias.get("*", [0, 0]))
                x = k["x"] + k["w"] / 2 + (bx + rng.gauss(0, sigma)) * k["w"] + lay["padLeft"]
                y = k["y"] + k["h"] / 2 + (by + rng.gauss(0, sigma)) * k["h"] + lay["padTop"] - lay["verticalCorrection"]
                hold = rng.randint(55, 95)
                cur.append({"swipe": False, "code": ord(ch), "right": False, "group": g,
                            "p": [[round(x), round(y), t], [round(x), round(y), t + hold]]})
                g += 1
                t += hold + rng.randint(110, 230)
        if cur:
            chunks.append({"punct": "", "strokes": cur})
        a["chunks"] = chunks
    return data


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("recording")
    ap.add_argument("--word-cost", type=float)
    ap.add_argument("--skip-tap-cost", type=float)
    ap.add_argument("--beam", type=int)
    ap.add_argument("--tap-lm", type=float, help="language weight for exactly tapped words")
    ap.add_argument("--tap-len", type=float, help="per-letter credit for exactly tapped words")
    ap.add_argument("--proper-cost", type=float, help="cost of a capitalized word that is not I")
    ap.add_argument("--contexts", type=int, help="readings per unit that get their own context")
    ap.add_argument("--context-words", type=int)
    ap.add_argument("--max-units", type=int)
    ap.add_argument("--join-streams", action="store_true", help=argparse.SUPPRESS)
    ap.add_argument("--apart", action="store_true", help="keep each stroke a separate segment (default joins them)")
    ap.add_argument("--no-tap-letters", action="store_true")
    ap.add_argument("--no-carry-context", action="store_true")
    ap.add_argument("--lm-weight", type=float, help="weight on the language part of the score")
    ap.add_argument("--oov-cost", type=float, help="cost of a word the language model does not know")
    ap.add_argument("--swipe-end-cost", type=float)
    ap.add_argument("--apart-needs-swipe", action="store_true")
    ap.add_argument("--double-apart", action="store_true", help="apart decode for 4-5 stroke runs with a double letter")
    ap.add_argument("--oov-lm-floor", type=float, help="lowest LM score for dictionary words the LM lacks")
    ap.add_argument("--gap-weight", type=float, help="weight on the pause before a word edge")
    ap.add_argument("--short-run", type=int, help="runs up to this many units get --contexts-short contexts")
    ap.add_argument("--contexts-short", type=int)
    ap.add_argument("--stick-last", type=float, help="bonus for keeping the last shown word as shown")
    ap.add_argument("--stick", type=float, help="bonus for keeping a passed word as shown")
    ap.add_argument("--live", type=int, help="replay group by group as the keyboard does, with this word window (0: no freezing)")
    ap.add_argument("--compound-bonus", type=float, help="bonus for an always-joined compound across 2+ groups")
    ap.add_argument("--compound-bonus-usually", type=float, help="bonus for a usually-joined compound")
    ap.add_argument("--gap-weight-join", type=float, help="weight when the pause argues against an edge")
    ap.add_argument("--gap-curve", type=int, help="0: 2026-12-07 pause curve, 1: refitted 2026-12-12")
    ap.add_argument("--personal", type=lambda v: v.lower() in ("1", "true", "yes"),
                    help="use the emulator's learned history (word and pair bonuses); off by default")
    ap.add_argument("--scoring-learned", type=lambda v: v.lower() in ("1", "true", "yes"),
                    help="score with the decoder's key centres (default) or the default ones")
    ap.add_argument("--votes", type=json.loads, help='presses of More (or Less, below 0) per word: {"our": 2}')
    ap.add_argument("--pair-weight", type=float, help="pair bonus at full count (default 3)")
    ap.add_argument("--tap-down-gaps", type=lambda v: v.lower() in ("1", "true", "yes"),
                    help="pause before a tap from its touch-down (true, default) or its lift (false)")
    ap.add_argument("--timing-cap", type=float)
    ap.add_argument("--timing-weight", type=float, help="weight on the two-thumb timing penalty")
    ap.add_argument("--apostrophe-cost", type=float)
    ap.add_argument("--start-only", action="store_true", help="edge check on word starts only")
    ap.add_argument("--edge-cost", type=float, help="cost of a word not starting/ending where its strokes do")
    ap.add_argument("--apart-max", type=int, help="largest run (strokes) also decoded apart")
    ap.add_argument("--double-bonus", type=float, help="bonus for a double letter typed as two strokes")
    ap.add_argument("--tap-runs-apart", type=int, help="0 joined, 1 apart, 2 both")
    ap.add_argument("--proper-cost-scorer", type=float)
    ap.add_argument("--unknown-cost", type=float)
    ap.add_argument("--use-scorer", action="store_true", help="score with the keyboard's TapSwipeStreamScorer")
    ap.add_argument("--double-cost", type=float, help="cost of a word without a double letter typed as two strokes")
    ap.add_argument("--tap-miss-cost", type=float, help="cost per tap the word has no letter for")
    ap.add_argument("--tap-top-k", type=int, help="decoder candidates for runs with taps")
    ap.add_argument("--dedupe-taps", action="store_true", help="two taps on one key reach the decoder as one")
    ap.add_argument("--unexpected-cost", type=float, help="cost of a word not in the top predictions")
    ap.add_argument("--both-ways", action="store_true", help="decode tap runs joined and apart")
    ap.add_argument("--compounds", action="store_true", help="offer two joined pieces as one known word")
    ap.add_argument("--side-only-cost", type=float, help="cost of a word only the per-thumb decode offered")
    ap.add_argument("--side-streams", type=int, help="streams by keyboard side: 1 instead, 2 as well")
    ap.add_argument("--beam-main", type=int, help="decoder beam, main decode of short runs")
    ap.add_argument("--beam-extra", type=int, help="decoder beam, extra decodes of short runs")
    ap.add_argument("--beam-long", type=int, help="decoder beam, runs of --long-run groups or more")
    ap.add_argument("--long-run", type=int)
    ap.add_argument("--max-inner-gap", type=float, help="ms; a run with a longer pause inside is not decoded")
    ap.add_argument("--decoder-beam", type=int, help="decoder beam width (300)")
    ap.add_argument("--profile", action="store_true", help="decode time by kind and run length")
    ap.add_argument("--detail", action="store_true", help="dump each word's candidates and time-order inversion")
    ap.add_argument("--tap-letters", action="store_true", help="a run of taps is one letter per tap")
    ap.add_argument("--timing", action="store_true", help="re-rank two-thumb runs by stroke timing")
    ap.add_argument("--carry-context", action="store_true", help="earlier sentences stay as context")
    ap.add_argument("--no-exact-taps", action="store_true", help="read tap runs only through the decoder")
    ap.add_argument("--fix", action="append", default=[], metavar="ID:WANT=TYPED",
                    help="score against what was really typed, e.g. 7.1:send=tell")
    ap.add_argument("--joins", action="store_true", help="print the join diagnosis")
    ap.add_argument("--tap-all", choices=["even", "pause"],
                    help="type every target letter as a tap instead of the recorded strokes")
    ap.add_argument("--limit", type=int, help="only the first N attempts (a warm-up run)")
    ap.add_argument("--data", help="lab input JSON to use instead of the recording's attempts")
    ap.add_argument("--out", default="runs/stream-lab")
    ap.add_argument("--timeout", type=float, default=2400)
    args = ap.parse_args()

    events = load(args.recording)
    data = json.load(open(args.data)) if args.data else lab_data(events)
    if args.limit:
        data["attempts"] = data["attempts"][:args.limit]
    if args.tap_all:
        data = tap_all(data, newest_layout(events), args.tap_all)
    tune = {k: v for k, v in (("wordCost", args.word_cost), ("skipTapCost", args.skip_tap_cost),
                              ("beam", args.beam), ("lmWeight", args.lm_weight),
                              ("contexts", args.contexts), ("contextWords", args.context_words),
                              ("maxUnits", args.max_units),
                              ("tapLm", args.tap_lm), ("tapLen", args.tap_len),
                              ("properCost", args.proper_cost), ("oovCost", args.oov_cost),
                              ("unexpectedCost", args.unexpected_cost),
                              ("swipeEndCost", args.swipe_end_cost), ("properCostScorer", args.proper_cost_scorer),
                              ("unknownCost", args.unknown_cost), ("tapRunsApart", args.tap_runs_apart), ("doubleBonus", args.double_bonus), ("apartMax", args.apart_max), ("edgeCost", args.edge_cost),
                              ("timingWeight", args.timing_weight), ("timingCap", args.timing_cap), ("gapWeight", args.gap_weight), ("gapCurve", args.gap_curve), ("gapWeightJoin", args.gap_weight_join), ("compoundBonus", args.compound_bonus), ("live", args.live), ("stick", args.stick), ("shortRun", args.short_run), ("contextsShort", args.contexts_short), ("stickLast", args.stick_last), ("compoundBonusUsually", args.compound_bonus_usually), ("tapDownGaps", args.tap_down_gaps), ("oovLmFloor", args.oov_lm_floor), ("apostropheCost", args.apostrophe_cost), ("personal", args.personal), ("pairWeight", args.pair_weight), ("votes", args.votes), ("scoringLearned", args.scoring_learned),
                              ("tapMissCost", args.tap_miss_cost), ("doubleCost", args.double_cost), ("tapTopK", args.tap_top_k)) if v is not None}
    if args.double_apart:
        tune["doubleApart"] = True
    if args.start_only:
        tune["edgeEnd"] = False
    if args.apart_needs_swipe:
        tune["apartNeedsSwipe"] = True
    if args.use_scorer:
        tune["useScorer"] = True
    if args.dedupe_taps:
        tune["dedupeTaps"] = True
    if args.both_ways:
        tune["bothWays"] = True
    if args.compounds:
        tune["compounds"] = True
    if args.detail:
        tune["detail"] = True
    if args.profile:
        tune["profile"] = True
    for key, val in (("beamMain", args.beam_main), ("beamExtra", args.beam_extra), ("beamLong", args.beam_long), ("longRun", args.long_run), ("maxInnerGap", args.max_inner_gap)):
        if val is not None:
            tune[key] = val
    if args.decoder_beam is not None:
        tune["decoderBeam"] = args.decoder_beam
    if args.side_only_cost is not None:
        tune["sideOnlyCost"] = args.side_only_cost
    if args.side_streams is not None:
        tune["sideStreams"] = args.side_streams
    if args.apart:
        tune["joinStreams"] = False
    if args.no_tap_letters:
        tune["tapLetters"] = False
    if args.no_carry_context:
        tune["carryContext"] = False
    if args.tap_letters:
        tune["tapLetters"] = True
    if args.timing:
        tune["timing"] = True
    if args.carry_context:
        tune["carryContext"] = True
    if args.no_exact_taps:
        tune["exactTaps"] = False
    fixes = {}
    for f in args.fix:
        aid, pair = f.split(":", 1)
        want, typed = pair.split("=", 1)
        fixes.setdefault(aid, {})[want] = typed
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
    dev.sh(f"mkdir -p {LAB}")
    dev.adb("push", local_in, f"{LAB}/in.json")
    owner = dev.sh(f"stat -c %u {APP_DIR}").strip()
    dev.sh(f"chown -R {owner}:{owner} {LAB}")
    started = time.time()
    for attempt in range(5):
        # A swipe on the keyboard: the decoder loads its word lists and weights on its first decode.
        dev.sh("input swipe 300 1862 700 1862 300")
        time.sleep(4)
        dev.sh(f"rm -f {LAB}/done {LAB}/out.json")
        dev.sh(f"am broadcast -a {ACTION} -p {PKG}")
        t0 = time.time()
        while time.time() - t0 < args.timeout:
            if dev.sh(f"ls {LAB}/done 2>/dev/null", check=False).strip():
                break
            time.sleep(2)
        else:
            raise SystemExit("timed out waiting for the stream lab")
        if "NOT_READY" not in dev.sh(f"cat {LAB}/out.json", check=False)[:300]:
            break
        print("decoder not ready, swiping again")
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
        target = [fixes.get(a["id"], {}).get(w, w) for w in words(a["text"])]
        pairs = align(target, words(" ".join(got)))
        ok = sum(1 for t, g in pairs if t and g and t == g)
        n = len(target)
        right += ok
        total += n
        shown = " ".join(g if t == g else f"[{g or '-'}≠{t or '-'}]" for t, g in pairs)
        print(f"{a['id']:>5} {ok}/{n}  {shown}")
        for c in a["chunks"]:
            if args.joins:
                for j in c.get("joins", []):
                    print(f"        {j['split']} {j['splitScore']:.1f} [{'; '.join(j.get('pieces', []))}]"
                          f"  <- {j['joined'][:1]} [{j.get('joinedParts', '')}]")
    unit_ms.sort()
    med = unit_ms[len(unit_ms) // 2] if unit_ms else 0
    p90 = unit_ms[int(len(unit_ms) * 0.9)] if unit_ms else 0
    print(f"\nwords right: {right}/{total} ({100 * right / max(1, total):.0f}%)")
    print(f"time per new group on the emulator: median {med:.0f} ms, 90th percentile {p90:.0f} ms")


if __name__ == "__main__":
    main()
