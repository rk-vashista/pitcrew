package dev.pitcrew.core.log

/** Where [PitcrewLog] writes. [priority] uses the Android values: 3 debug, 4 info, 5 warn, 6 error. */
public fun interface LogSink {
    public fun write(priority: Int, tag: String, message: String)
}

/**
 * The one way Pitcrew writes to logcat, so what ends up there is decided in one place.
 *
 * - [w] and [e] always log, in every build. Say what failed and with which exception class, never with
 *   message text, a transcript or a notification.
 * - [i] and [d] log only in a debuggable build ([debug]): state transitions, timings, lengths.
 * - [user] logs only in a debuggable build and is the only call that may carry text, and only text the
 *   user spoke or typed. Never put someone else's message in a log line, in any build.
 *
 * Anything about another person (a caller's number or name, a message) goes through [Redact] first, in every build.
 *
 * Tags start with `Pitcrew` and stay under 23 characters, the old logcat limit. The default sink writes
 * to Android's log through reflection, because `core` has no Android dependency. Unit tests replace [sink].
 */
public object PitcrewLog {
    public const val DRIVING: String = "PitcrewDriving"
    public const val SESSION: String = "PitcrewSession"
    public const val MIC: String = "PitcrewMic"
    public const val MEDIA: String = "PitcrewMedia"
    public const val SPEECH: String = "PitcrewSpeech"
    public const val DEBUG: String = "PitcrewDebug"
    public const val WAKE: String = "PitcrewWake"
    public const val CALLS: String = "PitcrewCalls"

    /** The per-turn debug trace: what was heard, what it was taken for, what was done and said. */
    public const val TURN: String = "PitcrewTurn"

    /** Taps and entry points of the app (Start, the tile, the trampoline). */
    public const val UI: String = "PitcrewUi"

    private const val PRIORITY_DEBUG = 3
    private const val PRIORITY_INFO = 4
    private const val PRIORITY_WARN = 5
    private const val PRIORITY_ERROR = 6

    /** True in a debuggable build. The app sets it at start-up from the application's debuggable flag. */
    @Volatile
    public var debug: Boolean = false

    /** Replaceable for tests. */
    @Volatile
    public var sink: LogSink = AndroidSink

    /**
     * A second place every line goes to, besides [sink]. The app sets a [RotatingFileLog] here in a debuggable
     * build only, so the evidence of a drive survives logcat's small buffer. Null (and so nothing written) otherwise.
     */
    @Volatile
    public var mirror: LogSink? = null

    /** Something failed or was refused. Always logged. */
    public fun w(tag: String, message: String, error: Throwable? = null) {
        write(PRIORITY_WARN, tag, withError(message, error))
    }

    /** Something failed and the feature is not working. Always logged. */
    public fun e(tag: String, message: String, error: Throwable? = null) {
        write(PRIORITY_ERROR, tag, withError(message, error))
    }

    /** A state transition or a timing. Debug builds only. */
    public fun i(tag: String, message: String) {
        if (debug) write(PRIORITY_INFO, tag, message)
    }

    /** Detail for developers. Debug builds only. */
    public fun d(tag: String, message: String) {
        if (debug) write(PRIORITY_DEBUG, tag, message)
    }

    /**
     * Text the user spoke or typed, for judging speech recognition. Debug builds only, and the lambda is
     * not even called otherwise. Never use this for a message from somebody else.
     */
    public inline fun user(tag: String, message: () -> String) {
        if (debug) d(tag, message())
    }

    private fun write(priority: Int, tag: String, message: String) {
        try {
            sink.write(priority, tag, message)
        } catch (_: Throwable) {
            // Logging must never take the app down.
        }
        try {
            mirror?.write(priority, tag, message)
        } catch (_: Throwable) {
        }
    }

    private fun withError(message: String, error: Throwable?): String =
        if (error == null) message else "$message: ${error.stackTraceToString()}"

    /** Android's `Log.println`, found by name so this module stays a plain JVM library. */
    private object AndroidSink : LogSink {
        private val println: java.lang.reflect.Method? = try {
            Class.forName("android.util.Log").getMethod("println", Int::class.javaPrimitiveType, String::class.java, String::class.java)
        } catch (_: Throwable) {
            null
        }

        override fun write(priority: Int, tag: String, message: String) {
            val method = println
            if (method == null) {
                System.err.println("$tag: $message")
                return
            }
            // logcat cuts a line at about 4000 bytes; split a long stack trace so none of it is lost.
            message.chunked(MAX_LINE).forEach { method.invoke(null, priority, tag, it) }
        }

        private const val MAX_LINE = 3500
    }
}
