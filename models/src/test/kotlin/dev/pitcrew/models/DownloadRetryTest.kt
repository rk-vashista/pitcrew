package dev.pitcrew.models

import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlin.random.Random
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadRetryTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val content = ByteArray(400_000) { (it * 17 % 253).toByte() }
    private var server: FlakyServer? = null
    private val sleeps = mutableListOf<Long>()
    private val logs = mutableListOf<String>()

    @After
    fun tearDown() {
        server?.close()
    }

    /** A client that gives up on a quiet connection after 300 ms, standing in for the real 30 s. */
    private val client = OkHttpClient.Builder()
        .readTimeout(300, TimeUnit.MILLISECONDS)
        .connectTimeout(2, TimeUnit.SECONDS)
        .build()

    private fun fetcher(maxAttempts: Int = 5) = FileFetcher(
        client,
        RetryPolicy(maxAttempts, baseDelayMs = 100, maxDelayMs = 400, sleep = { sleeps += it }),
        log = { logs += it },
    )

    private fun serve(vararg faults: Fault, repeatLast: Boolean = false) =
        FlakyServer(content, faults.toList(), repeatLast).also { server = it }

    private fun target() = File(temp.newFolder(), "model.bin")

    private fun partOf(target: File) = File(target.path + ".part")

    private class Recorder : FetchListener {
        val progress = mutableListOf<Long>()
        val retries = mutableListOf<Int>()

        override fun onProgress(bytesOnDisk: Long) {
            progress += bytesOnDisk
        }

        override fun onVerifying() = Unit

        override fun onRetrying(attempt: Int, maxAttempts: Int, delayMs: Long, cause: IOException) {
            retries += attempt
        }
    }

    @Test
    fun `a stall mid-body is resumed and the file verifies`() {
        val server = serve(Fault.Stall(afterBytes = 150_000))
        val target = target()
        val recorder = Recorder()

        fetcher().fetch(modelFile("model.bin", server.url(), content), target, recorder)

        assertArrayEquals(content, target.readBytes())
        assertEquals(sha256(content), sha256(target.readBytes()))
        assertFalse(partOf(target).exists())
        assertEquals(2, server.requests.size)
        assertEquals(null, server.rangeHeaders()[0])
        assertTrue(server.rangeHeaders()[1]!!.startsWith("bytes=") && server.rangeHeaders()[1] != "bytes=0-")
        assertEquals(listOf(1), recorder.retries)
        // Progress never goes backwards while retrying and ends at the full size.
        assertEquals(recorder.progress.sorted(), recorder.progress)
        assertEquals(content.size.toLong(), recorder.progress.last())
    }

    @Test
    fun `repeated drops resume each time without running out of attempts`() {
        // Four drops in a row but only two attempts allowed: each drop made progress, so the count resets.
        val server = serve(Fault.Drop, Fault.Drop, Fault.Drop, Fault.Drop)
        val target = target()

        fetcher(maxAttempts = 2).fetch(modelFile("model.bin", server.url(), content), target, Recorder())

        assertArrayEquals(content, target.readBytes())
        assertEquals(5, server.requests.size)
        val offsets = server.rangeHeaders().drop(1).map { it!!.removePrefix("bytes=").removeSuffix("-").toLong() }
        assertEquals(offsets.sorted(), offsets)
        assertEquals(offsets.distinct(), offsets)
    }

    @Test
    fun `5xx and 429 are retried`() {
        val server = serve(Fault.Status(503), Fault.Status(429), Fault.Status(500))
        val target = target()

        fetcher().fetch(modelFile("model.bin", server.url(), content), target, Recorder())

        assertArrayEquals(content, target.readBytes())
        assertEquals(4, server.requests.size)
    }

    @Test
    fun `gives up after the allowed attempts without progress`() {
        val server = serve(Fault.Silent, repeatLast = true)
        val target = target()

        val error = runCatching {
            fetcher(maxAttempts = 3).fetch(modelFile("model.bin", server.url(), content), target, Recorder())
        }.exceptionOrNull() as IOException

        assertTrue(error is SocketTimeoutException)
        assertEquals(3, server.requests.size)
        assertEquals(2, sleeps.size)
        // The caller is told to retry later, and the user is told the download kept stalling.
        assertEquals(InstallOutcome.Retry, error.toOutcome(runAttemptCount = 0, hasNetwork = true))
        assertTrue("kept stalling" in error.toUserMessage(gaveUp = true))
        assertTrue("will resume automatically" in error.toUserMessage(gaveUp = false))
        assertEquals(
            InstallOutcome.Fail(error.toUserMessage(gaveUp = true)),
            error.toOutcome(runAttemptCount = MAX_INSTALL_RUNS - 1, hasNetwork = true),
        )
    }

    @Test
    fun `a stall after some progress keeps what it got and a later run finishes`() {
        val server = serve(Fault.Stall(afterBytes = 100_000), Fault.Silent, Fault.Silent)
        val target = target()
        val file = modelFile("model.bin", server.url(), content)

        val error = runCatching { fetcher(maxAttempts = 2).fetch(file, target, Recorder()) }.exceptionOrNull()

        assertTrue(error is SocketTimeoutException)
        assertTrue(partOf(target).length() in 1 until content.size.toLong())

        // The next run of the work continues from the part file.
        fetcher().fetch(file, target, Recorder())
        assertArrayEquals(content, target.readBytes())
    }

    @Test
    fun `a 404 is not retried`() {
        val server = serve(Fault.Status(404), repeatLast = true)

        val error = runCatching {
            fetcher().fetch(modelFile("model.bin", server.url(), content), target(), Recorder())
        }.exceptionOrNull() as FetchException.Http

        assertEquals(404, error.code)
        assertEquals(1, server.requests.size)
        assertTrue(sleeps.isEmpty())
        assertTrue(error.toOutcome(0, hasNetwork = true) is InstallOutcome.Fail)
    }

    @Test
    fun `a checksum mismatch is not retried and removes the partial file`() {
        val server = serve()
        val target = target()
        val wrong = modelFile("model.bin", server.url(), content).copy(sha256 = "0".repeat(64))

        val error = runCatching { fetcher().fetch(wrong, target, Recorder()) }.exceptionOrNull() as FetchException.Corrupt

        assertEquals(1, server.requests.size)
        assertFalse(target.exists())
        assertFalse(partOf(target).exists())
        assertTrue(error.toOutcome(0, hasNetwork = true) is InstallOutcome.Fail)
    }

    @Test
    fun `backoff grows, is capped and stays within its jitter bounds`() {
        val policy = RetryPolicy(maxAttempts = 9, baseDelayMs = 1_000, maxDelayMs = 8_000, random = Random(7))

        val delays = (1..8).map(policy::delayMs)

        assertTrue(delays[0] in 500..1_000)
        assertTrue(delays[1] in 1_000..2_000)
        assertTrue(delays[2] in 2_000..4_000)
        assertTrue(delays.drop(3).all { it in 4_000..8_000 })
    }

    @Test
    fun `classifies which failures are worth retrying`() {
        assertTrue(SocketTimeoutException("timeout").isTransient())
        assertTrue(SocketException("Connection reset").isTransient())
        assertTrue(java.io.EOFException().isTransient())
        assertTrue(FetchException.Truncated().isTransient())
        assertTrue(UnknownHostException("host").isTransient())
        assertTrue(ConnectException("refused").isTransient())
        assertTrue(FetchException.Http(500).isTransient())
        assertTrue(FetchException.Http(503).isTransient())
        assertTrue(FetchException.Http(408).isTransient())
        assertTrue(FetchException.Http(429).isTransient())
        assertFalse(FetchException.Http(404).isTransient())
        assertFalse(FetchException.Http(403).isTransient())
        assertFalse(FetchException.Corrupt("a").isTransient())
        assertFalse(FetchException.OutOfStorage().isTransient())
        assertFalse(IOException("write failed: ENOSPC (No space left on device)").isTransient())
        assertFalse(ArchiveException("bad").isTransient())
        assertFalse(SSLHandshakeException("bad cert").apply { initCause(CertificateException("untrusted")) }.isTransient())
        assertFalse(SSLPeerUnverifiedException("hostname mismatch").isTransient())
        // A handshake cut off by a dropping connection says nothing about the certificate.
        assertTrue(SSLHandshakeException("Connection closed by peer").isTransient())
        assertTrue(SSLException("Unexpected end of stream").isTransient())
        assertFalse(java.io.InterruptedIOException("interrupted").isTransient())
        assertFalse(IOException("something else").isTransient())
    }
}
