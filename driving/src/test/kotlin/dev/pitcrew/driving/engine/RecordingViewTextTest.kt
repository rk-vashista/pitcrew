package dev.pitcrew.driving.engine

import android.media.AudioDeviceInfo
import android.media.MediaRecorder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingViewTextTest {
    @Test
    fun noRecordingsIsSaidPlainly() {
        assertEquals("none", RecordingViewText.describe(emptyList()))
    }

    @Test
    fun anOwnRecordingNamesItsSourceItsDeviceAndWhetherTheSystemSilencedIt() {
        val live = RecordingView(MediaRecorder.AudioSource.VOICE_RECOGNITION, silenced = false, deviceType = AudioDeviceInfo.TYPE_BUILTIN_MIC, sampleRate = 16_000)
        assertEquals("1 active: source VOICE_RECOGNITION, not silenced, device built-in microphone, 16000 Hz", RecordingViewText.describe(listOf(live)))

        val silenced = live.copy(silenced = true, deviceType = AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        val text = RecordingViewText.describe(listOf(silenced))
        assertTrue(text, "SILENCED by the system" in text)
        assertTrue(text, "Bluetooth SCO" in text)
    }

    @Test
    fun anotherAppsRecordingIsShownWithoutSourceOrDeviceAndNothingElseAboutIt() {
        val other = RecordingView(source = -1, silenced = false, deviceType = null, sampleRate = 48_000)
        val text = RecordingViewText.describe(listOf(other))
        assertEquals("1 active: source hidden, not silenced, device hidden, 48000 Hz", text)
        assertFalse(text.contains("package"))
    }

    @Test
    fun severalRecordingsAreAllListed() {
        val a = RecordingView(MediaRecorder.AudioSource.MIC, false, AudioDeviceInfo.TYPE_BUILTIN_MIC, 16_000)
        val b = RecordingView(-1, true, null, 44_100)
        val text = RecordingViewText.describe(listOf(a, b))
        assertTrue(text.startsWith("2 active: "))
        assertEquals(1, Regex("SILENCED").findAll(text).count())
    }
}
