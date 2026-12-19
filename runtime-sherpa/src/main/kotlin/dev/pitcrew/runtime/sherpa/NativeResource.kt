package dev.pitcrew.runtime.sherpa

/**
 * Owns a native handle that may be closed while another thread is still inside a native
 * call. [close] never frees the handle under a running [use]; the last user to finish does.
 */
internal class NativeResource<T : Any>(private val value: T, private val free: (T) -> Unit) {
    private val lock = Any()
    private var users = 0
    private var closeRequested = false

    /** Runs [block] with the handle. Throws [IllegalStateException] if it is already closed. */
    inline fun <R> use(block: (T) -> R): R {
        val handle = acquire()
        try {
            return block(handle)
        } finally {
            leave()
        }
    }

    internal fun acquire(): T = synchronized(lock) {
        check(!closeRequested) { "Resource is released" }
        users++
        value
    }

    internal fun leave() {
        val freeNow = synchronized(lock) {
            users--
            closeRequested && users == 0
        }
        if (freeNow) free(value)
    }

    /** Frees the handle now, or as soon as the last running [use] returns. Safe to call twice. */
    fun close() {
        val freeNow = synchronized(lock) {
            if (closeRequested) return
            closeRequested = true
            users == 0
        }
        if (freeNow) free(value)
    }
}
