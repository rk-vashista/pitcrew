package dev.pitcrew.models

import dev.pitcrew.core.ModelSlot
import java.io.File
import java.io.IOException
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelInstallerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val weights = ByteArray(50_000) { it.toByte() }
    private val tokens = "tokens".toByteArray()
    private val archive = tarBz2 {
        dir("voice")
        file("voice/voice.onnx", "onnx")
        file("voice/espeak-ng-data/en_dict", "dict")
    }
    private val root by lazy { temp.newFolder("models") }
    private val store by lazy { ModelStore(root) }
    private val installer by lazy { ModelInstaller(store, FileFetcher(OkHttpClient())) }
    private var server: FileServer? = null

    @After
    fun tearDown() {
        server?.close()
    }

    private fun serve(): FileServer =
        FileServer(mapOf("/w.bin" to weights, "/t.txt" to tokens, "/voice.tar.bz2" to archive)).also { server = it }

    private fun entry(id: String, vararg files: ModelFile) = ModelEntry(
        id = id, slot = ModelSlot.LISTENER, name = id, description = "d", family = "f", quantization = "q",
        languages = listOf("en"), minRamMb = 100, license = "MIT", files = files.toList(),
    )

    @Test
    fun `installs plain files and reports progress across all of them`() {
        val server = serve()
        val entry = entry(
            "plain",
            modelFile("w.bin", server.url("/w.bin"), weights),
            modelFile("sub/t.txt", server.url("/t.txt"), tokens),
        )
        val states = mutableListOf<InstallState>()

        installer.install(entry) { states += it }

        assertArrayEquals(weights, File(store.modelDir("plain"), "w.bin").readBytes())
        assertEquals("tokens", File(store.modelDir("plain"), "sub/t.txt").readText())
        assertEquals((weights.size + tokens.size).toLong(), store.installedSizeBytes("plain"))
        val downloading = states.filterIsInstance<InstallState.Downloading>()
        assertEquals(entry.totalSizeBytes, downloading.last().downloadedBytes)
        assertTrue(downloading.all { it.totalBytes == entry.totalSizeBytes })
        assertEquals(downloading.map { it.downloadedBytes }.sorted(), downloading.map { it.downloadedBytes })
        assertFalse(InstallState.Extracting in states)
    }

    @Test
    fun `verifies then extracts archives and removes the archive file`() {
        val server = serve()
        val entry = entry("voice", modelFile("voice.tar.bz2", server.url("/voice.tar.bz2"), archive, ArchiveType.TAR_BZ2))
        val states = mutableListOf<InstallState>()

        installer.install(entry) { states += it }

        val dir = store.modelDir("voice")
        assertEquals("onnx", File(dir, "voice.onnx").readText())
        assertEquals("dict", File(dir, "espeak-ng-data/en_dict").readText())
        assertFalse(File(dir, "voice.tar.bz2").exists())
        assertTrue(InstallState.Extracting in states)
        assertTrue(store.installedSizeBytes("voice")!! > 0)
    }

    @Test
    fun `a failed file leaves the model not installed`() {
        val server = serve()
        val entry = entry(
            "broken",
            modelFile("w.bin", server.url("/w.bin"), weights),
            modelFile("gone.bin", server.url("/gone.bin"), tokens),
        )

        assertThrows(IOException::class.java) { installer.install(entry) {} }

        assertNull(store.installedSizeBytes("broken"))
    }

    @Test
    fun `reinstalling after a failure reuses the files that already completed`() {
        val server = serve()
        val good = modelFile("w.bin", server.url("/w.bin"), weights)
        val missing = modelFile("t.txt", server.url("/gone.txt"), tokens)
        assertThrows(IOException::class.java) { installer.install(entry("retry", good, missing)) {} }
        val requestsSoFar = server.requests.size

        installer.install(entry("retry", good, modelFile("t.txt", server.url("/t.txt"), tokens))) {}

        assertEquals(requestsSoFar + 1, server.requests.size)
        assertEquals(setOf("w.bin", "t.txt", ".installed"), store.modelDir("retry").list().orEmpty().toSet())
    }

    @Test
    fun `a downloaded archive that cannot be unpacked says so and is not retried`() {
        val garbage = "definitely not a bz2 archive".repeat(100).toByteArray()
        val server = FileServer(mapOf("/bad.tar.bz2" to garbage)).also { server = it }
        val entry = entry("bad", modelFile("bad.tar.bz2", server.url("/bad.tar.bz2"), garbage, ArchiveType.TAR_BZ2))

        val error = assertThrows(IOException::class.java) { installer.install(entry) {} }

        assertTrue(error is ArchiveException)
        assertEquals("The downloaded model could not be unpacked.", error.toUserMessage())
        assertTrue(error.toOutcome(runAttemptCount = 0, hasNetwork = true) is InstallOutcome.Fail)
        assertEquals(1, server.requests.size)
        assertNull(store.installedSizeBytes("bad"))
    }
}
