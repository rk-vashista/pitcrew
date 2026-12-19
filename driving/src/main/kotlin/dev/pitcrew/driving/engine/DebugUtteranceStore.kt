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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Debug builds only: keeps the last [keep] captured utterances as 16 kHz mono WAV files, each with a
 * `.txt` beside it holding the transcript, so recognition quality can be judged by ear. The files are in
 * `getExternalFilesDir("debug-utterances")`, which `adb pull` can reach:
 *
 * ```
 * adb pull /sdcard/Android/data/dev.pitcrew.app/files/debug-utterances
 * ```
 *
 * It records only what the user said into the microphone, never a message from somebody else. In a
 * release build ([PitcrewLog.debug] false) [record] does nothing and no file is written.
 *
 * @param directory where the files go, or null when there is no external storage.
 */
internal class DebugUtteranceStore(
    private val directory: () -> File?,
    private val enabled: () -> Boolean = { PitcrewLog.debug },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val keep: Int = KEEP,
    private val now: () -> Long = System::currentTimeMillis,
) : UtteranceSink {
    constructor(context: Context) : this(directory = { context.applicationContext.getExternalFilesDir(FOLDER) })

    private val lock = Any()
    private var counter = 0

    override fun record(pcm: FloatArray, transcript: String) {
        if (!enabled() || pcm.isEmpty()) return
        val copy = pcm.copyOf()
        val stamp = now()
        scope.launch { write(copy, transcript, stamp) }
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
                File(dir, "$name.txt").writeText(
                    "${transcript.ifBlank { "(nothing recognized)" }}\nduration=${"%.2f".format(pcm.size / Wav.SAMPLE_RATE.toFloat())}s\n",
                )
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

    companion object {
        const val FOLDER = "debug-utterances"
        const val KEEP = 5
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
