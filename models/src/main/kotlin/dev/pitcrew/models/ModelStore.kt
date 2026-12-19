package dev.pitcrew.models

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

private const val INSTALLED_MARKER = ".installed"

/**
 * Lays out installed models on disk: `<root>/<id>/...`.
 *
 * A model counts as installed only once its `.installed` marker exists. The marker is written last
 * and atomically, and holds the size the model occupies, so a crash at any earlier point leaves a
 * directory that is simply treated as incomplete.
 */
internal class ModelStore(private val root: File) {
    /** The directory that holds the files of the model [id]. */
    fun modelDir(id: String): File = File(root, id)

    /** Where [file] of the model [id] is stored once downloaded. */
    fun fileFor(id: String, file: ModelFile): File {
        val dir = modelDir(id).toPath().toAbsolutePath().normalize()
        val target = dir.resolve(file.path).normalize()
        if (!target.startsWith(dir) || target == dir) {
            throw IOException("Path escapes the model directory: ${file.path}")
        }
        return target.toFile()
    }

    /** Size in bytes of the installed model [id], or null if it is not (completely) installed. */
    fun installedSizeBytes(id: String): Long? =
        runCatching { marker(id).readText().trim().toLong() }.getOrNull()

    /** Records that every file of the model [id] is in place. Must be the last step of an install. */
    fun markInstalled(id: String) {
        val dir = modelDir(id)
        val size = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        val pending = File(dir, "$INSTALLED_MARKER.tmp")
        pending.writeText(size.toString())
        Files.move(pending.toPath(), marker(id).toPath(), StandardCopyOption.ATOMIC_MOVE)
    }

    /** Deletes whatever has been downloaded for the model [id] unless it is fully installed. */
    fun discardIncomplete(id: String) {
        if (installedSizeBytes(id) == null) modelDir(id).deleteRecursively()
    }

    /** Deletes the model [id], installed or not. */
    fun delete(id: String) {
        marker(id).delete()
        modelDir(id).deleteRecursively()
    }

    private fun marker(id: String) = File(modelDir(id), INSTALLED_MARKER)
}
