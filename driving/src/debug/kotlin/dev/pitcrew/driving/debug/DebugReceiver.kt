package dev.pitcrew.driving.debug

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import dev.pitcrew.core.log.PitcrewLog
import dev.pitcrew.driving.drivingControllerOrNull
import dev.pitcrew.driving.engine.CallMicProbe
import dev.pitcrew.driving.engine.DebugUtteranceStore
import dev.pitcrew.driving.engine.TestHooks
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val TAG = PitcrewLog.DEBUG

/**
 * Debug-only control from adb. None of this exists in a release build.
 *
 * ```
 * adb shell am start -n <package>/dev.pitcrew.driving.debug.DebugStartActivity            # start driving mode
 * adb shell am start -n <package>/dev.pitcrew.driving.debug.DebugStartActivity --es mode stop
 * adb shell am broadcast -a dev.pitcrew.debug.SAY --es text "read my messages"            # same as speaking it
 * adb shell am broadcast -a dev.pitcrew.debug.WAKE                                        # as if "Hey Pitcrew" was heard
 * adb shell am broadcast -a dev.pitcrew.debug.WAV --es path /sdcard/Android/data/<package>/files/cmd.wav
 * adb shell am broadcast -a dev.pitcrew.debug.STATUS                                      # state to logcat, tag PitcrewDebug
 * adb shell am broadcast -a dev.pitcrew.debug.TRANSCRIPTS                                 # the last things you said (60 are kept), to logcat
 * adb shell am broadcast -a dev.pitcrew.debug.STOP
 * adb shell am broadcast -a dev.pitcrew.debug.LOGPATH                                     # where the rotating debug log is (also in the result data)
 * adb shell am broadcast -a dev.pitcrew.debug.EVAL_START --es label run1                   # recording session: every command's WAV and transcript, numbered, and every wake burst judged
 * adb shell am broadcast -a dev.pitcrew.debug.EVAL_START --es label run1 --ez bursts false   # the same without the wake bursts (they may hold other people's voices)
 * adb shell am broadcast -a dev.pitcrew.debug.EVAL_MARK --es text "script line 7"          # put a line of your script into the session's index
 * adb shell am broadcast -a dev.pitcrew.debug.EVAL_STOP                                    # end it (the folder is in the result data and the log)
 * adb pull /sdcard/Android/data/<package>/files/debug-eval/run1                            # index.tsv, 001.wav, 001.txt, ...; bursts.tsv, burst-001.wav, burst-001.txt, ...
 * adb shell am broadcast -a dev.pitcrew.debug.RECORDINGS_DELETE --es label run1            # delete one recording session (stops it first if it is running)
 * adb shell am broadcast -a dev.pitcrew.debug.RECORDINGS_DELETE --ez all true              # delete every recording session and the rolling utterances folder
 * adb shell am broadcast -a dev.pitcrew.debug.KEEP --ei count 100                          # how many utterances the rolling folder keeps (default 60)
 * adb shell am broadcast -a dev.pitcrew.debug.CALL_MIC_PROBE --ez on false                 # stop the 3 s microphone check made when a call goes off hook
 * adb pull /sdcard/Android/data/<package>/files/debug-log                                  # the log itself: pitcrew.log and pitcrew.log.1
 * adb pull /sdcard/Android/data/<package>/files/debug-utterances                          # the WAVs and transcripts behind TRANSCRIPTS
 * ```
 *
 * Add `-p <package>` to a broadcast if Android reports it was not delivered. `WAV` loads a 16 kHz mono 16-bit
 * file as the next utterance (the next listen, from the wake word, a talk press or a follow-up, uses it
 * instead of the microphone); follow it with `WAKE`.
 * The log shows lengths and states only, never what was said. Recordings stay in the app's own external files folder, are never
 * logged or uploaded, and are removed by `RECORDINGS_DELETE` (or by uninstalling the app).
 */
