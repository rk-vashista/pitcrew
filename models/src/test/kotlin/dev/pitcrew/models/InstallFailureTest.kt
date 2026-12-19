package dev.pitcrew.models

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InstallFailureTest {
    @Test
    fun `explains each kind of failure`() {
        assertTrue("HTTP 503" in FetchException.Http(503).toUserMessage())
        assertTrue("checksum" in FetchException.Corrupt("a.bin").toUserMessage())
        assertTrue("storage" in FetchException.OutOfStorage().toUserMessage())
        assertTrue("unpacked" in ArchiveException("bad").toUserMessage())
    }

    @Test
    fun `recognises a full disk from the system error`() {
        assertTrue("storage" in IOException("write failed: ENOSPC (No space left on device)").toUserMessage())
    }

    @Test
    fun `a timeout is a stall, not a lost connection`() {
        val timeout = SocketTimeoutException("timeout")

        assertEquals("The download stalled. It will resume automatically.", timeout.toUserMessage(gaveUp = false))
        assertEquals(
            "The download kept stalling. Tap retry to continue from where it stopped.",
            timeout.toUserMessage(gaveUp = true),
        )
        assertTrue("stalling" in FetchException.Truncated().toUserMessage(gaveUp = true))
    }

    @Test
    fun `no network only when there really is none`() {
        assertTrue("No network connection" in UnknownHostException("h").toUserMessage(hasNetwork = false))
        assertTrue("No network connection" in ConnectException("c").toUserMessage(hasNetwork = false))
        assertTrue("could not be reached" in UnknownHostException("h").toUserMessage(hasNetwork = true))
    }

    @Test
    fun `tls problems are named`() {
        val untrusted = SSLHandshakeException("x").apply { initCause(CertificateException("untrusted")) }
        assertTrue("Secure connection failed" in untrusted.toUserMessage())
        assertTrue("Secure connection failed" in SSLPeerUnverifiedException("host").toUserMessage())
        // A handshake that was cut off is a flaky connection, not a certificate problem.
        assertTrue("Secure connection failed" !in SSLHandshakeException("Connection closed by peer").toUserMessage())
    }

    @Test
    fun `an unclassified error does not claim the network is down`() {
        val message = IOException("odd").toUserMessage()

        assertTrue("network" !in message)
        assertTrue("failed" in message)
    }

    @Test
    fun `transient failures are retried until the run limit, final ones never`() {
        val stall = SocketTimeoutException("timeout")

        assertEquals(InstallOutcome.Retry, stall.toOutcome(runAttemptCount = 0, hasNetwork = true))
        assertTrue(stall.toOutcome(runAttemptCount = MAX_INSTALL_RUNS - 1, hasNetwork = true) is InstallOutcome.Fail)
        assertTrue(FetchException.Corrupt("a").toOutcome(0, hasNetwork = true) is InstallOutcome.Fail)
        assertTrue(FetchException.Http(404).toOutcome(0, hasNetwork = true) is InstallOutcome.Fail)
        assertEquals(InstallOutcome.Retry, FetchException.Http(503).toOutcome(0, hasNetwork = true))
    }
}
