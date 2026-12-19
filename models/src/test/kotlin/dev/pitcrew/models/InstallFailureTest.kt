package dev.pitcrew.models

import java.io.IOException
import java.net.UnknownHostException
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
    fun `treats other io errors as a lost connection`() {
        assertTrue("network" in UnknownHostException("huggingface.co").toUserMessage())
    }
}
