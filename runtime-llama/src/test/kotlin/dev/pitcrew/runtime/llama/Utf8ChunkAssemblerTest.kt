package dev.pitcrew.runtime.llama

import org.junit.Assert.assertEquals
import org.junit.Test

class Utf8ChunkAssemblerTest {
    private fun feed(text: String, vararg splitAt: Int): String {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val assembler = Utf8ChunkAssembler()
        val out = StringBuilder()
        var from = 0
        for (cut in splitAt + bytes.size) {
            out.append(assembler.append(bytes.copyOfRange(from, cut)))
            from = cut
        }
        out.append(assembler.flush())
        return out.toString()
    }

    @Test
    fun asciiPassesThroughImmediately() {
        val assembler = Utf8ChunkAssembler()
        assertEquals("hello", assembler.append("hello".toByteArray()))
        assertEquals("", assembler.flush())
    }

    @Test
    fun twoByteCharacterSplitAcrossPieces() {
        val assembler = Utf8ChunkAssembler()
        val bytes = "é".toByteArray()
        assertEquals("", assembler.append(bytes.copyOfRange(0, 1)))
        assertEquals("é", assembler.append(bytes.copyOfRange(1, 2)))
    }

    @Test
    fun emojiSplitIntoSingleBytes() {
        val text = "ok 🚗 go"
        assertEquals(text, feed(text, *IntArray(text.toByteArray().size - 1) { it + 1 }))
    }

    @Test
    fun threeByteCharacterSplitEveryWay() {
        val text = "नमस्ते 你好"
        val size = text.toByteArray().size
        for (a in 1 until size) {
            for (b in a until size) {
                assertEquals("split at $a,$b", text, feed(text, a, b))
            }
        }
    }

    @Test
    fun completePrefixIsEmittedWhileTailIsHeld() {
        val assembler = Utf8ChunkAssembler()
        val bytes = "a🚗".toByteArray()
        assertEquals("a", assembler.append(bytes.copyOfRange(0, 3)))
        assertEquals("🚗", assembler.append(bytes.copyOfRange(3, bytes.size)))
    }

    @Test
    fun truncatedStreamFlushesReplacementCharacter() {
        val assembler = Utf8ChunkAssembler()
        assertEquals("", assembler.append("🚗".toByteArray().copyOfRange(0, 2)))
        assertEquals("\uFFFD", assembler.flush())
    }

    @Test
    fun strayContinuationByteDoesNotStall() {
        val assembler = Utf8ChunkAssembler()
        assertEquals("a\uFFFDb", assembler.append(byteArrayOf('a'.code.toByte(), 0x80.toByte(), 'b'.code.toByte())))
    }

    @Test
    fun emptyPieceIsHarmless() {
        val assembler = Utf8ChunkAssembler()
        assertEquals("", assembler.append(ByteArray(0)))
    }
}
