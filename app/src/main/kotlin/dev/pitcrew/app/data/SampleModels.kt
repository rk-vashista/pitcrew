package dev.pitcrew.app.data

import dev.pitcrew.core.ModelSlot
import dev.pitcrew.models.DeviceInfo
import dev.pitcrew.models.InstallState
import dev.pitcrew.models.ModelEntry
import dev.pitcrew.models.ModelFile
import dev.pitcrew.models.ModelState

private const val MB = 1_000_000L
private const val GB = 1_000_000_000L
private const val PLACEHOLDER_SHA256 = "0000000000000000000000000000000000000000000000000000000000000000"

/** A phone like the Pixel 9a: 8 GB of RAM and 12 GB of free storage. */
internal val SampleDevice = DeviceInfo(totalRamBytes = 8 * GB, freeStorageBytes = 12 * GB)

private fun sampleEntry(
    id: String,
    slot: ModelSlot,
    name: String,
    description: String,
    quantization: String,
    sizeBytes: Long,
    minRamMb: Int,
) = ModelEntry(
    id = id,
    slot = slot,
    name = name,
    description = description,
    family = id.substringBefore('-'),
    quantization = quantization,
    languages = listOf("en"),
    minRamMb = minRamMb,
    license = "MIT",
    files = listOf(
        ModelFile(
            path = "$id.bin",
            url = "https://example.invalid/$id.bin",
            sizeBytes = sizeBytes,
            sha256 = PLACEHOLDER_SHA256,
        ),
    ),
)

private fun installed(entry: ModelEntry, isDefault: Boolean = false) =
    ModelState(entry, InstallState.Installed(entry.totalSizeBytes), isDefault)

private fun available(entry: ModelEntry) = ModelState(entry, InstallState.NotInstalled, isDefault = false)

/**
 * A small hardcoded catalogue for previews and tests, covering all four crew slots, with one
 * installed default model per slot. Sizes and descriptions are illustrative, not a real manifest.
 */
internal val SampleModelStates: List<ModelState> = listOf(
    installed(
        sampleEntry("whisper-tiny-en-q5", ModelSlot.LISTENER, "Whisper tiny", "Tiny and fast. English only.", "q5_1", 75 * MB, 1_000),
        isDefault = true,
    ),
    available(sampleEntry("whisper-base-f16", ModelSlot.LISTENER, "Whisper base", "Best quality for its size", "f16", 142 * MB, 2_000)),
    available(sampleEntry("whisper-small-q5", ModelSlot.LISTENER, "Whisper small", "More accurate with accents, slower", "q5_1", 190 * MB, 3_000)),
    available(sampleEntry("whisper-large-v3-turbo-q5", ModelSlot.LISTENER, "Whisper large-v3 turbo", "Near top accuracy at half the cost", "q5_0", 574 * MB, 4_000)),
    installed(
        sampleEntry("gemma-3-1b-it-q4", ModelSlot.THINKER, "Gemma 3 1B", "Small and quick for short replies", "q4_k_m", 806 * MB, 3_000),
        isDefault = true,
    ),
    available(sampleEntry("qwen2.5-1.5b-instruct-q4", ModelSlot.THINKER, "Qwen2.5 1.5B", "Stronger reasoning, a bit slower", "q4_k_m", 1_100 * MB, 4_000)),
    available(sampleEntry("llama-3.2-1b-instruct-q4", ModelSlot.THINKER, "Llama 3.2 1B", "Compact general-purpose assistant", "q4_k_m", 808 * MB, 3_000)),
    available(sampleEntry("llama-3.1-8b-instruct-q4", ModelSlot.THINKER, "Llama 3.1 8B", "Highest quality, for flagship phones", "q4_k_m", 4_900 * MB, 10_000)),
    installed(
        sampleEntry("piper-en-us-lessac-medium", ModelSlot.VOICE, "Piper Lessac", "Natural US English voice", "fp32", 63 * MB, 1_000),
        isDefault = true,
    ),
    available(sampleEntry("piper-en-gb-alan-medium", ModelSlot.VOICE, "Piper Alan", "Calm, clear British English", "fp32", 63 * MB, 1_000)),
    available(sampleEntry("piper-en-us-amy-low", ModelSlot.VOICE, "Piper Amy (low)", "Smaller and slightly robotic", "int8", 20 * MB, 500)),
    installed(
        sampleEntry("silero-vad", ModelSlot.VAD, "Silero VAD", "Accurate speech detection", "fp32", 2 * MB, 500),
        isDefault = true,
    ),
    available(sampleEntry("ten-vad", ModelSlot.VAD, "TEN VAD", "Lower latency, tiny footprint", "fp32", 500_000L, 500)),
    installed(
        sampleEntry("kws-zipformer-gigaspeech-3.3m-int8", ModelSlot.WAKE, "Zipformer KWS", "Tiny keyword spotter for the wake phrase", "int8", 18 * MB, 150),
        isDefault = true,
    ),
)

/** The starter crew as the real manifest lists it (ids and download sizes), for previews and tests. */
internal val SampleStarterStates: List<ModelState> = listOf(
    available(sampleEntry("moonshine-tiny-en", ModelSlot.LISTENER, "Moonshine tiny (English)", "Faster, lower accuracy", "int8", 124 * MB, 400)),
    available(sampleEntry("whisper-tiny-en", ModelSlot.LISTENER, "Whisper tiny (English)", "Tiny and fast. English only", "int8", 104 * MB, 400)),
    available(sampleEntry("functiongemma-270m-it-q4km", ModelSlot.THINKER, "FunctionGemma 270M", "Tiny and fast. Built for commands", "Q4_K_M", 253 * MB, 600)),
    available(sampleEntry("gemma-3-1b-it-q4km", ModelSlot.THINKER, "Gemma 3 1B", "Best quality for its size", "Q4_K_M", 806 * MB, 1_600)),
    available(sampleEntry("piper-en-us-amy-medium", ModelSlot.VOICE, "Piper Amy (US English)", "Clear and friendly", "fp32", 67 * MB, 500)),
    available(sampleEntry("silero-vad", ModelSlot.VAD, "Silero VAD", "Tiny and fast. Works in any language", "fp32", 644_000L, 200)),
    available(sampleEntry("kws-zipformer-gigaspeech-3.3m-int8", ModelSlot.WAKE, "Zipformer KWS (English)", "Tiny keyword spotter for the wake phrase", "int8", 17_627_000L, 150)),
)
