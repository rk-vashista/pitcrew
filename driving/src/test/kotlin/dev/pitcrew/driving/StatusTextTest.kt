package dev.pitcrew.driving

import dev.pitcrew.core.assistant.AssistantState
import dev.pitcrew.core.assistant.PendingAction
import dev.pitcrew.driving.runtime.SessionAction
import dev.pitcrew.driving.runtime.StatusText
import dev.pitcrew.driving.runtime.sessionActions
import dev.pitcrew.driving.runtime.HeadsetButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusTextTest {
    @Test
    fun idleSaysWhatToSayWhenTheWakeWordIsOn() {
        assertEquals("Listening for 'Hey Pitcrew'", StatusText.of(AssistantState.Idle, wakePhrase = "Hey Pitcrew", micFailed = false))
        assertEquals("Listening for 'OK Crew'", StatusText.of(AssistantState.Idle, wakePhrase = "OK Crew", micFailed = false))
        assertEquals("Ready. Tap Talk to speak", StatusText.of(AssistantState.Idle, wakePhrase = null, micFailed = false))
    }

    @Test
    fun activeStatesAreNamedAndNeverCarryMessageText() {
        assertEquals("Speaking", StatusText.of(AssistantState.Speaking("Rahul says: secret"), "Hey Pitcrew", false))
        val confirm = AssistantState.AwaitingConfirmation("Reply to Rahul: 'secret'. Send it?", PendingAction.SendReply("k", "a", "Rahul", "secret"))
        assertEquals("Waiting for yes or no", StatusText.of(confirm, "Hey Pitcrew", false))
        assertEquals("Listening", StatusText.of(AssistantState.Listening(0.2f), "Hey Pitcrew", false))
    }

    @Test
    fun aMicrophoneFailureOutranksEverything() {
        assertEquals("Microphone unavailable", StatusText.of(AssistantState.Idle, "Hey Pitcrew", micFailed = true))
        assertEquals("Allow the microphone", StatusText.of(AssistantState.Error("Allow the microphone", false), "Hey Pitcrew", false))
    }

    @Test
    fun duringACallTheNotificationSaysPitcrewIsNotListeningAndAFailureStillShows() {
        assertEquals("On a call. Pitcrew is not listening", StatusText.of(AssistantState.Idle, "Hey Pitcrew", micFailed = false, callActive = true))
        assertEquals("I couldn't end the call. Use your phone.", StatusText.of(AssistantState.Error("I couldn't end the call. Use your phone.", true), "Hey Pitcrew", false, callActive = true))
    }

    @Test
    fun theNotificationOffersEndCallInPlaceOfTalkOnlyDuringACall() {
        assertEquals(listOf(SessionAction.TALK, SessionAction.STOP), sessionActions(callActive = false))
        assertEquals(listOf(SessionAction.END_CALL, SessionAction.STOP), sessionActions(callActive = true))
    }

    @Test
    fun theHeadsetKeysThatTalk() {
        assertTrue(HeadsetButton.isTalkKey(android.view.KeyEvent.KEYCODE_HEADSETHOOK))
        assertTrue(HeadsetButton.isTalkKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        assertFalse(HeadsetButton.isTalkKey(android.view.KeyEvent.KEYCODE_VOLUME_UP))
        assertFalse(HeadsetButton.isTalkKey(android.view.KeyEvent.KEYCODE_MEDIA_NEXT))
    }
}
