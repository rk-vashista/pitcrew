package dev.pitcrew.runtime.sherpa

import dev.pitcrew.core.log.PitcrewLog
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import dev.pitcrew.core.Transcriber
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Speech to text with sherpa-onnx. The model family (NeMo transducer such as Parakeet, Moonshine v2,
 * Whisper or Moonshine v1) is detected from the files in the directory given to [load].
 *
 * All inference runs on [Dispatchers.Default]. Calls are serialised, since one recognizer
 * must not decode concurrently. Audio longer than 28 s is split at quiet points and the
 * pieces are joined, because Whisper silently drops everything after about 30 s.
 */
public class SherpaTranscriber(
    private val numThreads: Int = DEFAULT_THREADS,
) : Transcriber {
    private val recognizer = AtomicReference<NativeResource<OfflineRecognizer>?>(null)
    private val loadLock = Mutex()
    private val decodeLock = Mutex()

    override suspend fun load(modelDir: File) {
        withContext(Dispatchers.Default) {
            loadLock.withLock {
                val detected = AsrModelFiles.detect(modelDir)
                // A Parakeet downloaded before its vocabulary file came with it gets one made here.
                val files = if (detected is AsrModelFiles.NemoTransducer && detected.bpeVocab == null) {
                    detected.copy(bpeVocab = BpeVocab.derive(detected.tokens))
                } else {
                    detected
                }
                val started = System.nanoTime()
                // Command words can be favoured only with the vocabulary file; without it the decode stays greedy.
                val hotwords = (files as? AsrModelFiles.NemoTransducer)?.bpeVocab?.let { runCatching { Hotwords.write(modelDir) }.getOrNull() }
                val fresh = NativeResource(OfflineRecognizer(config = recognizerConfig(files, hotwords)), OfflineRecognizer::release)
                warmUp(fresh)
                PitcrewLog.i(TAG, "Loaded ${files::class.simpleName} model in ${(System.nanoTime() - started) / 1_000_000} ms")
                recognizer.getAndSet(fresh)?.close()
            }
        }
    }

    override suspend fun transcribe(pcm: FloatArray): String {
        if (pcm.isEmpty()) return ""
        return withContext(Dispatchers.Default) {
            decodeLock.withLock {
                val resource = checkNotNull(recognizer.get()) { "Call load() before transcribe()" }
                val parts = ArrayList<String>()
                for (chunk in AudioChunker.split(pcm)) {
                    currentCoroutineContext().ensureActive()
                    val text = resource.use { decode(it, chunk) }
                    if (text.isNotEmpty()) parts += text
                }
                parts.joinToString(" ")
            }
        }
    }

    override fun release() {
        recognizer.getAndSet(null)?.close()
    }

    /** One second of silence through the model, so the first real utterance does not pay for allocation (430-860 ms measured). */
    private fun warmUp(resource: NativeResource<OfflineRecognizer>) {
        try {
            resource.use { decode(it, FloatArray(SAMPLE_RATE)) }
        } catch (e: Exception) {
            PitcrewLog.w(TAG, "the warm-up decode failed", e)
        }
    }

    private fun decode(recognizer: OfflineRecognizer, chunk: FloatArray): String {
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(chunk, SAMPLE_RATE)
            recognizer.decode(stream)
            return recognizer.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    private fun recognizerConfig(files: AsrModelFiles, hotwords: File? = null): OfflineRecognizerConfig {
        val model = when (files) {
            is AsrModelFiles.Whisper -> OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(
                    encoder = files.encoder.path,
                    decoder = files.decoder.path,
                    language = "en",
                    task = "transcribe",
                    tailPaddings = WHISPER_TAIL_PADDINGS,
                ),
                tokens = files.tokens.path,
                modelType = "whisper",
            )
            is AsrModelFiles.NemoTransducer -> OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(
                    encoder = files.encoder.path,
                    decoder = files.decoder.path,
                    joiner = files.joiner.path,
                ),
                tokens = files.tokens.path,
                modelType = "nemo_transducer",
            )
            is AsrModelFiles.MoonshineV2 -> OfflineModelConfig(
                moonshine = OfflineMoonshineModelConfig(
                    encoder = files.encoder.path,
                    mergedDecoder = files.mergedDecoder.path,
                ),
                tokens = files.tokens.path,
            )
            is AsrModelFiles.Moonshine -> OfflineModelConfig(
                moonshine = OfflineMoonshineModelConfig(
                    preprocessor = files.preprocessor.path,
                    encoder = files.encoder.path,
                    uncachedDecoder = files.uncachedDecoder.path,
                    cachedDecoder = files.cachedDecoder.path,
                ),
                tokens = files.tokens.path,
            )
        }
        model.numThreads = numThreads
        model.provider = "cpu"
        val config = OfflineRecognizerConfig(featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80), modelConfig = model)
        val vocabulary = (files as? AsrModelFiles.NemoTransducer)?.bpeVocab
        if (hotwords != null && vocabulary != null) {
            model.modelingUnit = "bpe"
            model.bpeVocab = vocabulary.path
            config.decodingMethod = "modified_beam_search"
            config.maxActivePaths = BEAM
            config.hotwordsFile = hotwords.path
            config.hotwordsScore = Hotwords.SCORE
        }
        return config
    }

    public companion object {
        /** Threads used per inference session. */
        public const val DEFAULT_THREADS: Int = 2
        private const val SAMPLE_RATE = 16_000
        private const val WHISPER_TAIL_PADDINGS = 1000
        private const val BEAM = 4
        private const val TAG = PitcrewLog.SPEECH
    }
}
