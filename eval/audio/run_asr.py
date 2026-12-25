#!/usr/bin/env python3
"""Transcribes the command audio and the real VCTK Indian-accent recordings.

  run_asr.py NAME...   NAME is greedy, moonshine, or hot-SCORE (Parakeet, modified_beam_search with hotwords.txt)

Writes results/asr-NAME.tsv (row, text, key, seconds of audio, milliseconds) and, for vctk, results/vctk-NAME.tsv.
The milliseconds are laptop time with 2 threads: compare them with each other, never with a phone."""
import multiprocessing as mp
import pathlib
import sys
import time

from common import AUDIO, RESULTS, SR, read_wav

HERE = pathlib.Path(__file__).resolve().parent
_rec = {}


def build(name):
    from recognisers import moonshine, parakeet
    if name == "moonshine":
        return moonshine(2)
    if name == "greedy":
        return parakeet(2)
    return parakeet(2, hotwords_file=HERE / "hotwords.txt", hotwords_score=float(name.split("-")[1]))


def one(job):
    from recognisers import normalize, transcribe
    name, key, row, path = job
    if name not in _rec:
        _rec.clear()
        _rec[name] = build(name)
    x = normalize(read_wav(AUDIO / path))
    began = time.perf_counter()
    text = transcribe(_rec[name], x)
    return [row, text, key, f"{len(x) / SR:.2f}", f"{(time.perf_counter() - began) * 1000:.0f}"]


def table(path):
    lines = path.read_text().splitlines()
    head = lines[0].split("\t")
    return [dict(zip(head, l.split("\t"))) for l in lines[1:]]


def main():
    names = sys.argv[1:] or ["greedy"]
    sets = {"asr": [(r["key"], r["row"], r["path"]) for r in table(AUDIO / "commands" / "index.tsv")]}
    vctk = AUDIO / "vctk-real" / "index.tsv"
    if vctk.exists():
        sets["vctk"] = [(r["id"], r["id"], f"vctk-real/{r['id']}.flac") for r in table(vctk)]
    with mp.get_context("spawn").Pool(4) as pool:
        for name in names:
            for label, items in sets.items():
                out = pool.map(one, [(name, k, r, p) for k, r, p in items], chunksize=10)
                head = ["row", "text", "key", "seconds", "ms"]
                (RESULTS / f"{label}-{name}.tsv").write_text("\n".join("\t".join(r) for r in [head] + out) + "\n")
                print(label, name, len(out), flush=True)


if __name__ == "__main__":
    main()
