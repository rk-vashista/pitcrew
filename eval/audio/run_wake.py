#!/usr/bin/env python3
"""Runs the recognisers over the wake streams.

  run_wake.py bursts            audio/wake/bursts.tsv: each burst WakeListener would judge, as Moonshine and Parakeet wrote it
  run_wake.py kws SCORE THRESH  results/kws-SCORE-THRESH.tsv: keyword spotter detections (all phrases and their spellings in one spotter)
"""
import multiprocessing as mp
import sys
import time

import numpy as np

from common import AUDIO, REPO_EVAL, RESULTS, SR, read_wav
from texts import PHRASES

_models = None
HOTWORDS = REPO_EVAL / "audio" / "hotwords.txt"


def streams():
    lines = (AUDIO / "wake" / "streams.tsv").read_text().splitlines()
    head = lines[0].split("\t")
    return [dict(zip(head, l.split("\t"))) for l in lines[1:]]


def bursts_of(row):
    global _models
    from recognisers import bursts, moonshine, normalize, parakeet, transcribe
    if _models is None:
        _models = (moonshine(2), parakeet(2, hotwords_file=HOTWORDS, hotwords_score=1.0))
    moon, para = _models
    out = []
    for i, (t0, closed, audio) in enumerate(bursts(read_wav(AUDIO / row["path"]))):
        a = normalize(audio)
        began = time.perf_counter()
        m = transcribe(moon, a)
        mid = time.perf_counter()
        p = transcribe(para, a)
        out.append([row["id"], str(i), f"{t0:.2f}", f"{t0 + len(audio) / SR:.2f}", f"{closed:.2f}", m, p,
                    f"{(mid - began) * 1000:.0f}", f"{(time.perf_counter() - mid) * 1000:.0f}"])
    return out


# Transcript matching takes these for granted; the spotter has to be told each spelling.
SPELLINGS = {"Hey Pitcrew": ["Hey pit crew"], "Ok Buddy": ["Okay buddy"], "Hey Copilot": ["Hey co pilot", "Hey co-pilot"]}


def keyword_lines(score, threshold):
    import sentencepiece as spm
    from recognisers import KWS
    sp = spm.SentencePieceProcessor(model_file=str(KWS / "bpe.model"))
    return [" ".join(sp.encode(s.upper(), out_type=str)) + f" :{score} #{threshold} @{p.replace(' ', '_')}"
            for p in PHRASES for s in [p] + SPELLINGS.get(p, [])]


def kws_of(job):
    global _models
    import sherpa_onnx
    from recognisers import KWS
    row, keywords = job
    if _models is None:
        name = "epoch-12-avg-2-chunk-16-left-64.int8.onnx"
        _models = sherpa_onnx.KeywordSpotter(
            tokens=str(KWS / "tokens.txt"), encoder=str(KWS / f"encoder-{name}"), decoder=str(KWS / f"decoder-{name}"),
            joiner=str(KWS / f"joiner-{name}"), keywords_file=keywords, num_threads=1)
    spotter = _models
    x = read_wav(AUDIO / row["path"])
    x = np.concatenate([x, np.zeros(SR, np.float32)])
    stream = spotter.create_stream()
    out, step = [], SR // 10
    for at in range(0, len(x), step):
        stream.accept_waveform(SR, x[at:at + step])
        while spotter.is_ready(stream):
            spotter.decode_stream(stream)
            found = spotter.get_result(stream)
            if found:
                out.append([row["id"], f"{(at + step) / SR:.2f}", found.replace("_", " ")])
                spotter.reset_stream(stream)
    return out


def main():
    what = sys.argv[1]
    rows = streams()
    ctx = mp.get_context("spawn")
    if what == "bursts":
        rows.sort(key=lambda r: -(AUDIO / r["path"]).stat().st_size)
        with ctx.Pool(int(sys.argv[2]) if len(sys.argv) > 2 else 6) as pool:
            out = [b for bs in pool.imap(bursts_of, rows, chunksize=1) for b in bs]
        head = ["stream", "burst", "start", "end", "closed", "moonshine", "parakeet", "moonshine_ms", "parakeet_ms"]
        path = AUDIO / "wake" / "bursts.tsv"
    else:
        score, threshold = sys.argv[2], sys.argv[3]
        kw = RESULTS / f"keywords-{score}-{threshold}.txt"
        kw.write_text("\n".join(keyword_lines(score, threshold)) + "\n")
        with ctx.Pool(6) as pool:
            out = [d for ds in pool.imap(kws_of, [(r, str(kw)) for r in rows], chunksize=1) for d in ds]
        head = ["stream", "time", "phrase"]
        path = RESULTS / f"kws-{score}-{threshold}.tsv"
    path.write_text("\n".join("\t".join(r) for r in [head] + out) + "\n")
    print(what, len(out), "->", path)


if __name__ == "__main__":
    main()
