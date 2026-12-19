package dev.pitcrew.models

import dev.pitcrew.core.ModelSlot
import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ManifestParserTest {
    private val sha = "a".repeat(64)

    private fun manifest(
        id: String = "model-a",
        path: String = "model.bin",
        url: String = "https://example.com/model.bin",
        size: Long = 10,
        sha256: String = sha,
        files: String = """[{"path":"$path","url":"$url","sizeBytes":$size,"sha256":"$sha256"}]""",
        schemaVersion: Int = 1,
        slot: String = "thinker",
        extra: String = "",
    ) = """
        {"schemaVersion":$schemaVersion,"models":[{
          "id":"$id","slot":"$slot","name":"Model A","description":"A model","family":"f",
          "quantization":"q","languages":["en"],"minRamMb":100,"license":"MIT"$extra,
          "files":$files}]}
    """.trimIndent()

    private fun assertRejected(text: String) {
        assertThrows(ManifestException::class.java) { ManifestParser.parse(text) }
    }

    @Test
    fun `bundled manifest is valid and covers every slot`() {
        val manifest = ManifestParser.parse(File("src/main/assets/manifest.json").readText())

        assertEquals(ModelSlot.entries.toSet(), manifest.models.map { it.slot }.toSet())
        assertEquals(11, manifest.models.size)
        val archives = manifest.models.flatMap { it.files }.filter { it.archive == ArchiveType.TAR_BZ2 }
        assertEquals(3, archives.size)
    }

    @Test
    fun `bundled wake word model is an English int8 archive`() {
        val wake = ManifestParser.parse(File("src/main/assets/manifest.json").readText())
            .models.single { it.slot == ModelSlot.WAKE }

        assertEquals("kws-zipformer-gigaspeech-3.3m-int8", wake.id)
        assertEquals(listOf("en"), wake.languages)
        assertEquals("Apache-2.0", wake.license)
        assertEquals(ArchiveType.TAR_BZ2, wake.files.single().archive)
    }

    @Test
    fun `slots serialize as lowercase names`() {
        val parsed = ManifestParser.parse(manifest(slot = "wake")).models.single()

        assertEquals(ModelSlot.WAKE, parsed.slot)
        assertEquals("\"wake\"", Json.encodeToString(ModelSlotSerializer, ModelSlot.WAKE))
    }

    @Test
    fun `parses a valid entry and ignores unknown keys`() {
        val parsed = ManifestParser.parse(manifest(extra = ""","futureField":42"""))

        val entry = parsed.models.single()
        assertEquals("model-a", entry.id)
        assertEquals(ModelSlot.THINKER, entry.slot)
        assertEquals(10L, entry.totalSizeBytes)
        assertEquals(ArchiveType.NONE, entry.files.single().archive)
    }

    @Test
    fun `rejects malformed json and unknown slots`() {
        assertRejected("not json")
        assertRejected(manifest(slot = "driver"))
    }

    @Test
    fun `rejects unsupported schema version`() = assertRejected(manifest(schemaVersion = 2))

    @Test
    fun `rejects duplicate ids`() {
        val one = ManifestParser.parse(manifest()).models.single()
        val duplicated = ModelManifest(1, listOf(one, one))
        assertThrows(ManifestException::class.java) { duplicated.validate() }
    }

    @Test
    fun `rejects ids that are not safe directory names`() {
        assertRejected(manifest(id = "../evil"))
        assertRejected(manifest(id = "Upper"))
        assertRejected(manifest(id = ""))
    }

    @Test
    fun `rejects non https urls`() {
        assertRejected(manifest(url = "http://example.com/model.bin"))
        assertRejected(manifest(url = "ftp://example.com/model.bin"))
        assertRejected(manifest(url = "not a url"))
    }

    @Test
    fun `rejects malformed checksums`() {
        assertRejected(manifest(sha256 = "a".repeat(63)))
        assertRejected(manifest(sha256 = "A".repeat(64)))
        assertRejected(manifest(sha256 = "g".repeat(64)))
    }

    @Test
    fun `rejects non positive sizes`() {
        assertRejected(manifest(size = 0))
        assertRejected(manifest(size = -5))
    }

    @Test
    fun `rejects empty file lists`() = assertRejected(manifest(files = "[]"))

    @Test
    fun `rejects unsafe paths`() {
        listOf("../escape.bin", "a/../../escape.bin", "/abs.bin", "a//b.bin", ".installed", "dir/.hidden", "a\\\\b.bin", "model.bin.part")
            .forEach { assertRejected(manifest(path = it)) }
    }

    @Test
    fun `rejects duplicate paths within a model`() {
        val file = """{"path":"a.bin","url":"https://example.com/a","sizeBytes":1,"sha256":"$sha"}"""
        assertRejected(manifest(files = "[$file,$file]"))
    }

    @Test
    fun `accepts nested relative paths`() {
        assertTrue(isSafeRelativePath("espeak-ng-data/en_dict"))
    }
}
