package dev.pitcrew.runtime.sherpa

import com.github.csukuangfj.piper.phonemize.piperPhonemizeInitialize
import com.github.csukuangfj.piper.phonemize.piperPhonemizeText
import java.io.File

/**
 * Text to phoneme IDs with espeak-ng, via the piper-phonemize library. sherpa-onnx 2.x no
 * longer reads a voice's `espeak-ng-data`, so Piper voices need this to say words that are
 * not in a lexicon, such as names. The library keeps global state: serialise all calls.
 */
internal object PiperPhonemizer {
    private var initialisedWith: String? = null

    /** Points espeak-ng at [espeakData]. Cheap when called again with the same directory. */
    @Synchronized
    fun initialize(espeakData: File) {
        val path = espeakData.path
        if (initialisedWith == path) return
        val sampleRate = piperPhonemizeInitialize(path)
        check(sampleRate > 0) { "espeak-ng failed to initialise from $path" }
        initialisedWith = path
    }

    /** Returns one array of phoneme IDs per sentence of [text], for a voice speaking [language]. */
    @Synchronized
    fun phonemize(text: String, language: String): Array<IntArray> {
        val result = checkNotNull(piperPhonemizeText(text, language)) { "Failed to phonemize the text" }
        try {
            return Array(result.numSentences) { result.getPhonemes(it) }
        } finally {
            result.close()
        }
    }
}
