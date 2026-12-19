package dev.pitcrew.driving.router

/** An installed thinker model. */
internal data class ThinkerModel(val id: String)

/**
 * Which installed thinker does which job. A FunctionGemma model is the router when one is installed:
 * it prefills about five times faster than a chat model and is trained to call functions. A chat model
 * answers free-form questions; FunctionGemma is not a conversationalist, so it never does. With only
 * FunctionGemma installed, free-form questions get "I can't help with that one yet".
 *
 * The manifest labels both Gemma models with family "gemma", so the choice goes by model id.
 */
internal data class ThinkerChoice(val router: ThinkerModel?, val chat: ThinkerModel?) {
    companion object {
        fun isFunctionGemma(id: String) = id.contains("functiongemma", ignoreCase = true)

        fun select(installed: List<ThinkerModel>, defaultId: String?): ThinkerChoice {
            val default = installed.firstOrNull { it.id == defaultId }
            val functionGemma = default?.takeIf { isFunctionGemma(it.id) } ?: installed.firstOrNull { isFunctionGemma(it.id) }
            val chat = default?.takeIf { !isFunctionGemma(it.id) } ?: installed.firstOrNull { !isFunctionGemma(it.id) }
            // With no FunctionGemma, the chat model routes too, with the text grammar.
            return ThinkerChoice(router = functionGemma ?: chat, chat = chat)
        }
    }
}
