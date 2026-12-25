package dev.pitcrew.driving.engine

import android.content.Context
import dev.pitcrew.core.log.PitcrewLog
import dev.pitcrew.driving.session.UtteranceSink
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Debug builds only: keeps the last [keep] captured utterances (60 unless told otherwise) as 16 kHz mono WAV files, each with a
 * `.txt` beside it holding the transcript, so recognition quality can be judged by ear. The files are in
 * `getExternalFilesDir("debug-utterances")`, which `adb pull` can reach:
 *
 * ```
 * adb pull /sdcard/Android/data/dev.pitcrew.app/files/debug-utterances
 * ```
 *
 * Beside the transcript, the file collects what became of the utterance: the lines of the turn trace (what it was routed
 * to, what was done, what was said), added by [annotate].
 *
 * **Recording session.** [startEval] switches to a mode for scripted ground-truth tests: from then on every utterance goes to its own
 * folder under `debug-eval/<label>/` as `001.wav` and `001.txt`, numbered in order and never pruned, with an `index.tsv`
 * (sequence, time, length, transcript) and [mark]s from the person running the script. [stopEval] ends it.
 *
 * It records only what the user said into the microphone, never a message from somebody else. In a
 * release build ([PitcrewLog.debug] false) nothing does anything and no file is written.
 *
 * @param directory where the rolling files go, or null when there is no external storage.
 * @param evalRoot where recording sessions go, or null.
 */
