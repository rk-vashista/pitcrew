package dev.pitcrew.driving.router

import dev.pitcrew.core.ChatMessage
import dev.pitcrew.core.GenerationOptions
import dev.pitcrew.core.Reasoner
import dev.pitcrew.core.Role
import dev.pitcrew.core.intent.Intent
import dev.pitcrew.core.intent.IntentRouter
import dev.pitcrew.core.intent.RouteResult
import dev.pitcrew.core.intent.RouteSource
import dev.pitcrew.core.intent.RouterContext
import dev.pitcrew.core.settings.PitcrewSettings
import dev.pitcrew.runtime.llama.FunctionGemmaPrompt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Understands what the rules could not, with the thinker. FunctionGemma gets the function declarations
 * and is decoded greedily until it has closed one call; any other model is asked for one line of a tiny
 * grammar. If the model is slow, absent, switched off or confused, the answer is [Intent.FreeForm], so
 * the session can still say something useful.
 *
 * @param budgetMillis how long the model may take once its declarations are cached, see [warmUp]. On a
 *   Pixel 9a a cached request takes 0.35 to 0.65 s (a cold one, reading the declarations too, takes about 4 s).
 * @param warmScope where the cache is prepared, so that a request that gives up does not abandon it.
 * @param log receives timings only, never the utterance.
 * @param trace receives the debug trace of a request: the raw output of the model and what the gate made of it. It holds what the
 *   user said, so it is only ever wired to [dev.pitcrew.core.log.PitcrewLog.user], which writes nothing in a release build.
 */
