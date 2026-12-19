package dev.pitcrew.driving.router

import dev.pitcrew.core.ChatMessage
import dev.pitcrew.core.GenerationOptions
import dev.pitcrew.core.Role
import dev.pitcrew.core.settings.PitcrewSettings
import dev.pitcrew.driving.session.Chatter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Free-form answers from the chat thinker: at most two short sentences, no lists or markdown. Sentences
 * are emitted as soon as they are complete so the voice can start while the model is still writing.
 */
internal class ThinkerChatter(
    private val host: ThinkerHost,
    private val settings: StateFlow<PitcrewSettings>,
    private val budgetMillis: Long = 15_000,
) : Chatter {
    override suspend fun isAvailable(): Boolean = settings.value.useThinker && host.canChat()

    override fun answer(question: String): Flow<String> = channelFlow {
        val thinker = host.chat() ?: return@channelFlow
        val splitter = SentenceSplitter(maxSentences = MAX_SENTENCES)
        val messages = listOf(ChatMessage(Role.SYSTEM, SYSTEM_PROMPT), ChatMessage(Role.USER, question.trim()))
        val options = GenerationOptions(maxTokens = MAX_TOKENS, temperature = 0.5f, topP = 0.9f)
        withTimeoutOrNull(budgetMillis) {
            thinker.reasoner.chat(messages, options).takeWhile { chunk ->
                for (sentence in splitter.feed(chunk)) send(sentence)
                !splitter.isFull
            }.collect { }
        }
        splitter.flush()?.let { send(it) }
    }

    companion object {
        const val SYSTEM_PROMPT = "You are Pitcrew, a voice assistant for drivers. Answer in at most two short sentences. " +
            "No lists, no markdown, no emojis."
        const val MAX_SENTENCES = 2
        const val MAX_TOKENS = 64
    }
}

/** Cuts streamed text into spoken sentences and removes markdown that sounds wrong when read aloud. */
internal class SentenceSplitter(private val maxSentences: Int) {
    private val buffer = StringBuilder()
    private var emitted = 0

    val isFull: Boolean get() = emitted >= maxSentences

    /** Adds [chunk] and returns the sentences it completed. */
    fun feed(chunk: String): List<String> {
        if (isFull) return emptyList()
        buffer.append(chunk)
        val out = ArrayList<String>()
        while (!isFull) {
            val end = sentenceEnd(buffer) ?: break
            val sentence = clean(buffer.substring(0, end + 1))
            buffer.delete(0, end + 1)
            if (sentence.isNotEmpty()) {
                out += sentence
                emitted++
            }
        }
        return out
    }

    /** Whatever is left when the model stops, if it was not cut off mid-sentence by the limit. */
    fun flush(): String? {
        if (isFull) return null
        val rest = clean(buffer.toString())
        buffer.clear()
        return rest.takeIf { it.isNotEmpty() }?.also { emitted++ }
    }

    private fun sentenceEnd(text: CharSequence): Int? {
        for (i in text.indices) {
            val c = text[i]
            if ((c == '.' || c == '!' || c == '?') && (i + 1 < text.length && text[i + 1].isWhitespace())) {
                // "3.5" and "Mr." style abbreviations do not end here: a period needs a space after it.
                return i
            }
            if (c == '\n' && i > 0) return i
        }
        return null
    }

    private fun clean(text: String): String = text
        .replace(Regex("""[*_#`>~]+"""), "")
        .replace(Regex("""^\s*(?:[-•]|\d+\.)\s+"""), "")
        .replace(Regex("""\s+"""), " ")
        .trim()
}
