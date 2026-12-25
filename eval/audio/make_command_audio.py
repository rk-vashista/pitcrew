#!/usr/bin/env python3
"""Synthesises the command and call-reply texts, each in two voices of its own split and two noise conditions.
Writes audio/commands/*.wav and audio/commands/index.tsv (key, row, split, voice, condition, path).
Rows written as speech-model output ("mishear") are not spoken: a voice saying a mishearing tests nothing."""
import multiprocessing as mp
import random

import numpy as np

from common import AUDIO, REPO_EVAL, SR, active_rms, rms, write_wav
from make_wake_set import noise, seed
from voices import VOICES, speak

OUT = AUDIO / "commands"
# The first voice of a row gets one of these, the second one of those.
CONDITIONS = (["clean", "car5", "car0"], ["car10", "music10", "street5"])
NOISE = {"car10": ("TCAR", 10), "car5": ("TCAR", 5), "car0": ("TCAR", 0), "street5": ("STRAFFIC", 5), "music10": ("music", 10)}


def rows():
    out = []
    for f in ("commands.tsv", "callreplies.tsv"):
        lines = (REPO_EVAL / "commands" / f).read_text().splitlines()
        head = lines[0].split("\t")
        out += [dict(zip(head, l.split("\t"))) for l in lines[1:]]
    return [r for r in out if r["category"] != "mishear"]


def jobs():
    out = []
    for r in rows():
        voices = [v[0] for v in VOICES if v[4] == ("dev" if r["split"] == "dev" else "held")]
        rng = random.Random(seed(r["id"]))
        for slot, voice in enumerate(rng.sample(voices, 2)):
            out.append((r["id"], r["split"], voice, rng.choice(CONDITIONS[slot]), r["text"]))
    return out


def render(job):
    rid, split, voice, condition, text = job
    v = next(v for v in VOICES if v[0] == voice)
    speech = speak(v, text, random.Random(seed(rid, voice)).choice([0.95, 1.0, 1.1]))
    if len(speech) == 0:
        return None
    pad = np.zeros(int(0.4 * SR), np.float32)
    x = np.concatenate([pad, speech, pad])
    rng = random.Random(seed(rid, voice, condition))
    if condition != "clean":
        src, snr = NOISE[condition]
        n = noise(src, split if split == "dev" else "held", len(x), rng)
        x = x + active_rms(speech) / (rms(n) * 10 ** (snr / 20)) * n
        x = x / max(1.0, np.abs(x).max() / 0.95)
    key = f"{rid}.{voice}"
    write_wav(OUT / f"{key}.wav", x * rng.uniform(0.35, 1.0))
    return [key, rid, split, voice, condition, f"commands/{key}.wav"]


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    work = sorted(jobs(), key=lambda j: j[2])  # one voice after another, so each worker loads few models
    with mp.get_context("spawn").Pool(5) as pool:
        out = [r for r in pool.map(render, work, chunksize=20) if r]
    head = ["key", "row", "split", "voice", "condition", "path"]
    (OUT / "index.tsv").write_text("\n".join("\t".join(r) for r in [head] + out) + "\n")
    print("clips", len(out), "skipped (the voice could not say it)", len(work) - len(out))


if __name__ == "__main__":
    main()
