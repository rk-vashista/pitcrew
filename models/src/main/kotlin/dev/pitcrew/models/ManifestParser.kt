package dev.pitcrew.models

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Thrown when a manifest or one of its entries is malformed or unsafe to install. */
internal class ManifestException(message: String, cause: Throwable? = null) :
    IllegalArgumentException(message, cause)

/** Reads and validates a [ModelManifest] from JSON. */
internal object ManifestParser {
    private val json = Json { ignoreUnknownKeys = true }

    /** Parses [text] and validates the result; throws [ManifestException] if it is not acceptable. */
    fun parse(text: String): ModelManifest {
        val manifest = try {
            json.decodeFromString<ModelManifest>(text)
        } catch (e: SerializationException) {
            throw ManifestException("Manifest is not valid: ${e.message}", e)
        } catch (e: IllegalArgumentException) {
            throw ManifestException("Manifest is not valid: ${e.message}", e)
        }
        manifest.validate()
        return manifest
    }
}
