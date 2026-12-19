package dev.pitcrew.models

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val SUPPORTED_SCHEMA_VERSION = 1
internal const val PART_SUFFIX = ".part"
private val ID_PATTERN = Regex("[a-z0-9][a-z0-9._-]{0,63}")
private val SHA256_PATTERN = Regex("[0-9a-f]{64}")

/** Throws [ManifestException] unless the manifest is supported and every entry is valid and unique. */
internal fun ModelManifest.validate() {
    if (schemaVersion != SUPPORTED_SCHEMA_VERSION) {
        throw ManifestException("Unsupported manifest schema version $schemaVersion")
    }
    val duplicate = models.groupingBy { it.id }.eachCount().entries.firstOrNull { it.value > 1 }
    if (duplicate != null) throw ManifestException("Duplicate model id '${duplicate.key}'")
    models.forEach { it.validate() }
}

/**
 * Throws [ManifestException] unless this entry is safe to install: its id is usable as a directory
 * name, every URL is HTTPS, every checksum is well-formed and every path stays inside the model
 * directory.
 */
internal fun ModelEntry.validate() {
    fun fail(reason: String): Nothing = throw ManifestException("Model '$id': $reason")

    if (!ID_PATTERN.matches(id)) fail("id must match ${ID_PATTERN.pattern}")
    if (name.isBlank()) fail("name is blank")
    if (description.isBlank()) fail("description is blank")
    if (minRamMb <= 0) fail("minRamMb must be positive")
    if (files.isEmpty()) fail("no files")
    val duplicatePath = files.groupingBy { it.path }.eachCount().entries.firstOrNull { it.value > 1 }
    if (duplicatePath != null) fail("duplicate file path '${duplicatePath.key}'")

    for (file in files) {
        if (!isSafeRelativePath(file.path)) fail("unsafe file path '${file.path}'")
        if (file.url.toHttpUrlOrNull()?.isHttps != true) fail("'${file.path}' is not an https URL")
        if (file.sizeBytes <= 0) fail("'${file.path}' has a non-positive size")
        if (!SHA256_PATTERN.matches(file.sha256)) fail("'${file.path}' has a malformed sha256")
    }
}

/**
 * Whether [path] is a plain relative path with no empty, dot or hidden segments. Hidden segments are
 * rejected because the install directory reserves names such as `.installed` for its own use.
 */
internal fun isSafeRelativePath(path: String): Boolean =
    path.isNotEmpty() &&
        !path.endsWith(PART_SUFFIX) &&
        '\\' !in path &&
        ':' !in path &&
        path.split('/').none { it.isEmpty() || it.startsWith('.') }
