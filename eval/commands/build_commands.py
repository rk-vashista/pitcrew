#!/usr/bin/env python3
"""Expands families.txt into commands.tsv, with a development / held-out split made per family.

Run from anywhere: python3 eval/commands/build_commands.py
The split is deterministic (a hash of the family name, stratified by expected intent), and the output is committed,
so a changed families.txt shows up as a changed commands.tsv in review. "log" families are always development.
"""
import hashlib
import pathlib
import sys

HERE = pathlib.Path(__file__).resolve().parent


def parse(name="families.txt"):
    rows = []
    for raw in (HERE / name).read_text().splitlines():
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        fam, cat, ctx, exp, slots, texts = [x.strip() for x in line.split("##")]
        for t in texts.split(" ;; "):
            t = t.strip()
            s = slots
            if " @@ " in t:
                t, s = [x.strip() for x in t.split(" @@ ")]
            rows.append(dict(family=fam, category=cat, context=ctx, expected=exp, slots=s, text=t))
    return rows


def split(rows):
    fams = {}
    for r in rows:
        fams.setdefault(r["family"], r)
    by_intent = {}
    for f, r in fams.items():
        if r["category"] == "log":
            continue
        by_intent.setdefault(r["expected"], []).append(f)
    held = set()
    for intent, fs in by_intent.items():
        fs.sort(key=lambda f: hashlib.sha1(f.encode()).hexdigest())
        for i, f in enumerate(fs):
            if len(fs) >= 2 and i % 5 in (1, 3):
                held.add(f)
    return held


def emit(src, dst, prefix):
    rows = parse(src)
    held = split(rows)
    out = ["id\tsplit\tfamily\tcategory\tcontext\texpected\tslots\ttext"]
    for i, r in enumerate(rows, 1):
        sp = "heldout" if r["family"] in held else "dev"
        out.append("\t".join([f"{prefix}{i:03d}", sp, r["family"], r["category"], r["context"], r["expected"], r["slots"], r["text"]]))
    (HERE / dst).write_text("\n".join(out) + "\n")
    n_dev = sum(1 for r in rows if r["family"] not in held)
    print(f"{dst}: {len(rows)} utterances: {n_dev} development, {len(rows) - n_dev} held-out", file=sys.stderr)


def main():
    emit("families.txt", "commands.tsv", "c")
    emit("families_callreply.txt", "callreplies.tsv", "r")


if __name__ == "__main__":
    main()
