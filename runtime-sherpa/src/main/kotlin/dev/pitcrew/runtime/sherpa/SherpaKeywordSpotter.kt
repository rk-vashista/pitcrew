package dev.pitcrew.runtime.sherpa

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.flow

/**
 * A phrase to spot, already split into the model's BPE pieces.
 *
 * @property name shown back in detections. Underscores only: sherpa-onnx reads just the first word of an `@name`.
 * @property tokens the phrase as BPE tokens, for example `▁HE Y ▁PI T C RE W`. Produce them with
 *   `sherpa-onnx-cli text2token` and the model's `bpe.model`; plain text is not converted at run time.
 */
public data class WakeKeyword(val name: String, val tokens: String) {
    init {
        require(name.isNotBlank() && name.none { it.isWhitespace() }) { "A keyword name must be one word, use underscores" }
        require(tokens.isNotBlank()) { "tokens must not be empty" }
    }

    public companion object {
        /**
         * "Hey Pitcrew" and its likely spellings, tokenised with the GigaSpeech `bpe.model`: "hey pitcrew",
         * "hey pit crew", "ok pitcrew" and "ok pit crew".
         */
        public val PITCREW: List<WakeKeyword> = listOf(
            WakeKeyword("HEY_PITCREW", "▁HE Y ▁PI T C RE W"),
            WakeKeyword("HEY_PIT_CREW", "▁HE Y ▁PI T ▁C RE W"),
            WakeKeyword("OK_PITCREW", "▁O K ▁PI T C RE W"),
            WakeKeyword("OK_PIT_CREW", "▁O K ▁PI T ▁C RE W"),
        )
    }
}

/**
 * Detection tuning. A lower [threshold] and a higher [boost] make the keyword fire more easily, which
 * also means more false alarms.
 *
 * @property threshold minimum acoustic probability of the keyword, per sherpa-onnx `#threshold`.
 * @property boost bonus score for the keyword's tokens during beam search, per sherpa-onnx `:score`.
 */
public data class KeywordSettings(
    val threshold: Float = 0.25f,
    val boost: Float = 1.5f,
    val numThreads: Int = 1,
    val trailingBlanks: Int = 2,
) {
    init {
        require(threshold > 0f && threshold < 1f) { "threshold must be in (0, 1), was $threshold" }
        require(boost > 0f) { "boost must be positive, was $boost" }
        require(numThreads >= 1) { "numThreads must be at least 1" }
    }

    public companion object {
        /**
         * Maps the user's wake-word sensitivity, `0..1` with higher waking more easily, onto the detector.
         * `0.5` is the sherpa-onnx default (threshold 0.25, boost 1.5); `0` asks for threshold 0.4 and `1`
         * for threshold 0.1.
         */
        public fun forSensitivity(sensitivity: Float): KeywordSettings {
            val s = sensitivity.coerceIn(0f, 1f)
            return KeywordSettings(threshold = 0.40f - 0.30f * s, boost = 1.0f + 1.0f * s)
        }
    }
}

/**
 * Wake-word detection with a sherpa-onnx streaming keyword spotter (the zipformer KWS model).
 *
 * Feed it the 16 kHz frames of the shared microphone through [accept] or [detect]. It runs on one
 * thread; the model is about 5 MB and runs far faster than real time. It never opens the microphone
 * itself. The spotter keeps no audio on disk.
 *
 * Not thread safe for concurrent [accept] calls; the lock only protects against [close].
 *
 * @param modelDir the installed `wake` model: int8 (or fp32) encoder, decoder, joiner and `tokens.txt`.
 * @param keywordsFile where to write the placeholder keywords file. The native code insists that a
 *   keywords file exists even when keywords are given at run time. Must be writable.
 * @throws IllegalArgumentException if [modelDir] does not hold a keyword-spotting model.
 */
