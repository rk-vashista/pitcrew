package dev.pitcrew.driving.announce

import dev.pitcrew.core.ChatMessage
import dev.pitcrew.core.GenerationOptions
import dev.pitcrew.core.Reasoner
import dev.pitcrew.core.Role
import dev.pitcrew.core.settings.PitcrewSettings
import dev.pitcrew.driving.router.LoadedThinker
import dev.pitcrew.driving.router.ThinkerHost
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThinkerSummarizerTest {
    private class ScriptedReasoner(val chunks: List<String>, val delayMillis: Long = 0, val failWith: Throwable? = null) : Reasoner {
        var calls = 0
        var lastMessages: List<ChatMessage> = emptyList()
        var lastOptions: GenerationOptions? = null

        override suspend fun load(modelDir: File) = Unit

        override fun chat(messages: List<ChatMessage>, options: GenerationOptions): Flow<String> = flow {
            calls++
            lastMessages = messages
            lastOptions = options
            failWith?.let { throw it }
            if (delayMillis > 0) delay(delayMillis)
            chunks.forEach { emit(it) }
        }

        override fun generate(prompt: String, options: GenerationOptions) = chat(emptyList(), options)

        override fun release() = Unit
    }

    private class Host(val thinker: LoadedThinker?, val chatDelayMillis: Long = 0) : ThinkerHost {
        override suspend fun router() = thinker

        private var loaded = false

        /** The first call loads the model, which takes [chatDelayMillis]; once loaded it answers at once, as the real host does. */
        override suspend fun chat(): LoadedThinker? {
            if (!loaded && chatDelayMillis > 0) delay(chatDelayMillis)
            loaded = true
            return thinker
        }

        override suspend fun canChat() = thinker != null

        override fun release() = Unit
    }

    private val gemma = "gemma-3-1b-it-q4km"

    private fun summarizer(
        scope: kotlinx.coroutines.CoroutineScope,
        reasoner: ScriptedReasoner,
        id: String = gemma,
        settings: PitcrewSettings = PitcrewSettings(),
        loadDelay: Long = 0,
    ) = ThinkerSummarizer(Host(LoadedThinker(reasoner, id), loadDelay), MutableStateFlow(settings), scope)

    @Test
    fun aChatModelSummarisesGreedilyWithAStrictPrompt() = runTest {
        val r = ScriptedReasoner(listOf("plans for ", "the weekend"))
        val summary = summarizer(backgroundScope, r).summarize("a long message about the weekend")

        assertEquals("plans for the weekend", summary)
        assertTrue(r.lastOptions!!.greedy)
        assertEquals(ThinkerSummarizer.MAX_TOKENS, r.lastOptions!!.maxTokens)
        assertEquals(Role.SYSTEM, r.lastMessages[0].role)
        assertTrue(r.lastMessages[0].content.contains("at most 12 words"))
        assertTrue(r.lastMessages[0].content.contains("No quotes, no markdown"))
        assertEquals("Message:\na long message about the weekend", r.lastMessages[1].content)
    }

    @Test
    fun functionGemmaIsNeverAskedToSummarise() = runTest {
        val r = ScriptedReasoner(listOf("anything"))
        assertNull(summarizer(backgroundScope, r, id = "functiongemma-270m-it-q8").summarize("long text"))
        assertEquals(0, r.calls)
    }

    @Test
    fun switchingTheThinkerOffMeansNoSummary() = runTest {
        val r = ScriptedReasoner(listOf("anything"))
        assertNull(summarizer(backgroundScope, r, settings = PitcrewSettings(useThinker = false)).summarize("long text"))
        assertEquals(0, r.calls)
    }

    @Test
    fun noInstalledThinkerMeansNoSummary() = runTest {
        val s = ThinkerSummarizer(Host(null), MutableStateFlow(PitcrewSettings()), backgroundScope)
        assertNull(s.summarize("long text"))
    }

    @Test
    fun aSlowGenerationIsGivenUpOnAtTheBudget() = runTest {
        val r = ScriptedReasoner(listOf("late"), delayMillis = 10_000)
        assertNull(summarizer(backgroundScope, r).summarize("long text"))
        assertEquals(SUMMARY_BUDGET_MILLIS, testScheduler.currentTime)
    }

    @Test
    fun aModelThatIsStillLoadingDoesNotHoldUpTheAnnouncementAndKeepsLoading() = runTest {
        val r = ScriptedReasoner(listOf("plans"))
        val s = summarizer(backgroundScope, r, loadDelay = 6_000)
        assertNull(s.summarize("long text"))
        assertEquals(2_000L, testScheduler.currentTime)
        assertEquals(0, r.calls)
        // The load carried on in the background, so the next long message gets its summary at once.
        delay(5_000)
        val before = testScheduler.currentTime
        assertEquals("plans", s.summarize("another long text"))
        assertEquals(before, testScheduler.currentTime)
    }

    @Test
    fun aFailingModelIsQuietlyNull() = runTest {
        val r = ScriptedReasoner(emptyList(), failWith = IllegalStateException("native crash"))
        assertNull(summarizer(backgroundScope, r).summarize("long text"))
    }
}
