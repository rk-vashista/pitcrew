package dev.pitcrew.models

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelLocksTest {
    @Test
    fun `a model's lock makes later users of the same model wait`() {
        val holding = CountDownLatch(1)
        val release = CountDownLatch(1)
        val second = AtomicBoolean(false)
        val first = thread { ModelLocks.withLock("same") { holding.countDown(); release.await() } }
        holding.await()

        val waiter = thread { ModelLocks.withLock("same") { second.set(true) } }
        waiter.join(200)
        assertFalse(second.get())

        release.countDown()
        waiter.join(5_000)
        first.join()
        assertTrue(second.get())
    }

    @Test
    fun `other models are not blocked`() {
        val holding = CountDownLatch(1)
        val release = CountDownLatch(1)
        val first = thread { ModelLocks.withLock("one") { holding.countDown(); release.await() } }
        holding.await()
        val ran = CountDownLatch(1)

        thread { ModelLocks.withLock("two") { ran.countDown() } }

        assertTrue(ran.await(5, TimeUnit.SECONDS))
        release.countDown()
        first.join()
    }

    @Test
    fun `waiting for the lock can be interrupted`() {
        val holding = CountDownLatch(1)
        val release = CountDownLatch(1)
        val first = thread { ModelLocks.withLock("busy") { holding.countDown(); release.await() } }
        holding.await()
        val interrupted = AtomicBoolean(false)
        val waiter = thread {
            try {
                ModelLocks.withLock("busy") {}
            } catch (e: InterruptedException) {
                interrupted.set(true)
            }
        }

        waiter.interrupt()
        waiter.join(5_000)

        assertTrue(interrupted.get())
        release.countDown()
        first.join()
    }
}
