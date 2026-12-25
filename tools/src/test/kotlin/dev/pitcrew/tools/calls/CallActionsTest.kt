package dev.pitcrew.tools.calls

import dev.pitcrew.core.tools.CallPhase
import dev.pitcrew.core.tools.FailureReason
import dev.pitcrew.core.tools.ToolResult
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The answer and decline chains against a scripted phone: what each method does to the call state, and when. Virtual
 * time, so "within 1.5 s" is exact.
 */
class CallActionsTest {
    /** A phone whose call state follows a script of "after this method ran, the state becomes X after N ms". */
    private class FakePhone(val test: TestScope) : CallControls {
        var state = CallPhase.RINGING
        var permission = true
        var acceptReturns = true
        var endReturns = true
        var answerNotification = NotificationOutcome.NO_ACTION
        var declineNotification = NotificationOutcome.NO_ACTION
        var hangUpNotification = NotificationOutcome.NO_ACTION
        var onNotificationHangUp: Pair<CallPhase, Long>? = null

        /** What a method does to the call state: to which state, and how long afterwards (null: nothing happens). */
        var onAccept: Pair<CallPhase, Long>? = null
        var onEnd: Pair<CallPhase, Long>? = null
        var onNotificationAnswer: Pair<CallPhase, Long>? = null
        var onNotificationDecline: Pair<CallPhase, Long>? = null

        /** The caller gives up this long after the start, if set. */
        var callerGivesUpAt: Long? = null

        val steps = mutableListOf<String>()
        private var changeAt: Long? = null
        private var changeTo = CallPhase.RINGING

        private fun schedule(effect: Pair<CallPhase, Long>?) {
            if (effect != null) {
                changeTo = effect.first
                changeAt = test.currentTime + effect.second
            }
        }

        override fun hasAnswerPermission() = permission

        override suspend fun phase(): CallPhase {
            val gives = callerGivesUpAt
            if (gives != null && test.currentTime >= gives && state == CallPhase.RINGING) state = CallPhase.IDLE
            val at = changeAt
            if (at != null && test.currentTime >= at) {
                state = changeTo
                changeAt = null
            }
            return state
        }

        override fun acceptRingingCall(): Boolean {
            steps += "accept"
            schedule(onAccept)
            return acceptReturns
        }

        override fun endCall(): Boolean {
            steps += "end"
            schedule(onEnd)
            return endReturns
        }

        override fun answerFromNotification(): NotificationOutcome {
            steps += "notification-answer"
            schedule(onNotificationAnswer)
            return answerNotification
        }

        override fun hangUpFromNotification(): NotificationOutcome {
            steps += "notification-hangup"
            schedule(onNotificationHangUp)
            return hangUpNotification
        }

        override fun declineFromNotification(): NotificationOutcome {
            steps += "notification-decline"
            schedule(onNotificationDecline)
            return declineNotification
        }
    }

    private val log = mutableListOf<String>()

    private fun TestScope.chain(phone: FakePhone) = CallActions(phone, { log += it })

    // ------------------------------------------------------------------ answering

    @Test
    fun acceptRingingCallIsTheFirstMethodAndAVerifiedOffHookIsASuccess() = runTest {
        val phone = FakePhone(this).apply { onAccept = CallPhase.OFFHOOK to 300 }

        val result = chain(phone).answer()

        assertEquals(ToolResult.Success, result)
        assertEquals(listOf("accept"), phone.steps)
        assertTrue("the first method is logged", log.any { it.contains("step 1 acceptRingingCall -> true") })
        assertTrue("the verification is logged", log.any { it.contains("verified") })
        assertTrue("took no longer than the verification window: $currentTime", currentTime <= 1_500)
    }

