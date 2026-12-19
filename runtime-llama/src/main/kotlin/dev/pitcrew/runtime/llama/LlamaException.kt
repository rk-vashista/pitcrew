package dev.pitcrew.runtime.llama

/**
 * The llama.cpp runtime could not do what was asked, for example a model file that fails to load
 * or a prompt longer than the context window. Native code throws it through its `(String)` constructor. The message says why and never contains the prompt.
 */
public class LlamaException @JvmOverloads constructor(message: String, cause: Throwable? = null) : RuntimeException(message, cause)
