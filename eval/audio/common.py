"""Shared paths and audio helpers for the evaluation scripts. Nothing here touches the repository: every download and every
generated file lives under PITCREW_EVAL_WORK (default: ./eval-work next to the checkout, which is not tracked)."""
import os
import pathlib

import numpy as np

SR = 16000
WORK = pathlib.Path(os.environ.get("PITCREW_EVAL_WORK", pathlib.Path(__file__).resolve().parents[2] / "eval-work"))
MODELS = WORK / "models"
DL = WORK / "dl"
AUDIO = WORK / "audio"
RESULTS = WORK / "results"
REPO_EVAL = pathlib.Path(__file__).resolve().parents[1]
for d in (MODELS, DL, AUDIO, RESULTS):
    d.mkdir(parents=True, exist_ok=True)


def rms(x):
    return float(np.sqrt(np.mean(np.square(x, dtype=np.float64)) + 1e-12))


def resample(x, sr_in, sr_out=SR):
    if sr_in == sr_out:
        return np.asarray(x, dtype=np.float32)
    from scipy.signal import resample_poly
    from math import gcd
    g = gcd(sr_in, sr_out)
    return resample_poly(x, sr_out // g, sr_in // g).astype(np.float32)


def active_rms(x, frame=400, floor_db=-45):
    """RMS over the frames that are speech-like: above floor_db relative to the loudest frame. SNR is stated against this."""
    n = len(x) // frame
    if n == 0:
        return rms(x)
    fr = x[: n * frame].reshape(n, frame)
    e = np.sqrt(np.mean(fr.astype(np.float64) ** 2, axis=1) + 1e-12)
    keep = e > e.max() * 10 ** (floor_db / 20)
    return float(np.sqrt(np.mean(e[keep] ** 2)))


def mix_at_snr(speech, noise, snr_db):
    """Adds noise to speech so that active speech level over noise level is snr_db. Noise is tiled or cut to the speech length."""
    if len(noise) < len(speech):
        noise = np.tile(noise, int(np.ceil(len(speech) / len(noise))))
    noise = noise[: len(speech)]
    g = active_rms(speech) / (rms(noise) * 10 ** (snr_db / 20))
    out = speech + g * noise
    peak = np.abs(out).max()
    return (out / peak * 0.9).astype(np.float32) if peak > 0.95 else out.astype(np.float32)


def write_wav(path, x):
    import soundfile as sf
    pathlib.Path(path).parent.mkdir(parents=True, exist_ok=True)
    sf.write(str(path), np.clip(x, -1, 1), SR, subtype="PCM_16")


def read_wav(path):
    import soundfile as sf
    x, sr = sf.read(str(path), dtype="float32")
    if x.ndim > 1:
        x = x.mean(axis=1)
    return resample(x, sr)
