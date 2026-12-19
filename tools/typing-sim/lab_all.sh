# usage: lab_all.sh NAME [stream_lab args...]
# The keyboard's scorer and its defaults are on, replayed group by group as the keyboard
# reads (--live 2, its word window). Args given here override them.
# Scores the stream lab on every recording: the two stream tests (final attempts) and the
# typing tests (first tries per sentence). Prints the total and the misses.
cd /Documents/code-claude/mobile/tapswipe-keyboard/tools/typing-sim
n=$1; shift
D="/Documents/Notes/Typing Test"
# Warm-up: the first lab run after the emulator starts reads some words differently (a cold
# decoder: "picked" for "could" on 2026-12-19). One sentence is enough.
first=$(ls "$D"/streamtest-*.jsonl | head -1)
pipenv run python stream_lab.py "$first" --use-scorer --limit 1 --out runs/la-$n-warm > /dev/null 2>&1
i=0
for R in "$D"/streamtest-*.jsonl "$D"/typingtest-20261207-19*.jsonl "$D"/typingtest-20261207-20*.jsonl "$D"/typingtest-20261208-*.jsonl "$D"/typingtest-20261219-*.jsonl; do
  i=$((i+1))
  fix=""; [[ "$R" == *20261129-210135* ]] && fix="--fix 7.1:send=tell"
  pipenv run python stream_lab.py "$R" $fix --use-scorer --word-cost 12 --swipe-end-cost 0 --live 2 "$@" --out runs/la-$n-$i > runs/la-$n-$i.txt 2>&1
done
python3 - "$n" "$i" <<'PY'
import re, sys
n, count = sys.argv[1], int(sys.argv[2])
skip = {1: {"1.1"}, 2: {"2.1", "5.1", "6.1"}}
ok = tot = 0; ms = []; bad = []
for k in range(1, count + 1):
    for line in open(f"runs/la-{n}-{k}.txt"):
        m = re.match(r"\s+(\d+\.\d+) (\d+)/(\d+) (.*)", line)
        if m and m.group(1) not in skip.get(k, set()):
            ok += int(m.group(2)); tot += int(m.group(3))
            for e in re.findall(r"\[[^\]]*\]", m.group(4)): bad.append(f"r{k}:{e}")
        t = re.search(r"median (\d+) ms", line)
        if t: ms.append(int(t.group(1)))
        if "error" in line.lower(): print(f"r{k}: {line.strip()[:100]}")
print(f"{n}: {ok}/{tot} ({100*ok/max(1,tot):.1f}%), median ms {ms}")
print("   " + " ".join(bad))
PY
