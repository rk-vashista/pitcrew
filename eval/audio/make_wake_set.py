#!/usr/bin/env python3
"""Synthesises the wake-phrase audio: positives (a phrase in noise or music at a stated SNR), negative streams, and the
decoys. Writes audio/wake/*.wav and audio/wake/streams.tsv (id, split, kind, source, phrase, condition, start, end, path).

Development and held-out share no voice, no noise segment (first and second half of each recording), no music track and no
LibriSpeech speaker. SNR is the active speech level over the noise level.
"""
import hashlib
import multiprocessing as mp
import random
import subprocess

import numpy as np

from common import AUDIO, SR, mix_at_snr, read_wav, write_wav
from texts import DECOYS, PHRASES, SAME_BREATH, SPOKEN, TALK
from voices import VOICES, speak

OUT = AUDIO / "wake"
CONDITIONS = [("clean", None, None), ("car10", "TCAR", 10), ("car5", "TCAR", 5), ("car0", "TCAR", 0),
              ("street5", "STRAFFIC", 5), ("music10", "music", 10), ("music5", "music", 5)]
SPEEDS = [0.9, 1.1]


def seed(*parts):
    return int(hashlib.sha1("|".join(map(str, parts)).encode()).hexdigest()[:8], 16)


def decode_mp3(path):
    p = subprocess.run(["ffmpeg", "-v", "error", "-i", str(path), "-ac", "1", "-ar", str(SR), "-f", "f32le", "-"], capture_output=True)
    return np.frombuffer(p.stdout, dtype=np.float32).copy()


def music_files(split):
    files = sorted((AUDIO / "fma").glob("*.mp3"))
    return files[0::2] if split == "dev" else files[1::2]


