package dev.pitcrew.driving.engine

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import dev.pitcrew.core.log.PitcrewLog

/** What Android says about one recording that is running: [source] is the `MediaRecorder.AudioSource`, or -1 when it is not shown to this app. */
internal data class RecordingView(val source: Int, val silenced: Boolean, val deviceType: Int?, val sampleRate: Int)

/** Looks at what the system makes of the recordings, at the moment a capture begins and ends. Debug builds only do anything. */
internal fun interface RecordingProbe {
    fun snapshot(label: String)

    companion object {
        val None = RecordingProbe { }
    }
}

/**
 * Debug builds only: asks Android, through an `AudioRecordingCallback`, whether the system has silenced a recording
 * (`isClientSilenced`, which is what happens to a third-party recorder during a call or when another app holds the microphone
 * with privacy priority), which source and which input device it was given. It answers the question the exactly-zero frames
 * only hint at: the frames say the audio was empty, this says the system did it, and to whom.
 *
 * Registered for the whole session, so the call microphone probe is covered too, and read once more where a capture begins
 * and ends ([snapshot]). Other apps' recordings may be listed too, and how much Android hides about them is not verified here,
 * so do not assume a line is this app's own recorder while a call is up. Nothing is kept or sent anywhere, only logged, and only numbers and the names of source and device types.
 */
internal class AudioRecordingDiagnostics(
    private val audio: AudioManager,
    private val enabled: () -> Boolean = { PitcrewLog.debug },
) : RecordingProbe {
    private val callback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
            PitcrewLog.i(PitcrewLog.MIC, "recordings changed: ${RecordingViewText.describe(configs.map(::viewOf))}")
        }
    }
    private var registered = false

    @Synchronized
    fun start() {
        if (!enabled() || registered) return
        try {
            audio.registerAudioRecordingCallback(callback, Handler(Looper.getMainLooper()))
            registered = true
        } catch (e: RuntimeException) {
            PitcrewLog.w(PitcrewLog.MIC, "could not watch the recordings", e)
        }
    }

    @Synchronized
    fun stop() {
        if (!registered) return
        registered = false
        try {
            audio.unregisterAudioRecordingCallback(callback)
        } catch (e: RuntimeException) {
            PitcrewLog.w(PitcrewLog.MIC, "could not stop watching the recordings", e)
        }
    }

    override fun snapshot(label: String) {
        if (!enabled()) return
        try {
            PitcrewLog.i(PitcrewLog.MIC, "recordings at $label: ${RecordingViewText.describe(audio.activeRecordingConfigurations.map(::viewOf))}")
        } catch (e: RuntimeException) {
            PitcrewLog.w(PitcrewLog.MIC, "could not read the recordings at $label", e)
        }
    }

    private fun viewOf(config: AudioRecordingConfiguration) = RecordingView(
        source = config.clientAudioSource,
        silenced = config.isClientSilenced,
        deviceType = config.audioDevice?.type,
        sampleRate = config.clientFormat.sampleRate,
    )
}

/** The words for [RecordingView]s, so the log reads without a table of constants. */
internal object RecordingViewText {
    fun describe(views: List<RecordingView>): String {
        if (views.isEmpty()) return "none"
        val parts = views.joinToString("; ") { v ->
            "source ${sourceName(v.source)}, ${if (v.silenced) "SILENCED by the system" else "not silenced"}, device ${deviceName(v.deviceType)}, ${v.sampleRate} Hz"
        }
        return "${views.size} active: $parts"
    }

    fun sourceName(source: Int): String = when (source) {
        MediaRecorder.AudioSource.MIC -> "MIC"
        MediaRecorder.AudioSource.VOICE_RECOGNITION -> "VOICE_RECOGNITION"
        MediaRecorder.AudioSource.VOICE_COMMUNICATION -> "VOICE_COMMUNICATION"
        MediaRecorder.AudioSource.CAMCORDER -> "CAMCORDER"
        MediaRecorder.AudioSource.UNPROCESSED -> "UNPROCESSED"
        MediaRecorder.AudioSource.VOICE_PERFORMANCE -> "VOICE_PERFORMANCE"
        MediaRecorder.AudioSource.VOICE_UPLINK -> "VOICE_UPLINK"
        MediaRecorder.AudioSource.VOICE_DOWNLINK -> "VOICE_DOWNLINK"
        MediaRecorder.AudioSource.VOICE_CALL -> "VOICE_CALL"
        MediaRecorder.AudioSource.DEFAULT -> "DEFAULT"
        else -> if (source < 0) "hidden" else "other($source)"
    }

    fun deviceName(type: Int?): String = when (type) {
        null -> "hidden"
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> "built-in microphone"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth SCO"
        AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth LE headset"
        AudioDeviceInfo.TYPE_BLE_BROADCAST -> "Bluetooth LE broadcast"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "wired headset"
        AudioDeviceInfo.TYPE_USB_DEVICE -> "USB device"
        AudioDeviceInfo.TYPE_USB_HEADSET -> "USB headset"
        AudioDeviceInfo.TYPE_TELEPHONY -> "telephony"
        AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> "remote submix"
        else -> "type $type"
    }
}
