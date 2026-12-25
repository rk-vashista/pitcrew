package dev.pitcrew.runtime.sherpa

import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BpeVocabTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val tokens = "<unk> 0\n\u2581t 1\n\u2581th 2\n\u2581a 3\n<blk> 4\n"
    private val vocab = "<unk>\t0.0\n\u2581t\t-0.0\n\u2581th\t-1.0\n\u2581a\t-2.0\n"

    private fun hash(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun tokensFile() = folder.newFile("tokens.txt").apply { writeText(tokens) }

    @Test
    fun `ranks every token but the blank`() {
        assertEquals(vocab, BpeVocab.fromTokens(tokens))
    }

    @Test
    fun `adds the file beside a known vocabulary and leaves the rest alone`() {
        val file = BpeVocab.derive(tokensFile(), hash(tokens))!!

        assertEquals(vocab, file.readText())
        assertEquals(listOf("bpe.vocab", "tokens.txt"), folder.root.list()!!.sorted())
        assertEquals(tokens, File(folder.root, "tokens.txt").readText())
    }

    @Test
    fun `does nothing for a vocabulary it does not know`() {
        assertNull(BpeVocab.derive(tokensFile()))
        assertEquals(listOf("tokens.txt"), folder.root.list()!!.toList())
    }

    @Test
    fun `keeps a vocabulary that is already there`() {
        folder.newFile("bpe.vocab").writeText("as downloaded")

        assertEquals("as downloaded", BpeVocab.derive(tokensFile(), hash(tokens))!!.readText())
    }
}
