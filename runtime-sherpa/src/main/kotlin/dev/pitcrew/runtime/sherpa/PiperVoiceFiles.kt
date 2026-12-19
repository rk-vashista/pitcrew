package dev.pitcrew.runtime.sherpa

import java.io.File

/** The files of an extracted Piper (VITS) voice. */
internal data class PiperVoiceFiles(
    val model: File,
    val tokens: File,
    /** `espeak-ng-data` directory used by the phonemizer, when the voice ships one. */
    val espeakData: File?,
    /** A word-to-phoneme lexicon, used only when there is no [espeakData]. */
    val lexicon: File?,
) {
    companion object {
        const val ESPEAK_DATA_DIR = "espeak-ng-data"

        /**
         * Finds the voice files in [dir].
         *
         * @throws IllegalArgumentException if the model, the tokens, or any way to turn text
         *   into phonemes is missing.
         */
        fun detect(dir: File): PiperVoiceFiles = detect(dir.list()?.toList().orEmpty()) { File(dir, it) }

        /** Finds the voice files among [names]; [resolve] turns a name into a [File]. */
        fun detect(names: Collection<String>, resolve: (String) -> File = ::File): PiperVoiceFiles {
            val model = names.sorted().firstOrNull { it.endsWith(".onnx") }
            requireNotNull(model) { "Not a Piper voice: no .onnx model among ${names.sorted()}" }
            require("tokens.txt" in names) { "Not a Piper voice: tokens.txt is missing" }
            val espeak = ESPEAK_DATA_DIR.takeIf { it in names }
            val lexicon = names.sorted().firstOrNull { it.startsWith("lexicon") && it.endsWith(".txt") }
            require(espeak != null || lexicon != null) {
                "Voice has neither $ESPEAK_DATA_DIR/ nor a lexicon*.txt, so text cannot be turned into phonemes"
            }
            return PiperVoiceFiles(resolve(model), resolve("tokens.txt"), espeak?.let(resolve), lexicon?.let(resolve))
        }
    }
}
