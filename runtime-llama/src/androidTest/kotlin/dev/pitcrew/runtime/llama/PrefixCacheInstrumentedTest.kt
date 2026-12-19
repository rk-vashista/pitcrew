package dev.pitcrew.runtime.llama

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pitcrew.core.ChatMessage
import dev.pitcrew.core.GenerationOptions
import dev.pitcrew.core.Role
import dev.pitcrew.runtime.llama.LlamaTestSupport.BENCH_TAG
import dev.pitcrew.runtime.llama.LlamaTestSupport.chatText
import dev.pitcrew.runtime.llama.LlamaTestSupport.context
import dev.pitcrew.runtime.llama.LlamaTestSupport.generateText
import dev.pitcrew.runtime.llama.LlamaTestSupport.logStats
import dev.pitcrew.runtime.llama.LlamaTestSupport.modelDir
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The prompt-prefix cache on FunctionGemma 270M Q4_K_M (`functiongemma-270m-it-q4km`): a prompt that starts with
 * the same declarations every time must only evaluate what comes after them from the second call on, and give
 * the same answers as an uncached call.
 */
@RunWith(AndroidJUnit4::class)
class PrefixCacheInstrumentedTest {
    private lateinit var reasoner: LlamaReasoner

    private val tools = listOf(
        FunctionDeclaration("play_music", "Play a song, artist or genre", listOf(FunctionParameter("query", "What to play"))),
        FunctionDeclaration("pause_music", "Pause or mute the music (hush, quiet, shush)"),
        FunctionDeclaration("next_song", "Skip to the next song (skip, something else)"),
        FunctionDeclaration("read_messages", "Read new messages (texted, pinged, inbox)"),
        FunctionDeclaration("answer_question", "Anything else: questions, small talk"),
    )
    private val prefix = FunctionGemmaPrompt.buildPrefix(tools, "Always call one function that fits. Never apologize.")
    private fun prompt(request: String, prefix: String = this.prefix) = prefix + FunctionGemmaPrompt.userTurn(request, primeCall = true)
    private fun options(cache: String? = prefix) = GenerationOptions(maxTokens = 24, greedy = true, stop = FunctionGemmaPrompt.stopStrings, cachePrefix = cache)

    @Before
    fun load() {
        reasoner = LlamaReasoner(context)
        runBlocking { reasoner.load(modelDir("functiongemma-270m-it-q4km")) }
    }

    @After
    fun release() {
        reasoner.release()
    }

    private suspend fun run(request: String, cache: String? = prefix, prefixText: String = prefix): Pair<String, LlamaStats> {
        val text = reasoner.generateText(prompt(request, prefixText), options(cache))
        return text to checkNotNull(reasoner.lastStats)
    }

    @Test
    fun theSecondCallEvaluatesOnlyWhatFollowsThePrefix() = runBlocking {
        val (firstText, first) = run("hush the tunes")
        logStats("prefix cache first (cold)", first)
        assertEquals(0, first.reusedTokens)

        val (secondText, second) = run("skip this one")
        logStats("prefix cache second (warm)", second)
        Log.i(BENCH_TAG, "prefix cache: cold prefill ${"%.0f".format(first.prefillMs)} ms for ${first.evaluatedTokens} tokens, " +
            "warm prefill ${"%.0f".format(second.prefillMs)} ms for ${second.evaluatedTokens} tokens ('$firstText' / '$secondText')")
        assertTrue("reused only ${second.reusedTokens} of ${second.promptTokens}", second.reusedTokens >= second.promptTokens - 40)
        assertTrue("warm prefill ${second.prefillMs} ms was not far below cold ${first.prefillMs} ms", second.prefillMs < first.prefillMs / 4)
    }

    @Test
    fun anAnswerFromTheCacheIsTheAnswerWithoutIt() = runBlocking {
        val uncached = run("hush the tunes", cache = null).first
        run("hush the tunes") // fills the cache
        val cached = run("hush the tunes").first
        assertEquals(uncached, cached)
        assertTrue("no call in '$cached'", cached.contains("{"))
        Unit
    }