def noise(name, split, length, rng):
    if name == "music":
        files = music_files(split)
        for _ in range(20):
            x = decode_mp3(rng.choice(files))
            if len(x) > length and np.abs(x).max() > 0.01:
                break
    else:
        x = read_wav(AUDIO / "noise" / f"{name}.wav")
        half = len(x) // 2
        x = x[:half] if split == "dev" else x[half:]
    if len(x) < length:
        x = np.tile(x, length // len(x) + 1)
    at = rng.randrange(0, max(1, len(x) - length))
    return x[at:at + length]


def positives(voice):
    vid, split = voice[0], voice[4]
    rows = []
    for phrase in PHRASES:
        clips = [(f"s{int(s * 100)}", speak(voice, SPOKEN[phrase] + ".", s)) for s in SPEEDS]
        cmd = SAME_BREATH[seed(vid, phrase) % len(SAME_BREATH)]
        clips.append(("cmd", speak(voice, f"{SPOKEN[phrase]}, {cmd}.", 1.0)))
        for tag, speech in clips:
            lead, tail = int(1.5 * SR), int(1.5 * SR)
            padded = np.concatenate([np.zeros(lead, np.float32), speech, np.zeros(tail, np.float32)])
            for cond, src, snr in CONDITIONS:
                if tag == "cmd" and cond not in ("car10", "music10"):
                    continue
                rng = random.Random(seed(vid, phrase, tag, cond))
                if src is None:
                    mixed = padded + np.random.default_rng(seed(vid, phrase, tag)).normal(0, 3e-4, len(padded)).astype(np.float32)
                else:
                    n = noise(src, split, len(padded), rng)
                    # SNR against the speech, not against the padded silence.
                    g_ref = mix_at_snr(speech, n[lead:lead + len(speech)], snr)
                    from common import active_rms, rms
                    g = active_rms(speech) / (rms(n) * 10 ** (snr / 20))
                    mixed = padded + g * n
                    peak = np.abs(mixed).max()
                    if peak > 0.95:
                        mixed = mixed * (0.9 / peak)
                # A level a phone on a dashboard might see: between a third and full of the synthetic one.
                mixed = mixed * rng.uniform(0.35, 1.0)
                sid = f"pos-{vid}-{phrase.replace(' ', '')}-{tag}-{cond}"
                write_wav(OUT / f"{sid}.wav", mixed)
                rows.append([sid, split, "pos", cond + ("+cmd" if tag == "cmd" else ""), phrase, cond,
                             f"{lead / SR:.2f}", f"{(lead + len(speech)) / SR:.2f}", f"wake/{sid}.wav"])
    return rows


def spoken_negatives(voice):
    vid, split = voice[0], voice[4]
    mine = [v[0] for v in VOICES if v[4] == split]
    index = mine.index(vid)
    rows = []
    for source, sentences in (("decoy", DECOYS), ("talk", TALK)):
        for i, text in enumerate(sentences):
            # Two voices of this split say each sentence.
            if (i % len(mine)) != index and ((i + 3) % len(mine)) != index:
                continue
            speech = speak(voice, text, 1.0)
            rng = random.Random(seed(vid, text))
            x = np.concatenate([np.zeros(SR, np.float32), speech, np.zeros(SR, np.float32)])
            if i % 2:
                n = noise("TCAR", split, len(x), rng)
                from common import active_rms, rms
                x = x + active_rms(speech) / (rms(n) * 10 ** 0.5) * n
            sid = f"neg-{source}-{vid}-{i:03d}"
            write_wav(OUT / f"{sid}.wav", x * rng.uniform(0.35, 1.0))
            rows.append([sid, split, "neg", source, "", "car10" if i % 2 else "clean", "", "", f"wake/{sid}.wav"])
    return rows


def long_negatives(split):
    """LibriSpeech (half of it in car noise at 10 dB), music, and noise alone, as long streams."""
    from common import active_rms, rms
    rows = []
    rng = random.Random(seed("long", split))
    speakers = sorted(p for p in (AUDIO / "LibriSpeech" / "dev-clean").iterdir() if p.is_dir())
    speakers = speakers[0::2] if split == "dev" else speakers[1::2]
    utterances = [f for s in speakers for f in sorted(s.rglob("*.flac"))]
    rng.shuffle(utterances)
    chunk, length, index, total = [], 0, 0, 0
    for f in utterances:
        x = read_wav(f)
        chunk += [x, np.zeros(int(rng.uniform(0.6, 1.5) * SR), np.float32)]
        length += len(chunk[-2]) + len(chunk[-1])
        if length >= 300 * SR:
            y = np.concatenate(chunk)
            noisy = index % 2 == 1
            if noisy:
                n = noise("TCAR", split, len(y), rng)
                y = y + active_rms(y) / (rms(n) * 10 ** 0.5) * n
                y = y / max(1.0, np.abs(y).max() / 0.95)
            sid = f"neg-libri-{split}-{index:02d}"
            write_wav(OUT / f"{sid}.wav", y)
            rows.append([sid, split, "neg", "librispeech+car10" if noisy else "librispeech", "", "", "", "", f"wake/{sid}.wav"])
            total += len(y)
            chunk, length, index = [], 0, index + 1
            if total >= 2 * 3600 * SR:
                break
    tracks = music_files(split)
    chunk, index = [], 0
    for i, f in enumerate(tracks):
        x = decode_mp3(f)
        if len(x):
            chunk.append(x)
        if len(chunk) == 10 or i == len(tracks) - 1:
            sid = f"neg-music-{split}-{index:02d}"
            write_wav(OUT / f"{sid}.wav", np.concatenate(chunk))
            rows.append([sid, split, "neg", "music", "", "", "", "", f"wake/{sid}.wav"])
            chunk, index = [], index + 1
    for name in ("TCAR", "TBUS", "STRAFFIC", "PCAFETER"):
        x = read_wav(AUDIO / "noise" / f"{name}.wav")
        half = len(x) // 2
        sid = f"neg-noise-{split}-{name}"
        write_wav(OUT / f"{sid}.wav", x[:half] if split == "dev" else x[half:])
        rows.append([sid, split, "neg", "noise", "", "", "", "", f"wake/{sid}.wav"])
    return rows


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    with mp.get_context("spawn").Pool(5) as pool:
        rows = [r for rs in pool.map(positives, VOICES, chunksize=1) for r in rs]
        print("positives", len(rows), flush=True)
        rows += [r for rs in pool.map(spoken_negatives, VOICES, chunksize=1) for r in rs]
        print("with spoken negatives", len(rows), flush=True)
        rows += [r for rs in pool.map(long_negatives, ["dev", "held"]) for r in rs]
    header = ["id", "split", "kind", "source", "phrase", "condition", "start", "end", "path"]
    (OUT / "streams.tsv").write_text("\n".join("\t".join(r) for r in [header] + rows) + "\n")
    print("streams", len(rows))


if __name__ == "__main__":
    main()
