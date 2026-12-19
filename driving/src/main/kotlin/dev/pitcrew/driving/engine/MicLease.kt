package dev.pitcrew.driving.engine

import dev.pitcrew.runtime.sherpa.SharedMic
import kotlinx.coroutines.CoroutineScope

/**
 * Counts who needs the microphone. The driving service holds a lease for the whole session; a single
 * push-to-talk outside a session holds one for the length of the capture. The microphone is open
 * exactly while at least one lease is held, so stopping a session leaves nothing recording.
 */
internal class MicLease(private val mic: SharedMic, private val scope: CoroutineScope) {
    private var holders = 0

    @Synchronized
    fun acquire() {
        if (holders++ == 0) mic.open(scope)
    }

    @Synchronized
    fun release() {
        if (holders == 0) return
        if (--holders == 0) mic.close()
    }

    @Synchronized
    fun releaseAll() {
        holders = 0
        mic.close()
    }
}
