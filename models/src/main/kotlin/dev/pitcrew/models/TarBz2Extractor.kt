package dev.pitcrew.models

import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.channels.ClosedChannelException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

private const val STAGING_DIR = ".extracting"

/** Thrown when an archive is corrupt or contains entries that are not allowed. */
internal class ArchiveException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Unpacks downloaded `.tar.bz2` archives into a model directory. */
internal object TarBz2Extractor {
    /**
     * Extracts [archive] into [modelDir]. If the archive wraps everything in a single top-level
     * directory, that directory is dropped so files land directly in [modelDir], the same layout as
     * models that are downloaded file by file.
     *
     * Only regular files and directories are accepted. Entries that would be written outside the
     * extraction root (absolute names, `..`) and any kind of link are rejected, so nothing in an
     * archive can touch files outside [modelDir]. Nothing is moved into [modelDir] unless the whole
     * archive extracted cleanly.
     */
    fun extractInto(archive: File, modelDir: File) {
        val staging = File(modelDir, STAGING_DIR)
        staging.deleteRecursively()
        Files.createDirectories(staging.toPath())
        try {
            extract(archive, staging.toPath().toAbsolutePath().normalize())
            val children = staging.listFiles().orEmpty()
            val content = children.singleOrNull()?.takeIf { it.isDirectory }?.listFiles() ?: children
            for (child in content) {
                val destination = File(modelDir, child.name)
                destination.deleteRecursively()
                Files.move(child.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            }
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun extract(archive: File, root: Path) {
        try {
            unpack(archive, root)
        } catch (e: ArchiveException) {
            throw e
        } catch (e: IOException) {
            // Failing to write (full disk, permissions, interruption) is not the archive's fault.
            if (e is FileSystemException || e is InterruptedIOException || e is ClosedChannelException || e.isOutOfStorage()) throw e
            throw ArchiveException("The archive is corrupt: ${e.message}", e)
        } catch (e: RuntimeException) {
            // Corrupt bzip2 and tar data can also surface as unchecked exceptions from the decoders.
            throw ArchiveException("The archive is corrupt: ${e.message}", e)
        }
    }

    private fun unpack(archive: File, root: Path) {
        TarArchiveInputStream(BZip2CompressorInputStream(BufferedInputStream(archive.inputStream()))).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                if (entry.isSymbolicLink || entry.isLink) throw ArchiveException("Links are not allowed: ${entry.name}")
                if (!entry.isFile && !entry.isDirectory) throw ArchiveException("Unsupported entry: ${entry.name}")
                if (entry.name.startsWith("/") || entry.name.startsWith("\\")) {
                    throw ArchiveException("Absolute path in archive: ${entry.name}")
                }
                val target = root.resolve(entry.name).normalize()
                if (!target.startsWith(root)) throw ArchiveException("Path escapes the archive root: ${entry.name}")
                if (entry.isDirectory) {
                    Files.createDirectories(target)
                } else {
                    Files.createDirectories(target.parent)
                    Files.copy(tar, target)
                }
            }
        }
    }
}
