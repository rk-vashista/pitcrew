package dev.pitcrew.driving

import dev.pitcrew.driving.service.StartDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StartDecisionTest {
    @Test
    fun withTheMicrophoneASessionMayStart() = assertNull(StartDecision.refusal(microphoneGranted = true, alreadyActive = false))

    @Test
    fun withoutTheMicrophoneItIsRefusedWithAClearMessage() {
        assertEquals(StartDecision.MIC_DENIED, StartDecision.refusal(microphoneGranted = false, alreadyActive = false))
    }

    @Test
    fun anActiveSessionIsNeverRefused() = assertNull(StartDecision.refusal(microphoneGranted = false, alreadyActive = true))
}