    @Test
    fun prepareFixedPrefixMakesTheFirstRequestFast() = runBlocking {
        val prepare = measureTimeMillis { reasoner.prepareFixedPrefix(prefix) }
        val prepared = checkNotNull(reasoner.lastStats)
        logStats("prepareFixedPrefix", prepared)
        Log.i(BENCH_TAG, "prepareFixedPrefix took $prepare ms for ${prepared.promptTokens} tokens")
        assertEquals(0, prepared.generatedTokens)

        val (_, first) = run("play some jazz")
        logStats("first request after prepare", first)
        assertTrue("first request reused ${first.reusedTokens} of ${first.promptTokens}", first.reusedTokens >= first.promptTokens - 40)

        // Preparing again has nothing to read, so it does not run the model at all.
        val again = measureTimeMillis { reasoner.prepareFixedPrefix(prefix) }
        Log.i(BENCH_TAG, "prepareFixedPrefix again took $again ms")
        assertTrue("took $again ms", again < 100)
    }

    @Test
    fun aDifferentPrefixInvalidatesTheCache() = runBlocking {
        run("hush the tunes")
        val other = FunctionGemmaPrompt.buildPrefix(tools.drop(1), "Always call one function that fits. Never apologize.")
        val (otherText, afterChange) = run("hush the tunes", cache = other, prefixText = other)
        logStats("different prefix", afterChange)
        // Same start, different declarations: only the shared head (the developer line) may be reused.
        assertTrue("reused ${afterChange.reusedTokens} tokens of a changed prefix", afterChange.reusedTokens < 60)
        val reference = run("hush the tunes", cache = null, prefixText = other).first
        assertEquals(reference, otherText)

        // And the original prefix has to be read again, correctly.
        val (backText, back) = run("hush the tunes")
        assertTrue(back.reusedTokens < 60)
        assertEquals(run("hush the tunes", cache = null).first, backText)
    }

    @Test
    fun aCachePrefixThatIsNotThePromptsStartIsIgnored() = runBlocking {
        val (_, stats) = run("hush", cache = "this text is not the start of the prompt")
        assertEquals(0, stats.reusedTokens)
        // It cached nothing, so the next call with the real prefix starts cold.
        assertEquals(0, run("hush").second.reusedTokens)
    }

    @Test
    fun chatStillWorksAndEmptiesTheCache() = runBlocking {
        run("hush the tunes")
        val chat = reasoner.chatText(
            listOf(ChatMessage(Role.USER, "Say hello in one short sentence.")),
            GenerationOptions(maxTokens = 24, greedy = true, cachePrefix = "ignored by chat"),
        )
        logStats("chat after a cached call", reasoner.lastStats!!)
        assertTrue(chat.isNotBlank())
        // The chat prompt happens to begin with the same <bos><start_of_turn> as the cached prefix: that much may be reused.
        assertTrue("chat reused ${reasoner.lastStats!!.reusedTokens} tokens", reasoner.lastStats!!.reusedTokens <= 4)
        // The cache was emptied by the chat, so the prefix is read again and the answer is unchanged.
        val (text, again) = run("hush the tunes")
        assertEquals(0, again.reusedTokens)
        assertEquals(run("hush the tunes", cache = null).first, text)
    }

    @Test
    fun cancellingKeepsThePrefixAndTheNextCallIsCorrect() = runBlocking {
        run("hush the tunes")
        val long = GenerationOptions(maxTokens = 200, greedy = true, cachePrefix = prefix)
        var chunks = 0
        val job = launch(Dispatchers.Default) {
            reasoner.generate(prompt("list every function you know about"), long).collect {
                if (++chunks == 2) throw kotlinx.coroutines.CancellationException("enough")
            }
        }
        job.join()
        assertEquals(FinishReason.CANCELLED, reasoner.lastStats!!.finishReason)
        val (text, after) = run("hush the tunes")
        logStats("after a cancelled call", after)
        assertTrue("reused ${after.reusedTokens} of ${after.promptTokens}", after.reusedTokens >= after.promptTokens - 40)
        assertEquals(run("hush the tunes", cache = null).first, text)
    }

    @Test
    fun reloadingTheModelForgetsTheCache() = runBlocking {
        run("hush the tunes")
        reasoner.load(modelDir("functiongemma-270m-it-q4km"))
        assertEquals(0, run("hush the tunes").second.reusedTokens)
    }
}
