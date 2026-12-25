package dev.pitcrew.tools.media

import dev.pitcrew.core.intent.VolumeChange
import dev.pitcrew.core.tools.FailureReason
import dev.pitcrew.core.tools.ToolResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeControlTest {
    private class FakePort(var level: Int = 8, val max: Int = 15, var muted: Boolean = false, var fixed: Boolean = false) : VolumePort {
        /** When false the system swallows the request, as a Bluetooth speaker with absolute volume or do-not-disturb can. */
        var obeys = true
        val requests = mutableListOf<VolumeChange>()
        override fun level() = level
        override fun max() = max
        override fun isMuted() = muted
        override fun isFixed() = fixed
        override fun adjust(change: VolumeChange) {
            requests += change
            if (!obeys) return
            when (change) {
                VolumeChange.UP -> if (muted) muted = false else level = minOf(max, level + 1)
                VolumeChange.DOWN -> level = maxOf(0, level - 1)
                VolumeChange.MUTE -> muted = true
                VolumeChange.UNMUTE -> muted = false
            }
        }
    }

    private fun failure(r: ToolResult) = r as ToolResult.Failure

    @Test
    fun aSystemThatRefusesTheChangeWithAnExceptionIsAFailureNotACrash() = runTest {
        val port = object : VolumePort {
            override fun level() = 8
            override fun max() = 15
            override fun isMuted() = false
            override fun isFixed() = false
            override fun adjust(change: VolumeChange) = throw SecurityException("do not disturb")
        }
        val result = failure(VolumeControl(port).change(VolumeChange.UP))
        assertEquals(FailureReason.FAILED, result.reason)
        assertEquals("The volume didn't change.", result.message)
    }

    @Test
    fun upRaisesTheStreamOneStepAndIsVerified() = runTest {
        val port = FakePort()
        assertEquals(ToolResult.Success, VolumeControl(port).change(VolumeChange.UP))
        assertEquals(9, port.level)
        assertEquals(listOf(VolumeChange.UP), port.requests)
    }

    @Test
    fun downLowersItOneStep() = runTest {
        val port = FakePort()
        assertEquals(ToolResult.Success, VolumeControl(port).change(VolumeChange.DOWN))
        assertEquals(7, port.level)
    }

    @Test
    fun atTheTopAnUpIsRefusedWithASentenceAndNothingIsSent() = runTest {
        val port = FakePort(level = 15)
        val result = failure(VolumeControl(port).change(VolumeChange.UP))
        assertEquals(FailureReason.FAILED, result.reason)
        assertEquals("The volume is already at maximum.", result.message)
        assertTrue(port.requests.isEmpty())
    }

    @Test
    fun atTheBottomADownIsRefused() = runTest {
        val port = FakePort(level = 0)
        assertEquals("The volume is already at the lowest.", failure(VolumeControl(port).change(VolumeChange.DOWN)).message)
    }

    @Test
    fun aRequestTheSystemSwallowsIsNotReportedAsDone() = runTest {
        val port = FakePort().apply { obeys = false }
        val result = failure(VolumeControl(port).change(VolumeChange.UP))
        assertEquals(FailureReason.FAILED, result.reason)
        assertEquals("The volume didn't change.", result.message)
    }

    @Test
    fun aFixedVolumeOutputCannotBeChanged() = runTest {
        val result = failure(VolumeControl(FakePort(fixed = true)).change(VolumeChange.UP))
        assertEquals(FailureReason.NOT_SUPPORTED, result.reason)
    }

    @Test
    fun muteAndUnmuteAreVerifiedAndIdempotent() = runTest {
        val port = FakePort()
        val control = VolumeControl(port)
        assertEquals(ToolResult.Success, control.change(VolumeChange.MUTE))
        assertTrue(port.muted)
        // Muting what is silent already, and unmuting what was never muted, change nothing and say so as success.
        assertEquals(ToolResult.Success, control.change(VolumeChange.MUTE))
        assertEquals(1, port.requests.size)
        assertEquals(ToolResult.Success, control.change(VolumeChange.UNMUTE))
        assertEquals(ToolResult.Success, control.change(VolumeChange.UNMUTE))
        assertEquals(listOf(VolumeChange.MUTE, VolumeChange.UNMUTE), port.requests)
    }

    @Test
    fun upWhileMutedUnmutesInsteadOfClaimingTheTopIsReached() = runTest {
        val port = FakePort(level = 15, muted = true)
        assertEquals(ToolResult.Success, VolumeControl(port).change(VolumeChange.UP))
        assertTrue(!port.muted)
    }
}
