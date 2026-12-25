package dev.pitcrew.runtime.sherpa

import java.io.File

/** The files of an offline speech recognition model, by model family. */
internal sealed interface AsrModelFiles {
    /** Whisper: an encoder/decoder pair and a vocabulary. */
    data class Whisper(val encoder: File, val decoder: File, val tokens: File) : AsrModelFiles

    /** Moonshine v1: preprocessor, encoder, two decoders and a vocabulary. */
    data class Moonshine(
        val preprocessor: File,
        val encoder: File,
        val uncachedDecoder: File,
        val cachedDecoder: File,
        val tokens: File,
    ) : AsrModelFiles

    /** Moonshine v2: an encoder, one merged decoder and a vocabulary (`encoder_model.ort`, `decoder_model_merged.ort`). */
    data class MoonshineV2(val encoder: File, val mergedDecoder: File, val tokens: File) : AsrModelFiles

    /**
     * A NeMo transducer such as Parakeet TDT: encoder, decoder and joiner (`encoder.int8.onnx` and so on) and a vocabulary.
     * [bpeVocab] (`bpe.vocab`) is what lets command words be favoured; older downloads of Parakeet do not have it.
     */
    data class NemoTransducer(val encoder: File, val decoder: File, val joiner: File, val tokens: File, val bpeVocab: File? = null) : AsrModelFiles

    companion object {
        /**
         * Works out the model family from the files in [dir] and returns their absolute paths.
         *
         * @throws IllegalArgumentException if the directory does not hold a supported model.
         */
        fun detect(dir: File): AsrModelFiles = detect(dir.list()?.toList().orEmpty()) { File(dir, it) }

        /**
         * Works out the model family from bare file [names]; [resolve] turns a name into a [File].
         *
         * @throws IllegalArgumentException if [names] do not form a supported model.
         */
        fun detect(names: Collection<String>, resolve: (String) -> File = ::File): AsrModelFiles {
            detectNemoTransducer(names, resolve)?.let { return it }
            detectMoonshineV2(names, resolve)?.let { return it }
            detectWhisper(names, resolve)?.let { return it }
            detectMoonshine(names, resolve)?.let { return it }
            throw IllegalArgumentException(
                "Unsupported speech model: expected a NeMo transducer (encoder[.int8].onnx, decoder[.int8].onnx, " +
                    "joiner[.int8].onnx, tokens.txt), Moonshine v2 (encoder_model.ort, decoder_model_merged.ort, " +
                    "tokens.txt), Whisper (*-encoder[.int8].onnx, *-decoder[.int8].onnx, *-tokens.txt) or " +
                    "Moonshine v1 (preprocess.onnx, encode*.onnx, uncached_decode*.onnx, cached_decode*.onnx, " +
                    "tokens.txt), found ${names.sorted()}",
            )
        }

        private fun detectNemoTransducer(names: Collection<String>, resolve: (String) -> File): NemoTransducer? {
            val encoder = names.pickQuantised("encoder", exact = true) ?: return null
            val decoder = names.pickQuantised("decoder", exact = true) ?: return null
            val joiner = names.pickQuantised("joiner", exact = true) ?: return null
            val tokens = names.firstOrNull { it == "tokens.txt" } ?: return null
            return NemoTransducer(resolve(encoder), resolve(decoder), resolve(joiner), resolve(tokens), names.firstOrNull { it == "bpe.vocab" }?.let(resolve))
        }

        private fun detectMoonshineV2(names: Collection<String>, resolve: (String) -> File): MoonshineV2? {
            val encoder = names.pickOrt("encoder_model") ?: return null
            val decoder = names.pickOrt("decoder_model_merged") ?: return null
            val tokens = names.firstOrNull { it == "tokens.txt" } ?: return null
            return MoonshineV2(resolve(encoder), resolve(decoder), resolve(tokens))
        }

        /** `<stem>.ort`, falling back to the quantised and full precision `.onnx` names. */
        private fun Collection<String>.pickOrt(stem: String): String? =
            firstOrNull { it == "$stem.ort" } ?: pickQuantised(stem, exact = true)

        private fun detectWhisper(names: Collection<String>, resolve: (String) -> File): Whisper? {
            val encoder = names.pickQuantised("-encoder") ?: return null
            val decoder = names.pickQuantised("-decoder") ?: return null
            val tokens = names.firstOrNull { it.endsWith("-tokens.txt") } ?: return null
            return Whisper(resolve(encoder), resolve(decoder), resolve(tokens))
        }

        private fun detectMoonshine(names: Collection<String>, resolve: (String) -> File): Moonshine? {
            val preprocessor = names.firstOrNull { it == "preprocess.onnx" } ?: return null
            val encoder = names.pickQuantised("encode", exact = true) ?: return null
            val uncached = names.pickQuantised("uncached_decode", exact = true) ?: return null
            val cached = names.pickQuantised("cached_decode", exact = true) ?: return null
            val tokens = names.firstOrNull { it == "tokens.txt" } ?: return null
            return Moonshine(resolve(preprocessor), resolve(encoder), resolve(uncached), resolve(cached), resolve(tokens))
        }

        /**
         * Finds `<stem>.int8.onnx`, falling back to `<stem>.onnx`. With [exact] the stem must
         * be the whole name before the extension (so `cached_decode` does not match
         * `uncached_decode`); otherwise it is the end of the name stem (`tiny.en-encoder`).
         */
        private fun Collection<String>.pickQuantised(stem: String, exact: Boolean = false): String? {
            fun matches(name: String, suffix: String) =
                if (exact) name == "$stem$suffix" else name.endsWith("$stem$suffix")
            return firstOrNull { matches(it, ".int8.onnx") } ?: firstOrNull { matches(it, ".onnx") }
        }
    }
}
