package dev.pitcrew.models

import java.io.File
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TarBz2ExtractorTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun archive(build: TarArchiveOutputStream.() -> Unit): File {
        val file = temp.newFile()
        TarArchiveOutputStream(BZip2CompressorOutputStream(file.outputStream())).use(build)
        return file
    }

    private fun TarArchiveOutputStream.dir(name: String) {
        putArchiveEntry(TarArchiveEntry("$name/"))
        closeArchiveEntry()
    }

    private fun TarArchiveOutputStream.file(name: String, content: String) {
        val bytes = content.toByteArray()
        putArchiveEntry(TarArchiveEntry(name, true).apply { size = bytes.size.toLong() })
        write(bytes)
        closeArchiveEntry()
    }

    private fun TarArchiveOutputStream.link(name: String, target: String, type: Byte) {
        putArchiveEntry(TarArchiveEntry(name, type).apply { linkName = target })
        closeArchiveEntry()
    }

    private fun modelDir() = temp.newFolder("model")

    @Test
    fun `drops a single top level directory`() {
        val dir = modelDir()
        val archive = archive {
            dir("voice")
            file("voice/voice.onnx", "weights")
            dir("voice/espeak-ng-data")
            file("voice/espeak-ng-data/en_dict", "dict")
        }

        TarBz2Extractor.extractInto(archive, dir)

        assertEquals("weights", File(dir, "voice.onnx").readText())
        assertEquals("dict", File(dir, "espeak-ng-data/en_dict").readText())
        assertFalse(File(dir, "voice").exists())
        assertFalse(File(dir, ".extracting").exists())
    }

    @Test
    fun `keeps a flat archive as is`() {
        val dir = modelDir()

        TarBz2Extractor.extractInto(archive { file("a.bin", "a"); file("b.bin", "b") }, dir)

        assertEquals("a", File(dir, "a.bin").readText())
        assertEquals("b", File(dir, "b.bin").readText())
    }

    @Test
    fun `rejects entries that climb out of the directory`() {
        val parent = temp.newFolder("parent")
        val dir = File(parent, "model").apply { mkdirs() }
        val archive = archive { file("ok.bin", "ok"); file("../evil.txt", "pwned") }

        assertThrows(ArchiveException::class.java) { TarBz2Extractor.extractInto(archive, dir) }

        assertFalse(File(parent, "evil.txt").exists())
        assertFalse(File(dir, "ok.bin").exists())
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `rejects absolute and nested traversal paths`() {
        val dir = modelDir()
        val outside = File(temp.root, "abs-evil.txt")

        listOf(outside.absolutePath, "a/../../evil.txt").forEach { name ->
            assertThrows(ArchiveException::class.java) {
                TarBz2Extractor.extractInto(archive { file(name, "pwned") }, dir)
            }
        }

        assertFalse(outside.exists())
        assertFalse(File(temp.root, "evil.txt").exists())
    }

    @Test
    fun `rejects symbolic and hard links`() {
        val dir = modelDir()

        listOf(TarConstants.LF_SYMLINK, TarConstants.LF_LINK).forEach { type ->
            val archive = archive { link("escape", "/etc", type) }
            assertThrows(ArchiveException::class.java) { TarBz2Extractor.extractInto(archive, dir) }
        }

        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }
}
