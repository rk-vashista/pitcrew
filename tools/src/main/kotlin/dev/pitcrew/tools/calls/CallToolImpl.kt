package dev.pitcrew.tools.calls

import android.Manifest
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import dev.pitcrew.core.log.PitcrewLog
import dev.pitcrew.core.tools.CallPhase
import dev.pitcrew.core.tools.CallTool
import dev.pitcrew.core.tools.FailureReason
import dev.pitcrew.core.tools.IncomingCall
import dev.pitcrew.core.tools.Requirement
import dev.pitcrew.core.tools.ToolResult
import dev.pitcrew.tools.notifications.Notifications
import java.util.concurrent.Executor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * [CallTool] over `TelephonyCallback` (ringing state) and `TelecomManager` (answer and end).
 *
 * `TelecomManager.acceptRingingCall` and `endCall` are deprecated, and Android may refuse them or accept
 * and do nothing. [CallActions] therefore checks the call state after each method and falls back to the answer
 * and decline buttons of the phone app's call notification when notification access is on, and reports
 * [FailureReason.NOT_SUPPORTED] when neither works.
 *
 * @param granted whether a runtime permission is held.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal class CallToolImpl(
    private val context: Context,
    private val granted: (String) -> Boolean,
    private val phoneStateGranted: Flow<Boolean>,
) : CallTool {
    private val app = context.applicationContext
    private val telephony = app.getSystemService(TelephonyManager::class.java)
    private val telecom = app.getSystemService(TelecomManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val state = MutableStateFlow(false)

    override val requires: Set<Requirement> =
        setOf(Requirement.READ_PHONE_STATE, Requirement.ANSWER_PHONE_CALLS, Requirement.READ_CONTACTS)

    /** The phone's call state, kept by one process-wide callback while anything collects it. */
    private val phaseNow: Flow<CallPhase> = phoneStateGranted.distinctUntilChanged().flatMapLatest { ok ->
        if (!ok) emptyFlow() else callbackFlow {
            val executor = Executor { it.run() }
            val callback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                override fun onCallStateChanged(callState: Int) {
                    trySend(phaseOf(callState))
                }
            }
            try {
                telephony.registerTelephonyCallback(executor, callback)
            } catch (e: SecurityException) {
                close()
            }
            awaitClose { telephony.unregisterTelephonyCallback(callback) }
        }
    }

    override val phases: Flow<CallPhase> = phaseNow.distinctUntilChanged()

    override val ringingChanges: Flow<IncomingCall?> = phaseNow.map { it == CallPhase.RINGING }.distinctUntilChanged().map { ringing ->
        state.value = ringing
        if (!ringing) null else describe()
    }

    override suspend fun ringing(): IncomingCall? {
        if (!granted(Manifest.permission.READ_PHONE_STATE)) return null
        // The sticky answer from the callback flow is not available when nobody collects, so ask the platform.
        val ringing = state.value || currentPhase() == CallPhase.RINGING
        return if (ringing) describe() else null
    }

    @Suppress("MissingPermission", "DEPRECATION")
    private fun currentPhase(): CallPhase = try {
        phaseOf(telephony.callState)
    } catch (_: SecurityException) {
        CallPhase.IDLE
    }

    private fun phaseOf(callState: Int): CallPhase = when (callState) {
        TelephonyManager.CALL_STATE_RINGING -> CallPhase.RINGING
        TelephonyManager.CALL_STATE_OFFHOOK -> CallPhase.OFFHOOK
        else -> CallPhase.IDLE
    }

    /** Builds the caller from the phone's call notification: its title is a name or a number. Waits briefly for it. */
    private suspend fun describe(): IncomingCall {
        var ringing = Notifications.calls.ringing()
        var waited = 0L
        while (ringing == null && waited < NOTIFICATION_WAIT_MILLIS) {
            delay(POLL_MILLIS)
            waited += POLL_MILLIS
            ringing = Notifications.calls.ringing()
        }
        val title = ringing?.title ?: return IncomingCall(null, null)
        return if (looksLikeNumber(title)) {
            IncomingCall(number = title, displayName = lookupName(title))
        } else {
            IncomingCall(number = null, displayName = title)
        }
    }

    private fun looksLikeNumber(text: String): Boolean = text.count { it.isDigit() } >= MIN_DIGITS && text.all { it.isDigit() || it in "+-() .\u00A0\u202A\u202C" }

    private suspend fun lookupName(number: String): String? {
        if (!granted(Manifest.permission.READ_CONTACTS)) return null
        return withContext(Dispatchers.IO) {
            try {
                val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
                app.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
            } catch (_: SecurityException) {
                null
            } catch (_: RuntimeException) {
                null
            }
        }
    }

    override suspend fun answer(): ToolResult = actions.answer()

    override suspend fun reject(): ToolResult = actions.reject()

    override suspend fun hangUp(): ToolResult = actions.hangUp()

    private val actions = CallActions(AndroidCallControls(), log = { PitcrewLog.i(PitcrewLog.CALLS, it) })

    /** The real phone behind [CallActions]. */
    private inner class AndroidCallControls : CallControls {
        override fun hasAnswerPermission(): Boolean = granted(Manifest.permission.ANSWER_PHONE_CALLS)

        override suspend fun phase(): CallPhase = currentPhase().also { state.value = it == CallPhase.RINGING }

        override fun acceptRingingCall(): Boolean = try {
            @Suppress("DEPRECATION", "MissingPermission")
            telecom.acceptRingingCall()
            true
        } catch (e: Throwable) {
            PitcrewLog.w(PitcrewLog.CALLS, "acceptRingingCall threw", e)
            false
        }

        override fun endCall(): Boolean = try {
            @Suppress("DEPRECATION", "MissingPermission")
            telecom.endCall()
        } catch (e: Throwable) {
            PitcrewLog.w(PitcrewLog.CALLS, "endCall threw", e)
            false
        }

        override fun answerFromNotification(): NotificationOutcome = send(Notifications.calls.ringing()?.answer, "Answer")

        override fun declineFromNotification(): NotificationOutcome = send(Notifications.calls.ringing()?.decline, "Decline")

        override fun hangUpFromNotification(): NotificationOutcome = send(Notifications.calls.ongoing()?.hangUp, "Hang up")

        private fun send(intent: PendingIntent?, what: String): NotificationOutcome {
            if (intent == null) return NotificationOutcome.NO_ACTION
            return try {
                intent.send(app, 0, null, null, null, null, backgroundStartAllowed())
                NotificationOutcome.SENT
            } catch (e: PendingIntent.CanceledException) {
                PitcrewLog.w(PitcrewLog.CALLS, "the notification's $what action was cancelled", e)
                NotificationOutcome.FAILED
            } catch (e: RuntimeException) {
                PitcrewLog.w(PitcrewLog.CALLS, "the notification's $what action could not be sent", e)
                NotificationOutcome.FAILED
            }
        }

        /**
         * The phone app's button may start its call screen. From Android 14 the sender has to say that is allowed
         * (`MODE_BACKGROUND_ACTIVITY_START_ALLOWED`); Pitcrew's foreground service has the standing to ask. Older
         * releases take no such option.
         */
        private fun backgroundStartAllowed() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                .toBundle()
        } else {
            null
        }
    }

    private companion object {
        const val NOTIFICATION_WAIT_MILLIS = 700L
        const val POLL_MILLIS = 100L
        const val MIN_DIGITS = 3
    }
}
