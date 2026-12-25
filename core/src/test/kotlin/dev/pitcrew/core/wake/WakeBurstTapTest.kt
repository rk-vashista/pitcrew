package dev.pitcrew.core.wake

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WakeBurstTapTest {
    @After
    fun close() {
        WakeBurstTap.observer = null
    }

    private fun burst(heard: String) = JudgedBurst(floatArrayOf(0.1f), heard, 0.5f, 0.75f, accepted = false, kind = "COMPLETE", decodeMillis = 10)

    @Test
    fun withNobodyObservingTheBurstIsNeverBuilt() {
        assertNull(WakeBurstTap.observer)
        WakeBurstTap.report { error("must not be built") }
    }

    @Test
    fun anObserverGetsEveryBurstAndNothingAfterItIsRemoved() {
        val seen = mutableListOf<String>()
        WakeBurstTap.observer = WakeBurstObserver { seen += it.heard }
        WakeBurstTap.report { burst("one") }
        WakeBurstTap.report { burst("two") }
        WakeBurstTap.observer = null
        WakeBurstTap.report { burst("three") }
        assertEquals(listOf("one", "two"), seen)
    }
}
