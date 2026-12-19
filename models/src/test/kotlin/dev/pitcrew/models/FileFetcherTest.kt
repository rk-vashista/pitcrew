package dev.pitcrew.models

import java.io.File
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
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

class FileFetcherTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val content = ByteArray(300_000) { (it * 31 % 251).toByte() }
    private val fetcher = FileFetcher(OkHttpClient())
    private var server: FileServer? = null

    @After
    fun tearDown() {
        server?.close()
    }

    private class Recorder : FetchListener {
        val progress = mutableListOf<Long>()
        var verifying = 0

        override fun onProgress(bytesOnDisk: Long) {
            progress += bytesOnDisk
        }

        override fun onVerifying() {
            verifying++
        }
    }

    private fun serve(honorRange: Boolean = true): FileServer =
        FileServer(mapOf("/model.bin" to content), honorRange).also { server = it }

    private fun target() = File(temp.newFolder(), "model.bin")

    private fun partOf(target: File) = File(target.path + ".part")

    @Test
    fun `fresh download is verified and renamed into place`() {
        val server = serve()
        val target = target()
        val recorder = Recorder()

        fetcher.fetch(modelFile("model.bin", server.url("/model.bin"), content), target, recorder)

        assertArrayEquals(content, target.readBytes())
        assertFalse(partOf(target).exists())
        assertNull(server.requests.single().getHeader("Range"))
        assertEquals("identity", server.requests.single().getHeader("Accept-Encoding"))
        assertEquals(content.size.toLong(), recorder.progress.last())
        assertEquals(recorder.progress.sorted(), recorder.progress)
    }

    @Test
    fun `resumes a partial download with a range request`() {
        val server = serve()
        val target = target()
        partOf(target).writeBytes(content.copyOf(100_000))
        val recorder = Recorder()

        fetcher.fetch(modelFile("model.bin", server.url("/model.bin"), content), target, recorder)

        assertEquals("bytes=100000-", server.requests.single().getHeader("Range"))
        assertArrayEquals(content, target.readBytes())
        assertEquals(100_000L, recorder.progress.first())
        assertTrue(recorder.verifying > 0)
    }

    @Test
    fun `restarts when the server ignores the range header`() {
        val server = serve(honorRange = false)
        val target = target()
        partOf(target).writeBytes(content.copyOf(100_000))

        fetcher.fetch(modelFile("model.bin", server.url("/model.bin"), content), target, Recorder())

        assertArrayEquals(content, target.readBytes())
    }

    @Test
    fun `restarts from scratch when the server answers 416`() {
        val mock = MockWebServer()
        mock.enqueue(MockResponse().setResponseCode(416))
        mock.enqueue(MockResponse().setBody(Buffer().write(content)))
        mock.start()
        val target = target()
        partOf(target).writeBytes(content.copyOf(100_000))

        try {
            fetcher.fetch(modelFile("model.bin", mock.url("/model.bin").toString(), content), target, Recorder())

            assertArrayEquals(content, target.readBytes())
            assertEquals("bytes=100000-", mock.takeRequest().getHeader("Range"))
            assertNull(mock.takeRequest().getHeader("Range"))
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun `completed part file is verified without a request`() {
        val server = serve()
        val target = target()
        partOf(target).writeBytes(content)

        fetcher.fetch(modelFile("model.bin", server.url("/model.bin"), content), target, Recorder())

        assertTrue(server.requests.isEmpty())
        assertArrayEquals(content, target.readBytes())
    }

    @Test
    fun `checksum mismatch fails and removes the partial file`() {
        val server = serve()
        val target = target()
        val wrong = modelFile("model.bin", server.url("/model.bin"), content).copy(sha256 = "0".repeat(64))

        assertThrows(FetchException.Corrupt::class.java) { fetcher.fetch(wrong, target, Recorder()) }

        assertFalse(target.exists())
        assertFalse(partOf(target).exists())
    }

    @Test
    fun `a resumed prefix that does not belong to the file is caught by the checksum`() {
        val server = serve()
        val target = target()
        partOf(target).writeBytes(ByteArray(100_000) { 1 })

        assertThrows(FetchException.Corrupt::class.java) {
            fetcher.fetch(modelFile("model.bin", server.url("/model.bin"), content), target, Recorder())
        }

        assertFalse(partOf(target).exists())
    }

    @Test
    fun `server sending more than expected is rejected`() {
        val server = serve()
        val target = target()
        val smaller = modelFile("model.bin", server.url("/model.bin"), content).copy(sizeBytes = 1_000)

        assertThrows(FetchException.Corrupt::class.java) { fetcher.fetch(smaller, target, Recorder()) }

        assertFalse(partOf(target).exists())
    }

    @Test
    fun `http errors are reported with their status`() {
        val server = serve()
        val missing = modelFile("model.bin", server.url("/missing"), content)

        val error = assertThrows(FetchException.Http::class.java) { fetcher.fetch(missing, target(), Recorder()) }

        assertEquals(404, error.code)
    }

    @Test
    fun `already complete target is left alone`() {
        val server = serve()
        val target = target().apply { writeBytes(content) }

        fetcher.fetch(modelFile("model.bin", server.url("/model.bin"), content), target, Recorder())

        assertTrue(server.requests.isEmpty())
    }
}
