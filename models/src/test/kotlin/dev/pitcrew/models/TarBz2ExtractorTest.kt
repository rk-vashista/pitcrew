package dev.pitcrew.models

import java.io.File
import java.io.IOException
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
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

    private fun archive(build: TarArchiveOutputStream.() -> Unit): File =
        temp.newFile().apply { writeBytes(tarBz2(build)) }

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

    @Test
    fun `corrupt archives are reported as archive errors, not io errors`() {
        val dir = modelDir()
        val good = tarBz2 { file("voice/voice.onnx", "x".repeat(20_000)) }
        val damaged = listOf(
            "not bzip2 at all".toByteArray(),
            ByteArray(0),
            good.copyOf(good.size / 2),
            good.copyOf().also { for (i in 20 until it.size - 10 step 7) it[i] = (it[i] + 1).toByte() },
        )

        damaged.forEach { bytes ->
            val archive = temp.newFile().apply { writeBytes(bytes) }

            val error = assertThrows(IOException::class.java) { TarBz2Extractor.extractInto(archive, dir) }

            assertTrue("${error.javaClass}", error is ArchiveException)
            assertTrue("unpacked" in error.toUserMessage())
        }
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }
}
