package dev.pitcrew.app.ui.onboarding

import dev.pitcrew.app.data.SampleStarterStates
import dev.pitcrew.models.CrewModels
import dev.pitcrew.models.InstallState
import dev.pitcrew.models.ModelState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StarterCrewTest {
    private fun models(installs: Map<String, InstallState> = emptyMap()): List<ModelState> =
        SampleStarterStates.map { it.copy(install = installs[it.entry.id] ?: it.install) }

    private fun installed(id: String) =
        id to InstallState.Installed(SampleStarterStates.first { it.entry.id == id }.entry.totalSizeBytes)

    @Test
    fun `the recommended set is the default listener, the wake listener, the small thinker, a voice and the detector`() {
        val crew = buildStarterCrew(models())

        assertEquals(
            listOf(CrewModels.DEFAULT_LISTENER, CrewModels.MOONSHINE_BASE, CrewModels.FUNCTION_GEMMA, CrewModels.PIPER_AMY, CrewModels.SILERO_VAD),
            crew.items.map { it.id },
        )
        assertEquals(crew.items.map { it.id }, crew.toRequest)
    }

    @Test
    fun `the optional smarter thinker is not part of the recommended crew`() {
        assertTrue(CrewModels.GEMMA !in buildStarterCrew(models()).items.map { it.id })
    }

    @Test
    fun `total size is the sum of what is still to download`() {
        val crew = buildStarterCrew(models())

        // 482.4 + 111.3 + 253.1 + 67.2 + 0.6 MB
        assertEquals(StarterDownload.Idle("915 MB"), crew.download)
        assertEquals("915 MB", crew.totalSize)
    }

    @Test
    fun `installed models are not requested again and shrink what is left but not the total`() {
        val crew = buildStarterCrew(models(mapOf(installed(CrewModels.DEFAULT_LISTENER))))

        assertTrue(CrewModels.DEFAULT_LISTENER !in crew.toRequest)
        assertEquals(StarterDownload.Idle("432 MB"), crew.download)
        assertEquals("915 MB", crew.totalSize)
    }

    @Test
    fun `progress covers the whole set and counts finished models`() {
        val total = 482_440_461L
        val crew = buildStarterCrew(
            models(
                mapOf(
                    installed(CrewModels.SILERO_VAD),
                    CrewModels.DEFAULT_LISTENER to InstallState.Downloading(total / 2, total),
                    CrewModels.MOONSHINE_BASE to InstallState.Queued,
                ),
            ),
        )

        val progress = crew.download as StarterDownload.InProgress
        assertEquals(1, progress.done)
        assertEquals(5, progress.total)
        assertTrue(progress.fraction > 0f && progress.fraction < 0.5f)
        assertEquals(listOf(CrewModels.FUNCTION_GEMMA, CrewModels.PIPER_AMY), crew.toRequest)
    }

    @Test
    fun `everything installed is done`() {
        val all = SampleStarterStates.map { installed(it.entry.id) }.toMap()
        assertEquals(StarterDownload.Done, buildStarterCrew(models(all)).download)
    }

    @Test
    fun `a failure shows when nothing else is running, and can be retried`() {
        val crew = buildStarterCrew(models(mapOf(CrewModels.PIPER_AMY to InstallState.Failed("No network"))))

        assertEquals(StarterDownload.Failed("No network", "915 MB"), crew.download)
        assertTrue(CrewModels.PIPER_AMY in crew.toRequest)
    }

    @Test
    fun `models missing from the manifest are left out`() {
        val crew = buildStarterCrew(models().filterNot { it.entry.id == CrewModels.FUNCTION_GEMMA })

        assertTrue(CrewModels.FUNCTION_GEMMA !in crew.items.map { it.id })
        assertEquals(4, crew.items.size)
    }
}
