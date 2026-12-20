package dev.pitcrew.driving.engine

import dev.pitcrew.core.log.PitcrewLog
import dev.pitcrew.runtime.sherpa.SharedMic
import kotlinx.coroutines.CoroutineScope

/**
 * Counts who needs the microphone. The driving service holds a lease for the whole session; a single
 * push-to-talk outside a session holds one for the length of the capture. The microphone is open
 * exactly while at least one lease is held, so stopping a session leaves nothing recording.
 *
 * While a phone call is in progress the call owns the microphone: [suspendForCall] closes it at once and keeps it
 * closed, whatever leases are held, until [resumeAfterCall] reopens it for the leases still outstanding.
 */
internal class MicLease(private val mic: SharedMic, private val scope: CoroutineScope) {
    private var holders = 0
    private var suspended = false

    @Synchronized
    fun acquire() {
        if (holders++ == 0 && !suspended) mic.open(scope)
    }

    @Synchronized
    fun release() {
        if (holders == 0) return
        if (--holders == 0) mic.close()
    }

    @Synchronized
    fun releaseAll() {
        holders = 0
        suspended = false
        mic.close()
    }

    /** A call is in progress: give the microphone up now. */
    @Synchronized
    fun suspendForCall() {
        if (suspended) return
        suspended = true
        mic.close()
        PitcrewLog.i(PitcrewLog.MIC, "microphone released for the call")
    }

    /** The call is over: open the microphone again if anything still holds a lease. */
    @Synchronized
    fun resumeAfterCall() {
        if (!suspended) return
        suspended = false
        if (holders > 0) mic.open(scope)
        PitcrewLog.i(PitcrewLog.MIC, "microphone back after the call (leases held: $holders)")
    }
}
