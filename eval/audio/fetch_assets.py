#!/usr/bin/env python3
"""Downloads everything the audio evaluation needs into PITCREW_EVAL_WORK. Nothing downloaded here is committed or
redistributed. Re-running skips what is already there.

  speech and wake models  sherpa-onnx release assets (their licences: see THIRD_PARTY_NOTICES.md)
  voices                  VCTK VITS (CC BY 4.0 corpus), Kokoro v1.0 (Apache-2.0)
  noise                   DEMAND 16 kHz recordings (CC BY 4.0), https://zenodo.org/records/1227121
  speech negatives        LibriSpeech dev-clean (CC BY 4.0), https://www.openslr.org/12
  music negatives         a sample of FMA small (per-track Creative Commons licences), https://github.com/mdeff/fma
  real Indian speech      (optional: fetch_assets.py vctk_real) VCTK 0.92 speakers p248, p251, p376 (CC BY 4.0), https://datashare.ed.ac.uk/handle/10283/3443
"""
import random
import subprocess
import tarfile
import time
import zipfile
from concurrent.futures import ThreadPoolExecutor

from common import AUDIO, DL, MODELS

SHERPA = "https://github.com/k2-fsa/sherpa-onnx/releases/download"
MODEL_ARCHIVES = [
    "kws-models/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01",
    "asr-models/sherpa-onnx-moonshine-base-en-quantized-2026-02-27",
    "asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8",
    "tts-models/vits-vctk",
    "tts-models/kokoro-multi-lang-v1_0",
]
NOISES = ["TCAR", "TBUS", "STRAFFIC", "PCAFETER"]
VCTK_ZIP = "https://datashare.ed.ac.uk/bitstream/handle/10283/3443/VCTK-Corpus-0.92.zip"
FMA_ZIP = "https://os.unil.cloud.switch.ch/fma/fma_small.zip"


def fetch(url, dest):
    if dest.exists():
        return
    dest.parent.mkdir(parents=True, exist_ok=True)
    part = dest.with_suffix(dest.suffix + ".part")
    subprocess.run(["curl", "-sfL", "--retry", "3", "-o", str(part), url], check=True)
    part.rename(dest)


def models():
    fetch(f"{SHERPA}/asr-models/silero_vad.onnx", MODELS / "silero_vad.onnx")
    for a in MODEL_ARCHIVES:
        name = a.split("/")[1]
        if (MODELS / name).exists():
            continue
        archive = DL / f"{name}.tar.bz2"
        fetch(f"{SHERPA}/{a}.tar.bz2", archive)
        with tarfile.open(archive) as t:
            t.extractall(MODELS, filter="data")
    for repo, f in [("unsloth/functiongemma-270m-it-GGUF", "functiongemma-270m-it-Q4_K_M.gguf"),
                    ("unsloth/gemma-3-1b-it-GGUF", "gemma-3-1b-it-Q4_K_M.gguf")]:
        fetch(f"https://huggingface.co/{repo}/resolve/main/{f}", MODELS / f)


def noises():
    for n in NOISES:
        z = DL / "demand" / f"{n}_16k.zip"
        fetch(f"https://zenodo.org/records/1227121/files/{n}_16k.zip", z)
        if not (AUDIO / "noise" / f"{n}.wav").exists():
            (AUDIO / "noise").mkdir(parents=True, exist_ok=True)
            with zipfile.ZipFile(z) as f:
                member = next(m for m in f.namelist() if m.endswith("ch01.wav"))
                (AUDIO / "noise" / f"{n}.wav").write_bytes(f.read(member))


def libri():
    archive = DL / "dev-clean.tar.gz"
    fetch("https://www.openslr.org/resources/12/dev-clean.tar.gz", archive)
    if not (AUDIO / "LibriSpeech").exists():
        with tarfile.open(archive) as t:
            t.extractall(AUDIO, filter="data")


def _remote(url):
    from remotezip import RemoteZip
    return RemoteZip(url)


def fma(count=200, workers=8):
    out = AUDIO / "fma"
    out.mkdir(parents=True, exist_ok=True)
    if len(list(out.glob("*.mp3"))) >= count:
        return
    with _remote(FMA_ZIP) as z:
        names = sorted(n for n in z.namelist() if n.endswith(".mp3"))
    picked = random.Random(7).sample(names, count)

    def grab(chunk):
        with _remote(FMA_ZIP) as z:
            for n in chunk:
                dest = out / n.rsplit("/", 1)[1]
                if not dest.exists():
                    try:
                        dest.write_bytes(z.read(n))
                    except Exception as e:
                        print("skipped", n, e)

    with ThreadPoolExecutor(workers) as ex:
        list(ex.map(grab, [picked[i::workers] for i in range(workers)]))


def vctk_real(per_speaker=20):
    """The server drops range requests now and then, so each file is retried on a fresh connection; files already there are kept."""
    out = AUDIO / "vctk-real"
    out.mkdir(parents=True, exist_ok=True)
    if (out / "index.tsv").exists():
        return
    z = None

    def read(member):
        nonlocal z
        for attempt in range(6):
            try:
                z = z or _remote(VCTK_ZIP)
                return z.read(member)
            except KeyError:
                raise
            except Exception:
                z = None
                time.sleep(5 * (attempt + 1))
        raise RuntimeError(f"could not fetch {member}")

    rows = []
    for spk in ["p248", "p251", "p376"]:
        n = 0
        for k in range(2, 200):
            base = f"{spk}_{k:03d}"
            dest = out / f"{base}.flac"
            try:
                text = " ".join(read(f"txt/{spk}/{base}.txt").decode().split())
                if not dest.exists():
                    dest.write_bytes(read(f"wav48_silence_trimmed/{spk}/{base}_mic1.flac"))
            except KeyError:
                continue
            rows.append(f"{base}\t{spk}\t{text}")
            n += 1
            if n >= per_speaker:
                break
    (out / "index.tsv").write_text("id\tspeaker\ttext\n" + "\n".join(rows) + "\n")


if __name__ == "__main__":
    import sys
    # vctk_real is not run by default: its server often refuses range requests, and nothing reported here depends on it.
    for step in sys.argv[1:] or ["models", "noises", "libri", "fma"]:
        print("fetching", step, flush=True)
        globals()[step]()
        print("done", step, flush=True)
