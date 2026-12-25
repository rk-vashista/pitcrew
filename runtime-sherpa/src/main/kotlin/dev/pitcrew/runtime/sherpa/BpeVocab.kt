package dev.pitcrew.runtime.sherpa

import dev.pitcrew.core.log.PitcrewLog
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Makes `bpe.vocab` for a Parakeet install that predates it, so that it gets command words without downloading the
 * model again. The file is a plain function of `tokens.txt`: every token but the final blank, in order, scored by its
 * negated merge rank. For Parakeet TDT 0.6B v2 the result is byte for byte the file the model is published with.
 *
 * It only acts on exactly that vocabulary, only when the file is missing, and never touches anything else.
 */
internal object BpeVocab {
    const val FILE_NAME: String = "bpe.vocab"

    /** `tokens.txt` of Parakeet TDT 0.6B v2, the same in every upload of it so far. */
    const val PARAKEET_TOKENS_SHA256: String = "ec182b70dd42113aff6c5372c75cac58c952443eb22322f57bbd7f53977d497d"

    /** The vocabulary for the text of a `tokens.txt` (`<token> <id>` lines, `<blk>` last). */
    fun fromTokens(tokens: String): String {
        val words = tokens.lines().filter { it.isNotEmpty() }.map { it.substringBeforeLast(' ') }.dropLast(1)
        return words.mapIndexed { i, word -> "$word\t${if (i == 0) "0.0" else "-${i - 1}.0"}\n" }.joinToString("")
    }

    /** The vocabulary file beside [tokens], written if need be, or null if it cannot be made. */
    fun derive(tokens: File, expectedSha256: String = PARAKEET_TOKENS_SHA256): File? = try {
        val bytes = tokens.readBytes()
        if (sha256(bytes) != expectedSha256) {
            null
        } else {
            val target = File(tokens.parentFile, FILE_NAME)
            if (!target.exists()) {
                // Written aside and renamed, so an interrupted write never leaves half a vocabulary.
                val pending = File(tokens.parentFile, "$FILE_NAME.tmp")
                pending.writeText(fromTokens(bytes.decodeToString()))
                Files.move(pending.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                PitcrewLog.i(PitcrewLog.SPEECH, "added $FILE_NAME to an older Parakeet install")
            }
            target
        }
    } catch (e: Exception) {
        PitcrewLog.w(PitcrewLog.SPEECH, "could not make $FILE_NAME, so command words are not favoured", e)
        null
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
