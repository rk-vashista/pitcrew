package dev.pitcrew.driving.router

import dev.pitcrew.models.CrewModels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The thinker choice against the ids of the trimmed crew, which is what summaries and chat depend on. */
class ThinkerChoiceTest {
    private val functionGemma = ThinkerModel(CrewModels.FUNCTION_GEMMA)
    private val gemma = ThinkerModel(CrewModels.GEMMA)

    @Test
    fun `Gemma 3 chats and summarises while FunctionGemma is the default`() {
        val choice = ThinkerChoice.select(listOf(functionGemma, gemma), defaultId = CrewModels.FUNCTION_GEMMA)
        assertEquals(functionGemma, choice.router)
        assertEquals(gemma, choice.chat)
    }

    @Test
    fun `FunctionGemma alone has no chat model`() {
        val choice = ThinkerChoice.select(listOf(functionGemma), defaultId = CrewModels.FUNCTION_GEMMA)
        assertEquals(functionGemma, choice.router)
        assertNull(choice.chat)
    }

    @Test
    fun `Gemma 3 alone routes and chats`() {
        val choice = ThinkerChoice.select(listOf(gemma), defaultId = null)
        assertEquals(gemma, choice.router)
        assertEquals(gemma, choice.chat)
    }
}