    @Test
    fun anAcceptThatChangesNothingFallsThroughToTheNotificationAnswerAfterOneAndAHalfSeconds() = runTest {
        val phone = FakePhone(this).apply {
            onAccept = null // returns true, does nothing: the failure seen on the phone
            answerNotification = NotificationOutcome.SENT
            onNotificationAnswer = CallPhase.OFFHOOK to 400
        }

        val result = chain(phone).answer()

        assertEquals(ToolResult.Success, result)
        assertEquals(listOf("accept", "notification-answer"), phone.steps)
        assertTrue("waited the whole window before trying the second way: $currentTime", currentTime in 1_500..2_300)
        assertTrue(log.any { it.contains("step 1 did not take the call") })
        assertTrue(log.any { it.contains("step 2 verified") })
    }

    @Test
    fun anAcceptThatThrowsOrIsRefusedGoesStraightToTheNotification() = runTest {
        val phone = FakePhone(this).apply {
            acceptReturns = false
            answerNotification = NotificationOutcome.SENT
            onNotificationAnswer = CallPhase.OFFHOOK to 100
        }

        assertEquals(ToolResult.Success, chain(phone).answer())
        assertEquals(listOf("accept", "notification-answer"), phone.steps)
        assertTrue("no verification wait for a refused accept: $currentTime", currentTime < 500)
    }

    @Test
    fun withoutTheAnswerPermissionOnlyTheNotificationIsTried() = runTest {
        val phone = FakePhone(this).apply {
            permission = false
            answerNotification = NotificationOutcome.SENT
            onNotificationAnswer = CallPhase.OFFHOOK to 100
        }

        assertEquals(ToolResult.Success, chain(phone).answer())
        assertEquals(listOf("notification-answer"), phone.steps)
        assertTrue(log.any { it.contains("step 1 skipped") })
    }

    @Test
    fun whenNothingWorksTheResultSaysNoMethodTookTheCall() = runTest {
        val phone = FakePhone(this).apply { answerNotification = NotificationOutcome.SENT }

        val result = chain(phone).answer() as ToolResult.Failure

        assertEquals(FailureReason.NOT_SUPPORTED, result.reason)
        assertEquals(listOf("accept", "notification-answer"), phone.steps)
        assertTrue(log.any { it.contains("step 3 giving up") })
    }

    @Test
    fun noNotificationActionAndNoPermissionIsAPermissionProblem() = runTest {
        val phone = FakePhone(this).apply { permission = false }

        val result = chain(phone).answer() as ToolResult.Failure

        assertEquals(FailureReason.PERMISSION_MISSING, result.reason)
    }

    @Test
    fun aBrokenNotificationActionIsNotSupportedNotAPermissionProblem() = runTest {
        val phone = FakePhone(this).apply { answerNotification = NotificationOutcome.FAILED }

        assertEquals(FailureReason.NOT_SUPPORTED, (chain(phone).answer() as ToolResult.Failure).reason)
    }

    @Test
    fun nothingRingingIsNotFoundAndNothingIsPressed() = runTest {
        val phone = FakePhone(this).apply { state = CallPhase.IDLE }

        val result = chain(phone).answer() as ToolResult.Failure

        assertEquals(FailureReason.NOT_FOUND, result.reason)
        assertTrue(phone.steps.isEmpty())
    }

    @Test
    fun aCallThatIsAlreadyAnsweredIsASuccessWithoutPressingAnything() = runTest {
        val phone = FakePhone(this).apply { state = CallPhase.OFFHOOK }

        assertEquals(ToolResult.Success, chain(phone).answer())
        assertTrue(phone.steps.isEmpty())
    }

    @Test
    fun aCallerWhoHangsUpMidWayIsReportedAndNoFurtherMethodIsTried() = runTest {
        val phone = FakePhone(this).apply {
            callerGivesUpAt = 400
            answerNotification = NotificationOutcome.SENT
        }

        val result = chain(phone).answer() as ToolResult.Failure

        assertEquals(FailureReason.NOT_FOUND, result.reason)
        assertEquals(listOf("accept"), phone.steps)
    }

