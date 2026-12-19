#!/usr/bin/env python3
"""Downloads the models the instrumented tests need, verifies them and lays them out like the app does.

Usage: fetch-test-models.py <cache-dir>

Files come from models/src/main/assets/manifest.json, so the URLs and sha256 values are the ones
the app uses. Archives are extracted flat with the single top-level directory dropped, exactly as
TarBz2Extractor does it. The sample recordings come from the whisper tiny.en repository.
"""
import hashlib
import json
import shutil
import subprocess
import sys
import tarfile
import urllib.request
from pathlib import Path

MODEL_IDS = ["whisper-tiny-en", "moonshine-tiny-en", "piper-en-us-amy-medium", "silero-vad", "kws-zipformer-gigaspeech-3.3m-int8"]
WAV_BASE = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-tiny.en/resolve/main/test_wavs/"
WAVS = ["0.wav", "1.wav", "trans.txt"]
MANIFEST = Path(__file__).resolve().parents[2] / "models/src/main/assets/manifest.json"


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def extract_flat(archive: Path, target: Path) -> None:
    staging = target / ".extracting"
    shutil.rmtree(staging, ignore_errors=True)
    staging.mkdir(parents=True)
    with tarfile.open(archive) as tar:
        tar.extractall(staging, filter="data")
    children = list(staging.iterdir())
    top = children[0] if len(children) == 1 and children[0].is_dir() else staging
    for child in top.iterdir():
        destination = target / child.name
        if destination.is_dir():
            shutil.rmtree(destination)
        shutil.move(str(child), destination)
    shutil.rmtree(staging)


def main() -> None:
    cache = Path(sys.argv[1])
    manifest = json.loads(MANIFEST.read_text())
    for entry in manifest["models"]:
        if entry["id"] not in MODEL_IDS:
            continue
        target = cache / entry["id"]
        target.mkdir(parents=True, exist_ok=True)
        for file in entry["files"]:
            destination = target / file["path"]
            done = target / f".done-{file['path']}"
            if done.exists() or (destination.exists() and sha256(destination) == file["sha256"]):
                print("cached  ", destination)
                continue
            subprocess.check_call(["curl", "-fL", "--retry", "3", "-o", str(destination), file["url"]])
            if destination.stat().st_size != file["sizeBytes"] or sha256(destination) != file["sha256"]:
                destination.unlink()
                sys.exit(f"checksum mismatch for {file['url']}")
            print("verified", destination)
            if file.get("archive") == "tar_bz2":
                extract_flat(destination, target)
                destination.unlink()
                done.write_text("extracted\n")
    wavs = cache / "test_wavs"
    wavs.mkdir(exist_ok=True)
    for name in WAVS:
        if not (wavs / name).exists():
            urllib.request.urlretrieve(WAV_BASE + name, wavs / name)
            print("fetched ", wavs / name)


if __name__ == "__main__":
    main()
