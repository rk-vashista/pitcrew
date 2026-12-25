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

    private fun bundled() = ManifestParser.parse(File("src/main/assets/manifest.json").readText())

    @Test
    fun `bundled manifest is valid and covers every slot`() {
        val manifest = bundled()

        assertEquals(ModelSlot.entries.toSet(), manifest.models.map { it.slot }.toSet())
        assertEquals(6, manifest.models.size)
        val archives = manifest.models.flatMap { it.files }.filter { it.archive == ArchiveType.TAR_BZ2 }
        assertEquals(3, archives.size)
    }

    @Test
    fun `bundled manifest offers exactly the trimmed crew`() {
        val bySlot = bundled().models.groupBy({ it.slot }, { it.id })

        assertEquals(listOf(CrewModels.PARAKEET, CrewModels.MOONSHINE_BASE), bySlot[ModelSlot.LISTENER])
        assertEquals(listOf(CrewModels.GEMMA), bySlot[ModelSlot.THINKER])
        assertEquals(listOf(CrewModels.PIPER_AMY, "piper-en-us-lessac-medium"), bySlot[ModelSlot.VOICE])
        assertEquals(listOf(CrewModels.SILERO_VAD), bySlot[ModelSlot.VAD])
    }

    @Test
    fun `retired models are gone from the bundled manifest`() {
        val ids = bundled().models.map { it.id }.toSet()

        listOf(
            "whisper-tiny-en", "whisper-base-en", "moonshine-tiny-en", "kws-zipformer-gigaspeech-3.3m-int8",
            "qwen2.5-1.5b-instruct-q4km", "llama-3.2-1b-instruct-q4km", "functiongemma-270m-it-q4km",
        ).forEach { assertTrue("$it should be retired", it !in ids) }
    }

    @Test
    fun `parakeet is CC-BY, pinned file by file to one Hugging Face commit`() {
        val parakeet = bundled().models.single { it.id == CrewModels.PARAKEET }

        assertEquals(ModelSlot.LISTENER, parakeet.slot)
        assertEquals(
            listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt", "bpe.vocab"),
            parakeet.files.map { it.path },
        )
        // A branch name would let the bytes change under the pinned hashes, as the GitHub release asset did.
        val commit = Regex("/resolve/[0-9a-f]{40}/")
        assertTrue(parakeet.files.all { commit.containsMatchIn(it.url) && it.archive == ArchiveType.NONE })
        assertEquals(661_300_967L, parakeet.totalSizeBytes)
        assertTrue("the licence shown in the app must carry the attribution", "CC-BY-4.0" in parakeet.license && "NVIDIA" in parakeet.license)
    }

    @Test
    fun `moonshine base is a small MIT archive that serves as listener and wake detector`() {
        val moonshine = bundled().models.single { it.id == CrewModels.WAKE_DETECTOR }

        assertEquals(CrewModels.MOONSHINE_BASE, moonshine.id)
        assertEquals(ModelSlot.LISTENER, moonshine.slot)
        assertEquals("MIT", moonshine.license)
        assertEquals(111_266_225L, moonshine.files.single().sizeBytes)
    }

    @Test
    fun `the recommended crew exists and downloads in under a gigabyte`() {
        val byId = bundled().models.associateBy { it.id }

        val total = CrewModels.Recommended.sumOf { requireNotNull(byId[it]) { "$it is not in the manifest" }.totalSizeBytes }

        assertEquals(840_434_792L, total)
        assertTrue(total < 1_000_000_000L)
    }

    @Test
    fun `slots serialize as lowercase names`() {
        val parsed = ManifestParser.parse(manifest(slot = "vad")).models.single()

        assertEquals(ModelSlot.VAD, parsed.slot)
        assertEquals("\"vad\"", Json.encodeToString(ModelSlotSerializer, ModelSlot.VAD))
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
        assertRejected(manifest(slot = "wake")) // retired: the wake phrase is heard by a listener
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
