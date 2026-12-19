package dev.pitcrew.driving.engine

/** Held while "Test it" listens, so the running wake detector does not also start a turn from the same words. */
internal object WakeGate {
    @Volatile
    var testing: Boolean = false
}