    @Test
    fun aNotificationThatCannotBeSentFallsToTheEnd() = runTest {
        val phone = FakePhone(this).apply { acceptReturns = false; answerNotification = NotificationOutcome.NO_ACTION }

        val result = chain(phone).answer() as ToolResult.Failure

        assertEquals(FailureReason.NOT_SUPPORTED, result.reason)
        assertEquals(listOf("accept", "notification-answer"), phone.steps)
    }

    // ------------------------------------------------------------------ declining

    @Test
    fun endCallThatStopsTheRingingIsASuccess() = runTest {
        val phone = FakePhone(this).apply { onEnd = CallPhase.IDLE to 200 }

        assertEquals(ToolResult.Success, chain(phone).reject())
        assertEquals(listOf("end"), phone.steps)
    }

    @Test
    fun anEndCallThatDoesNothingFallsThroughToTheNotificationDecline() = runTest {
        val phone = FakePhone(this).apply {
            declineNotification = NotificationOutcome.SENT
            onNotificationDecline = CallPhase.IDLE to 300
        }

        assertEquals(ToolResult.Success, chain(phone).reject())
        assertEquals(listOf("end", "notification-decline"), phone.steps)
        assertTrue(currentTime in 1_500..2_300)
    }

    @Test
    fun aDeclineThatNothingCarriesOutFails() = runTest {
        val phone = FakePhone(this).apply { endReturns = false; declineNotification = NotificationOutcome.NO_ACTION }

        val result = chain(phone).reject() as ToolResult.Failure

        assertEquals(FailureReason.NOT_SUPPORTED, result.reason)
        assertEquals(listOf("end", "notification-decline"), phone.steps)
    }

    @Test
    fun decliningWithNothingRingingIsNotFound() = runTest {
        val phone = FakePhone(this).apply { state = CallPhase.IDLE }

        assertEquals(FailureReason.NOT_FOUND, (chain(phone).reject() as ToolResult.Failure).reason)
        assertTrue(phone.steps.isEmpty())
    }

    @Test
    fun aCallerWhoGivesUpWhileDecliningCountsAsDeclined() = runTest {
        val phone = FakePhone(this).apply { callerGivesUpAt = 300 }

        assertEquals(ToolResult.Success, chain(phone).reject())
    }

    // ------------------------------------------------------------------ declining, in order

    @Test
    fun declineTriesEndCallFirstThenTheNotificationAndChecksTheStateAfterEach() = runTest {
        val phone = FakePhone(this).apply {
            onEnd = null // endCall returns true and the phone keeps ringing
            declineNotification = NotificationOutcome.SENT
            onNotificationDecline = CallPhase.IDLE to 100
        }

        assertEquals(ToolResult.Success, chain(phone).reject())

        assertEquals("endCall, then the dialer's Decline", listOf("end", "notification-decline"), phone.steps)
        assertTrue("endCall's true was not taken for success", log.any { it.contains("step 1 did not stop the ringing") })
        assertTrue("the IDLE check is logged after the second", log.any { it.contains("step 2 verified, the phone stopped ringing") })
        assertEquals(CallPhase.IDLE, phone.phase())
    }

    @Test
    fun aNotificationDeclineThatIsSentButChangesNothingIsAFailureNotASuccess() = runTest {
        val phone = FakePhone(this).apply {
            endReturns = false
            declineNotification = NotificationOutcome.SENT
        }

        val result = chain(phone).reject() as ToolResult.Failure

        assertEquals(FailureReason.NOT_SUPPORTED, result.reason)
        assertEquals(CallPhase.RINGING, phone.phase())
        assertTrue("it waited the full window before giving up: $currentTime", currentTime >= 1_500)
    }

    @Test
    fun withoutTheAnswerPermissionDeclineGoesStraightToTheNotification() = runTest {
        val phone = FakePhone(this).apply {
            permission = false
            declineNotification = NotificationOutcome.SENT
            onNotificationDecline = CallPhase.IDLE to 100
        }

        assertEquals(ToolResult.Success, chain(phone).reject())
        assertEquals(listOf("notification-decline"), phone.steps)
        assertTrue(log.any { it.contains("step 1 skipped") })
    }

