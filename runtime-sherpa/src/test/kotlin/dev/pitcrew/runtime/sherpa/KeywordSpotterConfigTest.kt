package dev.pitcrew.runtime.sherpa

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class KeywordSpotterConfigTest {
    @Test
    fun sensitivityMapsToAThresholdThatFallsAsItRises() {
        val low = KeywordSettings.forSensitivity(0f)
        val mid = KeywordSettings.forSensitivity(0.5f)
        val high = KeywordSettings.forSensitivity(1f)
        assertTrue(low.threshold > mid.threshold && mid.threshold > high.threshold)
        assertTrue(low.boost < mid.boost && mid.boost < high.boost)
    }

    @Test
    fun theMiddleSensitivityIsTheSherpaDefault() {
        val mid = KeywordSettings.forSensitivity(0.5f)
        assertEquals(KeywordSettings().threshold, mid.threshold, 1e-6f)
        assertEquals(KeywordSettings().boost, mid.boost, 1e-6f)
    }

    @Test
    fun outOfRangeSensitivityIsClamped() {
        assertEquals(KeywordSettings.forSensitivity(1f), KeywordSettings.forSensitivity(7f))
        assertEquals(KeywordSettings.forSensitivity(0f), KeywordSettings.forSensitivity(-3f))
    }

    @Test
    fun theWakePhrasesIncludeTheVariants() {
        val names = WakeKeyword.PITCREW.map { it.name }
        assertTrue("HEY_PITCREW" in names && "HEY_PIT_CREW" in names && "OK_PITCREW" in names)
        // sherpa-onnx reads only the first word after @, so a name with a space would be rejected natively.
        assertTrue(WakeKeyword.PITCREW.none { it.name.any(Char::isWhitespace) })
        assertTrue(WakeKeyword.PITCREW.all { it.tokens.startsWith("▁") })
    }

    @Test
    fun aKeywordNameMustBeOneWord() {
        assertThrows(IllegalArgumentException::class.java) { WakeKeyword("HEY PITCREW", "▁HE Y") }
    }

    @Test
    fun theModelFilesAreFoundAndInt8IsPreferred() {
        val names = listOf(
            "encoder-epoch-12-avg-2-chunk-16-left-64.onnx", "encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
            "decoder-epoch-12-avg-2-chunk-16-left-64.onnx", "decoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
            "joiner-epoch-12-avg-2-chunk-16-left-64.onnx", "joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
            "tokens.txt", "bpe.model", "keywords.txt",
        )
        val files = KwsModelFiles.detect(names) { File("/m/$it") }
        assertTrue(files.encoder.name.endsWith(".int8.onnx") && files.decoder.name.endsWith(".int8.onnx") && files.joiner.name.endsWith(".int8.onnx"))
        assertEquals("tokens.txt", files.tokens.name)
    }

    @Test
    fun fullPrecisionIsTheFallback() {
        val files = KwsModelFiles.detect(listOf("encoder-x.onnx", "decoder-x.onnx", "joiner-x.onnx", "tokens.txt")) { File(it) }
        assertEquals("encoder-x.onnx", files.encoder.name)
    }

    @Test
    fun aDirectoryThatIsNotAKeywordModelIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { KwsModelFiles.detect(listOf("tiny.en-encoder.onnx", "tokens.txt")) { File(it) } }
    }
}