public class SherpaKeywordSpotter(
    modelDir: File,
    keywordsFile: File = File(modelDir, "pitcrew-keywords.txt"),
    settings: KeywordSettings = KeywordSettings(),
    keywords: List<WakeKeyword> = WakeKeyword.PITCREW,
) : AutoCloseable {
    private val lock = Any()
    private var spotter: KeywordSpotter? = null
    private var stream: OnlineStream? = null
    private val _detections = MutableSharedFlow<String>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Each detected keyword name, as it happens. Also returned by [accept]. */
    public val detections: SharedFlow<String> = _detections.asSharedFlow()

    init {
        require(keywords.isNotEmpty()) { "At least one keyword is needed" }
        val files = KwsModelFiles.detect(modelDir)
        keywordsFile.parentFile?.mkdirs()
        keywordsFile.writeText(keywords.first().line(settings) + "\n")
        val config = KeywordSpotterConfig(
            featConfig = FeatureConfig(sampleRate = MicRecorder.SAMPLE_RATE, featureDim = 80),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(files.encoder.path, files.decoder.path, files.joiner.path),
                tokens = files.tokens.path,
                numThreads = settings.numThreads,
                provider = "cpu",
                modelType = "zipformer2",
            ),
            maxActivePaths = 4,
            keywordsFile = keywordsFile.path,
            keywordsScore = settings.boost,
            keywordsThreshold = settings.threshold,
            numTrailingBlanks = settings.trailingBlanks,
        )
        val created = KeywordSpotter(assetManager = null, config = config)
        spotter = created
        stream = created.createStream(keywords.joinToString("/") { it.line(settings) })
    }

    /**
     * Feeds one frame. Returns the name of the keyword if it was just spoken, else null. After a
     * detection the stream is reset, so the next call starts clean.
     */
    public fun accept(frame: FloatArray): String? = synchronized(lock) {
        val s = spotter ?: return null
        val st = stream ?: return null
        st.acceptWaveform(frame, MicRecorder.SAMPLE_RATE)
        while (s.isReady(st)) {
            s.decode(st)
            val keyword = s.getResult(st).keyword
            if (keyword.isNotBlank()) {
                s.reset(st)
                _detections.tryEmit(keyword)
                return keyword
            }
        }
        null
    }

    /** Forgets buffered audio, for example after speech playback, so the tail of it cannot trigger. */
    public fun reset() {
        synchronized(lock) {
            val s = spotter ?: return
            stream?.let { s.reset(it) }
        }
    }

    /** Collects [frames] and emits the keyword names it hears. Ends when [frames] does. */
    public fun detect(frames: Flow<FloatArray>): Flow<String> = flow {
        frames.collect { frame -> accept(frame)?.let { emit(it) } }
    }

    override fun close() {
        synchronized(lock) {
            stream?.release()
            stream = null
            spotter?.release()
            spotter = null
        }
    }

    private companion object {
        fun WakeKeyword.line(settings: KeywordSettings): String = "$tokens :${settings.boost} #${settings.threshold} @$name"
    }
}

/** The files of a streaming zipformer keyword-spotting model. */
internal data class KwsModelFiles(val encoder: File, val decoder: File, val joiner: File, val tokens: File) {
    companion object {
        fun detect(dir: File): KwsModelFiles = detect(dir.list()?.toList().orEmpty()) { File(dir, it) }

        fun detect(names: Collection<String>, resolve: (String) -> File = ::File): KwsModelFiles {
            fun part(prefix: String): String? =
                names.sorted().firstOrNull { it.startsWith(prefix) && it.endsWith(".int8.onnx") }
                    ?: names.sorted().firstOrNull { it.startsWith(prefix) && it.endsWith(".onnx") && !it.endsWith(".int8.onnx") }
            val encoder = part("encoder")
            val decoder = part("decoder")
            val joiner = part("joiner")
            val tokens = names.firstOrNull { it == "tokens.txt" }
            require(encoder != null && decoder != null && joiner != null && tokens != null) {
                "Unsupported wake-word model: expected encoder*.onnx, decoder*.onnx, joiner*.onnx and tokens.txt, found ${names.sorted()}"
            }
            return KwsModelFiles(resolve(encoder), resolve(decoder), resolve(joiner), resolve(tokens))
        }
    }
}
