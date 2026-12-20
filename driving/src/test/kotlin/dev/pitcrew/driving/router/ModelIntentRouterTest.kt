package dev.pitcrew.driving.router

import dev.pitcrew.core.ChatMessage
import dev.pitcrew.core.GenerationOptions
import dev.pitcrew.core.Reasoner
import dev.pitcrew.core.intent.Intent
import dev.pitcrew.core.intent.RouteSource
import dev.pitcrew.core.intent.RouterContext
import dev.pitcrew.core.settings.PitcrewSettings
import dev.pitcrew.core.tools.IncomingCall
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelIntentRouterTest {
    private class ScriptedReasoner(val chunks: List<String>, val delayMillis: Long = 0) : Reasoner {
        var prompts = mutableListOf<String>()
        var options: GenerationOptions? = null
        val prepared = mutableListOf<String>()
        var prepareFails = false
        var prepareHangs = false
        var prepareCancelled = false
        override suspend fun load(modelDir: File) = Unit
        override fun chat(messages: List<ChatMessage>, options: GenerationOptions): Flow<String> = stream(messages.last().content, options)
        override fun generate(prompt: String, options: GenerationOptions): Flow<String> = stream(prompt, options)
        private fun stream(prompt: String, options: GenerationOptions) = flow {
            prompts += prompt
            this@ScriptedReasoner.options = options
            for (c in chunks) {
                delay(delayMillis)
                emit(c)
            }
        }
        override suspend fun prepareFixedPrefix(prefix: String) {
            if (prepareFails) error("cannot prepare")
            if (prepareHangs) {
                try {
                    awaitCancellation()
                } catch (e: CancellationException) {
                    prepareCancelled = true
                    throw e
                }
            }
            prepared += prefix
        }
        override fun release() = Unit
    }

    private class Host(val router: LoadedThinker?, val chat: LoadedThinker? = router) : ThinkerHost {
        override suspend fun router() = router
        override suspend fun chat() = chat
        override suspend fun canChat() = chat != null
        override fun release() = Unit
    }

    private val settings = MutableStateFlow(PitcrewSettings())
    private fun gemma(vararg chunks: String, delayMillis: Long = 0) =
        LoadedThinker(ScriptedReasoner(chunks.toList(), delayMillis), "functiongemma-270m-it-q4km")
    private fun chatModel(vararg chunks: String) = LoadedThinker(ScriptedReasoner(chunks.toList()), "gemma-3-1b-it-q4km")
    private val traced = mutableListOf<String>()
    private fun TestScope.router(host: ThinkerHost, budget: Long = 3_000) = ModelIntentRouter(host, settings, budget, trace = { traced += it() }, warmScope = this)

    private fun call(name: String, args: String = "") = "<start_function_call>call:$name{$args}<end_function_call>"
    private fun esc(v: String) = "<escape>$v<escape>"

    @Test
    fun functionGemmaCallsBecomeIntents() = runTest {
        val ringing = RouterContext(incomingCall = IncomingCall("+4915112345", "Rahul"))
        suspend fun route(output: String, said: String, context: RouterContext = RouterContext()) =
            router(Host(gemma(output))).route(said, context)

        assertEquals(Intent.MediaPause, route(call("pause_music"), "hush the tunes").intent)
        assertEquals(Intent.MediaNext, route(call("next_song"), "change it up").intent)
        assertEquals(Intent.MediaPrevious, route(call("previous_song"), "play that last one again").intent)
        assertEquals(Intent.MediaPlay, route(call("continue_music"), "keep it rolling").intent)
        // The older names still work, in case the model uses them.
        assertEquals(Intent.MediaPause, route(call("media_pause"), "hush the tunes").intent)
        assertEquals(Intent.MediaNext, route(call("media_next"), "change it up").intent)
        assertEquals(Intent.ReadMessages("Rahul"), route(call("read_messages", "from:${esc("Rahul")}"), "anything from Rahul").intent)
        assertEquals(Intent.ReadMessages(null), route(call("read_messages"), "what's up in my inbox").intent)
        assertEquals(Intent.Reply("I'm late", null), route(call("reply", "text:${esc("I'm late")}"), "tell her I'm late").intent)
        assertEquals(Intent.MediaPlayQuery("lofi beats"), route(call("play_music", "query:${esc("lofi beats")}"), "put on some lofi").intent)
        assertEquals(Intent.WhatTime, route(call("current_time"), "got the time").intent)
        assertEquals(Intent.Stop, route(call("stop_driving"), "I'm done driving").intent)
        assertEquals(Intent.RejectCall, route(call("reject_call"), "get rid of this call", ringing).intent)
        assertEquals(Intent.AnswerCall, route(call("answer_call"), "pick up", ringing).intent)
        assertEquals(RouteSource.MODEL, route(call("help"), "huh").source)
    }

    @Test
    fun theReplyContinuesTheCallThePromptAlreadyBegan() = runTest {
        // The prompt ends with `<start_function_call>call:`, so the model writes only the rest.
        suspend fun route(output: String, said: String) = router(Host(gemma(output))).route(said, RouterContext()).intent

        assertEquals(Intent.MediaPause, route("pause_music{}<end_function_call>", "hush"))
        assertEquals(Intent.ReadMessages("Rahul"), route("read_messages{from:${esc("Rahul")}}<end_function_call>", "anything from Rahul"))
        assertEquals(Intent.MediaPlayQuery("jazz"), route("play_music{query:${esc("jazz")}}<end_function_call>", "throw on jazz"))
        // Cut off by the stop string or by the call being closed: the name is still enough.
        assertEquals(Intent.MediaNext, route("next_song{}", "skip it"))
    }

    @Test
    fun aForcedCallNeverAnswersACallThatIsNotRingingOrEndsTheSessionOnAGuess() = runTest {
        val ringing = RouterContext(incomingCall = IncomingCall("+4915112345", "Rahul"))
        suspend fun route(output: String, said: String, context: RouterContext = RouterContext()) =
            router(Host(gemma(output))).route(said, context).intent

        // No call is ringing: the model's pick is only a guess.
        assertTrue(route(call("answer_call"), "is that my phone ringing") is Intent.FreeForm)
        assertTrue(route(call("reject_call"), "cancel that") is Intent.FreeForm)
        assertEquals(Intent.AnswerCall, route(call("answer_call"), "take it", ringing))
        // "Stop" or "please stop talking" never ends driving mode, whatever the model says; words about it do.
        for (said in listOf("stop", "please stop talking", "I'm home", "that's all for now", "I'm done")) {
            assertTrue("'$said' ended the session", route(call("stop_driving"), said) is Intent.FreeForm)
        }
        for (said in listOf("I'm done driving", "stop the driving mode", "turn off pitcrew", "end the session")) {
            assertEquals(Intent.Stop, route(call("stop_driving"), said))
        }
        // The text grammar for chat models is held to the same rules.
        val chat = router(Host(chatModel("stop_driving"))).route("please stop talking", RouterContext())
        assertTrue(chat.intent is Intent.FreeForm)
    }

    @Test
    fun nearMissesAreMappedOnlyWhereTheDriversWordsMakeItSafe() = runTest {
        suspend fun route(output: String, said: String) = router(Host(gemma(output))).route(said, RouterContext()).intent

        // `help` for something that mentions messages: the driver wants them read.
        assertEquals(Intent.ReadMessages(), route(call("help"), "has anybody pinged me lately"))
        assertEquals(Intent.ReadMessages(), route(call("help"), "any new texts for me"))
        assertEquals(Intent.Help, route(call("help"), "what can you do"))
        // The same for a function name the model made up.
        assertEquals(Intent.ReadMessages(), route(call("check_inbox"), "anything in my inbox"))
        assertTrue(route(call("check_inbox"), "what is the capital of France") is Intent.FreeForm)
        // "Throw on something else" is a skip, not a search for the words "something else".
        assertEquals(Intent.MediaNext, route(call("play_music", "query:${esc("something else")}"), "throw on something else"))
        assertEquals(Intent.MediaNext, route(call("play_music", "query:${esc("another song")}"), "play another one"))
        assertEquals(Intent.MediaPlayQuery("Something Else Matters"), route(call("play_music", "query:${esc("Something Else Matters")}"), "play Something Else Matters"))
        // Placeholders the model copies from the declarations are not arguments.
        assertEquals(Intent.ReadMessages(null), route(call("read_messages", "from:${esc("sender name")}"), "has anybody pinged me lately"))
        assertEquals(Intent.ReadMessages("Wife"), route(call("read_messages", "from:${esc("Wife")}"), "did my wife text me"))
        assertEquals(Intent.MediaPlay, route(call("play_music", "query:${esc("what to play")}"), "play something"))
        // "This track" is not a song to search for: next after a complaint, otherwise carry on.
        assertEquals(Intent.MediaNext, route(call("play_music", "query:${esc("this track")}"), "I'm sick of this track, throw on something else"))
        assertEquals(Intent.MediaPlay, route(call("play_music", "query:${esc("this song")}"), "play this song"))
        assertEquals(Intent.MediaNext, route(call("play_music", "query:${esc("awful")}"), "this song is awful"))
        assertEquals(Intent.MediaPlayQuery("awful by Sam"), route(call("play_music", "query:${esc("awful by Sam")}"), "play awful by Sam"))
        // The model's own "this is not a command" is respected.
        assertTrue(route(call("answer_question"), "has anybody pinged me") is Intent.FreeForm)
    }

    @Test
    fun theOtherRequestFunctionAndGibberishAreFreeForm() = runTest {
        for (output in listOf(call("other_request"), "I think you want music", call("launch_missiles"), "")) {
            val result = router(Host(gemma(output))).route("what is the capital of France", RouterContext())
            assertEquals(Intent.FreeForm("what is the capital of France"), result.intent)
            assertTrue(result.confidence < 0.7f)
        }
    }

    @Test
    fun theFunctionPromptListsEveryFunctionAndIsDecodedGreedilyWithStopStrings() = runTest {
        val thinker = gemma(call("help"))
        router(Host(thinker)).route("what can you do", RouterContext())
        val reasoner = thinker.reasoner as ScriptedReasoner
        val prompt = reasoner.prompts.single()
        for (name in CommandMapping.declarations.map { it.name }) assertTrue("missing $name", "declaration:$name" in prompt)
        assertTrue(reasoner.options!!.greedy)
        assertTrue(reasoner.options!!.maxTokens <= 64)
        assertEquals(listOf("<start_function_response>"), reasoner.options!!.stop)
    }

    @Test
    fun theDeclarationsAreAFixedCachedPrefixAndOnlyTheRequestFollowsIt() = runTest {
        val thinker = gemma(call("help"))
        val reasoner = thinker.reasoner as ScriptedReasoner
        val host = Host(thinker)
        router(host).route("hush the tunes", RouterContext())
        router(host).route("something quite different, with <end_of_turn> in it", RouterContext())
        val prefix = CommandMapping.functionPrefix
        assertEquals(prefix, reasoner.options!!.cachePrefix)
        for (prompt in reasoner.prompts) {
            assertTrue(prompt.startsWith(prefix))
            assertTrue("the request must follow the prefix and open the call", prompt.endsWith("<start_of_turn>model\n<start_function_call>call:"))
        }
        assertEquals(2, reasoner.prompts.size)
        // Different requests, same prefix: the part after it is short.
        assertTrue(reasoner.prompts.all { it.length - prefix.length < 120 })
        assertTrue("the first request has no request-specific text in the prefix", "hush the tunes" !in prefix)
    }

    @Test
    fun thePrefixHasInstructionExamplesAndShortDeclarations() {
        val prefix = CommandMapping.functionPrefix
        assertTrue(prefix.startsWith("<bos><start_of_turn>developer\nYou are a model that can do function calling with the following functions"))
        assertTrue("Never apologize" in prefix)
        assertTrue("<start_function_call>call:pause_music{}<end_function_call>" in prefix)
        assertTrue("call:play_music{query:<escape>Arijit Singh<escape>}" in prefix)
        assertTrue("the example names no genre that could be mistaken for a default", "jazz" !in prefix)
        assertTrue(prefix.endsWith("<end_of_turn>\n"))
        // One example per kind of request, and none of the phrasings the device tests ask about.
        for (said in listOf("hush the tunes", "has anybody pinged me lately", "sick of this track", "throw on something else")) assertTrue(said !in prefix)
        // Short: every function fits on a line of a few words.
        assertTrue(CommandMapping.declarations.all { it.description.length <= 80 })
        assertTrue("about ${prefix.length} characters", prefix.length < 3_200)
    }

    @Test
    fun theFirstRequestPreparesTheCacheOnceAndLaterOnesDoNot() = runTest {
        val thinker = gemma(call("pause_music"))
        val reasoner = thinker.reasoner as ScriptedReasoner
        val r = router(Host(thinker))
        r.route("hush", RouterContext())
        r.route("quiet please", RouterContext())
        r.route("be still", RouterContext())
        advanceUntilIdle()
        assertEquals(listOf(CommandMapping.functionPrefix), reasoner.prepared)
    }

    @Test
    fun warmUpPreparesTheCacheBeforeAnyRequest() = runTest {
        val thinker = gemma(call("pause_music"))
        val reasoner = thinker.reasoner as ScriptedReasoner
        val r = router(Host(thinker))
        r.warmUp()
        assertEquals(listOf(CommandMapping.functionPrefix), reasoner.prepared)
        assertTrue(reasoner.prompts.isEmpty())
        r.route("hush", RouterContext())
        advanceUntilIdle()
        assertEquals(1, reasoner.prepared.size)
    }

    @Test
    fun cancellingTheWarmUpStopsThePreparationToo() = runTest {
        val thinker = gemma(call("pause_music"))
        val reasoner = thinker.reasoner as ScriptedReasoner
        reasoner.prepareHangs = true
        val r = router(Host(thinker))

        val warming = launch { r.warmUp() }
        advanceUntilIdle()
        assertTrue("the preparation is under way", warming.isActive)
        warming.cancelAndJoin()
        advanceUntilIdle()

        assertTrue("it does not outlive the session that asked for it", reasoner.prepareCancelled)
        // The next request starts the preparation afresh instead of waiting on the cancelled one.
        reasoner.prepareHangs = false
        assertEquals(Intent.MediaPause, r.route("hush", RouterContext()).intent)
        advanceUntilIdle()
        assertEquals(1, reasoner.prepared.size)
    }

    @Test
    fun aNewModelAfterAReloadIsPreparedAgain() = runTest {
        val first = gemma(call("pause_music"))
        val second = gemma(call("pause_music"))
        router(Host(first)).also { it.warmUp() }
        val r = router(Host(second))
        r.warmUp()
        assertEquals(1, (first.reasoner as ScriptedReasoner).prepared.size)
        assertEquals(1, (second.reasoner as ScriptedReasoner).prepared.size)
    }

    @Test
    fun aFailedPreparationIsRetriedAndNeverBreaksRouting() = runTest {
        val thinker = gemma(call("pause_music"))
        val reasoner = thinker.reasoner as ScriptedReasoner
        reasoner.prepareFails = true
        val r = router(Host(thinker))
        assertEquals(Intent.MediaPause, r.route("hush", RouterContext()).intent)
        advanceUntilIdle()
        assertEquals(0, reasoner.prepared.size)
        reasoner.prepareFails = false
        assertEquals(Intent.MediaPause, r.route("hush", RouterContext()).intent)
        advanceUntilIdle()
        assertEquals(1, reasoner.prepared.size)
    }

    @Test
    fun warmUpDoesNothingWithoutAFunctionGemmaOrWhenTheThinkerIsOff() = runTest {
        val chat = chatModel("pause")
        router(Host(chat)).warmUp()
        assertTrue((chat.reasoner as ScriptedReasoner).prepared.isEmpty())
        val thinker = gemma(call("pause_music"))
        settings.value = PitcrewSettings(useThinker = false)
        router(Host(thinker)).warmUp()
        assertTrue((thinker.reasoner as ScriptedReasoner).prepared.isEmpty())
        settings.value = PitcrewSettings()
        router(Host(null)).warmUp()
    }

    @Test
    fun aSlowModelFallsBackToFreeFormWithinTheBudget() = runTest {
        val slow = gemma(call("media_pause"), delayMillis = 5_000)
        val result = router(Host(slow), budget = 3_000).route("hush", RouterContext())
        assertEquals(Intent.FreeForm("hush"), result.intent)
        assertEquals(3_000, testScheduler.currentTime)
    }

    @Test
    fun aRequestThatTimedOutReadsTheDeclarationsAgainForTheNextOne() = runTest {
        val slow = gemma(call("pause_music"), delayMillis = 5_000)
        val r = router(Host(slow), budget = 1_000)
        r.route("hush", RouterContext())
        advanceUntilIdle()
        // Once for the request itself, once because it was cut off and the cache may be cold.
        assertEquals(2, (slow.reasoner as ScriptedReasoner).prepared.size)
    }

    @Test
    fun noThinkerOrThinkerOffMeansFreeForm() = runTest {
        assertTrue(router(Host(null)).route("hush", RouterContext()).intent is Intent.FreeForm)
        val thinker = gemma(call("media_pause"))
        settings.value = PitcrewSettings(useThinker = false)
        assertTrue(router(Host(thinker)).route("hush", RouterContext()).intent is Intent.FreeForm)
        assertTrue((thinker.reasoner as ScriptedReasoner).prompts.isEmpty())
        settings.value = PitcrewSettings()
    }

    @Test
    fun aCrashingModelIsFreeFormNotAnException() = runTest {
        val broken = LoadedThinker(object : Reasoner {
            override suspend fun load(modelDir: File) = Unit
            override fun chat(messages: List<ChatMessage>, options: GenerationOptions): Flow<String> = flow { error("native failure") }
            override fun generate(prompt: String, options: GenerationOptions): Flow<String> = flow { error("native failure") }
            override fun release() = Unit
        }, "functiongemma-270m-it-q4km")
        assertTrue(router(Host(broken)).route("hush", RouterContext()).intent is Intent.FreeForm)
    }

    // ---- the text grammar for chat models ----

    @Test
    fun aChatModelIsAskedForOneLineAndParsedStrictly() = runTest {
        suspend fun route(output: String, said: String = "x") = router(Host(chatModel(output))).route(said, RouterContext()).intent

        assertEquals(Intent.MediaPause, route("pause"))
        assertEquals(Intent.MediaNext, route("next\n"))
        assertEquals(Intent.ReadMessages("Mum"), route("read_messages: Mum"))
        assertEquals(Intent.ReadMessages(null), route("read_messages"))
        assertEquals(Intent.Reply("see you soon"), route("reply: see you soon"))
        assertEquals(Intent.Reply("I'm late", "Rahul"), route("reply_to: Rahul | I'm late"))
        assertEquals(Intent.SendMessage("Priya", "hi"), route("send_message: Priya | hi"))
        assertEquals(Intent.MediaPlayQuery("Queen"), route("play_query: Queen"))
        assertEquals(Intent.WhatTime, route("time"))
        assertEquals(Intent.Stop, route("stop_driving", "stop the driving mode"))
        assertEquals(Intent.MediaPause, route("PAUSE"))
    }

    @Test
    fun aChatModelThatChattersIsFreeForm() = runTest {
        for (output in listOf("Sure! I will pause the music for you.", "pause the music", "reply_to: Rahul", "send_message: only a name", "play_query:", "", "other")) {
            val result = router(Host(chatModel(output))).route("hmm", RouterContext())
            assertTrue("'$output' became ${result.intent}", result.intent is Intent.FreeForm)
        }
    }

    // ---- who does what ----

    @Test
    fun functionGemmaRoutesAndAChatModelAnswersWhenBothAreInstalled() {
        val installed = listOf(ThinkerModel("functiongemma-270m-it-q4km"), ThinkerModel("gemma-3-1b-it-q4km"))
        val choice = ThinkerChoice.select(installed, defaultId = "gemma-3-1b-it-q4km")
        assertEquals("functiongemma-270m-it-q4km", choice.router?.id)
        assertEquals("gemma-3-1b-it-q4km", choice.chat?.id)
    }

    @Test
    fun aLoneChatModelDoesBoth() {
        val choice = ThinkerChoice.select(listOf(ThinkerModel("gemma-3-1b-it-q4km")), "gemma-3-1b-it-q4km")
        assertEquals(choice.router, choice.chat)
    }

    @Test
    fun aLoneFunctionGemmaRoutesButNeverChats() {
        val choice = ThinkerChoice.select(listOf(ThinkerModel("functiongemma-270m-it-q4km")), "functiongemma-270m-it-q4km")
        assertEquals("functiongemma-270m-it-q4km", choice.router?.id)
        assertEquals(null, choice.chat)
    }

    @Test
    fun nothingInstalledMeansNothing() {
        val choice = ThinkerChoice.select(emptyList(), null)
        assertEquals(null, choice.router)
        assertEquals(null, choice.chat)
    }

    @Test
    fun theRawOutputAndTheGateDecisionAreTraced() = runTest {
        val r = router(Host(gemma(call("reject_call"))))
        val result = r.route("hang on a second", RouterContext())

        assertTrue("no call rings, so the guess is dropped: ${result.intent}", result.intent is Intent.FreeForm)
        assertTrue(traced.toString(), traced.any { it.startsWith("model: raw output") && "reject_call" in it })
        assertTrue(traced.toString(), traced.any { it == "model: gate changed RejectCall -> FreeForm(text=hang on a second) (a call is not ringing)" })
    }

    @Test
    fun aGateThatKeepsTheIntentSaysSo() = runTest {
        val r = router(Host(gemma(call("next_song"))))
        r.route("move along", RouterContext())

        assertTrue(traced.toString(), traced.any { it.startsWith("model: gate kept MediaNext") })
    }

    @Test
    fun aModelThatSaysNothingUsefulIsTraced() = runTest {
        val r = router(Host(gemma("I cannot help with that")))
        r.route("hmm", RouterContext())
        assertTrue(traced.toString(), traced.any { "no function call in the output" in it })
    }

    @Test
    fun theFunctionPromptStillStartsWithTheCachedPrefixAfterTheExampleChange() {
        val prompt = CommandMapping.functionPrompt("put on some Kishore Kumar")
        assertTrue(prompt.startsWith(CommandMapping.functionPrefix))
        assertTrue(prompt.endsWith("<start_of_turn>model\n<start_function_call>call:"))
        assertTrue("the prefix does not depend on the request", "Kishore" !in CommandMapping.functionPrefix)
        assertEquals("the prefix is built once", CommandMapping.functionPrefix, CommandMapping.functionPrefix)
    }
}
