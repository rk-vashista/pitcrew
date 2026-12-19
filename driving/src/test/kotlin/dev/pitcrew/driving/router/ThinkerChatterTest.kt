package dev.pitcrew.driving.router

import dev.pitcrew.core.settings.PitcrewSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThinkerChatterTest {
    private class ScriptedReasoner(val chunks: List<String>) : dev.pitcrew.core.Reasoner {
        var emitted = 0
        override suspend fun load(modelDir: java.io.File) = Unit
        override fun chat(messages: List<dev.pitcrew.core.ChatMessage>, options: dev.pitcrew.core.GenerationOptions) = kotlinx.coroutines.flow.flow {
            for (c in chunks) {
                emitted++
                emit(c)
            }
        }
        override fun generate(prompt: String, options: dev.pitcrew.core.GenerationOptions) = chat(emptyList(), options)
        override fun release() = Unit
    }

    private class Host(val thinker: LoadedThinker?) : ThinkerHost {
        override suspend fun router() = thinker
        override suspend fun chat() = thinker
        override suspend fun canChat() = thinker != null
        override fun release() = Unit
    }

    private fun chatter(vararg chunks: String, settings: PitcrewSettings = PitcrewSettings()): Pair<ThinkerChatter, ScriptedReasoner> {
        val reasoner = ScriptedReasoner(chunks.toList())
        return ThinkerChatter(Host(LoadedThinker(reasoner, "gemma-3-1b-it-q4km")), MutableStateFlow(settings)) to reasoner
    }

    @Test
    fun sentencesArriveAsTheyComplete() = runTest {
        val (c, _) = chatter("Paris is", " the capital. ", "It is on the Seine.")
        assertEquals(listOf("Paris is the capital.", "It is on the Seine."), c.answer("capital of France").toList())
    }

    @Test
    fun itStopsAfterTwoSentencesAndStopsTheModel() = runTest {
        val (c, reasoner) = chatter("One. ", "Two. ", "Three. ", "Four.")
        assertEquals(listOf("One.", "Two."), c.answer("x").toList())
        assertEquals(2, reasoner.emitted)
    }

    @Test
    fun markdownAndListsAreRemoved() = runTest {
        val (c, _) = chatter("**Sure!** Here is `code`. ", "- a list item.")
        assertEquals(listOf("Sure! Here is code.", "a list item."), c.answer("x").toList())
    }

    @Test
    fun anUnfinishedSentenceIsStillSpoken() = runTest {
        val (c, _) = chatter("Take the next exit")
        assertEquals(listOf("Take the next exit"), c.answer("x").toList())
    }

    @Test
    fun decimalsDoNotSplitSentences() = runTest {
        val (c, _) = chatter("Pi is 3.14 roughly. ", "Good.")
        assertEquals(listOf("Pi is 3.14 roughly.", "Good."), c.answer("x").toList())
    }

    @Test
    fun availabilityFollowsTheSettingAndTheInstall() = runTest {
        val (on, _) = chatter("x")
        assertTrue(on.isAvailable())
        val (off, _) = chatter("x", settings = PitcrewSettings(useThinker = false))
        assertFalse(off.isAvailable())
        assertFalse(ThinkerChatter(Host(null), MutableStateFlow(PitcrewSettings())).isAvailable())
    }
}
