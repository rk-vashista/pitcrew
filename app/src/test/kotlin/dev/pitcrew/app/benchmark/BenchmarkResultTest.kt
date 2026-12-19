package dev.pitcrew.app.benchmark

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlinx.coroutines.test.runTest

class BenchmarkResultTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun result(id: String = "m", device: String = "Google Pixel 9a", loadMs: Long = 700) = BenchmarkResult(
        modelId = id, modelName = id, slot = BenchSlot.LISTENER, device = device, timestampMillis = 1L,
        loadMs = loadMs, audioSeconds = 6.625, transcribeMs = 700.0,
    )

    @Test
    fun `listener speed is processing time over audio length`() {
        assertEquals(0.1057, result().realTimeFactor!!, 0.0001)
    }

    @Test
    fun `voice speed is synthesis time over speech length`() {
        val voice = result().copy(slot = BenchSlot.VOICE, transcribeMs = null, audioSeconds = 10.0, synthesizeMs = 800.0)
        assertEquals(0.08, voice.realTimeFactor!!, 0.0001)
        assertNull(voice.copy(synthesizeMs = null).realTimeFactor)
    }

    @Test
    fun `a voice result saved without synthesis timing still loads`() = runTest {
        val dir = folder.newFolder("bench")
        java.io.File(dir, "google-pixel-9a__piper.json").writeText(
            """{"modelId":"piper","modelName":"Piper","slot":"VOICE","device":"Google Pixel 9a","timestampMillis":1,"loadMs":1300}""",
        )

        val loaded = FileBenchmarkStore(dir, "Google Pixel 9a").loadAll().getValue("piper")

        assertNull(loaded.synthesizeMs)
        assertNull(loaded.realTimeFactor)
    }

    @Test
    fun `decode speed leaves out the first token`() {
        val thinker = result().copy(slot = BenchSlot.THINKER, promptTokens = 20, generatedTokens = 64, prefillMs = 500.0, decodeMs = 4_000.0)
        assertEquals(15.75, thinker.decodeTokensPerSecond!!, 0.001)
        assertEquals(40.0, thinker.prefillTokensPerSecond!!, 0.001)
    }

    @Test
    fun `one token cannot give a decode speed`() {
        assertNull(result().copy(generatedTokens = 1, decodeMs = 10.0).decodeTokensPerSecond)
        assertNull(result().copy(generatedTokens = 0, decodeMs = 0.0).decodeTokensPerSecond)
    }

    @Test
    fun `a listener has no token rates and a thinker has no real-time factor`() {
        assertNull(result().prefillTokensPerSecond)
        assertNull(result().copy(audioSeconds = null).realTimeFactor)
    }

    @Test
    fun `saved results come back for the same device only`() = runTest {
        val dir = folder.newFolder("bench")
        val pixel = FileBenchmarkStore(dir, "Google Pixel 9a")
        pixel.save(result("a"))
        pixel.save(result("b"))
        pixel.save(result("a", loadMs = 900))
        FileBenchmarkStore(dir, "Samsung S24").save(result("c", device = "Samsung S24"))

        val loaded = pixel.loadAll()

        assertEquals(setOf("a", "b"), loaded.keys)
        assertEquals(900, loaded.getValue("a").loadMs)
        assertEquals(setOf("c"), FileBenchmarkStore(dir, "Samsung S24").loadAll().keys)
    }

    @Test
    fun `a damaged file is skipped`() = runTest {
        val dir = folder.newFolder("bench")
        val store = FileBenchmarkStore(dir, "Google Pixel 9a")
        store.save(result("a"))
        java.io.File(dir, "google-pixel-9a__broken.json").writeText("{ not json")

        assertEquals(setOf("a"), store.loadAll().keys)
    }

    @Test
    fun `the temperature limit is forty degrees`() {
        assertTrue(isTooHot(40.1f))
        assertFalse(isTooHot(40f))
        assertFalse(isTooHot(null))
    }
}
