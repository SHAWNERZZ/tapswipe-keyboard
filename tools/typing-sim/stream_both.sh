# usage: stream_both.sh NAME [stream_lab args...]  -> accuracy over final attempts of both stream tests
cd /Documents/code-claude/mobile/tapswipe-keyboard/tools/typing-sim
n=$1; shift
R1="/Documents/Notes/Typing Test/streamtest-20261129-210135-sentences.jsonl"
R2="/Documents/Notes/Typing Test/streamtest-20261130-052133-Stream.jsonl"
pipenv run python stream_lab.py "$R1" --fix 7.1:send=tell "$@" --out runs/bo-a-$n > runs/bo-a-$n.txt 2>&1
pipenv run python stream_lab.py "$R2" "$@" --out runs/bo-b-$n > runs/bo-b-$n.txt 2>&1
python3 - "$n" <<'PY'
import re, sys
n = sys.argv[1]
skip = {"a": {"1.1"}, "b": {"2.1", "5.1", "6.1"}}
ok = tot = 0; bad = []; ms = []
for r in "ab":
    for line in open(f"runs/bo-{r}-{n}.txt"):
        m = re.match(r"\s+(\d+\.\d+) (\d+)/(\d+) (.*)", line)
        if m and m.group(1) not in skip[r]:
            ok += int(m.group(2)); tot += int(m.group(3))
            if "≠" in m.group(4): bad.append(f"{r}{m.group(1)}: " + " ".join(re.findall(r"\[[^\]]*\]", m.group(4))))
        t = re.search(r"median (\d+) ms", line)
        if t: ms.append(int(t.group(1)))
print(f"{n}: {ok}/{tot} ({100*ok/tot:.1f}%), median ms {ms}")
for b in bad: print("    " + b)
PY
