package dev.pitcrew.driving

import dev.pitcrew.core.assistant.AssistantState
import dev.pitcrew.core.assistant.PendingAction
import dev.pitcrew.driving.runtime.StatusText
import dev.pitcrew.driving.runtime.HeadsetButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusTextTest {
    @Test
    fun idleSaysWhatToSayWhenTheWakeWordIsOn() {
        assertEquals("Listening for 'Hey Pitcrew'", StatusText.of(AssistantState.Idle, wakeWordOn = true, micFailed = false))
        assertEquals("Ready. Tap Talk to speak", StatusText.of(AssistantState.Idle, wakeWordOn = false, micFailed = false))
    }

    @Test
    fun activeStatesAreNamedAndNeverCarryMessageText() {
        assertEquals("Speaking", StatusText.of(AssistantState.Speaking("Rahul says: secret"), true, false))
        val confirm = AssistantState.AwaitingConfirmation("Reply to Rahul: 'secret'. Send it?", PendingAction.SendReply("k", "a", "Rahul", "secret"))
        assertEquals("Waiting for yes or no", StatusText.of(confirm, true, false))
        assertEquals("Listening", StatusText.of(AssistantState.Listening(0.2f), true, false))
    }

    @Test
    fun aMicrophoneFailureOutranksEverything() {
        assertEquals("Microphone unavailable", StatusText.of(AssistantState.Idle, true, micFailed = true))
        assertEquals("Allow the microphone", StatusText.of(AssistantState.Error("Allow the microphone", false), true, false))
    }

    @Test
    fun theHeadsetKeysThatTalk() {
        assertTrue(HeadsetButton.isTalkKey(android.view.KeyEvent.KEYCODE_HEADSETHOOK))
        assertTrue(HeadsetButton.isTalkKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        assertFalse(HeadsetButton.isTalkKey(android.view.KeyEvent.KEYCODE_VOLUME_UP))
        assertFalse(HeadsetButton.isTalkKey(android.view.KeyEvent.KEYCODE_MEDIA_NEXT))
    }
}
