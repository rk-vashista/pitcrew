package dev.pitcrew.tools.calls

import dev.pitcrew.core.tools.CallPhase
import dev.pitcrew.core.tools.FailureReason
import dev.pitcrew.core.tools.ToolResult
import kotlinx.coroutines.delay

/** What happened when the phone app's notification action was sent. */
internal enum class NotificationOutcome {
    /** The action was sent. Whether it worked is for the call state to say. */
    SENT,

    /** No call notification, no Answer or Decline action in it, or the notification cannot be trusted. */
    NO_ACTION,

    /** The action was there but sending it failed. */
    FAILED,
}

/**
 * What the answer and decline chains need from Android, so that their order, their checks and their timing run on the
 * JVM against a fake. [CallToolImpl] provides the real one.
 */
internal interface CallControls {
    /** `ANSWER_PHONE_CALLS`, which `TelecomManager.acceptRingingCall` and `endCall` need. */
    fun hasAnswerPermission(): Boolean

    /** The phone's call state right now. */
    suspend fun phase(): CallPhase

    /** `TelecomManager.acceptRingingCall()`. False when it throws or the platform refuses. */
    fun acceptRingingCall(): Boolean

    /** `TelecomManager.endCall()`. False when it throws or the platform refuses. */
    fun endCall(): Boolean

    /** Sends the Answer action of the phone app's call notification. */
    fun answerFromNotification(): NotificationOutcome

    /** Sends the Decline action of the phone app's call notification. */
    fun declineFromNotification(): NotificationOutcome

    /** Sends the Hang up action of the phone app's notification for the call in progress. */
    fun hangUpFromNotification(): NotificationOutcome = NotificationOutcome.NO_ACTION
}

/**
 * Answers or declines the ringing call by the first way that works, checking after each that it really did:
 *
 * 1. the platform's own call (`acceptRingingCall` or `endCall`);
 * 2. the phone app's notification action (Answer or Decline), which is what a tap on the heads-up does;
 * 3. otherwise it gives up, and the session tells the user to use the phone.
 *
 * "Worked" is the call state: for an answer, [CallPhase.OFFHOOK] within [verifyMillis]; for a decline, the phone no
 * longer ringing. A method that returned true but changed nothing is the usual failure, so the next one is tried. If the
 * caller hangs up while this is going on there is nothing left to do, and that is said. Every step is logged.
 */
