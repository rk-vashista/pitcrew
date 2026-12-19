package dev.pitcrew.tools.calls

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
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
 * `TelecomManager.acceptRingingCall` and `endCall` are deprecated, and Android may refuse them. Answer
 * and reject then fall back to the answer and decline intents of the phone app's call notification when
 * notification access is on, and report [FailureReason.NOT_SUPPORTED] when neither works.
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

    /** True while the phone is ringing, whoever calls. Kept by one process-wide callback while anything collects [ringingChanges]. */
    private val ringingNow: Flow<Boolean> = phoneStateGranted.distinctUntilChanged().flatMapLatest { ok ->
        if (!ok) emptyFlow() else callbackFlow {
            val executor = Executor { it.run() }
            val callback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                override fun onCallStateChanged(callState: Int) {
                    trySend(callState == TelephonyManager.CALL_STATE_RINGING)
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

    override val ringingChanges: Flow<IncomingCall?> = ringingNow.distinctUntilChanged().map { ringing ->
        state.value = ringing
        if (!ringing) null else describe()
    }

    override suspend fun ringing(): IncomingCall? {
        if (!granted(Manifest.permission.READ_PHONE_STATE)) return null
        // The sticky answer from the callback flow is not available when nobody collects, so ask the platform.
        val ringing = state.value || telephonyIsRinging()
        return if (ringing) describe() else null
    }

    @Suppress("MissingPermission", "DEPRECATION")
    private fun telephonyIsRinging(): Boolean = try {
        telephony.callState == TelephonyManager.CALL_STATE_RINGING
    } catch (_: SecurityException) {
        false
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

    override suspend fun answer(): ToolResult {
        if (!granted(Manifest.permission.ANSWER_PHONE_CALLS)) {
            return ToolResult.Failure(FailureReason.PERMISSION_MISSING, "Call permission is off")
        }
        if (ringing() == null) return ToolResult.Failure(FailureReason.NOT_FOUND, "No call is ringing")
        val direct = try {
            @Suppress("DEPRECATION", "MissingPermission")
            telecom.acceptRingingCall()
            true
        } catch (_: Throwable) {
            false
        }
        if (direct && waitUntilNotRinging()) return ToolResult.Success
        return viaNotification(answer = true)
    }

    override suspend fun reject(): ToolResult {
        if (!granted(Manifest.permission.ANSWER_PHONE_CALLS)) {
            return ToolResult.Failure(FailureReason.PERMISSION_MISSING, "Call permission is off")
        }
        if (ringing() == null) return ToolResult.Failure(FailureReason.NOT_FOUND, "No call is ringing")
        val direct = try {
            @Suppress("DEPRECATION", "MissingPermission")
            telecom.endCall()
        } catch (_: Throwable) {
            false
        }
        if (direct && waitUntilNotRinging()) return ToolResult.Success
        return viaNotification(answer = false)
    }

    /** After accepting, the phone stops ringing within a moment. If it does not, the call was not answered. */
    private suspend fun waitUntilNotRinging(): Boolean {
        repeat(RING_CHECKS) {
            delay(RING_CHECK_MILLIS)
            if (!telephonyIsRinging()) return true
        }
        return false
    }

    private fun viaNotification(answer: Boolean): ToolResult {
        val ringing = Notifications.calls.ringing()
        val intent = if (answer) ringing?.answer else ringing?.decline
        if (intent == null) return ToolResult.Failure(FailureReason.NOT_SUPPORTED, "This phone does not allow answering from here")
        return try {
            intent.send()
            ToolResult.Success
        } catch (_: android.app.PendingIntent.CanceledException) {
            ToolResult.Failure(FailureReason.NOT_SUPPORTED, "This phone does not allow answering from here")
        }
    }

    private companion object {
        const val NOTIFICATION_WAIT_MILLIS = 700L
        const val POLL_MILLIS = 100L
        const val MIN_DIGITS = 3
        const val RING_CHECKS = 5
        const val RING_CHECK_MILLIS = 200L
    }
}