internal class DebugUtteranceStore(
    private val directory: () -> File?,
    private val enabled: () -> Boolean = { PitcrewLog.debug },
    private val scope: CoroutineScope = defaultScope(),
    keep: Int = KEEP,
    private val now: () -> Long = System::currentTimeMillis,
    private val evalRoot: () -> File? = { null },
) : UtteranceSink {
    constructor(context: Context) : this(
        directory = { context.applicationContext.getExternalFilesDir(FOLDER) },
        evalRoot = { context.applicationContext.getExternalFilesDir(EVAL_FOLDER) },
    )

    private val lock = Any()
    private var counter = 0

    /** How many utterances the rolling folder keeps. Raise it for a long test. */
    @Volatile
    var keep: Int = keep
        set(value) {
            field = value.coerceAtLeast(1)
        }

    // The recording session in progress, if any. Guarded by [lock].
    private var evalDir: File? = null
    private var evalSeq = 0
    private var lastText: File? = null

    /** True while a recording session runs. */
    val evaluating: Boolean get() = synchronized(lock) { evalDir != null }

    override fun record(pcm: FloatArray, transcript: String) {
        if (!enabled() || pcm.isEmpty()) return
        val copy = pcm.copyOf()
        val stamp = now()
        scope.launch { if (evaluating) writeEval(copy, transcript, stamp) else write(copy, transcript, stamp) }
    }

    override fun annotate(note: String) {
        if (!enabled()) return
        scope.launch {
            synchronized(lock) {
                val target = lastText ?: return@synchronized
                try {
                    target.appendText("$note\n")
                } catch (e: Exception) {
                    PitcrewLog.w(PitcrewLog.SPEECH, "could not annotate a debug utterance", e)
                }
            }
        }
    }

    override fun nextTurn() {
        if (!enabled()) return
        // On the same single thread as record and annotate, so it lands after the notes of the turn that is over.
        scope.launch { synchronized(lock) { lastText = null } }
    }

    /** Writes one utterance and prunes the old ones. Returns the WAV file, or null if nothing could be written. */
    fun write(pcm: FloatArray, transcript: String, timestamp: Long): File? {
        val dir = directory() ?: return null
        return synchronized(lock) {
            try {
                dir.mkdirs()
                val name = "utt-${SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date(timestamp))}-${counter++ % 100}"
                val wav = File(dir, "$name.wav")
                wav.writeBytes(Wav.encode(pcm))
                val text = File(dir, "$name.txt")
                text.writeText(
                    "${transcript.ifBlank { "(nothing recognized)" }}\nduration=${"%.2f".format(pcm.size / Wav.SAMPLE_RATE.toFloat())}s\n",
                )
                lastText = text
                prune(dir)
                wav
            } catch (e: Exception) {
                PitcrewLog.w(PitcrewLog.SPEECH, "could not save a debug utterance", e)
                null
            }
        }
    }

    /** The saved utterances, newest first: the WAV file and its transcript. */
    fun latest(): List<Pair<File, String>> {
        val dir = directory() ?: return emptyList()
        return dir.listFiles { f -> f.extension == "wav" }.orEmpty().sortedByDescending { it.name }.map { wav ->
            wav to File(dir, wav.nameWithoutExtension + ".txt").takeIf { it.exists() }?.readText()?.lines()?.firstOrNull().orEmpty()
        }
    }

    private fun prune(dir: File) {
        val all = dir.listFiles { f -> f.extension == "wav" }.orEmpty().sortedByDescending { it.name }
        all.drop(keep).forEach {
            it.delete()
            File(dir, it.nameWithoutExtension + ".txt").delete()
        }
    }

    // ------------------------------------------------------------------ recording session

    /** What a finished recording session left behind. */
    data class EvalResult(val directory: File, val count: Int)

    /**
     * Begins a recording session in a folder named [label] (or the time), and returns it, or null when there is no external
     * storage or the store is off. A session already running is ended first.
     */
    fun startEval(label: String?): File? {
        if (!enabled()) return null
        val root = evalRoot() ?: return null
        val name = label?.trim()?.replace(Regex("""[^A-Za-z0-9._-]+"""), "_")?.takeIf { it.isNotEmpty() }
            ?: SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now()))
        return synchronized(lock) {
            try {
                val dir = File(root, name)
                dir.mkdirs()
                evalDir = dir
                evalSeq = File(dir, INDEX).takeIf { it.exists() }?.readLines()?.count { !it.startsWith("MARK") } ?: 0
                lastText = null
                PitcrewLog.i(PitcrewLog.DEBUG, "recording session started: ${dir.absolutePath}")
                dir
            } catch (e: Exception) {
                PitcrewLog.w(PitcrewLog.SPEECH, "could not start a recording session", e)
                null
            }
        }
    }

    /** Ends the recording session. Null when none was running. */
    fun stopEval(): EvalResult? = synchronized(lock) {
        val dir = evalDir ?: return null
        evalDir = null
        lastText = null
        PitcrewLog.i(PitcrewLog.DEBUG, "recording session stopped: $evalSeq utterances in ${dir.absolutePath}")
        EvalResult(dir, evalSeq)
    }

    /** Puts a line of the script into the session's index, between the utterances around it. */
    fun mark(text: String) {
        scope.launch {
            synchronized(lock) {
                val dir = evalDir ?: return@synchronized
                try {
                    File(dir, INDEX).appendText("MARK\t${now()}\t${text.replace('\n', ' ').replace('\t', ' ')}\n")
                } catch (e: Exception) {
                    PitcrewLog.w(PitcrewLog.SPEECH, "could not write a mark", e)
                }
            }
        }
    }

    /** Writes one utterance of the recording session as the next numbered pair. Returns the WAV, or null if there is no session. */
    fun writeEval(pcm: FloatArray, transcript: String, timestamp: Long): File? = synchronized(lock) {
        val dir = evalDir ?: return null
        try {
            val seq = ++evalSeq
            val name = "%03d".format(seq)
            val seconds = "%.2f".format(pcm.size / Wav.SAMPLE_RATE.toFloat())
            val wav = File(dir, "$name.wav")
            wav.writeBytes(Wav.encode(pcm))
            val text = File(dir, "$name.txt")
            text.writeText(
                "${transcript.ifBlank { "(nothing recognized)" }}\nduration=${seconds}s\n" +
                    "time=${SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date(timestamp))}\nsequence=$seq\n",
            )
            lastText = text
            File(dir, INDEX).appendText("$seq\t$timestamp\t${seconds}\t${transcript.ifBlank { "(nothing recognized)" }.replace('\n', ' ').replace('\t', ' ')}\n")
            wav
        } catch (e: Exception) {
            PitcrewLog.w(PitcrewLog.SPEECH, "could not save a recorded utterance", e)
            null
        }
    }

    companion object {
        const val FOLDER = "debug-utterances"
        const val EVAL_FOLDER = "debug-eval"
        const val INDEX = "index.tsv"

        /** How many utterances the rolling folder keeps. Enough for a scripted run of a few dozen. */
        const val KEEP = 60

        // One thread, so a line added to an utterance's notes always lands after the utterance was written.
        @OptIn(ExperimentalCoroutinesApi::class)
        private fun defaultScope() = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    }
}

/** Minimal 16-bit PCM WAV encoding. */
internal object Wav {
    const val SAMPLE_RATE = 16_000

    fun encode(pcm: FloatArray, sampleRate: Int = SAMPLE_RATE): ByteArray {
        val dataBytes = pcm.size * 2
        val out = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray()).putInt(36 + dataBytes).put("WAVE".toByteArray())
        out.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(sampleRate).putInt(sampleRate * 2).putShort(2).putShort(16)
        out.put("data".toByteArray()).putInt(dataBytes)
        for (sample in pcm) out.putShort((sample.coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort())
        return out.array()
    }
}
