package dev.pitcrew.runtime.llama

/**
 * An atomic flag that native generation polls once per token. Safe to cancel from any thread and
 * after [close], which makes late cancellation a no-op instead of a use after free.
 */
internal class CancelFlag : AutoCloseable {
    private var handle: Long = NativeLlama.newCancelFlag()

    /** The native handle. Only valid until [close]. */
    val nativeHandle: Long
        @Synchronized get() = handle

    @Synchronized
    fun cancel() {
        if (handle != 0L) NativeLlama.setCancelFlag(handle)
    }

    @Synchronized
    override fun close() {
        if (handle != 0L) {
            NativeLlama.freeCancelFlag(handle)
            handle = 0L
        }
    }
}
