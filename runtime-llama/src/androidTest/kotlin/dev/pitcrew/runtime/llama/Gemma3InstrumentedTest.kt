package dev.pitcrew.runtime.llama

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pitcrew.core.ChatMessage
import dev.pitcrew.core.GenerationOptions
import dev.pitcrew.core.Role
import dev.pitcrew.runtime.llama.LlamaTestSupport.chatText
import dev.pitcrew.runtime.llama.LlamaTestSupport.context
import dev.pitcrew.runtime.llama.LlamaTestSupport.logStats
import dev.pitcrew.runtime.llama.LlamaTestSupport.modelDir
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Gemma 3 1B Q4_K_M, id `gemma-3-1b-it-q4km`. */
@RunWith(AndroidJUnit4::class)
class Gemma3InstrumentedTest {
    @Test
    fun answersAShortPrompt() = runBlocking {
        val reasoner = LlamaReasoner(context)
        try {
            reasoner.load(modelDir("gemma-3-1b-it-q4km"))
            val messages = listOf(
                ChatMessage(Role.SYSTEM, "You are a calm in-car voice assistant. Answer in one or two short sentences."),
                ChatMessage(Role.USER, "Why do I need to leave a gap behind the car in front?"),
            )
            val options = GenerationOptions(maxTokens = 64, temperature = 0.4f, seed = 7)
            val text = reasoner.chatText(messages, options)
            logStats("gemma3-1b chat", reasoner.lastStats!!)
            assertTrue("empty output", text.isNotBlank())
            assertTrue(reasoner.lastStats!!.generatedTokens in 1..64)

            reasoner.chatText(messages, options)
            logStats("gemma3-1b chat (warm)", reasoner.lastStats!!)
        } finally {
            reasoner.release()
        }
    }
}
