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
 * A small hardcoded catalogue for previews and tests, in the shape of the real one: two listeners, two thinkers,
 * two voices and the voice detector, with one installed default model per slot. Sizes and descriptions are
 * illustrative except that the ids match the real manifest.
 */
internal val SampleModelStates: List<ModelState> = listOf(
    installed(
        sampleEntry("moonshine-base-en", ModelSlot.LISTENER, "Moonshine base (English)", "Fast and light. Also listens for your wake phrase", "int8", 111 * MB, 700),
        isDefault = true,
    ),
    available(sampleEntry("parakeet-tdt-0.6b-v2-int8", ModelSlot.LISTENER, "Parakeet TDT 0.6B (English)", "Most accurate. Hears accents and punctuation well", "int8", 482 * MB, 2_500)),
    installed(
        sampleEntry("functiongemma-270m-it-q4km", ModelSlot.THINKER, "FunctionGemma 270M", "Tiny and fast. Built for commands", "Q4_K_M", 253 * MB, 600),
        isDefault = true,
    ),
    available(sampleEntry("gemma-3-1b-it-q4km", ModelSlot.THINKER, "Gemma 3 1B", "A smarter thinker for open questions. Larger and slower", "Q4_K_M", 806 * MB, 1_600)),
    installed(
        sampleEntry("piper-en-us-amy-medium", ModelSlot.VOICE, "Piper Amy (US English)", "Clear and friendly", "fp32", 67 * MB, 500),
        isDefault = true,
    ),
    available(sampleEntry("piper-en-us-lessac-medium", ModelSlot.VOICE, "Piper Lessac (US English)", "Natural and steady", "fp32", 67 * MB, 500)),
    installed(
        sampleEntry("silero-vad", ModelSlot.VAD, "Silero VAD", "Tiny and fast. Works in any language", "fp32", 644_000L, 200),
        isDefault = true,
    ),
)

/** The recommended crew as the real manifest lists it, nothing installed, for previews and tests. */
internal val SampleStarterStates: List<ModelState> = listOf(
    available(sampleEntry("parakeet-tdt-0.6b-v2-int8", ModelSlot.LISTENER, "Parakeet TDT 0.6B (English)", "Most accurate. Hears accents and punctuation well", "int8", 482_440_461L, 2_500)),
    available(sampleEntry("moonshine-base-en", ModelSlot.LISTENER, "Moonshine base (English)", "Fast and light. Also listens for your wake phrase", "int8", 111_266_225L, 700)),
    available(sampleEntry("functiongemma-270m-it-q4km", ModelSlot.THINKER, "FunctionGemma 270M", "Tiny and fast. Built for commands", "Q4_K_M", 253_127_904L, 600)),
    available(sampleEntry("gemma-3-1b-it-q4km", ModelSlot.THINKER, "Gemma 3 1B", "A smarter thinker for open questions. Larger and slower", "Q4_K_M", 806_058_272L, 1_600)),
    available(sampleEntry("piper-en-us-amy-medium", ModelSlot.VOICE, "Piper Amy (US English)", "Clear and friendly", "fp32", 67_223_746L, 500)),
    available(sampleEntry("silero-vad", ModelSlot.VAD, "Silero VAD", "Tiny and fast. Works in any language", "fp32", 643_854L, 200)),
)
