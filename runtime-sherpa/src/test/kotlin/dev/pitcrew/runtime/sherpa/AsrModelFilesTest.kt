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
    fun `detects a nemo transducer such as parakeet`() {
        val names = listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt", "README.md", "test_wavs")

        val files = AsrModelFiles.detect(names) as AsrModelFiles.NemoTransducer

        assertEquals("encoder.int8.onnx", files.encoder.name)
        assertEquals("decoder.int8.onnx", files.decoder.name)
        assertEquals("joiner.int8.onnx", files.joiner.name)
        assertEquals("tokens.txt", files.tokens.name)
    }

    @Test
    fun `finds the vocabulary that command words are favoured with, when the download has it`() {
        val names = listOf("encoder.int8.onnx", "encoder.int8.weights", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt", "bpe.vocab")

        val files = AsrModelFiles.detect(names) as AsrModelFiles.NemoTransducer
        val older = AsrModelFiles.detect(names - "bpe.vocab") as AsrModelFiles.NemoTransducer

        assertEquals("bpe.vocab", files.bpeVocab?.name)
        assertEquals(null, older.bpeVocab)
    }

    @Test
    fun `detects moonshine v2 from its ort files`() {
        val names = listOf("encoder_model.ort", "decoder_model_merged.ort", "tokens.txt")

        val files = AsrModelFiles.detect(names) as AsrModelFiles.MoonshineV2

        assertEquals("encoder_model.ort", files.encoder.name)
        assertEquals("decoder_model_merged.ort", files.mergedDecoder.name)
    }

    @Test
    fun `a moonshine v1 directory is not mistaken for v2 or a transducer`() {
        val names = listOf("preprocess.onnx", "encode.int8.onnx", "uncached_decode.int8.onnx", "cached_decode.int8.onnx", "tokens.txt")

        assertTrue(AsrModelFiles.detect(names) is AsrModelFiles.Moonshine)
    }

    @Test
    fun `rejects a transducer without a joiner`() {
        val names = listOf("encoder.int8.onnx", "decoder.int8.onnx", "tokens.txt")

        assertThrows(IllegalArgumentException::class.java) { AsrModelFiles.detect(names) }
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
