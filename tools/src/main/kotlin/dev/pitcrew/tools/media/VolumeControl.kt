package dev.pitcrew.tools.media

import dev.pitcrew.core.intent.VolumeChange
import dev.pitcrew.core.tools.FailureReason
import dev.pitcrew.core.tools.ToolResult
import kotlinx.coroutines.delay

/** What [VolumeControl] needs of the phone's music stream. [AndroidVolumePort] is the real one. */
internal interface VolumePort {
    /** Steps the stream is at now, `0..max`. */
    fun level(): Int

    fun max(): Int

    fun isMuted(): Boolean

    /** True on a device whose volume the app may not change (a fixed-volume output). */
    fun isFixed(): Boolean

    fun adjust(change: VolumeChange)
}

/**
 * Changes the music volume one step and checks that the stream really moved, because `adjustStreamVolume` returns at once
 * whether or not anything happened (a Bluetooth speaker with absolute volume, do-not-disturb and a fixed-volume output
 * all swallow it). The result carries the sentence to say when it did not work.
 */
internal class VolumeControl(
    private val port: VolumePort,
    private val verifyMillis: Long = VERIFY_MILLIS,
    private val pollMillis: Long = POLL_MILLIS,
    private val log: (String) -> Unit = {},
) {
    suspend fun change(change: VolumeChange): ToolResult {
        if (port.isFixed()) return ToolResult.Failure(FailureReason.NOT_SUPPORTED, "This phone's volume is fixed.")
        val before = port.level()
        val max = port.max()
        val mutedBefore = port.isMuted()
        log("volume $change: level $before of $max, muted $mutedBefore")
        when (change) {
            VolumeChange.UP -> if (!mutedBefore && before >= max) return ToolResult.Failure(FailureReason.FAILED, "The volume is already at maximum.")
            VolumeChange.DOWN -> if (before <= 0) return ToolResult.Failure(FailureReason.FAILED, "The volume is already at the lowest.")
            VolumeChange.MUTE -> if (mutedBefore || before == 0) return ToolResult.Success.also { log("volume: already silent") }
            VolumeChange.UNMUTE -> if (!mutedBefore) return ToolResult.Success.also { log("volume: was not muted") }
        }
        try {
            port.adjust(change)
        } catch (e: RuntimeException) {
            // Do-not-disturb and a few vendor builds refuse a volume change from an app with a SecurityException.
            log("volume $change refused: ${e::class.simpleName}")
            return ToolResult.Failure(FailureReason.FAILED, "The volume didn't change.")
        }
        var waited = 0L
        while (true) {
            if (took(change, before, mutedBefore)) {
                log("volume $change verified: level ${port.level()}, muted ${port.isMuted()} after $waited ms")
                return ToolResult.Success
            }
            if (waited >= verifyMillis) break
            delay(pollMillis)
            waited += pollMillis
        }
        log("volume $change did not take: level ${port.level()}, muted ${port.isMuted()} after $waited ms")
        return ToolResult.Failure(FailureReason.FAILED, "The volume didn't change.")
    }

    private fun took(change: VolumeChange, before: Int, mutedBefore: Boolean): Boolean = when (change) {
        VolumeChange.UP -> port.level() > before || (mutedBefore && !port.isMuted())
        VolumeChange.DOWN -> port.level() < before
        VolumeChange.MUTE -> port.isMuted() || port.level() == 0
        VolumeChange.UNMUTE -> !port.isMuted()
    }

    internal companion object {
        const val VERIFY_MILLIS = 600L
        const val POLL_MILLIS = 50L
    }
}
