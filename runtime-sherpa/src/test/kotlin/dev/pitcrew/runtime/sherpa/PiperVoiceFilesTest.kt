package dev.pitcrew.runtime.sherpa

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class PiperVoiceFilesTest {
    @Test
    fun `finds the model, tokens and espeak data and ignores the json`() {
        val names = listOf("en_US-amy-medium.onnx.json", "en_US-amy-medium.onnx", "tokens.txt", "espeak-ng-data", "MODEL_CARD")

        val voice = PiperVoiceFiles.detect(names)

        assertEquals(File("en_US-amy-medium.onnx"), voice.model)
        assertEquals(File("tokens.txt"), voice.tokens)
        assertEquals(File("espeak-ng-data"), voice.espeakData)
        assertNull(voice.lexicon)
    }

    @Test
    fun `accepts a lexicon instead of espeak data`() {
        val voice = PiperVoiceFiles.detect(listOf("voice.onnx", "tokens.txt", "lexicon-en-us.txt"))

        assertNull(voice.espeakData)
        assertEquals(File("lexicon-en-us.txt"), voice.lexicon)
    }

    @Test
    fun `rejects a voice that cannot turn text into phonemes`() {
        assertThrows(IllegalArgumentException::class.java) {
            PiperVoiceFiles.detect(listOf("voice.onnx", "tokens.txt"))
        }
    }

    @Test
    fun `rejects a missing model or tokens`() {
        assertThrows(IllegalArgumentException::class.java) { PiperVoiceFiles.detect(listOf("tokens.txt", "espeak-ng-data")) }
        assertThrows(IllegalArgumentException::class.java) { PiperVoiceFiles.detect(listOf("voice.onnx", "espeak-ng-data")) }
    }
}
