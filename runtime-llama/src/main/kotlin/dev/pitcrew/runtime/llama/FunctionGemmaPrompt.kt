package dev.pitcrew.runtime.llama

import dev.pitcrew.core.ChatMessage
import dev.pitcrew.core.Role

/** One argument of a [FunctionDeclaration]. */
public data class FunctionParameter(
    val name: String,
    val description: String,
    /** A JSON schema type name: STRING, NUMBER, INTEGER or BOOLEAN. */
    val type: String = "STRING",
    val required: Boolean = true,
    /** When set, the argument is one of these strings. Only meaningful for STRING. */
    val enum: List<String>? = null,
)

/** A function FunctionGemma may choose to call. */
public data class FunctionDeclaration(
    val name: String,
    val description: String,
    val parameters: List<FunctionParameter> = emptyList(),
)

/** A call parsed from FunctionGemma's output. Argument values are the raw strings the model wrote. */
public data class FunctionCall(val name: String, val arguments: Map<String, String>)

/**
 * Builds prompts for FunctionGemma, which llama.cpp has no built-in chat template for, and parses
 * the calls it makes. The format is the model's own Jinja template (`tokenizer.chat_template` in
 * the GGUF): a `developer` turn lists the declarations, then the conversation follows, and the
 * prompt ends with an open `model` turn.
 *
 * Feed the result to [dev.pitcrew.core.Reasoner.generate], which tokenises special tokens such as
 * `<start_of_turn>` and adds no extra BOS, since the prompt starts with its own.
 */
public object FunctionGemmaPrompt {
    private const val DEFAULT_PREAMBLE = "You are a model that can do function calling with the following functions"
    private const val ESCAPE = "<escape>"
    private const val CALL_START = "<start_function_call>call:"

    /**
     * Stop strings for [dev.pitcrew.core.GenerationOptions.stop]. After closing a call the model
     * does not stop but invents a `<start_function_response>` and carries on, so cut it there.
     * The closing `<end_function_call>` is still part of the output.
     */
    public val stopStrings: List<String> = listOf("<start_function_response>")

    /** Markers the model treats as structure. They are removed from text that is not ours. */
    private val markers = Regex(
        "<(?:bos|eos|escape|(?:start|end)_of_turn|(?:start|end)_function_(?:declaration|call|response))>",
    )

    /**
     * Builds the prompt for [messages] with [declarations] available. A leading SYSTEM message
     * replaces the default instruction in the developer turn. Roles map to the template's
     * `user` and `model` turns.
     */
    public fun build(declarations: List<FunctionDeclaration>, messages: List<ChatMessage>): String {
        val system = messages.firstOrNull()?.takeIf { it.role == Role.SYSTEM }
        val conversation = if (system != null) messages.drop(1) else messages
        return buildString {
            append("<bos><start_of_turn>developer\n")
            append(system?.let { clean(it.content) } ?: DEFAULT_PREAMBLE)
            for (declaration in declarations) {
                append("<start_function_declaration>")
                appendDeclaration(declaration)
                append("<end_function_declaration>")
            }
            append("<end_of_turn>\n")
            for (message in conversation) {
                val role = when (message.role) {
                    Role.ASSISTANT -> "model"
                    else -> "user"
                }
                append("<start_of_turn>").append(role).append('\n')
                append(clean(message.content)).append("<end_of_turn>\n")
            }
            append("<start_of_turn>model\n")
        }
    }

    /** Builds the prompt for a single user [request]. */
    public fun build(declarations: List<FunctionDeclaration>, request: String): String =
        build(declarations, listOf(ChatMessage(Role.USER, request)))

    /**
     * Finds the function calls in [output]. Tolerates a missing `<end_function_call>`, as when
     * generation was stopped there, and returns calls whose braces never close as far as parsed.
     */
    public fun parseCalls(output: String): List<FunctionCall> {
        val calls = mutableListOf<FunctionCall>()
        var from = 0
        while (true) {
            val start = output.indexOf(CALL_START, from)
            if (start < 0) return calls
            val nameStart = start + CALL_START.length
            val brace = output.indexOf('{', nameStart)
            if (brace < 0) return calls
            val name = output.substring(nameStart, brace).trim()
            val (arguments, next) = parseArguments(output, brace + 1)
            calls += FunctionCall(name, arguments)
            from = maxOf(next, brace + 1)
        }
    }

    private fun StringBuilder.appendDeclaration(declaration: FunctionDeclaration) {
        append("declaration:").append(clean(declaration.name))
        append("{description:").append(escaped(declaration.description))
        append(",parameters:{")
        if (declaration.parameters.isNotEmpty()) {
            append("properties:{")
            declaration.parameters.sortedBy { it.name }.forEachIndexed { index, parameter ->
                if (index > 0) append(',')
                append(clean(parameter.name)).append(":{description:").append(escaped(parameter.description))
                parameter.enum?.let { values ->
                    append(",enum:[").append(values.joinToString(",") { escaped(it) }).append(']')
                }
                append(",type:").append(escaped(parameter.type.uppercase())).append('}')
            }
            append("},")
            val required = declaration.parameters.filter { it.required }
            if (required.isNotEmpty()) {
                append("required:[").append(required.joinToString(",") { escaped(it.name) }).append("],")
            }
        }
        append("type:").append(escaped("OBJECT")).append("}}")
    }

    private fun escaped(text: String): String = ESCAPE + clean(text) + ESCAPE

    private fun clean(text: String): String = markers.replace(text, "").trim()

    /** Parses `key:value,key:<escape>text<escape>}` starting after the opening brace. */
    private fun parseArguments(text: String, start: Int): Pair<Map<String, String>, Int> {
        val arguments = linkedMapOf<String, String>()
        var i = start
        while (i < text.length) {
            if (text[i] == '}') return arguments to i + 1
            if (text[i] == ',' || text[i].isWhitespace()) {
                i++
                continue
            }
            val colon = text.indexOf(':', i)
            if (colon < 0) break
            val key = text.substring(i, colon).trim()
            i = colon + 1
            if (text.startsWith(ESCAPE, i)) {
                val valueStart = i + ESCAPE.length
                val end = text.indexOf(ESCAPE, valueStart)
                if (end < 0) {
                    arguments[key] = text.substring(valueStart)
                    return arguments to text.length
                }
                arguments[key] = text.substring(valueStart, end)
                i = end + ESCAPE.length
            } else {
                var end = i
                while (end < text.length && text[end] != ',' && text[end] != '}') end++
                arguments[key] = text.substring(i, end).trim()
                i = end
            }
        }
        return arguments to i
    }
}
