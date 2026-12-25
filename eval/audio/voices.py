"""The synthetic voices. Every one is openly downloadable (no account, no gate). They are a proxy: none of them is an
Indian speaker, and the ones listed as Indian-accent proxies only carry the timbre and rhythm of an Indian speaker or a
Hindi-trained voice reading English words. Held-out voices are never used to tune anything."""
import numpy as np
import sherpa_onnx

from common import MODELS, SR, resample

# id, kind, model dir, speaker id, split, note.
# VCTK sids follow the sorted speaker list of VCTK's speaker-info.txt without p315. The VITS model ships no speaker table,
# so which voice is which speaker is NOT verified by ear; treat the "Indian" VCTK voices as intended, not proven.
VOICES = [
    ("vctk-21", "vctk", "vits-vctk", 21, "dev", "intended p248, Indian (F)"),
    ("vctk-24", "vctk", "vits-vctk", 24, "held", "intended p251, Indian (M)"),
    ("vctk-107", "vctk", "vits-vctk", 107, "dev", "intended p376, Indian (M)"),
    ("vctk-0", "vctk", "vits-vctk", 0, "dev", "intended p225, English (F)"),
    ("vctk-11", "vctk", "vits-vctk", 11, "held", "intended p237, Scottish (M)"),
    ("vctk-18", "vctk", "vits-vctk", 18, "dev", "intended p245, Irish (M)"),
    # Kokoro v1.0 (Apache-2.0) Hindi voices reading English text: an accent proxy only.
    ("hf_alpha", "kokoro", "kokoro-multi-lang-v1_0", 31, "dev", "Hindi-trained female voice reading English"),
    ("hf_beta", "kokoro", "kokoro-multi-lang-v1_0", 32, "held", "Hindi-trained female voice reading English"),
    ("hm_omega", "kokoro", "kokoro-multi-lang-v1_0", 33, "dev", "Hindi-trained male voice reading English"),
    ("hm_psi", "kokoro", "kokoro-multi-lang-v1_0", 34, "held", "Hindi-trained male voice reading English"),
    ("af_heart", "kokoro", "kokoro-multi-lang-v1_0", 3, "dev", "US English female"),
    ("am_michael", "kokoro", "kokoro-multi-lang-v1_0", 16, "held", "US English male"),
    ("bf_emma", "kokoro", "kokoro-multi-lang-v1_0", 21, "dev", "British English female"),
    ("bm_george", "kokoro", "kokoro-multi-lang-v1_0", 26, "held", "British English male"),
]

_cache = {}


def _model_dir(name):
    d = MODELS / name
    if not d.exists():
        raise FileNotFoundError(f"{d} is missing: run fetch_assets.py")
    return d


def _tts(kind, dirname):
    key = (kind, dirname)
    if key in _cache:
        return _cache[key]
    d = _model_dir(dirname)
    if kind == "vctk":
        m = sherpa_onnx.OfflineTtsModelConfig(vits=sherpa_onnx.OfflineTtsVitsModelConfig(
            model=str(d / "vits-vctk.int8.onnx"), lexicon=str(d / "lexicon.txt"), tokens=str(d / "tokens.txt")), num_threads=2)
    else:
        m = sherpa_onnx.OfflineTtsModelConfig(kokoro=sherpa_onnx.OfflineTtsKokoroModelConfig(
            model=str(d / "model.onnx"), voices=str(d / "voices.bin"), tokens=str(d / "tokens.txt"),
            data_dir=str(d / "espeak-ng-data"), lexicon=f"{d}/lexicon-us-en.txt,{d}/lexicon-gb-en.txt", lang="en-us"), num_threads=2)
    tts = sherpa_onnx.OfflineTts(sherpa_onnx.OfflineTtsConfig(model=m))
    _cache[key] = tts
    return tts


def speak(voice, text, speed=1.0):
    vid, kind, dirname, who, _split, _note = voice
    tts = _tts(kind, dirname)
    audio = tts.generate(text, sid=who, speed=speed)
    x = np.asarray(audio.samples, dtype=np.float32)
    if len(x) == 0 or audio.sample_rate <= 0:  # a text made only of words the voice cannot say
        return np.zeros(0, np.float32)
    return resample(x, audio.sample_rate, SR)


def by_id(vid):
    return next(v for v in VOICES if v[0] == vid)
