package dev.pitcrew.driving

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pitcrew.core.GenerationOptions
import dev.pitcrew.core.Reasoner
import dev.pitcrew.core.intent.Intent
import dev.pitcrew.core.intent.RouteSource
import dev.pitcrew.core.intent.RouterContext
import dev.pitcrew.core.settings.PitcrewSettings
import dev.pitcrew.driving.router.CommandMapping
import dev.pitcrew.driving.router.LoadedThinker
import dev.pitcrew.driving.router.ModelIntentRouter
import dev.pitcrew.driving.router.ThinkerHost
import dev.pitcrew.runtime.llama.FunctionGemmaPrompt
import dev.pitcrew.runtime.llama.LlamaConfig
import dev.pitcrew.runtime.llama.LlamaReasoner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * FunctionGemma 270M routing phrasings the rules do not know, at the production 3 s budget with all 15 declarations (so a prompt that is too slow shows up as FreeForm here, not only in the field). The raw model output is logged
 * (tag `PitcrewRouter`) so the numbers in the docs can be checked. Needs `functiongemma-270m-it-q4km`
 * pushed to the test app.
 */
@RunWith(AndroidJUnit4::class)
class ModelRouterInstrumentedTest {
    private lateinit var reasoner: LlamaReasoner
    private lateinit var router: ModelIntentRouter

    @Before
    fun load() = runBlocking {
        reasoner = LlamaReasoner(DeviceRig.context, LlamaConfig(contextSize = 1024))
        val millis = System.nanoTime().let {
            reasoner.load(DeviceRig.modelRoot().resolve("functiongemma-270m-it-q4km"))
            (System.nanoTime() - it) / 1_000_000
        }
        Log.i(TAG, "FunctionGemma loaded in $millis ms")
        val host = object : ThinkerHost {
            val thinker = LoadedThinker(reasoner, "functiongemma-270m-it-q4km")
            override suspend fun router() = thinker
            override suspend fun chat() = null
            override suspend fun canChat() = false
            override fun release() = Unit
        }
        router = ModelIntentRouter(host, MutableStateFlow(PitcrewSettings()), budgetMillis = ModelIntentRouter.DEFAULT_BUDGET_MILLIS, log = { Log.i(TAG, it) })
    }

    @After
    fun release() = reasoner.release()

    private fun route(phrase: String): Pair<Intent, Long> {
        val start = System.nanoTime()
        val result = runBlocking { router.route(phrase, RouterContext()) }
        val millis = (System.nanoTime() - start) / 1_000_000
        // The raw text, for the record. Same prompt, same greedy decoding, so it matches what the router saw.
        val raw = runBlocking {
            val prompt = FunctionGemmaPrompt.build(CommandMapping.declarations, listOf(dev.pitcrew.core.ChatMessage(dev.pitcrew.core.Role.SYSTEM, CommandMapping.FUNCTION_SYSTEM), dev.pitcrew.core.ChatMessage(dev.pitcrew.core.Role.USER, phrase)))
            reasoner.generate(prompt, GenerationOptions(maxTokens = 48, greedy = true, stop = FunctionGemmaPrompt.stopStrings)).toList().joinToString("")
        }
        Log.i(TAG, "ROUTE '$phrase' -> ${result.intent} (${result.source}) in $millis ms | raw: $raw | stats: ${reasoner.lastStats}")
        assertEquals(RouteSource.MODEL, result.source)
        return result.intent to millis
    }

    @Test
    fun fuzzyPausePhrasing() {
        val (intent, millis) = route("could you hush the tunes for a minute")
        assertEquals(Intent.MediaPause, intent)
        assertTrue("took $millis ms, over the production budget", millis < ModelIntentRouter.DEFAULT_BUDGET_MILLIS + 500)
    }

    @Test
    fun fuzzyMessagesPhrasing() {
        val (intent, _) = route("has anybody pinged me lately")
        assertTrue("expected read_messages, got $intent", intent is Intent.ReadMessages)
    }

    @Test
    fun fuzzyNextSongPhrasing() {
        val (intent, _) = route("I'm sick of this track, throw on something else")
        assertTrue("expected next or a search, got $intent", intent == Intent.MediaNext || intent is Intent.MediaPlayQuery)
    }

    @Test
    fun smallTalkIsNotACommand() {
        val (intent, _) = route("what is the capital of France")
        assertTrue("expected free form, got $intent", intent is Intent.FreeForm)
    }

    private companion object {
        const val TAG = "PitcrewRouter"
    }
}
