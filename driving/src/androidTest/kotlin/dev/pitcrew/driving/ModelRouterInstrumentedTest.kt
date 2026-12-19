package dev.pitcrew.driving

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pitcrew.core.GenerationOptions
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
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * FunctionGemma 270M routing phrasings the rules do not know, at the production budget with the production
 * prompt and its cached prefix. One model is loaded for the whole class and the tests run in name order, because
 * the point is the difference between a cold start and a warm cache:
 *
 * - `a_` reads every phrasing with no cache at all, as the router did before the prefix was cached: the whole
 *   prompt is evaluated each time. These are the cold numbers.
 * - `b_` warms the cache the way the app does at session start.
 * - `c_` onwards route through [ModelIntentRouter], timing the real call and logging the raw model output next
 *   to it (tag `PitcrewRouter`, lines starting `ROUTE`), so the numbers in the docs can be checked.
 *
 * Needs `functiongemma-270m-it-q4km` pushed to the test app (`driving/scripts/push-test-models.sh`).
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class ModelRouterInstrumentedTest {
    @Test
    fun a_coldWithoutTheCacheEvaluatesTheWholePrompt() {
        for (phrase in PHRASES) {
            val prompt = CommandMapping.functionPrompt(phrase)
            // No cachePrefix: every call starts from an empty cache, like a first request after loading.
            val start = System.nanoTime()
            val raw = runBlocking { reasoner.generate(prompt, options(cached = false)).toList().joinToString("") }
            val millis = (System.nanoTime() - start) / 1_000_000
            Log.i(TAG, "COLD '$phrase' in $millis ms | raw: ${CALL}$raw | stats: ${reasoner.lastStats}")
            assertTrue(reasoner.lastStats!!.reusedTokens == 0)
        }
    }

    @Test
    fun b_warmUpReadsThePrefixOnceAndIsThenCheap() {
        val router = newRouter()
        val start = System.nanoTime()
        runBlocking { router.warmUp() }
        val millis = (System.nanoTime() - start) / 1_000_000
        val prefill = reasoner.lastStats
        Log.i(TAG, "WARMUP read ${CommandMapping.functionPrefix.length} characters in $millis ms | stats: $prefill")
        warmedRouter = router
        // A second warm-up has nothing left to read.
        val again = System.nanoTime()
        runBlocking { router.warmUp() }
        val againMillis = (System.nanoTime() - again) / 1_000_000
        Log.i(TAG, "WARMUP again in $againMillis ms")
        assertTrue("warming twice took $againMillis ms", againMillis < 200)
    }

    @Test
    fun c_fuzzyPausePhrasing() {
        val (intent, millis) = route("could you hush the tunes for a minute")
        assertEquals(Intent.MediaPause, intent)
        assertWithinBudget(millis)
    }

    @Test
    fun d_fuzzyMessagesPhrasing() {
        val (intent, millis) = route("has anybody pinged me lately")
        assertTrue("expected read_messages, got $intent", intent is Intent.ReadMessages)
        assertWithinBudget(millis)
    }

    @Test
    fun e_fuzzyNextSongPhrasing() {
        val (intent, millis) = route("I'm sick of this track, throw on something else")
        // The 270M model sometimes searches for "something else" or for an artist instead of skipping.
        assertTrue("expected next or a search, got $intent", intent == Intent.MediaNext || intent is Intent.MediaPlayQuery)
        assertWithinBudget(millis)
    }

    @Test
    fun f_smallTalkIsNotACommand() {
        val (intent, millis) = route("what is the capital of France")
        assertTrue("expected free form, got $intent", intent is Intent.FreeForm)
        assertWithinBudget(millis)
    }

    @Test
    fun g_morePhrasingsAreLoggedForTheRecord() {
        for (phrase in listOf("kill the sound for a sec", "did my wife text me", "take it back a track", "put on Taylor Swift", "this song is awful")) {
            route(phrase)
        }
    }

    @Test
    fun h_aClearedCacheCostsOneRequestAndThenHealsItself() {
        // An uncached generation empties the cache. The next request has to read the declarations again, which
        // takes longer than the budget, so it falls back to free form, and the router reads them in the background.
        runBlocking { reasoner.generate("<bos><start_of_turn>user\nhello<end_of_turn>\n<start_of_turn>model\n", GenerationOptions(maxTokens = 4, greedy = true)).toList() }
        val router = warmedRouter!!
        val (first, firstMillis) = route("could you hush the tunes for a minute", router)
        Log.i(TAG, "after an uncached call the next route took $firstMillis ms and gave $first")
        runBlocking { router.warmUp() } // waits for the repair
        val (second, secondMillis) = route("could you hush the tunes for a minute", router)
        assertEquals(Intent.MediaPause, second)
        assertWithinBudget(secondMillis)
    }

    private fun options(cached: Boolean) = GenerationOptions(
        maxTokens = 48,
        greedy = true,
        stop = FunctionGemmaPrompt.stopStrings,
        cachePrefix = if (cached) CommandMapping.functionPrefix else null,
    )

    private fun assertWithinBudget(millis: Long) =
        assertTrue("took $millis ms, over the production budget of ${ModelIntentRouter.DEFAULT_BUDGET_MILLIS} ms", millis < ModelIntentRouter.DEFAULT_BUDGET_MILLIS)

    /** Routes through the real router, then logs what the model said for the same prompt, from the same warm cache. */
    private fun route(phrase: String, router: ModelIntentRouter = warmedRouter ?: newRouter().also { warmedRouter = it; runBlocking { it.warmUp() } }): Pair<Intent, Long> {
        val start = System.nanoTime()
        val result = runBlocking { router.route(phrase, RouterContext()) }
        val millis = (System.nanoTime() - start) / 1_000_000
        val stats = reasoner.lastStats
        val raw = runBlocking { reasoner.generate(CommandMapping.functionPrompt(phrase), options(cached = true)).toList().joinToString("") }
        Log.i(TAG, "ROUTE '$phrase' -> ${result.intent} (${result.source}) in $millis ms | raw: $CALL$raw | route stats: $stats | rerun stats: ${reasoner.lastStats}")
        assertEquals(RouteSource.MODEL, result.source)
        return result.intent to millis
    }

    private fun newRouter() = ModelIntentRouter(
        object : ThinkerHost {
            val thinker = LoadedThinker(reasoner, "functiongemma-270m-it-q4km")
            override suspend fun router() = thinker
            override suspend fun chat() = null
            override suspend fun canChat() = false
            override fun release() = Unit
        },
        MutableStateFlow(PitcrewSettings()),
        budgetMillis = ModelIntentRouter.DEFAULT_BUDGET_MILLIS,
        log = { Log.i(TAG, it) },
    )

    companion object {
        private const val TAG = "PitcrewRouter"
        private const val CALL = FunctionGemmaPrompt.CALL_PRIMER
        private val PHRASES = listOf(
            "could you hush the tunes for a minute",
            "has anybody pinged me lately",
            "I'm sick of this track, throw on something else",
            "what is the capital of France",
        )

        private lateinit var reasoner: LlamaReasoner
        private var warmedRouter: ModelIntentRouter? = null

        @BeforeClass
        @JvmStatic
        fun load() {
            reasoner = LlamaReasoner(DeviceRig.context, LlamaConfig(contextSize = 1024))
            val start = System.nanoTime()
            runBlocking { reasoner.load(DeviceRig.modelRoot().resolve("functiongemma-270m-it-q4km")) }
            Log.i(TAG, "FunctionGemma loaded in ${(System.nanoTime() - start) / 1_000_000} ms")
        }

        @AfterClass
        @JvmStatic
        fun release() {
            reasoner.release()
        }
    }
}
