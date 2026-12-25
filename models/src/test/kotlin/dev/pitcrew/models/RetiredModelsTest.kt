package dev.pitcrew.models

import dev.pitcrew.core.ModelSlot
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RetiredModelsTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val sha = "a".repeat(64)
    private fun entry(id: String, slot: ModelSlot) = ModelEntry(
        id, slot, id, "d", "f", "q", listOf("en"), 100, "MIT", null,
        listOf(ModelFile("m.bin", "https://example.com/m", 1, sha)),
    )

    private val manifest = ModelManifest(
        1,
        listOf(
            entry("parakeet", ModelSlot.LISTENER),
            entry("moonshine-base", ModelSlot.LISTENER),
            entry("functiongemma", ModelSlot.THINKER),
            entry("silero", ModelSlot.VAD),
        ),
    )

    private val root by lazy { temp.newFolder("models") }
    private val store by lazy { ModelStore(root) }
    private val prefs = FakeSharedPreferences()
    private val defaults = ModelDefaults(prefs)
    private val log = ArrayList<String>()

    private fun install(id: String, bytes: Int = 10) {
        File(root, id).mkdirs()
        File(root, "$id/m.bin").writeBytes(ByteArray(bytes))
        store.markInstalled(id)
    }

    private fun run() = RetiredModels.cleanUp(root, manifest, store, defaults) { log += it }

    @Test
    fun `removes models the catalogue dropped and frees their space`() {
        install("moonshine-tiny-en", 1000)
        install("whisper-base-en", 500)
        install("silero")

        val report = run()

        assertEquals(listOf("moonshine-tiny-en", "whisper-base-en"), report.deleted)
        assertTrue(report.freedBytes >= 1500)
        assertFalse(File(root, "moonshine-tiny-en").exists())
        assertFalse(File(root, "whisper-base-en").exists())
        assertTrue("a current model is untouched", store.installedSizeBytes("silero") != null)
        assertTrue(log.any { "moonshine-tiny-en" in it })
    }

    @Test
    fun `leaves current models and their partial downloads alone`() {
        File(root, "parakeet").mkdirs()
        File(root, "parakeet/model.tar.bz2.part").writeText("half")

        val report = run()

        assertTrue(report.deleted.isEmpty())
        assertTrue(File(root, "parakeet/model.tar.bz2.part").exists())
    }

    @Test
    fun `clears a default that names a retired model so the replacement can become the default`() {
        defaults.set(ModelSlot.LISTENER, "moonshine-tiny-en")
        defaults.set(ModelSlot.THINKER, "functiongemma")
        defaults.set(ModelSlot.VAD, "silero")

        val report = run()

        assertEquals(listOf(ModelSlot.LISTENER), report.clearedDefaults)
        assertNull(defaults.get(ModelSlot.LISTENER))
        assertEquals("functiongemma", defaults.get(ModelSlot.THINKER))
        assertEquals("silero", defaults.get(ModelSlot.VAD))
        // The next listener to finish installing takes the slot, which is what the install worker does.
        defaults.setIfAbsent(ModelSlot.LISTENER, "parakeet")
        assertEquals("parakeet", defaults.get(ModelSlot.LISTENER))
    }

    @Test
    fun `promotes an installed catalogue model of the same slot when the default was retired`() {
        install("moonshine-base")
        defaults.set(ModelSlot.LISTENER, "whisper-tiny-en")

        val report = run()

        assertEquals(mapOf(ModelSlot.LISTENER to "moonshine-base"), report.promoted)
        assertEquals("moonshine-base", defaults.get(ModelSlot.LISTENER))
    }

    @Test
    fun `drops the default of the retired wake slot`() {
        prefs.edit().putString("default_wake", "kws-zipformer-gigaspeech-3.3m-int8").apply()

        val report = run()

        assertTrue("the slot no longer exists, so it is not reported", report.clearedDefaults.isEmpty())
        assertNull(prefs.getString("default_wake", null))
    }

    @Test
    fun `is harmless on a fresh install and when run twice`() {
        assertTrue(run().deleted.isEmpty())
        install("moonshine-tiny-en")
        assertEquals(1, run().deleted.size)
        assertTrue(run().deleted.isEmpty())
    }

    @Test
    fun `ignores stray files in the models directory`() {
        File(root, "stray.txt").writeText("x")

        run()

        assertTrue(File(root, "stray.txt").exists())
    }

    @Test
    fun `an upgrade removes FunctionGemma, which the shipped catalogue no longer offers`() {
        val shipped = ManifestParser.parse(File("src/main/assets/manifest.json").readText())
        install("functiongemma-270m-it-q4km", 100)
        install("gemma-3-1b-it-q4km")
        defaults.setIfAbsent(ModelSlot.THINKER, "functiongemma-270m-it-q4km")

        val report = RetiredModels.cleanUp(root, shipped, store, defaults) { log += it }

        assertEquals(listOf("functiongemma-270m-it-q4km"), report.deleted)
        assertEquals("gemma-3-1b-it-q4km", report.promoted[ModelSlot.THINKER])
    }
}
