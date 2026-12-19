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

/** A worked example for [FunctionGemmaPrompt.buildPrefix]: what the user said and the call that answers it. */
public data class FunctionExample(val request: String, val call: FunctionCall)

/**
 * Builds prompts for FunctionGemma, which llama.cpp has no built-in chat template for, and parses
 * the calls it makes. The format is the model's own Jinja template (`tokenizer.chat_template` in
 * the GGUF): a `developer` turn lists the declarations, then the conversation follows, and the
 * prompt ends with an open `model` turn.
 *
 * Feed the result to [dev.pitcrew.core.Reasoner.generate], which tokenises special tokens such as
 * `<start_of_turn>` and adds no extra BOS, since the prompt starts with its own.
 *
 * For routing, the prompt is split in two so that a reasoner can cache the first half: [buildPrefix]
 * is the developer turn (instruction, declarations) plus any worked examples, identical on every
 * request, and [userTurn] is the request and the open model turn. `buildPrefix(...) + userTurn(r)` is
 * exactly `build(...)` for the same declarations and request. Pass the prefix as
 * [dev.pitcrew.core.GenerationOptions.cachePrefix].
 */
public object FunctionGemmaPrompt {
    private const val DEFAULT_PREAMBLE = "You are a model that can do function calling with the following functions"
    private const val ESCAPE = "<escape>"
    private const val CALL_START = "<start_function_call>call:"

    /** The start of a function call, which [userTurn] can put at the head of the model's reply. */
    public const val CALL_PRIMER: String = CALL_START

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

    /**
     * The part of the prompt that does not depend on the request: the developer turn. After the model's
     * own line ("You are a model that can do function calling with the following functions") come the
     * optional [instruction], for example "Always call one function, never apologise", then the optional
     * worked [examples], each the request and the call that answers it written in the model's call syntax
     * (`"skip this one" -> <start_function_call>call:next_song{}<end_function_call>`), then the declarations.
     * The result ends after a newline, right before a `<start_of_turn>` token, so tokenising it alone
     * gives the same tokens as at the start of the whole prompt.
     *
     * Examples go in the developer turn, not as earlier user and model turns: the 270M FunctionGemma
     * measurably over-copies the last answers of a conversation, and does not do so from this text.
     */
    public fun buildPrefix(
        declarations: List<FunctionDeclaration>,
        instruction: String? = null,
        examples: List<FunctionExample> = emptyList(),
    ): String = buildString {
        append("<bos><start_of_turn>developer\n")
        append(DEFAULT_PREAMBLE)
        if (instruction != null) append(". ").append(clean(instruction))
        if (examples.isNotEmpty()) {
            append(" Examples: ")
            append(examples.joinToString(" ") { "\"${clean(it.request)}\" -> ${formatCall(it.call)}" })
        }
        if (instruction != null || examples.isNotEmpty()) append(" Functions:")
        for (declaration in declarations) {
            append("<start_function_declaration>")
            appendDeclaration(declaration)
            append("<end_function_declaration>")
        }
        append("<end_of_turn>\n")
    }

    /**
     * The request-specific end of the prompt: the user turn for [request], then the open model turn.
     * With [primeCall] the model turn already begins `<start_function_call>call:`, so the model can
     * only continue with a function name: it cannot refuse or chat. Its output then has no such
     * start and begins with the name, so [parseCalls] needs [CALL_PRIMER] put back in front.
     */
    public fun userTurn(request: String, primeCall: Boolean = false): String =
        "<start_of_turn>user\n" + clean(request) + "<end_of_turn>\n<start_of_turn>model\n" +
            (if (primeCall) CALL_PRIMER else "")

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

    /** `<start_function_call>call:name{key:<escape>value<escape>,...}<end_function_call>`, keys sorted as the template does. */
    private fun formatCall(call: FunctionCall): String = buildString {
        append(CALL_START).append(clean(call.name)).append('{')
        call.arguments.toSortedMap().entries.forEachIndexed { index, (key, value) ->
            if (index > 0) append(',')
            append(clean(key)).append(':').append(escaped(value))
        }
        append("}<end_function_call>")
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
