#!/usr/bin/env python3
"""Word errors, inserted command words and relative cost of each transcription run (run_asr.py).

A "false word" is one from hotwords.txt that a run wrote although it was not said: what biasing can invent."""
import pathlib
import re
import sys

from common import REPO_EVAL, RESULTS

HERE = pathlib.Path(__file__).resolve().parent


def words(s):
    s = s.lower().replace("ok,", "okay").replace(" ok ", " okay ")
    return [{"ok": "okay"}.get(w, w) for w in re.findall(r"[a-z0-9']+", s)]


def table(path):
    lines = path.read_text().splitlines()
    head = lines[0].split("\t")
    return [dict(zip(head, l.split("\t"))) for l in lines[1:]]


def distance(a, b):
    row = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        prev, row[0] = row[0], i
        for j, y in enumerate(b, 1):
            prev, row[j] = row[j], min(row[j] + 1, row[j - 1] + 1, prev + (x != y))
    return row[-1]


def main():
    refs = {r["id"]: r for f in ("commands.tsv", "callreplies.tsv") for r in table(REPO_EVAL / "commands" / f)}
    hot = {w.lower() for w in (HERE / "hotwords.txt").read_text().split()}
    names = sys.argv[1:] or ["greedy", "hot-1.5", "hot-3.0", "moonshine"]
    print("| listener | split | clips | word error rate | clips exactly right | command words heard | false command words (clips) | laptop ms, median |")
    print("|---|---|---|---|---|---|---|---|")
    for name in names:
        out = table(RESULTS / f"asr-{name}.tsv")
        for split in ("dev", "heldout"):
            errors = total = exact = said = heard = false = 0
            ms = []
            for r in out:
                ref = refs[r["row"]]
                if ref["split"] != split:
                    continue
                a, b = words(ref["text"]), words(r["text"])
                errors += distance(a, b)
                total += len(a)
                exact += a == b
                for w in set(a) & hot:
                    said += 1
                    heard += w in b
                false += bool((set(b) & hot) - set(a))
                ms.append(int(r["ms"]))
            ms.sort()
            n = len(ms)
            print(f"| {name} | {split} | {n} | {100 * errors / total:.1f}% | {100 * exact / n:.1f}% | {100 * heard / said:.1f}% | {false} | {ms[n // 2]} |")


if __name__ == "__main__":
    main()