internal class CallActions(
    private val controls: CallControls,
    private val log: (String) -> Unit,
    private val pollMillis: Long = POLL_MILLIS,
    private val verifyMillis: Long = VERIFY_MILLIS,
) {
    suspend fun answer(): ToolResult {
        val start = controls.phase()
        log("answer: phone is $start, answer permission ${controls.hasAnswerPermission()}")
        when (start) {
            CallPhase.OFFHOOK -> return ToolResult.Success.also { log("answer: already in the call") }
            CallPhase.IDLE -> return ToolResult.Failure(FailureReason.NOT_FOUND, "No call is ringing")
            CallPhase.RINGING -> Unit
        }
        var permissionMissing = false
        // 1. TelecomManager.acceptRingingCall
        if (controls.hasAnswerPermission()) {
            val accepted = controls.acceptRingingCall()
            log("answer: step 1 acceptRingingCall -> $accepted")
            if (accepted) when (val verdict = await(CallPhase.OFFHOOK)) {
                Verdict.Reached -> return ToolResult.Success.also { log("answer: step 1 verified, the call is off hook") }
                Verdict.CallerGone -> return gone()
                Verdict.TimedOut -> log("answer: step 1 did not take the call within $verifyMillis ms")
            }
        } else {
            permissionMissing = true
            log("answer: step 1 skipped, no ANSWER_PHONE_CALLS")
        }
        // 2. the dialer notification's Answer action
        val sent = controls.answerFromNotification()
        log("answer: step 2 notification Answer action -> $sent")
        if (sent == NotificationOutcome.SENT) when (await(CallPhase.OFFHOOK)) {
            Verdict.Reached -> return ToolResult.Success.also { log("answer: step 2 verified, the call is off hook") }
            Verdict.CallerGone -> return gone()
            Verdict.TimedOut -> log("answer: step 2 did not take the call within $verifyMillis ms")
        }
        // 3. nothing worked
        log("answer: step 3 giving up")
        return if (permissionMissing && sent == NotificationOutcome.NO_ACTION) {
            ToolResult.Failure(FailureReason.PERMISSION_MISSING, "Call permission is off")
        } else {
            ToolResult.Failure(FailureReason.NOT_SUPPORTED, "Could not pick up: no method took the call")
        }
    }

    suspend fun reject(): ToolResult {
        val start = controls.phase()
        log("decline: phone is $start, answer permission ${controls.hasAnswerPermission()}")
        when (start) {
            CallPhase.IDLE -> return ToolResult.Failure(FailureReason.NOT_FOUND, "No call is ringing")
            CallPhase.OFFHOOK -> return ToolResult.Failure(FailureReason.NOT_FOUND, "The call is already answered")
            CallPhase.RINGING -> Unit
        }
        var permissionMissing = false
        if (controls.hasAnswerPermission()) {
            val ended = controls.endCall()
            log("decline: step 1 endCall -> $ended")
            if (ended && await(CallPhase.IDLE) == Verdict.Reached) {
                return ToolResult.Success.also { log("decline: step 1 verified, the phone stopped ringing") }
            }
            if (ended) log("decline: step 1 did not stop the ringing within $verifyMillis ms")
        } else {
            permissionMissing = true
            log("decline: step 1 skipped, no ANSWER_PHONE_CALLS")
        }
        val sent = controls.declineFromNotification()
        log("decline: step 2 notification Decline action -> $sent")
        if (sent == NotificationOutcome.SENT && await(CallPhase.IDLE) == Verdict.Reached) {
            return ToolResult.Success.also { log("decline: step 2 verified, the phone stopped ringing") }
        }
        log("decline: step 3 giving up")
        return if (permissionMissing && sent == NotificationOutcome.NO_ACTION) {
            ToolResult.Failure(FailureReason.PERMISSION_MISSING, "Call permission is off")
        } else {
            ToolResult.Failure(FailureReason.NOT_SUPPORTED, "Could not decline: no method ended the ringing")
        }
    }

    /**
     * Ends the call in progress: `endCall` first, then the Hang up button of the call notification, each checked by the
     * call state going [CallPhase.IDLE]. With no call there is nothing to end. While a second call waits, see [hangUpBesideWaiting].
     */
    suspend fun hangUp(): ToolResult {
        val start = controls.phase()
        log("hang up: phone is $start, answer permission ${controls.hasAnswerPermission()}")
        when (start) {
            CallPhase.IDLE -> return ToolResult.Failure(FailureReason.NOT_FOUND, "There is no call to end")
            CallPhase.RINGING -> return hangUpBesideWaiting()
            CallPhase.OFFHOOK -> Unit
        }
        var permissionMissing = false
        if (controls.hasAnswerPermission()) {
            val ended = controls.endCall()
            log("hang up: step 1 endCall -> $ended")
            if (ended && await(CallPhase.IDLE) == Verdict.Reached) {
                return ToolResult.Success.also { log("hang up: step 1 verified, the phone is idle") }
            }
            if (ended) log("hang up: step 1 did not end the call within $verifyMillis ms")
        } else {
            permissionMissing = true
            log("hang up: step 1 skipped, no ANSWER_PHONE_CALLS")
        }
        val sent = controls.hangUpFromNotification()
        log("hang up: step 2 notification Hang up action -> $sent")
        if (sent == NotificationOutcome.SENT && await(CallPhase.IDLE) == Verdict.Reached) {
            return ToolResult.Success.also { log("hang up: step 2 verified, the phone is idle") }
        }
        log("hang up: step 3 giving up")
        return if (permissionMissing && sent == NotificationOutcome.NO_ACTION) {
            ToolResult.Failure(FailureReason.PERMISSION_MISSING, "Call permission is off")
        } else {
            ToolResult.Failure(FailureReason.NOT_SUPPORTED, "Could not end the call: no method ended it")
        }
    }

    /**
     * The phone says "ringing" while a call is to be ended: a second call is waiting. Exactly one action is taken and the
     * waiting call's Decline button is never pressed. The call notification's Hang up button comes first because it belongs
     * to the call in progress. `endCall` is the fallback: the platform's source ends the foreground call, which is the
     * active one, but its documentation says a ringing call is rejected first, and a phone maker may follow that. The call
     * state stays "ringing" either way, so the result cannot be verified.
     */
    private fun hangUpBesideWaiting(): ToolResult {
        val sent = controls.hangUpFromNotification()
        log("hang up with a call waiting: notification Hang up action -> $sent")
        if (sent == NotificationOutcome.SENT) return ToolResult.Success
        if (!controls.hasAnswerPermission()) return ToolResult.Failure(FailureReason.PERMISSION_MISSING, "Call permission is off")
        val ended = controls.endCall()
        log("hang up with a call waiting: endCall -> $ended")
        return if (ended) ToolResult.Success else ToolResult.Failure(FailureReason.NOT_SUPPORTED, "Could not end the call: no method ended it")
    }

    private enum class Verdict { Reached, CallerGone, TimedOut }

    /**
     * Polls the call state every [pollMillis] for up to [verifyMillis] until it is [target]. An answer that sees the phone
     * go IDLE has lost the caller; a decline never hears that as a failure, since IDLE is its target.
     */
    private suspend fun await(target: CallPhase): Verdict {
        var waited = 0L
        while (true) {
            val now = controls.phase()
            if (now == target) {
                log("verify: $target after $waited ms")
                return Verdict.Reached
            }
            if (target == CallPhase.OFFHOOK && now == CallPhase.IDLE) return Verdict.CallerGone
            if (waited >= verifyMillis) {
                log("verify: still $now after $waited ms, wanted $target")
                return Verdict.TimedOut
            }
            delay(pollMillis)
            waited += pollMillis
        }
    }

    private fun gone(): ToolResult {
        log("answer: the caller hung up before the call was taken")
        return ToolResult.Failure(FailureReason.NOT_FOUND, "The caller hung up")
    }

    internal companion object {
        const val POLL_MILLIS = 100L
        const val VERIFY_MILLIS = 1_500L
    }
}
