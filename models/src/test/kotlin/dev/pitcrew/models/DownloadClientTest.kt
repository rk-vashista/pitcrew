package dev.pitcrew.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadClientTest {
    @Test
    fun `download client has download-sized timeouts and no call timeout`() {
        val client = downloadClient()

        assertEquals(15_000, client.connectTimeoutMillis)
        assertEquals(30_000, client.readTimeoutMillis)
        assertEquals(0, client.callTimeoutMillis)
        assertFalse(client.followSslRedirects)
        assertTrue(client.followRedirects)
    }
}
