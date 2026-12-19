package dev.pitcrew.runtime.sherpa

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AsrModelFilesTest {
    @Test
    fun `detects whisper from the int8 files`() {
        val names = listOf("tiny.en-encoder.int8.onnx", "tiny.en-decoder.int8.onnx", "tiny.en-tokens.txt")

        val files = AsrModelFiles.detect(names) as AsrModelFiles.Whisper

        assertEquals(File("tiny.en-encoder.int8.onnx"), files.encoder)
        assertEquals(File("tiny.en-decoder.int8.onnx"), files.decoder)
        assertEquals(File("tiny.en-tokens.txt"), files.tokens)
    }

    @Test
    fun `prefers int8 over full precision whisper files`() {
        val names = listOf(
            "base.en-encoder.onnx", "base.en-encoder.int8.onnx",
            "base.en-decoder.onnx", "base.en-decoder.int8.onnx", "base.en-tokens.txt",
        )

        val files = AsrModelFiles.detect(names) as AsrModelFiles.Whisper

        assertEquals("base.en-encoder.int8.onnx", files.encoder.name)
        assertEquals("base.en-decoder.int8.onnx", files.decoder.name)
    }

    @Test
    fun `falls back to full precision whisper files`() {
        val names = listOf("small-encoder.onnx", "small-decoder.onnx", "small-tokens.txt")

        assertTrue(AsrModelFiles.detect(names) is AsrModelFiles.Whisper)
    }

    @Test
    fun `detects moonshine v1 and keeps the two decoders apart`() {
        val names = listOf(
            "preprocess.onnx", "encode.int8.onnx", "uncached_decode.int8.onnx", "cached_decode.int8.onnx", "tokens.txt",
        )

        val files = AsrModelFiles.detect(names) as AsrModelFiles.Moonshine

        assertEquals("preprocess.onnx", files.preprocessor.name)
        assertEquals("encode.int8.onnx", files.encoder.name)
        assertEquals("uncached_decode.int8.onnx", files.uncachedDecoder.name)
        assertEquals("cached_decode.int8.onnx", files.cachedDecoder.name)
        assertEquals("tokens.txt", files.tokens.name)
    }

    @Test
    fun `resolves names against the model directory`() {
        val dir = File("/models/m")
        val names = listOf("tiny.en-encoder.int8.onnx", "tiny.en-decoder.int8.onnx", "tiny.en-tokens.txt")

        val files = AsrModelFiles.detect(names) { File(dir, it) } as AsrModelFiles.Whisper

        assertEquals(File(dir, "tiny.en-encoder.int8.onnx"), files.encoder)
    }

    @Test
    fun `rejects an incomplete moonshine model`() {
        val names = listOf("preprocess.onnx", "encode.int8.onnx", "uncached_decode.int8.onnx", "tokens.txt")

        assertThrows(IllegalArgumentException::class.java) { AsrModelFiles.detect(names) }
    }

    @Test
    fun `rejects whisper without tokens`() {
        val names = listOf("tiny.en-encoder.int8.onnx", "tiny.en-decoder.int8.onnx")

        assertThrows(IllegalArgumentException::class.java) { AsrModelFiles.detect(names) }
    }

    @Test
    fun `rejects an unrelated directory and lists what it found`() {
        val error = assertThrows(IllegalArgumentException::class.java) { AsrModelFiles.detect(listOf("model.gguf")) }

        assertTrue(error.message!!.contains("model.gguf"))
    }
}
