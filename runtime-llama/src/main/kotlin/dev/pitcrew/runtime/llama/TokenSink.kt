package dev.pitcrew.runtime.llama

/** Receives generated text from native code. Looked up by name from C++, see consumer-rules.pro. */
internal interface TokenSink {
    /** One decoded piece as UTF-8 bytes, possibly ending in the middle of a character. Return false to stop. */
    fun onPiece(bytes: ByteArray): Boolean
}
