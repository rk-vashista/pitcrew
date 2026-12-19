package dev.pitcrew.models

import dev.pitcrew.core.ModelSlot
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * The catalogue of downloadable models, as shipped in the repository or loaded from a custom URL.
 *
 * @property schemaVersion Version of the manifest format; bumped on incompatible changes.
 * @property models Every model the catalogue offers, across all slots.
 */
@Serializable
public data class ModelManifest(
    val schemaVersion: Int,
    val models: List<ModelEntry>,
)

/**
 * One downloadable model.
 *
 * @property id Stable unique identifier, also used as the install directory name.
 * @property slot The crew slot this model can fill.
 * @property name Display name, for example "Whisper base".
 * @property description One-line summary shown in the list.
 * @property family Model family, for example "whisper" or "gemma".
 * @property quantization Weight format, for example "q4_k_m" or "f16".
 * @property languages BCP 47 language tags the model supports.
 * @property minRamMb Total device RAM, in MB, below which the UI should warn the user.
 * @property license SPDX identifier or short name of the model license.
 * @property licenseUrl Link to the full license text, if any.
 * @property files Everything that must be downloaded for this model to work.
 */
@Serializable
public data class ModelEntry(
    val id: String,
    @Serializable(with = ModelSlotSerializer::class) val slot: ModelSlot,
    val name: String,
    val description: String,
    val family: String,
    val quantization: String,
    val languages: List<String>,
    val minRamMb: Int,
    val license: String,
    val licenseUrl: String? = null,
    val files: List<ModelFile>,
) {
    /** Total download size of all [files] in bytes. */
    public val totalSizeBytes: Long get() = files.sumOf { it.sizeBytes }
}

/**
 * A single file belonging to a [ModelEntry].
 *
 * @property path Destination path relative to the model's install directory. For an
 * [ArchiveType.TAR_BZ2] file this is where the archive itself is stored while downloading.
 * @property url Where to download the file from.
 * @property sizeBytes Exact size of the downloaded file (the archive itself, if archived).
 * @property sha256 Lowercase hex SHA-256 of the downloaded file (the archive itself, if archived).
 * @property archive How the downloaded file is unpacked after verification.
 */
@Serializable
public data class ModelFile(
    val path: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String,
    val archive: ArchiveType = ArchiveType.NONE,
)

/** How a downloaded [ModelFile] is turned into files on disk. */
@Serializable
public enum class ArchiveType {
    /** Use the file as downloaded. */
    @SerialName("none")
    NONE,

    /** Download, verify the SHA-256 of the archive, then extract it into the model directory. */
    @SerialName("tar_bz2")
    TAR_BZ2,
}

/** Serialises [ModelSlot] as its lowercase name: "listener", "thinker", "voice", "vad" or "wake". */
public object ModelSlotSerializer : KSerializer<ModelSlot> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("dev.pitcrew.core.ModelSlot", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: ModelSlot) {
        encoder.encodeString(value.name.lowercase())
    }

    override fun deserialize(decoder: Decoder): ModelSlot {
        val name = decoder.decodeString()
        return ModelSlot.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?: throw SerializationException("Unknown model slot: $name")
    }
}