internal class ModelIntentRouter(
    private val host: ThinkerHost,
    private val settings: StateFlow<PitcrewSettings>,
    private val budgetMillis: Long = DEFAULT_BUDGET_MILLIS,
    private val log: (String) -> Unit = {},
    private val trace: (() -> String) -> Unit = {},
    private val warmScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : IntentRouter {
    // The model whose cache is being or has been prepared, and that work. One thinker routes at a time.
    // Guarded by itself.
    private var preparedFor: Reasoner? = null
    private var preparing: Job? = null

    override suspend fun route(utterance: String, context: RouterContext): RouteResult {
        val unknown = RouteResult(Intent.FreeForm(utterance.trim()), 0f, RouteSource.MODEL)
        if (!settings.value.useThinker) return unknown
        return try {
            val intent = withTimeoutOrNull(budgetMillis) {
                val thinker = host.router() ?: return@withTimeoutOrNull null
                val intent = if (thinker.isFunctionGemma) viaFunctions(thinker, utterance) else viaGrammar(thinker, utterance)
                val gated = CommandMapping.gate(intent, utterance.trim(), context)
                trace { "model: gate ${if (gated == intent) "kept" else "changed"} $intent${if (gated == intent) "" else " -> $gated"} (a call is ${if (context.incomingCall != null) "ringing" else "not ringing"})" }
                gated
            }
            if (intent == null) {
                log("model routing gave nothing within ${budgetMillis} ms")
                trace { "model: no answer within $budgetMillis ms, so FreeForm" }
                // If the cache was cold or has been emptied, this request was cut off while reading the
                // declarations. Read them again now, in the background, so the next request is fast.
                repairCache()
                unknown
            } else {
                RouteResult(intent, if (intent is Intent.FreeForm) 0.3f else MODEL_CONFIDENCE, RouteSource.MODEL)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("model routing failed: ${e::class.simpleName}")
            unknown
        }
    }

    private suspend fun viaFunctions(thinker: LoadedThinker, utterance: String): Intent {
        routing = thinker
        ensurePrepared(thinker)
        val prompt = CommandMapping.functionPrompt(utterance)
        val out = StringBuilder()
        // Greedy, and stopped as soon as the first call is closed; the model would otherwise invent a response.
        val options = GenerationOptions(
            maxTokens = 48, greedy = true, stop = FunctionGemmaPrompt.stopStrings, cachePrefix = CommandMapping.functionPrefix,
        )
        thinker.reasoner.generate(prompt, options).collectUntil(out) { "<end_function_call>" in it }
        // The prompt already ends with the start of a call, so the output is the rest of it.
        val text = out.toString().let { if (it.startsWith(FunctionGemmaPrompt.CALL_PRIMER)) it else FunctionGemmaPrompt.CALL_PRIMER + it }
        trace { "model: raw output \"$text\"" }
        val call = FunctionGemmaPrompt.parseCalls(text).firstOrNull()
        if (call == null) {
            trace { "model: no function call in the output, so FreeForm" }
            return Intent.FreeForm(utterance.trim())
        }
        return CommandMapping.fromCall(call, utterance.trim()).also { trace { "model: ${call.name} ${call.arguments} -> $it" } }
    }

    /**
     * Reads the declarations into the model's cache once per loaded model, in the background, so that
     * requests only evaluate their own words. A request that arrives meanwhile queues behind it in the
     * model and then benefits; one that runs out of budget leaves the work to finish for the next.
     */
    private fun ensurePrepared(thinker: LoadedThinker): Job = synchronized(this) {
        val reasoner = thinker.reasoner
        preparing?.takeIf { preparedFor === reasoner }?.let { return it }
        val job = warmScope.launch {
            try {
                reasoner.prepareFixedPrefix(CommandMapping.functionPrefix)
            } catch (e: CancellationException) {
                forgetPreparation(reasoner)
                throw e
            } catch (e: Exception) {
                // Not prepared after all: the next request tries again.
                forgetPreparation(reasoner)
                log("preparing the model failed: ${e::class.simpleName}")
            }
        }
        preparedFor = reasoner
        preparing = job
        job
    }

    /** The model the last function request went to, for [repairCache]. */
    @Volatile
    private var routing: LoadedThinker? = null

    private fun repairCache() {
        val thinker = routing?.takeIf { it.isFunctionGemma } ?: return
        forgetPreparation(thinker.reasoner)
        // Does nothing but a quick check when the cache turns out to be warm already.
        ensurePrepared(thinker)
    }

    private fun forgetPreparation(reasoner: Reasoner) = synchronized(this) {
        if (preparedFor === reasoner) {
            preparedFor = null
            preparing = null
        }
    }

    /**
     * Loads the router's model and reads its fixed prompt part into the cache, ahead of the first
     * request, which then needs neither. Call it once the session is up, off the main thread. It does
     * nothing if the thinker is off, absent, or not FunctionGemma. Never throws.
     */
    suspend fun warmUp() {
        if (!settings.value.useThinker) return
        try {
            val thinker = host.router()?.takeIf { it.isFunctionGemma } ?: return
            val prep = ensurePrepared(thinker)
            try {
                prep.join()
            } catch (e: CancellationException) {
                // Whoever asked for the warm-up is gone, usually because the session is stopping. The
                // preparation runs on its own scope, so stop it too; what it read so far stays cached.
                prep.cancel()
                throw e
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("warming up the model failed: ${e::class.simpleName}")
        }
    }

    private suspend fun viaGrammar(thinker: LoadedThinker, utterance: String): Intent {
        val out = StringBuilder()
        val options = GenerationOptions(maxTokens = 32, greedy = true, stop = listOf("\n\n"))
        val messages = listOf(ChatMessage(Role.SYSTEM, CommandMapping.GRAMMAR_SYSTEM), ChatMessage(Role.USER, utterance))
        thinker.reasoner.chat(messages, options).collectUntil(out) { it.trimStart().contains('\n') && it.isNotBlank() }
        trace { "model: raw line \"${out.toString().trim()}\"" }
        return CommandMapping.fromLine(out.toString(), utterance.trim()).also { trace { "model: -> $it" } }
    }

    /** Appends chunks to [out] until [done] says it has enough; ending the collection cancels native decoding. */
    private suspend fun Flow<String>.collectUntil(out: StringBuilder, done: (String) -> Boolean) {
        takeWhile { chunk ->
            out.append(chunk)
            !done(out.toString())
        }.collect { }
    }

    companion object {
        const val DEFAULT_BUDGET_MILLIS = 2_000L
        const val MODEL_CONFIDENCE = 0.8f
    }
}