public class DebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == "dev.pitcrew.debug.LOGPATH") {
            reportLogPath(context)
            return
        }
        val controller = drivingControllerOrNull()
        if (controller == null) {
            PitcrewLog.w(TAG, "no driving controller yet: the app must create it in Application.onCreate")
            return
        }
        val session = controller.sessionForDebug
        when (intent.action) {
            "dev.pitcrew.debug.SAY" -> {
                val text = intent.getStringExtra("text").orEmpty()
                PitcrewLog.d(TAG, "say: ${text.length} characters")
                session.submitText(text)
            }
            "dev.pitcrew.debug.WAKE" -> {
                PitcrewLog.d(TAG, "simulated wake word, acceptsWake=${session.acceptsWake}")
                session.onWake()
            }
            "dev.pitcrew.debug.WAV" -> {
                val file = File(intent.getStringExtra("path").orEmpty())
                val read = runCatching { readWav(file) }
                val pcm = read.getOrNull()
                if (pcm == null) {
                    PitcrewLog.w(TAG, "could not read a 16 kHz mono 16-bit WAV from the given path", read.exceptionOrNull())
                } else {
                    TestHooks.nextUtterance = pcm
                    PitcrewLog.d(TAG, "next utterance loaded: ${pcm.size / 16_000f} s")
                }
            }
            "dev.pitcrew.debug.STATUS" -> {
                val crew = session.crewStatus.value
                PitcrewLog.d(
                    TAG,
                    "status: active=${controller.active.value} state=${session.state.value::class.simpleName} " +
                        "listener=${crew.listener.state} thinker=${crew.thinker.state} voice=${crew.voice.state} " +
                        "turns=${session.transcript.value.size} timing=${session.lastTiming}",
                )
            }
            "dev.pitcrew.debug.TRANSCRIPTS" -> {
                // Only what the user said into the microphone; the session's own transcript also holds other people's messages.
                val saved = controller.utterancesForDebug.latest()
                PitcrewLog.i(TAG, "${saved.size} saved utterances, newest first")
                saved.forEachIndexed { i, (file, text) -> PitcrewLog.i(TAG, "utterance ${i + 1}: ${file.name} -> \"$text\"") }
            }
            "dev.pitcrew.debug.STOP" -> controller.stopDriving()
            "dev.pitcrew.debug.EVAL_START" -> {
                val bursts = intent.getBooleanExtra("bursts", true)
                val dir = controller.utterancesForDebug.startEval(
                    intent.getStringExtra("label"),
                    bursts = bursts,
                    maxBursts = intent.getIntExtra("maxBursts", DebugUtteranceStore.BURST_CAP),
                )
                report(if (dir == null) "could not start a recording session" else "recording session: ${dir.absolutePath} (wake bursts ${if (bursts) "on" else "off"})")
            }
            "dev.pitcrew.debug.EVAL_STOP" -> {
                val result = controller.utterancesForDebug.stopEval()
                report(
                    if (result == null) {
                        "no recording session was running"
                    } else {
                        "recording session saved: ${result.count} utterances and ${result.bursts} wake bursts in ${result.directory.absolutePath}"
                    },
                )
            }
            "dev.pitcrew.debug.RECORDINGS_DELETE" -> {
                val result = controller.utterancesForDebug.delete(intent.getStringExtra("label"), all = intent.getBooleanExtra("all", false))
                report(
                    if (result == null) {
                        "nothing deleted: give --es label <session> or --ez all true"
                    } else {
                        "deleted ${result.folders} recording sessions and ${result.files} files"
                    },
                )
            }
            "dev.pitcrew.debug.EVAL_MARK" -> controller.utterancesForDebug.mark(intent.getStringExtra("text").orEmpty())
            "dev.pitcrew.debug.KEEP" -> {
                controller.utterancesForDebug.keep = intent.getIntExtra("count", DebugUtteranceStore.KEEP)
                report("the rolling folder keeps ${controller.utterancesForDebug.keep} utterances")
            }
            "dev.pitcrew.debug.CALL_MIC_PROBE" -> {
                CallMicProbe.on = intent.getBooleanExtra("on", true)
                report("call microphone probe ${if (CallMicProbe.on) "on" else "off"}")
            }
        }
    }

    private fun report(text: String) {
        PitcrewLog.i(TAG, text)
        if (isOrderedBroadcast) setResult(Activity.RESULT_OK, text, null)
    }

    private fun reportLogPath(context: Context) {
        val dir = runCatching { context.getExternalFilesDir("debug-log") }.getOrNull()
        val files = dir?.listFiles()?.sortedBy { it.name }.orEmpty()
        val text = if (dir == null) "no external files directory" else "${dir.absolutePath} " + files.joinToString(" ") { "${it.name}=${it.length()}" }
        PitcrewLog.i(TAG, "debug log: $text")
        if (isOrderedBroadcast) setResult(Activity.RESULT_OK, text, null)
    }

    private fun readWav(file: File): FloatArray {
        val bytes = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        require(bytes.getInt(24) == 16_000 && bytes.getShort(22).toInt() == 1 && bytes.getShort(34).toInt() == 16) { "format" }
        var pos = 12
        while (pos + 8 <= bytes.limit()) {
            val id = String(bytes.array(), pos, 4)
            val len = bytes.getInt(pos + 4)
            if (id == "data") {
                val n = minOf(len, bytes.limit() - pos - 8) / 2
                return FloatArray(n) { bytes.getShort(pos + 8 + it * 2) / 32768f }
            }
            pos += 8 + len + (len and 1)
        }
        error("no data chunk")
    }
}

/** Starts or stops driving mode from adb, from a visible (if invisible-looking) activity. */
public class DebugStartActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val controller = drivingControllerOrNull()
        when (intent.getStringExtra("mode")) {
            "stop" -> controller?.stopDriving()
            else -> controller?.startDriving()
        }
        PitcrewLog.i(PitcrewLog.UI, "debug start activity: ${intent.getStringExtra("mode") ?: "start"}")
        PitcrewLog.d(TAG, "debug start activity: mode=${intent.getStringExtra("mode") ?: "start"} controller=${controller != null}")
        finish()
    }
}
