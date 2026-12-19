package dev.pitcrew.runtime.llama

/**
 * Turns the byte pieces of a token stream into text. A token can end in the middle of a
 * multi-byte character (emoji and most non-Latin scripts span several tokens), so an incomplete
 * trailing sequence is held back until its remaining bytes arrive.
 */
internal class Utf8ChunkAssembler {
    private var pending = ByteArray(0)

    /** Adds [bytes] and returns all the text that is complete so far, possibly empty. */
    fun append(bytes: ByteArray): String {
        val buffer = if (pending.isEmpty()) bytes else pending + bytes
        val complete = completeLength(buffer)
        pending = buffer.copyOfRange(complete, buffer.size)
        return if (complete == 0) "" else String(buffer, 0, complete, Charsets.UTF_8)
    }

    /** Returns whatever is still held back. Only a truncated stream leaves anything, as U+FFFD. */
    fun flush(): String {
        if (pending.isEmpty()) return ""
        val text = String(pending, Charsets.UTF_8)
        pending = ByteArray(0)
        return text
    }

    private fun completeLength(buffer: ByteArray): Int {
        // A character is at most 4 bytes, so only the last 3 bytes can start an unfinished one.
        for (back in 1..minOf(3, buffer.size)) {
            val byte = buffer[buffer.size - back].toInt() and 0xFF
            if (byte and 0xC0 == 0x80) continue // continuation byte, keep looking for its lead
            val needed = when {
                byte and 0x80 == 0 -> 1
                byte and 0xE0 == 0xC0 -> 2
                byte and 0xF0 == 0xE0 -> 3
                byte and 0xF8 == 0xF0 -> 4
                else -> 1 // not a valid lead byte; let the decoder replace it
            }
            return if (needed > back) buffer.size - back else buffer.size
        }
        return buffer.size
    }
}
