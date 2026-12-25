package dev.pitcrew.driving.router

/** An installed thinker model. */
internal data class ThinkerModel(val id: String)

/**
 * Which installed thinker does which job. The app only asks for [chat]: commands are understood by rules alone, and
 * the FunctionGemma router is retired. A FunctionGemma file still lying around is never used to answer questions.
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
