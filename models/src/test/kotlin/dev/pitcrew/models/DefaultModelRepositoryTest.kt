package dev.pitcrew.models

import dev.pitcrew.core.ModelSlot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class DefaultModelRepositoryTest {
    @get:Rule
    val temp = TemporaryFolder()

    private class FakeDownloader : ModelDownloader {
        val enqueued = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        val states = mutableMapOf<String, MutableStateFlow<InstallState>>()

        override fun enqueue(entry: ModelEntry) {
            enqueued += entry.id
        }

        override fun cancel(id: String) {
            cancelled += id
        }

        override fun progress(id: String): Flow<InstallState> =
            states.getOrPut(id) { MutableStateFlow(InstallState.NotInstalled) }
    }

    private fun entry(id: String, slot: ModelSlot) = ModelEntry(
        id = id, slot = slot, name = id, description = "d", family = "f", quantization = "q",
        languages = listOf("en"), minRamMb = 100, license = "MIT",
        files = listOf(ModelFile("a.bin", "https://example.com/a", 1, "a".repeat(64))),
    )

    private val ears = entry("ears", ModelSlot.LISTENER)
    private val moreEars = entry("more-ears", ModelSlot.LISTENER)
    private val brain = entry("brain", ModelSlot.THINKER)
    private val store by lazy { ModelStore(temp.newFolder("models")) }
    private val defaults = ModelDefaults(FakeSharedPreferences())
    private val downloader = FakeDownloader()
    private var freeStorage = 1_000L

    private val repository by lazy {
        DefaultModelRepository(
            manifest = ModelManifest(1, listOf(ears, moreEars, brain)),
            store = store,
            defaults = defaults,
            downloader = downloader,
            capabilities = object : DeviceCapabilities {
                override fun current() = DeviceInfo(totalRamBytes = 8_000, freeStorageBytes = freeStorage)
            },
        )
    }

    /** Puts [id] on disk and has the downloader report it as installed. */
    private fun install(id: String) {
        store.modelDir(id).mkdirs()
        store.markInstalled(id)
        downloader.states.getOrPut(id) { MutableStateFlow(InstallState.NotInstalled) }.value = InstallState.Installed(0)
    }

    private fun states() = runBlocking { repository.models.first() }.associateBy { it.entry.id }

    @Test
    fun `lists every catalogue model with the downloader's state`() {
        downloader.states["ears"] = MutableStateFlow(InstallState.Downloading(1, 2))

        val states = states()

        assertEquals(setOf("ears", "more-ears", "brain"), states.keys)
        assertEquals(InstallState.Downloading(1, 2), states.getValue("ears").install)
        assertEquals(InstallState.NotInstalled, states.getValue("brain").install)
        assertTrue(states.values.none { it.isDefault })
    }

    @Test
    fun `download enqueues a model that is not installed`() = runBlocking {
        repository.download("ears")

        assertEquals(listOf("ears"), downloader.enqueued)
    }

    @Test
    fun `download is a no-op for an installed model`() = runBlocking {
        install("ears")

        repository.download("ears")

        assertTrue(downloader.enqueued.isEmpty())
    }

    @Test
    fun `unknown ids are rejected by every operation`() {
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.download("nope") } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.cancel("nope") } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.delete("nope") } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.setDefault("nope") } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.modelDir("nope") } }
        assertTrue(downloader.enqueued.isEmpty() && downloader.cancelled.isEmpty())
    }

    @Test
    fun `cancel is passed to the downloader`() = runBlocking {
        repository.cancel("ears")

        assertEquals(listOf("ears"), downloader.cancelled)
    }

    @Test
    fun `setDefault requires an installed model and replaces the slot's previous default`() = runBlocking {
        repository.setDefault("ears")
        assertTrue(states().values.none { it.isDefault })

        install("ears")
        install("more-ears")
        install("brain")
        repository.setDefault("ears")
        repository.setDefault("brain")
        repository.setDefault("more-ears")

        val states = states()
        assertEquals(setOf("more-ears", "brain"), states.values.filter { it.isDefault }.map { it.entry.id }.toSet())
    }

    @Test
    fun `deleting a model removes it from disk and clears its default`() = runBlocking {
        install("ears")
        repository.setDefault("ears")

        repository.delete("ears")
        downloader.states.getValue("ears").value = InstallState.NotInstalled

        assertEquals(null, store.installedSizeBytes("ears"))
        assertEquals(null, defaults.get(ModelSlot.LISTENER))
        assertFalse(states().getValue("ears").isDefault)
        assertEquals(listOf("ears"), downloader.cancelled)
    }

    @Test
    fun `delete waits for the model's lock before removing its files`() = runBlocking {
        install("ears")
        val holding = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = thread { ModelLocks.withLock("ears") { holding.countDown(); release.await() } }
        assertTrue(holding.await(5, TimeUnit.SECONDS))

        val deleting = async(Dispatchers.Default) { repository.delete("ears") }
        delay(200)
        assertTrue(deleting.isActive)
        assertTrue(store.installedSizeBytes("ears") != null)

        release.countDown()
        withTimeout(5_000) { deleting.await() }
        holder.join()
        assertEquals(null, store.installedSizeBytes("ears"))
    }

    @Test
    fun `device is read again after an install`() = runBlocking {
        val readings = withTimeout(5_000) {
            repository.device
                .onEach {
                    if (it.freeStorageBytes == 1_000L) {
                        freeStorage = 400
                        install("ears")
                    }
                }
                .take(2)
                .toList()
        }

        assertEquals(listOf(DeviceInfo(8_000, 1_000), DeviceInfo(8_000, 400)), readings)
    }

    @Test
    fun `modelDir is null until the model is fully installed`() = runBlocking {
        assertEquals(null, repository.modelDir("ears"))

        store.modelDir("ears").mkdirs()
        java.io.File(store.modelDir("ears"), "a.bin").writeText("x")
        assertEquals(null, repository.modelDir("ears"))

        store.markInstalled("ears")
        assertEquals(store.modelDir("ears"), repository.modelDir("ears"))
    }

    @Test
    fun `defaultModel returns an installed model of the slot only`() = runBlocking {
        assertEquals(null, repository.defaultModel(ModelSlot.LISTENER))

        install("ears")
        install("brain")
        assertEquals("with nothing chosen the installed model of the slot is used", ears, repository.defaultModel(ModelSlot.LISTENER))
        assertEquals(brain, repository.defaultModel(ModelSlot.THINKER))

        repository.setDefault("ears")
        assertEquals(ears, repository.defaultModel(ModelSlot.LISTENER))

        // A model whose files have gone is not reported.
        store.delete("ears")
        assertEquals(null, repository.defaultModel(ModelSlot.LISTENER))
    }

    @Test
    fun `the recommended listener beats an earlier install that was only an automatic default`() = runBlocking {
        val parakeet = entry(CrewModels.DEFAULT_LISTENER, ModelSlot.LISTENER)
        val quick = entry("quick", ModelSlot.LISTENER)
        val both = DefaultModelRepository(
            ModelManifest(1, listOf(quick, parakeet)), store, defaults, downloader,
            object : DeviceCapabilities { override fun current() = DeviceInfo(1, 1) },
        )
        // The small one finishes first and the install worker records it as the (automatic) default.
        install("quick")
        defaults.setIfAbsent(ModelSlot.LISTENER, "quick")
        assertEquals(quick, both.defaultModel(ModelSlot.LISTENER))

        install(CrewModels.DEFAULT_LISTENER)
        defaults.setIfAbsent(ModelSlot.LISTENER, CrewModels.DEFAULT_LISTENER)

        assertEquals(parakeet, both.defaultModel(ModelSlot.LISTENER))
        val flagged = both.models.first().filter { it.isDefault }.map { it.entry.id }
        assertEquals(listOf(CrewModels.DEFAULT_LISTENER), flagged)
    }

    @Test
    fun `a model the user picked stays the default when the recommended one arrives`() = runBlocking {
        val parakeet = entry(CrewModels.DEFAULT_LISTENER, ModelSlot.LISTENER)
        val quick = entry("quick", ModelSlot.LISTENER)
        val both = DefaultModelRepository(
            ModelManifest(1, listOf(quick, parakeet)), store, defaults, downloader,
            object : DeviceCapabilities { override fun current() = DeviceInfo(1, 1) },
        )
        install("quick")
        both.setDefault("quick")

        install(CrewModels.DEFAULT_LISTENER)
        defaults.setIfAbsent(ModelSlot.LISTENER, CrewModels.DEFAULT_LISTENER)

        assertEquals(quick, both.defaultModel(ModelSlot.LISTENER))
    }

    @Test
    fun `a default stored before automatic choices were tracked counts as the user's`() = runBlocking {
        install("ears")
        install("more-ears")
        defaults.set(ModelSlot.LISTENER, "more-ears") // what an older version stored: no automatic marker

        assertEquals(moreEars, repository.defaultModel(ModelSlot.LISTENER))
    }

    @Test
    fun `the phone's stored prefs - moonshine as an automatic default - still resolve to Parakeet once it is installed`() = runBlocking {
        // The real catalogue, and the exact keys found on the Pixel: default_listener=moonshine-base-en, auto_default_listener=1.
        val bundled = ManifestParser.parse(File("src/main/assets/manifest.json").readText())
        assertEquals(ModelSlot.LISTENER, bundled.models.first { it.id == CrewModels.DEFAULT_LISTENER }.slot)
        assertEquals(ModelSlot.LISTENER, bundled.models.first { it.id == CrewModels.WAKE_DETECTOR }.slot)
        val prefs = FakeSharedPreferences()
        prefs.edit().putString("default_listener", "moonshine-base-en").putString("auto_default_listener", "1").apply()
        val onTheDevice = DefaultModelRepository(
            bundled, store, ModelDefaults(prefs), downloader,
            object : DeviceCapabilities { override fun current() = DeviceInfo(1, 1) },
        )

        // Only Moonshine is installed: it is the listener.
        install("moonshine-base-en")
        assertEquals("moonshine-base-en", onTheDevice.defaultModel(ModelSlot.LISTENER)?.id)

        // Parakeet finishes later; the stale automatic record must not hold it back.
        install(CrewModels.PARAKEET)
        assertEquals(CrewModels.PARAKEET, onTheDevice.defaultModel(ModelSlot.LISTENER)?.id)
        assertEquals(listOf(CrewModels.PARAKEET), onTheDevice.models.first().filter { it.isDefault && it.entry.slot == ModelSlot.LISTENER }.map { it.entry.id })
        // The wake detector is looked up by its own id, so it stays Moonshine whatever the listener is.
        assertEquals("moonshine-base-en", onTheDevice.modelDir(CrewModels.WAKE_DETECTOR)?.name)
    }
}
