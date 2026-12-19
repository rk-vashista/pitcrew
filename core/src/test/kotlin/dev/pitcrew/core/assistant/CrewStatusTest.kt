package dev.pitcrew.core.assistant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CrewStatusTest {
    private fun loaded(name: String) = CrewMember(name, LoadState.LOADED)

    @Test
    fun `empty crew has nothing installed and is not ready`() {
        val crew = CrewStatus.Empty

        assertNull(crew.listener.name)
        assertFalse(crew.isReady)
    }

    @Test
    fun `crew is ready only when every member is loaded`() {
        val ready = CrewStatus(loaded("Moonshine tiny"), loaded("FunctionGemma 270M"), loaded("Piper Amy"))
        val loading = ready.copy(thinker = CrewMember("FunctionGemma 270M", LoadState.LOADING))
        val failed = ready.copy(voice = CrewMember("Piper Amy", LoadState.FAILED, detail = "file missing"))

        assertTrue(ready.isReady)
        assertFalse(loading.isReady)
        assertFalse(failed.isReady)
    }
}
