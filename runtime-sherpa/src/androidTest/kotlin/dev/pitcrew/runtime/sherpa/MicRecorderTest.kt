package dev.pitcrew.runtime.sherpa

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Records for about half a second and discards the audio; only the frame shape is checked. */
@RunWith(AndroidJUnit4::class)
class MicRecorderTest {
    @get:Rule
    val permission: GrantPermissionRule = GrantPermissionRule.grant(android.Manifest.permission.RECORD_AUDIO)

    @Test
    fun deliversFramesOfTheRequestedSizeAndTracksLevel() = runBlocking {
        val recorder = MicRecorder(frameMillis = 50)

        val frames = recorder.startRecording().take(10).toList()

        assertEquals(10, frames.size)
        assertTrue(frames.all { it.size == 800 })
        assertTrue(frames.all { frame -> frame.all { it in -1f..1f } })
        assertEquals("level resets once recording ends", 0f, recorder.level.value, 0f)
    }
}
