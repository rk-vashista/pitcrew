"""The speech models, set up as SherpaTranscriber and SherpaVad set them up on the phone."""
import numpy as np
import sherpa_onnx

from common import MODELS, SR

PARAKEET = MODELS / "sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8"
MOONSHINE = MODELS / "sherpa-onnx-moonshine-base-en-quantized-2026-02-27"
KWS = MODELS / "sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01"


def moonshine(threads=2):
    return sherpa_onnx.OfflineRecognizer.from_moonshine_v2(
        encoder=str(MOONSHINE / "encoder_model.ort"), decoder=str(MOONSHINE / "decoder_model_merged.ort"),
        tokens=str(MOONSHINE / "tokens.txt"), num_threads=threads)


def parakeet(threads=2, hotwords_file="", hotwords_score=1.5):
    kw = {}
    if hotwords_file:
        kw = dict(decoding_method="modified_beam_search", max_active_paths=4, hotwords_file=str(hotwords_file),
                  hotwords_score=hotwords_score, modeling_unit="bpe", bpe_vocab=str(PARAKEET / "bpe.vocab"))
    return sherpa_onnx.OfflineRecognizer.from_transducer(
        encoder=str(PARAKEET / "encoder.int8.onnx"), decoder=str(PARAKEET / "decoder.int8.onnx"),
        joiner=str(PARAKEET / "joiner.int8.onnx"), tokens=str(PARAKEET / "tokens.txt"), num_threads=threads,
        model_type="nemo_transducer", **kw)


def transcribe(rec, x):
    s = rec.create_stream()
    s.accept_waveform(SR, x)
    rec.decode_stream(s)
    return " ".join(s.result.text.split())


def normalize(x):
    """AudioNormalizer.normalize."""
    if len(x) == 0:
        return x
    peak = float(np.abs(x).max())
    r = float(np.sqrt(np.mean(x.astype(np.float64) ** 2)))
    if r < 0.002 or peak == 0:
        return x
    gain = min(min(max(0.08 / r, 1.0), 8.0), 0.95 / peak)
    return x if 0.99 <= gain <= 1.01 else x * gain


def vad(threshold=0.5, min_silence=0.45, min_speech=0.2, max_speech=30.0):
    c = sherpa_onnx.VadModelConfig()
    c.silero_vad.model = str(MODELS / "silero_vad.onnx")
    c.silero_vad.threshold = threshold
    c.silero_vad.min_silence_duration = min_silence
    c.silero_vad.min_speech_duration = min_speech
    c.silero_vad.max_speech_duration = max_speech
    c.silero_vad.window_size = 512
    c.sample_rate = SR
    return sherpa_onnx.VoiceActivityDetector(c, buffer_size_in_seconds=60)


def bursts(x):
    """The segmentation of WakeListener.segment/finish, ported: yields (start_seconds, closed_seconds, judged_audio).

    One burst is judged once, on its whole audio if it ends within the preview length, else on its first preview frames.
    The listener's cooldown and 'not accepting' states are applied at scoring time, not here."""
    frame = SR // 20
    lead_frames, preview_frames, max_frames, min_frames, keep_tail = 6, 50, 240, 9, 3
    close_delay = 0.45
    v = vad()
    lead, burst, armed, lead_count, sent = [], None, False, 0, False
    for i in range(len(x) // frame):
        f = x[i * frame:(i + 1) * frame]
        v.accept_waveform(f)
        while not v.empty():
            v.pop()
        speaking = v.is_speech_detected()
        now = (i + 1) * frame / SR
        if burst is None:
            if not speaking:
                armed = True
            if speaking and armed:
                lead_count = len(lead)
                burst = lead + [f]
                start = now - len(burst) * frame / SR
                sent = False
            elif not speaking:
                lead = (lead + [f])[-lead_frames:]
            continue
        if speaking and len(burst) < max_frames:
            burst.append(f)
        if not speaking or len(burst) >= max_frames:
            hang = 0 if speaking else int(close_delay * 1000 / 50) - keep_tail
            kept = burst[:len(burst) - hang] if hang > 0 and len(burst) > hang else burst
            if not sent and len(kept) - lead_count >= min_frames:
                yield start, now, np.concatenate(kept)
            burst, lead = None, []
            continue
        if not sent and len(burst) >= preview_frames + lead_frames:
            sent = True
            yield start, now, np.concatenate(burst)
