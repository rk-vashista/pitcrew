package dev.pitcrew.runtime.llama

/** JNI entry points, implemented in `pitcrew_llama.cpp`. Text always crosses as UTF-8 bytes. */
internal object NativeLlama {
    init {
        System.loadLibrary("pitcrew_llama")
    }

    /** Process-wide setup. Loads ggml's CPU backend variants from [nativeLibDir]. */
    external fun init(nativeLibDir: String, verbose: Boolean)

    /** CPU features the loaded backend uses. */
    external fun systemInfo(): String

    /** Loads a model and returns an opaque handle. Throws [LlamaException]. */
    external fun load(path: ByteArray, contextSize: Int, batchSize: Int, threads: Int, useMmap: Boolean): Long

    external fun free(handle: Long)

    /** Applies the model's chat template and appends the assistant prompt. Throws [LlamaException]. */
    external fun applyChatTemplate(handle: Long, roles: Array<String>, contents: Array<ByteArray>): ByteArray

    /**
     * Streams a reply into [sink]. Returns `[promptTokens, generatedTokens, prefillMs, decodeMs,
     * finishReason ordinal]`. [cancel] is a handle from [newCancelFlag].
     */
    external fun generate(
        handle: Long,
        prompt: ByteArray,
        addSpecial: Boolean,
        renderSpecial: Boolean,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        minP: Float,
        seed: Int,
        greedy: Boolean,
        cancel: Long,
        sink: TokenSink,
    ): DoubleArray

    external fun newCancelFlag(): Long

    external fun setCancelFlag(flag: Long)

    external fun freeCancelFlag(flag: Long)
}
