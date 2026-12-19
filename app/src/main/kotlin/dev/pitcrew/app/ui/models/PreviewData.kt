package dev.pitcrew.app.ui.models

import dev.pitcrew.app.ui.format.LanguageSummary

/** Fixed rows for `@Preview`s, one per visual state. */
internal object PreviewItems {
    val installedDefault = ModelItem(
        id = "whisper-tiny",
        name = "Whisper tiny",
        description = "Tiny and fast. English only.",
        size = "75 MB",
        quantization = "q5_1",
        isDefault = true,
        requiredRam = null,
        status = ModelStatus.Installed,
        details = ModelDetails("MIT", "https://example.invalid/license", LanguageSummary(listOf("English"), 0), "400 MB"),
    )

    val installed = installedDefault.copy(
        id = "whisper-base",
        name = "Whisper base",
        size = "142 MB",
        quantization = "f16",
        isDefault = false,
    )

    val available = installed.copy(
        id = "whisper-small",
        name = "Whisper small",
        description = "More accurate with accents, slower",
        size = "190 MB",
        quantization = "q5_1",
        status = ModelStatus.Available,
    )

    val ramWarning = available.copy(
        id = "llama-3.1-8b",
        name = "Llama 3.1 8B",
        description = "Highest quality, for flagship phones",
        size = "4.9 GB",
        quantization = "q4_k_m",
        requiredRam = "10 GB",
    )

    val queued = available.copy(id = "queued", name = "Qwen2.5 1.5B", status = ModelStatus.Queued)

    val downloading = available.copy(
        id = "downloading",
        name = "Gemma 3 1B",
        description = "Small and quick for short replies",
        size = "806 MB",
        status = ModelStatus.Downloading(fraction = 0.15f, percent = "15%", bytes = "120 / 806 MB"),
    )

    val verifying = available.copy(id = "verifying", name = "Piper Amy", status = ModelStatus.Verifying)

    val failed = available.copy(
        id = "failed",
        name = "Llama 3.2 1B",
        description = "Compact general-purpose assistant",
        size = "808 MB",
        status = ModelStatus.Failed("Connection lost. Check your network and try again."),
    )
}
