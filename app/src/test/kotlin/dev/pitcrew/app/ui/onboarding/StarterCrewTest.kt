package dev.pitcrew.app.ui.onboarding

import dev.pitcrew.app.data.SampleStarterStates
import dev.pitcrew.models.InstallState
import dev.pitcrew.models.ModelState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StarterCrewTest {
    private fun models(installs: Map<String, InstallState> = emptyMap()): List<ModelState> =
        SampleStarterStates.map { it.copy(install = installs[it.entry.id] ?: it.install) }

    private fun installed(id: String) =
        id to InstallState.Installed(SampleStarterStates.first { it.entry.id == id }.entry.totalSizeBytes)

    @Test
    fun `the recommended set is the fast listener, the small thinker, a voice, the detector and the wake word`() {
        val crew = buildStarterCrew(models(), StarterSelection())

        assertEquals(
            listOf(StarterIds.MOONSHINE, StarterIds.FUNCTION_GEMMA, StarterIds.PIPER_AMY, StarterIds.SILERO, StarterIds.WAKE_WORD),
            crew.items.map { it.id },
        )
        assertEquals(crew.items.map { it.id }, crew.toRequest)
    }

    @Test
    fun `total size is the sum of what is still to download`() {
        val crew = buildStarterCrew(models(), StarterSelection())
        // 124 + 253 + 67 + 0.644 + 17.6 MB from the sample sizes.
        assertEquals(StarterDownload.Idle("462 MB"), crew.download)
    }

    @Test
    fun `the smarter thinker adds the larger model and its size`() {
        val crew = buildStarterCrew(models(), StarterSelection(smarterThinker = true))

        assertTrue(StarterIds.GEMMA in crew.items.map { it.id })
        assertEquals(StarterDownload.Idle("1.3 GB"), crew.download)
        assertEquals(StarterIds.GEMMA, crew.smarterThinker?.id)
    }

    @Test
    fun `choosing whisper swaps the listener`() {
        val crew = buildStarterCrew(models(), StarterSelection(listenerId = StarterIds.WHISPER))

        assertTrue(StarterIds.WHISPER in crew.items.map { it.id })
        assertTrue(StarterIds.MOONSHINE !in crew.items.map { it.id })
        assertEquals(StarterIds.WHISPER, crew.listenerOptions.first().id)
    }

    @Test
    fun `installed models are not requested again and shrink the total`() {
        val crew = buildStarterCrew(models(mapOf(installed(StarterIds.FUNCTION_GEMMA))), StarterSelection())

        assertTrue(StarterIds.FUNCTION_GEMMA !in crew.toRequest)
        assertEquals(StarterDownload.Idle("209 MB"), crew.download)
    }

    @Test
    fun `progress covers the whole set and counts finished models`() {
        val total = 124_000_000L
        val crew = buildStarterCrew(
            models(
                mapOf(
                    installed(StarterIds.SILERO),
                    StarterIds.MOONSHINE to InstallState.Downloading(total / 2, total),
                    StarterIds.FUNCTION_GEMMA to InstallState.Queued,
                ),
            ),
            StarterSelection(),
        )

        val progress = crew.download as StarterDownload.InProgress
        assertEquals(1, progress.done)
        assertEquals(5, progress.total)
        assertTrue(progress.fraction > 0f && progress.fraction < 0.5f)
        assertEquals(listOf(StarterIds.PIPER_AMY, StarterIds.WAKE_WORD), crew.toRequest)
    }

    @Test
    fun `everything installed is done`() {
        val all = SampleStarterStates.map { installed(it.entry.id) }.toMap()
        assertEquals(StarterDownload.Done, buildStarterCrew(models(all), StarterSelection()).download)
    }

    @Test
    fun `a failure shows when nothing else is running, and can be retried`() {
        val crew = buildStarterCrew(models(mapOf(StarterIds.PIPER_AMY to InstallState.Failed("No network"))), StarterSelection())

        assertEquals(StarterDownload.Failed("No network", "462 MB"), crew.download)
        assertTrue(StarterIds.PIPER_AMY in crew.toRequest)
    }

    @Test
    fun `models missing from the manifest are left out`() {
        val crew = buildStarterCrew(models().filterNot { it.entry.id == StarterIds.GEMMA }, StarterSelection(smarterThinker = true))

        assertNull(crew.smarterThinker)
        assertTrue(StarterIds.GEMMA !in crew.items.map { it.id })
    }
}
