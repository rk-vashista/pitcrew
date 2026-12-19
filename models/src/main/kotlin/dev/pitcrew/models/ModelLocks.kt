package dev.pitcrew.models

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock

/**
 * One lock per model, shared by the whole process, that serialises everything which writes or
 * deletes the model's files. It is static because the install worker and the cancel handler each
 * build their own [ModelsGraph].
 */
internal object ModelLocks {
    private val locks = ConcurrentHashMap<String, ReentrantLock>()

    /** Runs [block] holding the lock of the model [id]; waiting for it can be interrupted. */
    fun <T> withLock(id: String, block: () -> T): T {
        val lock = lockFor(id)
        lock.lockInterruptibly()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    private fun lockFor(id: String): ReentrantLock = locks.computeIfAbsent(id) { ReentrantLock() }
}
