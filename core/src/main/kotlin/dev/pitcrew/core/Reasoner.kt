package dev.pitcrew.core

import java.io.File
import kotlinx.coroutines.flow.Flow

/** Small language model. Fills the [ModelSlot.THINKER] slot. */
public interface Reasoner {
    /**
     * Loads the model stored in [modelDir]. Must be called before [chat] or [generate].
     * Loading again replaces the previously loaded model.
     */
    public suspend fun load(modelDir: File)

    /**
     * Streams the reply to the conversation [messages] as it is generated, one chunk of text per
     * emission. The model's own chat template turns the messages into a prompt, so the reply is
     * the assistant turn only. Every call is independent: nothing is remembered between calls, and
     * [GenerationOptions.cachePrefix] is ignored here because the caller never sees the rendered
     * prompt. Cancelling the collector aborts generation.
     */
    public fun chat(
        messages: List<ChatMessage>,
        options: GenerationOptions = GenerationOptions(),
    ): Flow<String>

    /**
     * Streams the continuation of a raw [prompt], used verbatim: no chat template is applied and
     * special tokens written in the text (for example `<start_of_turn>`) are recognised. For
     * models whose prompt format is built by the caller. Cancelling the collector aborts generation.
     *
     * Calls are independent in what they produce. A reasoner may still skip re-reading a leading
     * part of the prompt it has seen before, see [GenerationOptions.cachePrefix] and
     * [prepareFixedPrefix]; the reply is the same either way.
     */
    public fun generate(
        prompt: String,
        options: GenerationOptions = GenerationOptions(),
    ): Flow<String>

    /**
     * Reads [prefix] into the model ahead of time, so that later [generate] calls whose prompt starts
     * with [prefix] and pass it as [GenerationOptions.cachePrefix] only have to read what follows it.
     * Call it once after [load], off the latency-critical path, for a prompt part that never changes,
     * such as tool declarations. It is a hint: the default does nothing, and a reasoner without a
     * cache may ignore it. It suspends until the prefix is read and can be cancelled.
     */
    public suspend fun prepareFixedPrefix(prefix: String) {}

    /** Frees the loaded model. The instance can be [load]ed again afterwards. */
    public fun release()
}

/** Who said a [ChatMessage]. */
public enum class Role {
    /** Instructions that frame the whole conversation. */
    SYSTEM,

    /** The person talking to the assistant. */
    USER,

    /** A previous reply from the model. */
    ASSISTANT,
}

/** One turn of a conversation. */
public data class ChatMessage(val role: Role, val content: String)

/**
 * How a [Reasoner] samples and when it stops.
 *
 * @property maxTokens most tokens to generate.
 * @property temperature softmax temperature. Ignored when [greedy] is set.
 * @property topP nucleus sampling cut-off. 1 disables it. Ignored when [greedy] is set.
 * @property minP drops tokens less likely than this fraction of the best one. 0 disables it.
 *   Ignored when [greedy] is set.
 * @property seed makes sampling repeatable. `null` picks a random seed.
 * @property stop generation ends as soon as the output contains one of these strings. The
 *   matching text is not emitted.
 * @property greedy always take the most likely token. Use it for tool calls.
 * @property cachePrefix the start of the prompt given to [Reasoner.generate] that is the same on every
 *   call, such as a developer turn with tool declarations and examples. A reasoner that can keeps its
 *   state resident after the call and reads only the text after it next time, which cuts the delay
 *   to the first token. It must be an exact leading part of the prompt, otherwise it is ignored. A
 *   different prefix replaces the old one. End it where a special token begins, such as after the
 *   newline that precedes `<start_of_turn>`, so that tokenising it alone gives the same tokens as
 *   tokenising the whole prompt. `null` caches nothing.
 */
public data class GenerationOptions(
    val maxTokens: Int = 256,
    val temperature: Float = 0.7f,
    val topP: Float = 0.95f,
    val minP: Float = 0.05f,
    val seed: Int? = null,
    val stop: List<String> = emptyList(),
    val greedy: Boolean = false,
    val cachePrefix: String? = null,
) {
    init {
        require(maxTokens > 0) { "maxTokens must be positive, was $maxTokens" }
        require(temperature >= 0f) { "temperature must not be negative, was $temperature" }
        require(topP in 0f..1f) { "topP must be in 0..1, was $topP" }
        require(minP in 0f..1f) { "minP must be in 0..1, was $minP" }
        require(stop.none { it.isEmpty() }) { "stop strings must not be empty" }
        require(cachePrefix == null || cachePrefix.isNotEmpty()) { "cachePrefix must not be empty, use null for none" }
    }
}
