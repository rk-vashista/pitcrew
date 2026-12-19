package dev.pitcrew.app.ui.models

import dev.pitcrew.app.ui.onboarding.StarterDownload
import dev.pitcrew.core.ModelSlot
import dev.pitcrew.models.CrewModels
import dev.pitcrew.models.DeviceInfo
import dev.pitcrew.models.InstallState
import dev.pitcrew.models.ModelEntry
import dev.pitcrew.models.ModelFile
import dev.pitcrew.models.ModelState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelsUiMapperTest {
    private val device = DeviceInfo(totalRamBytes = 8_000_000_000, freeStorageBytes = 12_400_000_000)

    private fun model(
        id: String,
        slot: ModelSlot = ModelSlot.LISTENER,
        name: String = id,
        sizeBytes: Long = 100_000_000,
        minRamMb: Int = 1_000,
        install: InstallState = InstallState.NotInstalled,
        isDefault: Boolean = false,
    ) = ModelState(
        entry = ModelEntry(
            id = id,
            slot = slot,
            name = name,
            description = "About $name",
            family = "test",
            quantization = "q4",
            languages = listOf("en"),
            minRamMb = minRamMb,
            license = "MIT",
            files = listOf(ModelFile("$id.bin", "https://example.invalid/$id", sizeBytes, "0".repeat(64))),
        ),
        install = install,
        isDefault = isDefault,
    )

    private fun ModelsUiState.slot(slot: ModelSlot) = slots.first { it.slot == slot }

    @Test
    fun `slots follow crew order and empty slots are omitted`() {
        val state = buildModelsUiState(
            listOf(
                model("vad", ModelSlot.VAD),
                model("tts", ModelSlot.VOICE),
                model("llm", ModelSlot.THINKER),
                model("asr", ModelSlot.LISTENER),
            ),
            device,
        )
        assertEquals(
            listOf(ModelSlot.LISTENER, ModelSlot.THINKER, ModelSlot.VOICE),
            state.slots.map { it.slot },
        )
        assertEquals(ModelSlot.VAD, state.support.voiceDetector?.slot)

        val withoutVoice = buildModelsUiState(listOf(model("asr"), model("llm", ModelSlot.THINKER)), device)
        assertEquals(listOf(ModelSlot.LISTENER, ModelSlot.THINKER), withoutVoice.slots.map { it.slot })
    }

    @Test
    fun `the wake phrase row is the moonshine base listener, not a second model`() {
        val state = buildModelsUiState(
            listOf(
                model(CrewModels.MOONSHINE_BASE, install = InstallState.Installed(111_000_000), isDefault = true),
                model(CrewModels.PARAKEET),
            ),
            device,
        )

        assertEquals(CrewModels.MOONSHINE_BASE, state.support.wakePhrase?.id)
        assertEquals(ModelStatus.Installed, state.support.wakePhrase?.status)
        assertEquals("it stays a listener too", listOf(CrewModels.MOONSHINE_BASE), state.slot(ModelSlot.LISTENER).installed.map { it.id })
    }

    @Test
    fun `there is no wake phrase row when the catalogue lacks moonshine base`() {
        assertNull(buildModelsUiState(listOf(model("asr")), device).support.wakePhrase)
    }

    @Test
    fun `the recommended banner counts what is left of the recommended crew`() {
        val state = buildModelsUiState(
            listOf(model(CrewModels.PARAKEET, sizeBytes = 482_000_000), model(CrewModels.MOONSHINE_BASE, sizeBytes = 111_000_000, install = InstallState.Installed(111_000_000))),
            device,
        )

        assertEquals(StarterDownload.Idle("482 MB"), state.recommended.download)
        assertEquals(listOf(CrewModels.PARAKEET), state.recommended.toRequest)
        assertEquals("593 MB", state.recommended.totalSize)
    }

    @Test
    fun `splits installed from available and sums used storage`() {
        val slot = buildModelsUiState(
            listOf(
                model("a", install = InstallState.Installed(75_000_000), isDefault = true),
                model("b", install = InstallState.Installed(67_000_000)),
                model("c"),
                model("d", install = InstallState.Queued),
                model("e", install = InstallState.Failed("boom")),
            ),
            device,
        ).slot(ModelSlot.LISTENER)

        assertEquals(listOf("a", "b"), slot.installed.map { it.id })
        assertEquals(setOf("c", "d", "e"), slot.available.map { it.id }.toSet())
        assertEquals("142 MB", slot.usedStorage)
    }

    @Test
    fun `used storage only counts the slot's own installed models`() {
        val state = buildModelsUiState(
            listOf(
                model("asr", install = InstallState.Installed(75_000_000)),
                model("llm", ModelSlot.THINKER, install = InstallState.Installed(806_000_000)),
                model("tts", ModelSlot.VOICE, install = InstallState.Downloading(10, 20)),
            ),
            device,
        )
        assertEquals("75 MB", state.slot(ModelSlot.LISTENER).usedStorage)
        assertEquals("806 MB", state.slot(ModelSlot.THINKER).usedStorage)
        assertEquals("0 B", state.slot(ModelSlot.VOICE).usedStorage)
    }

    @Test
    fun `installed models list the default first then by name`() {
        val slot = buildModelsUiState(
            listOf(
                model("1", name = "zeta", install = InstallState.Installed(1)),
                model("2", name = "Beta", install = InstallState.Installed(1)),
                model("3", name = "omega", install = InstallState.Installed(1), isDefault = true),
                model("4", name = "alpha", install = InstallState.Installed(1)),
            ),
            device,
        ).slot(ModelSlot.LISTENER)
        assertEquals(listOf("omega", "alpha", "Beta", "zeta"), slot.installed.map { it.name })
    }

    @Test
    fun `available models list smallest first then by name`() {
        val slot = buildModelsUiState(
            listOf(
                model("big", name = "Big", sizeBytes = 900_000_000),
                model("b", name = "Bravo", sizeBytes = 100_000_000),
                model("a", name = "Alpha", sizeBytes = 100_000_000),
                model("small", name = "Small", sizeBytes = 5_000_000),
            ),
            device,
        ).slot(ModelSlot.LISTENER)
        assertEquals(listOf("Small", "Alpha", "Bravo", "Big"), slot.available.map { it.name })
    }

    @Test
    fun `formats storage, sizes and the default flag`() {
        val state = buildModelsUiState(
            listOf(
                model("a", sizeBytes = 806_000_000),
                model("b", install = InstallState.Installed(141_600_000), isDefault = true),
            ),
            device,
        )
        assertEquals("12.4 GB", state.freeStorage)
        val slot = state.slot(ModelSlot.LISTENER)
        assertEquals("806 MB", slot.available.single().size)
        assertEquals("142 MB", slot.installed.single().size)
        assertEquals("q4", slot.installed.single().quantization)
        assertTrue(slot.installed.single().isDefault)
        assertEquals(ModelStatus.Installed, slot.installed.single().status)
        assertEquals(ModelStatus.Available, slot.available.single().status)
    }

    @Test
    fun `maps every in-progress state`() {
        val slot = buildModelsUiState(
            listOf(
                model("queued", sizeBytes = 1, install = InstallState.Queued),
                model("dl", sizeBytes = 2, install = InstallState.Downloading(120_000_000, 806_000_000)),
                model("verify", sizeBytes = 3, install = InstallState.Verifying),
                model("extract", sizeBytes = 4, install = InstallState.Extracting),
                model("failed", sizeBytes = 5, install = InstallState.Failed("No space left")),
            ),
            device,
        ).slot(ModelSlot.LISTENER)
        val byId = slot.available.associateBy { it.id }

        assertEquals(ModelStatus.Queued, byId.getValue("queued").status)
        val downloading = byId.getValue("dl").status as ModelStatus.Downloading
        assertEquals("14%", downloading.percent)
        assertEquals("120 / 806 MB", downloading.bytes)
        assertEquals(0.1488f, downloading.fraction, 0.001f)
        assertEquals(ModelStatus.Verifying, byId.getValue("verify").status)
        assertEquals(ModelStatus.Extracting, byId.getValue("extract").status)
        assertEquals(ModelStatus.Failed("No space left"), byId.getValue("failed").status)
    }

    @Test
    fun `flags models that need more ram than the device has`() {
        val items = buildModelsUiState(
            listOf(
                model("fits", minRamMb = 4_000),
                model("exact", minRamMb = 8_000),
                model("too-big", minRamMb = 10_000),
                model("huge", minRamMb = 100_000),
            ),
            device,
        ).slot(ModelSlot.LISTENER).available.associateBy { it.id }

        assertNull(items.getValue("fits").requiredRam)
        assertNull(items.getValue("exact").requiredRam)
        assertEquals("10 GB", items.getValue("too-big").requiredRam)
        assertEquals("100 GB", items.getValue("huge").requiredRam)
    }

    @Test
    fun `rows carry licence, languages and the ram they need`() {
        val state = buildModelsUiState(listOf(model("m", minRamMb = 1_600)), device)
        val details = state.slot(ModelSlot.LISTENER).available.single().details

        assertEquals("MIT", details.license)
        assertNull(details.licenseUrl)
        assertEquals(dev.pitcrew.app.ui.format.LanguageSummary(listOf("English"), 0), details.languages)
        assertEquals("1.6 GB", details.ramNeed)
    }

    @Test
    fun `a slot names the default that is on duty`() {
        val state = buildModelsUiState(
            listOf(
                model("a", name = "Alpha", install = InstallState.Installed(1), isDefault = true),
                model("b", name = "Beta", install = InstallState.Installed(1)),
                model("c", ModelSlot.VOICE),
            ),
            device,
        )

        assertEquals("Alpha", state.slot(ModelSlot.LISTENER).onDuty)
        assertNull(state.slot(ModelSlot.VOICE).onDuty)
    }
}
