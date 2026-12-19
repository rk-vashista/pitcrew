package dev.pitcrew.driving.router

import dev.pitcrew.core.ChatMessage
import dev.pitcrew.core.GenerationOptions
import dev.pitcrew.core.Role
import dev.pitcrew.core.intent.Intent
import dev.pitcrew.core.intent.IntentRouter
import dev.pitcrew.core.intent.RouteResult
import dev.pitcrew.core.intent.RouteSource
import dev.pitcrew.core.intent.RouterContext
import dev.pitcrew.core.settings.PitcrewSettings
import dev.pitcrew.runtime.llama.FunctionGemmaPrompt
import kotlinx.coroutines.CancellationException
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
 * @param budgetMillis how long the model may take. FunctionGemma needs about two seconds on a Pixel 9a.
 * @param log receives timings only, never the utterance.
 */
internal class ModelIntentRouter(
    private val host: ThinkerHost,
    private val settings: StateFlow<PitcrewSettings>,
    private val budgetMillis: Long = DEFAULT_BUDGET_MILLIS,
    private val log: (String) -> Unit = {},
) : IntentRouter {
    override suspend fun route(utterance: String, context: RouterContext): RouteResult {
        val unknown = RouteResult(Intent.FreeForm(utterance.trim()), 0f, RouteSource.MODEL)
        if (!settings.value.useThinker) return unknown
        return try {
            val intent = withTimeoutOrNull(budgetMillis) {
                val thinker = host.router() ?: return@withTimeoutOrNull null
                if (thinker.isFunctionGemma) viaFunctions(thinker, utterance) else viaGrammar(thinker, utterance)
            }
            if (intent == null) {
                log("model routing gave nothing within ${budgetMillis} ms")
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
        val prompt = FunctionGemmaPrompt.build(
            CommandMapping.declarations,
            listOf(ChatMessage(Role.SYSTEM, CommandMapping.FUNCTION_SYSTEM), ChatMessage(Role.USER, utterance)),
        )
        val out = StringBuilder()
        // Stop as soon as the first call is closed; the model would otherwise invent a response.
        val options = GenerationOptions(maxTokens = 48, greedy = true, stop = FunctionGemmaPrompt.stopStrings)
        thinker.reasoner.generate(prompt, options).collectUntil(out) { "<end_function_call>" in it }
        val call = FunctionGemmaPrompt.parseCalls(out.toString()).firstOrNull() ?: return Intent.FreeForm(utterance.trim())
        return CommandMapping.fromCall(call, utterance.trim())
    }

    private suspend fun viaGrammar(thinker: LoadedThinker, utterance: String): Intent {
        val out = StringBuilder()
        val options = GenerationOptions(maxTokens = 32, greedy = true, stop = listOf("\n\n"))
        val messages = listOf(ChatMessage(Role.SYSTEM, CommandMapping.GRAMMAR_SYSTEM), ChatMessage(Role.USER, utterance))
        thinker.reasoner.chat(messages, options).collectUntil(out) { it.trimStart().contains('\n') && it.isNotBlank() }
        return CommandMapping.fromLine(out.toString(), utterance.trim())
    }

    /** Appends chunks to [out] until [done] says it has enough; ending the collection cancels native decoding. */
    private suspend fun Flow<String>.collectUntil(out: StringBuilder, done: (String) -> Boolean) {
        takeWhile { chunk ->
            out.append(chunk)
            !done(out.toString())
        }.collect { }
    }

    companion object {
        const val DEFAULT_BUDGET_MILLIS = 3_000L
        const val MODEL_CONFIDENCE = 0.8f
    }
}