    @Test
    fun noPermissionAndNoNotificationButtonIsAPermissionProblem() = runTest {
        val phone = FakePhone(this).apply { permission = false }
        assertEquals(FailureReason.PERMISSION_MISSING, (chain(phone).reject() as ToolResult.Failure).reason)
    }

    @Test
    fun aDeclineOfACallThatWasAnsweredMeanwhileSaysSo() = runTest {
        val phone = FakePhone(this).apply { state = CallPhase.OFFHOOK }
        assertEquals(FailureReason.NOT_FOUND, (chain(phone).reject() as ToolResult.Failure).reason)
        assertTrue(phone.steps.isEmpty())
    }

    // ------------------------------------------------------------------ hanging up a call in progress

    @Test
    fun withACallWaitingTheCallInProgressIsEndedByItsOwnButtonOnly() = runTest {
        val phone = FakePhone(this).apply { state = CallPhase.RINGING; hangUpNotification = NotificationOutcome.SENT }

        assertEquals(ToolResult.Success, chain(phone).hangUp())
        assertEquals(listOf("notification-hangup"), phone.steps)
    }

    @Test
    fun withACallWaitingAndNoButtonEndCallIsAskedOnceAndTheWaitingCallIsNeverDeclined() = runTest {
        val phone = FakePhone(this).apply { state = CallPhase.RINGING }

        assertEquals(ToolResult.Success, chain(phone).hangUp())
        assertEquals(listOf("notification-hangup", "end"), phone.steps)
    }

    @Test
    fun hangUpEndsTheCallInProgressAndVerifiesIdle() = runTest {
        val phone = FakePhone(this).apply { state = CallPhase.OFFHOOK; onEnd = CallPhase.IDLE to 200 }

        assertEquals(ToolResult.Success, chain(phone).hangUp())
        assertEquals(listOf("end"), phone.steps)
        assertTrue(log.any { it.contains("hang up: step 1 verified") })
    }

    @Test
    fun anEndCallThatLeavesTheCallGoingFallsToTheNotificationHangUp() = runTest {
        val phone = FakePhone(this).apply {
            state = CallPhase.OFFHOOK
            hangUpNotification = NotificationOutcome.SENT
            onNotificationHangUp = CallPhase.IDLE to 300
        }

        assertEquals(ToolResult.Success, chain(phone).hangUp())
        assertEquals(listOf("end", "notification-hangup"), phone.steps)
        assertTrue(currentTime in 1_500..2_300)
    }

    @Test
    fun hangUpThatNothingCarriesOutFailsAndTheCallIsStillUp() = runTest {
        val phone = FakePhone(this).apply { state = CallPhase.OFFHOOK; endReturns = false }

        val result = chain(phone).hangUp() as ToolResult.Failure

        assertEquals(FailureReason.NOT_SUPPORTED, result.reason)
        assertEquals(CallPhase.OFFHOOK, phone.phase())
    }

    @Test
    fun hangUpWithNoCallIsNotFound() = runTest {
        val phone = FakePhone(this).apply { state = CallPhase.IDLE }
        assertEquals(FailureReason.NOT_FOUND, (chain(phone).hangUp() as ToolResult.Failure).reason)
        assertTrue(phone.steps.isEmpty())
    }

    @Test
    fun withoutThePermissionHangUpTriesOnlyTheNotification() = runTest {
        val phone = FakePhone(this).apply {
            state = CallPhase.OFFHOOK
            permission = false
            hangUpNotification = NotificationOutcome.SENT
            onNotificationHangUp = CallPhase.IDLE to 100
        }
        assertEquals(ToolResult.Success, chain(phone).hangUp())
        assertEquals(listOf("notification-hangup"), phone.steps)
    }
}
